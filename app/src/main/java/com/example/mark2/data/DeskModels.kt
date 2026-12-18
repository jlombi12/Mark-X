package com.example.mark2.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Actionable step under a Marble Pillar in The Desk workspace.
 */
@Serializable
data class PillarGoalStep(
    val id: String,
    val text: String,
    val completed: Boolean = false
)

/**
 * Research note or external reference pinned to a Marble Pillar.
 */
@Serializable
data class PillarResearchPin(
    val id: String,
    val title: String,
    val snippet: String,
    @SerialName("vault_path_or_url") val vaultPathOrUrl: String,
    @SerialName("pinned_at_epoch_ms") val pinnedAtEpochMs: Long = System.currentTimeMillis()
)

/**
 * Strategic life/work Marble Pillar persisted in `10_System/state/desk_pillars.json`
 * inside a [VersionedStateEnvelope] (`schema_version = 1`).
 */
@Serializable
data class DeskPillar(
    val id: String,
    val title: String,
    val subtitle: String,
    @SerialName("accent_key") val accentKey: String,
    @SerialName("goal_steps") val goalSteps: List<PillarGoalStep> = emptyList(),
    @SerialName("research_pins") val researchPins: List<PillarResearchPin> = emptyList(),
    @SerialName("updated_at_epoch_ms") val updatedAtEpochMs: Long = System.currentTimeMillis()
)

@Serializable
data class DeskPillarsData(
    val pillars: List<DeskPillar> = emptyList()
)

/**
 * Asset classification governing deterministic market polling hygiene:
 * - [EQUITY]: Intraday-eligible stocks & ETFs.
 * - [MUTUAL_FUND_DAILY_NAV]: Mutual funds priced once per trading day at NAV close (e.g., 5-letter `*X` tickers).
 * - [CASH_MMF]: Money market funds / cash sweep positions (stable $1.00 NAV; never intraday polled).
 */
@Serializable
enum class AssetType {
    EQUITY,
    MUTUAL_FUND_DAILY_NAV,
    CASH_MMF
}

/**
 * Single daily closing price point for a 7-day deterministic price or portfolio series.
 */
@Serializable
data class DailyPricePoint(
    @SerialName("date_iso") val dateIso: String,
    @SerialName("close_price") val closePrice: Double
)

/**
 * Individual holding in The Desk portfolio.
 */
@Serializable
data class PortfolioHolding(
    val symbol: String,
    val name: String,
    @SerialName("asset_type") val assetType: AssetType,
    val shares: Double,
    @SerialName("last_price") val lastPrice: Double = 0.0,
    @SerialName("previous_close") val previousClose: Double = 0.0,
    @SerialName("seven_day_history") val sevenDayHistory: List<DailyPricePoint> = emptyList(),
    @SerialName("last_updated_epoch_ms") val lastUpdatedEpochMs: Long = 0L,
    @SerialName("is_stale") val isStale: Boolean = false
)

/**
 * Deterministic portfolio rollup persisted in `10_System/state/portfolio.json`
 * inside a [VersionedStateEnvelope] (`schema_version = 1`).
 */
@Serializable
data class PortfolioSnapshot(
    val holdings: List<PortfolioHolding> = emptyList(),
    @SerialName("total_value") val totalValue: Double = 0.0,
    @SerialName("day_change_dollars") val dayChangeDollars: Double = 0.0,
    @SerialName("day_change_percent") val dayChangePercent: Double = 0.0,
    @SerialName("seven_day_total_series") val sevenDayTotalSeries: List<DailyPricePoint> = emptyList(),
    @SerialName("last_synced_epoch_ms") val lastSyncedEpochMs: Long = 0L
)

/**
 * Strictly read-only sector brief persisted exclusively in `10_System/state/desk_sector_reports.json`
 * inside a [VersionedStateEnvelope] (`schema_version = 1`).
 */
@Serializable
data class DeskSectorReport(
    val id: String,
    @SerialName("sector_name") val sectorName: String,
    @SerialName("tracked_symbols") val trackedSymbols: List<String> = emptyList(),
    @SerialName("headline_bullets") val headlineBullets: List<String> = emptyList(),
    @SerialName("source_urls") val sourceUrls: List<String> = emptyList(),
    @SerialName("updated_at_epoch_ms") val updatedAtEpochMs: Long = 0L,
    @SerialName("is_read_only") val isReadOnly: Boolean = true
)

@Serializable
data class DeskSectorReportsData(
    val reports: List<DeskSectorReport> = emptyList()
)

/**
 * Optional starter Marble Pillars template retained strictly for opt-in templates or tests.
 * Never auto-seeded on boot — fresh vaults start with an empty Desk pillars list.
 */
fun defaultStarterDeskPillars(nowEpochMs: Long = System.currentTimeMillis()): List<DeskPillar> = listOf(
    DeskPillar(
        id = "pillar_deep_work",
        title = "Deep Work & Craft",
        subtitle = "High-leverage projects, core skills & weekly execution",
        accentKey = "violet",
        goalSteps = listOf(
            PillarGoalStep(
                id = "step_dw_1",
                text = "Define the primary milestone for this quarter",
                completed = false
            ),
            PillarGoalStep(
                id = "step_dw_2",
                text = "Pin key reference briefs from the Library",
                completed = false
            )
        ),
        researchPins = emptyList(),
        updatedAtEpochMs = nowEpochMs
    ),
    DeskPillar(
        id = "pillar_wealth_capital",
        title = "Wealth & Capital",
        subtitle = "Long-term allocation, cash reserves & portfolio discipline",
        accentKey = "emerald",
        goalSteps = listOf(
            PillarGoalStep(
                id = "step_wc_1",
                text = "Add core equity, mutual fund & cash holdings",
                completed = false
            ),
            PillarGoalStep(
                id = "step_wc_2",
                text = "Review asset-type allocation and rebalance targets",
                completed = false
            )
        ),
        researchPins = emptyList(),
        updatedAtEpochMs = nowEpochMs
    ),
    DeskPillar(
        id = "pillar_research_horizon",
        title = "Research & Horizon",
        subtitle = "Sector theses, market signals & curated deep dives",
        accentKey = "amber",
        goalSteps = listOf(
            PillarGoalStep(
                id = "step_rh_1",
                text = "Select sectors and symbols to monitor in briefs",
                completed = false
            ),
            PillarGoalStep(
                id = "step_rh_2",
                text = "Capture thesis updates as pinned research notes",
                completed = false
            )
        ),
        researchPins = emptyList(),
        updatedAtEpochMs = nowEpochMs
    )
)
