package com.example.mark2.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.example.mark2.data.VaultFileStore
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

object LocalPdfRecipeParser {

    data class ParsedRecipeResult(
        val success: Boolean,
        val title: String = "",
        val ingredientCount: Int = 0,
        val stepCount: Int = 0,
        val savedFile: File? = null,
        val methodUsed: String = "",
        val errorMessage: String? = null
    )

    private data class StructuredRecipe(
        val title: String,
        val prepTime: String,
        val cookTime: String,
        val totalTime: String,
        val servings: String,
        val ingredients: List<String>,
        val steps: List<String>,
        val notes: List<String>,
        val equipment: String
    )

    private val INSTRUCTION_STARTER_REGEX = Regex(
        """^(?:step\s+\d+\b|preheat\b|adjust\s+oven\b|meanwhile\b|remove\s+from\b|remove\s+sweet\b|remove\s+the\b|broil\b|bake\b|roast\b|cook,\s|whisk\b|stir\b|heat\s+(?:oil|butter|oven|the|a)\b|melt\s+(?:butter|the)\b|bring\s+to\b|transfer\b|arrange\b|pour\b|combine\b|in\s+a\s+(?:large|medium|small)\b|place\s+(?:the|a)\b|serve\b)""",
        RegexOption.IGNORE_CASE
    )

