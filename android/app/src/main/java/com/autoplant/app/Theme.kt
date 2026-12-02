package com.autoplant.app

// Botanical Control 設計系統（ui/stitch_smart_grow_light_controller/botanical_control_design_system.md）
// 配色、字型、圓角與共用元件

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

// ---------- 色彩 ----------
@Immutable
data class PlantColors(
    val primary: Color, val onPrimary: Color, val primaryContainer: Color, val onPrimaryContainer: Color,
    val secondaryContainer: Color, val onSecondaryContainer: Color,
    val error: Color, val errorContainer: Color, val onErrorContainer: Color,
    val surface: Color, val lowest: Color, val low: Color, val container: Color, val high: Color, val highest: Color,
    val onSurface: Color, val onSurfaceVariant: Color, val outline: Color, val outlineVariant: Color,
    val led: Color, val ledContainer: Color, val onLedContainer: Color,
    val water: Color, val waterContainer: Color, val onWaterContainer: Color,
    val termBg: Color, val termBorder: Color, val termFg: Color, val termPrimary: Color, val termError: Color,
    val dark: Boolean,
)

private val LightColors = PlantColors(
    primary = Color(0xFF00552E), onPrimary = Color.White,
    primaryContainer = Color(0xFF1F6E43), onPrimaryContainer = Color(0xFF9FEDB7),
    secondaryContainer = Color(0xFFC8E8CE), onSecondaryContainer = Color(0xFF4D6954),
    error = Color(0xFFBA1A1A), errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF93000A),
    surface = Color(0xFFF7FAF4), lowest = Color.White, low = Color(0xFFF1F5EE), container = Color(0xFFEBEFE9),
    high = Color(0xFFE6E9E3), highest = Color(0xFFE0E4DD),
    onSurface = Color(0xFF181D19), onSurfaceVariant = Color(0xFF404941),
    outline = Color(0xFF707A70), outlineVariant = Color(0xFFBFC9BF),
    led = Color(0xFFD97707), ledContainer = Color(0xFFFFEDE3), onLedContainer = Color(0xFF6E3900),
    water = Color(0xFF0369A1), waterContainer = Color(0xFFE0F2FE), onWaterContainer = Color(0xFF075985),
    termBg = Color(0xFF101411), termBorder = Color(0xFF404941), termFg = Color(0xFFE0E4DD),
    termPrimary = Color(0xFF8AD7A3), termError = Color(0xFFFFB4AB),
    dark = false,
)

private val DarkColors = PlantColors(
    primary = Color(0xFF8AD7A3), onPrimary = Color(0xFF00391D),
    primaryContainer = Color(0xFF1F6E43), onPrimaryContainer = Color(0xFF9FEDB7),
    secondaryContainer = Color(0xFF314D3A), onSecondaryContainer = Color(0xFF9EBDA4),
    error = Color(0xFFFFB4AB), errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
    surface = Color(0xFF101411), lowest = Color(0xFF181D19), low = Color(0xFF1C211D), container = Color(0xFF1C211D),
    high = Color(0xFF272B27), highest = Color(0xFF313632),
    onSurface = Color(0xFFE0E4DD), onSurfaceVariant = Color(0xFFBFC9BF),
    outline = Color(0xFF89938A), outlineVariant = Color(0xFF404941),
    led = Color(0xFFFFB77D), ledContainer = Color(0xFF4D2600), onLedContainer = Color(0xFFFFD4B5),
    water = Color(0xFF7DD3FC), waterContainer = Color(0xFF0C3550), onWaterContainer = Color(0xFFBAE6FD),
    termBg = Color(0xFF0B0F0C), termBorder = Color(0xFF404941), termFg = Color(0xFFE0E4DD),
    termPrimary = Color(0xFF8AD7A3), termError = Color(0xFFFFB4AB),
    dark = true,
)

val LocalPlantColors = staticCompositionLocalOf { LightColors }
val Pc: PlantColors @Composable get() = LocalPlantColors.current

// ---------- 字型 ----------
@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, w: Int) =
    Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

