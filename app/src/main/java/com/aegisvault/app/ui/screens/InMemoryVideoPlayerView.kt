package com.aegisvault.app.ui.screens

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface as M3Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.aegisGlassBorderStroke
import com.aegisvault.app.ui.theme.AegisGlassFillMid
import com.aegisvault.app.ui.viewer.VideoPlaybackState
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Renders decrypted video strictly on a [TextureView] inside the existing secure window
 * (never a SurfaceView, so FLAG_SECURE applies). No PiP, casting, media notification,
 * background audio, or thumbnails.
 */
@Composable
fun InMemoryVideoPlayerView(
  state: VideoPlaybackState,
  onAttachSurface: (Surface?) -> Unit,
  onPlayPause: () -> Unit,
  onPause: () -> Unit,
  onSeekTo: (Int) -> Unit,
  onPollPosition: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val view = LocalView.current
  val audioManager = remember(context) {
    context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
  }
  val audioFocusListener = remember(onPause) {
    AudioManager.OnAudioFocusChangeListener { change ->
      if (
        change == AudioManager.AUDIOFOCUS_LOSS ||
        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ||
        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK
      ) {
        onPause()
      }
    }
  }
  val audioFocusRequest = remember(audioFocusListener) {
    AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
      .setAudioAttributes(
        AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_MEDIA)
          .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
          .build(),
      )
      .setOnAudioFocusChangeListener(audioFocusListener)
      .build()
  }

  // Keep screen on ONLY while playing.
  DisposableEffect(view, state.isPlaying) {
    view.keepScreenOn = state.isPlaying
    onDispose {
      view.keepScreenOn = false
    }
  }

  // Hold audio focus and listen for headphone unplug / becoming noisy ONLY while playing.
  DisposableEffect(context, audioManager, audioFocusRequest, state.isPlaying) {
    if (!state.isPlaying) {
      audioManager.abandonAudioFocusRequest(audioFocusRequest)
      return@DisposableEffect onDispose { }
    }
    val granted = audioManager.requestAudioFocus(audioFocusRequest) ==
      AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    if (!granted) {
      onPause()
      return@DisposableEffect onDispose { }
    }
    val noisyReceiver = object : BroadcastReceiver() {
      override fun onReceive(ctx: Context?, intent: Intent?) {
        if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
          onPause()
        }
      }
    }
    ContextCompat.registerReceiver(
      context,
      noisyReceiver,
      IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
      ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    onDispose {
      try {
        context.unregisterReceiver(noisyReceiver)
      } catch (_: IllegalArgumentException) {
      }
      audioManager.abandonAudioFocusRequest(audioFocusRequest)
    }
  }

  // Poll position smoothly while playing.
  LaunchedEffect(state.isPlaying) {
    while (state.isPlaying) {
      delay(250L)
      onPollPosition()
    }
  }

  var activeSurface by remember { mutableStateOf<Surface?>(null) }
  DisposableEffect(Unit) {
    onDispose {
      onAttachSurface(null)
      activeSurface?.release()
      activeSurface = null
    }
  }

  var isDragging by remember { mutableStateOf(false) }
  var dragPositionMs by remember { mutableFloatStateOf(0f) }
  val displayedPositionMs = if (isDragging) dragPositionMs.toInt() else state.positionMs
  val durationMs = state.durationMs.coerceAtLeast(0)
  val seekDescription = stringResource(R.string.item_viewer_video_seek_cd)
  val surfaceDescription = stringResource(R.string.item_viewer_video_surface_cd)

  Column(modifier = modifier.fillMaxSize()) {
    BoxWithConstraints(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
        .background(MaterialTheme.colorScheme.surfaceContainerLowest),
      contentAlignment = Alignment.Center,
    ) {
      val containerW = maxWidth
      val containerH = maxHeight
      val aspect = if (state.videoWidth > 0 && state.videoHeight > 0) {
        state.videoWidth.toFloat() / state.videoHeight.toFloat()
      } else {
        16f / 9f
      }
      val containerAspect = if (containerH.value > 0f) containerW.value / containerH.value else aspect
      val (videoW, videoH) = if (containerAspect > aspect) {
        (containerH * aspect) to containerH
      } else {
        containerW to (containerW / aspect)
      }

      AndroidView(
        factory = { ctx ->
          TextureView(ctx).apply {
            contentDescription = surfaceDescription
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
              override fun onSurfaceTextureAvailable(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int,
              ) {
                activeSurface?.release()
                val created = Surface(surfaceTexture)
                activeSurface = created
                onAttachSurface(created)
              }

              override fun onSurfaceTextureSizeChanged(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int,
              ) = Unit

              override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                onAttachSurface(null)
                activeSurface?.release()
                activeSurface = null
                return true
              }

              override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
            }
          }
        },
        modifier = Modifier
          .width(videoW)
          .height(videoH)
          .testTag("video_texture_view"),
      )

      if (!state.isPrepared) {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.7f)),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            CircularProgressIndicator(
              modifier = Modifier.size(28.dp),
              strokeWidth = 2.5.dp,
              color = MaterialTheme.colorScheme.secondary,
            )
            Text(
              text = stringResource(R.string.item_viewer_video_preparing),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    M3Surface(
      modifier = Modifier.fillMaxWidth(),
      color = AegisGlassFillMid,
      border = aegisGlassBorderStroke(),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Slider(
          value = if (durationMs > 0) displayedPositionMs.coerceIn(0, durationMs).toFloat() else 0f,
          onValueChange = { value ->
            isDragging = true
            dragPositionMs = value
          },
          onValueChangeFinished = {
            onSeekTo(dragPositionMs.toInt())
            isDragging = false
          },
          valueRange = 0f..(durationMs.coerceAtLeast(1).toFloat()),
          enabled = state.isPrepared && durationMs > 0,
          modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = seekDescription }
            .testTag("video_seek_slider"),
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = formatPlaybackTime(displayedPositionMs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("video_elapsed_time"),
          )
          IconButton(
            onClick = onPlayPause,
            enabled = state.isPrepared,
            modifier = Modifier.testTag("video_play_pause_button"),
          ) {
            Icon(
              imageVector = if (state.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
              contentDescription = stringResource(
                if (state.isPlaying) R.string.item_viewer_video_pause else R.string.item_viewer_video_play,
              ),
              tint = MaterialTheme.colorScheme.primary,
            )
          }
          Text(
            text = formatPlaybackTime(durationMs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("video_total_time"),
          )
        }
      }
    }
  }
}

internal fun formatPlaybackTime(milliseconds: Int): String {
  val totalSeconds = (milliseconds / 1000).coerceAtLeast(0)
  val hours = totalSeconds / 3600
  val minutes = (totalSeconds % 3600) / 60
  val seconds = totalSeconds % 60
  return if (hours > 0) {
    String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
  } else {
    String.format(Locale.US, "%d:%02d", minutes, seconds)
  }
}
