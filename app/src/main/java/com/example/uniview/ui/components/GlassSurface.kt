package com.example.uniview.ui.components

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.uniview.ui.theme.LocalGlassTokens

@Composable
fun AmbientGlassBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val tokens = LocalGlassTokens.current
    val primaryTint = MaterialTheme.colorScheme.primary.copy(
        alpha = if (tokens.isDark) 0.18f else 0.12f
    )
    val tertiaryTint = MaterialTheme.colorScheme.tertiary.copy(
        alpha = if (tokens.isDark) 0.16f else 0.10f
    )

    val bgBrush = Brush.verticalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.background,
            MaterialTheme.colorScheme.surfaceContainerLowest
        )
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgBrush)
    ) {
        // Soft ambient blurred backdrop orbs (API 31+ uses Modifier.blur; older APIs use smooth radial gradient)
        val orbModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Modifier.blur(72.dp)
        } else {
            Modifier
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = (-60).dp, y = (-40).dp)
                .size(280.dp)
                .then(orbModifier)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(primaryTint, Color.Transparent)
                    ),
                    shape = CircleShape
                )
        )

        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 70.dp, y = 60.dp)
                .size(300.dp)
                .then(orbModifier)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(tertiaryTint, Color.Transparent)
                    ),
                    shape = CircleShape
                )
        )

        content()
    }
}

@Composable
fun glassContainerColor(
    elevated: Boolean = false,
    baseColor: Color = MaterialTheme.colorScheme.surfaceContainer
): Color {
    val tokens = LocalGlassTokens.current
    val alpha = if (elevated) tokens.elevatedAlpha else tokens.surfaceAlpha
    return baseColor.copy(alpha = alpha)
}

@Composable
fun glassBorderStroke(width: Dp = 1.dp): BorderStroke {
    val tokens = LocalGlassTokens.current
    return BorderStroke(
        width = width,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = tokens.borderAlpha)
    )
}

/**
 * Glassmorphic container with a translucent fill, optional API 31+ backdrop blur layer
 * underneath the crisp foreground, and a 1.dp hairline border.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp),
    elevated: Boolean = false,
    baseColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val fillColor = glassContainerColor(elevated = elevated, baseColor = baseColor)
    val border = glassBorderStroke()

    Surface(
        modifier = modifier,
        shape = shape,
        color = Color.Transparent,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = border
    ) {
        Box(modifier = Modifier.clip(shape)) {
            // Subtle backdrop blur layer on API 31+ isolated behind foreground content
            val backdropModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier.matchParentSize().blur(18.dp)
            } else {
                Modifier.matchParentSize()
            }
            Box(
                modifier = backdropModifier.background(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            fillColor,
                            fillColor.copy(alpha = (fillColor.alpha - 0.06f).coerceAtLeast(0.42f))
                        )
                    )
                )
            )
            Box(content = content)
        }
    }
}

@Composable
fun GlassTopBarContainer(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val tokens = LocalGlassTokens.current
    val fill = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = tokens.elevatedAlpha)
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = tokens.borderAlpha)

    Box(modifier = modifier.fillMaxWidth()) {
        val backdropMod = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Modifier.matchParentSize().blur(20.dp)
        } else {
            Modifier.matchParentSize()
        }
        Box(modifier = backdropMod.background(fill))
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(borderColor)
            )
        }
    }
}

@Composable
fun Modifier.glassCardModifier(
    shape: Shape = RoundedCornerShape(16.dp),
    elevated: Boolean = false
): Modifier {
    val fillColor = glassContainerColor(elevated = elevated)
    val border = glassBorderStroke()
    return this
        .clip(shape)
        .background(fillColor)
        .border(border, shape)
}
