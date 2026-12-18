package com.deepseek.balance.data.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.deepseek.balance.data.repository.UsageRepository
import com.deepseek.balance.ui.widget.BalanceWidgetProvider
import com.deepseek.balance.ui.widget.WidgetDataCache
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.text.SimpleDateFormat
import java.util.Locale

@HiltWorker
class WidgetRefreshWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val repository: UsageRepository,
    private val widgetDataCache: WidgetDataCache
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
            val monthFormat = SimpleDateFormat("yyyy-MM", Locale.getDefault())
            val today = dateFormat.format(System.currentTimeMillis())
            val month = monthFormat.format(System.currentTimeMillis())

            // 拉取失败时为 null：保留小组件上原有的余额，不要覆盖成 0.00
            val totalBalance = repository.refreshAndRecord()
                .getOrNull()?.balanceInfos?.firstOrNull()?.totalBalance

            widgetDataCache.saveBalanceData(
                totalBalance = totalBalance,
                dailyCost = String.format("%.2f", repository.getDailyCost(today)),
                monthlyCost = String.format("%.2f", repository.getMonthlyCost(month))
            )

            BalanceWidgetProvider.refreshAll(appContext)

            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
