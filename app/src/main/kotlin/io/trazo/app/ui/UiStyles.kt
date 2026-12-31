package io.trazo.app.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.trazo.app.data.UiStyle
import io.trazo.app.ink.PaperColors

/** Estilo visual activo; las piezas que cambian de forma según el estilo lo leen de acá. */
val LocalUiStyle = staticCompositionLocalOf { UiStyle.CLASSIC }

/** Un estilo con paleta propia es oscuro solo si es Grafito. */
val UiStyle.isDark: Boolean get() = this == UiStyle.GRAFITO

/** Radio de las tapas de los cuadernos en el inicio. */
val UiStyle.coverRadius: Dp
    get() = when (this) {
        UiStyle.CLASSIC, UiStyle.GRAFITO -> 10.dp
        UiStyle.PAPEL -> 4.dp
        UiStyle.PASTEL -> 22.dp
        UiStyle.SUIZO -> 0.dp
        UiStyle.FLOTANTE -> 16.dp
    }

/** Forma de las barras de herramientas; null deja la del diseño clásico. */
val UiStyle.barShape: Shape?
    get() = when (this) {
        UiStyle.CLASSIC -> null
        UiStyle.PAPEL -> RoundedCornerShape(14.dp)
        UiStyle.GRAFITO -> RoundedCornerShape(12.dp)
        UiStyle.PASTEL -> RoundedCornerShape(28.dp)
        UiStyle.SUIZO -> RectangleShape
        UiStyle.FLOTANTE -> RoundedCornerShape(20.dp)
    }

/** Forma de los menús desplegables. */
val UiStyle.menuShape: Shape
    get() = when (this) {
        UiStyle.SUIZO -> RectangleShape
        UiStyle.PASTEL -> RoundedCornerShape(20.dp)
        UiStyle.GRAFITO -> RoundedCornerShape(12.dp)
        else -> RoundedCornerShape(16.dp)
    }

/** Forma del botón «Nuevo cuaderno»; null deja la de Material. */
val UiStyle.fabShape: Shape?
    get() = when (this) {
        UiStyle.CLASSIC -> null
        UiStyle.PAPEL, UiStyle.FLOTANTE -> CircleShape
        UiStyle.GRAFITO -> RoundedCornerShape(10.dp)
        UiStyle.PASTEL -> RoundedCornerShape(26.dp)
        UiStyle.SUIZO -> RectangleShape
    }

/** Colores de muestra para el selector de Preferencias: fondo, superficie, acento y texto. */
val UiStyle.swatch: List<Color>
    get() = when (this) {
        UiStyle.CLASSIC -> listOf(Color(0xFFF3F1EC), Color(0xFF16171B), Color(0xFF9A7C42), Color(0xFF3D75E6))
        UiStyle.PAPEL -> listOf(Color(0xFFF6F1E7), Color(0xFFFFFDF8), Color(0xFF2B4A8B), Color(0xFF2A2620))
        UiStyle.GRAFITO -> listOf(Color(0xFF141518), Color(0xFF1B1D21), Color(0xFFC6F24E), Color(0xFFE8E9EC))
        UiStyle.PASTEL -> listOf(Color(0xFFFFF8F4), Color(0xFFFFE1D3), Color(0xFFFF7A5C), Color(0xFF6A3FB5))
        UiStyle.SUIZO -> listOf(Color(0xFFFFFFFF), Color(0xFFEFEFEC), Color(0xFFE5321B), Color(0xFF111111))
        UiStyle.FLOTANTE -> listOf(Color(0xFFE9EAF2), Color(0xFFFFFFFF), Color(0xFF5B5BF0), Color(0xFF1C1D2B))
    }

