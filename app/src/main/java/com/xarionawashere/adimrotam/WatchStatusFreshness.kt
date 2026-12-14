package com.xarionawashere.adimrotam

/** Pure time-based status freshness rule; does not infer physical Bluetooth connectivity. */
internal object WatchStatusFreshness {
    const val DEFAULT_STALE_AFTER_MILLIS = 5 * 60 * 1_000L
    const val DEFAULT_FUTURE_TOLERANCE_MILLIS = 2 * 60 * 1_000L

    fun isStale(
        publishedAtMillis: Long?,
        nowMillis: Long,
        staleAfterMillis: Long = DEFAULT_STALE_AFTER_MILLIS,
        futureToleranceMillis: Long = DEFAULT_FUTURE_TOLERANCE_MILLIS
    ): Boolean {
        if (publishedAtMillis == null || publishedAtMillis <= 0L) return true
        if (staleAfterMillis < 0L || futureToleranceMillis < 0L) return true
        val ageMillis = nowMillis - publishedAtMillis
        return ageMillis > staleAfterMillis || ageMillis < -futureToleranceMillis
    }
}
