package com.badrabbit.smartwallet.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.badrabbit.smartwallet.R

/**
 * Дизайн-система Eva для Android. Источник — tokens.css и eva.css (артефакты «Eva: набор деталей»,
 * «Дизайн-система: предложения», «Eva: цвет и акцент»): гугловские приёмы, свои цвета.
 * Основной вид: тёмное стекло, один акцент #e57368. Ни один компонент не называет цвет напрямую —
 * только через этот объект. Значки — Material Symbols, эмодзи не используются.
 */
object Eva {
    // основа и поверхности (у поверхностей — прозрачность, как в токенах)
    val Bg = Color(0xFF111112)
    val Surf1 = Color(0x0EFFFFFF)     // карточки, строки списков, поля, чипы
    val Surf2 = Color(0x14FFFFFF)     // плитки в карточке, тихие кнопки
    val Surf3 = Color(0x24FFFFFF)     // выбранное, дорожка переключателя
    val SurfOver = Color(0xFF202022)  // диалоги, меню, уведомления: читаются поверх чего угодно
    val Scrim = Color(0x8C000000)
    val Outline = Color(0xFF444746)
    val Edge = Color(0x0FFFFFFF)

    val Fg = Color(0xFFE3E3E3)
    val Fg2 = Color(0xFFC4C7C5)
    val Fg3 = Color(0xFF8E918F)

    // единственный акцент
    val Pri = Color(0xFFE57368)
    val OnPri = Color(0xFF410E0B)
    val PriText = Color(0xFFEC8A80)

    // состояния; никогда не акцент
    val Ok = Color(0xFF35D39A)
    val WarnFill = Color(0xFFFBBC04)
    val OnWarnFill = Color(0xFF1F1F1F)
    val WarnC = Color(0x29FBBC04)
    val OnWarnC = Color(0xFFFFDF99)
    val LateC = Color(0x33FF963C)
    val OnLateC = Color(0xFFFFDCC2)

    val RCard = RoundedCornerShape(28.dp)
    val RTile = RoundedCornerShape(18.dp)
    val RField = RoundedCornerShape(14.dp)
    val RChip = RoundedCornerShape(8.dp)
    val RPill = RoundedCornerShape(percent = 50)
    val Gap = 16.dp
    val Pad = 24.dp

    /** Тональные пары «подложка / значок» для кружков категорий (роли c1–c7 и нейтральная). */
    val Tones: List<Pair<Color, Color>> = listOf(
        Color(0xFF333537) to Color(0xFFC4C7C5),
        Color(0xFF0842A0) to Color(0xFFD3E3FD),
        Color(0xFF4A2A7A) to Color(0xFFE9DDFF),
        Color(0xFF0F5223) to Color(0xFFC4EED0),
        Color(0xFF004A77) to Color(0xFFC2E7FF),
        Color(0xFF7A3A00) to Color(0xFFFFDCC2),
        Color(0xFF7A1F52) to Color(0xFFFFD8EC),
        Color(0xFF3D3A6B) to Color(0xFFE0E0FF),
    )

    fun tone(index: Long): Pair<Color, Color> = Tones[index.toInt().coerceIn(0, Tones.lastIndex)]
}

private fun noto(weight: Int) = Font(
    R.font.noto_sans, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val NotoSans = FontFamily(noto(400), noto(500), noto(600), noto(700))

private fun style(size: Int, line: Int, weight: Int = 400) =
    TextStyle(fontFamily = NotoSans, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight))

/** Размеры текста Eva: 12 / 13 / 14 / 16 / 17 / 30 / 36. */
object EvaType {
    val Xs = style(12, 16)
    val S = style(13, 18)
    val SMedium = style(13, 18, 500)
    val M = style(14, 20)
    val MMedium = style(14, 20, 500)
    val L = style(16, 22)
    val LMedium = style(16, 22, 500)
    val H2 = style(17, 22, 500)
    val Dialog = style(22, 28)
    val H1 = style(30, 36)
    val Fig = style(36, 40).copy(fontFeatureSettings = "tnum")
    val Num = M.copy(fontFeatureSettings = "tnum")
}

