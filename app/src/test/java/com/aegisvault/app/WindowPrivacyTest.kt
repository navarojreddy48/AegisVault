package com.aegisvault.app

import android.os.Build
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import com.aegisvault.app.platform.PrivateInputRequest
import com.aegisvault.app.platform.WindowSecurityPolicy
import com.aegisvault.app.ui.components.GlassDialogSurfaceModifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 36])
class WindowPrivacyTest {
  @get:Rule
  val compose = createAndroidComposeRule<ComponentActivity>()

  private fun assertHidden(root: View) {
    assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, root.importantForAutofill)
    assertEquals(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS, root.importantForContentCapture)
    assertEquals(Build.VERSION.SDK_INT < Build.VERSION_CODES.S, root.filterTouchesWhenObscured)
  }

  @Test
  fun mainWindowIsHiddenFromAutofill() {
    shadowOf(compose.activity.application).grantPermissions("android.permission.HIDE_OVERLAY_WINDOWS")
    compose.runOnUiThread { WindowSecurityPolicy.apply(compose.activity) }
    val window = compose.activity.window
    assertHidden(window.decorView)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      val flags = WindowManager.LayoutParams::class.java.getField("privateFlags").getInt(window.attributes)
      val hideOverlays = 1 shl 19 // SYSTEM_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS
      assertNotEquals(0, flags and hideOverlays)
    }
  }

  @Test
  @Config(sdk = [36])
  fun tapsThroughOverlaysAreIgnoredWhenOverlaysCannotBeHidden() {
    compose.runOnUiThread { WindowSecurityPolicy.apply(compose.activity) }
    assertTrue(compose.activity.window.decorView.filterTouchesWhenObscured)
  }

  @Test
  fun textBoxInADialogIsHiddenFromAutofill() {
    compose.setContent {
      AlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        modifier = GlassDialogSurfaceModifier(),
        text = { OutlinedTextField(value = "secret", onValueChange = {}, label = { Text("Passphrase") }) },
      )
    }
    compose.waitForIdle()
    val decor = ShadowDialog.getLatestDialog().window!!.decorView
    assertHidden(decor)
    fun check(view: View) {
      assertFalse(view.isImportantForAutofill)
      if (view is android.view.ViewGroup) for (i in 0 until view.childCount) check(view.getChildAt(i))
    }
    // The UI library marks its own view as open to autofill; the window setting must win.
    check(decor)
  }

  @Test
  fun keyboardIsAskedNotToLearn() {
    val request = PrivateInputRequest(
      object : PlatformTextInputMethodRequest {
        override fun createInputConnection(outAttributes: EditorInfo) =
          BaseInputConnection(View(compose.activity), true).also { outAttributes.imeOptions = EditorInfo.IME_ACTION_DONE }
      },
    )
    val info = EditorInfo()
    request.createInputConnection(info)
    assertTrue(info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
    assertEquals(EditorInfo.IME_ACTION_DONE, info.imeOptions and EditorInfo.IME_MASK_ACTION)
  }
}
