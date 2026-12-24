package com.aegisvault.app.vault

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultImportUnitTest {

  @Test
  fun signatureValidatorAcceptsAllowedTypesAndRejectsSpoofing() {
    val pdf = "%PDF-1.7\ncontent".toByteArray(Charsets.UTF_8)
    val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
    val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
    val webp = "RIFF".toByteArray() + byteArrayOf(0x20, 0x00, 0x00, 0x00) + "WEBP".toByteArray()
    val text = "Hello, encrypted vault!\nLine two.\tOK".toByteArray(Charsets.UTF_8)
    val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)
    val binaryWithNull = byteArrayOf(0x41, 0x42, 0x00, 0x43)

    assertEquals(SupportedImportType.PDF, FileSignatureValidator.verify(pdf, pdf.size, "application/pdf"))
    assertEquals(SupportedImportType.JPEG, FileSignatureValidator.verify(jpeg, jpeg.size, "image/jpg"))
    assertEquals(SupportedImportType.PNG, FileSignatureValidator.verify(png, png.size, "image/png"))
    assertEquals(SupportedImportType.WEBP, FileSignatureValidator.verify(webp, webp.size, "image/webp"))
    assertEquals(SupportedImportType.PLAIN_TEXT, FileSignatureValidator.verify(text, text.size, "text/plain; charset=utf-8"))

    // Spoofing and unsupported formats must be rejected.
    assertNull(FileSignatureValidator.verify(text, text.size, "image/jpeg"))
    assertNull(FileSignatureValidator.verify(png, png.size, "application/pdf"))
    assertNull(FileSignatureValidator.verify(zip, zip.size, "text/plain"))
    assertNull(FileSignatureValidator.verify(binaryWithNull, binaryWithNull.size, "text/plain"))
    assertNull(FileSignatureValidator.verify(ByteArray(0), 0, "image/png"))
    assertNotNull(FileSignatureValidator.verify(ByteArray(0), 0, "text/plain"))
  }

  @Test
  fun nameSanitizerStripsPathsAndRejectsInvalidRenames() {
    assertEquals("report.pdf", ItemNameSanitizer.sanitize("/storage/emulated/0/report.pdf", "Doc"))
    assertEquals("notes.txt", ItemNameSanitizer.sanitize("C:\\temp\\notes.txt", "Doc"))
    assertEquals("Doc", ItemNameSanitizer.sanitize("   ", "Doc"))
    assertFalse(ItemNameSanitizer.isValidRename("bad/name.pdf"))
    assertFalse(ItemNameSanitizer.isValidRename(".."))
    assertTrue(ItemNameSanitizer.isValidRename("Quarterly Report 2026.pdf"))
  }

  @Test
  fun importRenameDamagedAndDeleteWorkEndToEnd() {
    val tempDir = Files.createTempDirectory("aegis-import-unit").toFile()
    val repo = VaultRepository(tempDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()

    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val session = created.session
      try {
        val originalText = "Plain text record inside encrypted vault.".toByteArray(Charsets.UTF_8)
        val imported = (repo.importDocumentStream(
          session = session,
          inputStream = ByteArrayInputStream(originalText),
          rawDisplayName = "notes.txt",
          reportedMimeType = "text/plain",
        ) as VaultOperationResult.Success).value

        // Decrypt matches exact bytes.
        val decrypted = (repo.readDecryptedItemBytes(session, imported) as VaultOperationResult.Success).value
        assertArrayEquals(originalText, decrypted)

        // Rename updates index entry.
        val renamed = (repo.renameItem(session, imported.objectFileName(), "Updated Notes.txt") as VaultOperationResult.Success).value
        assertEquals("Updated Notes.txt", renamed.name)

        // Wrong-length ciphertext marks item damaged instead of hiding or crashing.
        val objFile = File(repo.objectsDirForTest(), imported.objectFileName())
        objFile.appendBytes(byteArrayOf(0x00))
        val damagedWrongLen = (repo.listDashboardItems(session) as VaultOperationResult.Success).value.single()
        assertEquals(VaultItemIntegrity.WRONG_LENGTH, damagedWrongLen.integrity)
        assertTrue(damagedWrongLen.isDamaged)

        // Missing ciphertext marks item damaged.
        objFile.delete()
        val damagedMissing = (repo.listDashboardItems(session) as VaultOperationResult.Success).value.single()
        assertEquals(VaultItemIntegrity.MISSING_FILE, damagedMissing.integrity)
        assertTrue(damagedMissing.isDamaged)

        // Delete removes index entry even if file is already missing.
        val delRes = repo.deleteItem(session, imported.objectFileName())
        assertTrue(delRes is VaultOperationResult.Success)
        val afterDelete = (repo.listDashboardItems(session) as VaultOperationResult.Success).value
        assertTrue(afterDelete.isEmpty())

        // Oversized stream rejected by actual bytes read, leaving no .partial file and empty index.
        val oversized = object : InputStream() {
          private val pdfHeader = "%PDF-1.7\n".toByteArray(Charsets.UTF_8)
          private var remaining = VaultConstants.MAX_IMPORT_FILE_BYTES + 1024L
          private var headerSent = false
          override fun read(): Int {
            val b = ByteArray(1)
            return if (read(b, 0, 1) == -1) -1 else b[0].toInt() and 0xFF
          }
          override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!headerSent) {
              headerSent = true
              System.arraycopy(pdfHeader, 0, b, off, pdfHeader.size)
              remaining -= pdfHeader.size
              return pdfHeader.size
            }
            if (remaining <= 0L) return -1
            val n = minOf(len.toLong(), remaining).toInt()
            b.fill(0x30, off, off + n)
            remaining -= n
            return n
          }
        }
        val tooLargeRes = repo.importDocumentStream(
          session = session,
          inputStream = oversized,
          rawDisplayName = "huge.pdf",
          reportedMimeType = "application/pdf",
        )
        assertEquals(VaultOperationResult.Failure(VaultError.FILE_TOO_LARGE), tooLargeRes)
        assertTrue(repo.objectsDirForTest().listFiles().orEmpty().none { it.name.endsWith(".partial") })
        assertTrue((repo.listDashboardItems(session) as VaultOperationResult.Success).value.isEmpty())
      } finally {
        session.lock()
      }
    } finally {
      pass.fill('\u0000')
      tempDir.deleteRecursively()
    }
  }
}
