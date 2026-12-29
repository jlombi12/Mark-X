package com.example.mark2.capture

import com.example.mark2.domain.LibrarianRouter
import com.example.mark2.domain.RouteDecision
import java.net.URI
import java.util.Locale

/**
 * Pure JVM-testable helper for sanitizing, titling, formatting, and routing content
 * captured from outside Mark (Home Screen Widget, Quick Settings Tile, Android Share Sheet).
 */
object OutsideAppCaptureRouter {
    const val DEFAULT_MAX_SHARED_CHARS = 50_000

    private val urlRegex = Regex("""https?://[^\s<>"')\]]+""", RegexOption.IGNORE_CASE)

    data class PreparedOutsideCapture(
        val title: String,
        val body: String,
        val isUrl: Boolean,
        val suggestedFolder: String,
        val suggestedFolderLabel: String
    )

    fun sanitizeSharedText(raw: String, maxChars: Int = DEFAULT_MAX_SHARED_CHARS): String {
        val cleaned = raw.replace("\u0000", "").replace("\r\n", "\n").trim()
        return if (cleaned.length > maxChars) cleaned.take(maxChars).trimEnd() else cleaned
    }

    fun extractFirstUrl(text: String): String? {
        val match = urlRegex.find(text)?.value ?: return null
        return match.trimEnd('.', ',', ';', ')', ']')
    }

    suspend fun prepareSharedTextCapture(
        subject: String?,
        sharedText: String,
        embedder: (suspend (String, String) -> List<Float>)? = null
    ): PreparedOutsideCapture {
        val safeSubject = sanitizeSharedText(subject.orEmpty(), maxChars = 160)
        val safeText = sanitizeSharedText(sharedText)
        val url = extractFirstUrl(safeText)
        val isUrl = url != null

        val derivedTitle = when {
            safeSubject.isNotBlank() -> LibrarianRouter.humanizeNoteTitle(safeSubject, "")
            url != null -> deriveTitleFromUrl(url, safeText)
            safeText.isNotBlank() -> LibrarianRouter.humanizeNoteTitle("Capture", safeText)
            else -> "Quick Note"
        }

        val formattedBody = when {
            url != null -> {
                val remainder = safeText.replace(url, "").trim()
                buildString {
                    appendLine("# $derivedTitle")
                    appendLine()
                    appendLine("- Source: [$url]($url)")
                    if (remainder.isNotBlank()) {
                        appendLine()
                        append(remainder)
                    }
                }.trim()
            }
            safeText.isNotBlank() -> {
                val firstLine = safeText.lineSequence().firstOrNull()?.trim().orEmpty()
                if (firstLine.startsWith("# ")) safeText else "# $derivedTitle\n\n$safeText"
            }
            else -> "# $derivedTitle"
        }

        val decision = LibrarianRouter.routeNote(
            title = derivedTitle,
            body = formattedBody,
            embedder = embedder
        )
        val targetFolder = when (decision) {
            is RouteDecision.AutoRoute -> decision.topFolder
            is RouteDecision.Clarify -> if (isUrl) LibrarianRouter.FOLDER_LIBRARY else decision.topFolder
        }

        return PreparedOutsideCapture(
            title = derivedTitle,
            body = formattedBody,
            isUrl = isUrl,
            suggestedFolder = targetFolder,
            suggestedFolderLabel = LibrarianRouter.consumerFolderLabel(targetFolder)
        )
    }

    fun buildImageCaptureNoteMarkdown(
        caption: String,
        savedRelativePath: String,
        ocrExcerpt: String
    ): String {
        val cleanCaption = sanitizeSharedText(caption, maxChars = 4000).ifBlank { "Shared image capture" }
        val cleanOcr = sanitizeSharedText(ocrExcerpt, maxChars = 8000)
        return buildString {
            appendLine("# ${LibrarianRouter.humanizeNoteTitle("Capture", cleanCaption)}")
            appendLine()
            if (cleanCaption.isNotBlank()) {
                appendLine(cleanCaption)
                appendLine()
            }
            if (savedRelativePath.isNotBlank()) {
                appendLine("- Attachment: `$savedRelativePath`")
            }
            if (cleanOcr.isNotBlank()) {
                appendLine()
                appendLine("## Extracted Text")
                append(cleanOcr)
            }
        }.trim()
    }

    private fun deriveTitleFromUrl(url: String, fullText: String): String {
        val remainder = fullText.replace(url, "").trim()
        if (remainder.length >= 6) {
            return LibrarianRouter.humanizeNoteTitle("Capture", remainder)
        }
        return runCatching {
            val uri = URI(url)
            val host = uri.host.orEmpty().removePrefix("www.")
            val lastSeg = uri.path.orEmpty()
                .trim('/')
                .substringAfterLast('/')
                .replace('-', ' ')
                .replace('_', ' ')
                .replace(Regex("""\.[a-zA-Z0-9]{1,5}$"""), "")
                .trim()
            val candidate = if (lastSeg.length >= 3) {
                "$host — ${lastSeg.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }}"
            } else {
                host
            }
            LibrarianRouter.humanizeNoteTitle(candidate, "")
        }.getOrDefault("Saved Link")
    }
}
