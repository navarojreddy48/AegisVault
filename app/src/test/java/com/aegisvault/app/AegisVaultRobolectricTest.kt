package com.aegisvault.app

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AegisVaultRobolectricTest {

  @Test
  fun appNameMatchesAegisVault() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("AegisVault", appName)
  }

  @Test
  fun manifestDeclaresNoInternetPermissionAndDisablesBackup() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val packageInfo = context.packageManager.getPackageInfo(
      context.packageName,
      PackageManager.GET_PERMISSIONS,
    )
    val requestedPermissions = packageInfo.requestedPermissions?.toList().orEmpty()
    assertFalse(
      "INTERNET permission must not be present",
      requestedPermissions.contains(android.Manifest.permission.INTERNET),
    )
    assertTrue(
      "allowBackup must be false",
      (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP) == 0,
    )
  }
}
