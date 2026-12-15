package com.cdgapp.plexoh.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.cdgapp.plexoh.domain.model.ThemeAccentOption

private object PlexohBaseColors {
    val Background = Color(0xFF0D131A)
    val SurfaceCard = Color(0xFF16202A)
    val SurfaceElevated = Color(0xFF1D2A37)
    val BorderSubtle = Color(0xFF253545)
    val ElectricCyan = Color(0xFF00E5FF)
    val ElectricCyanContainer = Color(0x2600E5FF)
    val OnCyan = Color(0xFF001F26)
    val TextPrimary = Color(0xFFF1F6FA)
    val TextSecondary = Color(0xFF8FA3B8)
    val Success = Color(0xFF00E676)
    val Warning = Color(0xFFFFB300)
    val Error = Color(0xFFFF5252)
    val CyberViolet = Color(0xFFBB86FC)
    val CyberVioletContainer = Color(0x26BB86FC)
}

@Immutable
data class PlexohColorPalette(
    val background: Color = PlexohBaseColors.Background,
    val surfaceCard: Color = PlexohBaseColors.SurfaceCard,
    val surfaceElevated: Color = PlexohBaseColors.SurfaceElevated,
    val borderSubtle: Color = PlexohBaseColors.BorderSubtle,
    val accent: Color = PlexohBaseColors.ElectricCyan,
    val accentContainer: Color = PlexohBaseColors.ElectricCyanContainer,
    val onAccent: Color = PlexohBaseColors.OnCyan,
    val onError: Color = Color(0xFFFFFFFF),
    val textPrimary: Color = PlexohBaseColors.TextPrimary,
    val textSecondary: Color = PlexohBaseColors.TextSecondary,
    val success: Color = PlexohBaseColors.Success,
    val warning: Color = PlexohBaseColors.Warning,
    val error: Color = PlexohBaseColors.Error,
    val cyberViolet: Color = PlexohBaseColors.CyberViolet,
    val cyberVioletContainer: Color = PlexohBaseColors.CyberVioletContainer
)

fun plexohPalettePreview(accent: ThemeAccentOption): PlexohColorPalette = paletteForAccent(accent)

