package com.meubanco.patrimonio.domain

/* ============================================================
   "Quanto posso gastar": saldo menos o que ainda vai sair neste mês.
   ============================================================ */

class FreeToSpend(
    val cash: Double,
    val fixedPending: Double,       // gastos fixos que o app ainda vai descontar neste mês
    val subscriptionsPending: Double,
    val invoicesPending: Double,    // faturas fechadas ainda não pagas
    val free: Double,               // pode ser negativo
    val daysLeft: Int,              // contando hoje
    val perDay: Double,
    val freeLimitLeft: Double?,     // sobra do teto de gasto livre, se a pessoa definiu um
) {
    val committed get() = round2(fixedPending + subscriptionsPending + invoicesPending)
}

fun freeToSpend(s: AppState, todayISO: String = s.simDateISO): FreeToSpend {
    val d = isoToDate(todayISO)
    val ym = ymKey(todayISO)
    val fixed = if (s.lastExpensesPaidYM == ym) 0.0 else s.expenses.sumOf { Math.max(0.0, it.amount) }
    val subs = s.subscriptions.filter { it.active && it.lastChargedYM != ym }.sumOf { Math.max(0.0, it.amount) }
    val inv = if (s.card.enabled) allCards(s).filter { it.enabled }.sumOf { it.pendingAmount } else 0.0
    val free = round2(s.cash - fixed - subs - inv)
    val days = d.lengthOfMonth() - d.dayOfMonth + 1
    val limitLeft = if (s.freeSpendMonthlyLimit > 0) round2(Math.max(0.0, s.freeSpendMonthlyLimit - freeSpendThisMonth(s))) else null
    val usable = Math.max(0.0, if (limitLeft != null) Math.min(free, limitLeft) else free)
    return FreeToSpend(round2(s.cash), round2(fixed), round2(subs), round2(inv), free, days, round2(usable / days), limitLeft)
}

/** Frase curta para o topo da tela inicial. */
fun freeToSpendHeadline(f: FreeToSpend): String = when {
    f.free < 0 -> "Atenção: faltam ${formatBRL(-f.free)} para cobrir o que ainda sai neste mês."
    f.freeLimitLeft != null && f.freeLimitLeft < f.free ->
        "Pelo seu teto, dá para gastar ${formatBRL(f.freeLimitLeft)} até o fim do mês (≈ ${formatBRL(f.perDay)} por dia)."
    else -> "Dá para gastar ${formatBRL(f.free)} até o fim do mês (≈ ${formatBRL(f.perDay)} por dia)."
}

/** "há 3 h", "há 2 dias"… para mostrar a idade das cotações. */
fun ageLabel(ms: Long?, nowMs: Long = AppClock.nowMs()): String? {
    if (ms == null || ms <= 0) return null
    val min = (nowMs - ms) / 60000
    return when {
        min < 2 -> "agora"
        min < 60 -> "há $min min"
        min < 60 * 24 -> "há ${min / 60} h"
        else -> "há ${min / (60 * 24)} dia(s)"
    }
}

/** Cotações velhas demais (mais de 3 dias, já pulando o fim de semana)? */
fun quotesStale(s: AppState, nowMs: Long = AppClock.nowMs()): Boolean {
    val ms = s.market.assetsUpdatedAtMs ?: return false
    return nowMs - ms > 3L * 24 * 3600 * 1000
}
