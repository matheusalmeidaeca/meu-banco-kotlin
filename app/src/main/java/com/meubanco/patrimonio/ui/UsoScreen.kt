package com.meubanco.patrimonio.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.meubanco.patrimonio.data.Store
import com.meubanco.patrimonio.domain.*


/* ================= Por uso: cardápio → estoque do mês → gastos fixos ================= */

@Composable
fun UsoSection() {
    var sub by remember { mutableStateOf("cardapio") }
    ChipRow(listOf("cardapio" to "🍽 Cardápio", "limpeza" to "🧴 Limpeza e casa", "estoque" to "📦 Estoque", "resumo" to "💰 Resumo"), sub) { sub = it }
    when (sub) {
        "limpeza" -> LimpezaView()
        "estoque" -> EstoqueView()
        "resumo" -> ResumoView()
        else -> CardapioView()
    }
}

private fun durTxt(d: Double): String = when {
    d < 1 -> "acaba hoje"
    d < 1.5 -> "dura 1 dia"
    d < 60 -> "dura ${Math.floor(d).toInt()} dias"
    else -> "dura ${Math.round(d / DAYS_MONTH)} meses"
}

@Composable
private fun EstoqueView() {
    val s = state()
    var edit by remember { mutableStateOf<Product?>(null) }
    var stockOf by remember { mutableStateOf<Product?>(null) }
    var check by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf(false) }
    val itens = homeItems(s).sortedBy { homeDaysLeft(s, it) ?: Double.MAX_VALUE }
    val acabando = itens.count { (homeDaysLeft(s, it) ?: 99.0) < 7 }
    Card {
        H2("📦 Estoque de casa")
        Muted("Diga o que tem em casa. O app desconta o consumo do cardápio e da limpeza a cada dia e põe na lista de compras só o que falta para o mês.")
        KV("Itens que acabam em até 7 dias", acabando.toString(), if (acabando > 0) P.red else P.text)
        KV("Compra que falta para o mês", money(usoListValue(s)), P.gold)
        PrimaryButton("📋 Verificar estoque", Modifier.fillMaxWidth()) { check = true }
        GhostButton("＋ Adicionar ao estoque", Modifier.fillMaxWidth()) { pick = true }
    }
    itens.forEach { p ->
        val u = puUnit(p); val now = homeNow(s, p); val left = homeDaysLeft(s, p); val packs = buyPacks(s, p)
        Card(onClick = { stockOf = p }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Txt(p.name, bold = true, modifier = Modifier.weight(1f))
                Txt(if (now > 0) "~" + fmtStock(p, now) else "acabou", bold = true, color = if (now <= 0) P.red else P.text)
            }
            if (left != null) Txt(durTxt(left), style = T.small, color = if (left < 7) P.red else if (left < 15) P.gold else P.green)
            Muted("Mês precisa ${fmtQty(monthQty(s, p), u)}" + (if (p.homeCheckedISO != null) " · conferido em ${formatSimDate(p.homeCheckedISO!!)}" else ""))
            Muted(when {
                p.price <= 0 && buyQty(s, p) > 0 -> "Sem preço: informe em Produtos para entrar na lista"
                buyQty(s, p) <= 0 -> "Coberto para o mês ✓"
                p.byWeight -> "Comprar ${fmtQty(buyQty(s, p), u)}"
                else -> "Comprar $packs × ${fmtQty(puPack(p), u)} (${formatBRL(packs * p.price)})"
            })
        }
    }
    if (itens.isEmpty()) Muted("Nada no estoque ainda. Monte o cardápio ou cadastre produtos de limpeza e diga o que tem em casa.")
    if (pick) Sheet("Qual produto?", { pick = false }) {
        s.products.sortedBy { it.name.lowercase() }.forEach { p ->
            Row(Modifier.fillMaxWidth().clickable { pick = false; stockOf = p }.padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Txt(p.name); Muted(if (p.homeQty > 0) fmtStock(p, homeNow(s, p)) else "")
            }
        }
        GhostButton("＋ Novo produto") { pick = false; edit = Product() }
    }
    if (check) StockCheckDialog(itens.ifEmpty { s.products }) { check = false }
    stockOf?.let { p -> HomeStockDialog(p) { stockOf = null } }
    edit?.let { p -> ProductUseDialog(p) { edit = null } }
}

