package com.meubanco.patrimonio.domain

import kotlinx.serialization.Serializable

/*
 * Gastos por uso: usa os itens de "Produtos".
 *  - o cardápio semanal calcula quanto de cada produto é preciso no mês (estoque necessário);
 *  - o estoque necessário × preço por unidade dá o valor que vai para os gastos fixos;
 *  - produtos também podem ter uso fora do cardápio (café, detergente…), que soma junto.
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
/** Estoque necessário no mês (na unidade do produto). */
fun monthQty(s: AppState, p: Product): Double = dailyQty(s, p) * DAYS_MONTH
/** Embalagens inteiras a comprar para o mês. */
fun packsNeeded(s: AppState, p: Product): Int { val q = monthQty(s, p); return if (q <= 0) 0 else Math.ceil(q / puPack(p) - 1e-9).toInt() }
fun monthCost(s: AppState, p: Product): Double = monthQty(s, p) * puUnitCost(p)
/* ---------- v67: estoque de casa ---------- */
private fun daysBetween(a: String, b: String): Long =
    try { java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.parse(a), java.time.LocalDate.parse(b)) } catch (e: Exception) { 0 }

/** Quanto ainda deve ter em casa hoje: o que foi conferido menos o consumo desde então. */
fun homeNow(s: AppState, p: Product): Double {
    if (p.homeQty <= 0) return 0.0
    val d = p.homeCheckedISO?.let { Math.max(0L, daysBetween(it, s.simDateISO)) } ?: 0L
    return Math.max(0.0, p.homeQty - dailyQty(s, p) * d)
}
/** Dias até acabar com o consumo atual (null = sem consumo). */
fun homeDaysLeft(s: AppState, p: Product): Double? { val q = dailyQty(s, p); return if (q > 0) homeNow(s, p) / q else null }
/** O que falta comprar para o mês, descontando o que tem em casa. */
fun buyQty(s: AppState, p: Product): Double = Math.max(0.0, monthQty(s, p) - homeNow(s, p))
fun buyPacks(s: AppState, p: Product): Int { val q = buyQty(s, p); return if (q <= 1e-9) 0 else Math.ceil(q / puPack(p) - 1e-9).toInt() }
fun isCleaning(p: Product): Boolean { val c = normTxt(p.category); return c.contains("limp") || c.contains("higien") }
fun homeItems(s: AppState): List<Product> = s.products.filter { it.homeQty > 0 || dailyQty(s, it) > 0 }

/** Conferência: grava o que realmente tem em casa hoje. */
fun setHomeStock(s: AppState, pid: Int, qty: Double): Res {
    val p = s.products.find { it.id == pid } ?: return Res.err("Produto não encontrado.")
    p.homeQty = round2(Math.max(0.0, qty) * 1000) / 1000.0
    p.homeCheckedISO = s.simDateISO
    syncUsoToShopping(s)
    return Res.ok("Estoque atualizado", "${p.name}: ${fmtQty(p.homeQty, puUnit(p))}")
}
fun addHomeStock(s: AppState, pid: Int, qty: Double) {
    val p = s.products.find { it.id == pid } ?: return
    p.homeQty = round2((homeNow(s, p) + Math.max(0.0, qty)) * 1000) / 1000.0
    p.homeCheckedISO = s.simDateISO
}
/** Itens riscados na lista (comprados) entram no estoque e saem da lista. */
fun storeBoughtItems(s: AppState): Res {
    val bought = s.shoppingList.filter { it.checked && it.productId != null }
    if (bought.isEmpty()) return Res.err("Risque na lista o que você comprou.")
    bought.forEach { it2 ->
        val p = s.products.find { it.id == it2.productId } ?: return@forEach
        addHomeStock(s, p.id, it2.weightKg ?: (it2.quantity * puPack(p)))
    }
    s.shoppingList.removeAll { it.checked && it.productId != null }
    syncUsoToShopping(s)
    return Res.ok("${bought.size} item(ns) guardados no estoque")
}

/** Produtos que ainda precisam ser comprados para o mês. */
fun neededProducts(s: AppState): List<Product> = s.products.filter { buyQty(s, it) > 1e-9 }
/** Itens avulsos do cardápio (sem produto), por mês. */
fun menuFlatMonthly(s: AppState): Double = s.menuItems.filter { it.productId == null }.sumOf { it.flat } / 7.0 * DAYS_MONTH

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

fun isLinkedExpense(s: AppState, id: Int): Boolean =
    id == s.shoppingLinkedExpenseId || id == s.usoLinkedExpenseId || id == s.menuLinkedExpenseId

/**
 * O estoque do mês entra direto na Lista de compras (embalagens inteiras) e o total da lista
 * alimenta o gasto fixo "Alimentação" — tudo num lugar só, sem gasto fixo separado.
 */
fun syncUsoExpenses(s: AppState) {
    listOf(s.usoLinkedExpenseId, s.menuLinkedExpenseId).forEach { id -> if (id != null) s.expenses.removeAll { it.id == id } }
    s.usoLinkedExpenseId = null; s.menuLinkedExpenseId = null
    syncUsoToShopping(s)
}

