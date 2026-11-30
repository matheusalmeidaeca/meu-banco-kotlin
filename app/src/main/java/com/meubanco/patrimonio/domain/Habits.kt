package com.meubanco.patrimonio.domain

/* ============================================================
   Lançamento do dia a dia: categoria que aprende e lembrete diário
   ============================================================ */

/** Categoria que a pessoa já escolheu antes para este lugar ("Padaria do Zé" → "Mercado"). */
fun learnedCategory(s: AppState, where: String): String? {
    val k = merchantKey(where)
    if (k.isBlank()) return null
    return s.catRules[k]?.takeIf { c -> s.freeSpendCategories.any { it == c } }
}

/** Guarda a escolha para sugerir a mesma categoria da próxima vez. */
fun learnCategory(s: AppState, where: String, cat: String) {
    val k = merchantKey(where)
    if (k.isBlank() || cat.isBlank()) return
    s.catRules[k] = cat
    if (s.catRules.size > 400) s.catRules.keys.take(s.catRules.size - 400).forEach { s.catRules.remove(it) }
}

/** Sugestão para um gasto: o que a pessoa já ensinou vale mais que as palavras-chave. */
fun suggestSpendCategory(s: AppState, where: String, fallback: String): String = learnedCategory(s, where) ?: fallback

/** A pessoa lançou algo hoje (gasto, Pix ou compra no cartão)? Lançamentos automáticos não contam. */
fun loggedOn(s: AppState, iso: String): Boolean = s.history.any { h ->
    h.ts.take(10) == iso && when (h.type) {
        "gastolivre" -> h.label.startsWith("Gasto livre") || h.label.startsWith("Extrato") || h.label.startsWith("Banco:")
        "pix", "cartao" -> true
        else -> false
    }
}

/** Texto do lembrete diário, ou null se não precisa lembrar hoje. */
fun dailyLogReminder(s: AppState, todayISO: String): String? {
    if (!s.settings.notifyDailyLog || s.onboardingCompleted == false) return null
    if (loggedOn(s, todayISO)) return null
    val key = "log|$todayISO"
    if (s.budgetAlerted[key] == true) return null
    val free = freeToSpend(s, todayISO)
    return "Registrou seus gastos de hoje? Leva 10 segundos." +
        (if (free.free > 0 && !s.settings.hideBalance) " Livre no mês: ${formatBRL(free.free)}." else "")
}

fun markDailyLogReminded(s: AppState, todayISO: String) {
    s.budgetAlerted["log|$todayISO"] = true
    val old = "log|" + addDaysISO(todayISO, -30)
    s.budgetAlerted.keys.filter { it.startsWith("log|") && it < old }.forEach { s.budgetAlerted.remove(it) }
}