@Composable
private fun HomeStockDialog(p: Product, close: () -> Unit) {
    val s = state(); val u = puUnit(p)
    val f = if (countsInPacks(p)) puPack(p) else 1.0
    var qty by remember { mutableStateOf<Double?>((homeNow(s, p) / f).takeIf { it > 0 }?.let { Math.round(it * 100) / 100.0 }) }
    var edit by remember { mutableStateOf(false) }
    FormDialog("Em casa: ${p.name}", close, "Salvar", { handle(Store.mutate { setHomeStock(it, p.id, (qty ?: 0.0) * f) }) }) {
        NumField(qty, { qty = it }, if (countsInPacks(p)) "Quantas unidades tem (pode ser 4,5)" else "Quanto tem agora", suffix = if (countsInPacks(p)) "un" else u)
        if (countsInPacks(p)) Muted("1 un = ${fmtQty(p.packQty, u)}" + ((qty ?: 0.0).takeIf { it > 0 }?.let { " · total ${fmtStock(p, it * f)}" } ?: ""))
        if (!p.byWeight && p.packQty <= 0) Txt("Informe o tamanho da embalagem para calcular a compra.", color = P.gold, style = T.small)
        dailyQty(s, p).takeIf { it > 0 }?.let { Muted("Consumo: ${fmtQty(it * 7, u)} por semana") }
        GhostButton("Editar produto (preço, embalagem, uso)") { edit = true }
    }
    if (edit) ProductUseDialog(p) { edit = false }
}

/** Conferência rápida: uma linha por produto, já preenchida com a estimativa de hoje. */
@Composable
private fun StockCheckDialog(items: List<Product>, close: () -> Unit) {
    val s = state()
    fun f(p: Product) = if (countsInPacks(p)) puPack(p) else 1.0
    val vals = remember { mutableStateMapOf<Int, Double?>().apply { items.forEach { put(it.id, Math.round(homeNow(s, it) / f(it) * 100) / 100.0) } } }
    FormDialog("Verificar estoque", close, "Salvar contagem", {
        Store.mutate { st -> items.forEach { p -> setHomeStock(st, p.id, (vals[p.id] ?: 0.0) * f(p)) } }
        Ui.show("Estoque conferido", "${items.size} produto(s)"); true
    }) {
        Muted("Confira cada item e corrija o que for diferente. O que você salvar vira a contagem de hoje.")
        items.sortedBy { it.name.lowercase() }.forEach { p ->
            NumField(vals[p.id], { vals[p.id] = it }, p.name + if (countsInPacks(p)) " (1 un = ${fmtQty(p.packQty, puUnit(p))})" else "", suffix = if (countsInPacks(p)) "un" else puUnit(p))
        }
    }
}

/* ---------- Limpeza e casa: uso fora do cardápio ---------- */

@Composable
private fun LimpezaView() {
    val s = state()
    var edit by remember { mutableStateOf<Product?>(null) }
    val itens = s.products.filter { isCleaning(it) || manualDailyQty(it) > 0 }.sortedBy { it.name.lowercase() }
    Card {
        H2("🧴 Limpeza e casa")
        Muted("Produtos que não entram no cardápio: detergente, sabão, papel higiênico, gás… Informe quanto usa e com que frequência; o consumo baixa o estoque e entra na lista de compras.")
        KV("Custo por mês", money(itens.sumOf { manualDailyQty(it) * puUnitCost(it) } * DAYS_MONTH))
        PrimaryButton("＋ Produto de limpeza", Modifier.fillMaxWidth()) { edit = Product(category = "Limpeza") }
    }
    itens.forEach { p ->
        val u = puUnit(p); val m = manualDailyQty(p)
        Card(onClick = { edit = p }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Txt(p.name, bold = true, modifier = Modifier.weight(1f)); Txt(money(m * puUnitCost(p) * DAYS_MONTH) + "/mês", bold = true)
            }
            Muted(if (m > 0) "Usa ${fmtQty(m * 7, u)} por semana" else "Sem uso informado: toque para dizer quanto usa")
            homeDaysLeft(s, p)?.let { Muted("Em casa ~${fmtStock(p, homeNow(s, p))} · ${durTxt(it)}") }
        }
    }
    if (itens.isEmpty()) Muted("Nenhum produto de limpeza ainda.")
    edit?.let { p -> ProductUseDialog(p) { edit = null } }
}

