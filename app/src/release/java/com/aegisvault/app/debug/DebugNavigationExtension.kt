package com.aegisvault.app.debug

import androidx.compose.runtime.Composable
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder

const val ROUTE_DEBUG_SELF_TEST = ""

@Composable
fun DebugSettingsSection(onNavigateToSelfTest: () -> Unit) {
  // Intentionally empty in release builds.
}

fun NavGraphBuilder.registerDebugDestinations(
  navController: NavController,
  onLockVault: () -> Unit,
  canRenderProtectedContent: () -> Boolean = { true },
) {
  // Intentionally empty in release builds.
}
