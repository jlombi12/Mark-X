package com.example.mark2.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object RecipeMediaExtractor {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private val QTY_UNIT_REGEX = Regex(
        """^(?:[-*•]\s*)?((?:\d+\s+\d+/\d+|\d+/\d+|\d+(?:\.\d+)?|[¼½¾⅓⅔⅛⅜⅝⅞])(?:\s*[-–to]+\s*(?:\d+(?:\.\d+)?|[¼½¾⅓⅔⅛⅜⅝⅞]))?)\s*(?:(g|gram|grams|kg|mg|ml|l|oz|ounce|ounces|lb|lbs|pound|pounds|tbsp|tablespoon|tablespoons|tsp|teaspoon|teaspoons|cup|cups|pt|pint|pints|qt|quart|quarts|fl\s*oz|ea|each|whole|bunch|bunches|clove|cloves|pinch|pinches|dash|dashes|sprig|sprigs|can|cans|pkg|package|packages|slice|slices|head|heads|stalk|stalks)\b\.?\s*(?:of\s+)?)?(.+)$""",
        RegexOption.IGNORE_CASE
    )

    private val TO_TASTE_REGEX = Regex(
        """^(?:[-*•]\s*)?([a-zA-Z][a-zA-Z\s,'-]+?)\s*(?:,\s*|\s+)(to taste|as needed|for garnish|for serving|optional)$""",
        RegexOption.IGNORE_CASE
    )

    private val STAPLE_IDS = setOf(
        "salt", "kosher_salt", "sea_salt", "flaky_salt", "black_pepper", "pepper",
        "water", "ice", "olive_oil", "extra_virgin_olive_oil", "vegetable_oil",
        "canola_oil", "neutral_oil", "cooking_spray"
    )

    private val PREP_NOISE_WORDS = setOf(
        "fresh", "freshly", "large", "medium", "small", "whole", "cold", "warm", "hot",
        "chilled", "unsalted", "salted", "boneless", "skinless", "organic", "raw",
        "cooked", "dry", "dried", "finely", "coarsely", "roughly", "thinly", "thickly",
        "divided", "heaping", "packed", "level", "room", "temperature", "extra", "virgin",
        "kosher", "fine", "ground", "crushed", "minced", "diced", "sliced", "chopped",
        "peeled", "grated", "shredded", "melted", "softened", "cubed", "halved",
        "quartered", "trimmed", "rinsed", "drained", "pitted", "seeded", "cored", "plus", "more"
    )

    private val STRAY_BOOK_NOISE_REGEX = Regex(
        """^(?:page\s*\d+|\d+\s*$|[-–—]\s*\d+\s*[-–—]|photographs?\s+by.*|continued\s+on.*)$""",
        RegexOption.IGNORE_CASE
    )

    fun compileStructuredRecipeMarkdown(suggestedTitle: String, rawText: String): String {
        val rawLines = rawText.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !STRAY_BOOK_NOISE_REGEX.matches(it) }

        if (rawLines.isEmpty()) return ""

        val firstLine = rawLines.first()
        val detectedTitle = if (
            firstLine.length in 3..70 &&
            !QTY_UNIT_REGEX.matches(firstLine) &&
            !firstLine.startsWith("#") &&
            !firstLine.equals("ingredients", ignoreCase = true)
        ) {
            firstLine.removeSurrounding("\"")
        } else {
            suggestedTitle.replace("_", " ").replaceFirstChar { it.uppercase() }
        }

        val slot = if (
            detectedTitle.contains("pancake", true) ||
            detectedTitle.contains("waffle", true) ||
            detectedTitle.contains("omelet", true) ||
            detectedTitle.contains("scramble", true) ||
            detectedTitle.contains("oatmeal", true) ||
            detectedTitle.contains("breakfast", true)
        ) "breakfast" else "dinner"

        val headnotesAndContext = mutableListOf<String>()
        val structuredIngredients = mutableListOf<String>()
        val verbatimInstructions = mutableListOf<String>()
        var mode = "HEADNOTES"

        for (i in rawLines.indices) {
            val line = rawLines[i]
            if (i == 0 && line == detectedTitle) continue

            val cleanHeader = line.removePrefix("#").removePrefix("##").removePrefix("###").trim().removeSuffix(":")
            if (cleanHeader.equals("ingredients", true) || cleanHeader.startsWith("for the ", true)) {
                mode = "INGREDIENTS"
                continue
            }
            if (cleanHeader in listOf("instructions", "directions", "method", "preparation", "steps", "Instructions", "Directions", "Method", "Preparation", "Steps")) {
                mode = "INSTRUCTIONS"
                continue
            }
            if (mode == "INSTRUCTIONS") {
                verbatimInstructions.add(line)
                continue
            }

            val parsedIng = tryParseIngredientLine(line)
            if (parsedIng != null) {
                val isNumberedActionStep = line.matches(Regex("""^\d+[.)]\s+[A-Z].*""")) && line.length > 60
                if (isNumberedActionStep) {
                    mode = "INSTRUCTIONS"
                    verbatimInstructions.add(line)
                } else {
                    mode = "INGREDIENTS"
                    structuredIngredients.add(parsedIng)
                }
            } else if (structuredIngredients.isEmpty() && !line.matches(Regex("""^\d+[.)]\s+.*"""))) {
                headnotesAndContext.add(line)
            } else {
                mode = "INSTRUCTIONS"
                verbatimInstructions.add(line)
            }
        }

        return buildString {
            appendLine("title: \"$detectedTitle\"")
            appendLine("slot: $slot")
            appendLine()
            appendLine("## Ingredients")
            if (structuredIngredients.isEmpty()) {
                appendLine("- [unparsed_item] (See Headnotes & Context below) | qty: 1.0 | unit: whole | staple: false")
            } else {
                structuredIngredients.forEach { appendLine(it) }
            }
            appendLine()
            appendLine("## Instructions")
            if (verbatimInstructions.isEmpty()) {
                appendLine("1. (See Headnotes & Context below)")
            } else {
                verbatimInstructions.forEachIndexed { idx, step ->
                    if (step.matches(Regex("""^\d+[.)]\s+.*"""))) appendLine(step) else appendLine("${idx + 1}. $step")
                }
            }
            if (headnotesAndContext.isNotEmpty()) {
                appendLine()
                appendLine("## Headnotes & Context")
                headnotesAndContext.forEach { appendLine(it) }
            }
        }.trim()
    }

    fun tryParseIngredientLine(rawLine: String): String? {
        val clean = rawLine.replace(Regex("""^[-*•]\s*"""), "").trim()
        if (clean.length !in 3..140) return null

        val match = QTY_UNIT_REGEX.matchEntire(clean)
        if (match != null) {
            val qty = parseCulinaryQuantity(match.groupValues[1].trim())
            val unit = normalizeUnit(match.groupValues[2].trim())
            val canonicalId = extractCanonicalIngredientId(match.groupValues[3].trim())
            if (canonicalId.isBlank()) return null
            return "- [$canonicalId] $clean | qty: $qty | unit: $unit | staple: ${canonicalId in STAPLE_IDS}"
        }

        val tasteMatch = TO_TASTE_REGEX.matchEntire(clean)
        if (tasteMatch != null) {
            val canonicalId = extractCanonicalIngredientId(tasteMatch.groupValues[1].trim())
            if (canonicalId.isBlank()) return null
            val isStaple = canonicalId in STAPLE_IDS || clean.contains("salt", true) || clean.contains("pepper", true)
            return "- [$canonicalId] $clean | qty: 0.0 | unit: to_taste | staple: $isStaple"
        }
        return null
    }

    private fun parseCulinaryQuantity(raw: String): Double {
        val normalized = raw
            .replace("¼", " 0.25").replace("½", " 0.5").replace("¾", " 0.75")
            .replace("⅓", " 0.33").replace("⅔", " 0.67").replace("⅛", " 0.125")
            .substringBefore("-").substringBefore("–").substringBefore("to").trim()
        var sum = 0.0
        for (part in normalized.split(Regex("""\s+"""))) {
            if (part.contains("/")) {
                val frac = part.split("/")
                val num = frac.getOrNull(0)?.toDoubleOrNull() ?: 0.0
                val den = frac.getOrNull(1)?.toDoubleOrNull() ?: 1.0
                if (den != 0.0) sum += (num / den)
            } else {
                sum += part.toDoubleOrNull() ?: 0.0
            }
        }
        return if (sum <= 0.0) 1.0 else kotlin.math.round(sum * 100.0) / 100.0
    }

    private fun normalizeUnit(rawUnit: String): String = when (rawUnit.lowercase().trim().trimEnd('.')) {
        "g", "gram", "grams" -> "g"
        "kg", "kilogram", "kilograms" -> "kg"
        "oz", "ounce", "ounces" -> "oz"
        "lb", "lbs", "pound", "pounds" -> "lb"
        "ml" -> "ml"
        "l", "liter", "liters" -> "l"
        "tsp", "teaspoon", "teaspoons" -> "tsp"
        "tbsp", "tablespoon", "tablespoons" -> "tbsp"
        "cup", "cups" -> "cup"
        "pt", "pint", "pints" -> "pt"
        "qt", "quart", "quarts" -> "qt"
        "fl oz", "fl_oz" -> "fl_oz"
        "clove", "cloves" -> "clove"
        "bunch", "bunches" -> "bunch"
        "can", "cans" -> "can"
        "pinch", "pinches", "dash", "dashes" -> "to_taste"
        else -> "whole"
    }

    private fun extractCanonicalIngredientId(remainder: String): String {
        val beforeComma = remainder.substringBefore(",").substringBefore("(").substringBefore(" - ").lowercase()
        val tokens = beforeComma.split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 2 && it !in PREP_NOISE_WORDS && !it.all { ch -> ch.isDigit() } }
            .map { token ->
                when {
                    token.endsWith("ies") && token.length > 4 -> token.removeSuffix("ies") + "y"
                    token.endsWith("oes") && token.length > 4 -> token.removeSuffix("es")
                    token.endsWith("s") && !token.endsWith("ss") && token.length > 3 -> token.removeSuffix("s")
                    else -> token
                }
            }
        return tokens.takeLast(3).joinToString("_")
    }

    /**
     * Extracts text from a PDF, image, or text file, caches the OCR result in a hidden sidecar file,
     * and slices out blog preambles/comments so the result stays strictly under ~1,600 tokens (6,500 chars).
     */
    suspend fun extractTextFromFile(context: Context, file: File): String = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext ""
        val ext = file.extension.lowercase(Locale.US)
        val sidecarFile = File(file.parentFile, ".${file.name}.ocr.txt")

        val rawText = if (sidecarFile.exists() && sidecarFile.lastModified() >= file.lastModified()) {
            runCatching { sidecarFile.readText() }.getOrDefault("")
        } else {
            val extracted = when (ext) {
                "pdf" -> extractFromPdf(file)
                "jpg", "jpeg", "png", "webp", "bmp" -> extractFromImage(context, file)
                else -> runCatching { file.readText() }.getOrDefault("")
            }
            if (extracted.isNotBlank() && ext in setOf("pdf", "jpg", "jpeg", "png", "webp", "bmp")) {
                runCatching { sidecarFile.writeText(extracted) }
            }
            extracted
        }
        sliceRecipeCore(rawText)
    }

    private suspend fun extractFromPdf(pdfFile: File): String {
        val sb = StringBuilder()
        runCatching {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val pageCount = minOf(renderer.pageCount, 8)
                    for (i in 0 until pageCount) {
                        renderer.openPage(i).use { page ->
                            val width = (page.width * 2).coerceAtMost(2048)
                            val height = (page.height * 2).coerceAtMost(2600)
                            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            // Fill white background so transparent PDFs don't render black-on-transparent for ML Kit
                            bitmap.eraseColor(android.graphics.Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            val visionText = awaitTask(recognizer.process(InputImage.fromBitmap(bitmap, 0)))
                            sb.appendLine(visionText.text)
                            bitmap.recycle()
                        }
                    }
                }
            }
        }
        return sb.toString()
    }

    private suspend fun extractFromImage(context: Context, imageFile: File): String {
        return runCatching {
            val image = InputImage.fromFilePath(context, Uri.fromFile(imageFile))
            awaitTask(recognizer.process(image)).text
        }.getOrDefault("")
    }

    /**
     * Strips long blog essays, nutrition tables, and comment sections, keeping the title +
     * Ingredients + Instructions under 6,500 chars (~1,600 tokens) to protect LiteRT-LM's 4096-token limit.
     */
    fun sliceRecipeCore(raw: String): String {
        val cleaned = raw
            .replace(Regex("(?i)(leave a comment|nutrition facts|print recipe|rate this recipe)[\\s\\S]*"), "")
            .trim()

        val ingredientsIdx = Regex("(?i)\\b(ingredients|for the [a-z]+:)\\b")
            .find(cleaned)?.range?.first ?: 0

        val header = cleaned.take(300)
        val bodyStart = maxOf(0, ingredientsIdx - 120)
        val core = if (bodyStart > 350) {
            "$header\n...\n${cleaned.substring(bodyStart)}"
        } else {
            cleaned
        }

        return core.take(6500)
    }

    /**
     * Builds the tightly bounded prompt used to convert sliced OCR text into a structured
     * `04_Library/Recipes/<slug>.md` file.
     */
    fun buildRecipeStructuringPrompt(suggestedTitle: String, slicedRecipeText: String): String {
        return """
            Convert the following raw recipe text into Mark's strict Markdown recipe schema.
            Output ONLY the formatted Markdown below (no ```markdown code fences, no intro text):

            title: "$suggestedTitle"
            slot: dinner

            ## Ingredients
            - [canonical_singular_id] <human readable ingredient line> | qty: <number> | unit: <lb/oz/g/cup/tbsp/tsp/whole/to_taste> | staple: <true/false>

            ## Instructions
            1. <verbatim step 1>
            2. <verbatim step 2>

            RAW RECIPE TEXT:
            $slicedRecipeText
        """.trimIndent()
    }

    private suspend fun <T> awaitTask(task: com.google.android.gms.tasks.Task<T>): T =
        suspendCancellableCoroutine { cont ->
            task.addOnSuccessListener { if (cont.isActive) cont.resume(it) }
            task.addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
            task.addOnCanceledListener { if (cont.isActive) cont.cancel() }
        }
}