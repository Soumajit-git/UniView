package com.example.uniview.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Light Indigo / Slate fallback palette
val IndigoPrimaryLight = Color(0xFF3F51B5)
val IndigoOnPrimaryLight = Color(0xFFFFFFFF)
val IndigoPrimaryContainerLight = Color(0xFFDFE2FF)
val IndigoOnPrimaryContainerLight = Color(0xFF0A1B6E)

val SlateSecondaryLight = Color(0xFF535D74)
val SlateOnSecondaryLight = Color(0xFFFFFFFF)
val SlateSecondaryContainerLight = Color(0xFFD7E1FB)
val SlateOnSecondaryContainerLight = Color(0xFF101B2E)

val SlateTertiaryLight = Color(0xFF47607A)
val SlateOnTertiaryLight = Color(0xFFFFFFFF)
val SlateTertiaryContainerLight = Color(0xFFCEE5FF)
val SlateOnTertiaryContainerLight = Color(0xFF001D33)

val ErrorLight = Color(0xFFBA1A1A)
val OnErrorLight = Color(0xFFFFFFFF)
val ErrorContainerLight = Color(0xFFFFDAD6)
val OnErrorContainerLight = Color(0xFF410002)

val BackgroundLight = Color(0xFFF4F6FB)
val OnBackgroundLight = Color(0xFF161820)
val SurfaceLight = Color(0xFFF6F7FC)
val OnSurfaceLight = Color(0xFF161820)
val SurfaceVariantLight = Color(0xFFE2E4EE)
val OnSurfaceVariantLight = Color(0xFF444753)
val OutlineLight = Color(0xFF747785)
val OutlineVariantLight = Color(0xFFC3C6D4)
val SurfaceContainerLowestLight = Color(0xFFFFFFFF)
val SurfaceContainerLowLight = Color(0xFFF0F2F9)
val SurfaceContainerLight = Color(0xFFE9ECF5)
val SurfaceContainerHighLight = Color(0xFFE3E6F0)
val SurfaceContainerHighestLight = Color(0xFFDCE0EC)

// Dark Indigo / Slate fallback palette
val IndigoPrimaryDark = Color(0xFFBBC3FF)
val IndigoOnPrimaryDark = Color(0xFF172778)
val IndigoPrimaryContainerDark = Color(0xFF2B3A92)
val IndigoOnPrimaryContainerDark = Color(0xFFDFE2FF)

val SlateSecondaryDark = Color(0xFFBCC6DE)
val SlateOnSecondaryDark = Color(0xFF253044)
val SlateSecondaryContainerDark = Color(0xFF3C465C)
val SlateOnSecondaryContainerDark = Color(0xFFD7E1FB)

val SlateTertiaryDark = Color(0xFFAFC9E6)
val SlateOnTertiaryDark = Color(0xFF173249)
val SlateTertiaryContainerDark = Color(0xFF2F4961)
val SlateOnTertiaryContainerDark = Color(0xFFCEE5FF)

val ErrorDark = Color(0xFFFFB4AB)
val OnErrorDark = Color(0xFF690005)
val ErrorContainerDark = Color(0xFF93000A)
val OnErrorContainerDark = Color(0xFFFFDAD6)

val BackgroundDark = Color(0xFF0E1017)
val OnBackgroundDark = Color(0xFFE6E7F0)
val SurfaceDark = Color(0xFF101219)
val OnSurfaceDark = Color(0xFFE6E7F0)
val SurfaceVariantDark = Color(0xFF434654)
val OnSurfaceVariantDark = Color(0xFFC4C6D4)
val OutlineDark = Color(0xFF8E91A0)
val OutlineVariantDark = Color(0xFF434654)
val SurfaceContainerLowestDark = Color(0xFF0A0C11)
val SurfaceContainerLowDark = Color(0xFF171923)
val SurfaceContainerDark = Color(0xFF1C1F2B)
val SurfaceContainerHighDark = Color(0xFF262A38)
val SurfaceContainerHighestDark = Color(0xFF313545)

