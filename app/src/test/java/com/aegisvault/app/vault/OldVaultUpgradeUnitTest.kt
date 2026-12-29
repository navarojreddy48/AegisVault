package com.aegisvault.app.vault

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Opens vaults and backups that were really written by older released versions. The samples hold only
 * made-up data. Never regenerate or delete them: add a new sample for each release instead.
 */
class OldVaultUpgradeUnitTest {
  private fun <T> VaultOperationResult<T>.ok(): T = (this as VaultOperationResult.Success<T>).value

  private fun files(dir: File) = dir.walk().filter { it.isFile }
    .associate { it.relativeTo(dir).invariantSeparatorsPath to it.readBytes().toList() }

  private fun check(repo: VaultRepository, s: VaultSession, version: String) {
    val organised = version != "1.0"
    val items = repo.listDashboardItems(s).ok()
    val expected = setOf("Note one", "Note two", "photo.jpg") + if (organised) emptySet() else setOf("Binned")
    assertEquals(expected, items.map { it.metadata.name }.toSet())
    fun item(name: String) = items.single { it.metadata.name == name }.metadata
    fun body(name: String) = repo.readDecryptedItemBytes(s, item(name)).ok()
    assertArrayEquals("first body \u0c05".toByteArray(), body("Note one"))
    assertArrayEquals("second body".toByteArray(), body("Note two"))
    val photo = body("photo.jpg")
    assertEquals(60_000, photo.size)
    assertTrue((4 until photo.size).all { photo[it] == (it * 7).toByte() })
    assertEquals(if (organised) "Family" else "", item("Note one").folder)
    assertEquals(organised, item("Note one").isFavourite)
    assertEquals(version.startsWith("1.2") || version == "1.3" || version == "1.4", item("Note two").isPinned)
    assertEquals(if (organised) listOf("Binned") else emptyList<String>(), repo.listTrashedItems(s).ok().map { it.metadata.name })
    assertTrue(repo.checkHealth(s).ok().damagedNames.isEmpty())
  }

  private fun upgrade(version: String) {
    val root = Files.createTempDirectory("aegis-old").toFile()
    try {
      ZipInputStream(checkNotNull(javaClass.getResourceAsStream("/old_vaults/$version.zip"))).use { zip ->
        while (true) {
          val entry = zip.nextEntry ?: break
          if (!entry.isDirectory) File(root, entry.name).apply { parentFile!!.mkdirs() }.writeBytes(zip.readBytes())
        }
      }
      val dir = File(root, "vault")
      val before = files(dir)
      val code = File(root, "code").readText()
      repeat(2) {
        val repo = VaultRepository(dir)
        val s = repo.unlockWithPassphrase("maple river stone".toCharArray()).ok()
        check(repo, s, version)
        s.lock()
      }
      // Updating adds the safety copies. It must not change any file that was already there.
      val after = files(dir)
      assertEquals(before - "passphrase_check", after.filterKeys { it in before } - "passphrase_check")
      assertEquals(setOf("header.copy", "index.copy") - before.keys, after.keys - before.keys)
      VaultRepository(dir).unlockWithRecoveryCode(code.toCharArray()).ok().lock()

      val target = File(root, "restored")
      val backup = File(root, "backup").readBytes()
      val res = VaultBackupManager().restoreBackup(
        ByteArrayInputStream(backup), code.toCharArray(), "silver cloud lake".toCharArray(), target,
      )
      assertTrue(res is BackupResult.Success)
      val restored = VaultRepository(target)
      val s = restored.unlockWithPassphrase("silver cloud lake".toCharArray()).ok()
      check(restored, s, version)
      s.lock()
    } finally {
      root.deleteRecursively()
    }
  }

  @Test fun from1_0() = upgrade("1.0")

  @Test fun from1_1() = upgrade("1.1")

  @Test fun from1_1_3() = upgrade("1.1.3")

  @Test fun from1_2() = upgrade("1.2")

  @Test fun from1_2_1() = upgrade("1.2.1")

  @Test fun from1_3() = upgrade("1.3")

  @Test fun from1_4() = upgrade("1.4")
}
