package com.aegisvault.app.vault

import com.aegisvault.app.ui.viewer.BoundedUtf8TextDecoder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultNoteAndViewerUnitTest {

  @Test
  fun saveNoteUsesNewObjectIdAndNewDekOnEveryEditAndDeletesOldCiphertext() {
    val tempDir = Files.createTempDirectory("aegis-note-unit").toFile()
    val repo = VaultRepository(tempDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()

    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val session = created.session
      try {
        val v1Bytes = "Initial secret note body.".toByteArray(Charsets.UTF_8)
        val first = (repo.saveNote(
          session = session,
          existingObjectIdHex = null,
          title = "Field Note",
          bodyBytes = v1Bytes,
          nowEpochMs = 1_000L,
        ) as VaultOperationResult.Success).value

        val firstFile = File(repo.objectsDirForTest(), first.objectFileName())
        assertTrue(firstFile.exists())
        assertArrayEquals(
          v1Bytes,
          (repo.readDecryptedItemBytes(session, first) as VaultOperationResult.Success).value,
        )

        val v2Bytes = "Edited secret note body with more detail.".toByteArray(Charsets.UTF_8)
        val second = (repo.saveNote(
          session = session,
          existingObjectIdHex = first.objectFileName(),
          title = "Field Note v2",
          bodyBytes = v2Bytes,
          nowEpochMs = 2_000L,
        ) as VaultOperationResult.Success).value

        val secondFile = File(repo.objectsDirForTest(), second.objectFileName())
        assertNotEquals(first.objectFileName(), second.objectFileName())
        assertFalse(first.wrappedDek.contentEquals(second.wrappedDek))
        assertEquals(1_000L, second.createdAtEpochMs)
        assertEquals(2_000L, second.updatedAtEpochMs)
        assertFalse(firstFile.exists())
        assertTrue(secondFile.exists())

        val listed = (repo.listDashboardItems(session) as VaultOperationResult.Success).value
        assertEquals(1, listed.size)
        assertEquals(second.objectFileName(), listed.single().id)
        assertEquals("Field Note v2", listed.single().metadata.name)
        assertArrayEquals(
          v2Bytes,
          (repo.readDecryptedItemBytes(session, second) as VaultOperationResult.Success).value,
        )

        // Verified export matches decrypted bytes exactly.
        val out = ByteArrayOutputStream()
        val exportRes = runBlocking { repo.writeVerifiedExportAsync(session, second, out) }
        assertTrue(exportRes is VaultOperationResult.Success)
        assertArrayEquals(v2Bytes, out.toByteArray())
      } finally {
        session.lock()
      }
    } finally {
      pass.fill('\u0000')
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun verifyPassphraseAcceptsMatchAndRejectsMismatch() {
    val tempDir = Files.createTempDirectory("aegis-reauth-unit").toFile()
    val repo = VaultRepository(tempDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    val wrong = "wrong passphrase twelve plus chars".toCharArray()

    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      try {
        assertTrue(repo.verifyPassphrase(pass.copyOf()))
        assertFalse(repo.verifyPassphrase(wrong.copyOf()))
      } finally {
        created.session.lock()
      }
    } finally {
      pass.fill('\u0000')
      wrong.fill('\u0000')
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun boundedUtf8DecoderHandlesValidTruncationAndMalformedInput() {
    val valid = "Hello vault!".toByteArray(Charsets.UTF_8)
    val decoded = BoundedUtf8TextDecoder.decode(valid, maxDisplayBytes = 100)
    assertNotNull(decoded)
    assertEquals("Hello vault!", decoded!!.text)
    assertFalse(decoded.isTruncated)
    assertEquals(valid.size, decoded.totalBytes)

    // Truncate in the middle of a 4-byte emoji sequence (UTF-8: F0 9F 94 92).
    val multiByte = ("ab" + "\uD83D\uDD12" + "cd").toByteArray(Charsets.UTF_8)
    val truncated = BoundedUtf8TextDecoder.decode(multiByte, maxDisplayBytes = 4)
    assertNotNull(truncated)
    assertEquals("ab", truncated!!.text)
    assertTrue(truncated.isTruncated)
    assertEquals(multiByte.size, truncated.totalBytes)

    // Malformed UTF-8 must be rejected.
    val invalid = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x41)
    assertNull(BoundedUtf8TextDecoder.decode(invalid, maxDisplayBytes = 100))
  }

  @Test
  fun beforeLockHookSavesNoteWhileSessionIsActiveAndFailsClosedOnException() {
    val tempDir = Files.createTempDirectory("aegis-lock-hook").toFile()
    val repo = VaultRepository(tempDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    try {
      var fakeClockMs = 1_000L
      val manager = VaultSessionManager(scope = scope, clockMs = { fakeClockMs++ })
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      manager.startSession(created.session)

      var hookSawActiveSession = false
      manager.setBeforeLockHook { session ->
        hookSawActiveSession = session.isActive
        repo.saveNote(
          session = session,
          existingObjectIdHex = null,
          title = "Auto-saved on lock",
          bodyBytes = "Saved right before wipe.".toByteArray(Charsets.UTF_8),
        )
      }

      manager.lock()
      assertTrue(hookSawActiveSession)
      assertFalse(created.session.isActive)
      assertNull(manager.currentSession())

      // Re-unlock and verify the note persisted encrypted before lock completed.
      val unlocked = (repo.unlockWithPassphrase(pass.copyOf()) as VaultOperationResult.Success).value
      try {
        val items = (repo.listDashboardItems(unlocked) as VaultOperationResult.Success).value
        assertEquals(1, items.size)
        assertEquals("Auto-saved on lock", items.single().metadata.name)
        assertEquals(
          "Saved right before wipe.",
          String(
            (repo.readDecryptedItemBytes(unlocked, items.single().metadata) as VaultOperationResult.Success).value,
            Charsets.UTF_8,
          ),
        )

        // Throwing hook must never prevent session lock.
        manager.startSession(unlocked)
        manager.setBeforeLockHook { throw IllegalStateException("simulated save failure") }
        manager.lock()
        assertFalse(unlocked.isActive)
        assertNull(manager.currentSession())
      } finally {
        unlocked.lock()
      }
    } finally {
      scope.cancel()
      pass.fill('\u0000')
      tempDir.deleteRecursively()
    }
  }
}