@Immutable
data class BadgeTone(
    val container: Color,
    val content: Color,
    val accent: Color
)

@Immutable
data class FileBadgeColors(
    val pdf: BadgeTone,
    val word: BadgeTone,
    val spreadsheet: BadgeTone,
    val presentation: BadgeTone,
    val text: BadgeTone,
    val ebook: BadgeTone
)

@Immutable
data class GlassTokens(
    val isDark: Boolean,
    val surfaceAlpha: Float,
    val elevatedAlpha: Float,
    val borderAlpha: Float,
    val ambientOrbPrimary: Color,
    val ambientOrbSecondary: Color,
    val ambientGradientTop: Color,
    val ambientGradientBottom: Color
)

val LightGlassTokens = GlassTokens(
    isDark = false,
    surfaceAlpha = 0.72f,
    elevatedAlpha = 0.82f,
    borderAlpha = 0.35f,
    ambientOrbPrimary = Color(0x406378F5),
    ambientOrbSecondary = Color(0x3858A6FF),
    ambientGradientTop = Color(0xFFEEF2FF),
    ambientGradientBottom = Color(0xFFF8FAFF)
)

val DarkGlassTokens = GlassTokens(
    isDark = true,
    surfaceAlpha = 0.58f,
    elevatedAlpha = 0.68f,
    borderAlpha = 0.35f,
    ambientOrbPrimary = Color(0x3D4C5FE0),
    ambientOrbSecondary = Color(0x333B7AC4),
    ambientGradientTop = Color(0xFF0D101B),
    ambientGradientBottom = Color(0xFF131726)
)

val LightFileBadgeColors = FileBadgeColors(
    pdf = BadgeTone(
        container = Color(0xFFFDE8E8),
        content = Color(0xFFB42318),
        accent = Color(0xFFD92D20)
    ),
    word = BadgeTone(
        container = Color(0xFFE8F0FE),
        content = Color(0xFF175CD3),
        accent = Color(0xFF1570EF)
    ),
    spreadsheet = BadgeTone(
        container = Color(0xFFE6F4EA),
        content = Color(0xFF067647),
        accent = Color(0xFF079455)
    ),
    presentation = BadgeTone(
        container = Color(0xFFFEF3C7),
        content = Color(0xFFB54708),
        accent = Color(0xFFDC6803)
    ),
    text = BadgeTone(
        container = Color(0xFFE6F4F8),
        content = Color(0xFF0E647B),
        accent = Color(0xFF0E7490)
    ),
    ebook = BadgeTone(
        container = Color(0xFFF3E8FF),
        content = Color(0xFF6B21A8),
        accent = Color(0xFF7E22CE)
    )
)

val DarkFileBadgeColors = FileBadgeColors(
    pdf = BadgeTone(
        container = Color(0xFF4C1D1B),
        content = Color(0xFFFDA29B),
        accent = Color(0xFFF97066)
    ),
    word = BadgeTone(
        container = Color(0xFF1B3258),
        content = Color(0xFF84CAFF),
        accent = Color(0xFF53B1FD)
    ),
    spreadsheet = BadgeTone(
        container = Color(0xFF163A29),
        content = Color(0xFF75E0A7),
        accent = Color(0xFF47CD89)
    ),
    presentation = BadgeTone(
        container = Color(0xFF4A2E10),
        content = Color(0xFFFEC84B),
        accent = Color(0xFFFDB022)
    ),
    text = BadgeTone(
        container = Color(0xFF153742),
        content = Color(0xFF7CD4FD),
        accent = Color(0xFF38BDF8)
    ),
    ebook = BadgeTone(
        container = Color(0xFF371C52),
        content = Color(0xFFD8B4FE),
        accent = Color(0xFFC084FC)
    )
)
