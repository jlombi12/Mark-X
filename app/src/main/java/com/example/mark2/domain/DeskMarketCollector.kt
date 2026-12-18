package com.example.mark2.domain

import com.example.mark2.data.AssetType
import com.example.mark2.data.DailyPricePoint
import com.example.mark2.data.PortfolioHolding
import com.example.mark2.data.PortfolioSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Pure-Kotlin deterministic market data collector and portfolio math engine for The Desk.
 *
 * - Zero LLM calls: all ticker classification, polling eligibility, JSON parsing,
 *   7-day series alignment, and portfolio arithmetic are 100% deterministic Kotlin.
 * - Uses the project's standard `HttpURLConnection` pattern and respects [WebSearchClient.isOfflineGateActive].
 * - On network failure or timeout, cached prices are never wiped; holdings keep their last
 *   valid values and are marked `isStale = true`.
 */
object DeskMarketCollector {

    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 15; Pixel 9 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val FETCH_TIMEOUT_MS = 12_000L
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_RESPONSE_CHARS = 196_000
    private const val SEVEN_TRADING_DAYS = 7

    private val MARKET_ZONE_ET: ZoneId = ZoneId.of("America/New_York")
    private val MUTUAL_FUND_SYMBOL_REGEX = Regex("^[A-Z]{4}X$")

    private val KNOWN_CASH_MMF_SYMBOLS = setOf(
        "CASH",
        "USD",
        "SPAXX",
        "VMFXX",
        "SWVXX",
        "FDRXX",
        "SPRXX",
        "FDLXX",
        "FZFXX",
        "SNSXX",
        "VUSXX",
        "SGVXX",
        "TTTXX",
        "FTEXX",
        "FMKXX",
        "FCASH",
        "FMPXX",
        "SNAXX",
        "VMMXX"
    )

    private val YAHOO_CHART_HOSTS = listOf(
        "https://query1.finance.yahoo.com",
        "https://query2.finance.yahoo.com"
    )

    data class ParsedMarketQuote(
        val symbol: String,
        val resolvedName: String?,
        val lastPrice: Double,
        val previousClose: Double,
        val sevenDayHistory: List<DailyPricePoint>
    )

    data class HoldingFetchOutcome(
        val holding: PortfolioHolding,
        val succeeded: Boolean
    )

    /**
     * Normalizes a ticker symbol for consistent storage, lookup, and HTTP queries.
     */
    fun normalizeSymbol(rawSymbol: String): String =
        rawSymbol.trim().uppercase(Locale.US)

    /**
     * Deterministic asset-type classifier:
     * - Respects [explicitType] whenever explicitly provided.
     * - Classifies known money-market / cash sweep tickers as [AssetType.CASH_MMF].
     * - Classifies standard 5-letter `*X` tickers as [AssetType.MUTUAL_FUND_DAILY_NAV].
     * - Defaults all other symbols to [AssetType.EQUITY].
     */
    fun classifyAssetType(
        symbol: String,
        explicitType: AssetType? = null
    ): AssetType {
        if (explicitType != null) return explicitType
        val clean = normalizeSymbol(symbol)
        return when {
            clean in KNOWN_CASH_MMF_SYMBOLS -> AssetType.CASH_MMF
            MUTUAL_FUND_SYMBOL_REGEX.matches(clean) -> AssetType.MUTUAL_FUND_DAILY_NAV
            else -> AssetType.EQUITY
        }
    }

    /**
     * Returns `true` ONLY for [AssetType.EQUITY].
     * Daily-NAV mutual funds and money market funds are intentionally excluded from
     * 45–60 second intraday active-chart polling to avoid wasting network and battery.
     */
    fun isIntradayPollEligible(holding: PortfolioHolding): Boolean =
        holding.assetType == AssetType.EQUITY

