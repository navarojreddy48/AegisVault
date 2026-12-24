package com.aegisvault.app.share

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import java.io.FileNotFoundException

/**
 * Non-exported, read-only [ContentProvider] serving a single live in-memory share grant via
 * [StorageManager.openProxyFileDescriptor]. Plaintext is never written to disk, cache, or temp.
 *
 * URI format: `content://<applicationId>.share/<128-bit-hex-token>`
 * Never contains file names, object IDs, or vault types.
 */
class SharedItemProvider : ContentProvider() {
  private val handlerLock = Any()
  private var proxyThread: HandlerThread? = null
  private var proxyHandler: Handler? = null

  override fun onCreate(): Boolean = true

  override fun query(
    uri: Uri,
    projection: Array<out String>?,
    selection: String?,
    selectionArgs: Array<out String>?,
    sortOrder: String?,
  ): Cursor {
    val allowedColumns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
    val requestedColumns = if (projection.isNullOrEmpty()) {
      allowedColumns
    } else {
      projection.filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }
        .toTypedArray()
        .ifEmpty { allowedColumns }
    }
    val cursor = MatrixCursor(requestedColumns, 1)
    val ctx = context ?: return cursor
    val token = extractValidToken(uri, ctx) ?: return cursor
    val meta = ShareGrantStore.getMetadataIfLive(token, ctx) ?: return cursor

    val row = arrayOfNulls<Any>(requestedColumns.size)
    for (i in requestedColumns.indices) {
      row[i] = when (requestedColumns[i]) {
        OpenableColumns.DISPLAY_NAME -> meta.displayName
        OpenableColumns.SIZE -> meta.sizeBytes
        else -> null
      }
    }
    cursor.addRow(row)
    return cursor
  }

  override fun getType(uri: Uri): String? {
    val ctx = context ?: return null
    val token = extractValidToken(uri, ctx) ?: return null
    return ShareGrantStore.getMetadataIfLive(token, ctx)?.mimeType
  }

  override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
    if (mode != "r") {
      throw FileNotFoundException("Not found")
    }
    val ctx = context ?: throw FileNotFoundException("Not found")
    val token = extractValidToken(uri, ctx) ?: throw FileNotFoundException("Not found")
    // Verify the grant is live before opening the proxy descriptor.
    ShareGrantStore.getMetadataIfLive(token, ctx) ?: throw FileNotFoundException("Not found")

    val storageManager = ctx.getSystemService(StorageManager::class.java)
      ?: throw FileNotFoundException("Not found")
    val callback = ShareProxyCallback(token = token, store = ShareGrantStore, context = ctx)
    return try {
      storageManager.openProxyFileDescriptor(
        ParcelFileDescriptor.MODE_READ_ONLY,
        callback,
        getOrStartProxyHandler(),
      )
    } catch (_: Exception) {
      throw FileNotFoundException("Not found")
    }
  }

  override fun insert(uri: Uri, values: ContentValues?): Uri? {
    throw UnsupportedOperationException("Read-only provider")
  }

  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
    throw UnsupportedOperationException("Read-only provider")
  }

  override fun update(
    uri: Uri,
    values: ContentValues?,
    selection: String?,
    selectionArgs: Array<out String>?,
  ): Int {
    throw UnsupportedOperationException("Read-only provider")
  }

  override fun shutdown() {
    synchronized(handlerLock) {
      proxyThread?.quitSafely()
      proxyThread = null
      proxyHandler = null
    }
    super.shutdown()
  }

  private fun extractValidToken(uri: Uri, ctx: android.content.Context): String? {
    if (uri.scheme != "content") return null
    if (uri.authority != ShareGrantStore.providerAuthority(ctx)) return null
    val segments = uri.pathSegments
    if (segments.size != 1) return null
    val token = segments[0]
    return if (ShareGrantStore.isTokenFormatValid(token)) token else null
  }

  private fun getOrStartProxyHandler(): Handler = synchronized(handlerLock) {
    val existing = proxyHandler
    if (existing != null && proxyThread?.isAlive == true) {
      return@synchronized existing
    }
    val thread = HandlerThread("aegis-share-proxy").apply { start() }
    val handler = Handler(thread.looper)
    proxyThread = thread
    proxyHandler = handler
    handler
  }
}
