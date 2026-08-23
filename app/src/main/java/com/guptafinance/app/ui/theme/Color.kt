package com.guptafinance.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * The app's palette: a deep teal-green brand, and a separate set of colours for money.
 *
 * Two decisions are worth recording.
 *
 * **No dynamic colour.** Material You would recolour the app from the user's wallpaper,
 * which is a nice effect in a photo gallery and a liability in a ledger: this app uses
 * colour to *mean* something — red is money leaving, green is money arriving, violet is
 * money invested — and those readings have to hold against the surfaces behind them. A
 * wallpaper-derived scheme can put a red-orange primary next to the red used for spending,
 * and then the most important distinction on the screen is the one that stopped being
 * visible.
 *
 * **Money colours live outside the ColorScheme.** They are not `primary` or `error`;
 * spending is not an error, and income is not a brand accent. Keeping them in
 * [MoneyPalette] means a later change to the brand cannot silently change what a red
 * number means.
 */

// ---------------------------------------------------------------- brand tonal palette

private val Teal10 = Color(0xFF00201B)
private val Teal20 = Color(0xFF003730)
private val Teal30 = Color(0xFF005046)
private val Teal40 = Color(0xFF006A5C)
private val Teal80 = Color(0xFF7FD8C6)
private val Teal90 = Color(0xFF9FF5E2)

private val Sage10 = Color(0xFF072019)
private val Sage20 = Color(0xFF1D352F)
private val Sage30 = Color(0xFF334B44)
private val Sage40 = Color(0xFF4B635C)
private val Sage80 = Color(0xFFB2CCC3)
private val Sage90 = Color(0xFFCDE8DF)

private val Steel10 = Color(0xFF001E2C)
private val Steel20 = Color(0xFF1C3549)
private val Steel30 = Color(0xFF294A5F)
private val Steel40 = Color(0xFF416277)
private val Steel80 = Color(0xFFA9CBE3)
private val Steel90 = Color(0xFFC6E7FF)

internal val GuptaLightColors = lightColorScheme(
    primary = Teal40,
    onPrimary = Color.White,
    primaryContainer = Teal90,
    onPrimaryContainer = Teal10,
    secondary = Sage40,
    onSecondary = Color.White,
    secondaryContainer = Sage90,
    onSecondaryContainer = Sage10,
    tertiary = Steel40,
    onTertiary = Color.White,
    tertiaryContainer = Steel90,
    onTertiaryContainer = Steel10,
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFBFDFA),
    onBackground = Color(0xFF191C1B),
    surface = Color(0xFFFBFDFA),
    onSurface = Color(0xFF191C1B),
    surfaceVariant = Color(0xFFDBE5E0),
    onSurfaceVariant = Color(0xFF3F4945),
    outline = Color(0xFF6F7975),
    outlineVariant = Color(0xFFBFC9C4),
    inverseSurface = Color(0xFF2E3130),
    inverseOnSurface = Color(0xFFEFF1EE),
    inversePrimary = Teal80,
    surfaceDim = Color(0xFFD8DAD7),
    surfaceBright = Color(0xFFFBFDFA),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F5F1),
    surfaceContainer = Color(0xFFECEFEC),
    surfaceContainerHigh = Color(0xFFE7E9E6),
    surfaceContainerHighest = Color(0xFFE1E3E0),
)

internal val GuptaDarkColors = darkColorScheme(
    primary = Teal80,
    onPrimary = Teal20,
    primaryContainer = Teal30,
    onPrimaryContainer = Teal90,
    secondary = Sage80,
    onSecondary = Sage20,
    secondaryContainer = Sage30,
    onSecondaryContainer = Sage90,
    tertiary = Steel80,
    onTertiary = Steel20,
    tertiaryContainer = Steel30,
    onTertiaryContainer = Steel90,
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF191C1B),
    onBackground = Color(0xFFE1E3E0),
    surface = Color(0xFF191C1B),
    onSurface = Color(0xFFE1E3E0),
    surfaceVariant = Color(0xFF3F4945),
    onSurfaceVariant = Color(0xFFBFC9C4),
    outline = Color(0xFF899390),
    outlineVariant = Color(0xFF3F4945),
    inverseSurface = Color(0xFFE1E3E0),
    inverseOnSurface = Color(0xFF2E3130),
    inversePrimary = Teal40,
    surfaceDim = Color(0xFF111413),
    surfaceBright = Color(0xFF373A38),
    surfaceContainerLowest = Color(0xFF0C0F0E),
    surfaceContainerLow = Color(0xFF191C1B),
    surfaceContainer = Color(0xFF1D2020),
    surfaceContainerHigh = Color(0xFF282B2A),
    surfaceContainerHighest = Color(0xFF333635),
)

/**
 * Colours that carry meaning about money rather than about the brand.
 *
 * [outflow] and [inflow] are the two the user will read a hundred times a day, so they are
 * chosen to differ in lightness as well as hue — a red and a green of equal lightness are
 * the single most common way a chart becomes unreadable to someone with red-green colour
 * blindness, which is roughly one man in twelve.
 *
 * Nothing in the app relies on colour alone: every amount carries a sign or a label too.
 */
data class MoneyPalette(
    /** Money leaving: expenses, lending, repaying a debt. */
    val outflow: Color,
    /** Money arriving: income, being repaid, refunds. */
    val inflow: Color,
    /** Money set aside rather than spent. Distinct from both, because it is neither. */
    val investment: Color,
    /** Movement between the user's own accounts, which changes nothing overall. */
    val neutral: Color,
    /** Over a budget limit. Louder than [outflow], which is an ordinary event. */
    val overBudget: Color,
    /** A settled due, or a budget comfortably within its limit. */
    val settled: Color,
)

internal val LightMoneyPalette = MoneyPalette(
    outflow = Color(0xFFB3261E),
    inflow = Color(0xFF1B6B3A),
    investment = Color(0xFF5B4AB8),
    neutral = Color(0xFF5F6B66),
    overBudget = Color(0xFF8C1D18),
    settled = Color(0xFF2E7D32),
)

internal val DarkMoneyPalette = MoneyPalette(
    outflow = Color(0xFFF2B8B5),
    inflow = Color(0xFF7CD69C),
    investment = Color(0xFFC9BFFF),
    neutral = Color(0xFFA8B3AE),
    overBudget = Color(0xFFFF897D),
    settled = Color(0xFF9BE6AE),
)
