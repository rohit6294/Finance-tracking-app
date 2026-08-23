package com.guptafinance.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Access to the money colours from anywhere inside the theme.
 *
 * `staticCompositionLocalOf` rather than `compositionLocalOf` because the palette changes
 * only when the whole theme changes — reading it does not need to be tracked for
 * recomposition, and every amount on every row reads it.
 *
 * The default throws instead of returning a placeholder palette. A silent fallback would
 * mean a composable used outside [GuptaFinanceTheme] renders money in some other colour
 * and nobody notices; failing loudly means it is found the first time it is run.
 */
val LocalMoneyPalette = staticCompositionLocalOf<MoneyPalette> {
    error("LocalMoneyPalette accessed outside GuptaFinanceTheme")
}

/** Shorthand for the money palette in composables: `MoneyColors.outflow`. */
val MoneyColors: MoneyPalette
    @Composable get() = LocalMoneyPalette.current

@Composable
fun GuptaFinanceTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) GuptaDarkColors else GuptaLightColors,
        typography = GuptaTypography,
    ) {
        CompositionLocalProvider(
            LocalMoneyPalette provides if (darkTheme) DarkMoneyPalette else LightMoneyPalette,
            content = content,
        )
    }
}
