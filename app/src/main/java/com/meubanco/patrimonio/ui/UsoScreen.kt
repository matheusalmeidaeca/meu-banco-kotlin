package com.meubanco.patrimonio.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.meubanco.patrimonio.data.Store
import com.meubanco.patrimonio.domain.*

private fun nUso(v: Double): String = fmtPlain(Math.round(v * 100.0) / 100.0)

private fun durText(d: Double): String = when {
    d < 1.5 -> "1 dia"
    d < 60 -> "${Math.round(d)} dias"
    d < 730 -> "${Math.round(d / DAYS_MONTH)} meses"
    else -> "${fmtPlain(Math.round(d / 365.0 * 10.0) / 10.0)} anos"
}

/* ---------- Produtos por uso ---------- */

@Composable
fun UsoSection() {
    val s = state()
    var edit by remember { mutableStateOf<UsoItem?>(null) }
    val dia = s.usoItems.sumOf { usoDaily(it) }
    Card {
        H2("Gastos por uso")
        Muted("Produtos que você consome aos poucos: informe o preço da embalagem, quanto usa por vez e com que frequência.")
        KV("Por dia", money(dia))
        KV("Por semana", money(dia * 7))
        KV("Por mês", money(dia * DAYS_MONTH), P.red)
        KV("Por ano", money(dia * 365))
        Muted("O valor do mês entra nos gastos fixos como \"Produtos por uso\".")
        PrimaryButton("＋ Produto") { edit = UsoItem() }
    }
    s.usoItems.sortedByDescending { usoMonthly(it) }.forEach { p ->
        Card(onClick = { edit = p }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Txt(p.name, bold = true, modifier = Modifier.weight(1f))
                Txt(if (p.menuOnly) "no cardápio" else money(usoMonthly(p)) + "/mês", bold = true, color = if (p.menuOnly) P.muted else P.text)
            }
            val un = if (p.unit.isBlank()) "" else " " + p.unit
            val dura = usoDaysLast(p)
            Muted("Usa ${nUso(p.perUse)}$un, ${nUso(p.uses)}x ${USO_PERIODS[p.period.coerceIn(0, 3)]} · embalagem ${formatBRL(p.price)} (${nUso(p.packQty)}$un)" +
                (if (dura != null) " · dura ${durText(dura)}" else "") +
                (if (p.menuOnly) "\nContado só pelo cardápio" else " · ${formatBRL(usoDaily(p))}/dia"))
        }
    }
    if (s.usoItems.isEmpty()) Muted("Nenhum produto ainda. Ex.: arroz 5 kg por R$ 25, usa 200 g por dia.")
    edit?.let { p -> UsoDialog(p) { edit = null } }
}

@Composable
private fun UsoDialog(p: UsoItem, close: () -> Unit) {
    val isNew = p.id == 0
    var name by remember { mutableStateOf(p.name) }
    var unit by remember { mutableStateOf(p.unit) }
    var price by remember { mutableStateOf<Double?>(if (isNew) null else p.price) }
    var pack by remember { mutableStateOf<Double?>(if (isNew) null else p.packQty) }
    var per by remember { mutableStateOf<Double?>(if (isNew) null else p.perUse) }
    var uses by remember { mutableStateOf<Double?>(if (isNew) 1.0 else p.uses) }
    var period by remember { mutableStateOf(p.period.toString()) }
    var menuOnly by remember { mutableStateOf(p.menuOnly) }
    FormDialog(if (isNew) "Novo produto por uso" else "Editar produto", close, "Salvar", {
        val msg = when {
            name.isBlank() -> "Informe o nome."
            (pack ?: 0.0) <= 0 -> "A quantidade da embalagem deve ser maior que zero."
            (price ?: -1.0) < 0 -> "Informe o preço da embalagem."
            else -> null
        }
        if (msg != null) { Ui.show(msg); false } else {
            Store.mutate { saveUsoItem(it, if (isNew) null else p.id,
                UsoItem(p.id, name.trim(), unit.trim(), price ?: 0.0, pack ?: 1.0, per ?: 0.0, uses ?: 0.0, period.toInt(), menuOnly)) }
            true
        }
    }) {
        Field(name, { name = it }, "Nome (ex.: Arroz)")
        Field(unit, { unit = it }, "Unidade (g, ml, un, kg…)")
        NumField(price, { price = it }, "Preço da embalagem", suffix = "R$")
        NumField(pack, { pack = it }, "Quantidade na embalagem", suffix = unit.ifBlank { null })
        NumField(per, { per = it }, "Quanto usa a cada vez", suffix = unit.ifBlank { null })
        NumField(uses, { uses = it }, "Quantas vezes usa")
        ChipRow(USO_PERIODS.mapIndexed { i, t -> i.toString() to t }, period) { period = it }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("Contar só no cardápio")
                Muted("Use para ingredientes que já entram pelo cardápio, para não somar duas vezes.")
            }
            Switch(menuOnly, { menuOnly = it }, colors = SwitchDefaults.colors(checkedTrackColor = P.brand))
        }
        Muted("Use a mesma unidade na embalagem e no uso (ex.: tudo em gramas).")
        if (!isNew) GhostButton("Excluir produto", danger = true) { Store.mutate { deleteUsoItem(it, p.id) }; close() }
    }
}

