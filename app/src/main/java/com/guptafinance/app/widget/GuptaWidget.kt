package com.guptafinance.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.guptafinance.app.appContainer
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.model.MonthEnvelope
import com.guptafinance.app.domain.time.MonthKey
import com.guptafinance.app.ui.MainActivity
import kotlinx.coroutines.flow.first

/**
 * What the widget needs, resolved before any drawing happens.
 *
 * A plain data class rather than reading the database inside the composition: Glance renders a
 * widget outside any Activity, and the less that happens inside `provideContent`, the fewer ways
 * there are for a home screen to end up showing a blank box.
 */
private data class WidgetData(
    val monthLabel: String,
    val leftPaise: Long,
    val spentPaise: Long,
    val isDeclared: Boolean,
    val isOverspent: Boolean,
    val pendingCount: Int,
)

/**
 * The home-screen widget: one number, and whether anything is waiting.
 *
 * The whole app exists because the user did not want to discover on payday how the month had gone.
 * A widget is that idea taken to its conclusion — the number sits on the home screen, so nobody has
 * to remember to open anything.
 */
class GuptaWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = load(context)
        provideContent { Content(data) }
    }

    private suspend fun load(context: Context): WidgetData {
        val container = context.appContainer
        val month = MonthKey.current()

        val period = container.planning.period(month)
        val totals = container.ledger.observeMonthTotals(month).first()
        val envelope = MonthEnvelope(
            declaredIncomePaise = period?.declaredIncomePaise ?: 0L,
            carryOverPaise = period?.openingCarryOverPaise ?: 0L,
            totals = totals,
        )

        return WidgetData(
            monthLabel = month.shortLabel(),
            leftPaise = envelope.leftPaise,
            spentPaise = envelope.totalOutPaise,
            isDeclared = envelope.isDeclared,
            isOverspent = envelope.isOverspent,
            pendingCount = container.ledger.pendingCount(),
        )
    }

    companion object {
        /**
         * Redraws every placed instance of this widget.
         *
         * Called after the daily job runs and when the app leaves the foreground, which between
         * them cover the two ways the number goes stale: time passing, and the user adding an
         * entry. The widget's own `updatePeriodMillis` is a fallback, not the mechanism — the
         * platform floors it at 30 minutes.
         */
        suspend fun refresh(context: Context) {
            // Placing no widget means there is nothing to update, which is not an error. Wrapped
            // anyway so a background job can never be brought down by the home screen.
            runCatching { GuptaWidget().updateAll(context) }
        }
    }
}

@Composable
private fun Content(data: WidgetData) {
    GlanceTheme {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(GlanceTheme.colors.widgetBackground)
                .padding(16.dp)
                // The whole widget is one tap target. A widget with several small buttons on it is
                // a widget where every tap is a gamble.
                .clickable(actionStartActivity<MainActivity>()),
            verticalAlignment = Alignment.Top,
            horizontalAlignment = Alignment.Start,
        ) {
            Text(
                text = if (data.isDeclared) {
                    "Left in ${data.monthLabel}"
                } else {
                    "Spent in ${data.monthLabel}"
                },
                style = TextStyle(
                    fontSize = 12.sp,
                    color = GlanceTheme.colors.onSurfaceVariant,
                ),
            )

            Spacer(GlanceModifier.height(2.dp))

            Text(
                // Before an income is declared there is no "left" to show, so the widget shows the
                // total spent rather than a number that would read as a huge overspend.
                text = Money.formatCompact(
                    if (data.isDeclared) data.leftPaise else data.spentPaise,
                ),
                style = TextStyle(
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (data.isDeclared && data.isOverspent) {
                        ColorProvider(Color(0xFFD32F2F))
                    } else {
                        GlanceTheme.colors.onSurface
                    },
                ),
            )

            if (data.isDeclared) {
                Spacer(GlanceModifier.height(4.dp))
                Text(
                    text = "${Money.formatCompact(data.spentPaise)} spent",
                    style = TextStyle(
                        fontSize = 12.sp,
                        color = GlanceTheme.colors.onSurfaceVariant,
                    ),
                )
            }

            if (data.pendingCount > 0) {
                Spacer(GlanceModifier.height(8.dp))
                Text(
                    text = "${data.pendingCount} to confirm",
                    style = TextStyle(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = GlanceTheme.colors.primary,
                    ),
                )
            }
        }
    }
}

/**
 * The manifest entry point for the widget.
 *
 * Glance needs a real [android.appwidget.AppWidgetProvider] to exist, because that is the only kind
 * of thing a launcher knows how to talk to. This subclass is the adapter and holds no logic.
 */
class GuptaWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget get() = GuptaWidget()
}
