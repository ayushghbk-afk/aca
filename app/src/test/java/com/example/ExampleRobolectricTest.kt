package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.aca.security.AutomationStateManager
import com.example.aca.security.RateLimiter
import com.example.aca.security.SensitiveActionGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `app_name matches ACA Control`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("ACA Control", appName)
  }

  @Test
  fun `rate limiter enforces sliding window quota`() {
    val limiter = RateLimiter(windowMs = 60_000L)
    val now = 1_000_000L
    assertTrue(limiter.tryAcquire("c1", 2, now).allowed)
    assertTrue(limiter.tryAcquire("c1", 2, now + 100).allowed)
    val blocked = limiter.tryAcquire("c1", 2, now + 200)
    assertFalse(blocked.allowed)
    assertTrue(blocked.retryAfterSeconds >= 1)
    assertTrue(limiter.tryAcquire("c1", 2, now + 61_000L).allowed)
  }

  @Test
  fun `sensitive action guard flags high risk keywords and deletes`() {
    val guard = SensitiveActionGuard(AutomationStateManager())
    assertTrue(guard.assessAction("file_delete", "notes.txt").isSensitive)
    assertTrue(guard.assessAction("click_element", "Confirm Payment").isSensitive)
    assertFalse(guard.assessAction("click_element", "Wi-Fi Settings").isSensitive)
  }
}
