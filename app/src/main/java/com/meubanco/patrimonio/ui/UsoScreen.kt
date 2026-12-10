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

private fun durText(d: Double): String = when {
    d < 1.5 -> "1 dia"
    d < 14 -> "${Math.round(d)} dias"
    d < 60 -> "${Math.round(d / 7)} semanas"
    d < 730 -> "${Math.round(d / DAYS_MONTH)} meses"
    else -> "${Math.round(d / 365.0)} anos"
}

/* ================= Por uso (consumo · cardápio · estoque) ================= */

@Composable
fun UsoSection() {
    var sub by remember { mutableStateOf("consumo") }
    ChipRow(listOf("consumo" to "📊 Consumo", "cardapio" to "🍽 Cardápio", "estoque" to "📦 Estoque"), sub) { sub = it }
    when (sub) {
        "cardapio" -> CardapioView()
        "estoque" -> EstoqueView()
        else -> ConsumoView()
    }
}

@Composable
private fun ConsumoView() {
    val s = state()
    var edit by remember { mutableStateOf<Product?>(null) }
    val dia = usoDailyTotal(s)
    Card {
        H2("Gastos por uso")
        Muted("Calculado com os seus Produtos: o que o cardápio da semana consome + o que você usa fora dele.")
        KV("Por dia", money(dia))
        KV("Por semana", money(dia * 7))
        KV("Por mês", money(dia * DAYS_MONTH), P.red)
        KV("Por ano", money(dia * 365))
        KV("• do cardápio", money(menuMonthly(s)) + "/mês")
        KV("• fora do cardápio", money(manualDailyCost(s) * DAYS_MONTH) + "/mês")
        Muted("O valor do mês entra nos gastos fixos como \"Gastos por uso\".")
    }
    val usados = s.products.filter { dailyQty(s, it) > 0 }.sortedByDescending { productDailyCost(s, it) }
    usados.forEach { p ->
        val u = puUnit(p)
        Card(onClick = { edit = p }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Txt(p.name, bold = true, modifier = Modifier.weight(1f)); Txt(money(productDailyCost(s, p) * DAYS_MONTH) + "/mês", bold = true)
            }
            val partes = mutableListOf<String>()
            val w = menuWeekQty(s, p.id); if (w > 0) partes.add("cardápio ${fmtQty(w, u)}/semana")
            val m = manualDailyQty(p); if (m > 0) partes.add("fora dele ${fmtQty(m * 7, u)}/semana")
            Muted(partes.joinToString(" · "))
            val d = stockDays(s, p)
            Muted(if (d != null) "Estoque ${fmtQty(p.stock, u)} dura ${durText(d)}" else "Sem estoque simulado")
        }
    }
    if (usados.isEmpty()) Muted("Nada sendo consumido ainda. Monte o cardápio ou, em Produtos, informe quanto usa de cada item fora do cardápio (ex.: detergente, café).")
    GhostButton("＋ Cadastrar produto") { edit = Product() }
    edit?.let { p -> ProductUseDialog(p) { edit = null } }
}

@Composable
private fun EstoqueView() {
    val s = state()
    var edit by remember { mutableStateOf<Product?>(null) }
    var add by remember { mutableStateOf(false) }
    Card {
        H2("Estoque simulado")
        Muted("Quanto você terá em casa. O cardápio da semana só pode usar o que está aqui.")
        KV("Valor do estoque", money(stockValue(s)))
    }
    val itens = s.products.filter { it.stock > 0 || menuWeekQty(s, it.id) > 0 }.sortedBy { it.name.lowercase() }
    itens.forEach { p ->
        val u = puUnit(p); val w = menuWeekQty(s, p.id); val livre = p.stock - w
        Card(onClick = { edit = p }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Txt(p.name, bold = true, modifier = Modifier.weight(1f)); Txt(fmtQty(p.stock, u), bold = true)
            }
            Muted("Cardápio usa ${fmtQty(w, u)}/semana · livre ${fmtQty(Math.max(0.0, livre), u)}" + (stockDays(s, p)?.let { " · dura ${durText(it)}" } ?: ""))
            if (livre < 0) Txt("Cardápio acima do estoque", color = P.red, style = T.small)
        }
    }
    if (itens.isEmpty()) Muted("Estoque vazio. Toque em ＋ para dizer quanto terá de cada produto (ex.: 5 kg de arroz).")
    PrimaryButton("＋ Item no estoque") { add = true }
    if (add) Sheet("Escolha o produto", { add = false }) {
        if (s.products.isEmpty()) Muted("Cadastre produtos primeiro (aba Produtos).")
        s.products.sortedBy { it.name.lowercase() }.forEach { p ->
            Row(Modifier.fillMaxWidth().clickable { add = false; edit = p }.padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Txt(p.name); Muted(if (p.stock > 0) fmtQty(p.stock, puUnit(p)) else "")
            }
        }
        GhostButton("＋ Novo produto") { add = false; edit = Product() }
    }
    edit?.let { p -> if (p.id == 0) ProductUseDialog(p) { edit = null } else StockDialog(p) { edit = null } }
}

