package com.example.mark2.domain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

object WebSearchClient {

    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 15; Pixel 9 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val FETCH_TIMEOUT_MS = 12_000L
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_API_RESPONSE_CHARS = 64_000
    private const val MAX_HTML_CHARS = 64_000
    private const val MAX_PAGE_TEXT_CHARS = 12_000

    const val OFFLINE_GATE_BLOCK_MSG =
        "Web lookup is turned off in Settings. Turn on 'Allow web lookup for current facts' to search the web."

    @Volatile
    var offlineGateProvider: () -> Boolean = { false }

    fun isOfflineGateActive(): Boolean = runCatching { offlineGateProvider() }.getOrDefault(false)

    /**
     * Reads at most [maxChars] from an HTTP stream so large responses or redirect loops
     * can never OOM or hang the process.
     */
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

    data class WebHit(
        val title: String,
        val snippet: String,
        val url: String,
        val markdown: String = ""
    )

    data class ScrapedPage(
        val url: String,
        val title: String = "",
        val markdown: String = "",
        val rawHtml: String = "",
        val error: String? = null
    )

    data class SearchResponse(
        val provider: String,
        val hits: List<WebHit>
    )

    /**
     * Unified multi-provider search router:
     * Tries configured AI search APIs first (Firecrawl -> Tavily -> Exa),
     * falling back to DuckDuckGo HTML only if no AI API returned results.
     */
    suspend fun smartSearch(
        query: String,
        firecrawlKey: String = "",
        tavilyKey: String = "",
        exaKey: String = "",
        limit: Int = 4
    ): SearchResponse = withContext(Dispatchers.IO) {
        if (isOfflineGateActive()) {
            return@withContext SearchResponse("Web Lookup Off", emptyList())
        }
        val boundedLimit = limit.coerceIn(1, 4)
        if (firecrawlKey.isNotBlank()) {
            val fcHits = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                searchFirecrawl(query, firecrawlKey, limit = boundedLimit)
            }.orEmpty()
            if (fcHits.isNotEmpty()) return@withContext SearchResponse("Firecrawl", fcHits)
        }
        if (tavilyKey.isNotBlank()) {
            val tvHits = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                searchTavily(query, tavilyKey, maxResults = boundedLimit)
            }.orEmpty()
            if (tvHits.isNotEmpty()) return@withContext SearchResponse("Tavily", tvHits)
        }
        if (exaKey.isNotBlank()) {
            val exaHits = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                searchExa(query, exaKey, numResults = boundedLimit)
            }.orEmpty()
            if (exaHits.isNotEmpty()) return@withContext SearchResponse("Exa", exaHits)
        }
        val ddgHits = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
            searchDuckDuckGo(query, maxResults = boundedLimit)
        }.orEmpty()
        if (ddgHits.isNotEmpty()) return@withContext SearchResponse("DuckDuckGo", ddgHits)

        SearchResponse("None", emptyList())
    }

    suspend fun searchFirecrawl(query: String, apiKey: String, limit: Int = 3): List<WebHit> = withContext(Dispatchers.IO) {
        if (isOfflineGateActive() || apiKey.isBlank()) return@withContext emptyList()
        val results = mutableListOf<WebHit>()
        var connection: HttpURLConnection? = null
        NetworkProofMonitor.setActiveWebProvider("Firecrawl")
        try {
            val url = URL("https://api.firecrawl.dev/v2/search")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }

            val jsonBody = JSONObject().apply {
                put("query", query)
                put("limit", limit.coerceIn(1, 4))
                put("scrapeOptions", JSONObject().apply {
                    put("formats", JSONArray().apply { put("markdown") })
                    put("onlyMainContent", true)
                })
            }

            connection.outputStream.use { os ->
                os.write(jsonBody.toString().toByteArray(Charsets.UTF_8))
            }

            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                val responseText = readBoundedText(connection.inputStream, MAX_API_RESPONSE_CHARS)
                val responseJson = JSONObject(responseText)
                val dataArray = responseJson.optJSONArray("data")
                    ?: responseJson.optJSONObject("data")?.optJSONArray("web")

                if (dataArray != null) {
                    for (i in 0 until minOf(dataArray.length(), limit.coerceIn(1, 4))) {
                        val item = dataArray.optJSONObject(i) ?: continue
                        val title = item.optString("title", "").trim()
                        val urlStr = item.optString("url", "").trim()
                        val description = item.optString("description", "").trim()
                        val markdown = item.optString("markdown", "").trim().take(MAX_PAGE_TEXT_CHARS)
                        if (urlStr.isNotBlank() && (markdown.isNotBlank() || description.isNotBlank())) {
                            results.add(
                                WebHit(
                                    title = title.ifBlank { urlStr },
                                    snippet = description.ifBlank { markdown.take(280) }.take(600),
                                    url = urlStr,
                                    markdown = markdown
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        } finally {
            runCatching { connection?.disconnect() }
            NetworkProofMonitor.setActiveWebProvider(null)
        }
        results
    }

    suspend fun searchTavily(query: String, apiKey: String, maxResults: Int = 4): List<WebHit> = withContext(Dispatchers.IO) {
        if (isOfflineGateActive() || apiKey.isBlank()) return@withContext emptyList()
        val results = mutableListOf<WebHit>()
        var connection: HttpURLConnection? = null
        NetworkProofMonitor.setActiveWebProvider("Tavily")
        try {
            val url = URL("https://api.tavily.com/search")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }

            val jsonBody = JSONObject().apply {
                put("query", query)
                put("search_depth", "basic")
                put("max_results", maxResults.coerceIn(1, 4))
                put("chunks_per_source", 2)
            }

            connection.outputStream.use { os ->
                os.write(jsonBody.toString().toByteArray(Charsets.UTF_8))
            }

            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                val responseText = readBoundedText(connection.inputStream, MAX_API_RESPONSE_CHARS)
                val resArray = JSONObject(responseText).optJSONArray("results")
                if (resArray != null) {
                    for (i in 0 until minOf(resArray.length(), maxResults.coerceIn(1, 4))) {
                        val item = resArray.optJSONObject(i) ?: continue
                        val title = item.optString("title", "").trim()
                        val urlStr = item.optString("url", "").trim()
                        val content = item.optString("content", "").trim().take(MAX_PAGE_TEXT_CHARS)
                        if (urlStr.isNotBlank() && content.isNotBlank()) {
                            results.add(
                                WebHit(
                                    title = title.ifBlank { urlStr },
                                    snippet = content.take(320),
                                    url = urlStr,
                                    markdown = content
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        } finally {
            runCatching { connection?.disconnect() }
            NetworkProofMonitor.setActiveWebProvider(null)
        }
        results
    }

    suspend fun searchExa(query: String, apiKey: String, numResults: Int = 4): List<WebHit> = withContext(Dispatchers.IO) {
        if (isOfflineGateActive() || apiKey.isBlank()) return@withContext emptyList()
        val results = mutableListOf<WebHit>()
        var connection: HttpURLConnection? = null
        NetworkProofMonitor.setActiveWebProvider("Exa")
        try {
            val url = URL("https://api.exa.ai/search")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                setRequestProperty("x-api-key", apiKey.trim())
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }

            val jsonBody = JSONObject().apply {
                put("query", query)
                put("type", "auto")
                put("numResults", numResults.coerceIn(1, 4))
                put("contents", JSONObject().apply {
                    put("highlights", true)
                })
            }

            connection.outputStream.use { os ->
                os.write(jsonBody.toString().toByteArray(Charsets.UTF_8))
            }

            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                val responseText = readBoundedText(connection.inputStream, MAX_API_RESPONSE_CHARS)
                val resArray = JSONObject(responseText).optJSONArray("results")
                if (resArray != null) {
                    for (i in 0 until minOf(resArray.length(), numResults.coerceIn(1, 4))) {
                        val item = resArray.optJSONObject(i) ?: continue
                        val title = item.optString("title", "").trim()
                        val urlStr = item.optString("url", "").trim()
                        val highlightsArr = item.optJSONArray("highlights")
                        val highlightsText = buildString {
                            if (highlightsArr != null) {
                                for (h in 0 until highlightsArr.length()) {
                                    val chunk = highlightsArr.optString(h, "").trim()
                                    if (chunk.isNotBlank()) appendLine(chunk)
                                }
                            }
                        }.trim()
                        val fallbackText = item.optString("text", "").trim()
                        val body = highlightsText.ifBlank { fallbackText }.take(MAX_PAGE_TEXT_CHARS)
                        if (urlStr.isNotBlank() && body.isNotBlank()) {
                            results.add(
                                WebHit(
                                    title = title.ifBlank { urlStr },
                                    snippet = body.take(320),
                                    url = urlStr,
                                    markdown = body
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        } finally {
            runCatching { connection?.disconnect() }
            NetworkProofMonitor.setActiveWebProvider(null)
        }
        results
    }

    suspend fun searchDuckDuckGo(query: String, maxResults: Int = 4): List<WebHit> = withContext(Dispatchers.IO) {
        if (isOfflineGateActive()) return@withContext emptyList()
        val results = mutableListOf<WebHit>()
        var connection: HttpURLConnection? = null
        NetworkProofMonitor.setActiveWebProvider("DuckDuckGo")
        try {
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val url = URL("https://html.duckduckgo.com/html/?q=$encodedQuery")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", BROWSER_UA)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }

            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                val html = readBoundedText(connection.inputStream, MAX_HTML_CHARS)

                val blockRegex = Regex(
                    """<a class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>.*?<a class="result__snippet"[^>]*>(.*?)</a>""",
                    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
                )

                for (match in blockRegex.findAll(html)) {
                    if (results.size >= maxResults.coerceIn(1, 4)) break
                    val rawUrl = unwrapDuckDuckGoRedirect(match.groupValues[1])
                    val title = cleanHtml(match.groupValues[2]).take(200)
                    val snippet = cleanHtml(match.groupValues[3]).take(500)

                    if (title.isNotBlank() && snippet.isNotBlank() && rawUrl.startsWith("http")) {
                        results.add(WebHit(title = title, snippet = snippet, url = rawUrl))
                    }
                }
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        } finally {
            runCatching { connection?.disconnect() }
            NetworkProofMonitor.setActiveWebProvider(null)
        }
        results
    }

    suspend fun fetchFormattedSearchContext(query: String): String {
        if (isOfflineGateActive()) return "[$OFFLINE_GATE_BLOCK_MSG]"
        val hits = withTimeoutOrNull(FETCH_TIMEOUT_MS) { searchDuckDuckGo(query) }.orEmpty()
        if (hits.isEmpty()) return "[Web Search: No live results found for '$query']"

        return buildString {
            appendLine("LIVE WEB RESULTS FOR: \"$query\"")
            hits.forEachIndexed { idx, hit ->
                appendLine("${idx + 1}. ${hit.title} (${hit.url}): ${hit.snippet}")
            }
        }
    }

    suspend fun fetchJinaReaderMarkdown(urlStr: String): String? = withContext(Dispatchers.IO) {
        if (isOfflineGateActive()) return@withContext null
        val normalized = normalizeUrl(urlStr)
        val validated = validatePublicHttpsUrl(normalized) ?: return@withContext null
        withTimeoutOrNull(FETCH_TIMEOUT_MS) {
            NetworkProofMonitor.setActiveWebProvider("Jina")
            try {
                runCatching {
                    var currentUrl = "https://r.jina.ai/$validated"
                    var redirects = 0
                    val maxRedirects = 5
                    while (true) {
                        val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"
                            instanceFollowRedirects = false
                            setRequestProperty("User-Agent", BROWSER_UA)
                            setRequestProperty("Accept", "text/markdown, text/plain;q=0.9")
                            connectTimeout = CONNECT_TIMEOUT_MS
                            readTimeout = READ_TIMEOUT_MS
                        }
                        try {
                            val code = conn.responseCode
                            if (code in 300..399) {
                                val location = conn.getHeaderField("Location")
                                if (location.isNullOrBlank() || redirects >= maxRedirects) {
                                    return@runCatching null
                                }
                                val resolvedNext = runCatching { URL(URL(currentUrl), location).toString() }.getOrNull()
                                val validatedNext = resolvedNext?.let { validatePublicHttpsUrl(it) }
                                    ?: return@runCatching null
                                currentUrl = validatedNext
                                redirects++
                                continue
                            }
                            val body = if (code in 200..299) {
                                readBoundedText(conn.inputStream, MAX_PAGE_TEXT_CHARS).trim()
                            } else {
                                ""
                            }
                            return@runCatching body.takeIf {
                                it.length >= 120 && !it.startsWith("Warning: Target URL returned error", true)
                            }
                        } finally {
                            runCatching { conn.disconnect() }
                        }
                    }
                    null
                }.getOrNull()
            } finally {
                NetworkProofMonitor.setActiveWebProvider(null)
            }
        }
    }

    suspend fun scrapeUrlMarkdown(
        urlStr: String,
        apiKey: String,
        tavilyKey: String = ""
    ): String = withContext(Dispatchers.IO) {
        if (isOfflineGateActive()) return@withContext OFFLINE_GATE_BLOCK_MSG
        val page = scrapeUrlHtmlAndMarkdown(urlStr, apiKey, tavilyKey)
        when {
            page.markdown.isNotBlank() -> page.markdown.take(MAX_PAGE_TEXT_CHARS)
            page.rawHtml.isNotBlank() -> cleanHtml(page.rawHtml).take(MAX_PAGE_TEXT_CHARS)
            !page.error.isNullOrBlank() -> "Error: ${page.error}"
            else -> "No readable content extracted."
        }
    }

    suspend fun scrapeUrlHtmlAndMarkdown(
        urlStr: String,
        apiKey: String,
        tavilyKey: String = ""
    ): ScrapedPage = withContext(Dispatchers.IO) {
        val normalizedUrl = normalizeUrl(urlStr)
        if (isOfflineGateActive()) {
            return@withContext ScrapedPage(url = normalizedUrl, error = OFFLINE_GATE_BLOCK_MSG)
        }
        val validated = validatePublicHttpsUrl(normalizedUrl)
            ?: return@withContext ScrapedPage(url = normalizedUrl, error = "Blocked non-public or non-HTTPS URL")
        val errors = mutableListOf<String>()

        // Layer 1: Firecrawl v2 (Primary scrape when API key is configured)
        if (apiKey.isNotBlank()) {
            withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                NetworkProofMonitor.setActiveWebProvider("Firecrawl")
                try {
                    runCatching {
                        val url = URL("https://api.firecrawl.dev/v2/scrape")
                        val connection = (url.openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                            setRequestProperty("Content-Type", "application/json")
                            doOutput = true
                            connectTimeout = CONNECT_TIMEOUT_MS
                            readTimeout = READ_TIMEOUT_MS
                        }
                        try {
                            val jsonBody = JSONObject().apply {
                                put("url", validated)
                                put("formats", JSONArray().apply {
                                    put("markdown")
                                    put("rawHtml")
                                })
                                put("onlyMainContent", true)
                                put("proxy", "auto")
                            }

                            connection.outputStream.use { os ->
                                os.write(jsonBody.toString().toByteArray(Charsets.UTF_8))
                            }

                            val code = connection.responseCode
                            if (code == HttpURLConnection.HTTP_OK) {
                                val responseText = readBoundedText(connection.inputStream, MAX_API_RESPONSE_CHARS)
                                val dataObj = JSONObject(responseText).optJSONObject("data")
                                if (dataObj != null) {
                                    val meta = dataObj.optJSONObject("metadata")
                                    val title = meta?.optString("title", "").orEmpty()
                                    val md = dataObj.optString("markdown", "").take(MAX_PAGE_TEXT_CHARS)
                                    val html = dataObj.optString("rawHtml", "").ifBlank { dataObj.optString("html", "") }.take(MAX_HTML_CHARS)
                                    if (md.isNotBlank() || html.isNotBlank()) {
                                        return@withTimeoutOrNull ScrapedPage(
                                            url = normalizedUrl,
                                            title = title,
                                            markdown = md,
                                            rawHtml = html
                                        )
                                    }
                                    val pageStatus = meta?.optInt("statusCode", 0) ?: 0
                                    errors.add("Firecrawl: empty body (page HTTP $pageStatus)")
                                } else {
                                    errors.add("Firecrawl: no data payload")
                                }
                            } else {
                                val errHint = when (code) {
                                    401 -> "invalid API key"
                                    402 -> "out of credits"
                                    429 -> "rate limited"
                                    else -> "HTTP $code"
                                }
                                errors.add("Firecrawl: $errHint")
                            }
                        } finally {
                            runCatching { connection.disconnect() }
                        }
                        null
                    }.onFailure { errors.add("Firecrawl: ${it.message}") }.getOrNull()
                } finally {
                    NetworkProofMonitor.setActiveWebProvider(null)
                }
            }?.let { return@withContext it }
        }

        // Layer 2: Tavily Extract backup (when Tavily API key is configured)
        if (tavilyKey.isNotBlank()) {
            withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                NetworkProofMonitor.setActiveWebProvider("Tavily")
                try {
                    runCatching {
                        val url = URL("https://api.tavily.com/extract")
                        val connection = (url.openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            setRequestProperty("Authorization", "Bearer ${tavilyKey.trim()}")
                            setRequestProperty("Content-Type", "application/json")
                            doOutput = true
                            connectTimeout = CONNECT_TIMEOUT_MS
                            readTimeout = READ_TIMEOUT_MS
                        }
                        try {
                            val jsonBody = JSONObject().apply {
                                put("urls", JSONArray().apply { put(normalizedUrl) })
                            }
                            connection.outputStream.use { os ->
                                os.write(jsonBody.toString().toByteArray(Charsets.UTF_8))
                            }

                            val code = connection.responseCode
                            if (code == HttpURLConnection.HTTP_OK) {
                                val responseText = readBoundedText(connection.inputStream, MAX_API_RESPONSE_CHARS)
                                val resultsArr = JSONObject(responseText).optJSONArray("results")
                                val first = resultsArr?.optJSONObject(0)
                                val md = first?.optString("raw_content", "").orEmpty().trim().take(MAX_PAGE_TEXT_CHARS)
                                if (md.isNotBlank()) {
                                    val inferredTitle = Regex("""^#\s+(.+)$""", RegexOption.MULTILINE)
                                        .find(md)?.groupValues?.get(1)?.trim().orEmpty()
                                    return@withTimeoutOrNull ScrapedPage(
                                        url = normalizedUrl,
                                        title = inferredTitle,
                                        markdown = md
                                    )
                                } else {
                                    errors.add("Tavily: empty extract")
                                }
                            } else {
                                val errHint = when (code) {
                                    401 -> "invalid API key"
                                    429 -> "rate limited"
                                    else -> "HTTP $code"
                                }
                                errors.add("Tavily: $errHint")
                            }
                        } finally {
                            runCatching { connection.disconnect() }
                        }
                        null
                    }.onFailure { errors.add("Tavily: ${it.message}") }.getOrNull()
                } finally {
                    NetworkProofMonitor.setActiveWebProvider(null)
                }
            }?.let { return@withContext it }
        }

        // Layer 3: Direct HTTPS fetch with realistic mobile Chrome headers (SSRF-hardened)
        val initialPublicUrl = validatePublicHttpsUrl(normalizedUrl)
        if (initialPublicUrl == null) {
            errors.add("Direct: blocked non-public or non-HTTPS URL")
        } else {
            withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                NetworkProofMonitor.setActiveWebProvider("Direct Web")
                try {
                    runCatching {
                        var currentUrl: String = initialPublicUrl
                        var redirects = 0
                        val maxRedirects = 5
                        while (true) {
                            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                                requestMethod = "GET"
                                instanceFollowRedirects = false
                                setRequestProperty("User-Agent", BROWSER_UA)
                                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                                setRequestProperty("Sec-Fetch-Dest", "document")
                                setRequestProperty("Sec-Fetch-Mode", "navigate")
                                setRequestProperty("Sec-Fetch-Site", "none")
                                setRequestProperty("Upgrade-Insecure-Requests", "1")
                                connectTimeout = CONNECT_TIMEOUT_MS
                                readTimeout = READ_TIMEOUT_MS
                            }
                            try {
                                val code = conn.responseCode
                                if (code in 300..399) {
                                    val location = conn.getHeaderField("Location")
                                    if (location.isNullOrBlank() || redirects >= maxRedirects) {
                                        errors.add("Direct: blocked redirect loop/missing Location")
                                        return@withTimeoutOrNull null
                                    }
                                    val resolvedNext = runCatching { URL(URL(currentUrl), location).toString() }.getOrNull()
                                    val validatedNext = resolvedNext?.let { validatePublicHttpsUrl(it) }
                                    if (validatedNext == null) {
                                        errors.add("Direct: blocked unsafe redirect target")
                                        return@withTimeoutOrNull null
                                    }
                                    currentUrl = validatedNext
                                    redirects++
                                    continue
                                }
                                if (code in 200..299) {
                                    val html = readBoundedText(conn.inputStream, MAX_HTML_CHARS)
                                    val looksBlocked = html.length < 400 ||
                                            html.contains("Just a moment...", true) ||
                                            html.contains("Access Denied", true)
                                    if (!looksBlocked) {
                                        val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                                            .find(html)?.groupValues?.get(1)?.let { cleanHtml(it) }.orEmpty()
                                        return@withTimeoutOrNull ScrapedPage(url = currentUrl, title = title, rawHtml = html)
                                    } else {
                                        errors.add("Direct: bot challenge")
                                    }
                                } else {
                                    errors.add("Direct: HTTP $code")
                                }
                                break
                            } finally {
                                runCatching { conn.disconnect() }
                            }
                        }
                        null
                    }.onFailure { errors.add("Direct: ${it.message}") }.getOrNull()
                } finally {
                    NetworkProofMonitor.setActiveWebProvider(null)
                }
            }?.let { return@withContext it }
        }

        // Layer 4: Zero-key Jina Reader fallback
        val jinaMarkdown = fetchJinaReaderMarkdown(normalizedUrl)
        if (!jinaMarkdown.isNullOrBlank()) {
            val inferredTitle = Regex("""^Title:\s*(.+)$""", RegexOption.MULTILINE)
                .find(jinaMarkdown)?.groupValues?.get(1)?.trim()
                ?: Regex("""^#\s+(.+)$""", RegexOption.MULTILINE)
                    .find(jinaMarkdown)?.groupValues?.get(1)?.trim()
                ?: ""
            return@withContext ScrapedPage(
                url = normalizedUrl,
                title = inferredTitle,
                markdown = jinaMarkdown.take(MAX_PAGE_TEXT_CHARS)
            )
        } else {
            errors.add("Jina: blocked/empty")
        }

        ScrapedPage(
            url = normalizedUrl,
            error = errors.joinToString(" | ")
        )
    }

    /**
     * Validates that [rawUrl] uses `https://` and resolves exclusively to public routable IP
     * addresses (rejecting loopback, site-local, link-local, multicast, and any-local addresses).
     */
    fun validatePublicHttpsUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return null
        val parsed = runCatching { URL(trimmed) }.getOrNull() ?: return null
        if (!parsed.protocol.equals("https", ignoreCase = true)) return null
        val host = parsed.host?.trim()?.lowercase(Locale.US).orEmpty()
        if (host.isBlank()) return null
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return null
        val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull()
        if (addresses.isNullOrEmpty()) return null
        for (addr in addresses) {
            if (isNonPublicAddress(addr)) return null
        }
        return parsed.toString()
    }

    private fun isNonPublicAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        val bytes = addr.address
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            // Reject 0.0.0.0/8 and CGNAT 100.64.0.0/10
            if (b0 == 0 || (b0 == 100 && b1 in 64..127)) return true
        } else if (bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            // Reject IPv6 Unique Local (fc00::/7)
            if ((b0 and 0xFE) == 0xFC) return true
        }
        return false
    }

    private fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        return if (t.startsWith("http://", true) || t.startsWith("https://", true)) t else "https://$t"
    }

    private fun unwrapDuckDuckGoRedirect(rawUrl: String): String {
        val uddgMatch = Regex("""[?&]uddg=([^&]+)""").find(rawUrl)
        if (uddgMatch != null) {
            return runCatching { java.net.URLDecoder.decode(uddgMatch.groupValues[1], "UTF-8") }
                .getOrDefault(rawUrl)
        }
        return if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl
    }

    private fun cleanHtml(raw: String): String {
        return raw
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<[^>]*>"), " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#x27;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
