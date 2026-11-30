package com.meubanco.patrimonio.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import com.meubanco.patrimonio.MainActivity
import com.meubanco.patrimonio.data.Backup
import com.meubanco.patrimonio.data.MarketApi
import com.meubanco.patrimonio.data.Store
import com.meubanco.patrimonio.domain.*
import java.util.concurrent.TimeUnit

object Notifier {
    const val CH = "avisos"
    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH, "Avisos do banco", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }
    /** `action`: abre o app já numa ação (ex.: registrar gasto). */
    fun show(ctx: Context, id: Int, title: String, text: String, action: String? = null) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ensureChannel(ctx)
        val open = Intent(ctx, MainActivity::class.java).also { if (action != null) it.action = action }
        val pi = PendingIntent.getActivity(ctx, if (action != null) 100 + id else 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi).setAutoCancel(true).build()
        NotificationManagerCompat.from(ctx).notify(id, n)
    }
}

/** Uma vez por dia: acompanha a data real, atualiza CDI/cotações, faz cópia automática e avisa vencimentos. */
class DailyWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        Store.init(ctx)
        val s = Store.state
        if (s.onboardingCompleted == false) return Result.success()
        try {
            syncToRealDate(s)
            MarketApi.fetchCdi(s)
            MarketApi.refreshAssets(s)
            try { if (com.meubanco.patrimonio.data.PluggyApi.hasCreds(ctx)) com.meubanco.patrimonio.data.PluggyApi.syncNow(ctx, s) } catch (e: Exception) {}
            Store.commit()
            Store.writeNow()
            if (s.settings.autoBackupEnabled) { Backup.autoLocalCopy(ctx); Backup.writeCloud(ctx); com.meubanco.patrimonio.data.GoogleDrive.dailyBackup(ctx) }
            if (s.settings.notifyBudget) newBudgetAlerts(s).forEach { Notifier.show(ctx, 30 + Math.abs(it.category.hashCode() % 1000), "Orçamento: ${it.category}", "Você usou ${formatBRL(it.spent)} de ${formatBRL(it.limit)} neste mês.") }
            Store.commit()
            // avisos
            for (c in allCards(s)) {
                if (!c.enabled || !s.settings.notifyCard) continue
                if (c.pendingAmount > 0 && c.pendingDueYM != null) {
                    val due = c.pendingDueYM + "-" + c.dueDay.toString().padStart(2, '0')
                    val left = try { daysBetweenISO(AppClock.todayISO(), due) } catch (e: Exception) { 99 }
                    if (left in 0..s.settings.notifyCardDays)
                        Notifier.show(ctx, 10 + c.last4.toIntOrNull().orEmpty(), "Fatura do cartão", "Fatura de " + formatBRL(c.pendingAmount) + " vence em " + left + " dia(s).")
                }
            }
            if (s.settings.notifyWeekly && isoToDate(AppClock.todayISO()).dayOfWeek == java.time.DayOfWeek.SUNDAY) {
                val key = "week|" + AppClock.todayISO()
                if (s.budgetAlerted[key] != true) {
                    s.budgetAlerted[key] = true
                    s.budgetAlerted.keys.filter { it.startsWith("week|") && it < "week|" + addDaysISO(AppClock.todayISO(), -60) }.forEach { s.budgetAlerted.remove(it) }
                    Notifier.show(ctx, 50, "Seu resumo da semana", weekSummary(s).text())
                }
            }
            val today = AppClock.todayISO()
            billsToNotify(s, today).forEach { b ->
                markBillNotified(s, today, b.expense.id)
                Notifier.show(ctx, 60 + b.expense.id % 1000, if (b.overdue) "Conta vencida" else "Conta a pagar", billNoticeText(b) + " Já pagou? Marque em Gastos → Contas do mês.")
            }
            Store.commit()
            if (s.settings.notifyDebt && s.debts.any { it.balance > 0 }) {
                val key = "debt|" + ymKey(s.simDateISO)
                if (isoToDate(s.simDateISO).dayOfMonth <= 5 && s.budgetAlerted[key] != true) {
                    s.budgetAlerted[key] = true
                    Notifier.show(ctx, 40, "Dívidas do mês", "Parcelas mínimas somam ${formatBRL(debtMinTotal(s))}. Veja o plano de quitação em Planejamento.")
                }
            }
            // Backup no Drive ou na pasta de nuvem atualiza lastBackupAt; só avisa quando nenhum deles está funcionando.
            val ds = daysSinceBackup(s.lastBackupAt ?: "")
            if (s.settings.notifyBackupDays > 0 && (ds == null || ds >= s.settings.notifyBackupDays)) {
                val auto = s.settings.autoBackupEnabled && (com.meubanco.patrimonio.data.GoogleDrive.isSignedIn(ctx) || Backup.cloudFolder(ctx) != null)
                Notifier.show(ctx, 20, if (auto) "Backup automático parado" else "Hora do backup",
                    if (auto) (if (ds == null) "Ainda não consegui fazer nenhum backup." else "O último backup foi há $ds dia(s).") + " Abra Configurações → Backup para conferir."
                    else "Entre com Google ou exporte um backup em Configurações → Backup.")
            }
        } catch (e: Exception) { return Result.retry() }
        return Result.success()
    }

    private fun Int?.orEmpty() = this ?: 0

    companion object {
        const val REMINDER = "lembrete-diario"

        /** Lembrete diário para lançar gastos, no horário escolhido. Desligado: cancela. */
        fun scheduleReminder(ctx: Context) {
            Store.init(ctx)
            val st = Store.state.settings
            val wm = WorkManager.getInstance(ctx)
            if (!st.notifyDailyLog) { wm.cancelUniqueWork(REMINDER); return }
            val now = java.time.LocalDateTime.now()
            var next = now.toLocalDate().atTime(clampI(st.dailyLogHour, 6, 23), 0)
            if (!next.isAfter(now)) next = next.plusDays(1)
            val delay = java.time.Duration.between(now, next).toMinutes()
            val req = PeriodicWorkRequestBuilder<ReminderWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(delay, TimeUnit.MINUTES)
                .build()
            wm.enqueueUniquePeriodicWork(REMINDER, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<DailyWorker>(24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("daily", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

/** No fim do dia: se a pessoa ainda não lançou nada hoje, lembra (com atalho para registrar). */
class ReminderWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        Store.init(ctx)
        val s = Store.state
        val today = AppClock.todayISO()
        val msg = dailyLogReminder(s, today) ?: return Result.success()
        markDailyLogReminded(s, today)
        Store.commit(); Store.writeNow()
        Notifier.show(ctx, 70, "Gastos de hoje", msg, com.meubanco.patrimonio.widget.BalanceWidget.ACTION_QUICK_SPEND)
        return Result.success()
    }
}
