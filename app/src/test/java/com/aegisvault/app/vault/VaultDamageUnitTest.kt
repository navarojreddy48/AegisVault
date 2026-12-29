package com.aegisvault.app.vault

import com.aegisvault.app.crypto.CryptoErrorReason
import com.aegisvault.app.crypto.CryptoResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Damages every kind of vault file and checks that everything healthy survives. */
class VaultDamageUnitTest {
  private lateinit var root: File
  private lateinit var dir: File
  private lateinit var repo: VaultRepository
  private lateinit var session: VaultSession
  private lateinit var code: CharArray
  private val pass get() = "maple river stone".toCharArray()
  private val manager = VaultBackupManager()

  private fun <T> VaultOperationResult<T>.ok(): T = (this as VaultOperationResult.Success<T>).value
  private fun <T> BackupResult<T>.ok(): T = (this as BackupResult.Success<T>).value
  private fun note(title: String) = repo.saveNote(session, null, title, "body $title".toByteArray()).ok().objectFileName()
  private fun file(name: String) = File(dir, name)
  private fun flip(f: File, at: Int = f.length().toInt() / 2) =
    f.writeBytes(f.readBytes().also { it[at] = (it[at].toInt() xor 1).toByte() })

  private fun names(r: VaultRepository = repo, s: VaultSession = session) =
    r.listDashboardItems(s).ok().map { it.metadata.name }.toSet()

  // "usage" is saved in the background and "passphrase_check" records the last typed passphrase.
  private fun vaultFiles() = dir.walk().filter { it.isFile && it.name != "passphrase_check" && it.name != "usage" }
    .associate { it.path to it.readBytes().toList() }

  private fun reopen() {
    session.lock()
    repo = VaultRepository(dir)
    session = repo.unlockWithPassphrase(pass).ok()
  }

  private fun backup(out: ByteArrayOutputStream, skip: Boolean = false) = manager.createAndVerifyBackup(
    repo, session, { out }, { ByteArrayInputStream(out.toByteArray()) }, skipDamagedItems = skip,
  )

  @Before
  fun setUp() {
    root = Files.createTempDirectory("aegis-damage").toFile()
    dir = File(root, "vault")
    repo = VaultRepository(dir)
    val created = repo.createStandardVault(pass).ok()
    session = created.session
    code = created.recoveryCodeChars
  }

  @After
  fun tearDown() {
    session.lock()
    root.deleteRecursively()
  }

  @Test
  fun damagedFilesAreNamedAndTheRestIsBackedUpAndRestored() {
    val a = note("A")
    val b = note("B")
    note("C")
    flip(File(repo.objectsDirForTest(), a))
    File(repo.objectsDirForTest(), b).delete()

    val report = repo.checkHealth(session).ok()
    assertEquals(3, report.itemCount)
    assertEquals(setOf("A", "B"), report.damagedNames.toSet())
    assertFalse(report.recoveryPartInDoubt)

    val out = ByteArrayOutputStream()
    val refused = backup(out) as BackupResult.Failure
    assertEquals(BackupError.DAMAGED_SOURCE_ITEM, refused.error)
    assertEquals(setOf("A", "B"), refused.damagedNames.toSet())
    assertEquals(1, refused.healthyCount)
    assertEquals("nothing may be written before the user decides", 0, out.size())

    val made = backup(out, skip = true).ok()
    assertEquals(1, made.itemCount)
    assertEquals(setOf("A", "B"), made.skippedNames.toSet())
    val target = File(root, "restored")
    manager.restoreBackup(ByteArrayInputStream(out.toByteArray()), code.copyOf(), pass, target).ok()
    val restored = VaultRepository(target)
    val s = restored.unlockWithPassphrase(pass).ok()
    assertEquals(setOf("C"), names(restored, s))
    s.lock()
  }

  @Test
  fun aBackupOfOnlyDamagedItemsIsNeverOffered() {
    flip(File(repo.objectsDirForTest(), note("A")))
    val res = backup(ByteArrayOutputStream(), skip = true) as BackupResult.Failure
    assertEquals(0, res.healthyCount)
  }

  @Test
  fun damagedOrTruncatedBackupStillGivesBackHealthyItems() {
    note("A")
    note("B")
    note("C")
    val out = ByteArrayOutputStream()
    backup(out).ok()
    val good = out.toByteArray()
    // The last byte belongs to the last item. Cutting inside it loses only that one.
    val flipped = good.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
    for ((i, bytes) in listOf(flipped, good.copyOf(good.size - 5)).withIndex()) {
      val tested = manager.verifyBackupForTestRestore(ByteArrayInputStream(bytes), code.copyOf()) as BackupResult.Failure
      assertEquals(1, tested.damagedNames.size)
      assertEquals(2, tested.healthyCount)

      val target = File(root, "partial$i")
      val refused = manager.restoreBackup(ByteArrayInputStream(bytes), code.copyOf(), pass, target) as BackupResult.Failure
      assertEquals(tested.damagedNames, refused.damagedNames)
      assertFalse("nothing is restored before the user agrees", target.exists())

      val done = manager.restoreBackup(
        ByteArrayInputStream(bytes), code.copyOf(), pass, target, skipDamagedItems = true,
      ).ok()
      assertEquals(tested.damagedNames, done.skippedNames)
      val restored = VaultRepository(target)
      val s = restored.unlockWithPassphrase(pass).ok()
      assertEquals(setOf("A", "B", "C") - done.skippedNames.toSet(), names(restored, s))
      assertTrue(restored.checkHealth(s).ok().damagedNames.isEmpty())
      s.lock()
    }
    // Extra bytes are still refused, also when skipping damaged items.
    assertTrue(
      manager.restoreBackup(
        ByteArrayInputStream(good + 1), code.copyOf(), pass, File(root, "extra"), skipDamagedItems = true,
      ) is BackupResult.Failure,
    )
  }