private fun paletteForAccent(accent: ThemeAccentOption): PlexohColorPalette {
    val accentColor = Color(accent.colorHex)
    val onAccent = if (accentColor.luminance() > 0.35f) Color(0xFF08141A) else Color(0xFFF8FBFF)

    return when (accent) {
        // --- Oscuro Clásico ---
        ThemeAccentOption.CYAN -> darkTintedPalette(
            bg = Color(0xFF0D131A),
            card = Color(0xFF16202A),
            elevated = Color(0xFF1D2A37),
            border = Color(0xFF253545),
            accent = accentColor,
            onAccent = onAccent
        )
        ThemeAccentOption.EMERALD -> darkTintedPalette(
            bg = Color(0xFF0B1410),
            card = Color(0xFF12211B),
            elevated = Color(0xFF192C24),
            border = Color(0xFF223C31),
            accent = accentColor,
            onAccent = onAccent
        )
        ThemeAccentOption.AMBER -> darkTintedPalette(
            bg = Color(0xFF15120B),
            card = Color(0xFF211C12),
            elevated = Color(0xFF2C2518),
            border = Color(0xFF3E3422),
            accent = accentColor,
            onAccent = onAccent
        )
        ThemeAccentOption.VIOLET -> darkTintedPalette(
            bg = Color(0xFF120E19),
            card = Color(0xFF1D1728),
            elevated = Color(0xFF261E35),
            border = Color(0xFF362B4A),
            accent = accentColor,
            onAccent = onAccent
        )
        ThemeAccentOption.ROSE -> darkTintedPalette(
            bg = Color(0xFF1A0D15),
            card = Color(0xFF261420),
            elevated = Color(0xFF331B2A),
            border = Color(0xFF45253A),
            accent = accentColor,
            onAccent = onAccent
        )
        ThemeAccentOption.LIME -> darkTintedPalette(
            bg = Color(0xFF0D1A0D),
            card = Color(0xFF182618),
            elevated = Color(0xFF223322),
            border = Color(0xFF2E452E),
            accent = accentColor,
            onAccent = onAccent
        )
        ThemeAccentOption.SUNSET -> darkTintedPalette(
            bg = Color(0xFF1A150D),
            card = Color(0xFF261E14),
            elevated = Color(0xFF33281B),
            border = Color(0xFF453625),
            accent = accentColor,
            onAccent = onAccent
        )
        ThemeAccentOption.SLATE -> darkTintedPalette(
            bg = Color(0xFF121212),
            card = Color(0xFF1E1E1E),
            elevated = Color(0xFF2A2A2A),
            border = Color(0xFF373737),
            accent = accentColor,
            onAccent = onAccent
        )
        ThemeAccentOption.ELECTRIC_VIOLET -> darkTintedPalette(
            bg = Color(0xFF120D1A),
            card = Color(0xFF1D172D),
            elevated = Color(0xFF281E3E),
            border = Color(0xFF382B55),
            accent = accentColor,
            onAccent = onAccent
        )

        // --- Variantes de Modo Oscuro Vibrante ---
        ThemeAccentOption.DARK_ICE_CYAN -> darkTintedPalette(
            bg = Color(0xFF070C12),
            card = Color(0xFF0E1824),
            elevated = Color(0xFF152436),
            border = Color(0xFF1F3852),
            accent = accentColor,
            onAccent = Color(0xFF021A20),
            secondaryViolet = Color(0xFF40C4FF)
        )
        ThemeAccentOption.DARK_VENOM_GREEN -> darkTintedPalette(
            bg = Color(0xFF070F08),
            card = Color(0xFF0F1D11),
            elevated = Color(0xFF162B19),
            border = Color(0xFF234527),
            accent = accentColor,
            onAccent = Color(0xFF031A05),
            secondaryViolet = Color(0xFF00E676)
        )
        ThemeAccentOption.DARK_EMBER_ORANGE -> darkTintedPalette(
            bg = Color(0xFF130B07),
            card = Color(0xFF20130C),
            elevated = Color(0xFF2C1B12),
            border = Color(0xFF4A2B1B),
            accent = accentColor,
            onAccent = Color(0xFF1F0C02),
            secondaryViolet = Color(0xFFFFAB40)
        )
        ThemeAccentOption.DARK_SOLAR_GOLD -> darkTintedPalette(
            bg = Color(0xFF121006),
            card = Color(0xFF1E1B0C),
            elevated = Color(0xFF2B2712),
            border = Color(0xFF473F1B),
            accent = accentColor,
            onAccent = Color(0xFF1A1500),
            secondaryViolet = Color(0xFFFFB300)
        )
        ThemeAccentOption.DARK_CRIMSON_RUBY -> darkTintedPalette(
            bg = Color(0xFF14070B),
            card = Color(0xFF220E14),
            elevated = Color(0xFF2F141D),
            border = Color(0xFF4F2030),
            accent = accentColor,
            onAccent = Color(0xFFFFF5F7),
            secondaryViolet = Color(0xFFFF6090)
        )
        ThemeAccentOption.DARK_COBALT_BLUE -> darkTintedPalette(
            bg = Color(0xFF080D18),
            card = Color(0xFF10192D),
            elevated = Color(0xFF182542),
            border = Color(0xFF273B66),
            accent = accentColor,
            onAccent = Color(0xFFF4F8FF),
            secondaryViolet = Color(0xFF00E5FF)
        )
        ThemeAccentOption.DARK_ROYAL_INDIGO -> darkTintedPalette(
            bg = Color(0xFF0C091A),
            card = Color(0xFF16112E),
            elevated = Color(0xFF201942),
            border = Color(0xFF352A6B),
            accent = accentColor,
            onAccent = Color(0xFFF6F4FF),
            secondaryViolet = Color(0xFFE040FB)
        )

        // --- Estilos Futuristas / Cyberpunk / Neón ---
        ThemeAccentOption.CYBERPUNK_NEON -> darkTintedPalette(
            bg = Color(0xFF090612),
            card = Color(0xFF140D26),
            elevated = Color(0xFF1F143B),
            border = Color(0xFF481F5C),
            accent = accentColor,
            onAccent = Color(0xFFFFF5FA),
            textPrimary = Color(0xFFF8F4FF),
            textSecondary = Color(0xFFB39DDB),
            secondaryViolet = Color(0xFF00F0FF)
        )
        ThemeAccentOption.TRON_LASER -> darkTintedPalette(
            bg = Color(0xFF04080E),
            card = Color(0xFF0A131F),
            elevated = Color(0xFF101F33),
            border = Color(0xFF194B66),
            accent = accentColor,
            onAccent = Color(0xFF001A1F),
            textPrimary = Color(0xFFECFCFF),
            textSecondary = Color(0xFF81B8CC),
            secondaryViolet = Color(0xFFFF9100)
        )
        ThemeAccentOption.MATRIX_PHOSPHOR -> darkTintedPalette(
            bg = Color(0xFF030A05),
            card = Color(0xFF07140B),
            elevated = Color(0xFF0C2112),
            border = Color(0xFF174725),
            accent = accentColor,
            onAccent = Color(0xFF001C0A),
            textPrimary = Color(0xFFE8FFF0),
            textSecondary = Color(0xFF7CCB96),
            secondaryViolet = Color(0xFF76FF03)
        )
        ThemeAccentOption.SYNTHWAVE_VAPOR -> darkTintedPalette(
            bg = Color(0xFF12071F),
            card = Color(0xFF1F0E33),
            elevated = Color(0xFF2D164A),
            border = Color(0xFF59287A),
            accent = accentColor,
            onAccent = Color(0xFF220426),
            textPrimary = Color(0xFFFFF2FF),
            textSecondary = Color(0xFFCCA3E8),
            secondaryViolet = Color(0xFF00E5FF)
        )
        ThemeAccentOption.PLASMA_ACID -> darkTintedPalette(
            bg = Color(0xFF0B0A14),
            card = Color(0xFF151326),
            elevated = Color(0xFF201D38),
            border = Color(0xFF3E3B66),
            accent = accentColor,
            onAccent = Color(0xFF151C00),
            textPrimary = Color(0xFFF6FFE8),
            textSecondary = Color(0xFFA7B398),
            secondaryViolet = Color(0xFFB388FF)
        )
        ThemeAccentOption.NEON_INFRARED -> darkTintedPalette(
            bg = Color(0xFF0D0809),
            card = Color(0xFF1A1012),
            elevated = Color(0xFF28181B),
            border = Color(0xFF54282E),
            accent = accentColor,
            onAccent = Color(0xFFFFF7F5),
            textPrimary = Color(0xFFFFF3F0),
            textSecondary = Color(0xFFC49792),
            secondaryViolet = Color(0xFFFFAB40)
        )

        // --- Modos de Alto Contraste ---
        ThemeAccentOption.HIGH_CONTRAST_OLED_CYAN -> darkTintedPalette(
            bg = Color(0xFF000000),
            card = Color(0xFF090D10),
            elevated = Color(0xFF121A21),
            border = Color(0xFF5CE1E6),
            accent = accentColor,
            onAccent = Color(0xFF000000),
            textPrimary = Color(0xFFFFFFFF),
            textSecondary = Color(0xFFD2E4EC),
            secondaryViolet = Color(0xFFFFFFFF)
        )
        ThemeAccentOption.HIGH_CONTRAST_OLED_GREEN -> darkTintedPalette(
            bg = Color(0xFF000000),
            card = Color(0xFF080E0A),
            elevated = Color(0xFF101C15),
            border = Color(0xFF4DFF9E),
            accent = accentColor,
            onAccent = Color(0xFF000000),
            textPrimary = Color(0xFFFFFFFF),
            textSecondary = Color(0xFFD1ECE0),
            secondaryViolet = Color(0xFFFFFFFF)
        )
        ThemeAccentOption.HIGH_CONTRAST_OLED_AMBER -> darkTintedPalette(
            bg = Color(0xFF000000),
            card = Color(0xFF100E06),
            elevated = Color(0xFF1C180B),
            border = Color(0xFFFFDF4D),
            accent = accentColor,
            onAccent = Color(0xFF000000),
            textPrimary = Color(0xFFFFFFFF),
            textSecondary = Color(0xFFEDE4C7),
            secondaryViolet = Color(0xFFFFFFFF)
        )
        ThemeAccentOption.HIGH_CONTRAST_LIGHT -> PlexohColorPalette(
            background = Color(0xFFF3F6FA),
            surfaceCard = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFE6ECF4),
            borderSubtle = Color(0xFF64748B),
            accent = Color(0xFF0047B8),
            accentContainer = Color(0xFF0047B8).copy(alpha = 0.14f),
            onAccent = Color(0xFFFFFFFF),
            textPrimary = Color(0xFF0B1219),
            textSecondary = Color(0xFF334155),
            success = Color(0xFF0B7A3B),
            warning = Color(0xFFB45309),
            error = Color(0xFF8F0000),
            onError = Color(0xFFFFFFFF),
            cyberViolet = Color(0xFF6D28D9),
            cyberVioletContainer = Color(0x1F6D28D9)
        )
    }
}

