package com.aegisvault.app.vault

import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.SecurityMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultPolicyUnitTest {

  @Test
  fun backoffDelaysOnlyAfterFiveFailuresAndResetsOnSuccess() {
    var nowMs = 1_000L
    val tracker = UnlockBackoffTracker(clockMs = { nowMs })

    repeat(5) {
      assertEquals(0L, tracker.recordFailure())
      assertFalse(tracker.isCoolingDown())
    }

    assertEquals(2_000L, tracker.recordFailure())
    assertTrue(tracker.isCoolingDown())
    assertEquals(2_000L, tracker.remainingDelayMs())

    nowMs += 2_000L
    assertFalse(tracker.isCoolingDown())

    assertEquals(4_000L, tracker.recordFailure())
    tracker.reset()
    assertEquals(0, tracker.failedAttempts)
    assertFalse(tracker.isCoolingDown())
  }

  @Test
  fun passphraseValidatorEnforcesMinimumLengthAllowsSpacesAndRejectsCommonPasswords() {
    assertEquals(PassphraseValidationResult.TooShort, PassphraseValidator.validate("short"))
    assertEquals(
      PassphraseValidationResult.CommonPassword,
      PassphraseValidator.validate("password1234"),
    )
    assertEquals(
      PassphraseValidationResult.CommonPassword,
      PassphraseValidator.validate("aaaaaaaaaaaa"),
    )

    val withSpaces = PassphraseValidator.validate("  a1b2c3d4  ")
    assertTrue("Spaces count toward minimum 12 code points", withSpaces is PassphraseValidationResult.Valid)

    val fiveWords = PassphraseValidator.validate("river cedar lantern meadow harbor")
    assertEquals(
      PassphraseValidationResult.Valid(PassphraseStrength.STRONG),
      fiveWords,
    )
  }

  @Test
  fun sessionManagerLocksOnBackgroundScreenOffInactivityAndExpiresPickerException() {
    var nowMs = 10_000L
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val engine = DefaultCryptoEngine()

    fun newSession(): VaultSession {
      val vmk = engine.generateVmk()
      val vaultId = engine.generateVaultId()
      val keys = engine.deriveVaultKeys(vmk)
      return VaultSession(vaultId, SecurityMode.STANDARD, vmk, keys).also {
        MemoryWipe.zero(vmk)
      }
    }

    try {
      val manager = VaultSessionManager(scope = scope, clockMs = { nowMs })

      // 1. Background locks immediately when picker exception is NOT active.
      val s1 = newSession()
      manager.startSession(s1)
      assertNotNull(manager.currentSession())
      manager.onAppBackgrounded()
      assertNull(manager.currentSession())
      assertFalse(s1.isActive)

      // 2. Active picker exception allows backgrounding within 2 minutes, then locks after expiry.
      manager.onAppForegrounded()
      val s2 = newSession()
      assertTrue(manager.startSession(s2))
      manager.beginSystemFilePickerException()
      nowMs += 60_000L
      manager.onAppBackgrounded()
      assertNotNull(manager.currentSession())
      nowMs += 60_000L
      manager.onAppBackgrounded()
      assertNull(manager.currentSession())
      assertFalse(s2.isActive)

      // 3. Ending picker exception cancels it so subsequent backgrounding locks.
      manager.onAppForegrounded()
      val s3 = newSession()
      assertTrue(manager.startSession(s3))
      manager.beginSystemFilePickerException()
      nowMs += 10_000L
      manager.endSystemFilePickerException()
      assertFalse(manager.state.value.isPickerExceptionActive)
      manager.onAppBackgrounded()
      assertNull(manager.currentSession())
      assertFalse(s3.isActive)

      // 4. Screen off always locks even during an active picker exception.
      manager.onAppForegrounded()
      val s4 = newSession()
      assertTrue(manager.startSession(s4))
      manager.beginSystemFilePickerException()
      manager.onScreenOff()
      assertNull(manager.currentSession())
      assertFalse(s4.isActive)

      // 5. Foreground check locks when inactivity timeout elapsed (default 2 minutes).
      manager.onAppForegrounded()
      val s5 = newSession()
      assertTrue(manager.startSession(s5))
      assertEquals(AutoLockTimeout.TWO_MINUTES, manager.state.value.autoLockTimeout)
      nowMs += AutoLockTimeout.TWO_MINUTES.durationMs
      manager.onAppForegrounded()
      assertNull(manager.currentSession())
      assertFalse(s5.isActive)
    } finally {
      scope.cancel()
    }
  }
}
