package com.example.mark2.domain

import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkSecretStore
import com.example.mark2.data.DeskSectorReport
import com.example.mark2.data.DeskSectorReportsData
import com.example.mark2.data.VaultSatelliteStateStore
import com.example.mark2.data.VersionedStateEnvelope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Immutable read-only input snapshot describing a sector and its tracked ticker symbols.
 */
data class SectorReportRequest(
    val sectorName: String,
    val trackedSymbols: List<String>
)

/**
 * Immutable read-only search credentials snapshot (never exposes Vault write handles).
 */
data class SectorSearchCredentials(
    val firecrawlApiKey: String = "",
    val tavilyApiKey: String = "",
    val exaApiKey: String = ""
)

/**
 * Contract for read-only sector report providers.
 * Implementations accept strictly immutable read snapshots and return read-only [DeskSectorReport]s.
 */
interface DeskSectorReportContract {
    suspend fun generateReports(
        requests: List<SectorReportRequest>,
        credentials: SectorSearchCredentials = SectorSearchCredentials(),
        nowEpochMs: Long = System.currentTimeMillis()
    ): List<DeskSectorReport>

    suspend fun refreshAndPersist(
        trackedSymbols: List<String>,
        sectorGroups: Map<String, List<String>> = emptyMap(),
        credentials: SectorSearchCredentials = SectorSearchCredentials(),
        nowEpochMs: Long = System.currentTimeMillis()
    ): List<DeskSectorReport>
}

/**
 * Sandboxed, read-only sector reporter for The Desk.
 *
 * Architectural boundary enforcement:
 * - Accepts ONLY immutable read snapshots of tracked sectors/symbols (`List<String>` / [SectorReportRequest]).
 * - Holds NO reference to `VaultRepository`, `portfolio.json`, or `desk_pillars.json`.
 * - Writes exclusively to `desk_sector_reports.json` via [VaultSatelliteStateStore]
 *   (atomic `.tmp` + `fd.sync()` + rename, per-file mutex, and `VersionedStateEnvelope(schema_version = 1)`).
 * - Zero LLM calls: produces deterministic headline bullets and verified URLs.
 */
