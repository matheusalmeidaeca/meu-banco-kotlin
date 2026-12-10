package com.meubanco.patrimonio.domain

import kotlinx.serialization.Serializable

/* ---------- Gastos por uso (produtos que você consome aos poucos) + cardápio semanal ---------- */

/** Produto de uso periódico: preço da embalagem, quanto usa por vez e quantas vezes por período. */
@Serializable
class UsoItem(
    var id: Int = 0,
    var name: String = "",
    var unit: String = "",
    var price: Double = 0.0,
    var packQty: Double = 1.0,
    var perUse: Double = 0.0,
    var uses: Double = 1.0,
    @Serializable(with = LInt::class) var period: Int = 0, // 0 dia, 1 semana, 2 mês, 3 ano
    var menuOnly: Boolean = false,                          // true = custo entra só pelo cardápio
)

/** Item do cardápio: ingrediente (quantidade por pessoa) ou item avulso (valor total da refeição). */
@Serializable
class MenuItem(
    var id: Int = 0,
    @Serializable(with = LInt::class) var day: Int = 0,   // 0 = segunda ... 6 = domingo
    @Serializable(with = LInt::class) var meal: Int = 0,  // índice em MENU_MEALS
    var usoId: Int? = null,
    var name: String = "",
    var qty: Double = 0.0,
    var flat: Double = 0.0,
)

val USO_PERIODS = listOf("por dia", "por semana", "por mês", "por ano")
val MENU_DAYS = listOf("Segunda", "Terça", "Quarta", "Quinta", "Sexta", "Sábado", "Domingo")
val MENU_MEALS = listOf("Café da manhã", "Almoço", "Lanche", "Jantar")
const val DAYS_MONTH = 365.0 / 12.0
private val PERIOD_DAYS = doubleArrayOf(1.0, 7.0, DAYS_MONTH, 365.0)

fun usoUnitCost(p: UsoItem): Double = if (p.packQty > 0) p.price / p.packQty else 0.0
fun usoDailyQty(p: UsoItem): Double = p.uses / PERIOD_DAYS[p.period.coerceIn(0, 3)] * p.perUse
/** Custo diário do produto pelo uso (zero quando ele só conta no cardápio). */
fun usoDaily(p: UsoItem): Double = if (p.menuOnly) 0.0 else usoDailyQty(p) * usoUnitCost(p)
fun usoMonthly(p: UsoItem): Double = usoDaily(p) * DAYS_MONTH
fun usoDaysLast(p: UsoItem): Double? { val q = usoDailyQty(p); return if (q > 0 && p.packQty > 0) p.packQty / q else null }
fun usoTotalMonthly(s: AppState): Double = s.usoItems.sumOf { usoMonthly(it) }

fun menuItemCost(s: AppState, m: MenuItem): Double {
    val id = m.usoId ?: return m.flat
    val p = s.usoItems.find { it.id == id } ?: return 0.0
    return m.qty * usoUnitCost(p) * s.menuPeople
}
fun menuDayCost(s: AppState, day: Int): Double = s.menuItems.filter { it.day == day }.sumOf { menuItemCost(s, it) }
fun menuMealCost(s: AppState, day: Int, meal: Int): Double = s.menuItems.filter { it.day == day && it.meal == meal }.sumOf { menuItemCost(s, it) }
fun menuWeekCost(s: AppState): Double = s.menuItems.sumOf { menuItemCost(s, it) }
fun menuMonthly(s: AppState): Double = menuWeekCost(s) / 7.0 * DAYS_MONTH

fun isLinkedExpense(s: AppState, id: Int): Boolean =
    id == s.shoppingLinkedExpenseId || id == s.usoLinkedExpenseId || id == s.menuLinkedExpenseId

/** Mantém os gastos fixos "Produtos por uso" e "Cardápio semanal" iguais ao que foi calculado. */
fun syncUsoExpenses(s: AppState) {
    fun link(curId: Int?, name: String, cat: String, value: Double): Int? {
        val v = round2(value)
        val e = s.expenses.find { it.id == curId }
        if (v <= 0.0) { if (e != null) s.expenses.remove(e); return null }
        if (e != null) { e.amount = v; return e.id }
        val n = Expense(s.nextExpenseId++, name, v, cat)
        s.expenses.add(n)
        return n.id
    }
    s.usoLinkedExpenseId = link(s.usoLinkedExpenseId, "Produtos por uso", "Outros", usoTotalMonthly(s))
    s.menuLinkedExpenseId = link(s.menuLinkedExpenseId, "Cardápio semanal", "Alimentação", menuMonthly(s))
}

fun saveUsoItem(s: AppState, id: Int?, p: UsoItem) {
    val cur = s.usoItems.find { it.id == id }
    if (cur == null) { p.id = s.nextUsoId++; s.usoItems.add(p) }
    else { cur.name = p.name; cur.unit = p.unit; cur.price = p.price; cur.packQty = p.packQty; cur.perUse = p.perUse; cur.uses = p.uses; cur.period = p.period; cur.menuOnly = p.menuOnly
        s.menuItems.filter { it.usoId == cur.id }.forEach { it.name = cur.name } }
    syncUsoExpenses(s)
}

fun deleteUsoItem(s: AppState, id: Int) {
    s.usoItems.removeAll { it.id == id }
    s.menuItems.removeAll { it.usoId == id }
    syncUsoExpenses(s)
}

fun saveMenuItem(s: AppState, m: MenuItem) {
    val i = s.menuItems.indexOfFirst { it.id == m.id && m.id != 0 }
    if (i >= 0) s.menuItems[i] = m else { m.id = s.nextMenuId++; s.menuItems.add(m) }
    syncUsoExpenses(s)
}

fun deleteMenuItem(s: AppState, id: Int) { s.menuItems.removeAll { it.id == id }; syncUsoExpenses(s) }

fun setMenuPeople(s: AppState, n: Int) { s.menuPeople = n.coerceIn(1, 20); syncUsoExpenses(s) }

/** Copia o cardápio de um dia para outros (substitui o que havia neles). */
fun copyMenuDay(s: AppState, from: Int, to: List<Int>) {
    val src = s.menuItems.filter { it.day == from }
    for (d in to) {
        if (d == from) continue
        s.menuItems.removeAll { it.day == d }
        src.forEach { o -> s.menuItems.add(MenuItem(s.nextMenuId++, d, o.meal, o.usoId, o.name, o.qty, o.flat)) }
    }
    syncUsoExpenses(s)
}

fun menuShareText(s: AppState): String {
    val sb = StringBuilder("Cardápio semanal (${s.menuPeople} ${if (s.menuPeople == 1) "pessoa" else "pessoas"})\n")
    for (d in 0..6) {
        val items = s.menuItems.filter { it.day == d }
        if (items.isEmpty()) continue
        sb.append("\n").append(MENU_DAYS[d]).append(" — ").append(formatBRL(menuDayCost(s, d))).append("\n")
        MENU_MEALS.forEachIndexed { r, meal ->
            val names = items.filter { it.meal == r }.joinToString(", ") { it.name }
            if (names.isNotEmpty()) sb.append("• ").append(meal).append(": ").append(names).append("\n")
        }
    }
    sb.append("\nSemana: ").append(formatBRL(menuWeekCost(s)))
    sb.append("\nMês: ").append(formatBRL(menuMonthly(s)))
    return sb.toString()
}
