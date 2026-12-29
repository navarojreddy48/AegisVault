package com.aegisvault.app.platform

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException
import java.io.InputStream

/** Deletes a file the user imported, but only after its vault copy was proved to be identical. */
class OriginalRemover(
  private val deleteDocument: (ContentResolver, Uri) -> Boolean = DocumentsContract::deleteDocument,
) {
  /**
   * [vaultCopy] must have been read back from the vault just now. Returns true only if the original
   * still has exactly the same content and its storage app reports that it was deleted.
   */
  fun removeIfSame(resolver: ContentResolver, original: Uri, vaultCopy: ByteArray): Boolean = try {
    hasSameContent(resolver, original, vaultCopy) && deleteDocument(resolver, original)
  } catch (_: IOException) {
    false
  } catch (_: RuntimeException) {
    // The storage app may not allow deleting, or may have failed. The original is still there.
    false
  }

  private fun hasSameContent(resolver: ContentResolver, original: Uri, vaultCopy: ByteArray): Boolean {
    val input = resolver.openInputStream(original) ?: return false
    val buffer = ByteArray(64 * 1024)
    return try {
      input.use { matches(it, buffer, vaultCopy) }
    } finally {
      buffer.fill(0)
    }
  }

  private fun matches(input: InputStream, buffer: ByteArray, vaultCopy: ByteArray): Boolean {
    var position = 0
    while (true) {
      val count = input.read(buffer)
      if (count == -1) return position == vaultCopy.size
      if (count > vaultCopy.size - position) return false
      for (i in 0 until count) if (buffer[i] != vaultCopy[position + i]) return false
      position += count
    }
  }
}