  @Test
  fun damagedOrMissingItemListIsRescuedWithoutLosingNewerFiles() {
    note("A")
    val behind = file("index.copy").readBytes()
    val newer = note("B")
    val damage: List<() -> Unit> = listOf({ flip(file("index")) }, { file("index").delete() }, { file("index").writeBytes(ByteArray(0)) })
    for (step in damage) {
      step()
      reopen()
      assertEquals(setOf("A", "B"), names())
      assertArrayEquals(file("index").readBytes(), file("index.copy").readBytes())
    }
    // The phone stopped before the copy was updated: the copy does not know the newest file.
    file("index.copy").writeBytes(behind)
    flip(file("index"))
    reopen()
    assertEquals(setOf("A"), names())
    note("C")
    val halfWritten = File(repo.objectsDirForTest(), "deadbeef.partial").apply { writeText("x") }
    reopen()
    assertEquals(setOf("A", "C"), names())
    assertFalse(halfWritten.exists())
    assertTrue("a file missing from the list must be kept", File(repo.objectsDirForTest(), newer).exists())
  }

  @Test
  fun aDamagedCopyIsReplacedFromTheMainFile() {
    note("A")
    flip(file("index.copy"))
    flip(file("header.copy"), at = 0)
    reopen()
    assertArrayEquals(file("index").readBytes(), file("index.copy").readBytes())
    assertArrayEquals(file("header").readBytes(), file("header.copy").readBytes())
  }

  @Test
  fun damageAnywhereInTheHeaderNeverLocksTheUserOut() {
    note("A")
    val good = file("header").readBytes()
    val spots = (0 until good.size step maxOf(1, good.size / 12)) + (good.size - 1)
    for (at in spots) {
      flip(file("header"), at)
      session.lock()
      repo = VaultRepository(dir)
      session = repo.unlockWithPassphrase(pass).ok()
      assertEquals("spot $at", setOf("A"), names())
      session.lock()
      session = repo.unlockWithRecoveryCode(code.copyOf()).ok()
      assertArrayEquals("both files are whole again, spot $at", good, file("header").readBytes())
      assertArrayEquals(good, file("header.copy").readBytes())
    }
    file("header").delete()
    assertTrue(repo.vaultExists())
    assertFalse(repo.hasUnfinishedSetupArtifacts())
    reopen()
    assertArrayEquals(good, file("header").readBytes())
  }

  @Test
  fun oldPassphraseAndOldRecoveryCodeNeverOpenThroughTheCopy() {
    val next = "silver cloud lake".toCharArray()
    repo.changePassphrase(pass, next.copyOf()).ok()
    val newCode = repo.rotateRecoveryCode(next.copyOf()).ok()
    session.lock()
    assertTrue(repo.unlockWithPassphrase(pass) is VaultOperationResult.Failure)
    assertTrue(repo.unlockWithRecoveryCode(code.copyOf()) is VaultOperationResult.Failure)
    flip(file("header"), at = 0)
    assertTrue(repo.unlockWithPassphrase(pass) is VaultOperationResult.Failure)
    assertTrue(repo.unlockWithRecoveryCode(code.copyOf()) is VaultOperationResult.Failure)
    repo.unlockWithRecoveryCode(newCode).ok().lock()
    session = repo.unlockWithPassphrase(next).ok()
  }

  @Test
  fun backupStopsWhenTheRecoveryPartIsDamagedAndANewCodeFixesIt() {
    note("A")
    flip(file("header"), at = file("header").length().toInt() - 1)
    assertTrue(repo.checkHealth(session).ok().recoveryPartInDoubt)
    assertEquals(BackupError.RECOVERY_PART_DAMAGED, (backup(ByteArrayOutputStream()) as BackupResult.Failure).error)
    // Changing the passphrase must not spread the damaged part to the good file.
    repo.changePassphrase(pass, pass).ok()
    assertTrue(repo.checkHealth(session).ok().recoveryPartInDoubt)
    val newCode = repo.rotateRecoveryCode(pass).ok()
    assertFalse(repo.checkHealth(session).ok().recoveryPartInDoubt)
    val out = ByteArrayOutputStream()
    backup(out).ok()
    manager.verifyBackupForTestRestore(ByteArrayInputStream(out.toByteArray()), newCode).ok()
  }

  @Test
  fun aNewerListIsReportedAsNewerAndLeftAlone() {
    note("A")
    val plain = repo.loadIndex(session).ok().encode().also { it[7] = 4 }
    assertEquals(CryptoErrorReason.NEWER_VERSION, (VaultIndex.decode(plain) as CryptoResult.Failure).reason)
    plain[7] = 0
    assertEquals(CryptoErrorReason.MALFORMED_FORMAT, (VaultIndex.decode(plain) as CryptoResult.Failure).reason)

    val engine = com.aegisvault.app.crypto.DefaultCryptoEngine()
    val ad = com.aegisvault.app.crypto.AssociatedDataBuilder.build(
      com.aegisvault.app.crypto.AssociatedDataContext(
        formatVersion = 1,
        purpose = com.aegisvault.app.crypto.AdPurpose.INDEX,
        vaultId = session.copyVaultId(),
        securityMode = session.securityMode,
      ),
    )
    plain[7] = 4
    file("index").writeBytes(session.useIndexKey { engine.encryptSmall(it, plain, ad) })
    repo.flushPendingUsageWritesForTest()
    val before = vaultFiles()
    session.lock()
    assertEquals(VaultOperationResult.Failure(VaultError.NEWER_VERSION), VaultRepository(dir).unlockWithPassphrase(pass))
    val after = vaultFiles()
    assertEquals(before, after)
  }
}
