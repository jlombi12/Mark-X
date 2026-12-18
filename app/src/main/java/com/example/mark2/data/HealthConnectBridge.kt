package com.example.mark2.data

import android.content.Context
import android.util.Log
import androidx.activity.result.contract.ActivityResultContract
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 100% local read-only bridge to Samsung Health via Android Health Connect.
 * Reads the trailing 7 days of Exercise, Distance, Sleep, Steps, Active Calories,
 * plus latest Height and Weight with per-record-type isolation so partial permissions
 * never block core telemetry sync.
 */
object HealthConnectBridge {
    private const val TAG = "HealthConnectBridge"

    val REQUIRED_PERMISSIONS: Set<String> = setOf(
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(HeightRecord::class),
        HealthPermission.getReadPermission(WeightRecord::class),
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class)
    )

    fun createPermissionRequestContract(): ActivityResultContract<Set<String>, Set<String>> =
        PermissionController.createRequestPermissionResultContract()

    fun isAvailable(context: Context): Boolean = runCatching {
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    }.getOrDefault(false)

    suspend fun hasAllPermissions(context: Context): Boolean {
        if (!isAvailable(context)) return false
        return runCatching {
            val client = HealthConnectClient.getOrCreate(context)
            val granted = client.permissionController.getGrantedPermissions()
            granted.containsAll(REQUIRED_PERMISSIONS)
        }.onFailure { e ->
            Log.w(TAG, "Permission check failed: ${e.message}")
        }.getOrDefault(false)
    }

    suspend fun hasAnyPermission(context: Context): Boolean {
        if (!isAvailable(context)) return false
        return runCatching {
            val client = HealthConnectClient.getOrCreate(context)
            val granted = client.permissionController.getGrantedPermissions()
            REQUIRED_PERMISSIONS.any { it in granted }
        }.getOrDefault(false)
    }

    suspend fun readSevenDaySnapshot(context: Context): HealthSnapshot {
        if (!isAvailable(context)) {
            return HealthSnapshot(permissionsGranted = false, lastSyncedAt = 0L)
        }
        return runCatching {
            val client = HealthConnectClient.getOrCreate(context)
            val granted = client.permissionController.getGrantedPermissions()
            val canReadExercise = HealthPermission.getReadPermission(ExerciseSessionRecord::class) in granted
            val canReadDistance = HealthPermission.getReadPermission(DistanceRecord::class) in granted
            val canReadSleep = HealthPermission.getReadPermission(SleepSessionRecord::class) in granted
            val canReadSteps = HealthPermission.getReadPermission(StepsRecord::class) in granted
            val canReadHeight = HealthPermission.getReadPermission(HeightRecord::class) in granted
            val canReadWeight = HealthPermission.getReadPermission(WeightRecord::class) in granted
            val canReadActiveCals = HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class) in granted

            if (!canReadExercise && !canReadDistance && !canReadSleep && !canReadSteps &&
                !canReadHeight && !canReadWeight && !canReadActiveCals
            ) {
                return@runCatching HealthSnapshot(permissionsGranted = false, lastSyncedAt = 0L)
            }

            val now = Instant.now()
            val sevenDaysAgo = now.minus(7, ChronoUnit.DAYS)
            val oneYearAgo = now.minus(365, ChronoUnit.DAYS)
            val timeRange = TimeRangeFilter.between(sevenDaysAgo, now)
            val bodyRange = TimeRangeFilter.between(oneYearAgo, now)
            val zone = ZoneId.systemDefault()

            val exercises = if (canReadExercise) {
                try {
                    client.readRecords(
                        ReadRecordsRequest(
                            recordType = ExerciseSessionRecord::class,
                            timeRangeFilter = timeRange
                        )
                    ).records
                } catch (e: Exception) {
                    Log.w(TAG, "Exercise read skipped: ${e.message}")
                    emptyList()
                }
            } else emptyList()

            val distances = if (canReadDistance) {
                try {
                    client.readRecords(
                        ReadRecordsRequest(
                            recordType = DistanceRecord::class,
                            timeRangeFilter = timeRange
                        )
                    ).records
                } catch (e: Exception) {
                    Log.w(TAG, "Distance read skipped: ${e.message}")
                    emptyList()
                }
            } else emptyList()

            val sleeps = if (canReadSleep) {
                try {
                    client.readRecords(
                        ReadRecordsRequest(
                            recordType = SleepSessionRecord::class,
                            timeRangeFilter = timeRange
                        )
                    ).records
                } catch (e: Exception) {
                    Log.w(TAG, "Sleep read skipped: ${e.message}")
                    emptyList()
                }
            } else emptyList()

            val steps = if (canReadSteps) {
                try {
                    client.readRecords(
                        ReadRecordsRequest(
                            recordType = StepsRecord::class,
                            timeRangeFilter = timeRange
                        )
                    ).records
                } catch (e: Exception) {
                    Log.w(TAG, "Steps read skipped: ${e.message}")
                    emptyList()
                }
            } else emptyList()

            val heightInches = if (canReadHeight) {
                try {
                    val records = client.readRecords(
                        ReadRecordsRequest(
                            recordType = HeightRecord::class,
                            timeRangeFilter = bodyRange
                        )
                    ).records
                    val latest = records.maxByOrNull { it.time }
                    if (latest != null) round1(latest.height.inInches) else 0.0
                } catch (e: Exception) {
                    Log.w(TAG, "Height read skipped: ${e.message}")
                    0.0
                }
            } else 0.0

            val weightLbs = if (canReadWeight) {
                try {
                    val records = client.readRecords(
                        ReadRecordsRequest(
                            recordType = WeightRecord::class,
                            timeRangeFilter = bodyRange
                        )
                    ).records
                    val latest = records.maxByOrNull { it.time }
                    if (latest != null) round1(latest.weight.inPounds) else 0.0
                } catch (e: Exception) {
                    Log.w(TAG, "Weight read skipped: ${e.message}")
                    0.0
                }
            } else 0.0

            val activeCalories7d = if (canReadActiveCals) {
                try {
                    val records = client.readRecords(
                        ReadRecordsRequest(
                            recordType = ActiveCaloriesBurnedRecord::class,
                            timeRangeFilter = timeRange
                        )
                    ).records
                    records.sumOf { it.energy.inKilocalories }.roundToInt().coerceAtLeast(0)
                } catch (e: Exception) {
                    Log.w(TAG, "Active calories read skipped: ${e.message}")
                    0
                }
            } else 0

            val recentSessions = exercises
                .sortedByDescending { it.startTime }
                .take(10)
                .map { session ->
                    val durationMins = Duration.between(session.startTime, session.endTime)
                        .toMinutes()
                        .toInt()
                        .coerceAtLeast(1)
                    val sessionMiles = distances
                        .filter { d ->
                            !d.endTime.isBefore(session.startTime) && !d.startTime.isAfter(session.endTime)
                        }
                        .sumOf { it.distance.inMiles }
                    val typeLabel = exerciseTypeLabel(session.exerciseType)
                    HealthWorkoutSummary(
                        dateIso = session.startTime.atZone(zone).toLocalDate().toString(),
                        type = typeLabel,
                        title = session.title?.trim().takeUnless { it.isNullOrBlank() } ?: typeLabel,
                        durationMinutes = durationMins,
                        distanceMiles = round2(sessionMiles)
                    )
                }

            val runCount = exercises.count { s ->
                s.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING ||
                    s.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL ||
                    s.title.orEmpty().contains("run", ignoreCase = true) ||
                    s.title.orEmpty().contains("jog", ignoreCase = true)
            }

            val sessionDistanceTotal = recentSessions.sumOf { it.distanceMiles }
            val rawDistanceTotal = distances.sumOf { it.distance.inMiles }
            val totalMiles = round2(if (rawDistanceTotal > 0.0) rawDistanceTotal else sessionDistanceTotal)

            // Group sleep sessions by wake-up local date so multi-segment nights combine accurately
            val sleepHoursByDate = linkedMapOf<LocalDate, Double>()
            sleeps.forEach { s ->
                val wakeDate = s.endTime.atZone(zone).toLocalDate()
                val hours = Duration.between(s.startTime, s.endTime).toMinutes() / 60.0
                if (hours in 0.25..18.0) {
                    sleepHoursByDate[wakeDate] = (sleepHoursByDate[wakeDate] ?: 0.0) + hours
                }
            }
            val avgSleep = if (sleepHoursByDate.isNotEmpty()) {
                round1(sleepHoursByDate.values.average())
            } else 0.0
            val today = LocalDate.now(zone)
            val lastNightSleep = round1(
                sleepHoursByDate[today]
                    ?: sleepHoursByDate[today.minusDays(1)]
                    ?: sleepHoursByDate.entries.maxByOrNull { it.key }?.value
                    ?: 0.0
            )

            val totalSteps = steps.sumOf { it.count }

            HealthSnapshot(
                sevenDayRunCount = runCount,
                sevenDayWorkoutCount = exercises.size,
                totalDistanceMiles = totalMiles,
                totalSteps7d = totalSteps,
                recentSessions = recentSessions,
                avgSleepHours = avgSleep,
                lastNightSleepHours = lastNightSleep,
                heightInches = heightInches,
                weightLbs = weightLbs,
                activeCalories7d = activeCalories7d,
                permissionsGranted = granted.containsAll(REQUIRED_PERMISSIONS),
                lastSyncedAt = System.currentTimeMillis()
            )
        }.onFailure { e ->
            Log.e(TAG, "Health Connect read failed: ${e.message}", e)
        }.getOrElse {
            HealthSnapshot(permissionsGranted = false, lastSyncedAt = 0L)
        }
    }

    private fun exerciseTypeLabel(type: Int): String = when (type) {
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "Run"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "Treadmill Run"
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "Walk"
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "Hike"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "Cycling"
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
        ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "Strength"
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "Yoga"
        ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING -> "Mobility"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "Swim"
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "HIIT"
        else -> "Workout"
    }

    private fun round1(value: Double): Double = (value * 10.0).roundToInt() / 10.0
    private fun round2(value: Double): Double = (value * 100.0).roundToInt() / 100.0

    fun formatCompactContext(snapshot: HealthSnapshot): String {
        if (snapshot.lastSyncedAt <= 0L && !snapshot.permissionsGranted) {
            return "Samsung Health (Health Connect): Not connected yet."
        }
        return buildString {
            append("Samsung Health (7d): ")
            append("${snapshot.sevenDayRunCount} run(s), ${snapshot.sevenDayWorkoutCount} total workout(s), ")
            append(String.format(Locale.US, "%.1f mi", snapshot.totalDistanceMiles))
            if (snapshot.totalSteps7d > 0L) {
                append(", ${snapshot.totalSteps7d} steps")
            }
            if (snapshot.activeCalories7d > 0) {
                append(", ${snapshot.activeCalories7d} active kcal")
            }
            if (snapshot.avgSleepHours > 0.0 || snapshot.lastNightSleepHours > 0.0) {
                append(" | Sleep: avg ${String.format(Locale.US, "%.1f", snapshot.avgSleepHours)}h")
                if (snapshot.lastNightSleepHours > 0.0) {
                    append(" (last night ${String.format(Locale.US, "%.1f", snapshot.lastNightSleepHours)}h)")
                }
            }
            if (snapshot.heightInches > 0.0 || snapshot.weightLbs > 0.0) {
                val parts = mutableListOf<String>()
                if (snapshot.heightInches > 0.0) parts.add(formatHeightFeetInches(snapshot.heightInches))
                if (snapshot.weightLbs > 0.0) parts.add("${String.format(Locale.US, "%.1f", snapshot.weightLbs)} lb")
                append(" | Body: ${parts.joinToString(", ")}")
            }
            if (snapshot.recentSessions.isNotEmpty()) {
                val recentStr = snapshot.recentSessions.take(4).joinToString("; ") { s ->
                    val dist = if (s.distanceMiles > 0.05) " ${String.format(Locale.US, "%.1fmi", s.distanceMiles)}" else ""
                    "${s.dateIso} ${s.title} (${s.durationMinutes}m$dist)"
                }
                append("\nRecent Samsung Health Sessions: $recentStr")
            }
        }
    }

    fun formatHeightFeetInches(totalInches: Double): String {
        if (totalInches <= 0.0) return "—"
        val rounded = totalInches.roundToInt()
        val feet = rounded / 12
        val inches = rounded % 12
        return "${feet}'${inches}\""
    }
}
