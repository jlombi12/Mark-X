package com.example.mark2.domain

import com.example.mark2.data.CoachTelemetrySnapshot
import com.example.mark2.data.HealthConnectBridge
import com.example.mark2.data.HealthSnapshot
import com.example.mark2.data.VaultRepository
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Deterministic Coach Telemetry Commis (0 LLM calls).
 * Aggregates Samsung Health / Health Connect data, manual body baselines, 7-day habits,
 * qualitative planned meals from Meal_Plan.md (strictly NO calorie/macro fabrication),
 * shift load, and deterministic recovery/load pattern alerts into coach_telemetry.json.
 */
object CoachTelemetryAggregator {

    private val sorenessKeywords = listOf(
        "tight", "sore", "ache", "pain", "calf", "calves", "knee", "shin", "hamstring", "achilles", "fatigue"
    )

    fun refresh(
        repository: VaultRepository,
        today: LocalDate = LocalDate.now()
    ): CoachTelemetrySnapshot {
        val existing = repository.coachTelemetry.value
        val health = repository.healthSnapshot.value
        val habits = repository.habits.value
        val athleticsEntries = repository.athleticsLogEntries.value

        // 1. Running metrics & average pace from recent running sessions
        val runSessions = health.recentSessions.filter { s ->
            s.type.contains("run", ignoreCase = true) ||
                s.title.contains("run", ignoreCase = true) ||
                s.title.contains("jog", ignoreCase = true)
        }
        val pacedRuns = runSessions.filter { it.distanceMiles >= 0.25 && it.durationMinutes > 0 }
        val avgPaceLabel = if (pacedRuns.isNotEmpty()) {
            val totalMins = pacedRuns.sumOf { it.durationMinutes }.toDouble()
            val totalMiles = pacedRuns.sumOf { it.distanceMiles }
            if (totalMiles > 0.0) formatPaceMinPerMile(totalMins / totalMiles) else ""
        } else {
            ""
        }

        // 2. 7-day habit completion percentage
        val habitPct = if (habits.isNotEmpty()) {
            val logged = habits.sumOf { it.daysLogged.size }
            val target = habits.sumOf { it.target.coerceAtLeast(1) }.coerceAtLeast(1)
            ((logged * 100.0) / target).roundToInt().coerceIn(0, 100)
        } else {
            0
        }

        // 3. Qualitative meals from Meal_Plan.md (meal names/status only — zero nutrition math)
        val plannedMeals = repository.mealPlan.value
            .lines()
            .map { it.trim() }
            .filter { it.startsWith("- [ ]") }
            .map { it.removePrefix("- [ ]").trim() }
            .filter { it.isNotBlank() }
            .take(6)

        // 4. Work shift load across trailing 3 days through upcoming 3 days (7-day window)
        var workShiftCount = 0
        for (offset in -3L..3L) {
            val d = today.plusDays(offset)
            val (shiftStr, _) = SituationCompiler.resolveShiftForDate(repository, d)
            if (TemporalCompass.parseShiftMinutes(shiftStr) != null) {
                workShiftCount++
            }
        }

        // 5. Deterministic pattern scout alert
        val recentLogBlob = athleticsEntries.take(6).joinToString(" ").lowercase(Locale.US)
        val (patternAlert, patternTopic) = when {
            health.avgSleepHours in 0.1..6.3 && health.lastNightSleepHours in 0.1..6.0 -> {
                val avgStr = String.format(Locale.US, "%.1f", health.avgSleepHours)
                val lastStr = String.format(Locale.US, "%.1f", health.lastNightSleepHours)
                "Low sleep trend (${avgStr}h 7d avg, ${lastStr}h last night) across $workShiftCount shift(s) this week." to
                    "evidence-based sleep recovery and easy aerobic pacing after short sleep"
            }
            health.totalDistanceMiles >= 20.0 || health.sevenDayRunCount >= 5 -> {
                val miStr = String.format(Locale.US, "%.1f", health.totalDistanceMiles)
                "Running load spike: ${health.sevenDayRunCount} runs (${miStr} mi) in the last 7 days." to
                    "endurance running load management, lower-leg mobility, and recovery pacing"
            }
            sorenessKeywords.any { recentLogBlob.contains(it) } -> {
                "Recent athletics log mentions soreness or tightness — prioritize recovery work." to
                    "gentle runner mobility warmups and active recovery protocol for lower-leg tightness"
            }
            workShiftCount >= 5 && health.avgSleepHours in 0.1..6.7 -> {
                val avgStr = String.format(Locale.US, "%.1f", health.avgSleepHours)
                "Dense shift week ($workShiftCount work shifts in 7d window) with ${avgStr}h avg sleep." to
                    "sustainable endurance training and recovery habits during heavy shift schedules"
            }
            else -> null to ""
        }

        val updated = CoachTelemetrySnapshot(
            manualHeightInches = existing.manualHeightInches,
            manualWeightLbs = existing.manualWeightLbs,
            activityTier = existing.activityTier.ifBlank { "Moderate" },
            sevenDayRunMiles = health.totalDistanceMiles,
            sevenDayRunCount = health.sevenDayRunCount,
            avgRunPaceMinPerMile = avgPaceLabel,
            avgSleepHours7d = health.avgSleepHours,
            lastNightSleepHours = health.lastNightSleepHours,
            steps7d = health.totalSteps7d,
            activeCalories7d = health.activeCalories7d,
            habitCompletionPct7d = habitPct,
            plannedMealsToday = plannedMeals,
            workShiftsInWindow = workShiftCount,
            patternAlert = patternAlert,
            patternTopicSuggestion = patternTopic,
            lastHealthSyncAt = health.lastSyncedAt,
            updatedAt = System.currentTimeMillis()
        )

        repository.saveCoachTelemetry(updated)
        return updated
    }

