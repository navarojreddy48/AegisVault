package com.aegisvault.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Print
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.runtime.rememberUpdatedState
import kotlin.math.abs
import android.graphics.Bitmap
import android.view.Surface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisSimpleDialog
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.ExportDialogsHost
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.components.GlassCard
import com.aegisvault.app.ui.components.GlassDialogSurfaceModifier
import com.aegisvault.app.ui.components.aegisGlassBorderStroke
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.theme.AegisGlassFillMid
import com.aegisvault.app.ui.theme.AegisOpaqueSurface
import com.aegisvault.app.ui.viewer.PageSource
import com.aegisvault.app.ui.viewmodel.ItemViewerUiState
import com.aegisvault.app.ui.viewmodel.ViewerContent
import com.aegisvault.app.vault.ByteSizeFormatter
import com.aegisvault.app.vault.VaultItemType

@Composable
fun ItemViewerScreen(
  uiState: ItemViewerUiState,
  vaultLabel: String? = null,
  onNavigateBack: () -> Unit,
  onLockVault: () -> Unit,
  onSelectPdfPage: (Int) -> Unit,
  onEditNoteClick: () -> Unit,
  onRequestExport: () -> Unit,
  onRequestShare: () -> Unit = {},
  onContinueExportWarning: () -> Unit,
  onExportPassphraseChange: (String) -> Unit,
  onToggleExportPassphraseVisibility: () -> Unit,
  onSubmitExportReauth: () -> Unit,
  onDismissExportDialog: () -> Unit,
  onDismissExportStatus: () -> Unit,
  onAttachVideoSurface: (Surface?) -> Unit = {},
  onToggleVideoPlayPause: () -> Unit = {},
  onPauseVideo: () -> Unit = {},
  onSeekVideo: (Int) -> Unit = {},
  onPollVideoPosition: () -> Unit = {},
  photoIndex: Int = -1,
  photoCount: Int = 0,
  onSelectPhoto: (Int) -> Unit = {},
  onShowDetails: () -> Unit = {},
  onOpenHideDetails: () -> Unit = {},
  hideDetailsActions: HideDetailsActions = HideDetailsActions(),
  onRequestPrint: () -> Unit = {},
  onRequestPasswordPdf: () -> Unit = {},
  /** Someone else is holding the phone: nothing but this item can be reached until the vault locks. */
  isShowingOnly: Boolean = false,
  onStartShowingOnly: () -> Unit = {},
) {
  var askShowOnly by remember { mutableStateOf(false) }
  var askFinish by remember { mutableStateOf(false) }
  val goBack = { if (isShowingOnly) askFinish = true else onNavigateBack() }
  BackHandler(enabled = isShowingOnly) { askFinish = true }
  val photo = uiState.content as? ViewerContent.ImageContent
  if (uiState.hideDetails != null && photo != null) {
    HideDetailsScreen(photo.bitmap, uiState.hideDetails, hideDetailsActions, onLockVault)
    return
  }
  val inPhotoSeries = !isShowingOnly && photoCount > 1 && photoIndex in 0 until photoCount
  var menuExpanded by remember { mutableStateOf(false) }
  val topTitle = when {
    isShowingOnly -> stringResource(R.string.show_only_active)
    uiState.item != null && vaultLabel != null -> "${uiState.item.name} · $vaultLabel"
    uiState.item != null -> uiState.item.name
    vaultLabel != null -> stringResource(R.string.item_viewer_title_vault, vaultLabel)
    else -> stringResource(R.string.item_viewer_title)
  }

  if (askShowOnly) {
    AegisSimpleDialog(
      title = stringResource(R.string.show_only_action),
      body = stringResource(R.string.show_only_body),
      confirmLabel = stringResource(R.string.show_only_start),
      onConfirm = {
        askShowOnly = false
        onStartShowingOnly()
      },
      onDismiss = { askShowOnly = false },
    )
  }
  if (askFinish) {
    AegisSimpleDialog(
      title = stringResource(R.string.show_only_finish_title),
      body = stringResource(R.string.show_only_finish_body),
      confirmLabel = stringResource(R.string.show_only_finish),
      onConfirm = onLockVault,
      onDismiss = { askFinish = false },
    )
  }

  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        AegisTopAppBar(
          title = topTitle,
          onNavigateBack = goBack,
          onLockClick = onLockVault,
          extraActions = {
            if (uiState.item != null && !isShowingOnly) {
              Box {
                IconButton(
                  onClick = { menuExpanded = true },
                  modifier = Modifier.testTag("viewer_more_menu_button"),
                ) {
                  Icon(
                    imageVector = Icons.Outlined.MoreVert,
                    contentDescription = stringResource(R.string.item_viewer_more_actions),
                  )
                }
                DropdownMenu(
                  expanded = menuExpanded,
                  onDismissRequest = { menuExpanded = false },
                  containerColor = AegisDialogSurface,
                  modifier = GlassDialogSurfaceModifier(MaterialTheme.shapes.medium),
                ) {
                  if (uiState.item.type == VaultItemType.NOTE) {
                    DropdownMenuItem(
                      text = { Text(stringResource(R.string.item_viewer_action_edit_note)) },
                      leadingIcon = { Icon(Icons.Outlined.EditNote, contentDescription = null) },
                      onClick = {
                        menuExpanded = false
                        onEditNoteClick()
                      },
                    )
                  }
                  if (uiState.content !is ViewerContent.Error) {
                    DropdownMenuItem(
                      text = { Text(stringResource(R.string.share_action)) },
                      leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                      onClick = {
                        menuExpanded = false
                        onPauseVideo()
                        onRequestShare()
                      },
                      modifier = Modifier.testTag("viewer_share_action"),
                    )
                  }
                  if (uiState.content !is ViewerContent.Error && uiState.content !is ViewerContent.Empty) {
                    DropdownMenuItem(
                      text = { Text(stringResource(R.string.show_only_action)) },
                      leadingIcon = { Icon(Icons.Outlined.PhoneAndroid, contentDescription = null) },
                      onClick = {
                        menuExpanded = false
                        askShowOnly = true
                      },
                      modifier = Modifier.testTag("viewer_show_only_action"),
                    )
                  }
                  if (PageSource.of(uiState.item) != null && uiState.content !is ViewerContent.Error) {
                    DropdownMenuItem(
                      text = { Text(stringResource(R.string.pdf_password_action)) },
                      leadingIcon = { Icon(Icons.Outlined.PictureAsPdf, contentDescription = null) },
                      onClick = {
                        menuExpanded = false
                        onRequestPasswordPdf()
                      },
                      modifier = Modifier.testTag("viewer_password_pdf_action"),
                    )
                    DropdownMenuItem(
                      text = { Text(stringResource(R.string.print_action)) },
                      leadingIcon = { Icon(Icons.Outlined.Print, contentDescription = null) },
                      onClick = {
                        menuExpanded = false
                        onRequestPrint()
                      },
                      modifier = Modifier.testTag("viewer_print_action"),
                    )
                  }
                  if (photo != null) {
                    DropdownMenuItem(
                      text = { Text(stringResource(R.string.hide_details_action)) },
                      leadingIcon = { Icon(Icons.Outlined.VisibilityOff, contentDescription = null) },
                      onClick = {
                        menuExpanded = false
                        onOpenHideDetails()
                      },
                      modifier = Modifier.testTag("viewer_hide_details_action"),
                    )
                  }
                  DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_details)) },
                    leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                    onClick = {
                      menuExpanded = false
                      onShowDetails()
                    },
                    modifier = Modifier.testTag("viewer_details_action"),
                  )
                  DropdownMenuItem(
                    text = { Text(stringResource(R.string.export_action)) },
                    leadingIcon = { Icon(Icons.Outlined.FileDownload, contentDescription = null) },
                    onClick = {
                      menuExpanded = false
                      onRequestExport()
                    },
                  )
                }
              }
            }
          },
        )
      },
    ) { innerPadding ->
      DisableSelection {
        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
        ) {
          uiState.export.statusMessageRes?.let { msgRes ->
            val isError = uiState.export.statusIsError
            Surface(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
              shape = MaterialTheme.shapes.medium,
              color = if (isError) {
                MaterialTheme.colorScheme.errorContainer
              } else {
                MaterialTheme.colorScheme.secondaryContainer
              },
              border = if (isError) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
              } else {
                aegisGlassBorderStroke()
              },
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Icon(
                  imageVector = if (isError) Icons.Outlined.ErrorOutline else Icons.Outlined.Info,
                  contentDescription = null,
                  tint = if (isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                  } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                  },
                  modifier = Modifier.size(18.dp),
                )
                Text(
                  text = stringResource(msgRes),
                  style = MaterialTheme.typography.bodySmall,
                  color = if (isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                  } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                  },
                  modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismissExportStatus) {
                  Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.dashboard_action_dismiss),
                    tint = if (isError) {
                      MaterialTheme.colorScheme.onErrorContainer
                    } else {
                      MaterialTheme.colorScheme.onSecondaryContainer
                    },
                  )
                }
              }
            }
          }

          Box(Modifier.weight(1f).fillMaxWidth()) {
          when (val content = uiState.content) {
            ViewerContent.Loading -> {
              Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
              ) {
                Column(
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                  CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.5.dp,
                    color = MaterialTheme.colorScheme.secondary,
                  )
                  Text(
                    text = stringResource(R.string.item_viewer_decrypting),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }

            ViewerContent.Empty -> {
              Box(
                modifier = Modifier
                  .fillMaxSize()
                  .verticalScroll(rememberScrollState())
                  .padding(24.dp),
                contentAlignment = Alignment.Center,
              ) {
                GlassCard(
                  modifier = Modifier.widthIn(max = 420.dp),
                  contentPadding = PaddingValues(24.dp),
                ) {
                  Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                  ) {
                    Icon(
                      imageVector = Icons.Outlined.Image,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.size(40.dp),
                    )
                    Text(
                      text = stringResource(R.string.item_viewer_headline),
                      style = MaterialTheme.typography.titleLarge,
                      color = MaterialTheme.colorScheme.onBackground,
                      textAlign = TextAlign.Center,
                    )
                    Text(
                      text = stringResource(R.string.item_viewer_description),
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      textAlign = TextAlign.Center,
                    )
                    GlassButton(
                      text = stringResource(R.string.item_viewer_return),
                      onClick = goBack,
                      isPrimary = false,
                      minHeight = 48.dp,
                      testTag = "item_viewer_return_button",
                    )
                  }
                }
              }
            }

            is ViewerContent.Error -> {
              Box(
                modifier = Modifier
                  .fillMaxSize()
                  .verticalScroll(rememberScrollState())
                  .padding(24.dp),
                contentAlignment = Alignment.Center,
              ) {
                Surface(
                  modifier = Modifier.widthIn(max = 460.dp),
                  shape = AegisCardShape,
                  color = AegisDialogSurface,
                  border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                ) {
                  Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                  ) {
                    Icon(
                      imageVector = Icons.Outlined.ErrorOutline,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.error,
                      modifier = Modifier.size(36.dp),
                    )
                    Text(
                      text = stringResource(R.string.item_viewer_error_title),
                      style = MaterialTheme.typography.titleLarge,
                      color = MaterialTheme.colorScheme.onSurface,
                      textAlign = TextAlign.Center,
                    )
                    Text(
                      text = stringResource(content.messageRes),
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      textAlign = TextAlign.Center,
                    )
                    GlassButton(
                      text = stringResource(R.string.item_viewer_return),
                      onClick = goBack,
                      isPrimary = false,
                      minHeight = 48.dp,
                    )
                  }
                }
              }
            }

            is ViewerContent.ImageContent -> {
              ZoomableBitmapSurface(
                bitmap = content.bitmap,
                contentDescription = stringResource(R.string.item_viewer_image_cd),
                modifier = Modifier.fillMaxSize(),
                onSwipe = if (inPhotoSeries) ({ step -> onSelectPhoto(photoIndex + step) }) else null,
              )
            }

            is ViewerContent.PdfContent -> {
              Column(modifier = Modifier.fillMaxSize()) {
                Box(
                  modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                  contentAlignment = Alignment.Center,
                ) {
                  val bmp = content.bitmap
                  if (bmp != null && !bmp.isRecycled) {
                    ZoomableBitmapSurface(
                      bitmap = bmp,
                      contentDescription = stringResource(
                        R.string.item_viewer_pdf_page_cd,
                        content.currentPage + 1,
                      ),
                      modifier = Modifier.fillMaxSize(),
                    )
                  } else {
                    Text(
                      text = stringResource(R.string.item_viewer_error_pdf_malformed),
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.error,
                    )
                  }
                }

                PageBar(
                  label = stringResource(
                    R.string.item_viewer_pdf_page,
                    content.currentPage + 1,
                    content.pageCount.coerceAtLeast(1),
                  ),
                  prevLabel = stringResource(R.string.item_viewer_pdf_prev),
                  nextLabel = stringResource(R.string.item_viewer_pdf_next),
                  hasPrev = content.currentPage > 0,
                  hasNext = content.currentPage < content.pageCount - 1,
                  onPrev = { onSelectPdfPage(content.currentPage - 1) },
                  onNext = { onSelectPdfPage(content.currentPage + 1) },
                  tagPrefix = "pdf",
                )
              }
            }

            is ViewerContent.TextContent -> {
              Column(
                modifier = Modifier
                  .fillMaxSize()
                  .verticalScroll(rememberScrollState())
                  .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                if (content.preview.isTruncated) {
                  Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    border = aegisGlassBorderStroke(),
                  ) {
                    Row(
                      modifier = Modifier.padding(12.dp),
                      horizontalArrangement = Arrangement.spacedBy(10.dp),
                      verticalAlignment = Alignment.Top,
                    ) {
                      Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp),
                      )
                      Text(
                        text = stringResource(
                          R.string.item_viewer_text_truncated,
                          ByteSizeFormatter.format(content.preview.text.toByteArray(Charsets.UTF_8).size.toLong()),
                          ByteSizeFormatter.format(content.preview.totalBytes.toLong()),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                      )
                    }
                  }
                }

                // Opaque readable surface for decrypted text content
                Surface(
                  modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .align(Alignment.CenterHorizontally),
                  shape = AegisCardShape,
                  color = AegisOpaqueSurface,
                  border = aegisGlassBorderStroke(),
                ) {
                  Text(
                    text = content.preview.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(18.dp),
                  )
                }
              }
            }
            is ViewerContent.VideoContent -> {
              InMemoryVideoPlayerView(
                state = content.state,
                onAttachSurface = onAttachVideoSurface,
                onPlayPause = onToggleVideoPlayPause,
                onPause = onPauseVideo,
                onSeekTo = onSeekVideo,
                onPollPosition = onPollVideoPosition,
                modifier = Modifier.fillMaxSize(),
              )
            }
          }
          }
          if (inPhotoSeries) {
            PageBar(
              label = stringResource(R.string.viewer_photo_position, photoIndex + 1, photoCount),
              prevLabel = stringResource(R.string.viewer_photo_prev),
              nextLabel = stringResource(R.string.viewer_photo_next),
              hasPrev = photoIndex > 0,
              hasNext = photoIndex < photoCount - 1,
              onPrev = { onSelectPhoto(photoIndex - 1) },
              onNext = { onSelectPhoto(photoIndex + 1) },
              tagPrefix = "photo",
            )
          }
        }
      }
    }
  }

  ExportDialogsHost(
    exportState = uiState.export,
    vaultLabel = vaultLabel,
    onContinueFromWarning = onContinueExportWarning,
    onPassphraseChange = onExportPassphraseChange,
    onTogglePassphraseVisibility = onToggleExportPassphraseVisibility,
    onSubmitReauth = onSubmitExportReauth,
    onDismiss = onDismissExportDialog,
  )
}

