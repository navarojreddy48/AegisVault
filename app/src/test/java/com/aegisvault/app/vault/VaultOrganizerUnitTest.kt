package com.aegisvault.app.vault

import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.SecurityMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VaultOrganizerUnitTest {
  private lateinit var root: File
  private lateinit var repo: VaultRepository
  private lateinit var session: VaultSession
  private lateinit var recoveryCode: CharArray

  private fun <T> VaultOperationResult<T>.ok(): T = (this as VaultOperationResult.Success<T>).value

  private fun note(title: String, body: String, target: VaultRepository = repo, s: VaultSession = session) =
    target.saveNote(s, null, title, body.toByteArray()).ok().objectFileName()

  private fun ids() = repo.listDashboardItems(session).ok().map { it.id }.toSet()

  @Before
  fun setUp() {
    root = Files.createTempDirectory("aegis-organizer").toFile()
    repo = VaultRepository(File(root, "vault"))
    val created = repo.createStandardVault("maple river stone".toCharArray()).ok()
    session = created.session
    recoveryCode = created.recoveryCodeChars
  }

  @After
  fun tearDown() {
    session.lock()
    root.deleteRecursively()
  }

  @Test
  fun plainVaultStaysInVersion1AndExtendedListRoundTrips() {
    val id = note("Plain", "text")
    val plain = repo.loadIndex(session).ok()
    assertEquals(1, plain.encode()[7].toInt())
    repo.createFolder(session, "Travel").ok()
    repo.moveToFolder(session, setOf(id), "Travel").ok()
    repo.setFavourite(session, setOf(id), true).ok()
    val extended = repo.loadIndex(session).ok()
    val encoded = extended.encode()
    assertEquals(2, encoded[7].toInt())
    val decoded = (VaultIndex.decode(encoded) as CryptoResult.Success).value
    assertEquals(listOf("Travel"), decoded.folders)
    assertEquals("Travel", decoded.items.single().folder)
    assertTrue(decoded.items.single().isFavourite)
    // Every truncation and any trailing byte is rejected.
    for (n in 0 until encoded.size) assertTrue(VaultIndex.decode(encoded.copyOf(n)) is CryptoResult.Failure)
    assertTrue(VaultIndex.decode(encoded + 0) is CryptoResult.Failure)
  }

  @Test
  fun decoderRejectsItemInUnknownFolder() {
    val id = note("A", "b")
    repo.createFolder(session, "Real").ok()
    repo.moveToFolder(session, setOf(id), "Real").ok()
    val index = repo.loadIndex(session).ok()
    val encoded = index.encode()
    val at = encoded.toString(Charsets.ISO_8859_1).lastIndexOf("Real")
    encoded[at] = 'X'.code.toByte()
    assertTrue(VaultIndex.decode(encoded) is CryptoResult.Failure)
  }

  @Test
  fun trashHidesRestoresAndExpires() {
    val a = note("A", "one")
    val b = note("B", "two")
    repo.moveToTrash(session, setOf(a), nowEpochMs = 1_000L).ok()
    assertEquals(setOf(b), ids())
    assertEquals(listOf(a), repo.listTrashedItems(session).ok().map { it.id })
    assertTrue(File(repo.objectsDirForTest(), a).exists())

    repo.restoreFromTrash(session, setOf(a)).ok()
    assertEquals(setOf(a, b), ids())
    // A live item can never be deleted through the Trash screen.
    assertEquals(0, repo.deleteFromTrash(session, setOf(a)).ok())

    repo.moveToTrash(session, setOf(a), nowEpochMs = 1_000L).ok()
    val trashed = repo.listTrashedItems(session).ok().single().metadata
    assertFalse(trashed.isTrashExpired(999L + VaultConstants.TRASH_RETENTION_MS))
    assertTrue(trashed.isTrashExpired(1_000L + VaultConstants.TRASH_RETENTION_MS))
    // However old it looks, unlocking again keeps it. Only the user deletes it.
    session.lock()
    session = repo.unlockWithPassphrase("maple river stone".toCharArray()).ok()
    assertEquals(setOf(a), repo.listTrashedItems(session).ok().map { it.id }.toSet())
    assertEquals(1, repo.deleteFromTrash(session, setOf(a)).ok())
    assertFalse(File(repo.objectsDirForTest(), a).exists())
    assertEquals(setOf(b), ids())
  }

  @Test
  fun editingAndRenamingKeepFolderAndFavourite() {
    val id = note("A", "one")
    repo.createFolder(session, "Work").ok()
    repo.moveToFolder(session, setOf(id), "Work").ok()
    repo.setFavourite(session, setOf(id), true).ok()
    val saved = repo.saveNote(session, id, "A2", "changed".toByteArray()).ok()
    val renamed = repo.renameItem(session, saved.objectFileName(), "A3").ok()
    assertEquals("Work", renamed.folder)
    assertTrue(renamed.isFavourite)
  }

  @Test
  fun foldersRenameDeleteAndRejectDuplicates() {
    val id = note("A", "one")
    repo.createFolder(session, " Work ").ok()
    assertTrue(repo.createFolder(session, "work") is VaultOperationResult.Failure)
    assertTrue(repo.createFolder(session, "  ") is VaultOperationResult.Failure)
    repo.moveToFolder(session, setOf(id), "Work").ok()
    repo.renameFolder(session, "Work", "Office").ok()
    assertEquals("Office", repo.listDashboardItems(session).ok().single().metadata.folder)
    repo.deleteFolder(session, "Office").ok()
    assertEquals("", repo.listDashboardItems(session).ok().single().metadata.folder)
    assertEquals(emptyList<String>(), repo.listFolders(session).ok())
  }

  @Test
  fun noteSearchLooksInsideTextOnly() {
    val a = note("Title", "The passport number is hidden HERE")
    note("Other", "nothing")
    assertEquals(setOf(a), repo.findNotesContaining(session, "here") { false })
    assertEquals(emptySet<String>(), repo.findNotesContaining(session, "absent") { false })
    assertEquals(emptySet<String>(), repo.findNotesContaining(session, "here") { true })
    assertTrue(utf8ContainsIgnoreCase("caf\u00e9 na\u00efve \uD83D\uDE00 end".toByteArray(), "NA\u00cfVE".toCharArray()))
    assertFalse(utf8ContainsIgnoreCase(ByteArray(0), "x".toCharArray()))
  }

  @Test
  fun previewsAreEncryptedBoundToTheirItemAndRemoved() {
    val a = note("A", "one")
    val b = note("B", "two")
    val items = repo.listDashboardItems(session).ok().associateBy { it.id }
    val preview = "preview-bytes".toByteArray()
    repo.writeThumbnail(session, items.getValue(a).metadata, preview)
    val file = repo.thumbnailFileForTest(a)
    assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains("preview-bytes"))
    assertArrayEquals(preview, repo.readThumbnail(session, items.getValue(a).metadata))
    file.copyTo(repo.thumbnailFileForTest(b))
    assertNull(repo.readThumbnail(session, items.getValue(b).metadata))
    repo.deleteItem(session, a).ok()
    assertFalse(file.exists())
  }

  @Test
  fun backupKeepsFoldersFavouritesAndTrash() {
    val a = note("A", "one")
    val b = note("B", "two")
    repo.createFolder(session, "Work").ok()
    repo.createFolder(session, "Empty").ok()
    repo.moveToFolder(session, setOf(a), "Work").ok()
    repo.setFavourite(session, setOf(a), true).ok()
    repo.moveToTrash(session, setOf(b), 5_000L).ok()
    val out = ByteArrayOutputStream()
    val manager = VaultBackupManager()
    val backup = manager.createAndVerifyBackup(repo, session, { out }, { ByteArrayInputStream(out.toByteArray()) })
    assertTrue(backup is BackupResult.Success)
    val target = File(root, "restored")
    val pass = "new pass phrase".toCharArray()
    assertTrue(
      manager.restoreBackup(
        input = ByteArrayInputStream(out.toByteArray()),
        recoveryCodeInput = recoveryCode,
        newPassphrase = pass,
        targetVaultDir = target,
      ) is BackupResult.Success,
    )
    val restored = VaultRepository(target)
    val s = restored.unlockWithPassphrase(pass).ok()
    val index = restored.loadIndex(s).ok()
    assertEquals(setOf("Work", "Empty"), index.folders.toSet())
    val ra = index.items.first { it.objectFileName() == a }
    assertEquals("Work", ra.folder)
    assertTrue(ra.isFavourite)
    assertEquals(5_000L, index.items.first { it.objectFileName() == b }.trashedAtEpochMs)
    s.lock()
  }

  @Test
  fun moveBetweenVaultsNeverLosesTheItem() {
    val other = VaultRepository(File(root, "vault2"))
    val otherSession = other.createStandardVault("silver cloud lake".toCharArray()).ok().session
    val a = note("A", "secret body")
    val b = note("B", "second")
    repo.setFavourite(session, setOf(a), true).ok()

    val result = repo.moveItemsToVault(session, listOf(a), other, otherSession, { false })
    assertEquals(VaultMoveResult(1, 0, null), result)
    assertEquals(setOf(b), ids())
    assertFalse(File(repo.objectsDirForTest(), a).exists())
    val moved = other.listDashboardItems(otherSession).ok().single().metadata
    assertEquals("A", moved.name)
    assertTrue(moved.isFavourite)
    assertArrayEquals("secret body".toByteArray(), other.readDecryptedItemBytes(otherSession, moved).ok())

    // A damaged item, a cancelled move, and a locked target all leave the original in place.
    File(repo.objectsDirForTest(), b).appendBytes(byteArrayOf(1))
    assertEquals(1, repo.moveItemsToVault(session, listOf(b), other, otherSession, { false }).failed)
    val c = note("C", "third")
    assertEquals(0, repo.moveItemsToVault(session, listOf(c), other, otherSession, { true }).moved)
    otherSession.lock()
    assertEquals(0, repo.moveItemsToVault(session, listOf(c), other, otherSession, { false }).moved)
    assertTrue(c in ids() && b in ids())
  }

  @Test
  fun hiddenFortressCodeAndSnapshot() {
    val store = HiddenFortressStore(root)
    assertFalse(store.isEnabled())
    store.enable("4821".toCharArray())
    assertTrue(store.isEnabled())
    assertTrue(store.matches("4821".toCharArray()))
    assertFalse(store.matches("4822".toCharArray()))
    val file = File(root, HiddenFortressStore.FILE_NAME)
    assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains("4821"))
    file.writeBytes(byteArrayOf(1, 2, 3))
    assertFalse(store.isEnabled())
    store.enable("0000".toCharArray())
    assertTrue(store.disable())
    assertFalse(store.isEnabled())

    val black = VaultSlotInfo.Valid(VaultSlot.SLOT_1, SecurityMode.STANDARD, ByteArray(16))
    val fort = VaultSlotInfo.Valid(VaultSlot.SLOT_2, SecurityMode.HARDWARE_BOUND, ByteArray(16) { 1 })
    val hidden = VaultRegistrySnapshot(true, listOf(black, fort)).withFortressHidden()
    assertEquals(listOf(black), hidden.existingVaults)
    assertFalse(hidden.canAddAnotherVault)
    val onlyFortress = VaultRegistrySnapshot(true, listOf(fort, VaultSlotInfo.Empty(VaultSlot.SLOT_1)))
    assertEquals(onlyFortress, onlyFortress.withFortressHidden())
  }

  @Test
  fun eightCharacterPassphraseIsAcceptedAndCommonOnesAreNot() {
    assertTrue(PassphraseValidator.validate("mk7tzqpw") is PassphraseValidationResult.Valid)
    assertEquals(PassphraseValidationResult.TooShort, PassphraseValidator.validate("mk7tzqp"))
    assertEquals(PassphraseValidationResult.CommonPassword, PassphraseValidator.validate("Password1"))
    assertEquals(PassphraseValidationResult.CommonPassword, PassphraseValidator.validate("12345678"))
  }
}
