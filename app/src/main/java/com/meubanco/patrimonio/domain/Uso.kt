package com.meubanco.patrimonio.domain

import kotlinx.serialization.Serializable

/*
 * Gastos por uso: usa os itens de "Produtos".
 *  - cada produto tem unidade, quantidade na embalagem, estoque simulado e (opcional) uso fora do cardápio;
 *  - o cardápio semanal é uma engrenagem do gasto por uso: o que ele consome entra no consumo do produto;
 *  - o cardápio só pode usar o que existe no estoque.
 */

/** Legado da v61 (lista separada de produtos por uso). Só é lido na migração. */
@Serializable
class UsoItem(
    var id: Int = 0, var name: String = "", var unit: String = "", var price: Double = 0.0, var packQty: Double = 1.0,
    var perUse: Double = 0.0, var uses: Double = 1.0, @Serializable(with = LInt::class) var period: Int = 0, var menuOnly: Boolean = false,
)

/** Item do cardápio: produto do estoque (quantidade por pessoa, na unidade do produto) ou item avulso (valor total). */
@Serializable
class MenuItem(
    var id: Int = 0,
    @Serializable(with = LInt::class) var day: Int = 0,   // 0 = segunda ... 6 = domingo
    @Serializable(with = LInt::class) var meal: Int = 0,  // índice em MENU_MEALS
    var productId: Int? = null,
    var name: String = "",
    var qty: Double = 0.0,
    var flat: Double = 0.0,
    var usoId: Int? = null, // legado v61
)

val USO_PERIODS = listOf("por dia", "por semana", "por mês", "por ano")
val USO_UNITS = listOf("un", "kg", "g", "L", "ml")
val MENU_DAYS = listOf("Segunda", "Terça", "Quarta", "Quinta", "Sexta", "Sábado", "Domingo")
val MENU_MEALS = listOf("Café da manhã", "Almoço", "Lanche", "Jantar")
const val DAYS_MONTH = 365.0 / 12.0
private val PERIOD_DAYS = doubleArrayOf(1.0, 7.0, DAYS_MONTH, 365.0)

/* ---------- unidades ---------- */
fun puUnit(p: Product): String = if (p.byWeight) "kg" else p.unit.ifBlank { "un" }
fun puPack(p: Product): Double = if (p.byWeight) 1.0 else if (p.packQty > 0) p.packQty else 1.0
/** Unidade "miúda" para digitar porções (kg → g, L → ml). */
fun smallUnit(u: String): String = when (u) { "kg" -> "g"; "L" -> "ml"; else -> u }
fun smallFactor(u: String): Double = if (u == "kg" || u == "L") 1000.0 else 1.0
private fun nq(v: Double): String {
    val r = Math.round(v * 100.0) / 100.0
    return if (r == Math.floor(r)) r.toLong().toString() else r.toString().replace('.', ',')
}
/** Quantidade legível: 0,4 kg vira "400 g". */
fun fmtQty(v: Double, u: String): String =
    if (smallFactor(u) > 1 && Math.abs(v) < 1 && v != 0.0) "${nq(v * smallFactor(u))} ${smallUnit(u)}" else "${nq(v)} $u"

/* ---------- custos e consumo ---------- */
fun puUnitCost(p: Product): Double = p.price / puPack(p)
/** Consumo por dia fora do cardápio (na unidade do produto). */
fun manualDailyQty(p: Product): Double = if (p.perUse <= 0 || p.uses <= 0) 0.0 else p.uses / PERIOD_DAYS[p.period.coerceIn(0, 3)] * p.perUse

fun menuWeekQty(s: AppState, pid: Int, exceptItemId: Int = -1): Double =
    s.menuItems.filter { it.productId == pid && it.id != exceptItemId }.sumOf { it.qty * s.menuPeople }

