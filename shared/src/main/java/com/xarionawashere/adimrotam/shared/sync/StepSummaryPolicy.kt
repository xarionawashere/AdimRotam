package com.xarionawashere.adimrotam.shared.sync

/**
 * Version-one daily summaries are snapshots, not deltas. Taking the larger count avoids
 * double-counting the same walk when both devices observe it; it intentionally does not add
 * disjoint activity from two devices because totals alone cannot prove interval overlap.
 */
internal object StepSummaryPolicy {
    fun mergedCount(localSteps: Int, remoteSteps: Int?): Int =
        maxOf(localSteps.coerceAtLeast(0), remoteSteps?.coerceAtLeast(0) ?: 0)

    fun shouldApply(incomingRevision: Long, storedRevision: Long, steps: Int): Boolean =
        incomingRevision > 0L && steps >= 0 && incomingRevision > storedRevision
}
