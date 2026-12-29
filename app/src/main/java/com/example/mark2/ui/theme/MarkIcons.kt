package com.example.mark2.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Lightweight 24dp Material-style vector icons built without requiring `material-icons-extended`.
 * Used across consumer onboarding, receipts, and downloader controls in place of raw emoji glyphs.
 */
object MarkIcons {

    val Mic: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkMic",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                stroke = null
            ) {
                // Rounded microphone capsule
                moveTo(12f, 2f)
                curveTo(10.34f, 2f, 9f, 3.34f, 9f, 5f)
                lineTo(9f, 11f)
                curveTo(9f, 12.66f, 10.34f, 14f, 12f, 14f)
                curveTo(13.66f, 14f, 15f, 12.66f, 15f, 11f)
                lineTo(15f, 5f)
                curveTo(15f, 3.34f, 13.66f, 2f, 12f, 2f)
                close()
            }
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // U-cradle
                moveTo(6f, 10.5f)
                curveTo(6f, 13.81f, 8.69f, 16.5f, 12f, 16.5f)
                curveTo(15.31f, 16.5f, 18f, 13.81f, 18f, 10.5f)
                // Stem
                moveTo(12f, 16.5f)
                lineTo(12f, 20.5f)
                // Base
                moveTo(8.5f, 20.5f)
                lineTo(15.5f, 20.5f)
            }
        }.build()
    }

    val Download: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkDownload",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 4f)
                lineTo(12f, 14.5f)
                moveTo(7.5f, 10.5f)
                lineTo(12f, 15f)
                lineTo(16.5f, 10.5f)
                moveTo(5f, 19.5f)
                lineTo(19f, 19.5f)
            }
        }.build()
    }

    val Pause: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkPause",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(7f, 5f)
                lineTo(10f, 5f)
                lineTo(10f, 19f)
                lineTo(7f, 19f)
                close()
                moveTo(14f, 5f)
                lineTo(17f, 5f)
                lineTo(17f, 19f)
                lineTo(14f, 19f)
                close()
            }
        }.build()
    }

    val Close: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkClose",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6.5f, 6.5f)
                lineTo(17.5f, 17.5f)
                moveTo(17.5f, 6.5f)
                lineTo(6.5f, 17.5f)
            }
        }.build()
    }

    val Check: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkCheck",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 12.5f)
                lineTo(9.8f, 17.3f)
                lineTo(19f, 7.2f)
            }
        }.build()
    }

    val Undo: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkUndo",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(8.5f, 6f)
                lineTo(4.5f, 10f)
                lineTo(8.5f, 14f)
                moveTo(5f, 10f)
                lineTo(14.5f, 10f)
                curveTo(17.54f, 10f, 20f, 12.24f, 20f, 15f)
                curveTo(20f, 17.76f, 17.54f, 19.5f, 14.5f, 19.5f)
                lineTo(11f, 19.5f)
            }
        }.build()
    }

    val Folder: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkFolder",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3.5f, 7f)
                curveTo(3.5f, 5.9f, 4.4f, 5f, 5.5f, 5f)
                lineTo(9.5f, 5f)
                lineTo(11.5f, 7.5f)
                lineTo(18.5f, 7.5f)
                curveTo(19.6f, 7.5f, 20.5f, 8.4f, 20.5f, 9.5f)
                lineTo(20.5f, 17f)
                curveTo(20.5f, 18.1f, 19.6f, 19f, 18.5f, 19f)
                lineTo(5.5f, 19f)
                curveTo(4.4f, 19f, 3.5f, 18.1f, 3.5f, 17f)
                close()
            }
        }.build()
    }

    val Clock: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkClock",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3.5f)
                curveTo(7.31f, 3.5f, 3.5f, 7.31f, 3.5f, 12f)
                curveTo(3.5f, 16.69f, 7.31f, 20.5f, 12f, 20.5f)
                curveTo(16.69f, 20.5f, 20.5f, 16.69f, 20.5f, 12f)
                curveTo(20.5f, 7.31f, 16.69f, 3.5f, 12f, 3.5f)
                close()
                moveTo(12f, 7.5f)
                lineTo(12f, 12.2f)
                lineTo(15.2f, 14f)
            }
        }.build()
    }

    val Send: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkSend",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 12f)
                lineTo(19f, 12f)
                moveTo(13f, 6f)
                lineTo(19f, 12f)
                lineTo(13f, 18f)
            }
        }.build()
    }

    val Refresh: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkRefresh",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(19f, 12f)
                curveTo(19f, 15.87f, 15.87f, 19f, 12f, 19f)
                curveTo(8.13f, 19f, 5f, 15.87f, 5f, 12f)
                curveTo(5f, 8.13f, 8.13f, 5f, 12f, 5f)
                curveTo(14.38f, 5f, 16.49f, 6.19f, 17.75f, 8f)
                moveTo(18f, 4.5f)
                lineTo(18f, 8.3f)
                lineTo(14.2f, 8.3f)
            }
        }.build()
    }

    val Warning: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkWarning",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 4f)
                lineTo(20.5f, 19f)
                lineTo(3.5f, 19f)
                close()
                moveTo(12f, 9.5f)
                lineTo(12f, 14f)
                moveTo(12f, 16.8f)
                lineTo(12f, 16.9f)
            }
        }.build()
    }

    val Spark: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkSpark",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 3f)
                lineTo(14.2f, 9.8f)
                lineTo(21f, 12f)
                lineTo(14.2f, 14.2f)
                lineTo(12f, 21f)
                lineTo(9.8f, 14.2f)
                lineTo(3f, 12f)
                lineTo(9.8f, 9.8f)
                close()
            }
        }.build()
    }

    val Note: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkNote",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6f, 4f)
                lineTo(15f, 4f)
                lineTo(19f, 8f)
                lineTo(19f, 19f)
                curveTo(19f, 19.55f, 18.55f, 20f, 18f, 20f)
                lineTo(6f, 20f)
                curveTo(5.45f, 20f, 5f, 19.55f, 5f, 19f)
                lineTo(5f, 5f)
                curveTo(5f, 4.45f, 5.45f, 4f, 6f, 4f)
                close()
                moveTo(8.5f, 11.5f)
                lineTo(15.5f, 11.5f)
                moveTo(8.5f, 15.2f)
                lineTo(13.5f, 15.2f)
            }
        }.build()
    }

    val ListCheck: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkListCheck",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(10f, 7f)
                lineTo(19.5f, 7f)
                moveTo(10f, 12f)
                lineTo(19.5f, 12f)
                moveTo(10f, 17f)
                lineTo(19.5f, 17f)
                moveTo(4.5f, 7f)
                lineTo(5.8f, 8.3f)
                lineTo(7.8f, 5.8f)
                moveTo(4.5f, 12f)
                lineTo(5.8f, 13.3f)
                lineTo(7.8f, 10.8f)
                moveTo(4.5f, 17f)
                lineTo(5.8f, 18.3f)
                lineTo(7.8f, 15.8f)
            }
        }.build()
    }

    val Library: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkLibrary",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 6.5f)
                curveTo(6.5f, 5f, 9.5f, 5f, 12f, 6.8f)
                curveTo(14.5f, 5f, 17.5f, 5f, 20f, 6.5f)
                lineTo(20f, 18.5f)
                curveTo(17.5f, 17f, 14.5f, 17f, 12f, 18.8f)
                curveTo(9.5f, 17f, 6.5f, 17f, 4f, 18.5f)
                close()
                moveTo(12f, 6.8f)
                lineTo(12f, 18.8f)
            }
        }.build()
    }

    val Globe: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkGlobe",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3.5f)
                curveTo(16.69f, 3.5f, 20.5f, 7.31f, 20.5f, 12f)
                curveTo(20.5f, 16.69f, 16.69f, 20.5f, 12f, 20.5f)
                curveTo(7.31f, 20.5f, 3.5f, 16.69f, 3.5f, 12f)
                curveTo(3.5f, 7.31f, 7.31f, 3.5f, 12f, 3.5f)
                close()
                moveTo(4f, 12f)
                lineTo(20f, 12f)
                moveTo(12f, 3.5f)
                curveTo(9.2f, 6.2f, 8.2f, 9f, 8.2f, 12f)
                curveTo(8.2f, 15f, 9.2f, 17.8f, 12f, 20.5f)
                moveTo(12f, 3.5f)
                curveTo(14.8f, 6.2f, 15.8f, 9f, 15.8f, 12f)
                curveTo(15.8f, 15f, 14.8f, 17.8f, 12f, 20.5f)
            }
        }.build()
    }

    val Shield: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkShield",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3.5f)
                lineTo(19f, 6.2f)
                lineTo(19f, 11.4f)
                curveTo(19f, 15.7f, 16.1f, 18.8f, 12f, 20.5f)
                curveTo(7.9f, 18.8f, 5f, 15.7f, 5f, 11.4f)
                lineTo(5f, 6.2f)
                close()
                moveTo(9f, 12f)
                lineTo(11.1f, 14.1f)
                lineTo(15.2f, 9.8f)
            }
        }.build()
    }

    val Utensils: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkUtensils",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6.5f, 4f)
                lineTo(6.5f, 10f)
                curveTo(6.5f, 11.5f, 7.6f, 12.5f, 9f, 12.5f)
                curveTo(10.4f, 12.5f, 11.5f, 11.5f, 11.5f, 10f)
                lineTo(11.5f, 4f)
                moveTo(9f, 4f)
                lineTo(9f, 20f)
                moveTo(16.5f, 4f)
                curveTo(15f, 5.5f, 14.5f, 8.2f, 14.5f, 11f)
                lineTo(16.5f, 11f)
                lineTo(16.5f, 20f)
                moveTo(16.5f, 4f)
                lineTo(16.5f, 11f)
            }
        }.build()
    }

    val SpeakerOn: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkSpeakerOn",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 9.5f)
                lineTo(8.5f, 9.5f)
                lineTo(13f, 6f)
                lineTo(13f, 18f)
                lineTo(8.5f, 14.5f)
                lineTo(5f, 14.5f)
                close()
                moveTo(16.3f, 9.3f)
                curveTo(17.5f, 10.7f, 17.5f, 13.3f, 16.3f, 14.7f)
                moveTo(18.8f, 6.8f)
                curveTo(21f, 9.6f, 21f, 14.4f, 18.8f, 17.2f)
            }
        }.build()
    }

    val SpeakerOff: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkSpeakerOff",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 9.5f)
                lineTo(8.5f, 9.5f)
                lineTo(13f, 6f)
                lineTo(13f, 18f)
                lineTo(8.5f, 14.5f)
                lineTo(5f, 14.5f)
                close()
                moveTo(16.2f, 9.5f)
                lineTo(20.2f, 14.5f)
                moveTo(20.2f, 9.5f)
                lineTo(16.2f, 14.5f)
            }
        }.build()
    }

    val Paperclip: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkPaperclip",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(17.2f, 10.6f)
                lineTo(10.6f, 17.2f)
                curveTo(9.1f, 18.7f, 6.7f, 18.7f, 5.2f, 17.2f)
                curveTo(3.7f, 15.7f, 3.7f, 13.3f, 5.2f, 11.8f)
                lineTo(13.2f, 3.8f)
                curveTo(14.2f, 2.8f, 15.8f, 2.8f, 16.8f, 3.8f)
                curveTo(17.8f, 4.8f, 17.8f, 6.4f, 16.8f, 7.4f)
                lineTo(9.4f, 14.8f)
                curveTo(8.9f, 15.3f, 8.1f, 15.3f, 7.6f, 14.8f)
                curveTo(7.1f, 14.3f, 7.1f, 13.5f, 7.6f, 13f)
                lineTo(13.8f, 6.8f)
            }
        }.build()
    }

    val Sun: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkSun",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 8f)
                curveTo(14.21f, 8f, 16f, 9.79f, 16f, 12f)
                curveTo(16f, 14.21f, 14.21f, 16f, 12f, 16f)
                curveTo(9.79f, 16f, 8f, 14.21f, 8f, 12f)
                curveTo(8f, 9.79f, 9.79f, 8f, 12f, 8f)
                close()
                moveTo(12f, 3f)
                lineTo(12f, 5f)
                moveTo(12f, 19f)
                lineTo(12f, 21f)
                moveTo(3f, 12f)
                lineTo(5f, 12f)
                moveTo(19f, 12f)
                lineTo(21f, 12f)
                moveTo(5.6f, 5.6f)
                lineTo(7f, 7f)
                moveTo(17f, 17f)
                lineTo(18.4f, 18.4f)
                moveTo(18.4f, 5.6f)
                lineTo(17f, 7f)
                moveTo(7f, 17f)
                lineTo(5.6f, 18.4f)
            }
        }.build()
    }

    val Moon: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkMoon",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(19.5f, 14.2f)
                curveTo(18.6f, 14.6f, 17.6f, 14.8f, 16.5f, 14.8f)
                curveTo(12.5f, 14.8f, 9.2f, 11.5f, 9.2f, 7.5f)
                curveTo(9.2f, 6.4f, 9.4f, 5.4f, 9.8f, 4.5f)
                curveTo(6.3f, 5.4f, 3.8f, 8.6f, 3.8f, 12.4f)
                curveTo(3.8f, 16.9f, 7.4f, 20.5f, 11.9f, 20.5f)
                curveTo(15.7f, 20.5f, 18.9f, 17.8f, 19.5f, 14.2f)
                close()
            }
        }.build()
    }

    val Link: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkLink",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9.5f, 14.5f)
                lineTo(14.5f, 9.5f)
                moveTo(10.5f, 7.5f)
                lineTo(12.3f, 5.7f)
                curveTo(13.9f, 4.1f, 16.5f, 4.1f, 18.1f, 5.7f)
                curveTo(19.7f, 7.3f, 19.7f, 9.9f, 18.1f, 11.5f)
                lineTo(16.3f, 13.3f)
                moveTo(13.5f, 16.5f)
                lineTo(11.7f, 18.3f)
                curveTo(10.1f, 19.9f, 7.5f, 19.9f, 5.9f, 18.3f)
                curveTo(4.3f, 16.7f, 4.3f, 14.1f, 5.9f, 12.5f)
                lineTo(7.7f, 10.7f)
            }
        }.build()
    }

    val Print: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkPrint",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7f, 8f)
                lineTo(7f, 4f)
                lineTo(17f, 4f)
                lineTo(17f, 8f)
                moveTo(7f, 17f)
                lineTo(5f, 17f)
                curveTo(4.17f, 17f, 3.5f, 16.33f, 3.5f, 15.5f)
                lineTo(3.5f, 10f)
                curveTo(3.5f, 8.9f, 4.4f, 8f, 5.5f, 8f)
                lineTo(18.5f, 8f)
                curveTo(19.6f, 8f, 20.5f, 8.9f, 20.5f, 10f)
                lineTo(20.5f, 15.5f)
                curveTo(20.5f, 16.33f, 19.83f, 17f, 19f, 17f)
                lineTo(17f, 17f)
                moveTo(7f, 14f)
                lineTo(17f, 14f)
                lineTo(17f, 20f)
                lineTo(7f, 20f)
                close()
            }
        }.build()
    }

    val Columns: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkColumns",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 7f)
                lineTo(20f, 7f)
                moveTo(4f, 19f)
                lineTo(20f, 19f)
                moveTo(7f, 7f)
                lineTo(7f, 19f)
                moveTo(12f, 7f)
                lineTo(12f, 19f)
                moveTo(17f, 7f)
                lineTo(17f, 19f)
            }
        }.build()
    }

    val Sliders: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkSliders",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 7f)
                lineTo(9f, 7f)
                moveTo(13f, 7f)
                lineTo(20f, 7f)
                moveTo(11f, 5f)
                lineTo(11f, 9f)
                moveTo(4f, 12f)
                lineTo(13f, 12f)
                moveTo(17f, 12f)
                lineTo(20f, 12f)
                moveTo(15f, 10f)
                lineTo(15f, 14f)
                moveTo(4f, 17f)
                lineTo(7f, 17f)
                moveTo(11f, 17f)
                lineTo(20f, 17f)
                moveTo(9f, 15f)
                lineTo(9f, 19f)
            }
        }.build()
    }

    val Stop: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkStop",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                stroke = null
            ) {
                moveTo(7.5f, 6f)
                lineTo(16.5f, 6f)
                curveTo(17.33f, 6f, 18f, 6.67f, 18f, 7.5f)
                lineTo(18f, 16.5f)
                curveTo(18f, 17.33f, 17.33f, 18f, 16.5f, 18f)
                lineTo(7.5f, 18f)
                curveTo(6.67f, 18f, 6f, 17.33f, 6f, 16.5f)
                lineTo(6f, 7.5f)
                curveTo(6f, 6.67f, 6.67f, 6f, 7.5f, 6f)
                close()
            }
        }.build()
    }

    val Camera: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkCamera",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 8.5f)
                curveTo(4f, 7.4f, 4.9f, 6.5f, 6f, 6.5f)
                lineTo(8.2f, 6.5f)
                lineTo(9.8f, 4.5f)
                lineTo(14.2f, 4.5f)
                lineTo(15.8f, 6.5f)
                lineTo(18f, 6.5f)
                curveTo(19.1f, 6.5f, 20f, 7.4f, 20f, 8.5f)
                lineTo(20f, 17.5f)
                curveTo(20f, 18.6f, 19.1f, 19.5f, 18f, 19.5f)
                lineTo(6f, 19.5f)
                curveTo(4.9f, 19.5f, 4f, 18.6f, 4f, 17.5f)
                close()
                // Lens circle
                moveTo(15.3f, 13f)
                curveTo(15.3f, 14.82f, 13.82f, 16.3f, 12f, 16.3f)
                curveTo(10.18f, 16.3f, 8.7f, 14.82f, 8.7f, 13f)
                curveTo(8.7f, 11.18f, 10.18f, 9.7f, 12f, 9.7f)
                curveTo(13.82f, 9.7f, 15.3f, 11.18f, 15.3f, 13f)
                close()
            }
        }.build()
    }

    val Photo: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkPhoto",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 5f)
                lineTo(19f, 5f)
                curveTo(20.1f, 5f, 21f, 5.9f, 21f, 7f)
                lineTo(21f, 17f)
                curveTo(21f, 18.1f, 20.1f, 19f, 19f, 19f)
                lineTo(5f, 19f)
                curveTo(3.9f, 19f, 3f, 18.1f, 3f, 17f)
                lineTo(3f, 7f)
                curveTo(3f, 5.9f, 3.9f, 5f, 5f, 5f)
                close()
                moveTo(4f, 16.5f)
                lineTo(9f, 11.5f)
                lineTo(13f, 15.5f)
                lineTo(15.8f, 12.7f)
                lineTo(20f, 16.8f)
            }
            path(
                fill = SolidColor(Color.Black),
                stroke = null
            ) {
                moveTo(16.6f, 8.8f)
                curveTo(16.6f, 9.63f, 15.93f, 10.3f, 15.1f, 10.3f)
                curveTo(14.27f, 10.3f, 13.6f, 9.63f, 13.6f, 8.8f)
                curveTo(13.6f, 7.97f, 14.27f, 7.3f, 15.1f, 7.3f)
                curveTo(15.93f, 7.3f, 16.6f, 7.97f, 16.6f, 8.8f)
                close()
            }
        }.build()
    }

    val Search: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkSearch",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(16.8f, 10.8f)
                curveTo(16.8f, 14.11f, 14.11f, 16.8f, 10.8f, 16.8f)
                curveTo(7.49f, 16.8f, 4.8f, 14.11f, 4.8f, 10.8f)
                curveTo(4.8f, 7.49f, 7.49f, 4.8f, 10.8f, 4.8f)
                curveTo(14.11f, 4.8f, 16.8f, 7.49f, 16.8f, 10.8f)
                close()
                moveTo(15.4f, 15.4f)
                lineTo(19.6f, 19.6f)
            }
        }.build()
    }

    val Memory: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkMemory",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6.5f, 4f)
                lineTo(17.5f, 4f)
                curveTo(18.33f, 4f, 19f, 4.67f, 19f, 5.5f)
                lineTo(19f, 20f)
                lineTo(12f, 15.8f)
                lineTo(5f, 20f)
                lineTo(5f, 5.5f)
                curveTo(5f, 4.67f, 5.67f, 4f, 6.5f, 4f)
                close()
                moveTo(12f, 7.4f)
                lineTo(12.85f, 9.6f)
                lineTo(15f, 10.35f)
                lineTo(12.85f, 11.1f)
                lineTo(12f, 13.3f)
                lineTo(11.15f, 11.1f)
                lineTo(9f, 10.35f)
                lineTo(11.15f, 9.6f)
                close()
            }
        }.build()
    }

    val Wellness: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkWellness",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 19.5f)
                curveTo(12f, 19.5f, 4f, 14.5f, 4f, 9f)
                curveTo(4f, 6.5f, 6f, 4.5f, 8.4f, 4.5f)
                curveTo(9.9f, 4.5f, 11.2f, 5.3f, 12f, 6.5f)
                curveTo(12.8f, 5.3f, 14.1f, 4.5f, 15.6f, 4.5f)
                curveTo(18f, 4.5f, 20f, 6.5f, 20f, 9f)
                curveTo(20f, 14.5f, 12f, 19.5f, 12f, 19.5f)
                close()
                moveTo(7.5f, 11.5f)
                lineTo(9.8f, 11.5f)
                lineTo(11f, 9.2f)
                lineTo(12.6f, 13.6f)
                lineTo(13.8f, 11.5f)
                lineTo(16.5f, 11.5f)
            }
        }.build()
    }

    val Plus: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkPlus",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 5f)
                lineTo(12f, 19f)
                moveTo(5f, 12f)
                lineTo(19f, 12f)
            }
        }.build()
    }

    val Edit: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkEdit",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(15.2f, 5.2f)
                lineTo(18.8f, 8.8f)
                lineTo(8.8f, 18.8f)
                lineTo(4.5f, 19.5f)
                lineTo(5.2f, 15.2f)
                close()
                moveTo(13.3f, 7.1f)
                lineTo(16.9f, 10.7f)
            }
        }.build()
    }

    val Trash: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkTrash",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4.5f, 7f)
                lineTo(19.5f, 7f)
                moveTo(9f, 7f)
                lineTo(9.8f, 4.5f)
                lineTo(14.2f, 4.5f)
                lineTo(15f, 7f)
                moveTo(6.5f, 7f)
                lineTo(7.4f, 18.5f)
                curveTo(7.5f, 19.4f, 8.2f, 20f, 9f, 20f)
                lineTo(15f, 20f)
                curveTo(15.8f, 20f, 16.5f, 19.4f, 16.6f, 18.5f)
                lineTo(17.5f, 7f)
                moveTo(10.3f, 10.5f)
                lineTo(10.5f, 16.2f)
                moveTo(13.7f, 10.5f)
                lineTo(13.5f, 16.2f)
            }
        }.build()
    }

    val ChevronRight: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkChevronRight",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9f, 5.5f)
                lineTo(15.5f, 12f)
                lineTo(9f, 18.5f)
            }
        }.build()
    }

    val ArrowBack: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkArrowBack",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(19f, 12f)
                lineTo(5.5f, 12f)
                moveTo(11.5f, 6f)
                lineTo(5.5f, 12f)
                lineTo(11.5f, 18f)
            }
        }.build()
    }

    /**
     * Clean monochrome vector trace of Mark's astromech turret silhouette (`mark_glyph_icon.jpeg`)
     * with transparent EvenOdd knockouts so no opaque JPEG background box clashes with Liquid Glass.
     */
    val MarkSilhouette: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkSilhouette",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 100f,
            viewportHeight = 100f
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                pathFillType = PathFillType.EvenOdd
            ) {
                // Outer rounded trapezoid dome + vertical skirt
                moveTo(12f, 62f)
                lineTo(22.5f, 26f)
                quadTo(24.5f, 20.5f, 30.5f, 20.5f)
                lineTo(69.5f, 20.5f)
                quadTo(75.5f, 20.5f, 77.5f, 26f)
                lineTo(88f, 62f)
                lineTo(88f, 73.5f)
                quadTo(88f, 78.5f, 83f, 78.5f)
                lineTo(17f, 78.5f)
                quadTo(12f, 78.5f, 12f, 73.5f)
                close()

                // Right-side vertical antenna + shoulder pedestal
                moveTo(76f, 16.5f)
                quadTo(76f, 15.2f, 77.2f, 15.2f)
                quadTo(78.4f, 15.2f, 78.4f, 16.5f)
                lineTo(78.4f, 33.5f)
                lineTo(80.6f, 33.5f)
                lineTo(80.6f, 44f)
                lineTo(76f, 44f)
                close()

                // Full-width horizontal base cutout band
                moveTo(14.5f, 65.5f)
                lineTo(85.5f, 65.5f)
                lineTo(85.5f, 72.5f)
                lineTo(14.5f, 72.5f)
                close()

                // Left angled flank cutout
                moveTo(19f, 48.2f)
                lineTo(26f, 27.5f)
                quadTo(26.8f, 25.5f, 28.8f, 26f)
                lineTo(30f, 26.5f)
                lineTo(23.5f, 48.2f)
                close()

                // Right angled flank cutout
                moveTo(81f, 48.2f)
                lineTo(74f, 27.5f)
                quadTo(73.2f, 25.5f, 71.2f, 26f)
                lineTo(70f, 26.5f)
                lineTo(76.5f, 48.2f)
                close()

                // Centered optical housing cutout (with bottom-left notch & right latch tab)
                moveTo(39f, 29f)
                quadTo(39f, 27f, 41f, 27f)
                lineTo(59.5f, 27f)
                quadTo(61.5f, 27f, 61.5f, 29f)
                lineTo(61.5f, 31.5f)
                lineTo(63.2f, 31.5f)
                quadTo(64.2f, 31.5f, 64.2f, 32.8f)
                lineTo(64.2f, 42.5f)
                quadTo(64.2f, 43.8f, 63.2f, 43.8f)
                lineTo(61.5f, 43.8f)
                lineTo(61.5f, 44.5f)
                quadTo(61.5f, 46.5f, 59.5f, 46.5f)
                lineTo(44f, 46.5f)
                lineTo(44f, 45f)
                lineTo(40.5f, 45f)
                quadTo(39f, 45f, 39f, 43.5f)
                close()

                // Four lower front panel cutouts (outer two angled along slope, inner two vertical)
                moveTo(19f, 60.5f)
                lineTo(22f, 50.5f)
                lineTo(28.5f, 50.5f)
                lineTo(25.5f, 60.5f)
                close()

                moveTo(36.5f, 60.5f)
                lineTo(36.5f, 50.5f)
                lineTo(44f, 50.5f)
                lineTo(44f, 60.5f)
                close()

                moveTo(56f, 60.5f)
                lineTo(56f, 50.5f)
                lineTo(63.5f, 50.5f)
                lineTo(63.5f, 60.5f)
                close()

                moveTo(74.5f, 60.5f)
                lineTo(71.5f, 50.5f)
                lineTo(78f, 50.5f)
                lineTo(81f, 60.5f)
                close()
            }
            // Inner concentric lens ring + twin catchlight dots inside the optical housing
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.2f
            ) {
                moveTo(50.2f, 29.8f)
                curveTo(54.1f, 29.8f, 57.2f, 32.9f, 57.2f, 36.8f)
                curveTo(57.2f, 40.7f, 54.1f, 43.8f, 50.2f, 43.8f)
                curveTo(46.3f, 43.8f, 43.2f, 40.7f, 43.2f, 36.8f)
                curveTo(43.2f, 32.9f, 46.3f, 29.8f, 50.2f, 29.8f)
                close()
            }
            path(
                fill = SolidColor(Color.Black)
            ) {
                // Upper-left catchlight dot
                moveTo(47.8f, 32.6f)
                curveTo(49.0f, 32.6f, 49.9f, 33.5f, 49.9f, 34.7f)
                curveTo(49.9f, 35.9f, 49.0f, 36.8f, 47.8f, 36.8f)
                curveTo(46.6f, 36.8f, 45.7f, 35.9f, 45.7f, 34.7f)
                curveTo(45.7f, 33.5f, 46.6f, 32.6f, 47.8f, 32.6f)
                close()
                // Lower-right catchlight dot
                moveTo(53.4f, 38.6f)
                curveTo(54.2f, 38.6f, 54.8f, 39.2f, 54.8f, 40.0f)
                curveTo(54.8f, 40.8f, 54.2f, 41.4f, 53.4f, 41.4f)
                curveTo(52.6f, 41.4f, 52.0f, 40.8f, 52.0f, 40.0f)
                curveTo(52.0f, 39.2f, 52.6f, 38.6f, 53.4f, 38.6f)
                close()
            }
        }.build()
    }

    /**
     * Clean stroked outline version of Mark's astromech turret glyph (`mark_glyph_icon.jpeg`)
     * for buttons, inactive tabs, and idle avatars over Obsidian Dark or Warm Alabaster Light surfaces.
     */
    val MarkOutline: ImageVector by lazy {
        ImageVector.Builder(
            name = "MarkOutline",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 100f,
            viewportHeight = 100f
        ).apply {
            // Outer rounded trapezoid dome + vertical skirt
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 4.2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 62f)
                lineTo(22.5f, 26f)
                quadTo(24.5f, 20.5f, 30.5f, 20.5f)
                lineTo(69.5f, 20.5f)
                quadTo(75.5f, 20.5f, 77.5f, 26f)
                lineTo(88f, 62f)
                lineTo(88f, 73.5f)
                quadTo(88f, 78.5f, 83f, 78.5f)
                lineTo(17f, 78.5f)
                quadTo(12f, 78.5f, 12f, 73.5f)
                close()
            }
            // Right-side vertical antenna mast + shoulder pedestal
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 3.4f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(77.2f, 15.2f)
                lineTo(77.2f, 33.5f)
                moveTo(77.2f, 33.5f)
                lineTo(80.6f, 33.5f)
                lineTo(80.6f, 44f)
            }
            // Horizontal base divider stripes across lower skirt
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 3.0f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(13.5f, 65.5f)
                lineTo(86.5f, 65.5f)
                moveTo(13.5f, 72.5f)
                lineTo(86.5f, 72.5f)
            }
            // Left & right angled flank accent lines
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 3.2f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(21.5f, 47.5f)
                lineTo(27.5f, 27.5f)
                moveTo(78.5f, 47.5f)
                lineTo(72.5f, 27.5f)
            }
            // Centered optical housing outline (with bottom-left notch & right latch tab)
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 3.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(39f, 29f)
                quadTo(39f, 27f, 41f, 27f)
                lineTo(59.5f, 27f)
                quadTo(61.5f, 27f, 61.5f, 29f)
                lineTo(61.5f, 31.5f)
                lineTo(63.2f, 31.5f)
                quadTo(64.2f, 31.5f, 64.2f, 32.8f)
                lineTo(64.2f, 42.5f)
                quadTo(64.2f, 43.8f, 63.2f, 43.8f)
                lineTo(61.5f, 43.8f)
                lineTo(61.5f, 44.5f)
                quadTo(61.5f, 46.5f, 59.5f, 46.5f)
                lineTo(44f, 46.5f)
                lineTo(44f, 45f)
                lineTo(40.5f, 45f)
                quadTo(39f, 45f, 39f, 43.5f)
                close()
            }
            // Concentric circular optical lens ring
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.6f
            ) {
                moveTo(50.2f, 29.8f)
                curveTo(54.1f, 29.8f, 57.2f, 32.9f, 57.2f, 36.8f)
                curveTo(57.2f, 40.7f, 54.1f, 43.8f, 50.2f, 43.8f)
                curveTo(46.3f, 43.8f, 43.2f, 40.7f, 43.2f, 36.8f)
                curveTo(43.2f, 32.9f, 46.3f, 29.8f, 50.2f, 29.8f)
                close()
            }
            // Twin catchlight dots inside the lens
            path(
                fill = SolidColor(Color.Black)
            ) {
                moveTo(47.8f, 32.6f)
                curveTo(49.0f, 32.6f, 49.9f, 33.5f, 49.9f, 34.7f)
                curveTo(49.9f, 35.9f, 49.0f, 36.8f, 47.8f, 36.8f)
                curveTo(46.6f, 36.8f, 45.7f, 35.9f, 45.7f, 34.7f)
                curveTo(45.7f, 33.5f, 46.6f, 32.6f, 47.8f, 32.6f)
                close()
                moveTo(53.4f, 38.6f)
                curveTo(54.2f, 38.6f, 54.8f, 39.2f, 54.8f, 40.0f)
                curveTo(54.8f, 40.8f, 54.2f, 41.4f, 53.4f, 41.4f)
                curveTo(52.6f, 41.4f, 52.0f, 40.8f, 52.0f, 40.0f)
                curveTo(52.0f, 39.2f, 52.6f, 38.6f, 53.4f, 38.6f)
                close()
            }
            // Four compact front panel outlines along lower skirt
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.6f,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(19.5f, 59.5f)
                lineTo(22f, 51f)
                lineTo(28f, 51f)
                lineTo(25.5f, 59.5f)
                close()

                moveTo(36.5f, 59.5f)
                lineTo(36.5f, 51f)
                lineTo(44f, 51f)
                lineTo(44f, 59.5f)
                close()

                moveTo(56f, 59.5f)
                lineTo(56f, 51f)
                lineTo(63.5f, 51f)
                lineTo(63.5f, 59.5f)
                close()

                moveTo(74.5f, 59.5f)
                lineTo(72f, 51f)
                lineTo(78f, 51f)
                lineTo(80.5f, 59.5f)
                close()
            }
        }.build()
    }
}
