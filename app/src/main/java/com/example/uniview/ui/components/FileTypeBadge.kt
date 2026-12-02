package com.example.uniview.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.uniview.model.BadgeCategory
import com.example.uniview.model.DocumentFormat
import com.example.uniview.ui.theme.BadgeTone
import com.example.uniview.ui.theme.LocalFileBadgeColors

@Composable
fun badgeToneFor(format: DocumentFormat?): BadgeTone {
    val palette = LocalFileBadgeColors.current
    return when (format?.category) {
        BadgeCategory.PDF, null -> palette.pdf
        BadgeCategory.WORD -> palette.word
        BadgeCategory.SPREADSHEET -> palette.spreadsheet
        BadgeCategory.PRESENTATION -> palette.presentation
        BadgeCategory.TEXT -> palette.text
        BadgeCategory.EBOOK -> palette.ebook
    }
}

@Composable
fun FileTypeBadge(
    format: DocumentFormat?,
    extensionFallback: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp
) {
    val tone = badgeToneFor(format)
    val label = format?.badgeLabel ?: extensionFallback.uppercase().ifBlank { "DOC" }
    val icon = when (format?.category) {
        BadgeCategory.PDF -> Icons.Rounded.PictureAsPdf
        BadgeCategory.WORD -> Icons.Rounded.Description
        BadgeCategory.SPREADSHEET -> Icons.Rounded.TableChart
        BadgeCategory.PRESENTATION -> Icons.Rounded.Slideshow
        BadgeCategory.TEXT -> Icons.Rounded.Code
        BadgeCategory.EBOOK -> Icons.AutoMirrored.Rounded.MenuBook
        null -> Icons.Rounded.Description
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(14.dp))
            .background(tone.container),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(2.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tone.content,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.2.sp
                ),
                color = tone.content,
                maxLines = 1
            )
        }
    }
}