private fun darkTintedPalette(
    bg: Color,
    card: Color,
    elevated: Color,
    border: Color,
    accent: Color,
    onAccent: Color,
    textPrimary: Color = PlexohBaseColors.TextPrimary,
    textSecondary: Color = PlexohBaseColors.TextSecondary,
    secondaryViolet: Color = PlexohBaseColors.CyberViolet
): PlexohColorPalette = PlexohColorPalette(
    background = bg,
    surfaceCard = card,
    surfaceElevated = elevated,
    borderSubtle = border,
    accent = accent,
    accentContainer = accent.copy(alpha = 0.18f),
    onAccent = onAccent,
    textPrimary = textPrimary,
    textSecondary = textSecondary,
    cyberViolet = secondaryViolet,
    cyberVioletContainer = secondaryViolet.copy(alpha = 0.18f)
)

val LocalPlexohColors = compositionLocalOf { PlexohColorPalette() }

object PlexohColors {
    val Background: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.background
    val SurfaceCard: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.surfaceCard
    val SurfaceElevated: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.surfaceElevated
    val BorderSubtle: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.borderSubtle
    val ElectricCyan: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.accent
    val ElectricCyanContainer: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.accentContainer
    val OnCyan: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.onAccent
    val TextPrimary: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.textPrimary
    val TextSecondary: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.textSecondary
    val Success: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.success
    val Warning: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.warning
    val Error: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.error
    val CyberViolet: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.cyberViolet
    val CyberVioletContainer: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.cyberVioletContainer
}

