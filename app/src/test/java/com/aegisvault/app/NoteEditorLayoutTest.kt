package com.aegisvault.app

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.aegisvault.app.ui.screens.NoteEditorScreen
import com.aegisvault.app.ui.theme.AegisVaultTheme
import com.aegisvault.app.ui.viewmodel.NoteEditorUiState
import com.aegisvault.app.ui.viewmodel.NoteSaveStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-mdpi")
class NoteEditorLayoutTest {

  @get:Rule
  val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun bodyInputRemainsVisibleAndAtLeast160dpWithOpenKeyboard() {
    var hostView: View? = null
    var observedImeBottomPx = 0
    var observedSafeDrawingBottomPx = 0
    var observedDensity = 1f

    composeTestRule.setContent {
      hostView = LocalView.current
      val density = LocalDensity.current
      observedDensity = density.density
      observedImeBottomPx = WindowInsets.ime.getBottom(density)
      observedSafeDrawingBottomPx = WindowInsets.safeDrawing.getBottom(density)

      var uiState by remember {
        mutableStateOf(NoteEditorUiState(saveStatus = NoteSaveStatus.SAVING))
      }

      AegisVaultTheme(darkTheme = false) {
        NoteEditorScreen(
          uiState = uiState,
          onTitleChange = { uiState = uiState.copy(title = it) },
          onBodyChange = { uiState = uiState.copy(body = it) },
          onSaveClick = {},
          onRetryAutosave = {},
          onBackClick = {},
          onSaveAndLeave = {},
          onDiscardAndLeave = {},
          onDismissUnsavedDialog = {},
          onRequestRestoreOpenedVersion = {},
          onConfirmRestoreOpenedVersion = {},
          onDismissRestoreVersionDialog = {},
          onKeepPreviousVersionAndLeave = {},
          onSaveEmptyNoteAndLeave = {},
          onDeleteNoteAndLeave = {},
          onDismissEmptyExistingNoteDialog = {},
          onRetrySaveAndLeave = {},
          onDismissLeaveFailedDialog = {},
          onLockVault = {},
          onRequestExport = {},
          onContinueExportWarning = {},
          onExportPassphraseChange = {},
          onToggleExportPassphraseVisibility = {},
          onSubmitExportReauth = {},
          onDismissExportDialog = {},
        )
      }
    }

    composeTestRule.waitForIdle()
    val view = hostView
    assertNotNull("Compose host view must be attached", view)

    val imePx = (320 * observedDensity).toInt()
    dispatchImeInsets(view!!, imePx)
    composeTestRule.waitForIdle()

    assertEquals(
      "Simulated IME bottom inset should reach Compose WindowInsets.ime",
      imePx,
      observedImeBottomPx,
    )
    assertEquals(
      "Simulated IME bottom inset should reach Compose WindowInsets.safeDrawing",
      imePx,
      observedSafeDrawingBottomPx,
    )

    val titleNode = composeTestRule.onNodeWithTag("note_editor_title_input")
    val bodyNode = composeTestRule.onNodeWithTag("note_editor_body_input")
    titleNode.assertIsEnabled()
    bodyNode.assertIsEnabled()

    val typedText = "Keyboard-open note entry check"
    bodyNode.performClick()
    bodyNode.performTextInput(typedText)
    composeTestRule.waitForIdle()

    bodyNode.assertIsDisplayed()
    bodyNode.assertTextContains(typedText)

    val bodyBounds = bodyNode.fetchSemanticsNode().boundsInRoot
    val bodyHeightDp = bodyBounds.height / observedDensity
    assertTrue(
      "note_editor_body_input must be at least 160.dp high with a 320.dp keyboard open, was ${bodyHeightDp}dp",
      bodyHeightDp >= 160f,
    )
  }

  @Test
  @Config(sdk = [36], qualifiers = "w640dp-h360dp-mdpi")
  fun bodyInputRemainsVisibleAndAtLeast160dpInLandscapeWithKeyboard() {
    var hostView: View? = null
    var observedImeBottomPx = 0
    var observedDensity = 1f

    composeTestRule.setContent {
      hostView = LocalView.current
      val density = LocalDensity.current
      observedDensity = density.density
      observedImeBottomPx = WindowInsets.ime.getBottom(density)

      var uiState by remember { mutableStateOf(NoteEditorUiState()) }

      AegisVaultTheme(darkTheme = true) {
        NoteEditorScreen(
          uiState = uiState,
          onTitleChange = { uiState = uiState.copy(title = it) },
          onBodyChange = { uiState = uiState.copy(body = it) },
          onSaveClick = {},
          onRetryAutosave = {},
          onBackClick = {},
          onSaveAndLeave = {},
          onDiscardAndLeave = {},
          onDismissUnsavedDialog = {},
          onRequestRestoreOpenedVersion = {},
          onConfirmRestoreOpenedVersion = {},
          onDismissRestoreVersionDialog = {},
          onKeepPreviousVersionAndLeave = {},
          onSaveEmptyNoteAndLeave = {},
          onDeleteNoteAndLeave = {},
          onDismissEmptyExistingNoteDialog = {},
          onRetrySaveAndLeave = {},
          onDismissLeaveFailedDialog = {},
          onLockVault = {},
          onRequestExport = {},
          onContinueExportWarning = {},
          onExportPassphraseChange = {},
          onToggleExportPassphraseVisibility = {},
          onSubmitExportReauth = {},
          onDismissExportDialog = {},
        )
      }
    }

    composeTestRule.waitForIdle()
    val imePx = (180 * observedDensity).toInt()
    dispatchImeInsets(hostView!!, imePx)
    composeTestRule.waitForIdle()

    assertEquals(imePx, observedImeBottomPx)

    val bodyNode = composeTestRule.onNodeWithTag("note_editor_body_input")
    val typedText = "Landscape dark theme note"
    bodyNode.performClick()
    bodyNode.performTextInput(typedText)
    composeTestRule.waitForIdle()

    bodyNode.assertIsDisplayed()
    bodyNode.assertTextContains(typedText)

    val bodyNodeSemantics = bodyNode.fetchSemanticsNode()
    val bodyLayoutHeightDp = bodyNodeSemantics.size.height / observedDensity
    val bodyVisibleHeightDp = bodyNodeSemantics.boundsInRoot.height / observedDensity
    assertTrue(
      "note_editor_body_input must have a visible area in landscape with keyboard open, was ${bodyVisibleHeightDp}dp",
      bodyVisibleHeightDp > 0f,
    )
    assertTrue(
      "note_editor_body_input must be at least 160.dp high in landscape with keyboard open, was ${bodyLayoutHeightDp}dp",
      bodyLayoutHeightDp >= 160f,
    )
  }

  private fun dispatchImeInsets(view: View, imeBottomPx: Int) {
    val insets = WindowInsetsCompat.Builder()
      .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 0, 0, 0))
      .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
      .setVisible(WindowInsetsCompat.Type.ime(), imeBottomPx > 0)
      .build()
    composeTestRule.runOnUiThread {
      ViewCompat.dispatchApplyWindowInsets(view, insets)
      view.requestLayout()
    }
  }
}
