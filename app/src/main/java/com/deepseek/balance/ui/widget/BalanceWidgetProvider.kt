package com.deepseek.balance.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.deepseek.balance.MainActivity
import com.deepseek.balance.R
import com.deepseek.balance.data.worker.WidgetRefreshWorker
import java.util.concurrent.TimeUnit

/**
 * 小组件基类 — 各尺寸共用刷新调度和更新逻辑
 */
open class BalanceWidgetProvider : AppWidgetProvider() {

    /**
     * 子类重写返回对应的布局 ID
     */
    protected open fun getLayoutId(): Int = R.layout.widget_balance

    /**
     * 子类重写返回是否显示标题标签（当日消耗 / 本月消耗）
     */
    protected open fun hasLabels(): Boolean = false

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        schedulePeriodicRefresh(context)
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId, getLayoutId(), hasLabels())
        }
        // 添加组件 / 系统定时广播时立即拉一次最新余额，而不是只显示缓存里的旧值
        refreshNow(context)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        schedulePeriodicRefresh(context)
        refreshNow(context)
    }

    private fun schedulePeriodicRefresh(context: Context) {
        val request = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "widget_balance_refresh", ExistingPeriodicWorkPolicy.KEEP, request
        )
    }

    private fun refreshNow(context: Context) {
        runCatching {
            val request = OneTimeWorkRequestBuilder<WidgetRefreshWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "widget_balance_refresh_now", ExistingWorkPolicy.REPLACE, request
            )
        }
    }

    companion object {
        /** 所有小组件：provider 类 + 布局 + 是否只显示纯数值（无「日 / 月」前缀） */
        internal val WIDGET_ENTRIES = listOf(
            WidgetEntry(BalanceWidgetTiny::class.java, R.layout.widget_balance_tiny, false),
            WidgetEntry(BalanceWidgetToday::class.java, R.layout.widget_balance_today, true),
            WidgetEntry(BalanceWidgetQuad::class.java, R.layout.widget_balance_quad, true),
            WidgetEntry(BalanceWidgetSmall::class.java, R.layout.widget_balance, false),
            WidgetEntry(BalanceWidgetMedium::class.java, R.layout.widget_balance_medium, true),
            WidgetEntry(BalanceWidgetLarge::class.java, R.layout.widget_balance_large, false)
        )

        /** 立即重绘所有已放置的小组件（应用内刷新数据后调用，不用等 15 分钟周期） */
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            WIDGET_ENTRIES.forEach { entry ->
                val ids = manager.getAppWidgetIds(ComponentName(context, entry.provider))
                ids.forEach { id ->
                    updateAppWidget(context, manager, id, entry.layoutId, entry.labels)
                }
            }
        }

        internal fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            layoutId: Int,
            labels: Boolean
        ) {
            val cache = WidgetDataCache(context)
            val data = cache.getBalanceData()
            val hasData = data.lastUpdate > 0L
            val views = RemoteViews(context.packageName, layoutId)

            // 1×1：桌面单元格往往是偏高的长方形，这里把卡片裁成正方形居中
            if (layoutId == R.layout.widget_balance_tiny && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val options = appWidgetManager.getAppWidgetOptions(appWidgetId)
                val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
                val side = minOf(width, height)
                if (side > 0) {
                    views.setViewLayoutWidth(R.id.widget_card, side.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
                    views.setViewLayoutHeight(R.id.widget_card, side.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
                }
            }

            if (layoutId == R.layout.widget_balance_medium || layoutId == R.layout.widget_balance_large) {
                views.setImageViewResource(
                    R.id.widget_logo,
                    R.drawable.ic_seekflow_signal
                )
            }

            // 点击打开应用（打开即触发一次刷新，小组件随之更新）
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)

            // 从未成功拉到过数据时显示占位符，避免显示成误导性的 0.00
            views.setTextViewText(
                R.id.widget_balance_amount,
                if (hasData) "¥${data.totalBalance}" else "¥--"
            )

            // 1×1 没有消耗文本
            if (layoutId != R.layout.widget_balance_tiny) {
                views.setTextViewText(R.id.widget_daily_amount,
                    if (labels) "¥${data.dailyCost}" else "${context.getString(R.string.widget_day_prefix)}¥${data.dailyCost}")
            }

            // 只有带本月消耗的布局才更新月文本
            if (layoutId == R.layout.widget_balance ||
                layoutId == R.layout.widget_balance_medium ||
                layoutId == R.layout.widget_balance_large ||
                layoutId == R.layout.widget_balance_quad
            ) {
                views.setTextViewText(R.id.widget_monthly_amount,
                    if (labels) "¥${data.monthlyCost}" else "${context.getString(R.string.widget_month_prefix)}¥${data.monthlyCost}")
            }

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}

internal data class WidgetEntry(
    val provider: Class<out AppWidgetProvider>,
    val layoutId: Int,
    val labels: Boolean
)

/** 1×1 极简 — 仅显示余额 */
class BalanceWidgetTiny : BalanceWidgetProvider() {
    override fun getLayoutId() = R.layout.widget_balance_tiny
    override fun hasLabels() = false
}

/** 2×1 今日 — 余额 + 今日消耗 */
class BalanceWidgetToday : BalanceWidgetProvider() {
    override fun getLayoutId() = R.layout.widget_balance_today
    override fun hasLabels() = true
}

/** 2×2 — DeepSeek 标识 + 余额 / 今日消耗 / 本月消耗 */
class BalanceWidgetQuad : BalanceWidgetProvider() {
    override fun getLayoutId() = R.layout.widget_balance_quad
    override fun hasLabels() = true
}

/** 2×1 紧凑 — 无标题，仅余额 + 日/月消耗 */
class BalanceWidgetSmall : BalanceWidgetProvider() {
    override fun getLayoutId() = R.layout.widget_balance
    override fun hasLabels() = false
}

/** 2×1 经典 — 带标题和鲸鱼 logo */
class BalanceWidgetMedium : BalanceWidgetProvider() {
    override fun getLayoutId() = R.layout.widget_balance_medium
    override fun hasLabels() = true
}

/** 2×2 宽版 — 带鲸鱼 logo，大字 */
class BalanceWidgetLarge : BalanceWidgetProvider() {
    override fun getLayoutId() = R.layout.widget_balance_large
    override fun hasLabels() = false
}
