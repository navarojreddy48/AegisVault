package com.aegisvault.app.platform

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import com.aegisvault.app.BuildConfig

data class WindowSecurityState(
  val flagSecureApplied: Boolean,
  val skippedForDebugEmulator: Boolean,
)

object WindowSecurityPolicy {

  fun apply(activity: Activity): WindowSecurityState {
    activity.window.decorView.hideContentFromSystemServices()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      // Stops other apps drawing over AegisVault to trick taps or copy what is typed.
      try {
        activity.window.setHideOverlayWindows(true)
      } catch (_: SecurityException) {
        // The phone refused. Ignore taps made through another app's window instead.
        activity.window.decorView.filterTouchesWhenObscured = true
      }
    }
    val shouldSkip = BuildConfig.DEBUG && isEmulator()
    return if (shouldSkip) {
      WindowSecurityState(
        flagSecureApplied = false,
        skippedForDebugEmulator = true,
      )
    } else {
      activity.window.setFlags(
        WindowManager.LayoutParams.FLAG_SECURE,
        WindowManager.LayoutParams.FLAG_SECURE,
      )
      WindowSecurityState(
        flagSecureApplied = true,
        skippedForDebugEmulator = false,
      )
    }
  }

  private fun isEmulator(): Boolean {
    val fingerprint = Build.FINGERPRINT.lowercase()
    val model = Build.MODEL.lowercase()
    val manufacturer = Build.MANUFACTURER.lowercase()
    val brand = Build.BRAND.lowercase()
    val device = Build.DEVICE.lowercase()
    val product = Build.PRODUCT.lowercase()
    val hardware = Build.HARDWARE.lowercase()

    val matchesFingerprint =
      fingerprint.startsWith("generic") ||
        fingerprint.startsWith("unknown") ||
        fingerprint.contains("emulator") ||
        fingerprint.contains("sdk_gphone")
    val matchesModel =
      model.contains("google_sdk") ||
        model.contains("emulator") ||
        model.contains("android sdk built for x86") ||
        model.contains("sdk_gphone")
    val matchesHardware = hardware.contains("goldfish") || hardware.contains("ranchu")
    val matchesBrandDevice = brand.startsWith("generic") && device.startsWith("generic")
    val matchesProduct =
      product == "google_sdk" ||
        product.startsWith("sdk_gphone") ||
        product == "vbox86p" ||
        product == "emulator" ||
        product == "simulator"
    val matchesGenymotion = manufacturer.contains("genymotion")

    return matchesFingerprint ||
      matchesModel ||
      matchesHardware ||
      matchesBrandDevice ||
      matchesProduct ||
      matchesGenymotion
  }
}