val Hubot = FontFamily(variable(R.font.hubot_sans, 600), variable(R.font.hubot_sans, 700))
val Commissioner = FontFamily(
    variable(R.font.commissioner, 400), variable(R.font.commissioner, 500), variable(R.font.commissioner, 600),
)
val Mono = FontFamily(Font(R.font.fragment_mono))

/** 文字樣式（對應設計稿 typography tokens） */
object T {
    val displayMobile = TextStyle(fontFamily = Mono, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.25).sp)
    val headlineMd = TextStyle(fontFamily = Hubot, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.1).sp)
    val headerTitle = TextStyle(fontFamily = Hubot, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp)
    val titleMd = TextStyle(fontFamily = Commissioner, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp)
    val bodyMd = TextStyle(fontFamily = Commissioner, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp)
    val labelLg = TextStyle(fontFamily = Commissioner, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp, letterSpacing = 0.1.sp)
    val labelSm = TextStyle(fontFamily = Commissioner, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.2.sp)
    val monoLg = TextStyle(fontFamily = Mono, fontSize = 24.sp, lineHeight = 28.sp, letterSpacing = (-0.3).sp)
    val monoMd = TextStyle(fontFamily = Mono, fontSize = 15.sp, lineHeight = 20.sp)
    val monoSm = TextStyle(fontFamily = Mono, fontSize = 12.sp, lineHeight = 16.sp)
}

val R8 = RoundedCornerShape(8.dp)
val R12 = RoundedCornerShape(12.dp)

@Composable
fun PlantTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val c = if (dark) DarkColors else LightColors
    // Material 元件（對話框、時間選擇器）也套同一組色彩
    val scheme = if (dark) darkColorScheme(
        primary = c.primary, onPrimary = c.onPrimary, primaryContainer = c.primaryContainer,
        onPrimaryContainer = c.onPrimaryContainer, secondaryContainer = c.secondaryContainer,
        onSecondaryContainer = c.onSecondaryContainer, background = c.surface, surface = c.surface,
        surfaceContainer = c.container, surfaceContainerHigh = c.high, surfaceContainerHighest = c.highest,
        surfaceContainerLow = c.low, surfaceContainerLowest = c.lowest, onSurface = c.onSurface,
        onSurfaceVariant = c.onSurfaceVariant, outline = c.outline, outlineVariant = c.outlineVariant,
        error = c.error, errorContainer = c.errorContainer, onErrorContainer = c.onErrorContainer,
    ) else lightColorScheme(
        primary = c.primary, onPrimary = c.onPrimary, primaryContainer = c.primaryContainer,
        onPrimaryContainer = c.onPrimaryContainer, secondaryContainer = c.secondaryContainer,
        onSecondaryContainer = c.onSecondaryContainer, background = c.surface, surface = c.surface,
        surfaceContainer = c.container, surfaceContainerHigh = c.high, surfaceContainerHighest = c.highest,
        surfaceContainerLow = c.low, surfaceContainerLowest = c.lowest, onSurface = c.onSurface,
        onSurfaceVariant = c.onSurfaceVariant, outline = c.outline, outlineVariant = c.outlineVariant,
        error = c.error, errorContainer = c.errorContainer, onErrorContainer = c.onErrorContainer,
    )
    CompositionLocalProvider(LocalPlantColors provides c) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

// ---------- 共用元件 ----------
@Composable
fun Ms(@DrawableRes icon: Int, tint: Color, size: Dp = 24.dp, modifier: Modifier = Modifier) =
    Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = modifier.size(size))

