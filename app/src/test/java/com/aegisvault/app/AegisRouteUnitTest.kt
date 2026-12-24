package com.aegisvault.app

import com.aegisvault.app.navigation.AegisRoute
import org.junit.Assert.assertEquals
import org.junit.Test

class AegisRouteUnitTest {

  @Test
  fun allRoutesAreDistinct() {
    val routes = listOf(
      AegisRoute.ROUTE_WELCOME,
      AegisRoute.ROUTE_CREATE_VAULT,
      AegisRoute.ROUTE_UNLOCK,
      AegisRoute.ROUTE_DASHBOARD,
      AegisRoute.ROUTE_ITEM_VIEWER,
      AegisRoute.ROUTE_NOTE_EDITOR,
      AegisRoute.ROUTE_BACKUP_RECOVERY,
      AegisRoute.ROUTE_SECURITY_SETTINGS,
    )
    assertEquals(8, routes.toSet().size)
  }
}
