package com.example.aca.security

import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

/** Sliding-window rate limiter per client key to protect device resources. */
class RateLimiter(private val windowMs: Long = 60_000L) {
  private val buckets = ConcurrentHashMap<String, ArrayDeque<Long>>()

  data class Decision(
    val allowed: Boolean,
    val remaining: Int,
    val retryAfterSeconds: Int,
  )

  fun tryAcquire(clientKey: String, limitPerMinute: Int, nowMs: Long = System.currentTimeMillis()): Decision {
    val effectiveLimit = limitPerMinute.coerceAtLeast(1)
    val deque = buckets.computeIfAbsent(clientKey) { ArrayDeque() }
    synchronized(deque) {
      val cutoff = nowMs - windowMs
      while (deque.isNotEmpty() && deque.peekFirst() <= cutoff) {
        deque.removeFirst()
      }
      if (deque.size >= effectiveLimit) {
        val oldest = deque.peekFirst() ?: nowMs
        val waitMs = (oldest + windowMs - nowMs).coerceAtLeast(1000L)
        val retryAfter = ((waitMs + 999L) / 1000L).toInt()
        return Decision(allowed = false, remaining = 0, retryAfterSeconds = retryAfter)
      }
      deque.addLast(nowMs)
      return Decision(
        allowed = true,
        remaining = (effectiveLimit - deque.size).coerceAtLeast(0),
        retryAfterSeconds = 0,
      )
    }
  }

  fun clear() {
    buckets.clear()
  }
}