fun dailyQty(s: AppState, p: Product): Double = manualDailyQty(p) + menuWeekQty(s, p.id) / 7.0
fun productDailyCost(s: AppState, p: Product): Double = dailyQty(s, p) * puUnitCost(p)
/** Dias que o estoque simulado dura com o consumo atual (null = sem consumo ou sem estoque). */
fun stockDays(s: AppState, p: Product): Double? { val q = dailyQty(s, p); return if (q > 0 && p.stock > 0) p.stock / q else null }
fun stockValue(s: AppState): Double = s.products.sumOf { it.stock * puUnitCost(it) }
/** Quanto do estoque ainda está livre para o cardápio da semana. */
fun stockFreeForMenu(s: AppState, p: Product, exceptItemId: Int = -1): Double = p.stock - menuWeekQty(s, p.id, exceptItemId)

fun menuItemCost(s: AppState, m: MenuItem): Double {
    val id = m.productId ?: return m.flat
    val p = s.products.find { it.id == id } ?: return 0.0
    return m.qty * puUnitCost(p) * s.menuPeople
}
fun menuDayCost(s: AppState, day: Int): Double = s.menuItems.filter { it.day == day }.sumOf { menuItemCost(s, it) }
fun menuMealCost(s: AppState, day: Int, meal: Int): Double = s.menuItems.filter { it.day == day && it.meal == meal }.sumOf { menuItemCost(s, it) }
fun menuWeekCost(s: AppState): Double = s.menuItems.sumOf { menuItemCost(s, it) }
fun menuMonthly(s: AppState): Double = menuWeekCost(s) / 7.0 * DAYS_MONTH

fun manualDailyCost(s: AppState): Double = s.products.sumOf { manualDailyQty(it) * puUnitCost(it) }
/** Gasto por uso total por dia = uso fora do cardápio + cardápio. */
fun usoDailyTotal(s: AppState): Double = manualDailyCost(s) + menuWeekCost(s) / 7.0
fun usoTotalMonthly(s: AppState): Double = usoDailyTotal(s) * DAYS_MONTH

/** Produtos em que o cardápio passou do estoque (ex.: depois de aumentar as pessoas). */
fun menuOverStock(s: AppState): List<Product> = s.products.filter { menuWeekQty(s, it.id) > it.stock + 1e-9 }

fun isLinkedExpense(s: AppState, id: Int): Boolean =
    id == s.shoppingLinkedExpenseId || id == s.usoLinkedExpenseId || id == s.menuLinkedExpenseId

/** O gasto fixo "Gastos por uso" (inclui o cardápio) acompanha o cálculo. */
fun syncUsoExpenses(s: AppState) {
    s.menuLinkedExpenseId?.let { id -> s.expenses.removeAll { it.id == id } }
    s.menuLinkedExpenseId = null
    val v = round2(usoTotalMonthly(s))
    val e = s.expenses.find { it.id == s.usoLinkedExpenseId }
    if (v <= 0.0) { if (e != null) s.expenses.remove(e); s.usoLinkedExpenseId = null; return }
    if (e != null) { e.amount = v; if (e.name == "Produtos por uso") e.name = "Gastos por uso" }
    else { val n = Expense(s.nextExpenseId++, "Gastos por uso", v, "Alimentação"); s.expenses.add(n); s.usoLinkedExpenseId = n.id }
}

/* ---------- ações ---------- */
fun saveProductUse(s: AppState, p: Product, unit: String, packQty: Double, stock: Double, perUse: Double, uses: Double, period: Int) {
    p.unit = unit; p.packQty = packQty; p.stock = Math.max(0.0, stock); p.perUse = Math.max(0.0, perUse); p.uses = Math.max(0.0, uses); p.period = period.coerceIn(0, 3)
    syncUsoExpenses(s)
}

fun setStock(s: AppState, pid: Int, stock: Double): Res {
    val p = s.products.find { it.id == pid } ?: return Res(false, "Produto não encontrado.")
    val used = menuWeekQty(s, pid)
    if (stock + 1e-9 < used) return Res(false, "O cardápio já usa ${fmtQty(used, puUnit(p))} por semana. Tire do cardápio antes de baixar o estoque.")
    p.stock = Math.max(0.0, stock)
    syncUsoExpenses(s)
    return Res(true, "")
}