@Composable
private fun ResumoView() {
    val s = state()
    var edit by remember { mutableStateOf<Product?>(null) }
    val dia = usoDailyTotal(s)
    Card {
        H2("Gastos por uso")
        KV("Por dia", money(dia))
        KV("Por semana", money(dia * 7))
        KV("Por mês", money(dia * DAYS_MONTH), P.red)
        KV("Por ano", money(dia * 365))
        KV("• do cardápio", money(menuMonthly(s)) + "/mês")
        KV("• fora do cardápio", money(manualDailyCost(s) * DAYS_MONTH) + "/mês")
        KV("Na lista de compras (embalagens inteiras)", money(usoListValue(s)) + "/mês")
        Muted("Tudo entra na Lista de compras, que alimenta o gasto fixo \"Alimentação\".")
    }
    Card {
        H2("Uso fora do cardápio")
        Muted("Café, detergente, sabonete… Informe em Produtos quanto usa e com que frequência.")
        s.products.filter { manualDailyQty(it) > 0 }.forEach { p ->
            Row(Modifier.fillMaxWidth().clickable { edit = p }.padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Txt(p.name, modifier = Modifier.weight(1f)); Muted(formatBRL(manualDailyQty(p) * puUnitCost(p) * DAYS_MONTH) + "/mês")
            }
        }
        GhostButton("＋ Produto") { edit = Product() }
    }
    edit?.let { p -> ProductUseDialog(p) { edit = null } }
}

/* ================= Cadastro de produto com dados de uso ================= */

@Composable
fun ProductUseDialog(p: Product, close: () -> Unit) {
    val isNew = p.id == 0
    var name by remember { mutableStateOf(p.name) }
    var price by remember { mutableStateOf<Double?>(if (isNew) null else p.price) }
    var cat by remember { mutableStateOf(p.category) }
    var brand by remember { mutableStateOf(p.brand) }
    var code by remember { mutableStateOf(p.barcode) }
    // como é vendido: pacote (1 un = 0,25 kg), granel (kg = kg) ou unidade (un = un)
    var mode by remember { mutableStateOf(when { p.byWeight -> "granel"; p.unit == "un" || (p.unit.isBlank() && !isNew) -> "unidade"; else -> "pacote" }) }
    var unit by remember { mutableStateOf(p.unit.takeIf { it in listOf("kg", "g", "L", "ml") } ?: "kg") }
    var pack by remember { mutableStateOf<Double?>(if (p.packQty > 0) p.packQty else null) }
    var perUse by remember { mutableStateOf<Double?>(if (p.perUse > 0) p.perUse * smallFactor(puUnit(p)) else null) }
    var uses by remember { mutableStateOf<Double?>(if (p.uses > 0) p.uses else null) }
    var period by remember { mutableStateOf(p.period.toString()) }
    val kg = mode == "granel"
    val u = when (mode) { "granel" -> "kg"; "unidade" -> "un"; else -> unit }
    FormDialog(if (isNew) "Novo produto" else "Editar produto", close, "Salvar", {
        when {
            name.isBlank() -> { Ui.show("Informe o nome."); false }
            mode == "pacote" && (pack ?: 0.0) <= 0 -> { Ui.show("Informe quanto tem em 1 pacote."); false }
            else -> {
                Store.mutate { st ->
                    val saved = saveProduct(st, if (isNew) null else p.id,
                        Product(p.id, name.trim(), cat.ifBlank { "Geral" }, price ?: 0.0, code.trim(), brand.trim(), p.variant, kg))
                    saveProductUse(st, saved, u, when (mode) { "granel" -> 1.0; "unidade" -> Math.max(1.0, pack ?: 1.0); else -> pack ?: 0.0 },
                        (perUse ?: 0.0) / smallFactor(u), uses ?: 0.0, period.toInt())
                }
                true
            }
        }
    }) {
        Field(name, { name = it }, "Nome")
        Muted("Como é vendido")
        ChipRow(listOf("pacote" to "Pacote (1 un = kg/L)", "granel" to "A granel (kg)", "unidade" to "Por unidade"), mode) { mode = it }
        when (mode) {
            "pacote" -> {
                ChipRow(listOf("kg" to "kg", "g" to "g", "L" to "L", "ml" to "ml"), unit) { unit = it }
                NumField(pack, { pack = it }, "1 unidade (pacote) tem", suffix = unit)
                NumField(price, { price = it }, "Preço de 1 unidade", suffix = "R$")
            }
            "granel" -> NumField(price, { price = it }, "Preço por kg", suffix = "R$")
            else -> {
                NumField(pack, { pack = it }, "Unidades na embalagem (ex.: 30 ovos, 12 rolos)", suffix = "un")
                NumField(price, { price = it }, "Preço da embalagem", suffix = "R$")
            }
        }
        val pk = pack ?: 0.0
        if (mode == "pacote" && (unit == "g" || unit == "ml") && pk > 0 && pk < 10)
            Txt("${fmtPlain(pk)} $unit é muito pouco. Vou salvar como ${fmtPlain(pk)} ${if (unit == "g") "kg" else "L"} (${fmtPlain(pk * 1000)} $unit).", color = P.gold, style = T.small)
        if ((price ?: 0.0) > 0) {
            val prev = Product(price = price ?: 0.0, byWeight = kg, unit = u, packQty = when (mode) { "granel" -> 1.0; "unidade" -> Math.max(1.0, pk); else -> pk })
            if (mode == "pacote" && pk > 0) { val ph = Product(price = prev.price, unit = u, packQty = pk); fixPackUnit(AppState(), ph); Muted("1 un = ${fmtQty(ph.packQty, ph.unit)} · sai a ${unitPriceLabel(ph)}") }
            else if (mode == "unidade") Muted("Sai a ${unitPriceLabel(prev)}")
        }
        Field(cat, { cat = it }, "Categoria"); Field(brand, { brand = it }, "Marca"); Field(code, { code = it }, "Código de barras")
        H2(if (isCleaning(p) || cat.lowercase().contains("limp")) "Quanto usa (limpeza e casa)" else "Uso fora do cardápio (opcional)")
        Muted("Ex.: café, sabonete, detergente. O que vai no cardápio é informado lá.")
        NumField(perUse, { perUse = it }, "Quanto usa a cada vez", suffix = smallUnit(u))
        NumField(uses, { uses = it }, "Quantas vezes")
        ChipRow(USO_PERIODS.mapIndexed { i, t -> i.toString() to t }, period) { period = it }
        if (!isNew) GhostButton("Excluir produto", danger = true) { Store.mutate { deleteProduct(it, p.id) }; close() }
    }
}