class DeskSectorReporter(
    private val reportsFile: File = MarkConfig.DESK_SECTOR_REPORTS_JSON
) : DeskSectorReportContract {

    init {
        require(reportsFile.name == ALLOWED_REPORT_FILENAME) {
            "DeskSectorReporter sandbox violation: may only write to $ALLOWED_REPORT_FILENAME (got ${reportsFile.name})"
        }
    }

    override suspend fun generateReports(
        requests: List<SectorReportRequest>,
        credentials: SectorSearchCredentials,
        nowEpochMs: Long
    ): List<DeskSectorReport> = withContext(Dispatchers.IO) {
        val sanitizedRequests = requests
            .mapNotNull { req ->
                val cleanSector = req.sectorName.trim()
                val cleanSymbols = req.trackedSymbols
                    .map { DeskMarketCollector.normalizeSymbol(it) }
                    .filter { it.isNotBlank() }
                    .distinct()
                if (cleanSector.isBlank() || cleanSymbols.isEmpty()) null
                else SectorReportRequest(sectorName = cleanSector, trackedSymbols = cleanSymbols)
            }

        if (sanitizedRequests.isEmpty()) return@withContext emptyList()

        val existingById = readExistingReportsMap()
        val offlineLocked = WebSearchClient.isOfflineGateActive()

        sanitizedRequests.map { req ->
            val reportId = buildDeterministicReportId(req.sectorName)
            val cached = existingById[reportId]

            if (offlineLocked) {
                return@map cached?.copy(
                    sectorName = req.sectorName,
                    trackedSymbols = req.trackedSymbols,
                    isReadOnly = true
                ) ?: DeskSectorReport(
                    id = reportId,
                    sectorName = req.sectorName,
                    trackedSymbols = req.trackedSymbols,
                    headlineBullets = listOf("Offline Local-Only Lock active — sector headlines paused."),
                    sourceUrls = emptyList(),
                    updatedAtEpochMs = nowEpochMs,
                    isReadOnly = true
                )
            }

            val querySymbols = req.trackedSymbols.take(4).joinToString(" ")
            val query = "${req.sectorName} $querySymbols market news outlook"
            val liveKeys = MarkSecretStore.searchKeys.value
            val response = runCatching {
                WebSearchClient.smartSearch(
                    query = query,
                    firecrawlKey = credentials.firecrawlApiKey.ifBlank { liveKeys.firecrawl },
                    tavilyKey = credentials.tavilyApiKey.ifBlank { liveKeys.tavily },
                    exaKey = credentials.exaApiKey.ifBlank { liveKeys.exa },
                    limit = 4
                )
            }.getOrNull()

            val hits = response?.hits.orEmpty()
            if (hits.isEmpty()) {
                return@map cached?.copy(
                    sectorName = req.sectorName,
                    trackedSymbols = req.trackedSymbols,
                    isReadOnly = true
                ) ?: DeskSectorReport(
                    id = reportId,
                    sectorName = req.sectorName,
                    trackedSymbols = req.trackedSymbols,
                    headlineBullets = listOf("No recent public headlines retrieved for ${req.sectorName}."),
                    sourceUrls = emptyList(),
                    updatedAtEpochMs = nowEpochMs,
                    isReadOnly = true
                )
            }

            val bullets = hits
                .mapNotNull { hit -> formatDeterministicBullet(hit) }
                .distinct()
                .take(MAX_BULLETS_PER_REPORT)

            val urls = hits
                .map { it.url.trim() }
                .filter { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }
                .distinct()
                .take(MAX_URLS_PER_REPORT)

            DeskSectorReport(
                id = reportId,
                sectorName = req.sectorName,
                trackedSymbols = req.trackedSymbols,
                headlineBullets = bullets.ifEmpty {
                    listOf("Tracked ${req.trackedSymbols.joinToString(", ")} in ${req.sectorName}.")
                },
                sourceUrls = urls,
                updatedAtEpochMs = nowEpochMs,
                isReadOnly = true
            )
        }
    }

    override suspend fun refreshAndPersist(
        trackedSymbols: List<String>,
        sectorGroups: Map<String, List<String>>,
        credentials: SectorSearchCredentials,
        nowEpochMs: Long
    ): List<DeskSectorReport> = withContext(Dispatchers.IO) {
        val requests = buildRequestsFromSnapshots(trackedSymbols, sectorGroups)
        val reports = generateReports(
            requests = requests,
            credentials = credentials,
            nowEpochMs = nowEpochMs
        ).map { it.copy(isReadOnly = true) }

        persistReports(reports)
        reports
    }

    /**
     * Atomically writes read-only reports exclusively to `desk_sector_reports.json`.
     */
    suspend fun persistReports(
        reports: List<DeskSectorReport>
    ): VersionedStateEnvelope<DeskSectorReportsData> {
        val enforcedReadOnly = reports.map { it.copy(isReadOnly = true) }
        return VaultSatelliteStateStore.writeState(
            file = reportsFile,
            serializer = DeskSectorReportsData.serializer(),
            data = DeskSectorReportsData(reports = enforcedReadOnly)
        )
    }

    private suspend fun readExistingReportsMap(): Map<String, DeskSectorReport> {
        val envelope = VaultSatelliteStateStore.readState(
            file = reportsFile,
            serializer = DeskSectorReportsData.serializer(),
            defaultProvider = { DeskSectorReportsData() }
        )
        return envelope.data.reports.associateBy { it.id }
    }

    companion object {
        const val ALLOWED_REPORT_FILENAME = "desk_sector_reports.json"
        private const val MAX_BULLETS_PER_REPORT = 4
        private const val MAX_URLS_PER_REPORT = 4

        /**
         * Deterministically converts immutable symbol/sector snapshots into [SectorReportRequest]s.
         */
        fun buildRequestsFromSnapshots(
            trackedSymbols: List<String>,
            sectorGroups: Map<String, List<String>> = emptyMap()
        ): List<SectorReportRequest> {
            val cleanGlobalSymbols = trackedSymbols
                .map { DeskMarketCollector.normalizeSymbol(it) }
                .filter { it.isNotBlank() }
                .distinct()

            if (sectorGroups.isNotEmpty()) {
                val explicitRequests = sectorGroups.entries.mapNotNull { (sector, symbols) ->
                    val cleanSector = sector.trim()
                    val cleanSyms = symbols
                        .map { DeskMarketCollector.normalizeSymbol(it) }
                        .filter { it.isNotBlank() }
                        .distinct()
                    if (cleanSector.isBlank() || cleanSyms.isEmpty()) null
                    else SectorReportRequest(sectorName = cleanSector, trackedSymbols = cleanSyms)
                }
                if (explicitRequests.isNotEmpty()) return explicitRequests
            }

            if (cleanGlobalSymbols.isEmpty()) return emptyList()

            return listOf(
                SectorReportRequest(
                    sectorName = "Portfolio Watchlist",
                    trackedSymbols = cleanGlobalSymbols
                )
            )
        }

        fun buildDeterministicReportId(sectorName: String): String {
            val slug = sectorName
                .trim()
                .lowercase(Locale.US)
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .ifBlank { "general" }
            return "sector_$slug"
        }

        private fun formatDeterministicBullet(hit: WebSearchClient.WebHit): String? {
            val cleanTitle = hit.title.replace(Regex("\\s+"), " ").trim()
            val cleanSnippet = hit.snippet.replace(Regex("\\s+"), " ").trim()
            val combined = when {
                cleanTitle.isNotBlank() && cleanSnippet.isNotBlank() ->
                    "$cleanTitle — ${cleanSnippet.take(140)}"
                cleanTitle.isNotBlank() -> cleanTitle
                cleanSnippet.isNotBlank() -> cleanSnippet.take(180)
                else -> return null
            }
            return combined.take(220)
        }
    }
}
