package com.aegisvault.app.platform

import android.os.Build
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireView
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest

/**
 * Keeps everything in this window away from autofill and content capture services, which could
 * otherwise be offered passphrases, recovery codes, and note text.
 */
fun View.hideContentFromSystemServices() {
  importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
  }
  // Android 12 and newer hide overlays instead. See WindowSecurityPolicy.
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) filterTouchesWhenObscured = true
}

/** Applies [hideContentFromSystemServices] to the dialog window that shows this element. */
fun Modifier.protectDialogWindow(): Modifier = this then ProtectDialogWindowElement

private data object ProtectDialogWindowElement : ModifierNodeElement<ProtectDialogWindowNode>() {
  override fun create() = ProtectDialogWindowNode()
  override fun update(node: ProtectDialogWindowNode) = Unit
  override fun InspectorInfo.inspectableProperties() {
    name = "protectDialogWindow"
  }
}

private class ProtectDialogWindowNode : Modifier.Node() {
  override fun onAttach() {
    requireView().rootView.hideContentFromSystemServices()
  }
}

/** Asks the keyboard not to learn from anything typed in [content], including its dialogs. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PrivateKeyboardInput(content: @Composable () -> Unit) {
  InterceptPlatformTextInput(interceptor = PrivateKeyboardInterceptor, content = content)
}

@OptIn(ExperimentalComposeUiApi::class)
private val PrivateKeyboardInterceptor = PlatformTextInputInterceptor { request, nextHandler ->
  nextHandler.startInputMethod(PrivateInputRequest(request))
}

internal class PrivateInputRequest(
  private val request: PlatformTextInputMethodRequest,
) : PlatformTextInputMethodRequest {
  override fun createInputConnection(outAttributes: EditorInfo): InputConnection =
    request.createInputConnection(outAttributes).also {
      outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    }
}
