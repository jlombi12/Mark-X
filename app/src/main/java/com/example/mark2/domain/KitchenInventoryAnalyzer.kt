package com.example.mark2.domain

import com.example.mark2.data.InventoryZoneItem
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Parsed inventory item that carries an expiration or use-soon cue.
 */
data class ExpiringInventoryItem(
    val item: InventoryZoneItem,
    val cleanName: String,
    val urgencyLabel: String,
    val daysRemaining: Int
)

/**
 * Structured representation of a parsed line in the active meal plan.
 */
data class ParsedMealPlanItem(
    val rawLine: String,
    val title: String,
    val slotLabel: String, // "Dinner" | "Breakfast" | "Meal"
    val dayHint: String?,  // e.g. "Mon", "Tue", ...
    val isCooked: Boolean
)

/**
 * Pure Kotlin deterministic analyzer for Kitchen inventory expiration cues and meal plan lines.
 */
object KitchenInventoryAnalyzer {

    private val isoDateRegex = Regex(
        """(?:\b(?:exp(?:ires?)?|use\s*by|best\s*by|sell\s*by)\b[:\s-]*)?(\d{4}-\d{2}-\d{2})""",
        RegexOption.IGNORE_CASE
    )
    private val slashDateRegex = Regex(
        """(?:\b(?:exp(?:ires?)?|use\s*by|best\s*by|sell\s*by)\b[:\s-]*|[\[(]\s*)(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?\s*[)\]]?""",
        RegexOption.IGNORE_CASE
    )
    private val relativeDaysRegex = Regex(
        """(?:\b(?:exp(?:ires?)?|in|use\s*in)\s*)?(\d+)\s*(?:d\b|days?\b)""",
        RegexOption.IGNORE_CASE
    )
    private val urgentKeywordRegex = Regex(
        """\b(use\s*soon|eat\s*soon|expiring(?:\s*soon)?|use\s*today|eat\s*today|expires?\s*today|tomorrow)\b""",
        RegexOption.IGNORE_CASE
    )
    private val metadataTagStripRegex = Regex(
        """\s*[\[(][^)\]]*(?:exp|use\s*by|best\s*by|sell\s*by|use\s*soon|eat\s*soon|today|tomorrow|\d{4}-\d{2}-\d{2}|\d{1,2}/\d{1,2}|\d+\s*d(?:ays?)?)[^)\]]*[\])]""",
        RegexOption.IGNORE_CASE
    )
    private val dayPrefixRegex = Regex(
        """^(Mon|Tue|Wed|Thu|Fri|Sat|Sun)(?:day|sday|nesday|rsday|urday)?\s*[:\-–]\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )

    fun findExpiringSoon(
        items: List<InventoryZoneItem>,
        today: LocalDate = LocalDate.now(),
        horizonDays: Int = 3
    ): List<ExpiringInventoryItem> {
        val result = mutableListOf<ExpiringInventoryItem>()
        for (item in items) {
            if (item.checked) continue
            val raw = item.name.trim()
            if (raw.isBlank()) continue

            val daysRemaining = extractDaysUntilExpiry(raw, today) ?: continue
            if (daysRemaining > horizonDays) continue

            val urgencyLabel = when {
                daysRemaining < 0 -> "Check today"
                daysRemaining == 0 -> "Today"
                daysRemaining == 1 -> "Tomorrow"
                else -> "In ${daysRemaining}d"
            }

            val cleanName = raw
                .replace(metadataTagStripRegex, "")
                .replace(Regex("""\s*[-•|]\s*(?:exp(?:ires?)?|use\s*by|best\s*by|sell\s*by|use\s*soon|eat\s*soon).*$""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
                .ifBlank { raw }

            result.add(
                ExpiringInventoryItem(
                    item = item,
                    cleanName = cleanName,
                    urgencyLabel = urgencyLabel,
                    daysRemaining = daysRemaining
                )
            )
        }
        return result.sortedWith(compareBy<ExpiringInventoryItem> { it.daysRemaining }.thenBy { it.cleanName.lowercase(Locale.US) })
    }

    private fun extractDaysUntilExpiry(raw: String, today: LocalDate): Int? {
        isoDateRegex.find(raw)?.let { match ->
            val parsed = runCatching { LocalDate.parse(match.groupValues[1]) }.getOrNull()
            if (parsed != null) {
                return ChronoUnit.DAYS.between(today, parsed).toInt()
            }
        }

        slashDateRegex.find(raw)?.let { match ->
            val month = match.groupValues[1].toIntOrNull()
            val day = match.groupValues[2].toIntOrNull()
            val rawYear = match.groupValues[3].toIntOrNull()
            if (month != null && day != null && month in 1..12 && day in 1..31) {
                val resolvedYear = when {
                    rawYear == null -> {
                        val candidate = runCatching { LocalDate.of(today.year, month, day) }.getOrNull()
                        if (candidate != null && ChronoUnit.DAYS.between(today, candidate) < -60) {
                            today.year + 1
                        } else {
                            today.year
                        }
                    }
                    rawYear < 100 -> 2000 + rawYear
                    else -> rawYear
                }
                val parsed = runCatching { LocalDate.of(resolvedYear, month, day) }.getOrNull()
                if (parsed != null) {
                    return ChronoUnit.DAYS.between(today, parsed).toInt()
                }
            }
        }

        urgentKeywordRegex.find(raw)?.let { match ->
            val kw = match.groupValues[1].lowercase(Locale.US)
            return when {
                kw.contains("today") -> 0
                kw.contains("tomorrow") -> 1
                else -> 2
            }
        }

        relativeDaysRegex.find(raw)?.let { match ->
            val days = match.groupValues[1].toIntOrNull()
            if (days != null && days in 0..14) {
                return days
            }
        }

        return null
    }

    fun parseMealPlan(mealPlanText: String): List<ParsedMealPlanItem> {
        if (mealPlanText.isBlank()) return emptyList()
        val parsed = mutableListOf<ParsedMealPlanItem>()
        for (line in mealPlanText.lines()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("- [")) continue
            val isCooked = trimmed.startsWith("- [x]", ignoreCase = true)
            var body = trimmed
                .removePrefix("- [x]")
                .removePrefix("- [X]")
                .removePrefix("- [ ]")
                .trim()
            if (body.isBlank()) continue

            // Strip legacy pipe metadata if present
            body = body.replace(Regex("""\s*\|\s*id:.*$""", RegexOption.IGNORE_CASE), "").trim()

            var slotLabel = "Dinner"
            when {
                body.contains("(Breakfast)", ignoreCase = true) || body.startsWith("[breakfast]", ignoreCase = true) -> {
                    slotLabel = "Breakfast"
                }
                body.contains("(Dinner)", ignoreCase = true) || body.startsWith("[dinner]", ignoreCase = true) -> {
                    slotLabel = "Dinner"
                }
                body.contains("(Lunch)", ignoreCase = true) -> {
                    slotLabel = "Lunch"
                }
            }

            body = body
                .replace(Regex("""^\[(dinner|breakfast|lunch)]\s*""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s*\((dinner|breakfast|lunch)\)\s*$""", RegexOption.IGNORE_CASE), "")
                .trim()

            var dayHint: String? = null
            dayPrefixRegex.find(body)?.let { dm ->
                dayHint = dm.groupValues[1].lowercase(Locale.US)
                    .replaceFirstChar { it.titlecase(Locale.US) }
                body = dm.groupValues[2].trim()
            }

            if (body.isNotBlank()) {
                parsed.add(
                    ParsedMealPlanItem(
                        rawLine = trimmed,
                        title = body,
                        slotLabel = slotLabel,
                        dayHint = dayHint,
                        isCooked = isCooked
                    )
                )
            }
        }
        return parsed
    }
}