private val scheme = darkColorScheme(
    primary = Eva.Pri, onPrimary = Eva.OnPri,
    primaryContainer = Color(0xFF333537), onPrimaryContainer = Eva.Fg,
    secondary = Eva.Fg2, onSecondary = Eva.Bg,
    secondaryContainer = Color(0xFF333537), onSecondaryContainer = Eva.Fg,
    tertiary = Eva.Ok, onTertiary = Eva.Bg,
    background = Eva.Bg, onBackground = Eva.Fg,
    surface = Eva.Bg, onSurface = Eva.Fg,
    surfaceVariant = Color(0xFF282A2C), onSurfaceVariant = Eva.Fg2,
    surfaceContainerLowest = Eva.Bg, surfaceContainerLow = Eva.SurfOver, surfaceContainer = Eva.SurfOver,
    surfaceContainerHigh = Eva.SurfOver, surfaceContainerHighest = Color(0xFF282A2C),
    surfaceTint = Color.Transparent,
    outline = Eva.Outline, outlineVariant = Color(0xFF333537),
    error = Eva.OnLateC, onError = Eva.Bg, errorContainer = Color(0xFF5C3300), onErrorContainer = Eva.OnLateC,
    scrim = Eva.Scrim,
)

@Composable
fun EvaTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = scheme,
    typography = Typography().run {
        copy(
            displaySmall = EvaType.Fig, headlineMedium = EvaType.H1, headlineSmall = EvaType.Dialog,
            titleLarge = EvaType.Dialog, titleMedium = EvaType.H2, titleSmall = EvaType.MMedium,
            bodyLarge = EvaType.L, bodyMedium = EvaType.M, bodySmall = EvaType.S,
            labelLarge = EvaType.SMedium, labelMedium = EvaType.Xs, labelSmall = EvaType.Xs,
        )
    },
    shapes = Shapes(extraSmall = Eva.RChip, small = Eva.RField, medium = Eva.RTile, large = Eva.RCard, extraLarge = Eva.RCard),
) {
    CompositionLocalProvider(LocalContentColor provides Eva.Fg) {
        androidx.compose.material3.ProvideTextStyle(EvaType.M, content)
    }
}

/** --ground: тёмная основа с мягким свечением акцента из левого верхнего угла. */
fun Modifier.evaGround(): Modifier = drawBehind {
    drawRect(Eva.Bg)
    fun glow(color: Color, x: Float, y: Float, r: Float) =
        drawRect(Brush.radialGradient(listOf(color, Color.Transparent), center = Offset(size.width * x, size.height * y), radius = size.width * r))
    glow(Eva.Pri.copy(alpha = .26f), .08f, 0f, 1.4f)
    glow(Eva.Pri.copy(alpha = .10f), 1f, .4f, 1.2f)
    glow(Color(0x1A8C96FF), .4f, 1f, 1.1f)
}

/** Нажатие Eva: элемент пружинисто сжимается. */
@Composable
private fun Modifier.press(interaction: MutableInteractionSource, to: Float = .94f): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) to else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "press")
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

@Composable
fun Sym(name: String, modifier: Modifier = Modifier, size: Int = 20, tint: Color = LocalContentColor.current, description: String? = null) {
    Icon(Symbols[name], description, modifier.size(size.dp), tint)
}

enum class Btn { Quiet, Pri, Text, Accent, Line, Inherit, WarnPri }