/* ================= Cardápio semanal ================= */

@Composable
private fun CardapioView() {
    val s = state()
    val ctx = LocalContext.current
    var day by remember { mutableStateOf(AppClock.today().dayOfWeek.value - 1) }
    var edit by remember { mutableStateOf<MenuItem?>(null) }
    var copy by remember { mutableStateOf(false) }
    Card {
        H2("Cardápio semanal")
        KV("Semana", money(menuWeekCost(s)))
        KV("Mês", money(menuMonthly(s)), P.red)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt("Pessoas na mesa", modifier = Modifier.weight(1f))
            GhostButton("−") { handle(Store.mutate { setMenuPeople(it, it.menuPeople - 1) }) }
            Txt(s.menuPeople.toString(), style = T.title, bold = true)
            GhostButton("+") { handle(Store.mutate { setMenuPeople(it, it.menuPeople + 1) }) }
        }
        Muted("Os ingredientes vêm dos seus Produtos, em quantidade por pessoa. Daqui sai o estoque necessário do mês (aba 2).")
    }
    ChipRow(MENU_DAYS.mapIndexed { i, d -> i.toString() to d.take(3) }, day.toString()) { day = it.toInt() }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Txt(MENU_DAYS[day], style = T.title, bold = true)
        Txt(money(menuDayCost(s, day)), style = T.title, bold = true)
    }
    MENU_MEALS.forEachIndexed { r, meal ->
        Card {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Txt(meal, bold = true); Txt(money(menuMealCost(s, day, r)), color = P.green)
            }
            s.menuItems.filter { it.day == day && it.meal == r }.forEach { m ->
                val p = s.products.find { it.id == m.productId }
                val det = when { m.productId == null -> "avulso"; p == null -> "produto removido"; else -> fmtQty(m.qty, puUnit(p)) + "/pessoa" }
                Row(Modifier.fillMaxWidth().clickable { edit = m }.padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Muted("• ${m.name} ($det)", Modifier.weight(1f)); Muted(formatBRL(menuItemCost(s, m)))
                }
            }
            TextButton({ edit = MenuItem(0, day, r) }) { Txt("＋ Adicionar", color = P.brand, bold = true) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GhostButton("Copiar dia", Modifier.weight(1f)) {
            if (s.menuItems.none { it.day == day }) Ui.show("Este dia está vazio.") else copy = true
        }
        GhostButton("Compartilhar", Modifier.weight(1f)) {
            if (s.menuItems.isEmpty()) Ui.show("O cardápio está vazio.") else shareText(ctx, menuShareText(s), "Compartilhar cardápio")
        }
    }
    edit?.let { m -> MenuDialog(m) { edit = null } }
    if (copy) {
        var sel by remember { mutableStateOf(setOf<Int>()) }
        FormDialog("Copiar ${MENU_DAYS[day]} para…", { copy = false }, "Copiar", {
            if (sel.isEmpty()) false else handle(Store.mutate { copyMenuDay(it, day, sel.toList()) })
        }) {
            Muted("Os dias marcados terão o cardápio substituído.")
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MENU_DAYS.forEachIndexed { i, d -> if (i != day) Chip(d, i in sel) { sel = if (i in sel) sel - i else sel + i } }
            }
        }
    }
}