/** Hoja del estilo cuando el tono de hoja sigue al tema; null en el clásico. */
fun stylePaper(style: UiStyle): PaperColors? = when (style) {
    UiStyle.CLASSIC -> null
    UiStyle.PAPEL -> PaperColors(
        desk = 0xFFE8E1D3.toInt(), sheet = 0xFFFFFDF8.toInt(), line = 0xFFD6E0EE.toInt(),
        margin = 0xFFE8A9A0.toInt(), shadow = 0x30503C1E, dark = false,
    )
    UiStyle.GRAFITO -> PaperColors(
        desk = 0xFF0F1012.toInt(), sheet = 0xFF1B1D21.toInt(), line = 0xFF30343B.toInt(),
        margin = 0xFF4A3530.toInt(), shadow = 0x50000000, dark = true,
    )
    UiStyle.PASTEL -> PaperColors(
        desk = 0xFFF6ECE8.toInt(), sheet = 0xFFFFFFFF.toInt(), line = 0xFFF3E6EE.toInt(),
        margin = 0xFFFFD0C4.toInt(), shadow = 0x1E783C3C, dark = false,
    )
    UiStyle.SUIZO -> PaperColors(
        desk = 0xFFEFEFEC.toInt(), sheet = 0xFFFFFFFF.toInt(), line = 0xFFE6E6E3.toInt(),
        margin = 0xFFF3B8AE.toInt(), shadow = 0, dark = false, border = 0xFF111111.toInt(),
    )
    UiStyle.FLOTANTE -> PaperColors(
        desk = 0xFFE9EAF2.toInt(), sheet = 0xFFFFFFFF.toInt(), line = 0xFFDCDEEA.toInt(),
        margin = 0xFFE6C9D6.toInt(), shadow = 0x1E28285A, dark = false,
    )
}