/** Кнопка Eva (.btn): пилюля высотой 36, текст 13/500. */
@Composable
fun EvaButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: Btn = Btn.Quiet,
    icon: String? = null,
    enabled: Boolean = true,
    large: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val bg = when (kind) {
        Btn.Quiet -> Eva.Surf2
        Btn.Pri -> Eva.Pri
        Btn.WarnPri -> Eva.WarnFill
        Btn.Text, Btn.Accent, Btn.Line, Btn.Inherit -> Color.Transparent
    }
    val fg = when (kind) {
        Btn.Pri -> Eva.OnPri
        Btn.WarnPri -> Eva.OnWarnFill
        Btn.Accent -> Eva.PriText
        Btn.Inherit -> LocalContentColor.current
        else -> Eva.Fg
    }
    Row(
        modifier
            .alpha(if (enabled) 1f else .38f)
            .press(interaction)
            .height(if (large) 44.dp else 36.dp)
            .clip(Eva.RPill)
            .background(bg)
            .then(if (kind == Btn.Line) Modifier.border(1.dp, Eva.Outline, Eva.RPill) else Modifier)
            .clickable(interaction, LocalIndication.current, enabled = enabled, onClick = onClick)
            .padding(horizontal = if (large) 24.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Sym(icon, size = 16, tint = fg)
        Text(text, color = fg, style = if (large) EvaType.MMedium else EvaType.SMedium, maxLines = 1)
    }
}

/** Круглая кнопка со значком (.btn.icon). */
@Composable
fun EvaIconButton(icon: String, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, quiet: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier.press(interaction).size(36.dp).clip(CircleShape).background(if (quiet) Eva.Surf2 else Color.Transparent)
            .clickable(interaction, LocalIndication.current, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Sym(icon, description = description) }
}

/** Быстрый чип (.qchip): обводка, радиус 8; выбранный — заливка surf-3 без обводки. */
@Composable
fun EvaChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: String? = null) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .press(interaction, .95f)
            .height(34.dp)
            .clip(Eva.RChip)
            .background(if (selected) Eva.Surf3 else Color.Transparent)
            .border(1.dp, if (selected) Color.Transparent else Eva.Outline, Eva.RChip)
            .clickable(interaction, LocalIndication.current, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Sym(icon, size = 16, tint = Eva.Fg2)
        Text(text, style = EvaType.MMedium, maxLines = 1)
    }
}

/** Вкладки (.tabs): пилюля surf-1, выбранная вкладка — surf-3. */
@Composable
fun <T> EvaTabs(options: List<T>, selected: T, title: (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    Row(modifier.clip(Eva.RPill).background(Eva.Surf1).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (o in options) {
            val on = o == selected
            Box(
                Modifier.height(36.dp).clip(Eva.RPill).background(if (on) Eva.Surf3 else Color.Transparent)
                    .clickable { onSelect(o) }.padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) { Text(title(o), style = EvaType.SMedium, color = if (on) Eva.Fg else Eva.Fg2) }
        }
    }
}

/** Переключатель (.tog): дорожка 36×22, кружок 16; включён — кружок акцентный. */
@Composable
fun EvaToggle(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val x by animateDpAsState(if (checked) 17.dp else 3.dp, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow), label = "tog")
    Box(
        modifier.alpha(if (enabled) 1f else .38f).size(36.dp, 22.dp).clip(Eva.RPill).background(Eva.Surf3)
            .clickable(enabled = enabled) { onChange(!checked) },
    ) {
        Spacer(Modifier.offset(x = x, y = 3.dp).size(16.dp).clip(CircleShape).background(if (checked) Eva.Pri else Eva.Fg3))
    }
}

/** Флажок (.check): 20 px, радиус 6. */
@Composable
fun EvaCheck(checked: Boolean, label: String, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.clip(Eva.RChip).clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.size(20.dp).clip(RoundedCornerShape(6.dp)).background(if (checked) Eva.Pri else Color.Transparent)
                .border(2.dp, if (checked) Eva.Pri else Eva.Fg3, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) { if (checked) Sym("check", size = 14, tint = Eva.OnPri) }
        Text(label)
    }
}

enum class TagKind { Plain, Soon, Late }

