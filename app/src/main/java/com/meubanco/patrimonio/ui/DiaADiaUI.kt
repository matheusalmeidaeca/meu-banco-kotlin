package com.meubanco.patrimonio.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.meubanco.patrimonio.data.Store
import com.meubanco.patrimonio.domain.*

/* ============================================================
   v60: lançamento rápido com "onde", contas do mês, quanto posso gastar e casal.
   ============================================================ */

/** Campos de um gasto livre: valor, onde (opcional) e categoria, que muda sozinha quando o app já conhece o lugar. */
@Composable
fun SpendFields(v: Double?, onV: (Double?) -> Unit, where: String, onWhere: (String) -> Unit, cat: String, onCat: (String) -> Unit) {
    val s = state()
    NumField(v, onV, "Valor", suffix = "R$")
    Field(where, { w -> onWhere(w); learnedCategory(s, w)?.let(onCat) }, "Onde (opcional, ex.: Padaria do Zé)")
    ChipRow(s.freeSpendCategories.map { it to it }, cat, onCat)
    if (where.isNotBlank() && learnedCategory(s, where) == cat) Muted("Categoria lembrada da última vez.")
    Muted("Saldo: ${money(s.cash)}")
}

/** Janela "Registrar gasto" (atalho, widget e aba Gastos). */
@Composable
fun QuickSpendDialog(title: String = "Registrar gasto", onClose: () -> Unit) {
    val s = state()
    var v by remember { mutableStateOf<Double?>(null) }
    var where by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf(s.freeSpendCategories.firstOrNull() ?: "Outro") }
    FormDialog(title, onClose, "Registrar", { handle(Store.mutate { spendFree(it, v ?: 0.0, cat, where) }) }) {
        SpendFields(v, { v = it }, where, { where = it }, cat, { cat = it })
    }
}

/* ---------- Início: quanto posso gastar ---------- */

@Composable
fun FreeToSpendCard(goTab: (String) -> Unit) {
    val s = state()
    val f = remember(Store.rev) { freeToSpend(s, s.simDateISO) }
    var open by remember { mutableStateOf(false) }
    val hidden = s.settings.hideBalance
    Card(onClick = { open = !open }) {
        Muted("Livre para gastar até o fim do mês")
        val big = if (f.free < 0) "−" + money(-f.free) else money(f.free)
        Txt(big, Modifier.semantics { contentDescription = "Livre para gastar: " + if (hidden) "valor oculto" else freeToSpendHeadline(f) },
            style = T.title, bold = true, color = if (f.free < 0) P.red else P.green)
        if (!hidden) Muted(freeToSpendHeadline(f))
        if (open) {
            KV("Saldo em conta", money(f.cash))
            if (f.fixedPending > 0) KV("Gastos fixos que ainda saem", "− " + money(f.fixedPending), P.red)
            if (f.subscriptionsPending > 0) KV("Assinaturas que ainda saem", "− " + money(f.subscriptionsPending), P.red)
            if (f.invoicesPending > 0) KV("Faturas fechadas a pagar", "− " + money(f.invoicesPending), P.red)
            f.freeLimitLeft?.let { KV("Sobra do seu teto de gasto livre", money(it)) }
            Muted("Não conta salário que ainda vai cair nem gastos que você ainda não lançou.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Registrar gasto", Modifier.weight(1f)) { Ui.quickSpend = true }
                GhostButton("Ver gastos", Modifier.weight(1f)) { goTab("gastos") }
            }
        } else Muted("Toque para ver a conta.")
    }
}

/** Resumo das contas do mês na tela inicial (só aparece se houver vencimento perto ou atrasado). */
@Composable
fun BillsHomeCard(goTab: (String) -> Unit) {
    val s = state()
    val today = AppClock.todayISO()
    val l = remember(Store.rev) { billsOfMonth(s, today).filter { !it.paid && it.daysLeft <= 3 } }
    if (l.isEmpty()) return
    Card(onClick = { Ui.gastosSub = "contas"; goTab("gastos") }) {
        H2("📅 Contas a pagar")
        l.take(3).forEach { b -> Txt(billNoticeText(b), color = if (b.overdue) P.red else P.gold) }
        Muted("Toque para marcar como paga.")
    }
}

/* ---------- Gastos → Contas do mês ---------- */

