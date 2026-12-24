package com.aegisvault.app.ui.viewer

import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.view.Surface
import com.aegisvault.app.R
import com.aegisvault.app.crypto.MemoryWipe

data class VideoPlaybackState(
  val isPrepared: Boolean = false,
  val isPlaying: Boolean = false,
  val positionMs: Int = 0,
  val durationMs: Int = 0,
  val videoWidth: Int = 0,
  val videoHeight: Int = 0,
  val errorRes: Int? = null,
)

/**
 * Abstraction over [MediaPlayer] so lifecycle order, late-callback rejection, and error handling
 * can be verified deterministically in JVM unit tests without an emulator or codec hardware.
 */
interface VideoPlayerAdapter {
  fun setDataSource(dataSource: MediaDataSource)
  fun setSurface(surface: Surface?)
  fun setLooping(looping: Boolean)
  fun prepareAsync()
  fun start()
  fun pause()
  fun seekTo(positionMs: Int)
  val isPlaying: Boolean
  val currentPositionMs: Int
  val durationMs: Int
  val videoWidth: Int
  val videoHeight: Int
  fun setOnPreparedListener(listener: (() -> Unit)?)
  fun setOnCompletionListener(listener: (() -> Unit)?)
  fun setOnErrorListener(listener: ((what: Int, extra: Int) -> Boolean)?)
  fun setOnVideoSizeChangedListener(listener: ((width: Int, height: Int) -> Unit)?)
  fun release()
}

class AndroidMediaPlayerAdapter : VideoPlayerAdapter {
  private val player = MediaPlayer().apply {
    setAudioAttributes(
      AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
        .build(),
    )
    isLooping = false
  }

  override fun setDataSource(dataSource: MediaDataSource) {
    player.setDataSource(dataSource)
  }

  override fun setSurface(surface: Surface?) {
    player.setSurface(surface)
  }

  override fun setLooping(looping: Boolean) {
    player.isLooping = looping
  }

  override fun prepareAsync() {
    player.prepareAsync()
  }

  override fun start() {
    player.start()
  }

  override fun pause() {
    player.pause()
  }

  override fun seekTo(positionMs: Int) {
    player.seekTo(positionMs.coerceAtLeast(0))
  }

  override val isPlaying: Boolean
    get() = try {
      player.isPlaying
    } catch (_: IllegalStateException) {
      false
    }

  override val currentPositionMs: Int
    get() = try {
      player.currentPosition.coerceAtLeast(0)
    } catch (_: IllegalStateException) {
      0
    }

  override val durationMs: Int
    get() = try {
      player.duration.coerceAtLeast(0)
    } catch (_: IllegalStateException) {
      0
    }

  override val videoWidth: Int
    get() = try {
      player.videoWidth.coerceAtLeast(0)
    } catch (_: IllegalStateException) {
      0
    }

  override val videoHeight: Int
    get() = try {
      player.videoHeight.coerceAtLeast(0)
    } catch (_: IllegalStateException) {
      0
    }

  override fun setOnPreparedListener(listener: (() -> Unit)?) {
    if (listener == null) {
      player.setOnPreparedListener(null)
    } else {
      player.setOnPreparedListener { listener() }
    }
  }

  override fun setOnCompletionListener(listener: (() -> Unit)?) {
    if (listener == null) {
      player.setOnCompletionListener(null)
    } else {
      player.setOnCompletionListener { listener() }
    }
  }

  override fun setOnErrorListener(listener: ((what: Int, extra: Int) -> Boolean)?) {
    if (listener == null) {
      player.setOnErrorListener(null)
    } else {
      player.setOnErrorListener { _, what, extra -> listener(what, extra) }
    }
  }

  override fun setOnVideoSizeChangedListener(listener: ((width: Int, height: Int) -> Unit)?) {
    if (listener == null) {
      player.setOnVideoSizeChangedListener(null)
    } else {
      player.setOnVideoSizeChangedListener { _, width, height -> listener(width, height) }
    }
  }