/** Метка (.tag): пилюля, мелкий текст. */
@Composable
fun EvaTag(text: String, modifier: Modifier = Modifier, kind: TagKind = TagKind.Plain) {
    val (bg, fg) = when (kind) {
        TagKind.Plain -> Eva.Surf2 to Eva.Fg2
        TagKind.Soon -> Eva.WarnC to Eva.OnWarnC
        TagKind.Late -> Eva.LateC to Eva.OnLateC
    }
    Text(text, modifier.clip(Eva.RPill).background(bg).padding(horizontal = 11.dp, vertical = 3.dp), color = fg, style = EvaType.Xs, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

enum class Status { Ok, Warn, Off }

/** Чип состояния (.chip): значок состояния и текст. */
@Composable
fun StatusChip(text: String, status: Status, modifier: Modifier = Modifier) {
    val warn = status == Status.Warn
    Row(
        modifier.clip(Eva.RPill).background(if (warn) Eva.WarnC else Eva.Surf1).padding(start = 8.dp, end = 14.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (status) {
            Status.Ok -> Sym("check_circle", tint = Eva.Ok)
            Status.Warn -> Sym("warning", tint = Eva.WarnFill)
            Status.Off -> Sym("block", tint = Eva.Fg3)
        }
        Text(text, style = EvaType.S, color = if (warn) Eva.OnWarnC else Eva.Fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Баннер (.banner): одна срочная вещь и действия. */
@Composable
fun EvaBanner(title: String, text: String, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit) {
    CompositionLocalProvider(LocalContentColor provides Eva.OnWarnC) {
        Row(modifier.fillMaxWidth().clip(Eva.RCard).background(Eva.WarnC).padding(horizontal = 24.dp, vertical = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Sym("error", size = 24, tint = Eva.WarnFill)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = EvaType.LMedium)
                Text(text, style = EvaType.M)
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), content = actions)
            }
        }
    }
}

/** Карточка (.card): surf-1, радиус 28, поля 24. */
@Composable
fun EvaCard(modifier: Modifier = Modifier, title: String? = null, aside: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(Eva.RCard).background(Eva.Surf1).padding(Eva.Pad)) {
        if (title != null) {
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = EvaType.H2)
                if (aside != null) Text(aside, style = EvaType.Xs, color = Eva.Fg3)
            }
        }
        content()
    }
}

/** Заголовок сегментного списка (.card.list > header): название, счётчик акцентом, пометка справа. */
@Composable
fun SegHeader(title: String, modifier: Modifier = Modifier, count: String? = null, aside: String? = null) {
    Row(modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = EvaType.H2)
        if (count != null) Text(count, style = style(15, 20, 700), color = Eva.PriText)
        Spacer(Modifier.weight(1f))
        if (aside != null) Text(aside, style = EvaType.Xs, color = Eva.Fg3, maxLines = 1)
    }
}

/** Форма строки сегментного списка: внешние углы 24, внутренние 6. */
fun segShape(index: Int, count: Int): Shape {
    val top = if (index == 0) 24.dp else 6.dp
    val bottom = if (index == count - 1) 24.dp else 6.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

/** Строка сегментного списка (.rows > *): каждая строка — отдельная плитка, зазор 3. */
@Composable
fun SegRow(index: Int, count: Int, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().padding(bottom = if (index == count - 1) 0.dp else 3.dp).clip(segShape(index, count)).background(Eva.Surf1)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** Сегментный список из готовых строк. */
@Composable
fun <T> SegList(items: List<T>, modifier: Modifier = Modifier, onClick: ((T) -> Unit)? = null, row: @Composable RowScope.(T) -> Unit) {
    Column(modifier) {
        items.forEachIndexed { i, item -> SegRow(i, items.size, onClick = onClick?.let { { it(item) } }) { row(item) } }
    }
}

/** Пустое состояние (.empty) в виде единственной строки списка. */
@Composable
fun EmptyRow(text: String, modifier: Modifier = Modifier) {
    SegRow(0, 1, modifier) { Text(text, color = Eva.Fg2) }
}

/** Поле ввода (.field + .input): подпись сверху, высота 48, радиус 14, без рамки. */
@Composable
fun EvaField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    bad: Boolean = false,
    placeholder: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = EvaType.S, color = Eva.Fg2)
        BasicTextField(
            value, onValueChange,
            modifier = Modifier.fillMaxWidth(),
            textStyle = EvaType.M.copy(color = Eva.Fg),
            singleLine = singleLine,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            interactionSource = interaction,
            cursorBrush = SolidColor(Eva.PriText),
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth().heightIn(min = if (singleLine) 48.dp else 96.dp).clip(Eva.RField).background(Eva.Surf1)
                        .then(
                            when {
                                bad -> Modifier.border(2.dp, Eva.OnLateC, Eva.RField)
                                focused -> Modifier.border(2.dp, Eva.PriText, Eva.RField)
                                else -> Modifier
                            },
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
                ) {
                    if (value.isEmpty() && placeholder != null) Text(placeholder, color = Eva.Fg3)
                    inner()
                }
            },
        )
        if (hint != null) Text(hint, style = EvaType.Xs, color = if (bad) Eva.OnLateC else Eva.Fg3)
    }
}