    fun formatCompactPromptSummary(
        telemetry: CoachTelemetrySnapshot,
        health: HealthSnapshot
    ): String {
        val effHeight = if (health.heightInches > 0.0) health.heightInches else telemetry.manualHeightInches
        val effWeight = if (health.weightLbs > 0.0) health.weightLbs else telemetry.manualWeightLbs

        return buildString {
            val pacePart = if (telemetry.avgRunPaceMinPerMile.isNotBlank()) {
                ", avg pace ${telemetry.avgRunPaceMinPerMile}"
            } else ""
            appendLine(
                "- 7d Running: ${telemetry.sevenDayRunCount} run(s), ${String.format(Locale.US, "%.1f", telemetry.sevenDayRunMiles)} mi$pacePart"
            )
            if (telemetry.avgSleepHours7d > 0.0 || telemetry.lastNightSleepHours > 0.0) {
                appendLine(
                    "- Sleep: 7d avg ${String.format(Locale.US, "%.1f", telemetry.avgSleepHours7d)}h, last night ${String.format(Locale.US, "%.1f", telemetry.lastNightSleepHours)}h"
                )
            }
            val bodyParts = mutableListOf<String>()
            if (effHeight > 0.0) bodyParts.add(HealthConnectBridge.formatHeightFeetInches(effHeight))
            if (effWeight > 0.0) bodyParts.add("${String.format(Locale.US, "%.1f", effWeight)} lb")
            bodyParts.add("Tier: ${telemetry.activityTier}")
            if (telemetry.steps7d > 0L) bodyParts.add("${telemetry.steps7d} steps (7d)")
            if (telemetry.activeCalories7d > 0) bodyParts.add("${telemetry.activeCalories7d} active kcal (7d)")
            appendLine("- Body & Activity: ${bodyParts.joinToString(" • ")}")
            appendLine("- 7d Habit Completion: ${telemetry.habitCompletionPct7d}% | Work Shifts (±3d window): ${telemetry.workShiftsInWindow}")
            if (telemetry.plannedMealsToday.isNotEmpty()) {
                appendLine("- Planned Meals on Deck (qualitative only — do NOT estimate calories/macros): ${telemetry.plannedMealsToday.take(4).joinToString(", ")}")
            }
            if (!telemetry.patternAlert.isNullOrBlank()) {
                append("- Pattern Flag: ${telemetry.patternAlert}")
            }
        }.trim()
    }

    private fun formatPaceMinPerMile(minutesPerMile: Double): String {
        if (minutesPerMile <= 0.0 || minutesPerMile.isNaN() || minutesPerMile.isInfinite()) return ""
        val totalSeconds = (minutesPerMile * 60.0).roundToInt()
        val mins = totalSeconds / 60
        val secs = totalSeconds % 60
        return String.format(Locale.US, "%d:%02d/mi", mins, secs)
    }
}