    private val QUANTITY_START_REGEX = Regex(
        """^(?:[-•*☐□]\s*)?(?:\d|½|⅓|⅔|¼|¾|⅛|⅜|⅝|⅞|\(\d|a\s+pinch\b|pinch\s+of\b|kosher\s+salt\b|salt\b|freshly\s+ground\b|black\s+pepper\b)""",
        RegexOption.IGNORE_CASE
    )

    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        recipesDir: File,
        llmFallback: (suspend (String) -> String)? = null
    ): ParsedRecipeResult = withContext(Dispatchers.IO) {
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.US)
        val copied = copyUriToTempFile(context, uri, mime)
            ?: return@withContext ParsedRecipeResult(
                success = false,
                errorMessage = "Could not open selected file."
            )
        val (tempFile, originalDisplayName) = copied

        try {
            val (rawText, extractMethod) = when {
                mime.contains("pdf") || tempFile.extension.equals("pdf", true) -> {
                    extractPdfText(tempFile)
                }
                mime.startsWith("image/") -> {
                    val bmp = BitmapFactory.decodeFile(tempFile.absolutePath)
                    if (bmp != null) {
                        val txt = runMlKitOcr(bmp)
                        bmp.recycle()
                        txt to "Photo OCR"
                    } else {
                        "" to "Photo Error"
                    }
                }
                else -> {
                    VaultFileStore.readTextSafe(tempFile) to "Plain Text"
                }
            }

            if (rawText.isBlank()) {
                return@withContext ParsedRecipeResult(
                    success = false,
                    errorMessage = "No readable text found in file ($extractMethod)."
                )
            }

            parseAndSaveRawText(
                rawText = rawText,
                sourceLabel = originalDisplayName,
                recipesDir = recipesDir,
                methodUsed = extractMethod,
                llmFallback = llmFallback
            )
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    suspend fun importFromPastedText(
        rawText: String,
        recipesDir: File,
        sourceLabel: String = "Imported Recipe",
        llmFallback: (suspend (String) -> String)? = null
    ): ParsedRecipeResult = withContext(Dispatchers.IO) {
        if (rawText.trim().length < 20) {
            return@withContext ParsedRecipeResult(
                success = false,
                errorMessage = "Text is too short to be a recipe."
            )
        }
        parseAndSaveRawText(
            rawText = rawText,
            sourceLabel = sourceLabel,
            recipesDir = recipesDir,
            methodUsed = "Structured Kotlin Parser",
            llmFallback = llmFallback
        )
    }

    private suspend fun parseAndSaveRawText(
        rawText: String,
        sourceLabel: String,
        recipesDir: File,
        methodUsed: String,
        llmFallback: (suspend (String) -> String)?
    ): ParsedRecipeResult {
        val structured = parseStructuredRecipeDeterministic(rawText, sourceLabel)

        val finalRecipe = if (structured.ingredients.isNotEmpty() && structured.steps.isNotEmpty()) {
            structured
        } else if (llmFallback != null) {
            val sterilePrompt = """
                Convert ONLY the recipe text below into clean Markdown.
                Rules:
                - Use ONLY ingredients explicitly stated in the text below. NEVER invent ingredients.
                - Output exact sections:
                  # <Recipe Title>
                  ## Ingredients
                  - <ingredient>
                  ## Directions
                  1. <step>

                Recipe Text:
                ${rawText.take(6000)}
            """.trimIndent()
            val llmMd = runCatching { llmFallback(sterilePrompt) }.getOrDefault("")
            val reParsed = parseStructuredRecipeDeterministic(llmMd, structured.title)
            if (reParsed.ingredients.isNotEmpty()) reParsed else structured
        } else {
            structured
        }

        if (finalRecipe.ingredients.isEmpty()) {
            return ParsedRecipeResult(
                success = false,
                title = finalRecipe.title,
                ingredientCount = 0,
                stepCount = finalRecipe.steps.size,
                methodUsed = methodUsed,
                errorMessage = "Could not detect an Ingredients section in this document."
            )
        }

        recipesDir.mkdirs()
        val slug = finalRecipe.title
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(56)
            .ifBlank { "recipe_${System.currentTimeMillis()}" }

        val outFile = File(recipesDir, "$slug.md")
        val markdown = formatCanonicalRecipeMarkdown(finalRecipe, methodUsed)
        val wrote = VaultFileStore.atomicWriteText(outFile, markdown)

        return if (wrote) {
            ParsedRecipeResult(
                success = true,
                title = finalRecipe.title,
                ingredientCount = finalRecipe.ingredients.size,
                stepCount = finalRecipe.steps.size,
                savedFile = outFile,
                methodUsed = methodUsed
            )
        } else {
            ParsedRecipeResult(
                success = false,
                errorMessage = "Failed writing recipe file to ${recipesDir.absolutePath}"
            )
        }
    }

    private suspend fun extractPdfText(pdfFile: File): Pair<String, String> {
        val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        val nativePages = mutableListOf<String>()
        val ocrPages = mutableListOf<String>()

        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                val maxPages = renderer.pageCount.coerceAtMost(8)
                for (i in 0 until maxPages) {
                    renderer.openPage(i).use { page ->
                        var pageText = ""
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                            pageText = runCatching {
                                page.textContents
                                    .joinToString("\n") { it.text }
                                    .trim()
                            }.getOrDefault("")
                        }

                        if (pageText.length >= 25) {
                            nativePages.add(pageText)
                        } else {
                            val width = (page.width * 2).coerceIn(800, 2200)
                            val height = (page.height * 2).coerceIn(1000, 3000)
                            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(bmp).drawColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                val ocr = runMlKitOcr(bmp).trim()
                                if (ocr.isNotBlank()) ocrPages.add(ocr)
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                }
            }
        }

        return if (nativePages.isNotEmpty()) {
            nativePages.joinToString("\n\n") to "Local PdfRenderer (API 35)"
        } else {
            ocrPages.joinToString("\n\n") to "Local PDF OCR"
        }
    }

    private suspend fun runMlKitOcr(bitmap: Bitmap): String = suspendCancellableCoroutine { cont ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                recognizer.close()
                if (cont.isActive) cont.resume(result.text.orEmpty())
            }
            .addOnFailureListener {
                recognizer.close()
                if (cont.isActive) cont.resume("")
            }
    }

    private fun copyUriToTempFile(context: Context, uri: Uri, mime: String): Pair<File, String>? {
        return runCatching {
            var displayStem = ""
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx != -1 && cursor.moveToFirst()) {
                    val rawName = cursor.getString(nameIdx).orEmpty().trim()
                    displayStem = rawName.substringBeforeLast(".").trim()
                }
            }

            val ext = when {
                mime.contains("pdf") -> "pdf"
                mime.contains("png") -> "png"
                mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
                mime.contains("webp") -> "webp"
                else -> "txt"
            }
            val tmp = File(context.cacheDir, "recipe_import_${System.currentTimeMillis()}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { output -> input.copyTo(output) }
            }
            val cleanFallbackTitle = displayStem
                .replace(Regex("""[_-]+"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
                .ifBlank { "Imported Recipe" }
            tmp to cleanFallbackTitle
        }.getOrNull()
    }

    /**
     * Normalizes PdfRenderer / scraped text before section parsing:
     * - Splits glued section headers like "DirectionsStep 1" or "Ingredients4 medium..."
     * - Forces "Step 1", "Step 2" onto standalone lines
     * - Fixes common PDF digit-to-word merges like "5to 8 minutes" -> "5 to 8 minutes"
     */
    private fun normalizeExtractedText(rawText: String): String {
        var text = rawText
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace('\u00A0', ' ')

        // Split glued capitalized section headers (e.g. "DirectionsStep 1", "Ingredients4 medium")
        text = text.replace(
            Regex("""(Ingredients|Directions|Instructions|Method|Special Equipment|Make-Ahead and Storage|Nutrition Facts)\s*:?\s*(?=[A-Z0-9•\-*])"""),
            "\n$1\n"
        )

        // Split start-of-line section headers that have inline body text on the same line
        text = text.replace(
            Regex("""(?im)^\s*#{0,3}\s*(Ingredients|Directions|Instructions|Method|Preparation|Steps|Special Equipment|Notes|Make-Ahead(?: and Storage)?|Nutrition Facts)\s*:?\s+(.+)$"""),
            "$1\n$2"
        )

        // Force "Step 1", "Step 2" headers onto their own lines
        text = text.replace(
            Regex("""(?i)(?<!\n)\b(Step\s+\d+)\s*[:.]?\s*"""),
            "\n$1\n"
        )

        // Fix common PDF digit-to-word gluing ("5to 8" -> "5 to 8", "3minutes" -> "3 minutes")
        text = text.replace(
            Regex("""(\d)(to|minutes?|mins?|hours?|hrs?|seconds?|secs?|inches?|degrees?)\b""", RegexOption.IGNORE_CASE),
            "$1 $2"
        )

        return text
    }

    private fun parseStructuredRecipeDeterministic(rawText: String, fallbackTitle: String): StructuredRecipe {
        val normalized = normalizeExtractedText(rawText)
        val lines = normalized
            .lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val brandPrefixes = listOf(
            "serious eats", "nyt cooking", "bon appétit", "bon appetit",
            "allrecipes", "food network", "epicurious", "king arthur baking",
            "america's test kitchen", "food52", "smitten kitchen"
        )

        var prepTime = ""
        var cookTime = ""
        var totalTime = ""
        var servings = ""
        val headerCandidates = mutableListOf<String>()

        var section = "HEADER"
        val rawIngredientLines = mutableListOf<String>()
        val rawStepLines = mutableListOf<String>()
        val rawNotesLines = mutableListOf<String>()
        val equipmentLines = mutableListOf<String>()

        for (line in lines) {
            val clean = line.replace(Regex("""^#{1,4}\s*"""), "").trim()
            val lower = clean.lowercase(Locale.US)

            // Skip page footer URLs and print timestamps (e.g. "11/26/26, 10:15 AM" or "https://...")
            if (lower.startsWith("http://") || lower.startsWith("https://") ||
                Regex("""^\d{1,2}/\d{1,2}/\d{2,4},?\s+\d{1,2}:\d{2}""").containsMatchIn(clean) ||
                Regex("""^\d+\s*/\s*\d+$""").matches(clean)
            ) {
                continue
            }

            when {
                lower == "ingredients" || lower == "ingredients:" -> {
                    section = "INGREDIENTS"; continue
                }
                lower in setOf(
                    "directions", "directions:", "instructions", "instructions:",
                    "method", "method:", "preparation", "preparation:", "steps", "steps:"
                ) -> {
                    section = "DIRECTIONS"; continue
                }
                lower in setOf(
                    "notes", "notes:", "chef's notes", "cook's notes", "tips",
                    "make-ahead and storage", "make-ahead", "why it works"
                ) -> {
                    section = "NOTES"; continue
                }
                lower in setOf("special equipment", "equipment", "equipment:") -> {
                    section = "EQUIPMENT"; continue
                }
                lower.startsWith("nutrition facts") || lower.startsWith("nutritional information") -> {
                    section = "NUTRITION"; continue
                }
            }

            if (section == "HEADER") {
                val strippedBrand = stripBrandPrefix(clean, brandPrefixes)
                val lowerStripped = strippedBrand.lowercase(Locale.US)
                when {
                    lowerStripped.isBlank() -> Unit
                    lowerStripped.startsWith("prep time:") || lowerStripped.startsWith("active time:") ->
                        prepTime = strippedBrand.substringAfter(":").trim()
                    lowerStripped.startsWith("cook time:") ->
                        cookTime = strippedBrand.substringAfter(":").trim()
                    lowerStripped.startsWith("total time:") ->
                        totalTime = strippedBrand.substringAfter(":").trim()
                    lowerStripped.startsWith("servings:") || lowerStripped.startsWith("yield:") || lowerStripped.startsWith("serves:") ->
                        servings = strippedBrand.substringAfter(":").trim()
                    lowerStripped.startsWith("by ") || lowerStripped.startsWith("published ") || lowerStripped.startsWith("updated ") -> Unit
                    lowerStripped.startsWith("print") || lowerStripped == "recipe" -> Unit
                    else -> headerCandidates.add(strippedBrand)
                }
                continue
            }

            // Hard safety valve: if we're in INGREDIENTS and hit "Step 1" or a clear cooking instruction, switch to DIRECTIONS!
            if (section == "INGREDIENTS" && looksLikeDirectionLine(clean)) {
                section = "DIRECTIONS"
                rawStepLines.add(clean)
                continue
            }

            when (section) {
                "INGREDIENTS" -> rawIngredientLines.add(clean)
                "DIRECTIONS" -> rawStepLines.add(clean)
                "NOTES" -> rawNotesLines.add(clean)
                "EQUIPMENT" -> equipmentLines.add(clean)
            }
        }

        val title = resolveBestTitle(headerCandidates, fallbackTitle)

        // Merge wrapped multi-line ingredients cleanly
        val mergedIngredients = mutableListOf<String>()
        for (rawLine in rawIngredientLines) {
            val cleaned = rawLine.removePrefix("-").removePrefix("•").removePrefix("*").trim()
            if (cleaned.isBlank()) continue
            val isExplicitNew = QUANTITY_START_REGEX.containsMatchIn(rawLine) ||
                    rawLine.startsWith("-") || rawLine.startsWith("•") || rawLine.startsWith("*")
            val startsLower = cleaned.first().isLowerCase()
            val prevEndsOpen = mergedIngredients.lastOrNull()?.let { prev ->
                prev.endsWith(",") || prev.endsWith(";") || prev.endsWith("(") ||
                        prev.endsWith("and", true) || prev.endsWith("or", true) || prev.endsWith("plus", true)
            } == true

            if (mergedIngredients.isNotEmpty() && !isExplicitNew && (startsLower || prevEndsOpen)) {
                mergedIngredients[mergedIngredients.lastIndex] = "${mergedIngredients.last()} $cleaned"
            } else {
                mergedIngredients.add(cleaned)
            }
        }

        // Merge multi-line steps cleanly ("Step 1", "1.", or paragraph-per-step)
        val mergedSteps = mutableListOf<String>()
        val stepHeaderRegex = Regex("""^step\s+\d+[:.]?$""", RegexOption.IGNORE_CASE)
        val numberedStepRegex = Regex("""^(?:step\s+)?\d+[.)]\s*(.+)$""", RegexOption.IGNORE_CASE)
        var awaitingNextStepBody = false

        for (line in rawStepLines) {
            if (stepHeaderRegex.matches(line)) {
                awaitingNextStepBody = true
                continue
            }
            val numMatch = numberedStepRegex.find(line)
            if (numMatch != null) {
                mergedSteps.add(numMatch.groupValues[1].trim())
                awaitingNextStepBody = false
            } else if (awaitingNextStepBody || mergedSteps.isEmpty()) {
                mergedSteps.add(line)
                awaitingNextStepBody = false
            } else {
                mergedSteps[mergedSteps.lastIndex] = "${mergedSteps.last()} $line"
            }
        }

        return StructuredRecipe(
            title = title,
            prepTime = prepTime,
            cookTime = cookTime,
            totalTime = totalTime,
            servings = servings,
            ingredients = mergedIngredients,
            steps = mergedSteps,
            notes = rawNotesLines,
            equipment = equipmentLines.joinToString(", ")
        )
    }

    private fun looksLikeDirectionLine(line: String): Boolean {
        val clean = line.removePrefix("-").removePrefix("•").removePrefix("*").trim()
        if (Regex("""^step\s+\d+\b""", RegexOption.IGNORE_CASE).containsMatchIn(clean)) return true
        // Never misclassify a real ingredient starting with a measurement
        if (QUANTITY_START_REGEX.containsMatchIn(clean) && clean.length < 120) return false
        if (INSTRUCTION_STARTER_REGEX.containsMatchIn(clean)) return true
        // Long multi-sentence prose with cooking verbs is always a direction
        if (clean.length > 115 && clean.contains(". ") &&
            Regex("""\b(oven|pan|pot|skillet|bowl|heat|bake|roast|broil|simmer|whisk|stir|minutes?|degrees?)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(clean)
        ) {
            return true
        }
        return false
    }

    private fun stripBrandPrefix(line: String, brandPrefixes: List<String>): String {
        var out = line.trim()
        for (brand in brandPrefixes) {
            if (out.equals(brand, ignoreCase = true)) return ""
            if (out.startsWith(brand, ignoreCase = true)) {
                out = out.substring(brand.length).trimStart(' ', '-', '|', ':', '•', '–', '—')
            }
        }
        return out.trim()
    }

    private fun resolveBestTitle(headerCandidates: List<String>, fallbackTitle: String): String {
        val filtered = headerCandidates.filter { cand ->
            cand.length in 4..95 &&
                    !cand.endsWith(".") &&
                    !cand.startsWith("http", ignoreCase = true) &&
                    !Regex("""^\d+\s*(mins?|minutes?|hours?|servings?)$""", RegexOption.IGNORE_CASE).matches(cand)
        }
        return when {
            filtered.size >= 2 &&
                    filtered[0].length <= 65 &&
                    filtered[1].length <= 48 &&
                    !filtered[1].endsWith("?") &&
                    (filtered[1].startsWith("with ", true) || filtered[1].startsWith("and ", true) || filtered[1].startsWith("in ", true)) ->
                "${filtered[0]} ${filtered[1]}"
            filtered.isNotEmpty() -> filtered[0].take(90)
            else -> fallbackTitle.replace("_", " ").replace("-", " ").trim().ifBlank { "Imported Recipe" }
        }
    }

    private fun formatCanonicalRecipeMarkdown(recipe: StructuredRecipe, methodUsed: String): String {
        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return buildString {
            appendLine("---")
            appendLine("title: \"${recipe.title.replace("\"", "'")}\"")
            appendLine("slot: dinner")
            appendLine("imported_at: $todayIso")
            appendLine("import_method: \"$methodUsed\"")
            if (recipe.prepTime.isNotBlank()) appendLine("prep_time: \"${recipe.prepTime}\"")
            if (recipe.cookTime.isNotBlank()) appendLine("cook_time: \"${recipe.cookTime}\"")
            if (recipe.totalTime.isNotBlank()) appendLine("total_time: \"${recipe.totalTime}\"")
            if (recipe.servings.isNotBlank()) appendLine("servings: \"${recipe.servings}\"")
            appendLine("ingredient_count: ${recipe.ingredients.size}")
            appendLine("---")
            appendLine()
            appendLine("# ${recipe.title}")
            appendLine()
            appendLine("## Ingredients")
            recipe.ingredients.forEach { ing ->
                appendLine("- $ing")
            }
            appendLine()
            appendLine("## Directions")
            recipe.steps.forEachIndexed { idx, step ->
                appendLine("${idx + 1}. $step")
            }
            if (recipe.equipment.isNotBlank()) {
                appendLine()
                appendLine("## Special Equipment")
                appendLine(recipe.equipment)
            }
            if (recipe.notes.isNotEmpty()) {
                appendLine()
                appendLine("## Notes")
                recipe.notes.forEach { note ->
                    appendLine("- $note")
                }
            }
        }.trimEnd() + "\n"
    }
}