/* ---------- Cardápio semanal ---------- */

@Composable
fun CardapioSection() {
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
            GhostButton("−") { Store.mutate { setMenuPeople(it, it.menuPeople - 1) } }
            Txt(s.menuPeople.toString(), style = T.title, bold = true)
            GhostButton("+") { Store.mutate { setMenuPeople(it, it.menuPeople + 1) } }
        }
        Muted("O valor do mês entra nos gastos fixos como \"Cardápio semanal\". Ingredientes vêm da aba Por uso (quantidade por pessoa).")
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
                val p = s.usoItems.find { it.id == m.usoId }
                val det = when { m.usoId == null -> "avulso"; p == null -> "produto removido"
                    else -> nUso(m.qty) + (if (p.unit.isBlank()) "" else " " + p.unit) + "/pessoa" }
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
            if (sel.isEmpty()) false else { Store.mutate { copyMenuDay(it, day, sel.toList()) }; Ui.show("Cardápio copiado."); true }
        }) {
            Muted("Os dias marcados terão o cardápio substituído.")
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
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
    var src by remember { mutableStateOf(m.usoId?.toString() ?: "avulso") }
    var name by remember { mutableStateOf(if (m.usoId == null) m.name else "") }
    var qty by remember { mutableStateOf<Double?>(if (isNew || m.usoId == null) null else m.qty) }
    var flat by remember { mutableStateOf<Double?>(if (isNew || m.usoId != null) null else m.flat) }
    FormDialog((if (isNew) "Adicionar em " else "Editar em ") + MENU_MEALS[m.meal], close, "Salvar", {
        if (src == "avulso") {
            if (name.isBlank()) { Ui.show("Dê um nome ao item."); false }
            else { Store.mutate { saveMenuItem(it, MenuItem(m.id, m.day, m.meal, null, name.trim(), 0.0, flat ?: 0.0)) }; true }
        } else {
            val p = s.usoItems.find { it.id.toString() == src }
            if (p == null || (qty ?: 0.0) <= 0) { Ui.show("Informe a quantidade por pessoa."); false }
            else { Store.mutate { saveMenuItem(it, MenuItem(m.id, m.day, m.meal, p.id, p.name, qty!!, 0.0)) }; true }
        }
    }) {
        Muted("Ingrediente")
        ChipRow(listOf("avulso" to "Item avulso") + s.usoItems.map { it.id.toString() to it.name }, src) { src = it }
        if (s.usoItems.isEmpty()) Muted("Cadastre produtos na aba Por uso para usá-los como ingredientes.")
        if (src == "avulso") {
            Field(name, { name = it }, "Nome (ex.: Pizza pedida)")
            NumField(flat, { flat = it }, "Valor total da refeição", suffix = "R$")
        } else {
            val p = s.usoItems.find { it.id.toString() == src }
            key(src) { NumField(qty, { qty = it }, "Quantidade por pessoa", suffix = p?.unit?.ifBlank { null }) }
            if (p != null && (qty ?: 0.0) > 0) Muted("Custo: " + formatBRL((qty ?: 0.0) * usoUnitCost(p) * s.menuPeople) + " para ${s.menuPeople} pessoa(s)")
        }
        if (!isNew) GhostButton("Excluir item", danger = true) { Store.mutate { deleteMenuItem(it, m.id) }; close() }
    }
}
