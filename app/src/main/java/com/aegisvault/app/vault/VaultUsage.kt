package com.aegisvault.app.vault

import com.aegisvault.app.crypto.CryptoErrorReason
import com.aegisvault.app.crypto.CryptoResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException

/**
 * Binary codec for `<vaultDir>/usage` plaintext payload.
 *
 * Stores strictly `(objectId, lastUsedEpochMs)` pairs for "Recently used" sorting.
 * Contains no names, MIME types, or user content.
 *
 * Layout (big-endian):
 * - magic: 4 bytes ("AVUS")
 * - formatVersion: uint32 (1)
 * - entryCount: uint32 (0..MAX_ITEM_COUNT)
 * - entries[entryCount]:
 *   - objectIdLen: uint32 (must equal 16)
 *   - objectId: 16 raw bytes (unique)
 *   - lastUsedEpochMs: int64 (>= 0)
 */
data class VaultUsage(
  val entries: Map<String, Long>,
) {
  fun encode(): ByteArray {
    if (entries.size > VaultConstants.MAX_ITEM_COUNT) {
      throw IllegalArgumentException("Usage entry count exceeds vault limit.")
    }
    val baos = ByteArrayOutputStream(12 + entries.size * ENTRY_BYTES)
    DataOutputStream(baos).use { out ->
      out.write(VaultConstants.USAGE_MAGIC)
      out.writeInt(VaultConstants.FORMAT_VERSION)
      out.writeInt(entries.size)
      for ((objectIdHex, lastUsedMs) in entries) {
        val objectId = parseHexObjectId(objectIdHex)
          ?: throw IllegalArgumentException("Invalid object ID in usage map.")
        if (lastUsedMs < 0L) {
          throw IllegalArgumentException("Negative usage timestamp.")
        }
        out.writeInt(objectId.size)
        out.write(objectId)
        out.writeLong(lastUsedMs)
      }
    }
    return baos.toByteArray()
  }

  companion object {
    private const val ENTRY_BYTES = 4 + VaultConstants.OBJECT_ID_BYTES + 8
    private const val HEX_CHARS = "0123456789abcdef"

    fun decode(bytes: ByteArray): CryptoResult<VaultUsage> {
      if (bytes.isEmpty() || bytes.size > VaultConstants.MAX_USAGE_FILE_BYTES) {
        return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      }
      return try {
        val stream = ByteArrayInputStream(bytes)
        DataInputStream(stream).use { input ->
          val magic = ByteArray(VaultConstants.USAGE_MAGIC.size)
          input.readFully(magic)
          if (!magic.contentEquals(VaultConstants.USAGE_MAGIC)) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val version = input.readInt()
          if (version != VaultConstants.FORMAT_VERSION) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val entryCount = input.readInt()
          if (entryCount < 0 || entryCount > VaultConstants.MAX_ITEM_COUNT) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          if (entryCount.toLong() * ENTRY_BYTES > stream.available().toLong()) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val entries = LinkedHashMap<String, Long>(entryCount)
          for (i in 0 until entryCount) {
            val objectIdLen = input.readInt()
            if (objectIdLen != VaultConstants.OBJECT_ID_BYTES) {
              return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            }
            val objectId = ByteArray(objectIdLen)
            input.readFully(objectId)
            val lastUsedMs = input.readLong()
            if (lastUsedMs < 0L) {
              return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            }
            val hex = toHexLower(objectId)
            if (entries.containsKey(hex)) {
              return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            }
            entries[hex] = lastUsedMs
          }

          if (stream.available() != 0) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          CryptoResult.Success(VaultUsage(entries = entries))
        }
      } catch (_: EOFException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      } catch (_: IOException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      } catch (_: IllegalArgumentException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      }
    }

    internal fun toHexLower(bytes: ByteArray): String {
      val sb = StringBuilder(bytes.size * 2)
      for (b in bytes) {
        val v = b.toInt() and 0xFF
        sb.append(HEX_CHARS[v ushr 4])
        sb.append(HEX_CHARS[v and 0x0F])
      }
      return sb.toString()
    }

    internal fun parseHexObjectId(hex: String): ByteArray? {
      val expectedLen = VaultConstants.OBJECT_ID_BYTES * 2
      if (hex.length != expectedLen) return null
      val out = ByteArray(VaultConstants.OBJECT_ID_BYTES)
      for (i in 0 until VaultConstants.OBJECT_ID_BYTES) {
        val hi = hexDigit(hex[i * 2])
        val lo = hexDigit(hex[i * 2 + 1])
        if (hi < 0 || lo < 0) return null
        out[i] = ((hi shl 4) or lo).toByte()
      }
      return out
    }

    private fun hexDigit(c: Char): Int = when (c) {
      in '0'..'9' -> c - '0'
      in 'a'..'f' -> c - 'a' + 10
      in 'A'..'F' -> c - 'A' + 10
      else -> -1
    }
  }
}