    /**
     * Determines whether a holding should be refreshed during a portfolio sync pass:
     * - [AssetType.EQUITY]: always refreshed.
     * - [AssetType.MUTUAL_FUND_DAILY_NAV] / [AssetType.CASH_MMF]: refreshed on manual sync
     *   ([forceManual] = true), when never synced, when marked stale, or at most once per ET trading date.
     */
    fun shouldRefreshForSync(
        holding: PortfolioHolding,
        nowEpochMs: Long = System.currentTimeMillis(),
        forceManual: Boolean = false
    ): Boolean {
        if (holding.assetType == AssetType.EQUITY) return true
        if (forceManual) return true
        if (holding.lastUpdatedEpochMs <= 0L || holding.isStale) return true

        val lastDateEt = Instant.ofEpochMilli(holding.lastUpdatedEpochMs)
            .atZone(MARKET_ZONE_ET)
            .toLocalDate()
        val todayEt = Instant.ofEpochMilli(nowEpochMs)
            .atZone(MARKET_ZONE_ET)
            .toLocalDate()
        return lastDateEt.isBefore(todayEt)
    }

    /**
     * Fetches the latest quote and last 7 trading days of daily closes for a single [holding].
     * Never wipes cached prices on offline gate, network error, or timeout — retains the last
     * valid prices and marks `isStale = true`.
     */
    suspend fun fetchHoldingQuote(
        holding: PortfolioHolding,
        nowEpochMs: Long = System.currentTimeMillis()
    ): HoldingFetchOutcome = withContext(Dispatchers.IO) {
        val cleanSymbol = normalizeSymbol(holding.symbol)
        if (cleanSymbol.isBlank()) {
            return@withContext HoldingFetchOutcome(holding.copy(isStale = true), succeeded = false)
        }

        if (WebSearchClient.isOfflineGateActive()) {
            return@withContext HoldingFetchOutcome(holding.copy(isStale = true), succeeded = false)
        }

        // Pure cash sweep placeholder ("CASH" / "USD") stays deterministic at $1.00 NAV offline/online
        if (holding.assetType == AssetType.CASH_MMF && (cleanSymbol == "CASH" || cleanSymbol == "USD")) {
            val todayIso = Instant.ofEpochMilli(nowEpochMs).atZone(MARKET_ZONE_ET).toLocalDate().toString()
            val history = holding.sevenDayHistory.ifEmpty {
                listOf(DailyPricePoint(dateIso = todayIso, closePrice = 1.0))
            }
            return@withContext HoldingFetchOutcome(
                holding = holding.copy(
                    lastPrice = 1.0,
                    previousClose = 1.0,
                    sevenDayHistory = history,
                    lastUpdatedEpochMs = nowEpochMs,
                    isStale = false
                ),
                succeeded = true
            )
        }

        val parsed = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
            fetchYahooChartQuote(cleanSymbol)
        }

        if (parsed == null) {
            return@withContext HoldingFetchOutcome(
                holding = holding.copy(isStale = true),
                succeeded = false
            )
        }

        val mergedHistory = if (parsed.sevenDayHistory.isNotEmpty()) {
            parsed.sevenDayHistory
        } else {
            holding.sevenDayHistory
        }
        val resolvedName = holding.name.ifBlank { parsed.resolvedName ?: cleanSymbol }