@Composable
private fun MenuDialog(m: MenuItem, close: () -> Unit) {
    val s = state()
    val isNew = m.id == 0
    val noEstoque = s.products.filter { !isCleaning(it) || it.id == m.productId }.sortedBy { it.name.lowercase() }
    var src by remember { mutableStateOf(m.productId?.toString() ?: (noEstoque.firstOrNull()?.id?.toString() ?: "avulso")) }
    var name by remember { mutableStateOf(if (m.productId == null) m.name else "") }
    val p0 = s.products.find { it.id == m.productId }
    var qty by remember { mutableStateOf<Double?>(if (p0 == null) null else m.qty * smallFactor(puUnit(p0))) }
    var flat by remember { mutableStateOf<Double?>(if (isNew || m.productId != null) null else m.flat) }
    FormDialog((if (isNew) "Adicionar em " else "Editar em ") + MENU_MEALS[m.meal], close, "Salvar", {
        if (src == "avulso") {
            if (name.isBlank()) { Ui.show("Dê um nome ao item."); false }
            else handle(Store.mutate { saveMenuItem(it, MenuItem(m.id, m.day, m.meal, null, name.trim(), 0.0, flat ?: 0.0)) })
        } else {
            val p = s.products.find { it.id.toString() == src }
            if (p == null || (qty ?: 0.0) <= 0) { Ui.show("Informe a quantidade por pessoa."); false }
            else handle(Store.mutate { saveMenuItem(it, MenuItem(m.id, m.day, m.meal, p.id, p.name, qty!! / smallFactor(puUnit(p)), 0.0)) })
        }
    }) {
        Muted("Ingrediente (dos seus Produtos)")
        ChipRow(noEstoque.map { it.id.toString() to it.name } + ("avulso" to "Item avulso"), src) { src = it }
        if (noEstoque.isEmpty()) Muted("Cadastre produtos na aba Produtos (nome, preço e tamanho da embalagem) para usá-los aqui.")
        if (src == "avulso") {
            Field(name, { name = it }, "Nome (ex.: Pizza pedida)")
            NumField(flat, { flat = it }, "Valor total da refeição", suffix = "R$")
        } else {
            val p = s.products.find { it.id.toString() == src }
            if (p != null) {
                val u = puUnit(p)
                key(src) { NumField(qty, { qty = it }, "Quantidade por pessoa", suffix = smallUnit(u)) }
                if (p.price <= 0 || (!p.byWeight && p.packQty <= 0)) Txt("Informe preço e tamanho da embalagem em Produtos para calcular o custo.", color = P.red, style = T.small)
                val q = (qty ?: 0.0) / smallFactor(u)
                if (q > 0) Muted("Custo: ${formatBRL(q * puUnitCost(p) * s.menuPeople)} para ${s.menuPeople} pessoa(s)")
            }
        }
        if (!isNew) GhostButton("Excluir item", danger = true) { Store.mutate { deleteMenuItem(it, m.id) }; close() }
    }
}
