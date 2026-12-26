package com.aegisvault.app.share

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.vault.ItemNameSanitizer
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ShareGrantMetadata(
  val displayName: String,
  val mimeType: String,
  val sizeBytes: Long,
)

data class CreatedShareGrant(
  val token: String,
  val displayName: String,
  val mimeType: String,
  val sizeBytes: Long,
  val deadlineElapsedMs: Long,
  val uri: Uri?,
)

/**
 * Process-wide, strictly in-memory store holding at most ONE active share grant.
 *
 * Security invariants:
 * - Holds NO vault key, DEK, [com.aegisvault.app.vault.VaultSession], or repository reference.
 * - Plaintext bytes are wiped with [MemoryWipe.zero] inside the same lock whenever a grant is
 *   replaced, ended, or reaches its 5-minute deadline.
 * - Each grant ends itself: a timer at its deadline, and its own screen-off receiver registered
 *   with the application context, so neither depends on an open activity.
 * - [isGrantActive] exposes ONLY whether a grant exists — never the file name, MIME type, or bytes.
 * - Reads and zeroing are serialized under [lock], so a read racing with ending a grant either
 *   returns exact bytes or [READ_UNAVAILABLE], never zeroed bytes.
 */
object ShareGrantStore {
  const val GRANT_TTL_MS: Long = 5L * 60L * 1000L
  const val READ_UNAVAILABLE: Int = -1
  private const val TOKEN_BYTES = 16 // 128-bit random token
  private const val TOKEN_HEX_LENGTH = TOKEN_BYTES * 2
  private const val FALLBACK_DISPLAY_NAME = "shared-item"
  private const val FALLBACK_MIME_TYPE = "application/octet-stream"

