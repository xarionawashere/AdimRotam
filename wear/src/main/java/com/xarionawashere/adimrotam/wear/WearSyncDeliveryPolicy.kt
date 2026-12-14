package com.xarionawashere.adimrotam.wear

/** Bounded retry cadence for durable outbound items awaiting a phone-side ACK. */
internal object WearSyncDeliveryPolicy {
    private val retryDelaysMillis = longArrayOf(5_000L, 15_000L, 30_000L, 60_000L, 300_000L)

    fun retryDelayMillis(attemptCount: Int): Long {
        if (attemptCount <= 0) return 0L
        return retryDelaysMillis[(attemptCount - 1).coerceAtMost(retryDelaysMillis.lastIndex)]
    }

    fun remainingDelayMillis(attemptCount: Int, lastAttemptAtMillis: Long, nowMillis: Long): Long {
        if (attemptCount <= 0 || lastAttemptAtMillis <= 0L) return 0L
        return (retryDelayMillis(attemptCount) - (nowMillis - lastAttemptAtMillis).coerceAtLeast(0L))
            .coerceAtLeast(0L)
    }
}
