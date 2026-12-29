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
import androidx.compose.ui.semantics.getOrNull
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
import com.aegisvault.app.ui.screens.LoginActions
import com.aegisvault.app.ui.screens.LoginScreen
import com.aegisvault.app.ui.screens.NoteEditorScreen
import com.aegisvault.app.ui.viewmodel.LoginForm
import com.aegisvault.app.ui.viewmodel.LoginUiState
import androidx.compose.ui.test.performScrollTo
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
  fun loginScreenLeavesNoBlankSpaceAboveTheKeyboard() {
    var hostView: View? = null
    var form by mutableStateOf(LoginForm())
    composeTestRule.setContent {
      hostView = LocalView.current
      AegisVaultTheme {
        LoginScreen(
          LoginUiState(isOpen = true, isEditing = true, form = form),
          isFortress = false,
          actions = LoginActions(onChange = { change -> form = change(form) }),
        )
      }
    }
    composeTestRule.waitForIdle()
    val scroll = composeTestRule.onNodeWithTag("login_scroll")
    val full = scroll.fetchSemanticsNode().boundsInRoot
    dispatchImeInsets(hostView!!, 320)
    composeTestRule.waitForIdle()
    val open = scroll.fetchSemanticsNode().boundsInRoot
    assertEquals("The form must end exactly where the keyboard starts", 640f - 320f, open.bottom, 1f)
    assertEquals(full.top, open.top, 1f)
    val password = composeTestRule.onNodeWithTag("login_field_password")
    password.performScrollTo()
    password.performClick()
    password.performTextInput("secret")
    password.assertIsDisplayed()
    composeTestRule.runOnIdle { assertEquals("secret", form.password) }
  }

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

  @Test
  fun longNote20000LinesHasBoundedHeightAndEndCursorRemainsVisible() {
    val lineCount = 20_000
    val longBody = buildString(lineCount * 12) {
      for (i in 1..lineCount) {
        append("Line ")
        append(i)
        if (i < lineCount) append('\n')
      }
    }
    var hostView: View? = null
    var observedDensity = 1f
    var latestBody = longBody

    composeTestRule.setContent {
      hostView = LocalView.current
      observedDensity = LocalDensity.current.density

      var uiState by remember {
        mutableStateOf(
          NoteEditorUiState(
            title = "Huge note",
            body = longBody,
          ),
        )
      }

      AegisVaultTheme(darkTheme = false) {
        NoteEditorScreen(
          uiState = uiState,
          vaultLabel = "Everyday vault",
          onTitleChange = { uiState = uiState.copy(title = it) },
          onBodyChange = {
            latestBody = it
            uiState = uiState.copy(body = it)
          },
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
    val imePx = (260 * observedDensity).toInt()
    dispatchImeInsets(hostView!!, imePx)
    composeTestRule.waitForIdle()

    val bodyNode = composeTestRule.onNodeWithTag("note_editor_body_input")
    bodyNode.assertIsDisplayed()
    bodyNode.assertIsEnabled()

    // Measure the node height: with fixed bodyMinHeight it must stay bounded (not grow to 20k lines).
    val semanticsBefore = bodyNode.fetchSemanticsNode()
    val layoutHeightDp = semanticsBefore.size.height / observedDensity
    assertTrue(
      "note_editor_body_input must be at least 160.dp high for a 20,000-line note, was ${layoutHeightDp}dp",
      layoutHeightDp >= 160f,
    )
    assertTrue(
      "note_editor_body_input must have a bounded fixed height for a 20,000-line note (must not expand unboundedly), was ${layoutHeightDp}dp",
      layoutHeightDp < 640f,
    )

    // Move selection to the very end of the 20,000-line note and type a marker.
    val endOffset = longBody.length
    val marker = "\nEND_MARKER_20K"
    composeTestRule.runOnIdle {
      val setSelection = semanticsBefore.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.SetSelection)
      assertNotNull("note_editor_body_input must support SetSelection", setSelection)
      setSelection!!.action?.invoke(endOffset, endOffset, true)
    }
    bodyNode.performClick()
    composeTestRule.runOnIdle {
      val currentSemantics = bodyNode.fetchSemanticsNode()
      val setSelection = currentSemantics.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.SetSelection)
      setSelection?.action?.invoke(endOffset, endOffset, true)
    }
    bodyNode.performTextInput(marker)
    composeTestRule.waitForIdle()

    assertTrue(
      "Typed text at end of 20,000-line note must be appended to note state",
      latestBody.contains(marker),
    )

    val semanticsAfter = bodyNode.fetchSemanticsNode()
    val heightAfterDp = semanticsAfter.size.height / observedDensity
    assertTrue(
      "note_editor_body_input height must remain bounded after typing at end, was ${heightAfterDp}dp",
      heightAfterDp in 160f..640f,
    )
    val selection = semanticsAfter.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TextSelectionRange)
    assertNotNull("TextSelectionRange should be exposed on note_editor_body_input", selection)
    assertTrue(
      "Cursor selection should remain at the end of the note after typing",
      selection!!.end >= endOffset,
    )
    bodyNode.assertIsDisplayed()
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