/** Paleta de Material 3 de cada estilo; null en el clásico (que la arma desde el acento). */
fun styleColorScheme(style: UiStyle): ColorScheme? = when (style) {
    UiStyle.CLASSIC -> null
    UiStyle.PAPEL -> lightColorScheme(
        primary = Color(0xFF2B4A8B), onPrimary = Color.White,
        primaryContainer = Color(0xFFDDE4F2), onPrimaryContainer = Color(0xFF14264D),
        inversePrimary = Color(0xFFAFC2EA),
        secondary = Color(0xFF8A4A3A), onSecondary = Color.White,
        secondaryContainer = Color(0xFF2A2620), onSecondaryContainer = Color(0xFFF6F1E7),
        tertiary = Color(0xFF3F7A4A), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFDCEBD9), onTertiaryContainer = Color(0xFF173A1F),
        error = Color(0xFFB4442F), onError = Color.White,
        errorContainer = Color(0xFFF6DAD3), onErrorContainer = Color(0xFF4A1307),
        background = Color(0xFFF6F1E7), onBackground = Color(0xFF2A2620),
        surface = Color(0xFFF6F1E7), onSurface = Color(0xFF2A2620),
        surfaceVariant = Color(0xFFECE4D4), onSurfaceVariant = Color(0xFF6B6257),
        surfaceTint = Color(0xFF2B4A8B),
        inverseSurface = Color(0xFF2A2620), inverseOnSurface = Color(0xFFF6F1E7),
        outline = Color(0xFFA89C88), outlineVariant = Color(0xFFD9CFBD),
        surfaceBright = Color(0xFFFFFDF8), surfaceDim = Color(0xFFE2D9C8),
        surfaceContainerLowest = Color(0xFFFFFDF8), surfaceContainerLow = Color(0xFFFAF6EE),
        surfaceContainer = Color(0xFFF1EBDF), surfaceContainerHigh = Color(0xFFECE4D4),
        surfaceContainerHighest = Color(0xFFE6DCCB),
    )
    UiStyle.GRAFITO -> darkColorScheme(
        primary = Color(0xFFC6F24E), onPrimary = Color(0xFF141518),
        primaryContainer = Color(0xFF2A3614), onPrimaryContainer = Color(0xFFD6FF6A),
        inversePrimary = Color(0xFF4F6A0A),
        secondary = Color(0xFF7CC4FF), onSecondary = Color(0xFF0B1A26),
        secondaryContainer = Color(0xFF1F2614), onSecondaryContainer = Color(0xFFC6F24E),
        tertiary = Color(0xFFFF9B7A), onTertiary = Color(0xFF2A0F06),
        tertiaryContainer = Color(0xFF3A2219), onTertiaryContainer = Color(0xFFFFD3C4),
        error = Color(0xFFFF7A7A), onError = Color(0xFF2A0606),
        background = Color(0xFF141518), onBackground = Color(0xFFE8E9EC),
        surface = Color(0xFF141518), onSurface = Color(0xFFE8E9EC),
        surfaceVariant = Color(0xFF23262B), onSurfaceVariant = Color(0xFF8B8F98),
        surfaceTint = Color(0xFFC6F24E),
        inverseSurface = Color(0xFFE8E9EC), inverseOnSurface = Color(0xFF141518),
        outline = Color(0xFF4A4E56), outlineVariant = Color(0xFF2C2F35),
        surfaceBright = Color(0xFF2C2F35), surfaceDim = Color(0xFF0F1012),
        surfaceContainerLowest = Color(0xFF0F1012), surfaceContainerLow = Color(0xFF17181B),
        surfaceContainer = Color(0xFF1B1D21), surfaceContainerHigh = Color(0xFF1F2125),
        surfaceContainerHighest = Color(0xFF26292E),
    )
    UiStyle.PASTEL -> lightColorScheme(
        primary = Color(0xFFF2694A), onPrimary = Color.White,
        primaryContainer = Color(0xFFFFE1D3), onPrimaryContainer = Color(0xFF7A2E1A),
        inversePrimary = Color(0xFFFFB59F),
        secondary = Color(0xFF6A3FB5), onSecondary = Color.White,
        secondaryContainer = Color(0xFF3B2F3A), onSecondaryContainer = Color.White,
        tertiary = Color(0xFF2E6B40), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFDFF3E4), onTertiaryContainer = Color(0xFF12361C),
        error = Color(0xFFD4553F), onError = Color.White,
        background = Color(0xFFFFF8F4), onBackground = Color(0xFF3B2F3A),
        surface = Color(0xFFFFF8F4), onSurface = Color(0xFF3B2F3A),
        surfaceVariant = Color(0xFFF6E9EE), onSurfaceVariant = Color(0xFF8C7A86),
        surfaceTint = Color(0xFFF2694A),
        inverseSurface = Color(0xFF3B2F3A), inverseOnSurface = Color(0xFFFFF8F4),
        outline = Color(0xFFC9B3BD), outlineVariant = Color(0xFFF0E2E8),
        surfaceBright = Color.White, surfaceDim = Color(0xFFF3E4DE),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFFFAF7),
        surfaceContainer = Color(0xFFFFF1EC), surfaceContainerHigh = Color.White,
        surfaceContainerHighest = Color(0xFFF6E1DA),
    )
    UiStyle.SUIZO -> lightColorScheme(
        primary = Color(0xFF111111), onPrimary = Color.White,
        primaryContainer = Color(0xFFECECEA), onPrimaryContainer = Color(0xFF111111),
        inversePrimary = Color(0xFFDDDDDD),
        secondary = Color(0xFFE5321B), onSecondary = Color.White,
        secondaryContainer = Color(0xFF111111), onSecondaryContainer = Color.White,
        tertiary = Color(0xFFE5321B), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFFDE3DF), onTertiaryContainer = Color(0xFF7A1A0E),
        error = Color(0xFFE5321B), onError = Color.White,
        background = Color.White, onBackground = Color(0xFF111111),
        surface = Color.White, onSurface = Color(0xFF111111),
        surfaceVariant = Color(0xFFF0F0EE), onSurfaceVariant = Color(0xFF555555),
        surfaceTint = Color(0xFF111111),
        inverseSurface = Color(0xFF111111), inverseOnSurface = Color.White,
        outline = Color(0xFF111111), outlineVariant = Color(0xFFE3E3E0),
        surfaceBright = Color.White, surfaceDim = Color(0xFFE8E8E5),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAFAF9),
        surfaceContainer = Color(0xFFF5F5F3), surfaceContainerHigh = Color.White,
        surfaceContainerHighest = Color(0xFFEFEFEC),
    )
    UiStyle.FLOTANTE -> lightColorScheme(
        primary = Color(0xFF5B5BF0), onPrimary = Color.White,
        primaryContainer = Color(0xFFECEBFF), onPrimaryContainer = Color(0xFF23237A),
        inversePrimary = Color(0xFFBDBDFF),
        secondary = Color(0xFF6B6D85), onSecondary = Color.White,
        secondaryContainer = Color(0xFF1C1D2B), onSecondaryContainer = Color.White,
        tertiary = Color(0xFF22A06B), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFD7F2E5), onTertiaryContainer = Color(0xFF0B3A25),
        error = Color(0xFFD14343), onError = Color.White,
        background = Color(0xFFE9EAF2), onBackground = Color(0xFF1C1D2B),
        surface = Color(0xFFEEF0F8), onSurface = Color(0xFF1C1D2B),
        surfaceVariant = Color(0xFFE3E4EF), onSurfaceVariant = Color(0xFF6B6D85),
        surfaceTint = Color(0xFF5B5BF0),
        inverseSurface = Color(0xFF1C1D2B), inverseOnSurface = Color.White,
        outline = Color(0xFFA9ABC2), outlineVariant = Color(0xFFDCDEEA),
        surfaceBright = Color.White, surfaceDim = Color(0xFFDFE0EA),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F7FC),
        surfaceContainer = Color.White, surfaceContainerHigh = Color.White,
        surfaceContainerHighest = Color(0xFFF2F3F9),
    )
}