/** 卡片：白底、1px 外框、12px 圓角、極淡陰影 */
@Composable
fun PCard(
    modifier: Modifier = Modifier,
    border: Color? = null,
    onClick: (() -> Unit)? = null,
    padding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .shadow(1.dp, R12, ambientColor = Pc.outlineVariant, spotColor = Pc.outlineVariant)
            .clip(R12)
            .background(Pc.lowest)
            .border(1.dp, border ?: Pc.outlineVariant, R12)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** 36dp 圖示方塊 */
@Composable
fun IconTile(@DrawableRes icon: Int, bg: Color, fg: Color, size: Dp = 36.dp) {
    Box(Modifier.size(size).clip(R8).background(bg), contentAlignment = Alignment.Center) {
        Ms(icon, fg, size = (size.value * 0.62f).dp)
    }
}

/** 卡片標題列：圖示＋標題＋副標，右邊放其他東西 */
@Composable
fun CardHeader(
    @DrawableRes icon: Int, tileBg: Color, tileFg: Color, title: String, subtitle: String?,
    subtitleMono: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconTile(icon, tileBg, tileFg)
        Column(Modifier.weight(1f)) {
            Text(title, style = T.titleMd, color = Pc.onSurface)
            if (subtitle != null) Text(subtitle, style = if (subtitleMono) T.monoSm else T.bodyMd, color = Pc.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), content = trailing)
    }
}

/** 開關：44×24，開＝primary 底白點，關＝surface-container-highest */
@Composable
fun PToggle(checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true, label: String = "") {
    val track by animateColorAsState(if (checked) Pc.primary else Pc.highest, tween(180), label = "track")
    val x by animateDpAsState(if (checked) 20.dp else 0.dp, tween(180), label = "thumb")
    Box(
        Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .size(44.dp, 24.dp)
            .clip(CircleShape)
            .background(track)
            .clickable(enabled = enabled, role = Role.Switch, onClickLabel = label) { onChange(!checked) }
            .semantics { contentDescription = label }
            .padding(2.dp),
    ) {
        Box(
            Modifier.offset(x = x).size(20.dp).shadow(1.dp, CircleShape)
                .background(if (checked) Pc.onPrimary else Pc.lowest, CircleShape),
        )
    }
}

/** 加減按鈕 */
@Composable
fun StepButton(@DrawableRes icon: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .size(36.dp)
            .clip(R8)
            .background(Pc.low)
            .border(1.dp, Pc.outlineVariant, R8)
            .clickable(enabled = enabled, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Ms(icon, Pc.onSurface, 20.dp) }
}

/** 滑桿：8dp 圓角軌道、圓形把手，accent 色 */
@Composable
fun PSlider(
    value: Float,
    onChange: (Float) -> Unit,
    onFinish: () -> Unit,
    accent: Color,
    enabled: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..100f,
    step: Float = 1f,
) {
    val change by rememberUpdatedState(onChange)
    val finish by rememberUpdatedState(onFinish)
    val span = range.endInclusive - range.start
    val frac = ((value - range.start) / span).coerceIn(0f, 1f)
    val track = Pc.high
    val thumbBorder = Pc.lowest
    fun snap(f: Float) = (range.start + (f.coerceIn(0f, 1f) * span / step).roundToInt() * step).coerceIn(range)

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(value, range, ((span / step).toInt() - 1).coerceAtLeast(0))
                if (enabled) setProgress { v -> change(snap((v - range.start) / span)); finish(); true }
            }
            .then(
                if (!enabled) Modifier else Modifier
                    .pointerInput(range, step) {
                        detectTapGestures { o -> change(snap(o.x / size.width)); finish() }
                    }
                    .pointerInput(range, step) {
                        detectHorizontalDragGestures(
                            onDragStart = { o -> change(snap(o.x / size.width)) },
                            onDragEnd = { finish() },
                            onDragCancel = { finish() },
                        ) { ch, _ -> change(snap(ch.position.x / size.width)) }
                    },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        val w = maxWidth
        Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(track))
        Box(Modifier.width(w * frac).height(8.dp).clip(CircleShape).background(accent))
        Box(
            Modifier.offset(x = (w - 20.dp) * frac).size(20.dp)
                .shadow(1.dp, CircleShape).background(accent, CircleShape).border(2.dp, thumbBorder, CircleShape),
        )
    }
}

/** 拖動時顯示本地值，放開才送出；送出後保留 2 秒等板子回報 */
class PendingValue {
    var drag by androidx.compose.runtime.mutableStateOf<Float?>(null)
    var sent by androidx.compose.runtime.mutableStateOf<Int?>(null)
    var sentAt = 0L
    fun shown(remote: Int): Float {
        val s = sent.takeIf { System.currentTimeMillis() - sentAt < 2000 }
        return drag ?: (s ?: remote).toFloat()
    }
    fun commit(v: Int) { sent = v; sentAt = System.currentTimeMillis(); drag = null }
}