  private class ActiveGrant(
    val tokenBytes: ByteArray,
    val bytes: ByteArray,
    val displayName: String,
    val mimeType: String,
    val deadlineElapsedMs: Long,
    val uriString: String?,
    val appContext: Context?,
  ) {
    /** Ends this grant only, so an old timer or receiver can never end a newer one. */
    val expiryTimer = Runnable { endIfCurrent(this) }
    val screenOffReceiver = object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action == Intent.ACTION_SCREEN_OFF) endIfCurrent(this@ActiveGrant)
      }
    }

    fun wipe() {
      MemoryWipe.zero(bytes)
      MemoryWipe.zero(tokenBytes)
    }
  }

  private val lock = Any()
  private val mainHandler = Handler(Looper.getMainLooper())
  private val secureRandom = SecureRandom()

  @Volatile
  private var clockMs: () -> Long = { SystemClock.elapsedRealtime() }

  private var activeGrant: ActiveGrant? = null

  private val _isGrantActive = MutableStateFlow(false)
  val isGrantActive: StateFlow<Boolean> = _isGrantActive.asStateFlow()

  fun providerAuthority(context: Context): String = "${context.packageName}.share"

  fun buildShareUri(authority: String, token: String): Uri =
    Uri.Builder()
      .scheme("content")
      .authority(authority)
      .appendPath(token)
      .build()

  fun isTokenFormatValid(token: String?): Boolean {
    if (token == null || token.length != TOKEN_HEX_LENGTH) return false
    for (ch in token) {
      val valid = (ch in '0'..'9') || (ch in 'a'..'f')
      if (!valid) return false
    }
    return true
  }

  /**
   * Atomically replaces any existing grant (wiping its bytes) and installs a new grant taking
   * ownership of [plaintextBytes]. If anything fails before installation, [plaintextBytes] is
   * zeroed immediately.
   */
  fun createGrantTakeOwnership(
    plaintextBytes: ByteArray,
    rawName: String?,
    mimeType: String?,
    authority: String? = null,
    context: Context? = null,
  ): CreatedShareGrant {
    var installed = false
    val replaced: ActiveGrant?
    val grant: ActiveGrant
    val created: CreatedShareGrant
    try {
      val tokenRaw = ByteArray(TOKEN_BYTES)
      secureRandom.nextBytes(tokenRaw)
      val token = toLowerHex(tokenRaw)
      val tokenAscii = token.toByteArray(Charsets.US_ASCII)
      MemoryWipe.zero(tokenRaw)

      val safeName = ItemNameSanitizer.sanitize(rawName, FALLBACK_DISPLAY_NAME)
      val safeMime = mimeType?.trim()?.takeIf { it.isNotEmpty() } ?: FALLBACK_MIME_TYPE
      val shareUri = authority?.let { buildShareUri(it, token) }

      val deadline = clockMs() + GRANT_TTL_MS
      grant = ActiveGrant(
        tokenBytes = tokenAscii,
        bytes = plaintextBytes,
        displayName = safeName,
        mimeType = safeMime,
        deadlineElapsedMs = deadline,
        uriString = shareUri?.toString(),
        appContext = context?.applicationContext,
      )
      created = CreatedShareGrant(
        token = token,
        displayName = safeName,
        mimeType = safeMime,
        sizeBytes = plaintextBytes.size.toLong(),
        deadlineElapsedMs = deadline,
        uri = shareUri,
      )
      // Registered first, so there is no moment when a live grant could miss the screen going off.
      registerScreenOff(grant)
      synchronized(lock) {
        replaced = activeGrant
        replaced?.wipe()
        activeGrant = grant
        installed = true
        _isGrantActive.value = true
        // Android may delay this while the app is frozen, so every read also checks the deadline.
        mainHandler.postDelayed(grant.expiryTimer, GRANT_TTL_MS)
      }
    } finally {
      if (!installed) {
        MemoryWipe.zero(plaintextBytes)
      }
    }
    finishEnded(replaced, context)
    return created
  }

  /**
   * Returns metadata if [token] matches the current live, non-expired grant; otherwise null.
   * If an active grant has expired, it is wiped and cleared immediately.
   */
  fun getMetadataIfLive(
    token: String?,
    context: Context? = null,
  ): ShareGrantMetadata? {
    if (!isTokenFormatValid(token)) {
      checkExpiry(context)
      return null
    }
    val candidate = token!!.toByteArray(Charsets.US_ASCII)
    val expired: ActiveGrant?
    val meta: ShareGrantMetadata?
    synchronized(lock) {
      expired = expireIfNeededLocked(clockMs())
      val grant = activeGrant
      meta = if (grant != null && MessageDigest.isEqual(grant.tokenBytes, candidate)) {
        ShareGrantMetadata(
          displayName = grant.displayName,
          mimeType = grant.mimeType,
          sizeBytes = grant.bytes.size.toLong(),
        )
      } else {
        null
      }
    }
    finishEnded(expired, context)
    return meta
  }

  fun getSizeIfLive(
    token: String?,
    context: Context? = null,
  ): Long? = getMetadataIfLive(token, context)?.sizeBytes

  /**
   * Copies up to [size] bytes starting at [offset] into [dest] starting at index 0.
   * Returns:
   * - `0` when [offset] is at or past EOF for a live grant
   * - `1..size` for bytes copied from a live grant
   * - [READ_UNAVAILABLE] when the token is unknown, malformed, ended, replaced, or expired.
   */
  fun readIfLive(
    token: String?,
    offset: Long,
    size: Int,
    dest: ByteArray,
    context: Context? = null,
  ): Int {
    if (offset < 0L || size < 0 || size > dest.size) {
      return READ_UNAVAILABLE
    }
    if (!isTokenFormatValid(token)) {
      checkExpiry(context)
      return READ_UNAVAILABLE
    }
    val candidate = token!!.toByteArray(Charsets.US_ASCII)
    val expired: ActiveGrant?
    val result: Int
    synchronized(lock) {
      expired = expireIfNeededLocked(clockMs())
      val grant = activeGrant
      if (grant == null || !MessageDigest.isEqual(grant.tokenBytes, candidate)) {
        result = READ_UNAVAILABLE
      } else if (offset >= grant.bytes.size.toLong()) {
        result = 0
      } else if (size == 0) {
        result = 0
      } else {
        val available = grant.bytes.size.toLong() - offset
        val toCopy = minOf(size.toLong(), available).toInt()
        System.arraycopy(grant.bytes, offset.toInt(), dest, 0, toCopy)
        result = toCopy
      }
    }
    finishEnded(expired, context)
    return result
  }

  /**
   * Checks whether an active grant has passed its deadline and wipes it if so.
   * Returns `true` if a grant expired and was ended.
   */
  fun checkExpiry(context: Context? = null): Boolean {
    val expired: ActiveGrant?
    synchronized(lock) {
      expired = expireIfNeededLocked(clockMs())
    }
    finishEnded(expired, context)
    return expired != null
  }

  /**
   * Ends the current grant (if any), zeroes its plaintext bytes under the lock, and revokes the
   * read URI permission if a [context] is available.
   */
  fun endGrant(context: Context? = null): Boolean {
    val ended: ActiveGrant?
    synchronized(lock) {
      ended = activeGrant
      ended?.wipe()
      activeGrant = null
      _isGrantActive.value = false
    }
    finishEnded(ended, context)
    return ended != null
  }

  private fun endIfCurrent(grant: ActiveGrant) {
    synchronized(lock) {
      if (activeGrant !== grant) return
      grant.wipe()
      activeGrant = null
      _isGrantActive.value = false
    }
    finishEnded(grant, null)
  }

  private fun registerScreenOff(grant: ActiveGrant) {
    val context = grant.appContext ?: return
    val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      context.registerReceiver(grant.screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    } else {
      @Suppress("UnspecifiedRegisterReceiverFlag")
      context.registerReceiver(grant.screenOffReceiver, filter)
    }
  }

  /** Stops the timer and receiver of a grant that is already wiped, and revokes its link. */
  private fun finishEnded(grant: ActiveGrant?, context: Context?) {
    if (grant == null) return
    mainHandler.removeCallbacks(grant.expiryTimer)
    try {
      grant.appContext?.unregisterReceiver(grant.screenOffReceiver)
    } catch (_: IllegalArgumentException) {
      // Already unregistered.
    }
    revokeUriQuietly(context ?: grant.appContext, grant.uriString)
  }

  internal fun setClockForTesting(customClockMs: () -> Long) {
    synchronized(lock) {
      clockMs = customClockMs
    }
  }

  internal fun resetClockForTesting() {
    synchronized(lock) {
      clockMs = { SystemClock.elapsedRealtime() }
    }
  }

  internal fun snapshotRawBytesForTesting(): ByteArray? = synchronized(lock) {
    activeGrant?.bytes
  }

  private fun expireIfNeededLocked(nowMs: Long): ActiveGrant? {
    val grant = activeGrant ?: return null
    if (nowMs < grant.deadlineElapsedMs) return null
    grant.wipe()
    activeGrant = null
    _isGrantActive.value = false
    return grant
  }

  private fun revokeUriQuietly(context: Context?, uriString: String?) {
    if (context == null || uriString == null) return
    try {
      context.revokeUriPermission(Uri.parse(uriString), Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (_: Exception) {
      // Best-effort revocation; store has already wiped and invalidated the token.
    }
  }

  private fun toLowerHex(bytes: ByteArray): String {
    val hexChars = "0123456789abcdef"
    val out = CharArray(bytes.size * 2)
    for (i in bytes.indices) {
      val v = bytes[i].toInt() and 0xFF
      out[i * 2] = hexChars[v ushr 4]
      out[i * 2 + 1] = hexChars[v and 0x0F]
    }
    return String(out)
  }
}