fun syncUsoToShopping(s: AppState) {
    val old = s.shoppingList.filter { it.fromUso }
    val checked = old.filter { it.checked }.map { it.productId to it.name }.toSet()
    s.shoppingList.removeAll { it.fromUso }
    neededProducts(s).sortedBy { it.name.lowercase() }.forEach { p ->
        if (p.price <= 0) return@forEach
        val item = if (p.byWeight) {
            val kg = Math.max(0.001, Math.round(buyQty(s, p) * 1000) / 1000.0)
            ShopItem(s.nextShoppingId++, p.name, p.category.ifEmpty { "Geral" }, round2(p.price * kg), 1, false, p.id, p.barcode, p.variant, kg, p.price, true)
        } else ShopItem(s.nextShoppingId++, p.name, p.category.ifEmpty { "Geral" }, p.price, buyPacks(s, p), false, p.id, p.barcode, p.variant, null, null, true)
        item.checked = (item.productId to item.name) in checked
        s.shoppingList.add(item)
    }
    // itens avulsos do cardápio (ex.: pizza): valor do mês
    s.menuItems.filter { it.productId == null && it.flat > 0 }.groupBy { it.name }.forEach { (name, its) ->
        val v = round2(its.sumOf { it.flat } / 7.0 * DAYS_MONTH)
        val item = ShopItem(s.nextShoppingId++, "$name (cardápio)", "Cardápio", v, 1, false, null, "", "", null, null, true)
        item.checked = (null to item.name) in checked
        s.shoppingList.add(item)
    }
    syncShoppingToFoodExpense(s)
}

/** Valor que o gasto por uso coloca na lista (embalagens inteiras + avulsos). */
fun usoListValue(s: AppState): Double = s.shoppingList.filter { it.fromUso }.sumOf { if (it.weightKg != null) it.price else it.price * it.quantity }

/* ---------- ações ---------- */
fun saveProductUse(s: AppState, p: Product, unit: String, packQty: Double, perUse: Double, uses: Double, period: Int) {
    p.unit = unit; p.packQty = packQty; p.perUse = Math.max(0.0, perUse); p.uses = Math.max(0.0, uses); p.period = period.coerceIn(0, 3)
    fixPackUnit(s, p)
    syncUsoExpenses(s)
}

/**
 * v68: "0,500 g" quase sempre quer dizer 0,5 kg (500 g). Embalagem em g/ml com menos de 10 vira kg/L,
 * e as quantidades já guardadas em g/ml (cardápio, uso, estoque) são convertidas junto.
 * Sem isso o custo por grama saía 1.000 vezes maior.
 */
fun fixPackUnit(s: AppState, p: Product): Boolean {
    if (p.byWeight || p.packQty <= 0 || p.packQty >= 10) return false
    val big = when (p.unit) { "g" -> "kg"; "ml" -> "L"; else -> return false }
    p.unit = big
    p.perUse /= 1000.0
    p.homeQty /= 1000.0
    s.menuItems.filter { it.productId == p.id }.forEach { it.qty /= 1000.0 }
    return true
}

/** Pacote com peso ou volume (macarrão 1 un = 0,25 kg): o estoque é contado em unidades. */
fun countsInPacks(p: Product): Boolean = !p.byWeight && p.packQty > 0 && puUnit(p) != "un"
fun fmtUn(v: Double): String { val r = Math.round(v * 100.0) / 100.0; return (if (r == Math.floor(r)) r.toLong().toString() else r.toString().replace('.', ',')) + " un" }
/** Quantidade em casa do jeito que se conta: "4,5 un (1,125 kg)", ou só "1,8 kg" / "12 un". */
fun fmtStock(p: Product, q: Double): String {
    val u = puUnit(p)
    if (!countsInPacks(p)) return fmtQty(q, u)
    val big = if (u == "g" || u == "ml") (if (u == "g") "kg" else "L") else u
    val inBig = if (u == "g" || u == "ml") q / 1000.0 else q
    val r = Math.round(inBig * 1000.0) / 1000.0
    return fmtUn(q / puPack(p)) + " (" + (if (r == Math.floor(r)) r.toLong().toString() else r.toString().replace('.', ',')) + " " + big + ")"
}

/** Preço por kg, por litro ou por unidade, para conferir se o cadastro faz sentido. */
fun unitPriceLabel(p: Product): String {
    if (p.price <= 0) return ""
    val u = puUnit(p); val per = puUnitCost(p)
    return when (u) {
        "g" -> formatBRL(per * 1000) + "/kg"
        "ml" -> formatBRL(per * 1000) + "/L"
        "kg", "L" -> formatBRL(per) + "/" + u
        else -> formatBRL(per) + "/un"
    }
}

/** Salva um item do cardápio. */
fun saveMenuItem(s: AppState, m: MenuItem): Res {
    val pid = m.productId
    if (pid != null) {
        val p = s.products.find { it.id == pid } ?: return Res(false, "Produto não encontrado.")
        m.name = p.name
    }
    val i = if (m.id != 0) s.menuItems.indexOfFirst { it.id == m.id } else -1
    if (i >= 0) s.menuItems[i] = m else { m.id = s.nextMenuId++; s.menuItems.add(m) }
    syncUsoExpenses(s)
    return Res(true, "")
}

fun deleteMenuItem(s: AppState, id: Int) { s.menuItems.removeAll { it.id == id }; syncUsoExpenses(s) }

fun setMenuPeople(s: AppState, n: Int): Res {
    s.menuPeople = n.coerceIn(1, 20)
    syncUsoExpenses(s)
    return Res(true, "")
}

/** Copia o cardápio de um dia para outros (substitui o que havia). */
fun copyMenuDay(s: AppState, from: Int, to: List<Int>): Res {
    val src = s.menuItems.filter { it.day == from }
    for (d in to) {
        if (d == from) continue
        s.menuItems.removeAll { it.day == d }
        src.forEach { o -> s.menuItems.add(MenuItem(s.nextMenuId++, d, o.meal, o.productId, o.name, o.qty, o.flat)) }
    }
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
    if (s.usoItems.isEmpty() && s.menuItems.none { it.usoId != null && it.productId == null }) { syncUsoExpenses(s); return }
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
    s.usoItems.clear()
    syncUsoExpenses(s)
}