/** 小按鈕（預設值） */
@Composable
fun ChipButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, mono: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(R8)
            .background(Pc.low)
            .border(1.dp, Pc.outlineVariant, R8)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = if (mono) T.monoSm else T.labelSm, color = Pc.onSurfaceVariant) }
}

/** 膠囊標籤 */
@Composable
fun Pill(text: String, bg: Color, fg: Color, @DrawableRes icon: Int? = null, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.clip(CircleShape).background(bg)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Ms(icon, fg, 16.dp)
        Text(text, style = T.labelSm, color = fg)
    }
}

/** 主要按鈕（primary 底） */
@Composable
fun PrimaryButton(
    text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, enabled: Boolean = true,
    bg: Color = Pc.primary, fg: Color = Pc.onPrimary, small: Boolean = false, onClick: () -> Unit,
) {
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(R8)
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(if (small) PaddingValues(12.dp, 6.dp) else PaddingValues(16.dp, 12.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Ms(icon, fg, if (small) 18.dp else 20.dp)
        Text(text, style = if (small) T.labelSm else T.labelLg, color = fg)
    }
}

/** 次要按鈕（外框） */
@Composable
fun OutlineButton(
    text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, enabled: Boolean = true,
    fg: Color = Pc.onSurface, small: Boolean = false, onClick: () -> Unit,
) {
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(R8)
            .background(Pc.lowest)
            .border(1.dp, Pc.outlineVariant, R8)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(if (small) PaddingValues(12.dp, 6.dp) else PaddingValues(16.dp, 12.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Ms(icon, fg, if (small) 18.dp else 20.dp)
        Text(text, style = if (small) T.labelSm else T.labelLg, color = fg)
    }
}

/** 文字輸入框 */
@Composable
fun PTextField(
    value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, mono: Boolean = false,
    placeholder: String = "", number: Boolean = false, imeAction: ImeAction = ImeAction.Done, onIme: () -> Unit = {},
) {
    val style = (if (mono) T.monoMd else T.bodyMd).copy(color = Pc.onSurface)
    BasicTextField(
        value = value, onValueChange = onChange, singleLine = true, textStyle = style,
        cursorBrush = SolidColor(Pc.primary),
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text, imeAction = imeAction),
        keyboardActions = KeyboardActions(onAny = { onIme() }),
        modifier = modifier,
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().clip(R8).background(Pc.low).border(1.dp, Pc.outlineVariant, R8)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (value.isEmpty()) Text(placeholder, style = style.copy(color = Pc.onSurfaceVariant))
                inner()
            }
        },
    )
}

/** 提示橫幅 */
@Composable
fun Banner(text: String, bg: Color, fg: Color, @DrawableRes icon: Int, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().clip(R8).background(bg).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Ms(icon, fg, 20.dp)
        Text(text, style = T.labelSm, color = fg, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

/** 灰底小數值格（排程卡片用） */
@Composable
fun ValueTile(label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(R8).background(Pc.low).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = T.labelSm, color = Pc.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = T.monoMd, color = Pc.onSurface)
    }
}

@Composable
fun SectionTitle(title: String, subtitle: String? = null, trailing: @Composable () -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = T.headlineMd, color = Pc.onSurface)
            if (subtitle != null) Text(subtitle, style = T.bodyMd, color = Pc.onSurfaceVariant)
        }
        trailing()
    }
}

// ---------- 格式 ----------
val DOW_ORDER = listOf(1, 2, 3, 4, 5, 6, 0)               // 畫面上從週一排到週日
val DOW_NAME = listOf("日", "一", "二", "三", "四", "五", "六")

fun hhmm(min: Int) = "%02d:%02d".format(min / 60 % 24, min % 60)

fun daysText(days: Int) = when (days) {
    0x7F -> "每日"
    0b0111110 -> "平日"
    0b1000001 -> "週末"
    else -> DOW_ORDER.filter { days shr it and 1 == 1 }.joinToString(" ") { DOW_NAME[it] }
}