  override fun release() {
    player.setOnPreparedListener(null)
    player.setOnCompletionListener(null)
    player.setOnErrorListener(null)
    player.setOnVideoSizeChangedListener(null)
    player.release()
  }
}

/**
 * Manages a single in-memory video playback session with strict shutdown ordering:
 * 1. Release [VideoPlayerAdapter] (at most once)
 * 2. Close [InMemoryVideoDataSource]
 * 3. Zero the decrypted [ByteArray]
 *
 * Generation checks ensure late asynchronous callbacks never touch wiped data or emit stale UI
 * state after closing, locking, or switching items.
 */
class InMemoryVideoController(
  private val playerFactory: () -> VideoPlayerAdapter = { AndroidMediaPlayerAdapter() },
  private val onStateChanged: (VideoPlaybackState) -> Unit,
  private val onPlayingChanged: (Boolean) -> Unit,
  private val dataSourceFactory: (ByteArray) -> InMemoryVideoDataSource = { InMemoryVideoDataSource(it) },
) {
  private val lock = Any()
  private var generation: Long = 0L
  private var player: VideoPlayerAdapter? = null
  private var dataSource: InMemoryVideoDataSource? = null
  private var rawBytes: ByteArray? = null
  private var currentSurface: Surface? = null
  private var state: VideoPlaybackState = VideoPlaybackState()
  private var lastReportedPlaying: Boolean = false

  fun open(bytes: ByteArray) {
    val gen: Long
    val surfaceToAttach: Surface?
    close()
    synchronized(lock) {
      generation += 1L
      gen = generation
      rawBytes = bytes
      surfaceToAttach = currentSurface
      state = VideoPlaybackState()
    }

    val createdDataSource = try {
      dataSourceFactory(bytes)
    } catch (_: OutOfMemoryError) {
      failAndClose(gen, R.string.item_viewer_video_error_memory)
      return
    } catch (_: Throwable) {
      failAndClose(gen, R.string.item_viewer_video_error_unsupported)
      return
    }

    val createdPlayer = try {
      playerFactory()
    } catch (_: OutOfMemoryError) {
      synchronized(lock) {
        if (generation == gen) {
          dataSource = createdDataSource
        } else {
          try {
            createdDataSource.close()
          } catch (_: Throwable) {
          }
          MemoryWipe.zero(bytes)
          return
        }
      }
      failAndClose(gen, R.string.item_viewer_video_error_memory)
      return
    } catch (_: Throwable) {
      synchronized(lock) {
        if (generation == gen) {
          dataSource = createdDataSource
        } else {
          try {
            createdDataSource.close()
          } catch (_: Throwable) {
          }
          MemoryWipe.zero(bytes)
          return
        }
      }
      failAndClose(gen, R.string.item_viewer_video_error_unsupported)
      return
    }

    val attached = synchronized(lock) {
      if (generation == gen) {
        dataSource = createdDataSource
        player = createdPlayer
        true
      } else {
        false
      }
    }
    if (!attached) {
      releaseStrictly(createdPlayer, createdDataSource, bytes)
      return
    }

    createdPlayer.setOnPreparedListener {
      val nextState = synchronized(lock) {
        if (generation != gen || player !== createdPlayer) return@setOnPreparedListener
        val duration = createdPlayer.durationMs
        val width = createdPlayer.videoWidth
        val height = createdPlayer.videoHeight
        val targetPos = state.positionMs.coerceIn(0, duration.coerceAtLeast(0))
        if (targetPos > 0) {
          try {
            createdPlayer.seekTo(targetPos)
          } catch (_: Exception) {
          }
        }
        state = state.copy(
          isPrepared = true,
          isPlaying = false, // Always start paused.
          positionMs = targetPos,
          durationMs = duration,
          videoWidth = width,
          videoHeight = height,
          errorRes = null,
        )
        state
      }
      onStateChanged(nextState)
    }

    createdPlayer.setOnVideoSizeChangedListener { width, height ->
      val nextState = synchronized(lock) {
        if (generation != gen || player !== createdPlayer) return@setOnVideoSizeChangedListener
        state = state.copy(
          videoWidth = width.coerceAtLeast(0),
          videoHeight = height.coerceAtLeast(0),
        )
        state
      }
      onStateChanged(nextState)
    }

    createdPlayer.setOnCompletionListener {
      val nextState: VideoPlaybackState
      val notifyPlayingFalse: Boolean
      synchronized(lock) {
        if (generation != gen || player !== createdPlayer) return@setOnCompletionListener
        state = state.copy(
          isPlaying = false,
          positionMs = state.durationMs,
        )
        nextState = state
        notifyPlayingFalse = lastReportedPlaying
        lastReportedPlaying = false
      }
      if (notifyPlayingFalse) {
        onPlayingChanged(false)
      }
      onStateChanged(nextState)
    }

    createdPlayer.setOnErrorListener { _, _ ->
      val isCurrent = synchronized(lock) {
        generation == gen && player === createdPlayer
      }
      if (isCurrent) {
        failAndClose(gen, R.string.item_viewer_video_error_unsupported)
      }
      true
    }

    try {
      createdPlayer.setLooping(false)
      if (surfaceToAttach != null) {
        createdPlayer.setSurface(surfaceToAttach)
      }
      createdPlayer.setDataSource(createdDataSource)
      createdPlayer.prepareAsync()
      onStateChanged(synchronized(lock) { state })
    } catch (_: OutOfMemoryError) {
      failAndClose(gen, R.string.item_viewer_video_error_memory)
    } catch (_: Throwable) {
      failAndClose(gen, R.string.item_viewer_video_error_unsupported)
    }
  }

  fun attachSurface(surface: Surface?) {
    val activePlayer: VideoPlayerAdapter?
    val shouldUpdatePosition: Boolean
    synchronized(lock) {
      currentSurface = surface
      activePlayer = player
      shouldUpdatePosition = activePlayer != null && surface == null && state.isPrepared
      if (shouldUpdatePosition) {
        state = state.copy(positionMs = activePlayer!!.currentPositionMs.coerceAtLeast(0))
      }
    }
    try {
      activePlayer?.setSurface(surface)
    } catch (_: Exception) {
    }
  }

  fun togglePlayPause(): Boolean {
    val shouldPlay = synchronized(lock) { !state.isPlaying }
    if (shouldPlay) start() else pause()
    return shouldPlay
  }

  fun start() {
    val activePlayer: VideoPlayerAdapter
    val nextState: VideoPlaybackState
    val notifyPlaying: Boolean
    val gen: Long
    synchronized(lock) {
      val p = player ?: return
      if (!state.isPrepared || state.errorRes != null) return
      gen = generation
      activePlayer = p
      try {
        activePlayer.start()
      } catch (_: OutOfMemoryError) {
        // Handle outside lock below.
        return failStartOutsideLock(gen, R.string.item_viewer_video_error_memory)
      } catch (_: Throwable) {
        return failStartOutsideLock(gen, R.string.item_viewer_video_error_unsupported)
      }
      state = state.copy(isPlaying = true)
      nextState = state
      notifyPlaying = !lastReportedPlaying
      lastReportedPlaying = true
    }
    if (notifyPlaying) {
      onPlayingChanged(true)
    }
    onStateChanged(nextState)
  }

  private fun failStartOutsideLock(expectedGen: Long, errorRes: Int) {
    failAndClose(expectedGen, errorRes)
  }

  fun pause() {
    val nextState: VideoPlaybackState
    val notifyPlayingFalse: Boolean
    synchronized(lock) {
      val p = player
      if (p != null && state.isPrepared) {
        try {
          if (p.isPlaying || state.isPlaying) {
            p.pause()
          }
          state = state.copy(
            isPlaying = false,
            positionMs = p.currentPositionMs.coerceAtLeast(0),
          )
        } catch (_: Exception) {
          state = state.copy(isPlaying = false)
        }
      } else {
        state = state.copy(isPlaying = false)
      }
      nextState = state
      notifyPlayingFalse = lastReportedPlaying
      lastReportedPlaying = false
    }
    if (notifyPlayingFalse) {
      onPlayingChanged(false)
    }
    onStateChanged(nextState)
  }

  fun seekTo(positionMs: Int) {
    val nextState: VideoPlaybackState
    synchronized(lock) {
      val p = player ?: return
      if (!state.isPrepared || state.errorRes != null) return
      val clamped = positionMs.coerceIn(0, state.durationMs.coerceAtLeast(0))
      try {
        p.seekTo(clamped)
      } catch (_: Exception) {
        return
      }
      state = state.copy(positionMs = clamped)
      nextState = state
    }
    onStateChanged(nextState)
  }

  fun pollPosition() {
    val nextState = synchronized(lock) {
      val p = player ?: return
      if (!state.isPrepared || !state.isPlaying) return
      val pos = p.currentPositionMs.coerceIn(0, state.durationMs.coerceAtLeast(0))
      if (pos == state.positionMs) return
      state = state.copy(positionMs = pos)
      state
    }
    onStateChanged(nextState)
  }

  fun currentState(): VideoPlaybackState = synchronized(lock) { state }

  fun close() {
    val playerToRelease: VideoPlayerAdapter?
    val dataSourceToClose: InMemoryVideoDataSource?
    val bytesToWipe: ByteArray?
    val notifyPlayingFalse: Boolean
    synchronized(lock) {
      generation += 1L
      playerToRelease = player
      dataSourceToClose = dataSource
      bytesToWipe = rawBytes
      player = null
      dataSource = null
      rawBytes = null
      state = VideoPlaybackState()
      notifyPlayingFalse = lastReportedPlaying
      lastReportedPlaying = false
    }
    if (notifyPlayingFalse) {
      onPlayingChanged(false)
    }
    releaseStrictly(playerToRelease, dataSourceToClose, bytesToWipe)
  }

  private fun failAndClose(expectedGen: Long, errorRes: Int) {
    val playerToRelease: VideoPlayerAdapter?
    val dataSourceToClose: InMemoryVideoDataSource?
    val bytesToWipe: ByteArray?
    val notifyPlayingFalse: Boolean
    val errorState: VideoPlaybackState
    synchronized(lock) {
      if (generation != expectedGen) return
      generation += 1L
      playerToRelease = player
      dataSourceToClose = dataSource
      bytesToWipe = rawBytes
      player = null
      dataSource = null
      rawBytes = null
      errorState = VideoPlaybackState(errorRes = errorRes)
      state = errorState
      notifyPlayingFalse = lastReportedPlaying
      lastReportedPlaying = false
    }
    if (notifyPlayingFalse) {
      onPlayingChanged(false)
    }
    releaseStrictly(playerToRelease, dataSourceToClose, bytesToWipe)
    onStateChanged(errorState)
  }

  private fun releaseStrictly(
    playerToRelease: VideoPlayerAdapter?,
    dataSourceToClose: InMemoryVideoDataSource?,
    bytesToWipe: ByteArray?,
  ) {
    // 1. Release MediaPlayer first so it stops reading from the data source.
    if (playerToRelease != null) {
      try {
        playerToRelease.setOnPreparedListener(null)
        playerToRelease.setOnCompletionListener(null)
        playerToRelease.setOnErrorListener(null)
        playerToRelease.setOnVideoSizeChangedListener(null)
        playerToRelease.release()
      } catch (_: Throwable) {
      }
    }
    // 2. Close MediaDataSource.
    if (dataSourceToClose != null) {
      try {
        dataSourceToClose.close()
      } catch (_: Throwable) {
      }
    }
    // 3. Guarantee decrypted bytes are wiped even if dataSource was never created or threw.
    if (bytesToWipe != null) {
      MemoryWipe.zero(bytesToWipe)
    }
  }
}
