package com.badrabbit.smartwallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Оформление по дизайн-системе Eva (tokens.css, основной вид: тёмное стекло, красный #e57368).
 * Полупрозрачные поверхности Eva здесь сведены к непрозрачным цветам поверх --bg.
 */
object Eva {
    val Bg = Color(0xFF111112)
    val Surf1 = Color(0xFF1E1E1F)   // --surf-1: карточки, строки списков
    val Surf2 = Color(0xFF242425)   // --surf-2: плитки внутри карточки, тихие кнопки
    val Surf3 = Color(0xFF323233)   // --surf-3: выбранное, дорожка переключателя
    val SurfOver = Color(0xFF202022) // --surf-over: диалоги, меню
    val Outline = Color(0xFF444746)
    val Fg = Color(0xFFE3E3E3)
    val Fg2 = Color(0xFFC4C7C5)
    val Fg3 = Color(0xFF8E918F)
    val Pri = Color(0xFFE57368)
    val OnPri = Color(0xFF410E0B)
    val PriText = Color(0xFFEC8A80)
    val Ok = Color(0xFF35D39A)
    val WarnFill = Color(0xFFFBBC04)
    val WarnC = Color(0xFF362D10)   // --warn-c поверх фона
    val OnWarnC = Color(0xFFFFDF99)
    val LateC = Color(0xFF402C1B)   // --late-c поверх фона
    val OnLateC = Color(0xFFFFDCC2)

    val RCard = RoundedCornerShape(28.dp)
    val RTile = RoundedCornerShape(18.dp)
    val RField = RoundedCornerShape(14.dp)
    val RChip = RoundedCornerShape(8.dp)
    val RPill = RoundedCornerShape(percent = 50)
}

private val scheme = darkColorScheme(
    primary = Eva.Pri,
    onPrimary = Eva.OnPri,
    primaryContainer = Color(0xFF3B2523),
    onPrimaryContainer = Eva.PriText,
    secondary = Eva.Fg2,
    onSecondary = Eva.Bg,
    secondaryContainer = Eva.Surf3,
    onSecondaryContainer = Eva.Fg,
    tertiary = Eva.Ok,
    onTertiary = Eva.Bg,
    background = Eva.Bg,
    onBackground = Eva.Fg,
    surface = Eva.Bg,
    onSurface = Eva.Fg,
    surfaceVariant = Eva.Surf2,
    onSurfaceVariant = Eva.Fg2,
    surfaceContainerLowest = Eva.Bg,
    surfaceContainerLow = Eva.Surf1,
    surfaceContainer = Eva.Surf1,
    surfaceContainerHigh = Eva.SurfOver,
    surfaceContainerHighest = Eva.Surf2,
    surfaceTint = Color.Transparent,
    outline = Eva.Outline,
    outlineVariant = Eva.Surf3,
    error = Eva.OnLateC,
    onError = Eva.Bg,
    errorContainer = Eva.LateC,
    onErrorContainer = Eva.OnLateC,
    scrim = Color(0x8C000000),
)

private val type = Typography().let { d ->
    d.copy(
        displaySmall = TextStyle(fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.Normal), // --fs-fig
        headlineMedium = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Normal), // --fs-h1
        titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium), // --fs-h2
        titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Normal),
        bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp), // --fs-l
        bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp), // --fs-m
        bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp), // --fs-s
        labelLarge = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
        labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp), // --fs-xs
        labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    )
}

@Composable
fun EvaTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = scheme,
    typography = type,
    shapes = Shapes(
        extraSmall = Eva.RChip,
        small = Eva.RField,
        medium = Eva.RTile,
        large = Eva.RCard,
        extraLarge = Eva.RCard,
    ),
    content = content,
)

/** Фон --ground: тёмная основа с мягким красным свечением из левого верхнего угла. */
fun Modifier.evaGround(): Modifier = drawBehind {
    drawRect(Eva.Bg)
    drawRect(
        Brush.radialGradient(
            listOf(Eva.Pri.copy(alpha = .26f), Color.Transparent),
            center = Offset(size.width * .08f, 0f),
            radius = size.width * 1.3f,
        ),
    )
    drawRect(
        Brush.radialGradient(
            listOf(Eva.Pri.copy(alpha = .10f), Color.Transparent),
            center = Offset(size.width, size.height * .4f),
            radius = size.width * 1.1f,
        ),
    )
    drawRect(
        Brush.radialGradient(
            listOf(Color(0x1A8C96FF), Color.Transparent),
            center = Offset(size.width * .4f, size.height),
            radius = size.width,
        ),
    )
}

/** Карточка Eva: --surf-1, радиус 28. */
@Composable
fun EvaCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    aside: String? = null,
    color: Color = Color(0x0EFFFFFF),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxWidth().clip(Eva.RCard).background(color).padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (title != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (aside != null) Text(aside, style = MaterialTheme.typography.bodySmall, color = Eva.Fg3)
            }
        }
        content()
    }
}

/** Метка Eva (tag): мелкий текст на тихой подложке. */
@Composable
fun EvaTag(text: String, modifier: Modifier = Modifier, bg: Color = Eva.Surf2, fg: Color = Eva.Fg2) {
    Text(
        text,
        modifier = modifier.clip(Eva.RChip).background(bg).padding(horizontal = 8.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelMedium,
        color = fg,
        maxLines = 1,
    )
}

/** Чип-фильтр Eva (qchip). */
@Composable
fun EvaChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier
            .clip(Eva.RPill)
            .background(if (selected) Eva.Pri else Eva.Surf2)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) Eva.OnPri else Eva.Fg2,
        maxLines = 1,
    )
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Eva.Fg3, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun Screen(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize(), content = content)
}

/** Линейные значки Eva: сетка 20, штрих 1.5, скруглённые концы, без заливки. */
object EvaIcons {
    private fun icon(vararg paths: String) = ImageVector.Builder(
        defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 20f, viewportHeight = 20f,
    ).apply {
        for (p in paths) {
            addPath(
                pathData = addPathNodes(p),
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.5f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

    private fun circle(cx: Float, cy: Float, r: Float) = "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0"

    val Home = icon("M3 9.5 10 3.5l7 6V17H3z")
    val Task = icon("M6.5 3h7a3.5 3.5 0 0 1 3.5 3.5v7a3.5 3.5 0 0 1 -3.5 3.5h-7a3.5 3.5 0 0 1 -3.5 -3.5v-7a3.5 3.5 0 0 1 3.5 -3.5z", "M6.8 10.2l2.2 2.2 4.2-4.6")
    val Chart = icon("M4 16.5V10", "M10 16.5V3.5", "M16 16.5V7")
    val Filter = icon("M3 5h14M6 10h8M8.5 15h3")
    val Settings = icon("M3 6.5h14M3 13.5h14", circle(7.5f, 6.5f, 2.1f), circle(12.5f, 13.5f, 2.1f))
    val Plus = icon("M10 4v12M4 10h12")
    val Close = icon("M5 5l10 10M15 5 5 15")
    val Left = icon("M12.5 5l-5 5 5 5")
    val Right = icon("M7.5 5l5 5-5 5")
    val Edit = icon("M4 16l.8-3.4L13.5 4l2.6 2.6-8.7 8.6zM11.8 5.7l2.6 2.6")
    val Trash = icon("M4 6h12M8 6V4h4v2M5.5 6l.8 10.5h7.4L14.5 6M8.5 9v5M11.5 9v5")
    val Check = icon("M4 10.5l4 4 8-9")
}
