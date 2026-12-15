package com.xarionawashere.adimrotam.data.repository

import com.xarionawashere.adimrotam.domain.model.DailySteps
import com.xarionawashere.adimrotam.domain.model.WorkoutSummary
import com.xarionawashere.adimrotam.domain.model.WorkoutTrackPoint
import com.xarionawashere.adimrotam.domain.route.FavoriteRoute
import com.xarionawashere.adimrotam.domain.route.HeartRateSample
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import java.time.LocalDate

/**
 * Local-first contract consumed by UI screens.
 *
 * The interface intentionally exposes fitness operations, not SQLite details. Implementations
 * must keep user data on-device and preserve existing data when the schema is upgraded.
 */
internal interface FitnessRepository {
    fun getStepsForDay(dayKey: String = LocalDate.now().toString()): Int
    fun getLastSevenDays(): List<DailySteps>
    fun getAllDailySteps(): List<DailySteps>
    fun getDailyGoal(): Int
    fun setDailyGoal(goal: Int)
    fun getSharedSettings(): SharedSettings
    fun isTrackingEnabled(): Boolean
    fun setTrackingEnabled(enabled: Boolean)

    fun getActiveWorkout(): WorkoutSummary?
    fun getRecentWorkouts(limit: Int = 50): List<WorkoutSummary>
    fun getWorkout(id: Long): WorkoutSummary?
    fun getWorkoutElapsedSeconds(workoutId: Long, nowMillis: Long = System.currentTimeMillis()): Long
    fun getTrackPoints(workoutId: Long): List<WorkoutTrackPoint>

    fun saveFavoriteRoute(name: String, sourceWorkoutId: Long?, points: List<WorkoutTrackPoint>): Long
    fun getFavoriteRoutes(): List<FavoriteRoute>
    fun getFavoriteRoute(routeId: Long): FavoriteRoute?
    fun deleteFavoriteRoute(routeId: Long)

    fun addHeartRateSample(workoutId: Long, timestampMillis: Long, bpm: Int)
    fun getHeartRateSamples(workoutId: Long): List<HeartRateSample>
    fun getProfileAge(): Int
    fun setProfileAge(age: Int)

    fun isAutoWalkEnabled(): Boolean
    fun setAutoWalkEnabled(enabled: Boolean)
    fun isVoiceCoachEnabled(): Boolean
    fun setVoiceCoachEnabled(enabled: Boolean)

    fun exportBackupJson(): String
    fun restoreBackupJson(json: String)
}
