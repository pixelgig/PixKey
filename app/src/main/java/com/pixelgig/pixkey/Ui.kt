package com.pixelgig.pixkey

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.pixelgig.pixkey.utils.getActivity

val Mint = Color(0xFF00F5C4)
val Navy = Color(0xFF080B24)
val BlueAccent = Color(0xFF4DA3FF)
val PurpleAccent = Color(0xFFB388FF)
val OrangeAccent = Color(0xFFFFAB40)
val PinkAccent = Color(0xFFFF6EA9)
val TealAccent = Color(0xFF2DD4BF)
val WarnAmber = Color(0xFFFFC857)
val ErrorRed = Color(0xFFFF6B7A)
val OkGreen = Color(0xFF42E6A4)

data class PixDimens(val screenPad: Dp, val gap: Dp, val cardPad: Dp)

val LocalPixDimens = compositionLocalOf { PixDimens(16.dp, 12.dp, 16.dp) }
val LocalPixCorner = compositionLocalOf { 22.dp }
val LocalPixDark = compositionLocalOf { false }

fun accentColor(prefs: AppPrefs): Color = when (prefs.accent) {
    "blue" -> BlueAccent
    "purple" -> PurpleAccent
    "orange" -> OrangeAccent
    "custom" -> runCatching { Color(android.graphics.Color.parseColor(prefs.customAccent)) }.getOrDefault(Mint)
    else -> Mint
}

fun providerColor(provider: String, index: Int = 0): Color {
    val palette = listOf(Mint, BlueAccent, PurpleAccent, OrangeAccent, PinkAccent, TealAccent)
    if (provider.isBlank()) return palette[index % palette.size]
    val hash = sha256Hex(provider.lowercase()).take(8).toLongOrNull(16) ?: 0L
    return palette[((hash % palette.size).toInt())]
}

private data class PixThemeSpec(
    val themeMode: String,
    val accent: String,
    val customAccent: String,
    val materialYou: Boolean,
    val fontScale: Float,
    val density: String,
    val rounding: String,
)

@Composable
fun PixKeyTheme(prefs: AppPrefs, forceDark: Boolean? = null, content: @Composable () -> Unit) {
    val context = LocalContext.current
    // Read the preference revision explicitly and snapshot all theme values inside remember(revision)
    // so every appearance change recomposes live without restarting the app.
    val revision by prefs.changes.collectAsState()
    val spec = remember(revision, prefs) {
        PixThemeSpec(
            themeMode = prefs.themeMode,
            accent = prefs.accent,
            customAccent = prefs.customAccent,
            materialYou = prefs.materialYou,
            fontScale = prefs.fontScale,
            density = prefs.density,
            rounding = prefs.rounding,
        )
    }
    val systemDark = isSystemInDarkTheme()
    val darkAuto = when (spec.themeMode) {
        "light" -> false
        "dark", "amoled" -> true
        else -> systemDark
    }
    val dark = forceDark ?: darkAuto
    val accent = when (spec.accent) {
        "blue" -> BlueAccent
        "purple" -> PurpleAccent
        "orange" -> OrangeAccent
        "custom" -> runCatching { Color(android.graphics.Color.parseColor(spec.customAccent)) }.getOrDefault(Mint)
        else -> Mint
    }
    val amoled = dark && spec.themeMode == "amoled"
    val background = when {
        dark && amoled -> Color.Black
        dark -> Navy
        else -> Color(0xFFF2F6F8)
    }
    val surface = when {
        dark && amoled -> Color(0xFF0A0A0A)
        dark -> Color(0xFF131A37)
        else -> Color.White
    }
    val surfaceVariant = when {
        dark && amoled -> Color(0xFF161616)
        dark -> Color(0xFF1B2344)
        else -> Color(0xFFE6EEF2)
    }
    val onSurface = if (dark) Color(0xFFF2F5FF) else Navy
    val onSurfaceVariant = if (dark) Color(0xFFB4BEDB) else Color(0xFF4B5673)
    val primary = if (dark) accent else if (accent.luminance() > 0.6f) Color(0xFF006B58) else accent
    val onPrimary = if (dark) Navy else if (accent.luminance() > 0.6f) Color.White else Navy
    val baseScheme: ColorScheme = if (spec.materialYou && android.os.Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(context).copy(background = background, surface = surface, onSurface = onSurface, onBackground = onSurface)
        else dynamicLightColorScheme(context).copy(background = background, surface = surface)
    } else if (dark) {
        darkColorScheme(
            primary = primary, onPrimary = onPrimary,
            primaryContainer = accent.copy(alpha = 0.20f).compositeOver(surface),
            onPrimaryContainer = accent,
            secondary = BlueAccent, onSecondary = Navy,
            secondaryContainer = surfaceVariant, onSecondaryContainer = onSurface,
            tertiary = accent, onTertiary = Navy,
            background = background, onBackground = onSurface,
            surface = surface, onSurface = onSurface,
            surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
            surfaceContainerLowest = if (amoled) Color.Black else Color(0xFF06081B),
            surfaceContainerLow = background,
            surfaceContainer = surface,
            surfaceContainerHigh = surfaceVariant,
            surfaceContainerHighest = if (amoled) Color(0xFF1F1F1F) else Color(0xFF232C52),
            outline = Color(0xFF37426B), outlineVariant = Color(0xFF2A3358),
            error = ErrorRed, onError = Color(0xFF2B0008),
        )
    } else {
        lightColorScheme(
            primary = primary, onPrimary = onPrimary,
            primaryContainer = accent.copy(alpha = 0.22f).compositeOver(Color.White),
            onPrimaryContainer = Color(0xFF00382E),
            secondary = Color(0xFF2E5EA8), onSecondary = Color.White,
            secondaryContainer = surfaceVariant, onSecondaryContainer = onSurface,
            tertiary = Color(0xFF1F6D5E), onTertiary = Color.White,
            background = background, onBackground = onSurface,
            surface = surface, onSurface = onSurface,
            surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color(0xFFF6F9FB),
            surfaceContainer = Color(0xFFEEF3F6),
            surfaceContainerHigh = surfaceVariant,
            surfaceContainerHighest = Color(0xFFDAE4EA),
            outline = Color(0xFFB6C3CE), outlineVariant = Color(0xFFD8E2E9),
            error = Color(0xFFB3261E), onError = Color.White,
        )
    }
    val dimens = when (spec.density) {
        "compact" -> PixDimens(12.dp, 8.dp, 12.dp)
        "spacious" -> PixDimens(20.dp, 16.dp, 20.dp)
        else -> PixDimens(16.dp, 12.dp, 16.dp)
    }
    val corner = when (spec.rounding) {
        "small" -> 10.dp
        "medium" -> 16.dp
        else -> 22.dp
    }
    val density = LocalDensity.current
    val scaled = Density(density.density, fontScale = (density.fontScale * spec.fontScale).coerceIn(0.7f, 2.4f))
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(corner * 0.4f),
        small = RoundedCornerShape(corner * 0.6f),
        medium = RoundedCornerShape(corner * 0.8f),
        large = RoundedCornerShape(corner),
        extraLarge = RoundedCornerShape(corner * 1.2f),
    )
    // System bar icons follow the active PixKey theme in both the shell and native screens.
    val view = LocalView.current
    val activity = remember(view) { view.context.getActivity() }
    if (!view.isInEditMode && activity != null) {
        DisposableEffect(view, activity, dark) {
            val controller = WindowCompat.getInsetsController(activity.window, view)
            val previousStatus = controller.isAppearanceLightStatusBars
            val previousNav = controller.isAppearanceLightNavigationBars
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
            onDispose {
                controller.isAppearanceLightStatusBars = previousStatus
                controller.isAppearanceLightNavigationBars = previousNav
            }
        }
    }
    CompositionLocalProvider(
        LocalDensity provides scaled,
        LocalPixDimens provides dimens,
        LocalPixCorner provides corner,
        LocalPixDark provides dark,
    ) {
        MaterialExpressiveTheme(
            colorScheme = baseScheme,
            shapes = shapes,
            motionScheme = MotionScheme.standard(),
        ) {
            content()
        }
    }
}

