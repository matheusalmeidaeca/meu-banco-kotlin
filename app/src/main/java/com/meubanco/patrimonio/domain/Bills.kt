package com.meubanco.patrimonio.domain

/* ============================================================
   Contas do mês: gastos fixos com dia de vencimento.
   O app não paga nada de verdade: a lista lembra o vencimento e a pessoa marca quando pagou no banco.
   ============================================================ */

class BillStatus(val expense: Expense, val dueISO: String, val daysLeft: Int, val paid: Boolean) {
    val overdue get() = !paid && daysLeft < 0
}

private fun dueDateIn(ym: String, day: Int): String {
    val first = isoToDate("$ym-01")
    return first.withDayOfMonth(clampI(day, 1, first.lengthOfMonth())).toString()
}

fun isBillPaid(s: AppState, id: Int, ym: String) = s.billsPaid[ym]?.contains(id) == true

/** Contas com vencimento no mês de `todayISO`, da mais urgente para a menos urgente (pagas no fim). */
fun billsOfMonth(s: AppState, todayISO: String): List<BillStatus> {
    val ym = ymKey(todayISO)
    return s.expenses.filter { it.dueDay != null && it.amount > 0 }.map { e ->
        val due = dueDateIn(ym, e.dueDay!!)
        BillStatus(e, due, daysBetweenISO(todayISO, due), isBillPaid(s, e.id, ym))
    }.sortedWith(compareBy<BillStatus> { it.paid }.thenBy { it.daysLeft })
}

fun setBillPaid(s: AppState, id: Int, ym: String, paid: Boolean) {
    val l = s.billsPaid.getOrPut(ym) { mutableListOf() }
    if (paid) { if (id !in l) l.add(id) } else l.remove(id)
    if (l.isEmpty()) s.billsPaid.remove(ym)
    // guarda só os últimos 6 meses
    val keep = shiftYm(ym, -6)
    s.billsPaid.keys.filter { it < keep }.forEach { s.billsPaid.remove(it) }
}

fun setBillDueDay(s: AppState, id: Int, day: Int?) {
    s.expenses.find { it.id == id }?.dueDay = day?.let { clampI(it, 1, 31) }
}

class BillsSummary(val total: Double, val paid: Double, val pending: Double, val overdue: Int, val nextDue: BillStatus?)

fun billsSummary(s: AppState, todayISO: String): BillsSummary {
    val l = billsOfMonth(s, todayISO)
    val paid = l.filter { it.paid }.sumOf { it.expense.amount }
    val total = l.sumOf { it.expense.amount }
    return BillsSummary(round2(total), round2(paid), round2(total - paid), l.count { it.overdue }, l.firstOrNull { !it.paid && it.daysLeft >= 0 })
}

/** Contas que merecem aviso hoje (vencendo em até `billDaysBefore` dias ou vencidas há até 3 dias), uma vez por dia cada. */
fun billsToNotify(s: AppState, todayISO: String): List<BillStatus> {
    if (!s.settings.notifyBills) return emptyList()
    return billsOfMonth(s, todayISO).filter { !it.paid && it.daysLeft in -3..s.settings.billDaysBefore }
        .filter { s.budgetAlerted["bill|$todayISO|${it.expense.id}"] != true }
}

fun markBillNotified(s: AppState, todayISO: String, id: Int) {
    s.budgetAlerted["bill|$todayISO|$id"] = true
    val old = "bill|" + addDaysISO(todayISO, -40)
    s.budgetAlerted.keys.filter { it.startsWith("bill|") && it < old }.forEach { s.budgetAlerted.remove(it) }
}

fun billNoticeText(b: BillStatus): String = "${b.expense.name} (${formatBRL(b.expense.amount)}) " + when {
    b.daysLeft < 0 -> "venceu há ${-b.daysLeft} dia(s)."
    b.daysLeft == 0 -> "vence hoje."
    b.daysLeft == 1 -> "vence amanhã."
    else -> "vence em ${b.daysLeft} dias."
}
