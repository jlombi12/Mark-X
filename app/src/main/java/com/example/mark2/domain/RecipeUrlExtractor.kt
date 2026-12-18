package com.example.mark2.domain

import com.example.mark2.data.VaultFileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object RecipeUrlExtractor {

    data class ExtractedRecipeResult(
        val success: Boolean,
        val title: String,
        val savedFile: File? = null,
        val ingredientCount: Int = 0,
        val methodUsed: String = "",
        val errorMessage: String? = null
    )

    private data class JsonLdRecipe(
        val title: String,
        val servings: String,
        val imageUrl: String,
        val ingredients: List<String>,
        val instructions: List<String>
    )

    /**
     * Imports a recipe from any web URL into `04_Library/Recipes/<slug>.md` using a unified 2-stage pipeline:
     * 1. Exact Schema.org JSON-LD (@type: Recipe) extraction from rawHtml -> clean canonical Markdown.
     * 2. Cleaned Markdown/HTML (Firecrawl, direct HTTP, or Jina Reader) -> LocalPdfRecipeParser's
     *    hardened deterministic parser (with sterile LLM fallback only if no sections were detected).
     * Never writes dead 0-ingredient LinkStubs into 04_Library/Recipes/.
     */
    suspend fun importRecipeFromUrl(
        urlStr: String,
        apiKey: String,
        vaultRoot: File,
        tavilyKey: String = "",
        llmFallback: (suspend (String) -> String)? = null
    ): ExtractedRecipeResult = withContext(Dispatchers.IO) {
        val cleanUrl = urlStr.trim()
        if (cleanUrl.isBlank()) {
            return@withContext ExtractedRecipeResult(false, "", errorMessage = "URL is empty.")
        }

        val scraped = WebSearchClient.scrapeUrlHtmlAndMarkdown(cleanUrl, apiKey, tavilyKey)
        if (scraped.rawHtml.isBlank() && scraped.markdown.isBlank()) {
            return@withContext ExtractedRecipeResult(
                success = false,
                title = "",
                errorMessage = scraped.error ?: "Could not fetch page content."
            )
        }

        val recipesDir = File(File(vaultRoot, "04_Library"), "Recipes").apply { mkdirs() }

        // --- STAGE 1: Deterministic Schema.org JSON-LD (100% Kotlin, 0 AI tokens) ---
        val jsonLd = extractJsonLdRecipe(scraped.rawHtml)
        if (jsonLd != null && jsonLd.ingredients.isNotEmpty()) {
            val slot = inferSlot(jsonLd.title)
            val md = buildCustomRecipeMarkdown(
                title = jsonLd.title,
                slot = slot,
                servings = jsonLd.servings,
                sourceUrl = scraped.url,
                imageRef = jsonLd.imageUrl,
                ingredientLines = jsonLd.ingredients,
                instructionSteps = jsonLd.instructions
            )
            val slug = buildSlug(jsonLd.title)
            val outFile = File(recipesDir, "$slug.md")
            val wrote = VaultFileStore.atomicWriteText(outFile, md)
            return@withContext if (wrote) {
                ExtractedRecipeResult(
                    success = true,
                    title = jsonLd.title,
                    savedFile = outFile,
                    ingredientCount = jsonLd.ingredients.size,
                    methodUsed = "JSON-LD (Kotlin)"
                )
            } else {
                ExtractedRecipeResult(
                    success = false,
                    title = jsonLd.title,
                    errorMessage = "Failed to save recipe to ${outFile.name}"
                )
            }
        }

        // --- STAGE 2: Cleaned Markdown / HTML -> Unified LocalPdfRecipeParser ---
        val fallbackTitle = scraped.title
            .substringBefore(" | ")
            .substringBefore(" — ")
            .substringBefore(" - ")
            .trim()
            .ifBlank {
                scraped.url.substringAfterLast("/").substringBefore("?")
                    .replace("-", " ").replace("_", " ").trim().ifBlank { "Imported Recipe" }
            }

        val cleanSourceText = if (scraped.markdown.isNotBlank()) {
            stripMarkdownNoiseForParser(scraped.markdown)
        } else {
            stripHtmlToLines(scraped.rawHtml)
        }

        if (cleanSourceText.isBlank()) {
            return@withContext ExtractedRecipeResult(
                success = false,
                title = fallbackTitle,
                errorMessage = "Website returned no readable recipe text. Try saving as a PDF or using Paste Recipe Text."
            )
        }

        val parsed = LocalPdfRecipeParser.importFromPastedText(
            rawText = cleanSourceText,
            recipesDir = recipesDir,
            sourceLabel = fallbackTitle,
            llmFallback = llmFallback
        )

        if (parsed.success && parsed.savedFile != null && parsed.ingredientCount > 0) {
            val existingMd = VaultFileStore.readTextSafe(parsed.savedFile)
            val enrichedMd = injectMetadataHeaders(existingMd, sourceUrl = scraped.url)
            VaultFileStore.atomicWriteText(parsed.savedFile, enrichedMd)

            return@withContext ExtractedRecipeResult(
                success = true,
                title = parsed.title,
                savedFile = parsed.savedFile,
                ingredientCount = parsed.ingredientCount,
                methodUsed = if (scraped.markdown.isNotBlank()) "Reader+Kotlin" else "HTML+Kotlin"
            )
        }

        ExtractedRecipeResult(
            success = false,
            title = fallbackTitle,
            ingredientCount = 0,
            errorMessage = parsed.errorMessage
                ?: "Could not find an Ingredients list on this page. Try printing to PDF or using Paste Recipe Text."
        )
    }

    /**
     * Compiles a recipe into Mark's clean canonical Markdown schema (`04_Library/Recipes/<slug>.md`).
     * Uses clean `- <ingredient>` bullets and `1. <step>` directions so SousChefEngine parses
     * quantities, core tokens, and pantry staples uniformly across PDF, Paste, and URL imports.
     */
    fun buildCustomRecipeMarkdown(
        title: String,
        slot: String = "dinner",
        servings: String = "",
        sourceUrl: String = "",
        imageRef: String = "",
        ingredientLines: List<String>,
        instructionSteps: List<String>
    ): String {
        val cleanTitle = title.trim().replace("\"", "'").ifBlank { "Untitled Recipe" }
        val cleanSlot = if (slot.equals("breakfast", true)) "breakfast" else "dinner"
        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

        val cleanIngredients = ingredientLines
            .map { decodeHtmlEntities(it).trim().removePrefix("-").removePrefix("*").removePrefix("•").trim() }
            .filter { it.isNotBlank() }

        val cleanSteps = instructionSteps
            .map { decodeHtmlEntities(it).trim().replace(Regex("""^\d+[.)]\s*"""), "").trim() }
            .filter { it.isNotBlank() }

        return buildString {
            appendLine("---")
            appendLine("title: \"$cleanTitle\"")
            appendLine("slot: $cleanSlot")
            appendLine("imported_at: $todayIso")
            appendLine("import_method: \"URL Importer\"")
            if (servings.isNotBlank()) appendLine("servings: \"${servings.trim().replace("\"", "'")}\"")
            if (sourceUrl.isNotBlank()) appendLine("source: \"${sourceUrl.trim()}\"")
            if (imageRef.isNotBlank()) appendLine("image: \"${imageRef.trim()}\"")
            appendLine("ingredient_count: ${cleanIngredients.size}")
            appendLine("---")
            appendLine()
            appendLine("# $cleanTitle")
            appendLine()
            appendLine("## Ingredients")
            cleanIngredients.forEach { ing ->
                appendLine("- $ing")
            }
            appendLine()
            appendLine("## Directions")
            if (cleanSteps.isEmpty()) {
                appendLine("1. Prepare ingredients and cook to desired doneness.")
            } else {
                cleanSteps.forEachIndexed { idx, step ->
                    appendLine("${idx + 1}. $step")
                }
            }
        }.trimEnd() + "\n"
    }

    // --- JSON-LD PARSING HELPERS ---

    private fun extractJsonLdRecipe(rawHtml: String): JsonLdRecipe? {
        if (rawHtml.isBlank()) return null
        val scriptRegex = Regex(
            """<script[^>]*type\s*=\s*["']application/ld\+json["'][^>]*>([\s\S]*?)</script>""",
            RegexOption.IGNORE_CASE
        )

        for (match in scriptRegex.findAll(rawHtml)) {
            val payload = match.groupValues[1]
                .replace("<!--", "")
                .replace("-->", "")
                .trim()
            if (payload.isBlank()) continue
            val recipeNode = runCatching {
                when {
                    payload.startsWith("[") -> findRecipeInArray(JSONArray(payload))
                    payload.startsWith("{") -> findRecipeInObject(JSONObject(payload))
                    else -> null
                }
            }.getOrNull()

            if (recipeNode != null) {
                val name = decodeHtmlEntities(recipeNode.optString("name", "")).trim()
                val servings = extractStringOrFirst(recipeNode.opt("recipeYield"))
                val image = extractImageUrl(recipeNode.opt("image"))
                val ingredients = extractStringList(recipeNode.opt("recipeIngredient"))
                    .ifEmpty { extractStringList(recipeNode.opt("ingredients")) }
                val instructions = extractInstructions(recipeNode.opt("recipeInstructions"))

                if (name.isNotBlank() && ingredients.isNotEmpty()) {
                    return JsonLdRecipe(
                        title = name,
                        servings = servings,
                        imageUrl = image,
                        ingredients = ingredients,
                        instructions = instructions
                    )
                }
            }
        }
        return null
    }

    private fun findRecipeInObject(obj: JSONObject): JSONObject? {
        if (isRecipeType(obj.opt("@type"))) return obj
        val graph = obj.optJSONArray("@graph")
        if (graph != null) {
            val found = findRecipeInArray(graph)
            if (found != null) return found
        }
        return null
    }

    private fun findRecipeInArray(arr: JSONArray): JSONObject? {
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            if (item is JSONObject) {
                val found = findRecipeInObject(item)
                if (found != null) return found
            }
        }
        return null
    }

    private fun isRecipeType(typeField: Any?): Boolean = when (typeField) {
        is String -> typeField.equals("Recipe", ignoreCase = true) || typeField.endsWith("/Recipe", ignoreCase = true)
        is JSONArray -> (0 until typeField.length()).any { isRecipeType(typeField.opt(it)) }
        else -> false
    }

    private fun extractStringOrFirst(value: Any?): String = when (value) {
        is String -> decodeHtmlEntities(value).trim()
        is Number -> value.toString()
        is JSONArray -> if (value.length() > 0) extractStringOrFirst(value.opt(0)) else ""
        else -> ""
    }

    private fun extractImageUrl(value: Any?): String = when (value) {
        is String -> value.trim()
        is JSONObject -> value.optString("url", "").trim()
        is JSONArray -> if (value.length() > 0) extractImageUrl(value.opt(0)) else ""
        else -> ""
    }

    private fun extractStringList(value: Any?): List<String> = when (value) {
        is String -> value.lines().map { decodeHtmlEntities(it).trim() }.filter { it.isNotBlank() }
        is JSONArray -> (0 until value.length()).mapNotNull { idx ->
            val s = decodeHtmlEntities(value.optString(idx, "")).trim()
            s.takeIf { it.isNotBlank() }
        }
        else -> emptyList()
    }

    private fun extractInstructions(value: Any?): List<String> {
        val out = mutableListOf<String>()
        fun walk(node: Any?) {
            when (node) {
                is String -> node.lines()
                    .map { decodeHtmlEntities(it).replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim() }
                    .filter { it.isNotBlank() }
                    .forEach { out.add(it) }
                is JSONObject -> {
                    val subItems = node.opt("itemListElement")
                    if (subItems != null) {
                        walk(subItems)
                    } else {
                        val text = node.optString("text", "").ifBlank { node.optString("name", "") }
                        if (text.isNotBlank()) walk(text)
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) walk(node.opt(i))
                }
            }
        }
        walk(value)
        return out
    }

    private fun stripMarkdownNoiseForParser(md: String): String {
        return md
            .replace(Regex("""(?im)^(?:URL Source|Published Time|Markdown Content):\s*.*$"""), "")
            .replace(Regex("""(?im)^Title:\s*"""), "")
            .replace(Regex("""!\[[^\]]*]\([^)]*\)"""), "")              // strip image embeds
            .replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1")           // unwrap links -> label text
            .replace(Regex("""^\s*[-*]\s*\[[ xX]]\s*""", RegexOption.MULTILINE), "- ")
            .replace("**", "")
            .replace("__", "")
            .trim()
    }

    private fun stripHtmlToLines(html: String): String {
        return html
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</?(p|div|li|br|h[1-6]|tr)[^>]*>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]*>"), " ")
            .let { decodeHtmlEntities(it) }
            .lines()
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotBlank() }
            .joinToString("\n")
    }

    private fun injectMetadataHeaders(markdown: String, sourceUrl: String): String {
        if (sourceUrl.isBlank() || markdown.contains("source:", ignoreCase = true)) return markdown
        val lines = markdown.lines().toMutableList()
        val insertAt = lines.indexOfFirst { it.trim().startsWith("slot:", ignoreCase = true) }
            .takeIf { it >= 0 }?.plus(1) ?: 1.coerceAtMost(lines.size)
        lines.add(insertAt, "source: \"$sourceUrl\"")
        return lines.joinToString("\n")
    }

    private fun buildSlug(title: String): String = title
        .lowercase(Locale.US)
        .replace(Regex("[^a-z0-9]+"), "_")
        .trim('_')
        .take(56)
        .ifBlank { "recipe_${System.currentTimeMillis()}" }

    private fun inferSlot(title: String): String =
        if (listOf("pancake", "waffle", "omelet", "scramble", "oatmeal", "breakfast", "frittata", "granola")
                .any { title.contains(it, ignoreCase = true) }
        ) "breakfast" else "dinner"

    private fun decodeHtmlEntities(raw: String): String {
        var text = raw
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&ndash;", "-")
            .replace("&mdash;", "—")
            .replace("&frac12;", "1/2")
            .replace("&frac14;", "1/4")
            .replace("&frac34;", "3/4")
            .replace("&frac13;", "1/3")
            .replace("&frac23;", "2/3")

        // Decode decimal numeric entities like &#8217; or &#189;
        text = Regex("""&#(\d+);""").replace(text) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        // Decode hex numeric entities like &#x27; or &#x2019;
        text = Regex("""&#x([0-9a-fA-F]+);""").replace(text) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        return text
    }
}