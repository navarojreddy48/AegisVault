package com.aegisvault.app.vault

import com.aegisvault.app.crypto.MemoryWipe
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Standard PDF password protection with AES-256 (ISO 32000-2, revision 6), so ordinary PDF readers
 * can open the file. This protects only a shared copy and is separate from the vault's encryption.
 */
class PdfEncryption(password: String, private val random: SecureRandom = SecureRandom()) {
  private val fileKey = randomBytes(32)
  val fileId: ByteArray = randomBytes(16)
  private val u: ByteArray
  private val ue: ByteArray
  private val o: ByteArray
  private val oe: ByteArray
  private val perms: ByteArray

  init {
    require(isAllowed(password))
    val user = password.toByteArray(Charsets.US_ASCII)
    // Nobody needs an owner password, so it is random and never shown.
    val owner = randomBytes(32)
    try {
      val userSalts = randomBytes(16)
      u = hash(user, userSalts.copyOfRange(0, 8), EMPTY) + userSalts
      ue = cbcNoPadding(hash(user, userSalts.copyOfRange(8, 16), EMPTY), ByteArray(16), fileKey)
      val ownerSalts = randomBytes(16)
      o = hash(owner, ownerSalts.copyOfRange(0, 8), u) + ownerSalts
      oe = cbcNoPadding(hash(owner, ownerSalts.copyOfRange(8, 16), u), ByteArray(16), fileKey)
      val block = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(PERMISSIONS).putInt(-1).put("Tadb".toByteArray(Charsets.US_ASCII)).put(randomBytes(4)).array()
      perms = Cipher.getInstance("AES/ECB/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(fileKey, "AES"))
        doFinal(block)
      }
    } finally {
      MemoryWipe.zero(user)
      MemoryWipe.zero(owner)
    }
  }

  /** A stream's encrypted form: a fresh IV, then AES-256-CBC with padding. */
  fun encryptStream(plain: ByteArray): ByteArray {
    val iv = randomBytes(16)
    val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(fileKey, "AES"), IvParameterSpec(iv))
    val out = ByteArray(16 + cipher.getOutputSize(plain.size))
    iv.copyInto(out)
    val written = cipher.doFinal(plain, 0, plain.size, out, 16)
    check(written == out.size - 16)
    return out
  }

  fun dictionary(): String =
    "<< /Filter /Standard /V 5 /R 6 /Length 256 /P $PERMISSIONS /EncryptMetadata true " +
      "/CF << /StdCF << /AuthEvent /DocOpen /CFM /AESV3 /Length 32 >> >> /StmF /StdCF /StrF /StdCF " +
      "/U ${hex(u)} /UE ${hex(ue)} /O ${hex(o)} /OE ${hex(oe)} /Perms ${hex(perms)} >>"

  fun wipe() = MemoryWipe.zero(fileKey)

  private fun randomBytes(size: Int) = ByteArray(size).also(random::nextBytes)

  companion object {
    const val MIN_PASSWORD_CHARS = 8
    const val MAX_PASSWORD_CHARS = 127
    private const val PERMISSIONS = -4
    private val EMPTY = ByteArray(0)

    /** Readers disagree on how to treat accented letters, so only plain keyboard characters are used. */
    fun isAllowed(password: String): Boolean =
      password.length in MIN_PASSWORD_CHARS..MAX_PASSWORD_CHARS && password.all { it in ' '..'~' }

    fun hex(bytes: ByteArray): String = bytes.joinToString("", "<", ">") { "%02X".format(java.util.Locale.US, it) }

    private fun cbcNoPadding(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray =
      Cipher.getInstance("AES/CBC/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        doFinal(data)
      }

    /** Algorithm 2.B of ISO 32000-2. */
    private fun hash(password: ByteArray, salt: ByteArray, userKey: ByteArray): ByteArray {
      var k = MessageDigest.getInstance("SHA-256").digest(password + salt + userKey)
      var round = 0
      while (true) {
        round++
        val part = password + k + userKey
        val input = ByteArray(part.size * 64)
        repeat(64) { part.copyInto(input, it * part.size) }
        val e = cbcNoPadding(k.copyOfRange(0, 16), k.copyOfRange(16, 32), input)
        val name = when ((0 until 16).sumOf { e[it].toInt() and 0xFF } % 3) {
          0 -> "SHA-256"
          1 -> "SHA-384"
          else -> "SHA-512"
        }
        k = MessageDigest.getInstance(name).digest(e)
        if (round >= 64 && (e.last().toInt() and 0xFF) <= round - 32) return k.copyOf(32)
      }
    }
  }
}