/** Salva um item do cardápio; produtos só entram se houver estoque suficiente. */
fun saveMenuItem(s: AppState, m: MenuItem): Res {
    val pid = m.productId
    if (pid != null) {
        val p = s.products.find { it.id == pid } ?: return Res(false, "Produto não encontrado.")
        val need = m.qty * s.menuPeople
        val free = stockFreeForMenu(s, p, m.id)
        if (need > free + 1e-9) {
            val u = puUnit(p)
            return Res(false, if (free <= 0) "Sem ${p.name} no estoque. Aumente o estoque em Por uso › Estoque."
                else "Estoque insuficiente: sobram ${fmtQty(free, u)} de ${p.name} para a semana.")
        }
        m.name = p.name
    }
    val i = if (m.id != 0) s.menuItems.indexOfFirst { it.id == m.id } else -1
    if (i >= 0) s.menuItems[i] = m else { m.id = s.nextMenuId++; s.menuItems.add(m) }
    syncUsoExpenses(s)
    return Res(true, "")
}

fun deleteMenuItem(s: AppState, id: Int) { s.menuItems.removeAll { it.id == id }; syncUsoExpenses(s) }

fun setMenuPeople(s: AppState, n: Int): Res {
    val old = s.menuPeople
    s.menuPeople = n.coerceIn(1, 20)
    val over = menuOverStock(s)
    if (over.isNotEmpty()) { s.menuPeople = old; return Res(false, "Não dá: falta estoque de ${over.joinToString { it.name }}.") }
    syncUsoExpenses(s)
    return Res(true, "")
}

/** Copia o cardápio de um dia para outros (substitui o que havia); para se faltar estoque. */
fun copyMenuDay(s: AppState, from: Int, to: List<Int>): Res {
    val backup = s.menuItems.toMutableList()
    val src = s.menuItems.filter { it.day == from }
    for (d in to) {
        if (d == from) continue
        s.menuItems.removeAll { it.day == d }
        src.forEach { o -> s.menuItems.add(MenuItem(s.nextMenuId++, d, o.meal, o.productId, o.name, o.qty, o.flat)) }
    }
    val over = menuOverStock(s)
    if (over.isNotEmpty()) { s.menuItems = backup; return Res(false, "Falta estoque para copiar: ${over.joinToString { it.name }}.") }
    syncUsoExpenses(s)
    return Res(true, "Cardápio copiado.")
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

/** v61 → v62: a lista separada de "produtos por uso" vira dados dos Produtos. */
fun migrateUso(s: AppState) {
    if (s.usoItems.isEmpty() && s.menuItems.none { it.usoId != null && it.productId == null }) return
    val map = mutableMapOf<Int, Int>()
    s.usoItems.forEach { u ->
        var p = s.products.find { it.name.equals(u.name, ignoreCase = true) }
        if (p == null) { p = Product(s.nextProductId++, u.name, "Alimentos", u.price); s.products.add(p) }
        if (p.packQty <= 0) { p.unit = u.unit; p.packQty = u.packQty; p.price = u.price }
        if (!u.menuOnly) { p.perUse = u.perUse; p.uses = u.uses; p.period = u.period }
        map[u.id] = p.id
    }
    s.menuItems.forEach { m -> if (m.productId == null && m.usoId != null) m.productId = map[m.usoId!!]; m.usoId = null }
    s.menuItems.removeAll { it.productId == null && it.flat == 0.0 && it.qty > 0 }
    // o que o cardápio já usava vira estoque, para nada ficar bloqueado
    s.products.forEach { p -> val w = menuWeekQty(s, p.id); if (w > p.stock) p.stock = w }
    s.usoItems.clear()
    syncUsoExpenses(s)
}
