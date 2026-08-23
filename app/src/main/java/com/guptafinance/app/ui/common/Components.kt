package com.guptafinance.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.guptafinance.app.domain.model.Direction
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.model.SourceKind
import com.guptafinance.app.domain.model.TxnType
import com.guptafinance.app.domain.time.Days
import com.guptafinance.app.ui.theme.AmountStyles
import com.guptafinance.app.ui.theme.MoneyColors

/**
 * The colour a given kind of movement is drawn in.
 *
 * Note that this is not simply [Direction]. An investment moves money out of the account and
 * would be red under a direction-only rule, which is exactly the wrong thing to tell someone
 * about a SIP instalment — money set aside is not money gone. It gets its own colour, and a
 * withdrawal from that investment reads as ordinary income arriving.
 */
@Composable
fun moneyColorFor(type: TxnType): Color {
    val palette = MoneyColors
    return when (type) {
        TxnType.INVESTMENT -> palette.investment
        TxnType.EXPENSE, TxnType.LENT, TxnType.REPAYMENT_OUT -> palette.outflow
        TxnType.INCOME, TxnType.BORROWED, TxnType.REPAYMENT_IN, TxnType.DIVESTMENT -> palette.inflow
        TxnType.TRANSFER -> palette.neutral
    }
}

/**
 * A rupee amount, coloured and signed.
 *
 * The sign is not decoration. Colour alone would leave the outflow/inflow distinction
 * invisible to a red-green colour-blind reader and to anyone reading a screenshot in
 * greyscale, so every amount carries a leading `-` or `+` as well.
 */
@Composable
fun MoneyText(
    paise: Long,
    type: TxnType? = null,
    modifier: Modifier = Modifier,
    style: TextStyle = AmountStyles.row,
    signed: Boolean = true,
    color: Color? = null,
) {
    val prefix = when {
        !signed || type == null -> ""
        type.direction == Direction.OUT -> "-"
        type.direction == Direction.IN -> "+"
        else -> ""
    }
    Text(
        text = prefix + Money.format(paise),
        style = style,
        color = color ?: type?.let { moneyColorFor(it) } ?: LocalContentColor.current,
        maxLines = 1,
        modifier = modifier,
    )
}

/** A round badge holding a category emoji, tinted with the category's colour. */
@Composable
fun CategoryBadge(
    emoji: String,
    colorArgb: Long?,
    modifier: Modifier = Modifier,
    size: Int = 40,
) {
    val tint = colorArgb?.let { Color(it.toInt()) } ?: MaterialTheme.colorScheme.surfaceVariant
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size.dp)
            // A 14% wash of the category colour: enough to group rows by eye without
            // competing with the amount, which is the only saturated thing on the row.
            .background(tint.copy(alpha = 0.14f), CircleShape),
    ) {
        Text(text = emoji, style = MaterialTheme.typography.titleMedium)
    }
}

/** One transaction, as it appears in every list in the app. */
@Composable
fun TxnRow(
    row: TxnRowUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showTime: Boolean = true,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        CategoryBadge(emoji = row.emoji, colorArgb = row.colorArgb)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = row.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val detail = buildList {
                if (showTime) add(Days.time(row.occurredAt))
                if (row.subtitle.isNotBlank()) add(row.subtitle)
            }.joinToString(" · ")
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            MoneyText(paise = row.amountPaise, type = row.type)
            if (row.needsCategory) {
                Text(
                    text = "no category",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (row.isMerged) {
                Text(
                    text = "merged",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(4.dp))
            trailing()
        }
    }
}

/** A day divider in a transaction list: "Today", "Yesterday", "Tue, 12 Aug". */
@Composable
fun DayHeader(epochMillis: Long, totalPaise: Long? = null, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    ) {
        Text(
            text = Days.header(epochMillis),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (totalPaise != null && totalPaise != 0L) {
            Text(
                text = Money.format(totalPaise),
                style = AmountStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A titled band above a group of settings or cards. */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
    )
}

/**
 * What a screen shows when it has nothing to show.
 *
 * Always with a reason and, where one exists, the action that would fill it — an empty list
 * with no explanation reads as a bug, and this app has several screens that are legitimately
 * empty for weeks (dues, split bills, unrecognised messages).
 */
@Composable
fun EmptyState(
    emoji: String,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: @Composable (() -> Unit)? = null,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 40.dp),
    ) {
        Text(text = emoji, style = MaterialTheme.typography.displaySmall)
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (action != null) {
            Spacer(Modifier.height(4.dp))
            action()
        }
    }
}

/** A small labelled figure, used in rows of three or four on the home and analysis screens. */
@Composable
fun StatTile(
    label: String,
    paise: Long,
    modifier: Modifier = Modifier,
    color: Color? = null,
    caption: String? = null,
    onClick: (() -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = if (onClick != null) modifier.clickable(onClick = onClick) else modifier,
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = Money.format(paise),
                style = AmountStyles.row,
                color = color ?: MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            if (caption != null) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Where a row came from: typed by hand, read off an SMS, or read off a notification. */
@Composable
fun SourceChip(source: SourceKind, modifier: Modifier = Modifier) {
    val label = when (source) {
        SourceKind.MANUAL -> "typed"
        SourceKind.SMS -> "from SMS"
        SourceKind.NOTIFICATION -> "from notification"
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = modifier,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}