@Composable
fun BillsBlock() {
    val s = state()
    val today = AppClock.todayISO()
    val ym = ymKey(today)
    val list = remember(Store.rev) { billsOfMonth(s, today) }
    val sum = remember(Store.rev) { billsSummary(s, today) }
    var setDue by remember { mutableStateOf(false) }
    Card {
        H2("📅 Contas do mês")
        Muted("Coloque o dia de vencimento das suas contas. O app avisa antes e você marca quando pagou no banco. Ele não paga nada sozinho.")
        if (list.isNotEmpty()) {
            KV("Total com vencimento", money(sum.total))
            KV("Já pagas", money(sum.paid), P.green)
            KV("Falta pagar", money(sum.pending), if (sum.pending > 0) P.gold else P.green)
            if (sum.total > 0) Progress(sum.paid / sum.total, P.green)
            if (sum.overdue > 0) Txt("⚠️ ${sum.overdue} conta(s) vencida(s)", color = P.red, bold = true)
        }
        GhostButton(if (list.isEmpty()) "Definir vencimentos" else "Editar vencimentos", Modifier.fillMaxWidth()) { setDue = true }
    }
    list.forEach { b ->
        val label = when {
            b.paid -> "✓ Paga"
            b.overdue -> "Venceu dia ${b.dueISO.takeLast(2)}"
            b.daysLeft == 0 -> "Vence hoje"
            b.daysLeft == 1 -> "Vence amanhã"
            else -> "Vence dia ${b.dueISO.takeLast(2)} (em ${b.daysLeft} dias)"
        }
        Card {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Txt(b.expense.name, bold = true)
                    Txt(label, style = T.small, color = when { b.paid -> P.green; b.overdue -> P.red; b.daysLeft <= 3 -> P.gold; else -> P.muted })
                }
                Txt(money(b.expense.amount), bold = true)
            }
            if (b.paid) GhostButton("Desmarcar", Modifier.fillMaxWidth()) { Store.mutate { setBillPaid(it, b.expense.id, ym, false) } }
            else PrimaryButton("Marcar como paga") { Store.mutate { setBillPaid(it, b.expense.id, ym, true) }; Ui.show("Conta marcada como paga", b.expense.name) }
        }
    }
    if (setDue) Sheet("Dia de vencimento", { setDue = false }) {
        Muted("Deixe em branco as que não têm vencimento (ex.: mercado).")
        s.expenses.filter { it.amount > 0 }.forEach { e ->
            var txt by remember(e.id) { mutableStateOf(e.dueDay?.toString() ?: "") }
            Field(txt, { t ->
                val clean = t.filter { it.isDigit() }.take(2)
                txt = clean
                Store.mutate { st -> setBillDueDay(st, e.id, clean.toIntOrNull()?.takeIf { it in 1..31 }) }
            }, "${e.name} (${formatBRL(e.amount)}) · dia", keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
        }
        if (s.expenses.none { it.amount > 0 }) Muted("Cadastre seus gastos fixos primeiro.")
    }
}

/* ---------- Casal / família ---------- */

@Composable
fun CoupleSyncCard() {
    val s = state(); val ctx = LocalContext.current
    val h = remember(Store.rev) { houseMonth(s) }
    Card {
        H2("🔄 Juntar com ${s.partnerName}")
        Muted("Mande um pacote para a outra pessoa (WhatsApp, e-mail…). Ela abre no Admoney dela e as contas divididas, os acertos e os gastos do mês ficam iguais nos dois celulares. Nada passa por servidor.")
        PrimaryButton("Enviar pacote para ${s.partnerName}") {
            val txt = Store.mutate { couplePackText(it) }
            shareText(ctx, txt, "Enviar para ${s.partnerName}")
        }
        Muted("Recebeu um pacote? Abra a mensagem, toque em Compartilhar e escolha o Admoney. Ou copie a mensagem e cole abaixo.")
        var paste by remember { mutableStateOf("") }
        Field(paste, { paste = it }, "Colar pacote recebido", singleLine = false)
        if (paste.isNotBlank()) GhostButton("Juntar pacote colado", Modifier.fillMaxWidth()) { Ui.couplePack = paste; paste = "" }
    }
    Card {
        H2("🏠 Gastos da casa no mês")
        if (h.partner == null) {
            KV("Seus gastos", money(h.mine))
            Muted("Quando ${s.partnerName} mandar o pacote deste mês, os gastos dos dois aparecem somados aqui.")
        } else {
            KV("Total da casa", money(h.total), P.gold)
            KV("Você", money(h.mine))
            KV(s.partnerMonth?.name?.ifBlank { null } ?: s.partnerName, money(h.partner))
            s.partnerMonth?.receivedAt?.takeIf { it.isNotBlank() }?.let { Muted("Pacote recebido em ${formatSimDate(it)}.") }
            if (h.byCat.isNotEmpty()) BarList(h.byCat.take(8).map { (c, a, b) -> c to round2(a + b) })
        }
    }
}

/** Confirmação ao receber um pacote do casal (compartilhado ou colado). */
@Composable
fun CouplePackDialog() {
    val txt = Ui.couplePack ?: return
    val s = state()
    val p = remember(txt) { parseCouplePack(txt) }
    if (p == null) {
        LaunchedEffect(txt) { Ui.show("Esse texto não é um pacote válido do Admoney."); Ui.couplePack = null }
        return
    }
    FormDialog("Pacote de ${p.name.ifBlank { "outra pessoa" }}", { Ui.couplePack = null }, "Juntar", {
        val r = Store.mutate { applyCouplePack(it, p) }
        if (r.error != null) Ui.show(r.error)
        else {
            Ui.show("Pacote juntado", "${r.added} conta(s) nova(s), ${r.updated} atualizada(s), ${r.settledHere} acertada(s)")
            Ui.gastosSub = "dividir"
            Store.mutate { it.activeMainTab = "gastos" }
        }
        true
    }) {
        Txt("${p.bills.size} conta(s) dividida(s) e os gastos de ${p.ym.takeLast(2)}/${p.ym.take(4)} (${formatBRL(p.spent)}).")
        Muted("Contas que já estão aqui não se repetem. Quem pagou e a parte de cada um são invertidos para o seu lado.")
        if (s.sharedBills.isEmpty() && s.partnerName == "Parceiro(a)") Muted("O nome da outra pessoa vira \"${p.name}\".")
    }
}