@Composable
private fun StockDialog(p: Product, close: () -> Unit) {
    val s = state()
    var unit by remember { mutableStateOf(puUnit(p)) }
    var pack by remember { mutableStateOf<Double?>(if (p.packQty > 0) p.packQty else null) }
    var stock by remember { mutableStateOf<Double?>(if (p.stock > 0) p.stock else null) }
    FormDialog("Estoque: ${p.name}", close, "Salvar", {
        handle(Store.mutate { st ->
            val r = setStock(st, p.id, stock ?: 0.0)
            if (r.ok && !p.byWeight) { p.unit = unit; p.packQty = pack ?: 0.0; syncUsoExpenses(st) }
            r
        })
    }) {
        if (!p.byWeight) {
            Muted("Unidade"); ChipRow(USO_UNITS.map { it to it }, unit) { unit = it }
            NumField(pack, { pack = it }, "Quantidade na embalagem", suffix = unit)
            Muted("Preço da embalagem: ${formatBRL(p.price)} (edite em Produtos)")
        } else Muted("Vendido por peso: ${formatBRL(p.price)}/kg")
        NumField(stock, { stock = it }, "Quanto terá em estoque", suffix = if (p.byWeight) "kg" else unit)
        val w = menuWeekQty(s, p.id)
        if (w > 0) Muted("O cardápio usa ${fmtQty(w, puUnit(p))} por semana.")
    }
}

/* ================= Cadastro de produto com dados de uso ================= */

@Composable
fun ProductUseDialog(p: Product, close: () -> Unit) {
    val s = state()
    val isNew = p.id == 0
    var name by remember { mutableStateOf(p.name) }
    var price by remember { mutableStateOf<Double?>(if (isNew) null else p.price) }
    var cat by remember { mutableStateOf(p.category) }
    var kg by remember { mutableStateOf(p.byWeight) }
    var brand by remember { mutableStateOf(p.brand) }
    var code by remember { mutableStateOf(p.barcode) }
    var unit by remember { mutableStateOf(p.unit.ifBlank { "un" }) }
    var pack by remember { mutableStateOf<Double?>(if (p.packQty > 0) p.packQty else null) }
    var stock by remember { mutableStateOf<Double?>(if (p.stock > 0) p.stock else null) }
    var perUse by remember { mutableStateOf<Double?>(if (p.perUse > 0) p.perUse * smallFactor(puUnit(p)) else null) }
    var uses by remember { mutableStateOf<Double?>(if (p.uses > 0) p.uses else null) }
    var period by remember { mutableStateOf(p.period.toString()) }
    val u = if (kg) "kg" else unit
    FormDialog(if (isNew) "Novo produto" else "Editar produto", close, "Salvar", {
        val w = if (isNew) 0.0 else menuWeekQty(s, p.id)
        when {
            name.isBlank() -> { Ui.show("Informe o nome."); false }
            (stock ?: 0.0) + 1e-9 < w -> { Ui.show("O cardápio usa ${fmtQty(w, u)} por semana; o estoque não pode ser menor."); false }
            else -> {
                Store.mutate { st ->
                    val saved = saveProduct(st, if (isNew) null else p.id,
                        Product(p.id, name.trim(), cat.ifBlank { "Geral" }, price ?: 0.0, code.trim(), brand.trim(), p.variant, kg))
                    saveProductUse(st, saved, if (kg) "kg" else unit, if (kg) 1.0 else (pack ?: 0.0), stock ?: 0.0,
                        (perUse ?: 0.0) / smallFactor(u), uses ?: 0.0, period.toInt())
                }
                true
            }
        }
    }) {
        Field(name, { name = it }, "Nome")
        NumField(price, { price = it }, if (kg) "Preço por kg" else "Preço da embalagem", suffix = "R$")
        Field(cat, { cat = it }, "Categoria"); Field(brand, { brand = it }, "Marca"); Field(code, { code = it }, "Código de barras")
        SwitchRow("Vendido por peso (kg)", kg) { kg = it }
        H2("Gasto por uso")
        if (!kg) {
            Muted("Unidade"); ChipRow(USO_UNITS.map { it to it }, unit) { unit = it }
            NumField(pack, { pack = it }, "Quantidade na embalagem (ex.: 5 kg)", suffix = unit)
        }
        NumField(stock, { stock = it }, "Estoque simulado", suffix = u)
        Muted("Uso fora do cardápio (opcional): detergente, café, sabonete…")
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
        Muted("Faz parte do gasto por uso. Os ingredientes saem do Estoque, em quantidade por pessoa.")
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
            Muted("Os dias marcados terão o cardápio substituído (se houver estoque).")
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
    val noEstoque = s.products.filter { it.stock > 0 || it.id == m.productId }.sortedBy { it.name.lowercase() }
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
        Muted("Do estoque")
        ChipRow(noEstoque.map { it.id.toString() to it.name } + ("avulso" to "Item avulso"), src) { src = it }
        if (noEstoque.isEmpty()) Muted("Seu estoque está vazio. Adicione itens em Por uso › Estoque para usá-los aqui.")
        if (src == "avulso") {
            Field(name, { name = it }, "Nome (ex.: Pizza pedida)")
            NumField(flat, { flat = it }, "Valor total da refeição", suffix = "R$")
        } else {
            val p = s.products.find { it.id.toString() == src }
            if (p != null) {
                val u = puUnit(p)
                key(src) { NumField(qty, { qty = it }, "Quantidade por pessoa", suffix = smallUnit(u)) }
                Muted("Livre no estoque esta semana: ${fmtQty(Math.max(0.0, stockFreeForMenu(s, p, m.id)), u)}")
                val q = (qty ?: 0.0) / smallFactor(u)
                if (q > 0) Muted("Custo: ${formatBRL(q * puUnitCost(p) * s.menuPeople)} para ${s.menuPeople} pessoa(s)")
            }
        }
        if (!isNew) GhostButton("Excluir item", danger = true) { Store.mutate { deleteMenuItem(it, m.id) }; close() }
    }
}
