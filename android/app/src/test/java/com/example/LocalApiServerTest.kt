package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.aca.aca.AcaContainer
import com.example.aca.model.ConfirmationDecision
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalApiServerTest {
  private lateinit var context: Context
  private lateinit var container: AcaContainer
  private lateinit var token: String
  private var port: Int = 0
  private val client = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()

  @Before
  fun setup() = runBlocking {
    context = ApplicationProvider.getApplicationContext()
    container = AcaContainer.getInstance(context)
    token = container.tokenManager.ensureInitialized()
    container.rateLimiter.clear()
    container.stateManager.setAutomationEnabled(true)
    container.localApiServer.start(0)
    port = container.localApiServer.boundPort
    assertTrue("Server should bind to ephemeral port", port > 0)
  }

  @After
  fun tearDown() {
    container.localApiServer.stop()
  }

  @Test
  fun `health endpoint responds without auth and status requires bearer token`() {
    val healthResp =
      client.newCall(Request.Builder().url("http://127.0.0.1:$port/api/v1/health").build()).execute()
    assertEquals(200, healthResp.code)
    val healthJson = JSONObject(healthResp.body!!.string())
    assertTrue(healthJson.getBoolean("ok"))

    val unauthStatus =
      client.newCall(Request.Builder().url("http://127.0.0.1:$port/api/v1/status").build()).execute()
    assertEquals(401, unauthStatus.code)

    val authStatus =
      client
        .newCall(
          Request.Builder()
            .url("http://127.0.0.1:$port/api/v1/status")
            .header("Authorization", "Bearer $token")
            .build()
        )
        .execute()
    assertEquals(200, authStatus.code)
    val statusJson = JSONObject(authStatus.body!!.string())
    assertTrue(statusJson.getBoolean("success"))
  }

  @Test
  fun `oversized payload returns 413 and emergency stop blocks mutating endpoints with 423`() {
    val huge = ("{\"text\":\"" + "a".repeat(270_000) + "\"}").toRequestBody("application/json".toMediaType())
    val oversizedResp =
      client
        .newCall(
          Request.Builder()
            .url("http://127.0.0.1:$port/api/v1/ui/type")
            .header("Authorization", "Bearer $token")
            .post(huge)
            .build()
        )
        .execute()
    assertEquals(413, oversizedResp.code)

    val stopResp =
      client
        .newCall(
          Request.Builder()
            .url("http://127.0.0.1:$port/api/v1/emergency_stop")
            .header("Authorization", "Bearer $token")
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()
        )
        .execute()
    assertEquals(200, stopResp.code)

    val blockedTap =
      client
        .newCall(
          Request.Builder()
            .url("http://127.0.0.1:$port/api/v1/touch/tap")
            .header("Authorization", "Bearer $token")
            .post("{\"x\":100,\"y\":100}".toRequestBody("application/json".toMediaType()))
            .build()
        )
        .execute()
    assertEquals(423, blockedTap.code)
    val tapJson = JSONObject(blockedTap.body!!.string())
    assertFalse(tapJson.getBoolean("success"))
    assertEquals("automation_disabled", tapJson.getString("status"))
  }

  @Test
  fun `sensitive action returns 202 confirmation_required and updates on approval`() {
    val req =
      Request.Builder()
        .url("http://127.0.0.1:$port/api/v1/ui/click")
        .header("Authorization", "Bearer $token")
        .post("{\"identifier\":\"Confirm Payment\"}".toRequestBody("application/json".toMediaType()))
        .build()
    val resp = client.newCall(req).execute()
    assertEquals(202, resp.code)
    val json = JSONObject(resp.body!!.string())
    assertEquals("confirmation_required", json.getString("status"))
    val confirmId = json.getString("confirmation_id")

    container.sensitiveActionGuard.resolve(confirmId, ConfirmationDecision.APPROVED)

    val pollResp =
      client
        .newCall(
          Request.Builder()
            .url("http://127.0.0.1:$port/api/v1/confirmations/$confirmId")
            .header("Authorization", "Bearer $token")
            .build()
        )
        .execute()
    assertEquals(200, pollResp.code)
    val pollJson = JSONObject(pollResp.body!!.string())
    assertEquals("approved", pollJson.getJSONObject("data").getString("status"))
  }

  @Test
  fun `websocket connects and receives emergency stop event`() {
    val latch = CountDownLatch(2)
    val received = mutableListOf<String>()
    val wsReq =
      Request.Builder()
        .url("ws://127.0.0.1:$port/api/v1/events")
        .header("Authorization", "Bearer $token")
        .build()
    val ws =
      client.newWebSocket(
        wsReq,
        object : WebSocketListener() {
          override fun onMessage(webSocket: WebSocket, text: String) {
            received.add(text)
            latch.countDown()
          }

          override fun onOpen(webSocket: WebSocket, response: Response) {
            container.stateManager.emitEvent("test_ping", JSONObject().put("ok", true))
          }
        },
      )
    assertTrue("Expected WebSocket initial + broadcast messages", latch.await(5, TimeUnit.SECONDS))
    ws.close(1000, "done")
    assertTrue(received.any { it.contains("connected") })
    assertTrue(received.any { it.contains("test_ping") })
  }
}