/** Выпадающий список (.select) с тем же видом, что и поле. */
@Composable
fun <T> EvaSelect(label: String, value: T, options: List<T>, text: (T) -> String, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = EvaType.S, color = Eva.Fg2)
        Box {
            Row(
                Modifier.fillMaxWidth().height(48.dp).clip(Eva.RField).background(Eva.Surf1).clickable { open = true }.padding(start = 16.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text(value), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Sym("expand_more", tint = Eva.Fg2)
            }
            DropdownMenu(open, { open = false }, containerColor = Eva.SurfOver, shape = RoundedCornerShape(16.dp)) {
                for (o in options) DropdownMenuItem(text = { Text(text(o), style = EvaType.M) }, onClick = { onPick(o); open = false })
            }
        }
    }
}

/** Окно (.dialog): surf-over, радиус 28, заголовок 22, действия справа внизу. */
@Composable
fun EvaDialog(title: String, onDismiss: () -> Unit, actions: @Composable RowScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalContentColor provides Eva.Fg) {
            Column(
                Modifier.padding(16.dp).imePadding().widthIn(max = 480.dp).fillMaxWidth()
                    .clip(Eva.RCard).background(Eva.SurfOver).border(1.dp, Eva.Edge, Eva.RCard).padding(24.dp),
            ) {
                Text(title, style = EvaType.Dialog, modifier = Modifier.padding(bottom = 12.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
                Row(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), content = actions)
            }
        }
    }
}

/** Подтверждение действия: текст и две кнопки. */
@Composable
fun EvaConfirm(title: String, text: String, confirm: String, dismiss: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    EvaDialog(title, onDismiss, actions = {
        EvaButton(dismiss, onDismiss, kind = Btn.Text)
        EvaButton(confirm, onConfirm, kind = Btn.Pri)
    }) { Text(text, color = Eva.Fg2) }
}

/** Значок в тональном кружке — так в Eva показываются ведущие значки строк. */
@Composable
fun ToneIcon(icon: String, tone: Long, modifier: Modifier = Modifier, size: Int = 40) {
    val (bg, fg) = Eva.tone(tone)
    Box(modifier.size(size.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        Sym(icon, size = size / 2, tint = fg)
    }
}

/** Заголовок страницы (.top h1). */
@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.defaultMinSize(minHeight = 44.dp).padding(start = 4.dp, top = 8.dp), style = EvaType.H1)
}

/** Строка «ключ — значение» (.kv). */
@Composable
fun KeyValue(key: String, value: String, modifier: Modifier = Modifier, lead: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        lead?.invoke()
        Text(key, Modifier.weight(1f), style = EvaType.S, color = Eva.Fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, style = EvaType.S.copy(fontFeatureSettings = "tnum"), color = Eva.Fg2)
    }
}

/** Полоса долей (.bar): сегменты и остаток дорожки. */
@Composable
fun ShareBar(shares: List<Pair<Float, Color>>, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val used = shares.sumOf { it.first.toDouble() }.toFloat()
        for ((share, color) in shares) if (share > 0.004f) Spacer(Modifier.weight(share).height(8.dp).clip(Eva.RPill).background(color))
        if (used < 0.996f) Spacer(Modifier.weight((1f - used).coerceAtLeast(0.004f)).height(8.dp).clip(Eva.RPill).background(Eva.Surf2))
    }
}