/** Letras de cada estilo, con las familias del sistema (la app no descarga fuentes). */
fun styleTypography(style: UiStyle): Typography {
    val base = Typography()
    return when (style) {
        UiStyle.CLASSIC -> base
        UiStyle.PAPEL -> base.withFamilies(FontFamily.Serif, FontFamily.SansSerif, FontWeight.SemiBold)
        UiStyle.GRAFITO -> base.withFamilies(FontFamily.SansSerif, FontFamily.SansSerif, FontWeight.Medium, tracking = -0.2f)
        UiStyle.PASTEL -> base.withFamilies(FontFamily.SansSerif, FontFamily.SansSerif, FontWeight.ExtraBold, bodyWeight = FontWeight.Medium)
        UiStyle.SUIZO -> base.withFamilies(FontFamily.SansSerif, FontFamily.SansSerif, FontWeight.ExtraBold, tracking = -0.6f)
        UiStyle.FLOTANTE -> base.withFamilies(FontFamily.SansSerif, FontFamily.SansSerif, FontWeight.Bold, tracking = -0.3f)
    }
}

private fun Typography.withFamilies(
    head: FontFamily,
    body: FontFamily,
    headWeight: FontWeight,
    bodyWeight: FontWeight? = null,
    tracking: Float = 0f,
): Typography {
    fun h(t: TextStyle) = t.copy(fontFamily = head, fontWeight = headWeight, letterSpacing = if (tracking != 0f) tracking.sp else t.letterSpacing)
    fun b(t: TextStyle) = t.copy(fontFamily = body, fontWeight = bodyWeight ?: t.fontWeight)
    return copy(
        displayLarge = h(displayLarge), displayMedium = h(displayMedium), displaySmall = h(displaySmall),
        headlineLarge = h(headlineLarge), headlineMedium = h(headlineMedium), headlineSmall = h(headlineSmall),
        titleLarge = h(titleLarge), titleMedium = h(titleMedium).copy(fontFamily = if (head == FontFamily.Serif) body else head),
        titleSmall = h(titleSmall).copy(fontFamily = if (head == FontFamily.Serif) body else head),
        bodyLarge = b(bodyLarge), bodyMedium = b(bodyMedium), bodySmall = b(bodySmall),
        labelLarge = b(labelLarge), labelMedium = b(labelMedium), labelSmall = b(labelSmall),
    )
}

/** Esquinas de cada estilo (tarjetas, diálogos, botones de Material). */
fun styleShapes(style: UiStyle): Shapes = when (style) {
    UiStyle.CLASSIC -> Shapes()
    UiStyle.PAPEL -> shapes(4, 8, 12, 16, 24)
    UiStyle.GRAFITO -> shapes(4, 8, 10, 14, 20)
    UiStyle.PASTEL -> shapes(10, 14, 20, 26, 32)
    UiStyle.SUIZO -> shapes(0, 0, 0, 0, 0)
    UiStyle.FLOTANTE -> shapes(8, 12, 16, 20, 28)
}

private fun shapes(xs: Int, s: Int, m: Int, l: Int, xl: Int) = Shapes(
    extraSmall = RoundedCornerShape(xs.dp), small = RoundedCornerShape(s.dp), medium = RoundedCornerShape(m.dp),
    large = RoundedCornerShape(l.dp), extraLarge = RoundedCornerShape(xl.dp),
)

/** En Pastel, la tapa y el chip de los cuadernos sin carpeta. */
val PastelNoFolder = Color(0xFFFFF1C9)
val PastelNoFolderInk = Color(0xFF7A5B10)
