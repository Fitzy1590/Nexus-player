package com.nexus.player.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography

/** Gives the theme's face to text with no explicit style, including button labels (tv-material would use Roboto). */
@Composable
fun NexusFonts(content: @Composable () -> Unit) {
    val family: FontFamily = NexusThemeManager.tokens.ui
    fun TextStyle.face() = copy(fontFamily = family)
    val d = Typography()
    MaterialTheme(
        typography = Typography(
            d.displayLarge.face(), d.displayMedium.face(), d.displaySmall.face(),
            d.headlineLarge.face(), d.headlineMedium.face(), d.headlineSmall.face(),
            d.titleLarge.face(), d.titleMedium.face(), d.titleSmall.face(),
            d.bodyLarge.face(), d.bodyMedium.face(), d.bodySmall.face(),
            d.labelLarge.face(), d.labelMedium.face(), d.labelSmall.face(),
        ),
    ) {
        CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.face(), content = content)
    }
}
