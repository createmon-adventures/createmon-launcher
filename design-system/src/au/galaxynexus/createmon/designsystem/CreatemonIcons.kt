/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Custom geometric stroke-based icon set tailored for the Createmon Adventures desktop launcher.
 */
object CreatemonIcons {
    private fun strokeIcon(
        name: String,
        builder: ImageVector.Builder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 20.dp,
        defaultHeight = 20.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply(builder).build()

    private val stroke = SolidColor(Color.White)

    val Home: ImageVector by lazy {
        strokeIcon("Home") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(3f, 10.5f)
                lineTo(12f, 3.5f)
                lineTo(21f, 10.5f)
                moveTo(5.5f, 9.5f)
                verticalLineTo(20f)
                horizontalLineTo(18.5f)
                verticalLineTo(9.5f)
                moveTo(9.5f, 20f)
                verticalLineTo(14f)
                horizontalLineTo(14.5f)
                verticalLineTo(20f)
            }
        }
    }

    val Play: ImageVector by lazy {
        strokeIcon("Play") {
            path(
                fill = stroke,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(6.5f, 4.8f)
                lineTo(19.5f, 12f)
                lineTo(6.5f, 19.2f)
                close()
            }
        }
    }

    val Package: ImageVector by lazy {
        strokeIcon("Package") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 2.8f)
                lineTo(20.2f, 7.4f)
                verticalLineTo(16.6f)
                lineTo(12f, 21.2f)
                lineTo(3.8f, 16.6f)
                verticalLineTo(7.4f)
                close()
                moveTo(3.8f, 7.4f)
                lineTo(12f, 12f)
                lineTo(20.2f, 7.4f)
                moveTo(12f, 12f)
                verticalLineTo(21.2f)
            }
        }
    }

    val Compass: ImageVector by lazy {
        strokeIcon("Compass") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3f)
                curveTo(16.97f, 3f, 21f, 7.03f, 21f, 12f)
                curveTo(21f, 16.97f, 16.97f, 21f, 12f, 21f)
                curveTo(7.03f, 21f, 3f, 16.97f, 3f, 12f)
                curveTo(3f, 7.03f, 7.03f, 3f, 12f, 3f)
                close()
                moveTo(15.6f, 8.4f)
                lineTo(13.8f, 13.8f)
                lineTo(8.4f, 15.6f)
                lineTo(10.2f, 10.2f)
                close()
            }
        }
    }

    val Users: ImageVector by lazy {
        strokeIcon("Users") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(9f, 11f)
                curveTo(10.93f, 11f, 12.5f, 9.43f, 12.5f, 7.5f)
                curveTo(12.5f, 5.57f, 10.93f, 4f, 9f, 4f)
                curveTo(7.07f, 4f, 5.5f, 5.57f, 5.5f, 7.5f)
                curveTo(5.5f, 9.43f, 7.07f, 11f, 9f, 11f)
                close()
                moveTo(3f, 20f)
                curveTo(3f, 16.9f, 5.6f, 14.8f, 9f, 14.8f)
                curveTo(12.4f, 14.8f, 15f, 16.9f, 15f, 20f)
                moveTo(15.5f, 5.2f)
                curveTo(17.1f, 5.6f, 18.2f, 7f, 18.2f, 8.6f)
                curveTo(18.2f, 10.2f, 17.1f, 11.5f, 15.5f, 11.9f)
                moveTo(21f, 20f)
                curveTo(21f, 17.6f, 19.4f, 15.8f, 17f, 15.2f)
            }
        }
    }

    val News: ImageVector by lazy {
        strokeIcon("News") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4f, 5f)
                horizontalLineTo(17f)
                verticalLineTo(19f)
                horizontalLineTo(5.5f)
                curveTo(4.67f, 19f, 4f, 18.33f, 4f, 17.5f)
                close()
                moveTo(17f, 9f)
                horizontalLineTo(20f)
                verticalLineTo(17.5f)
                curveTo(20f, 18.33f, 19.33f, 19f, 18.5f, 19f)
                horizontalLineTo(17f)
                moveTo(7.5f, 9f)
                horizontalLineTo(13.5f)
                moveTo(7.5f, 12.5f)
                horizontalLineTo(13.5f)
                moveTo(7.5f, 16f)
                horizontalLineTo(11f)
            }
        }
    }

    val Trophy: ImageVector by lazy {
        strokeIcon("Trophy") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(7f, 4f)
                horizontalLineTo(17f)
                verticalLineTo(10f)
                curveTo(17f, 12.76f, 14.76f, 15f, 12f, 15f)
                curveTo(9.24f, 15f, 7f, 12.76f, 7f, 10f)
                close()
                moveTo(7f, 6f)
                horizontalLineTo(4f)
                verticalLineTo(8.5f)
                curveTo(4f, 10.2f, 5.2f, 11.4f, 7f, 11.6f)
                moveTo(17f, 6f)
                horizontalLineTo(20f)
                verticalLineTo(8.5f)
                curveTo(20f, 10.2f, 18.8f, 11.4f, 17f, 11.6f)
                moveTo(12f, 15f)
                verticalLineTo(19.5f)
                moveTo(8.5f, 20f)
                horizontalLineTo(15.5f)
            }
        }
    }

    val Settings: ImageVector by lazy {
        strokeIcon("Settings") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 8.8f)
                curveTo(13.77f, 8.8f, 15.2f, 10.23f, 15.2f, 12f)
                curveTo(15.2f, 13.77f, 13.77f, 15.2f, 12f, 15.2f)
                curveTo(10.23f, 15.2f, 8.8f, 13.77f, 8.8f, 12f)
                curveTo(8.8f, 10.23f, 10.23f, 8.8f, 12f, 8.8f)
                close()
                moveTo(12f, 3f)
                verticalLineTo(5.3f)
                moveTo(12f, 18.7f)
                verticalLineTo(21f)
                moveTo(3f, 12f)
                horizontalLineTo(5.3f)
                moveTo(18.7f, 12f)
                horizontalLineTo(21f)
                moveTo(5.6f, 5.6f)
                lineTo(7.3f, 7.3f)
                moveTo(16.7f, 16.7f)
                lineTo(18.4f, 18.4f)
                moveTo(18.4f, 5.6f)
                lineTo(16.7f, 7.3f)
                moveTo(7.3f, 16.7f)
                lineTo(5.6f, 18.4f)
            }
        }
    }

    val Shield: ImageVector by lazy {
        strokeIcon("Shield") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3f)
                lineTo(19.5f, 6f)
                verticalLineTo(11.5f)
                curveTo(19.5f, 16.2f, 16.3f, 19.6f, 12f, 21f)
                curveTo(7.7f, 19.6f, 4.5f, 16.2f, 4.5f, 11.5f)
                verticalLineTo(6f)
                close()
                moveTo(9.2f, 12f)
                lineTo(11.2f, 14f)
                lineTo(15.2f, 10f)
            }
        }
    }

    val Folder: ImageVector by lazy {
        strokeIcon("Folder") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(3.5f, 6.5f)
                horizontalLineTo(9.5f)
                lineTo(11.5f, 8.8f)
                horizontalLineTo(20.5f)
                verticalLineTo(18.5f)
                horizontalLineTo(3.5f)
                close()
            }
        }
    }

    val Refresh: ImageVector by lazy {
        strokeIcon("Refresh") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(19.5f, 11.5f)
                curveTo(19.2f, 7.6f, 16f, 4.5f, 12f, 4.5f)
                curveTo(8.9f, 4.5f, 6.2f, 6.4f, 5.1f, 9.1f)
                moveTo(4.5f, 12.5f)
                curveTo(4.8f, 16.4f, 8f, 19.5f, 12f, 19.5f)
                curveTo(15.1f, 19.5f, 17.8f, 17.6f, 18.9f, 14.9f)
                moveTo(19.5f, 5.5f)
                verticalLineTo(9.5f)
                horizontalLineTo(15.5f)
                moveTo(4.5f, 18.5f)
                verticalLineTo(14.5f)
                horizontalLineTo(8.5f)
            }
        }
    }

    val Download: ImageVector by lazy {
        strokeIcon("Download") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 4f)
                verticalLineTo(15f)
                moveTo(7.5f, 11f)
                lineTo(12f, 15.5f)
                lineTo(16.5f, 11f)
                moveTo(4.5f, 19.5f)
                horizontalLineTo(19.5f)
            }
        }
    }

    val Warning: ImageVector by lazy {
        strokeIcon("Warning") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3.8f)
                lineTo(20.6f, 19.2f)
                horizontalLineTo(3.4f)
                close()
                moveTo(12f, 9.5f)
                verticalLineTo(13.8f)
                moveTo(12f, 16.7f)
                verticalLineTo(16.9f)
            }
        }
    }

    val Lock: ImageVector by lazy {
        strokeIcon("Lock") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(6f, 11f)
                horizontalLineTo(18f)
                verticalLineTo(20f)
                horizontalLineTo(6f)
                close()
                moveTo(8.5f, 11f)
                verticalLineTo(7.8f)
                curveTo(8.5f, 5.8f, 10.07f, 4.2f, 12f, 4.2f)
                curveTo(13.93f, 4.2f, 15.5f, 5.8f, 15.5f, 7.8f)
                verticalLineTo(11f)
            }
        }
    }

    val ChevronDown: ImageVector by lazy {
        strokeIcon("ChevronDown") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(6f, 9.5f)
                lineTo(12f, 15.5f)
                lineTo(18f, 9.5f)
            }
        }
    }

    val MoreHorizontal: ImageVector by lazy {
        strokeIcon("MoreHorizontal") {
            path(fill = stroke) {
                moveTo(5.5f, 12f)
                arcTo(1.5f, 1.5f, 0f, true, true, 5.499f, 11.99f)
                close()
                moveTo(12f, 12f)
                arcTo(1.5f, 1.5f, 0f, true, true, 11.999f, 11.99f)
                close()
                moveTo(18.5f, 12f)
                arcTo(1.5f, 1.5f, 0f, true, true, 18.499f, 11.99f)
                close()
            }
        }
    }

    val Check: ImageVector by lazy {
        strokeIcon("Check") {
            path(
                stroke = stroke,
                strokeLineWidth = 2.1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(5.5f, 12.5f)
                lineTo(10f, 17f)
                lineTo(18.5f, 7.5f)
            }
        }
    }

    val Close: ImageVector by lazy {
        strokeIcon("Close") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(6.5f, 6.5f)
                lineTo(17.5f, 17.5f)
                moveTo(17.5f, 6.5f)
                lineTo(6.5f, 17.5f)
            }
        }
    }

    val User: ImageVector by lazy {
        strokeIcon("User") {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 11.2f)
                curveTo(14.1f, 11.2f, 15.8f, 9.5f, 15.8f, 7.4f)
                curveTo(15.8f, 5.3f, 14.1f, 3.6f, 12f, 3.6f)
                curveTo(9.9f, 3.6f, 8.2f, 5.3f, 8.2f, 7.4f)
                curveTo(8.2f, 9.5f, 9.9f, 11.2f, 12f, 11.2f)
                close()
                moveTo(5f, 20.2f)
                curveTo(5f, 16.8f, 8.1f, 14.4f, 12f, 14.4f)
                curveTo(15.9f, 14.4f, 19f, 16.8f, 19f, 20.2f)
            }
        }
    }
}