@Composable
fun PixCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(LocalPixCorner.current)
    if (onClick != null) {
        Surface(
            modifier = modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick),
            shape = shape,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            content = { Box(Modifier.padding(LocalPixDimens.current.cardPad)) { content() } },
        )
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            content = { Box(Modifier.padding(LocalPixDimens.current.cardPad)) { content() } },
        )
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        trailing?.invoke()
    }
}

@Composable
fun Badge(text: String, color: Color = MaterialTheme.colorScheme.primary) {
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.16f),
        contentColor = color,
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun MetricBadge(label: String, value: String, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(8.dp).background(color, RoundedCornerShape(50)))
            Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun SegmentedBudgetBar(segments: List<Pair<Color, Double>>, unknownFraction: Double = 0.0, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    Canvas(modifier.fillMaxWidth().height(14.dp).semantics { contentDescription = "Segmented budget bar" }) {
        val r = CornerRadius(size.height / 2f)
        drawRoundRect(track, size = size, cornerRadius = r)
        val total = segments.sumOf { it.second } + unknownFraction
        if (total <= 0.0) return@Canvas
        var x = 0f
        val drawable = segments + (WarnAmber to unknownFraction)
        drawable.forEach { (color, value) ->
            if (value <= 0.0) return@forEach
            val w = (size.width * (value / total)).toFloat()
            if (w > 0.5f) {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x, 0f),
                    size = Size(w, size.height),
                    cornerRadius = r,
                )
            }
            x += w
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChipRow(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
fun InfoLine(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, color = valueColor, modifier = Modifier.weight(1.4f))
    }
}

@Composable
fun Dot(color: Color, size: Dp = 8.dp) {
    Box(Modifier.size(size).background(color, RoundedCornerShape(50)))
}

@Composable
fun PillButton(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier
            .background(bg, shape)
            .border(1.dp, if (selected) bg else MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1)
    }
}

@Composable
fun EmptyState(title: String, detail: String, action: (@Composable () -> Unit)? = null) {
    PixCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            action?.invoke()
        }
    }
}

fun formatTokens(value: Double?): String = if (value == null) "Unknown" else fmtNumber(value)
fun formatPercent(value: Double?): String = if (value == null) "Unknown" else "%.1f%%".format(value)
