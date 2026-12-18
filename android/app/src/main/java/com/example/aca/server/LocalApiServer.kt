package com.example.aca.server

import com.example.aca.model.ActionResult
import com.example.aca.model.ActionStatus
import com.example.aca.security.AutomationStateManager
import com.example.aca.security.RateLimiter
import com.example.aca.security.TokenManager
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Pure-Kotlin localhost-only (127.0.0.1) HTTP/1.1 + RFC 6455 WebSocket server.
 * Features:
 * - Strictly bound to 127.0.0.1
 * - Constant-time Bearer token auth
 * - Request body size limit (256 KB)
 * - Sliding-window rate limiting
 * - Request execution & socket timeouts
 * - HTTP keep-alive connection reuse
 * - Real-time WebSocket event broadcast (/api/v1/events and /ws)
 */
class LocalApiServer(
  private val tokenManager: TokenManager,
  private val rateLimiter: RateLimiter,
  private val stateManager: AutomationStateManager,
  private val dispatcher: ActionDispatcher,
  private val rateLimitProvider: suspend () -> Int,
) {
  private var serverScope: CoroutineScope? = null
  private var serverSocket: ServerSocket? = null
  private var acceptJob: Job? = null
  private var broadcastJob: Job? = null
  private val wsSessions = CopyOnWriteArrayList<WebSocketClient>()

  @Volatile var boundPort: Int = -1
    private set

  fun start(port: Int) {
    stop()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    serverScope = scope
    val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    val socket =
      ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(loopback, port), 50)
      }
    serverSocket = socket
    boundPort = socket.localPort
    stateManager.updateServerState(running = true, port = boundPort)

    broadcastJob =
      scope.launch {
        stateManager.events.collect { event ->
          val text = event.toJson().toString()
          wsSessions.forEach { ws ->
            if (!ws.sendText(text)) {
              wsSessions.remove(ws)
              stateManager.removeClient(ws.clientId)
            }
          }
        }
      }

    acceptJob =
      scope.launch {
        while (isActive && !socket.isClosed) {
          try {
            val client = socket.accept()
            launch { handleConnection(client) }
          } catch (_: Throwable) {
            if (socket.isClosed) break
          }
        }
      }
  }

  fun stop() {
    wsSessions.forEach { it.close() }
    wsSessions.clear()
    runCatching { serverSocket?.close() }
    serverSocket = null
    acceptJob?.cancel()
    broadcastJob?.cancel()
    serverScope?.cancel()
    serverScope = null
    boundPort = -1
    stateManager.updateServerState(running = false, port = 0)
  }

  private suspend fun handleConnection(socket: Socket) {
    val remoteAddr = socket.inetAddress?.hostAddress ?: "127.0.0.1"
    socket.use { sock ->
      sock.soTimeout = SOCKET_READ_TIMEOUT_MS
      sock.tcpNoDelay = true
      val input = BufferedInputStream(sock.getInputStream(), 16 * 1024)
      val output = sock.getOutputStream()

      while (!sock.isClosed) {
        val request =
          try {
            readHttpRequest(input)
          } catch (_: SocketTimeoutException) {
            break
          } catch (_: EOFException) {
            break
          } catch (e: HttpParseException) {
            writeJsonResponse(
              output,
              e.statusCode,
              ActionResult(
                success = false,
                action = "http_parse",
                status = ActionStatus.FAILED,
                message = e.message ?: "Malformed HTTP request",
                errorCode = e.errorCode,
              ).toJson(),
              closeConnection = true,
            )
            break
          }

        if (request == null) break

        val (path, queryParams) = splitPathAndQuery(request.target)

        // Unauthenticated liveness endpoint (exposes no secrets or PII)
        if (request.method == "GET" && path == "/api/v1/health") {
          val healthJson =
            JSONObject().apply {
              put("ok", true)
              put("service", "android-control-api")
              put("version", "v1")
              put("automation_enabled", stateManager.automationEnabled.value)
              put("emergency_stop", stateManager.emergencyStopActive.value)
              put("port", boundPort)
            }
          val close = request.headers["connection"]?.equals("close", ignoreCase = true) == true
          writeJsonResponse(output, 200, healthJson, closeConnection = close)
          if (close) break
          continue
        }

        // Authenticate every other request
        val authHeader = request.headers["authorization"]
        val queryToken = queryParams["token"]?.let { "Bearer $it" }
        if (!tokenManager.isValidBearer(authHeader ?: queryToken)) {
          writeJsonResponse(
            output,
            401,
            ActionResult(
              success = false,
              action = "auth",
              status = ActionStatus.FAILED,
              message = "Unauthorized: missing or invalid Bearer token",
              errorCode = "unauthorized",
            ).toJson(),
            closeConnection = true,
          )
          break
        }

        // WebSocket upgrade (/api/v1/events or /ws)
        val upgrade = request.headers["upgrade"]
        if (
          request.method == "GET" &&
            upgrade?.equals("websocket", ignoreCase = true) == true &&
            (path == "/api/v1/events" || path == "/ws")
        ) {
          handleWebSocketUpgrade(sock, input, output, request, remoteAddr)
          return
        }

        val clientId = request.headers["x-client-id"]?.take(48) ?: "http-$remoteAddr"
        val userAgent = request.headers["user-agent"]?.take(48) ?: "Local Client"
        stateManager.recordClientActivity(clientId, userAgent, remoteAddr, isWebSocket = false)

        // Rate limiting
        val limit = rateLimitProvider()
        val rateDecision = rateLimiter.tryAcquire(clientId, limit)
        if (!rateDecision.allowed) {
          writeJsonResponse(
            output,
            429,
            ActionResult(
              success = false,
              action = "rate_limit",
              status = ActionStatus.FAILED,
              message = "Rate limit exceeded ($limit requests/minute)",
              errorCode = "rate_limit_exceeded",
            ).toJson(),
            extraHeaders = mapOf("Retry-After" to rateDecision.retryAfterSeconds.toString()),
            closeConnection = false,
          )
          continue
        }

        // Parse JSON body if present
        val jsonBody =
          if (request.body.isEmpty()) {
            JSONObject()
          } else {
            try {
              JSONObject(String(request.body, StandardCharsets.UTF_8))
            } catch (_: Throwable) {
              writeJsonResponse(
                output,
                400,
                ActionResult(
                  success = false,
                  action = "json_parse",
                  status = ActionStatus.FAILED,
                  message = "Request body must be valid JSON object",
                  errorCode = "invalid_json",
                ).toJson(),
                closeConnection = false,
              )
              continue
            }
          }

        val dispatchResult =
          withTimeoutOrNull(REQUEST_EXECUTION_TIMEOUT_MS) {
            dispatcher.dispatch(
              method = request.method,
              path = path,
              queryParams = queryParams,
              body = jsonBody,
              source = "api",
            )
          }
            ?: ActionDispatcher.DispatchResponse(
              504,
              ActionResult(
                success = false,
                action = "timeout",
                status = ActionStatus.FAILED,
                message = "Action execution timed out after ${REQUEST_EXECUTION_TIMEOUT_MS}ms",
                errorCode = "request_timeout",
              ),
            )

        val close = request.headers["connection"]?.equals("close", ignoreCase = true) == true
        writeJsonResponse(
          output,
          dispatchResult.httpCode,
          dispatchResult.result.toJson(),
          extraHeaders = mapOf("X-RateLimit-Remaining" to rateDecision.remaining.toString()),
          closeConnection = close,
        )
        if (close) break
      }
    }
  }

  private fun handleWebSocketUpgrade(
    socket: Socket,
    input: BufferedInputStream,
    output: OutputStream,
    request: HttpRequest,
    remoteAddr: String,
  ) {
    val wsKey = request.headers["sec-websocket-key"]
    if (wsKey.isNullOrBlank()) {
      writeJsonResponse(
        output,
        400,
        ActionResult(
          success = false,
          action = "ws_handshake",
          status = ActionStatus.FAILED,
          message = "Missing Sec-WebSocket-Key",
          errorCode = "invalid_ws_handshake",
        ).toJson(),
        closeConnection = true,
      )
      return
    }

    val acceptSeed = "${wsKey.trim()}258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    val digest = MessageDigest.getInstance("SHA-1").digest(acceptSeed.toByteArray(StandardCharsets.UTF_8))
    val acceptValue = Base64.getEncoder().encodeToString(digest)

    val handshake =
      "HTTP/1.1 101 Switching Protocols\r\n" +
        "Upgrade: websocket\r\n" +
        "Connection: Upgrade\r\n" +
        "Sec-WebSocket-Accept: $acceptValue\r\n\r\n"
    synchronized(output) {
      output.write(handshake.toByteArray(StandardCharsets.US_ASCII))
      output.flush()
    }

    val clientId = "ws-${UUID.randomUUID().toString().take(8)}"
    val label = request.headers["user-agent"]?.take(48) ?: "WebSocket Subscriber"
    val wsClient = WebSocketClient(clientId, socket, output)
    wsSessions.add(wsClient)
    stateManager.recordClientActivity(clientId, label, remoteAddr, isWebSocket = true)

    wsClient.sendText(
      JSONObject().apply {
        put("event", "connected")
        put("client_id", clientId)
        put("automation_enabled", stateManager.automationEnabled.value)
      }.toString()
    )

    try {
      socket.soTimeout = 0
      while (!socket.isClosed) {
        val frame = readWebSocketFrame(input) ?: break
        when (frame.opcode) {
          0x8 -> { // Close
            wsClient.sendControl(0x8, ByteArray(0))
            break
          }
          0x9 -> { // Ping -> Pong
            wsClient.sendControl(0xA, frame.payload)
          }
          0x1 -> { // Text command (ping)
            val txt = String(frame.payload, StandardCharsets.UTF_8).trim()
            if (txt == "ping") {
              wsClient.sendText(JSONObject().put("event", "pong").toString())
            }
          }
        }
      }
    } catch (_: Throwable) {
      // Closed
    } finally {
      wsSessions.remove(wsClient)
      wsClient.close()
      stateManager.removeClient(clientId)
    }
  }

  private class WebSocketClient(
    val clientId: String,
    private val socket: Socket,
    private val output: OutputStream,
  ) {
    fun sendText(text: String): Boolean = sendFrame(0x1, text.toByteArray(StandardCharsets.UTF_8))

    fun sendControl(opcode: Int, payload: ByteArray): Boolean = sendFrame(opcode, payload)

    private fun sendFrame(opcode: Int, payload: ByteArray): Boolean {
      return synchronized(output) {
        if (socket.isClosed) return@synchronized false
        try {
          output.write(0x80 or (opcode and 0x0F))
          when {
            payload.size <= 125 -> output.write(payload.size)
            payload.size <= 65535 -> {
              output.write(126)
              output.write((payload.size shr 8) and 0xFF)
              output.write(payload.size and 0xFF)
            }
            else -> {
              output.write(127)
              val len = payload.size.toLong()
              for (shift in 56 downTo 0 step 8) {
                output.write(((len shr shift) and 0xFFL).toInt())
              }
            }
          }
          output.write(payload)
          output.flush()
          true
        } catch (_: Throwable) {
          false
        }
      }
    }

    fun close() {
      runCatching { socket.close() }
    }
  }

  private data class WsFrame(val opcode: Int, val payload: ByteArray)

  private fun readWebSocketFrame(input: InputStream): WsFrame? {
    val b1 = input.read()
    if (b1 < 0) return null
    val b2 = input.read()
    if (b2 < 0) return null
    val opcode = b1 and 0x0F
    val masked = (b2 and 0x80) != 0
    var len = (b2 and 0x7F).toLong()
    if (len == 126L) {
      val hi = input.read()
      val lo = input.read()
      if (hi < 0 || lo < 0) return null
      len = ((hi shl 8) or lo).toLong()
    } else if (len == 127L) {
      len = 0L
      for (i in 0 until 8) {
        val b = input.read()
        if (b < 0) return null
        len = (len shl 8) or (b.toLong() and 0xFF)
      }
    }
    if (len > MAX_BODY_BYTES) return null
    val mask = ByteArray(4)
    if (masked) {
      readFully(input, mask)
    }
    val payload = ByteArray(len.toInt())
    readFully(input, payload)
    if (masked) {
      for (i in payload.indices) {
        payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
      }
    }
    return WsFrame(opcode, payload)
  }

  private data class HttpRequest(
    val method: String,
    val target: String,
    val headers: Map<String, String>,
    val body: ByteArray,
  )

  private class HttpParseException(
    val statusCode: Int,
    val errorCode: String,
    message: String,
  ) : Exception(message)

  private fun readHttpRequest(input: BufferedInputStream): HttpRequest? {
    val firstLine = readAsciiLine(input) ?: return null
    if (firstLine.isBlank()) return null
    val parts = firstLine.split(' ')
    if (parts.size < 2) {
      throw HttpParseException(400, "bad_request_line", "Malformed HTTP request line")
    }
    val method = parts[0].uppercase()
    val target = parts[1]
    val headers = LinkedHashMap<String, String>()
    var headerLines = 0
    while (true) {
      val line = readAsciiLine(input) ?: throw EOFException("Unexpected EOF in headers")
      if (line.isEmpty()) break
      headerLines++
      if (headerLines > 64) {
        throw HttpParseException(431, "headers_too_large", "Too many HTTP headers")
      }
      val idx = line.indexOf(':')
      if (idx > 0) {
        val name = line.substring(0, idx).trim().lowercase()
        val value = line.substring(idx + 1).trim()
        headers[name] = value
      }
    }

    val contentLength =
      headers["content-length"]?.let { raw ->
        raw.toIntOrNull()
          ?: throw HttpParseException(400, "invalid_content_length", "Invalid Content-Length header")
      } ?: 0

    if (contentLength < 0) {
      throw HttpParseException(400, "invalid_content_length", "Negative Content-Length")
    }
    if (contentLength > MAX_BODY_BYTES) {
      throw HttpParseException(
        413,
        "payload_too_large",
        "Request body exceeds max limit of $MAX_BODY_BYTES bytes",
      )
    }

    val body = ByteArray(contentLength)
    if (contentLength > 0) {
      readFully(input, body)
    }
    return HttpRequest(method, target, headers, body)
  }

  private fun readAsciiLine(input: InputStream): String? {
    val out = ByteArrayOutputStream(128)
    var prev = -1
    var count = 0
    while (true) {
      val b = input.read()
      if (b == -1) {
        if (count == 0) return null
        break
      }
      count++
      if (count > 8192) {
        throw HttpParseException(414, "line_too_long", "HTTP header line exceeds 8192 bytes")
      }
      if (b == '\n'.code) {
        val raw = out.toByteArray()
        val len = if (prev == '\r'.code && raw.isNotEmpty()) raw.size - 1 else raw.size
        return String(raw, 0, len, StandardCharsets.US_ASCII)
      }
      out.write(b)
      prev = b
    }
    return String(out.toByteArray(), StandardCharsets.US_ASCII)
  }

  private fun readFully(input: InputStream, dest: ByteArray) {
    var offset = 0
    while (offset < dest.size) {
      val read = input.read(dest, offset, dest.size - offset)
      if (read < 0) throw EOFException("Unexpected EOF while reading body")
      offset += read
    }
  }

  private fun writeJsonResponse(
    output: OutputStream,
    statusCode: Int,
    json: JSONObject,
    extraHeaders: Map<String, String> = emptyMap(),
    closeConnection: Boolean = false,
  ) {
    val payload = json.toString().toByteArray(StandardCharsets.UTF_8)
    val reason =
      when (statusCode) {
        200 -> "OK"
        202 -> "Accepted"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        413 -> "Payload Too Large"
        423 -> "Locked"
        429 -> "Too Many Requests"
        503 -> "Service Unavailable"
        504 -> "Gateway Timeout"
        else -> "Error"
      }
    val sb =
      StringBuilder(256)
        .append("HTTP/1.1 ")
        .append(statusCode)
        .append(' ')
        .append(reason)
        .append("\r\n")
        .append("Content-Type: application/json; charset=utf-8\r\n")
        .append("Content-Length: ")
        .append(payload.size)
        .append("\r\n")
        .append("Cache-Control: no-store\r\n")
        .append("Connection: ")
        .append(if (closeConnection) "close" else "keep-alive")
        .append("\r\n")
    extraHeaders.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
    sb.append("\r\n")

    synchronized(output) {
      output.write(sb.toString().toByteArray(StandardCharsets.US_ASCII))
      output.write(payload)
      output.flush()
    }
  }

  private fun splitPathAndQuery(target: String): Pair<String, Map<String, String>> {
    val qIdx = target.indexOf('?')
    if (qIdx < 0) return target to emptyMap()
    val path = target.substring(0, qIdx)
    val rawQuery = target.substring(qIdx + 1)
    val params = LinkedHashMap<String, String>()
    rawQuery.split('&').forEach { pair ->
      if (pair.isBlank()) return@forEach
      val eq = pair.indexOf('=')
      val key =
        URLDecoder.decode(if (eq >= 0) pair.substring(0, eq) else pair, "UTF-8")
      val value =
        if (eq >= 0) URLDecoder.decode(pair.substring(eq + 1), "UTF-8") else ""
      params[key] = value
    }
    return path to params
  }

  companion object {
    const val MAX_BODY_BYTES = 256 * 1024
    private const val SOCKET_READ_TIMEOUT_MS = 15_000
    private const val REQUEST_EXECUTION_TIMEOUT_MS = 15_000L
  }
}