        HoldingFetchOutcome(
            holding = holding.copy(
                symbol = cleanSymbol,
                name = resolvedName,
                lastPrice = parsed.lastPrice,
                previousClose = parsed.previousClose,
                sevenDayHistory = mergedHistory,
                lastUpdatedEpochMs = nowEpochMs,
                isStale = false
            ),
            succeeded = true
        )
    }

    /**
     * Fetches quotes for a targeted set of holdings without mutating holdings outside the target set.
     * Returns a map of normalized symbol -> [HoldingFetchOutcome].
     */
    suspend fun fetchQuotesForHoldings(
        holdings: List<PortfolioHolding>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Map<String, HoldingFetchOutcome> = withContext(Dispatchers.IO) {
        val results = LinkedHashMap<String, HoldingFetchOutcome>(holdings.size)
        for (holding in holdings) {
            val key = normalizeSymbol(holding.symbol)
            if (key.isBlank() || results.containsKey(key)) continue
            results[key] = fetchHoldingQuote(holding, nowEpochMs = nowEpochMs)
        }
        results
    }

    /**
     * Deterministically builds a [PortfolioSnapshot] strictly via Kotlin arithmetic (`shares * price`):
     * - `totalValue` = sum of `shares * lastPrice`
     * - `dayChangeDollars` = sum of `shares * (lastPrice - previousClose)`
     * - `dayChangePercent` = `(dayChangeDollars / previousTotalValue) * 100.0` (0.0 when previous total is 0)
     * - `sevenDayTotalSeries` = aligned 7-day portfolio total curve across all holdings
     */
    fun buildPortfolioSnapshot(
        holdings: List<PortfolioHolding>,
        lastSyncedEpochMs: Long
    ): PortfolioSnapshot {
        var rawTotalValue = 0.0
        var rawPreviousTotal = 0.0

        for (holding in holdings) {
            val safeShares = holding.shares.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val safeLastPrice = holding.lastPrice.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val safePrevClose = holding.previousClose.takeIf { it.isFinite() && it > 0.0 } ?: safeLastPrice

            rawTotalValue += safeShares * safeLastPrice
            rawPreviousTotal += safeShares * safePrevClose
        }

        val rawDayChangeDollars = rawTotalValue - rawPreviousTotal
        val rawDayChangePercent = if (rawPreviousTotal > 0.0) {
            (rawDayChangeDollars / rawPreviousTotal) * 100.0
        } else {
            0.0
        }

        val alignedSeries = computeAlignedSevenDaySeries(holdings)

        return PortfolioSnapshot(
            holdings = holdings,
            totalValue = roundToDecimals(rawTotalValue, 2),
            dayChangeDollars = roundToDecimals(rawDayChangeDollars, 2),
            dayChangePercent = roundToDecimals(rawDayChangePercent, 2),
            sevenDayTotalSeries = alignedSeries,
            lastSyncedEpochMs = lastSyncedEpochMs
        )
    }

    /**
     * Aligns per-holding 7-day price histories onto a unified chronological 7-trading-day timeline.
     *
     * For any date where a specific holding lacks a bar (e.g., a daily-NAV mutual fund whose current
     * day's NAV has not yet posted, or a CASH_MMF without daily bars), deterministically carries forward
     * its most recent earlier close, falls back to its earliest known close, or uses its current `lastPrice`.
     */
    fun computeAlignedSevenDaySeries(
        holdings: List<PortfolioHolding>
    ): List<DailyPricePoint> {
        if (holdings.isEmpty()) return emptyList()

        val unifiedDates = holdings
            .asSequence()
            .flatMap { it.sevenDayHistory.asSequence() }
            .map { it.dateIso.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
            .toList()
            .takeLast(SEVEN_TRADING_DAYS)

        if (unifiedDates.isEmpty()) return emptyList()

        val sortedHistories: List<Pair<PortfolioHolding, List<DailyPricePoint>>> = holdings.map { holding ->
            val cleanHistory = holding.sevenDayHistory
                .filter { it.dateIso.isNotBlank() && it.closePrice.isFinite() && it.closePrice >= 0.0 }
                .sortedBy { it.dateIso }
            holding to cleanHistory
        }

        return unifiedDates.map { dateIso ->
            var dayTotal = 0.0
            for ((holding, history) in sortedHistories) {
                val safeShares = holding.shares.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
                if (safeShares <= 0.0) continue

                val priceForDate = resolveHoldingPriceOnDate(holding, history, dateIso)
                dayTotal += safeShares * priceForDate
            }
            DailyPricePoint(
                dateIso = dateIso,
                closePrice = roundToDecimals(dayTotal, 2)
            )
        }
    }

    /**
     * Pure-Kotlin parser for Yahoo Finance `v8/finance/chart/{symbol}?range=1mo&interval=1d`.
     * Slices the deduplicated daily closes to the last 7 trading days.
     */
    fun parseYahooChartResponse(
        rawJson: String,
        fallbackSymbol: String
    ): ParsedMarketQuote? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val root = JSONObject(rawJson)
            val chart = root.optJSONObject("chart") ?: return@runCatching null
            val results = chart.optJSONArray("result") ?: return@runCatching null
            if (results.length() == 0) return@runCatching null

            val first = results.optJSONObject(0) ?: return@runCatching null
            val meta = first.optJSONObject("meta") ?: JSONObject()

            val symbol = normalizeSymbol(meta.optString("symbol", fallbackSymbol).ifBlank { fallbackSymbol })
            val resolvedName = meta.optString("shortName", "")
                .ifBlank { meta.optString("longName", "") }
                .trim()
                .takeIf { it.isNotBlank() }

            val timezoneName = meta.optString("exchangeTimezoneName", "America/New_York")
                .ifBlank { "America/New_York" }
            val zoneId = runCatching { ZoneId.of(timezoneName) }.getOrDefault(MARKET_ZONE_ET)

            val timestamps = first.optJSONArray("timestamp")
            val indicators = first.optJSONObject("indicators")
            val quoteArr = indicators?.optJSONArray("quote")
            val quoteObj = quoteArr?.optJSONObject(0)
            val closeArr = quoteObj?.optJSONArray("close")

            // Deduplicate by ISO date (keeping the latest close on the same trading date)
            val byDate = LinkedHashMap<String, Double>()
            if (timestamps != null && closeArr != null) {
                val count = minOf(timestamps.length(), closeArr.length())
                for (i in 0 until count) {
                    if (closeArr.isNull(i) || timestamps.isNull(i)) continue
                    val epochSec = timestamps.optLong(i, -1L)
                    val closeVal = closeArr.optDouble(i, Double.NaN)
                    if (epochSec <= 0L || !closeVal.isFinite() || closeVal <= 0.0) continue

                    val dateIso = Instant.ofEpochSecond(epochSec)
                        .atZone(zoneId)
                        .toLocalDate()
                        .toString()
                    byDate[dateIso] = roundToDecimals(closeVal, 4)
                }
            }

            val allDailyPoints = byDate.entries
                .sortedBy { it.key }
                .map { (dateIso, price) -> DailyPricePoint(dateIso = dateIso, closePrice = price) }

            val sevenDayHistory = allDailyPoints.takeLast(SEVEN_TRADING_DAYS)

            val metaRegularPrice = meta.optDouble("regularMarketPrice", Double.NaN)
            val lastPrice = when {
                metaRegularPrice.isFinite() && metaRegularPrice > 0.0 -> roundToDecimals(metaRegularPrice, 4)
                sevenDayHistory.isNotEmpty() -> sevenDayHistory.last().closePrice
                else -> return@runCatching null
            }

            val metaPreviousClose = meta.optDouble("previousClose", Double.NaN)
            val metaChartPrevClose = meta.optDouble("chartPreviousClose", Double.NaN)
            val regularMarketTimeSec = meta.optLong("regularMarketTime", -1L)
            val marketDateIso = if (regularMarketTimeSec > 0L) {
                Instant.ofEpochSecond(regularMarketTimeSec).atZone(zoneId).toLocalDate().toString()
            } else {
                null
            }

            val previousClose = resolvePreviousClose(
                metaPreviousClose = metaPreviousClose,
                metaChartPreviousClose = metaChartPrevClose,
                lastPrice = lastPrice,
                marketDateIso = marketDateIso,
                dailyHistory = allDailyPoints
            )

            ParsedMarketQuote(
                symbol = symbol,
                resolvedName = resolvedName,
                lastPrice = lastPrice,
                previousClose = previousClose,
                sevenDayHistory = sevenDayHistory
            )
        }.getOrNull()
    }

    private fun resolvePreviousClose(
        metaPreviousClose: Double,
        metaChartPreviousClose: Double,
        lastPrice: Double,
        marketDateIso: String?,
        dailyHistory: List<DailyPricePoint>
    ): Double {
        if (metaPreviousClose.isFinite() && metaPreviousClose > 0.0) {
            return roundToDecimals(metaPreviousClose, 4)
        }
        if (dailyHistory.size >= 2) {
            val latestBar = dailyHistory.last()
            val priorBar = dailyHistory[dailyHistory.lastIndex - 1]
            // If the latest bar is from an earlier date than regularMarketTime, it IS yesterday's close.
            if (marketDateIso != null && latestBar.dateIso < marketDateIso) {
                return latestBar.closePrice
            }
            // Otherwise the latest bar represents today's session/close, so the prior bar is previousClose.
            return priorBar.closePrice
        }
        if (dailyHistory.size == 1) {
            val onlyBar = dailyHistory.first()
            if (abs(onlyBar.closePrice - lastPrice) > 1e-6) {
                return onlyBar.closePrice
            }
        }
        if (metaChartPreviousClose.isFinite() && metaChartPreviousClose > 0.0) {
            return roundToDecimals(metaChartPreviousClose, 4)
        }
        return lastPrice
    }

    private fun resolveHoldingPriceOnDate(
        holding: PortfolioHolding,
        sortedHistory: List<DailyPricePoint>,
        targetDateIso: String
    ): Double {
        if (sortedHistory.isNotEmpty()) {
            // Exact date match
            sortedHistory.firstOrNull { it.dateIso == targetDateIso }?.let { return it.closePrice }
            // Carry-forward most recent close prior to targetDateIso
            sortedHistory.lastOrNull { it.dateIso < targetDateIso }?.let { return it.closePrice }
            // Carry-backward earliest close when targetDateIso precedes holding's first bar
            return sortedHistory.first().closePrice
        }
        val safeLast = holding.lastPrice.takeIf { it.isFinite() && it > 0.0 }
        if (safeLast != null) return safeLast
        val safePrev = holding.previousClose.takeIf { it.isFinite() && it > 0.0 }
        return safePrev ?: 0.0
    }

    private fun fetchYahooChartQuote(cleanSymbol: String): ParsedMarketQuote? {
        val encodedSymbol = URLEncoder.encode(cleanSymbol, "UTF-8")
        NetworkProofMonitor.setActiveWebProvider("Yahoo Finance")
        try {
            for (host in YAHOO_CHART_HOSTS) {
                var connection: HttpURLConnection? = null
                try {
                    val endpoint = "$host/v8/finance/chart/$encodedSymbol?range=1mo&interval=1d"
                    connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        instanceFollowRedirects = true
                        connectTimeout = CONNECT_TIMEOUT_MS
                        readTimeout = READ_TIMEOUT_MS
                        setRequestProperty("User-Agent", BROWSER_UA)
                        setRequestProperty("Accept", "application/json")
                    }
                    val code = connection.responseCode
                    if (code == HttpURLConnection.HTTP_OK) {
                        val body = readBoundedText(connection.inputStream, MAX_RESPONSE_CHARS)
                        val parsed = parseYahooChartResponse(body, fallbackSymbol = cleanSymbol)
                        if (parsed != null) return parsed
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    // Try next host or fall back to stale cache retention
                } finally {
                    runCatching { connection?.disconnect() }
                }
            }
            return null
        } finally {
            NetworkProofMonitor.setActiveWebProvider(null)
        }
    }

    private fun readBoundedText(stream: InputStream, maxChars: Int): String {
        val sb = StringBuilder(minOf(maxChars, 8192))
        val buffer = CharArray(4096)
        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
            var remaining = maxChars
            while (remaining > 0) {
                val read = reader.read(buffer, 0, minOf(buffer.size, remaining))
                if (read <= 0) break
                sb.append(buffer, 0, read)
                remaining -= read
            }
        }
        return sb.toString()
    }

    private fun roundToDecimals(value: Double, decimals: Int): Double {
        if (!value.isFinite()) return 0.0
        var factor = 1.0
        repeat(decimals.coerceAtLeast(0)) { factor *= 10.0 }
        return (value * factor).roundToLong() / factor
    }
}
