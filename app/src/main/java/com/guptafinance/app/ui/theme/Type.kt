package com.guptafinance.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Material 3's default type scale, unmodified.
 *
 * No custom font is bundled. A typeface would add roughly half a megabyte to an APK that
 * has no other assets, and the platform font already covers what this app needs — including
 * the Devanagari and rupee glyphs that a hand-picked Latin-only font would drop.
 */
internal val GuptaTypography = Typography()

/**
 * Styles for rupee amounts.
 *
 * `tnum` is the reason this exists. By default a font renders digits proportionally, so "1"
 * is narrower than "8", and a column of amounts in a list shifts sideways row by row —
 * ₹1,111 and ₹8,888 do not line up, and neither do their decimal points. `tnum` selects the
 * tabular figures already present in the platform font, giving every digit the same
 * advance width. In an app whose main screen is a vertical list of numbers, this is the
 * difference between a table and a jumble.
 *
 * The weights are heavier than the corresponding body styles because the amount is the one
 * thing on a row that gets read first.
 */
object AmountStyles {

    private const val TABULAR = "tnum"

    /** The month's headline figure. */
    val display = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 40.sp,
        lineHeight = 46.sp,
        fontFeatureSettings = TABULAR,
    )

    /** Card totals and the amount pad. */
    val headline = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        fontFeatureSettings = TABULAR,
    )

    /** The amount on a transaction row. */
    val row = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontFeatureSettings = TABULAR,
    )

    /** Secondary figures: a budget's limit, a person's older balance. */
    val caption = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = TABULAR,
    )
}
