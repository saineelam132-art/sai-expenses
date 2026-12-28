package com.expensetracker.app.notify

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.data.db.IncomePhaseEntity
import com.expensetracker.app.data.db.IncomePlanSettingsEntity
import com.expensetracker.app.data.db.annualRatePercent
import com.expensetracker.app.data.db.evaluateAsOf
import com.expensetracker.app.data.db.interestIsCovered
import com.expensetracker.app.data.db.isMine
import com.expensetracker.app.data.db.resolvedDueDate
import com.expensetracker.app.diagnostics.CrashLog
import com.expensetracker.app.ui.MainActivity
import com.expensetracker.core.debt.Accrual
import com.expensetracker.core.debt.CushionPlan
import com.expensetracker.core.debt.DebtOwner
import com.expensetracker.core.debt.IncomePhase
import com.expensetracker.core.debt.IncomePlan
import com.expensetracker.core.debt.MonthPlan
import com.expensetracker.core.debt.MonthPlanner
import com.expensetracker.core.debt.PlannedDebt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

/**
 * One notification on the 1st of each month, saying what this month's plan asks for.
 *
 * The plan recalculates itself from real balances whenever the screen opens, which is only
 * useful if something reminds you to open it. The notification carries the three figures worth
 * knowing before you do — spare, interest due, which debt gets the extra — so it is useful even
 * if you never tap it.
 */
object MonthlyPlanReminder {

    const val CHANNEL_ID = "monthly_debt_plan"
    private const val REQUEST_CODE = 90_210
    internal const val NOTIFICATION_ID = 90_211

    /** 9am: late enough not to be lost in an overnight pile, early enough to act on. */
    private const val HOUR_OF_DAY = 9

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Monthly debt plan",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "A reminder on the 1st of each month that this month's plan is ready"
            },
        )
    }

    /**
     * Books the next 1st of the month.
     *
     * One alarm at a time, re-booked when it fires: a repeating alarm would drift across a month
     * boundary, because months are not a fixed number of milliseconds apart.
     */
    fun scheduleNext(context: Context, from: LocalDate = LocalDate.now()) {
        ensureChannel(context)
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return

        val nextFirst = from.withDayOfMonth(1).plusMonths(1).atTime(HOUR_OF_DAY, 0)
        val thisFirst = from.withDayOfMonth(1).atTime(HOUR_OF_DAY, 0)
        val target = if (LocalDateTime.now().isBefore(thisFirst)) thisFirst else nextFirst

        val triggerMillis = target.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, MonthlyPlanReminderReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
            }
        }
    }

    /** Builds this month's plan from the database, exactly as the Family tab does. */
    internal suspend fun currentPlan(app: ExpenseTrackerApp): MonthPlan? {
        val today = LocalDate.now()
        val month = YearMonth.from(today)

        val phases: List<IncomePhaseEntity> = app.database.incomePlanDao().observePhases().first()
        val settings: IncomePlanSettingsEntity? = app.database.incomePlanDao().observeSettings().first()
        if (phases.isEmpty() || settings == null) return null

        val income = IncomePlan(
            phases = phases.map {
                IncomePhase(it.label, it.monthlyIncome, it.startMonth, it.endMonth)
            },
            monthlyLivingCost = settings.monthlyLivingCost,
            monthlyBuffer = settings.monthlyBuffer,
        )

        val debts = app.database.familyDao().observeAllDebts().first()
            .filterNot { it.isSettled }
            .filter { it.isMine() }
            .map { debt ->
                val valuation = debt.evaluateAsOf(today)
                val compounds = debt.compounding != com.expensetracker.app.data.db.InterestCompounding.SIMPLE
                PlannedDebt(
                    id = debt.id,
                    name = debt.lenderName,
                    owner = DebtOwner.ME,
                    originalPrincipal = debt.principalAmount,
                    principal = if (compounds) valuation.totalPayableToday else valuation.remainingPrincipal,
                    openArrears = if (compounds || debt.interestIsCovered(today)) {
                        BigDecimal.ZERO
                    } else {
                        valuation.accruedInterest
                    },
                    interestChargedSoFar = valuation.grossAccruedInterest,
                    annualRatePercent = debt.annualRatePercent(),
                    accrual = if (compounds) Accrual.COMPOUNDING else Accrual.SIMPLE,
                    dueMonth = debt.resolvedDueDate()?.let { YearMonth.from(it) },
                    minimumPayment = debt.minimumPayment,
                    pinned = debt.pinned,
                    repaymentStartMonth = debt.repaymentStartDate?.let { YearMonth.from(it) },
                    interestCoveredUntilStart = debt.interestCoveredBySubsidy,
                )
            }
        if (debts.isEmpty()) return null

        return MonthPlanner.build(
            debts = debts,
            income = income,
            cushion = CushionPlan(settings.cushionTarget, settings.cushionSaved),
            month = month,
        )
    }

    internal fun bodyFor(plan: MonthPlan): String {
        val inr = NumberFormat.getCurrencyInstance(Locale("en", "IN"))
        if (plan.hasNoIncome) return "Add your income for this month to see the plan."
        if (plan.isShort) {
            return "This month is ${inr.format(plan.shortfall)} short of what the debts need."
        }
        val parts = mutableListOf("${inr.format(plan.spare)} spare")
        if (plan.dues.isNotEmpty()) parts.add("${inr.format(plan.totalDue)} interest due")
        plan.target?.let { parts.add("extra to ${it.debtName}") }
        return parts.joinToString(", ") + "."
    }
}

class MonthlyPlanReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        MonthlyPlanReminder.ensureChannel(context)
        val appContext = context.applicationContext
        val app = appContext as? ExpenseTrackerApp ?: return
        val pendingResult = goAsync()

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                // Re-book first, so a failure further down never costs next month's reminder.
                MonthlyPlanReminder.scheduleNext(appContext)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = ContextCompat.checkSelfPermission(
                        appContext,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) return@launch
                }

                val plan = MonthlyPlanReminder.currentPlan(app) ?: return@launch

                val openIntent = Intent(appContext, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val contentIntent = PendingIntent.getActivity(
                    appContext,
                    1,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )

                val body = MonthlyPlanReminder.bodyFor(plan)
                val notification = NotificationCompat.Builder(appContext, MonthlyPlanReminder.CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("This month's debt plan is ready")
                    .setContentText(body)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                    .setAutoCancel(true)
                    .setContentIntent(contentIntent)
                    .build()

                NotificationManagerCompat.from(appContext).notify(MonthlyPlanReminder.NOTIFICATION_ID, notification)
            } catch (t: Throwable) {
                CrashLog.record(app, "MonthlyPlanReminderReceiver", t)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