/** Glass bottom bar with arrows, used for PDF pages and for moving between photos. */
@Composable
private fun PageBar(
  label: String,
  prevLabel: String,
  nextLabel: String,
  hasPrev: Boolean,
  hasNext: Boolean,
  onPrev: () -> Unit,
  onNext: () -> Unit,
  tagPrefix: String,
) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    color = AegisGlassFillMid,
    border = aegisGlassBorderStroke(),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      IconButton(onClick = onPrev, enabled = hasPrev, modifier = Modifier.testTag("${tagPrefix}_prev_page_button")) {
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = prevLabel)
      }
      Text(text = label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
      IconButton(onClick = onNext, enabled = hasNext, modifier = Modifier.testTag("${tagPrefix}_next_page_button")) {
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = nextLabel)
      }
    }
  }
}

/** Pinch and drag to zoom. While not zoomed in, a sideways swipe calls [onSwipe] with -1 or 1. */
@Composable
private fun ZoomableBitmapSurface(
  bitmap: Bitmap,
  contentDescription: String,
  modifier: Modifier = Modifier,
  onSwipe: ((step: Int) -> Unit)? = null,
) {
  val currentOnSwipe by rememberUpdatedState(onSwipe)
  var dragX by remember(bitmap) { mutableFloatStateOf(0f) }
  var scale by remember(bitmap) { mutableFloatStateOf(1f) }
  var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
  var containerSize by remember { mutableStateOf(IntSize.Zero) }

  Box(
    modifier = modifier
      .clipToBounds()
      .testTag("viewer_zoom_surface")
      .background(MaterialTheme.colorScheme.surfaceContainerLowest)
      .onSizeChanged { containerSize = it }
      .pointerInput(bitmap) {
        detectTapGestures(
          onDoubleTap = {
            if (scale > 1.05f) {
              scale = 1f
              offset = Offset.Zero
            } else {
              scale = 2.5f
            }
          },
        )
      }
      .pointerInput(bitmap) {
        awaitEachGesture {
          awaitFirstDown(requireUnconsumed = false)
          var travelled = Offset.Zero
          var wasZooming = false
          var active = false
          try {
            do {
              val event = awaitPointerEvent()
              val pan = event.calculatePan()
              val fingers = event.changes.count { it.pressed }
              travelled += pan
              if (fingers > 1 || scale > 1.01f) wasZooming = true
              // Small movements stay untouched so taps and double taps still work.
              if (fingers > 1 || travelled.getDistance() > viewConfiguration.touchSlop) active = true
              if (!active) continue
              if (wasZooming) {
                val newScale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                if (newScale <= 1.01f) {
                  scale = 1f
                  offset = Offset.Zero
                } else {
                  val maxOffsetX = (containerSize.width * (newScale - 1f)) / 2f
                  val maxOffsetY = (containerSize.height * (newScale - 1f)) / 2f
                  scale = newScale
                  offset = Offset(
                    (offset.x + pan.x).coerceIn(-maxOffsetX, maxOffsetX),
                    (offset.y + pan.y).coerceIn(-maxOffsetY, maxOffsetY),
                  )
                }
                dragX = 0f
              } else if (currentOnSwipe != null) {
                dragX = travelled.x
              }
              event.changes.forEach { if (it.positionChanged()) it.consume() }
            } while (event.changes.any { it.pressed })
          } finally {
            dragX = 0f
          }
          if (active && !wasZooming &&
            abs(travelled.x) > containerSize.width * SWIPE_FRACTION &&
            abs(travelled.x) > 2 * abs(travelled.y)
          ) {
            currentOnSwipe?.invoke(if (travelled.x < 0) 1 else -1)
          }
        }
      },
    contentAlignment = Alignment.Center,
  ) {
    if (!bitmap.isRecycled) {
      Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        modifier = Modifier
          .fillMaxSize()
          .graphicsLayer(
            scaleX = scale,
            scaleY = scale,
            translationX = offset.x + dragX,
            translationY = offset.y,
          ),
      )
    }

    if (scale > 1.05f) {
      Surface(
        modifier = Modifier
          .align(Alignment.BottomEnd)
          .padding(16.dp),
        shape = MaterialTheme.shapes.small,
        color = AegisDialogSurface,
        border = aegisGlassBorderStroke(),
      ) {
        IconButton(
          onClick = {
            scale = 1f
            offset = Offset.Zero
          },
          modifier = Modifier.testTag("viewer_reset_zoom_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.ZoomOutMap,
            contentDescription = stringResource(R.string.item_viewer_reset_zoom),
            tint = MaterialTheme.colorScheme.primary,
          )
        }
      }
    }
  }
}

/** How much of the screen width a swipe must cross to change photo. */
private const val SWIPE_FRACTION = 0.2f