private fun plexohTypography(palette: PlexohColorPalette): Typography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        letterSpacing = (-0.3).sp,
        color = palette.textPrimary
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        color = palette.textPrimary
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        color = palette.textPrimary
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        color = palette.textSecondary
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        color = palette.textSecondary
    )
)

@Composable
fun PlexohTheme(
    accent: ThemeAccentOption = ThemeAccentOption.CYAN,
    content: @Composable () -> Unit
) {
    val palette = paletteForAccent(accent)
    val isLight = palette.background.luminance() > 0.5f
    val dynamicScheme = if (isLight) {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = palette.accentContainer,
            onPrimaryContainer = palette.accent,
            secondary = palette.cyberViolet,
            onSecondary = palette.onAccent,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surfaceCard,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.borderSubtle,
            error = palette.error,
            onError = palette.onError
        )
    } else {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = palette.accentContainer,
            onPrimaryContainer = palette.accent,
            secondary = palette.cyberViolet,
            onSecondary = palette.onAccent,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surfaceCard,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.borderSubtle,
            error = palette.error,
            onError = palette.onError
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            runCatching {
                val window = (view.context as? Activity)?.window ?: return@runCatching
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = isLight
                insetsController.isAppearanceLightNavigationBars = isLight
            }
        }
    }

    CompositionLocalProvider(LocalPlexohColors provides palette) {
        MaterialTheme(
            colorScheme = dynamicScheme,
            typography = plexohTypography(palette),
            content = content
        )
    }
}
