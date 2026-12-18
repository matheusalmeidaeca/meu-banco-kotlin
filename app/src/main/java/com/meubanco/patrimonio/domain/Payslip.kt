package com.meubanco.patrimonio.domain

import kotlinx.serialization.Serializable
import java.text.Normalizer

/*
 * Salário recebido de verdade: lançado à mão ou lido do contracheque (foto).
 * Não há mais simulação de salário, 13º, férias ou FGTS.
 */

@Serializable
class PayslipLine(var label: String = "", var value: Double = 0.0, var kind: String = "provento") // provento | desconto

@Serializable
class Payslip(
    var id: Int = 0,
    var refYM: String = "",        // mês de referência (AAAA-MM)
    var paidISO: String = "",      // data em que caiu na conta
    var kind: String = "salario",  // salario | adiantamento | 13 | ferias | outro
    var gross: Double = 0.0,
    var discounts: Double = 0.0,
    var net: Double = 0.0,
    var inss: Double = 0.0,
    var irrf: Double = 0.0,
    var fgts: Double = 0.0,
    var lines: MutableList<PayslipLine> = mutableListOf(),
    var source: String = "manual", // manual | scan
    var bookedYM: String = "",     // mês em que entrou no extrato
)

val PAYSLIP_KINDS = linkedMapOf("salario" to "Salário", "adiantamento" to "Adiantamento", "13" to "13º salário", "ferias" to "Férias", "outro" to "Outro")

/* ---------- ações ---------- */

fun addPayslip(s: AppState, p: Payslip): Res {
    if (p.net <= 0) return Res.err("Informe o valor líquido recebido.")
    if (!Regex("\\d{4}-\\d{2}").matches(p.refYM)) return Res.err("Informe o mês de referência.")
    p.id = s.nextPayslipId++
    p.bookedYM = ymKey(s.simDateISO)
    if (p.paidISO.isBlank()) p.paidISO = s.simDateISO
    s.payslips.add(0, p)
    s.cash = round2(s.cash + p.net)
    s.income.totalReceived = round2(s.income.totalReceived + p.net)
    if (p.fgts > 0) s.fgts.balance = round2(s.fgts.balance + p.fgts)
    addHistory(s, "renda", "${PAYSLIP_KINDS[p.kind] ?: "Salário"} de ${formatMonthLabel(p.refYM)}" + (if (p.source == "scan") " (contracheque)" else ""), p.net)
    autoSaveOnIncome(s, p.net)
    return Res.ok("Salário lançado", "${formatBRL(p.net)} na sua conta")
}

/** Remove um lançamento e desfaz o efeito no saldo, no FGTS e no resumo do mês. */
fun deletePayslip(s: AppState, id: Int): Res {
    val p = s.payslips.find { it.id == id } ?: return Res.err("Lançamento não encontrado.")
    s.payslips.remove(p)
    s.cash = round2(s.cash - p.net)
    s.income.totalReceived = round2(Math.max(0.0, s.income.totalReceived - p.net))
    if (p.fgts > 0) s.fgts.balance = round2(Math.max(0.0, s.fgts.balance - p.fgts))
    s.monthlyStats[p.bookedYM]?.let { it.income = round2(Math.max(0.0, it.income - p.net)) }
    addHistory(s, "aviso", "Lançamento removido: ${PAYSLIP_KINDS[p.kind] ?: "Salário"} de ${formatMonthLabel(p.refYM)} (${formatBRL(-p.net)})", 0.0)
    return Res.ok("Lançamento removido")
}

/** Média líquida dos últimos 3 meses com salário lançado (para projeções). */
fun payslipMonthlyAverage(s: AppState): Double? {
    val byMonth = s.payslips.groupBy { it.refYM }.mapValues { e -> e.value.sumOf { it.net } }
    val last = byMonth.toList().sortedByDescending { it.first }.take(3).map { it.second }
    return if (last.isEmpty()) null else round2(last.average())
}

/* ---------- leitura do contracheque (texto já reconhecido da foto) ---------- */

class PayslipDraft(
    var refYM: String = "", var gross: Double = 0.0, var discounts: Double = 0.0, var net: Double = 0.0,
    var inss: Double = 0.0, var irrf: Double = 0.0, var fgts: Double = 0.0,
    val lines: MutableList<PayslipLine> = mutableListOf(),
)

private val MONEY = Regex("(?<![\\d,.])(\\d{1,3}(?:\\.\\d{3})*,\\d{2}|\\d+,\\d{2})(?![\\d])")
private val MONTHS = listOf("janeiro", "fevereiro", "marco", "abril", "maio", "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro")

fun normTxt(s: String): String =
    Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("\\s+"), " ").trim()

private fun brToDouble(t: String): Double = t.replace(".", "").replace(",", ".").toDoubleOrNull() ?: 0.0
private fun amounts(row: String): List<Double> = MONEY.findAll(row).map { brToDouble(it.value) }.toList()

/** Rótulos dos totais/rodapé, na ordem em que aparecem; cada um aponta para um campo. */
private val FOOTER = listOf(
    "total de vencimentos" to "gross", "total vencimentos" to "gross", "total de proventos" to "gross", "total proventos" to "gross", "total bruto" to "gross",
    "total de descontos" to "discounts", "total descontos" to "discounts",
    "valor liquido" to "net", "liquido a receber" to "net", "total liquido" to "net", "liquido" to "net",
    "fgts do mes" to "fgts", "valor do fgts" to "fgts", "valor fgts" to "fgts", "deposito fgts" to "fgts",
    "base calc. fgts" to "-", "base calc fgts" to "-", "base fgts" to "-", "base de calculo fgts" to "-",
    "sal. contr. inss" to "-", "salario contr. inss" to "-", "base inss" to "-", "base calc. irrf" to "-", "base calc irrf" to "-", "base irrf" to "-",
    "faixa irrf" to "-", "salario base" to "-", "sal. base" to "-",
)

private fun footerLabels(n: String): List<String> {
    val found = mutableListOf<Pair<Int, String>>()
    val taken = BooleanArray(n.length)
    for ((label, field) in FOOTER) {
        var i = n.indexOf(label)
        while (i >= 0) {
            if ((i until i + label.length).none { taken[it] }) {
                (i until i + label.length).forEach { taken[it] = true }
                found.add(i to field)
            }
            i = n.indexOf(label, i + 1)
        }
    }
    return found.sortedBy { it.first }.map { it.second }
}

private val DISCOUNT_WORDS = listOf("inss", "irrf", "imposto", "i.r", "vale", "adiant", "desc", "falta", "atraso", "contrib", "sindic", "plano", "pensao", "emprest", "consig", "coparticip", "mensalidade", "seguro", "dsr s/ falta")

/** Interpreta as linhas lidas da foto (cada linha = uma faixa horizontal do papel). */
fun parsePayslipText(rows: List<String>, todayISO: String = AppClock.todayISO()): PayslipDraft {
    val d = PayslipDraft()
    val nrows = rows.map { normTxt(it) }
    fun set(field: String, v: Double) {
        if (v <= 0) return
        when (field) {
            "gross" -> if (d.gross == 0.0) d.gross = v
            "discounts" -> if (d.discounts == 0.0) d.discounts = v
            "net" -> if (d.net == 0.0) d.net = v
            "fgts" -> if (d.fgts == 0.0) d.fgts = v
        }
    }
    for ((i, n) in nrows.withIndex()) {
        // mês de referência
        if (d.refYM.isEmpty()) {
            MONTHS.forEachIndexed { m, name ->
                if (d.refYM.isEmpty()) Regex("$name\\W{0,4}(?:de\\s*)?(20\\d{2})").find(n)?.let { d.refYM = "%s-%02d".format(it.groupValues[1], m + 1) }
            }
            if (d.refYM.isEmpty() && (n.contains("refer") || n.contains("competencia") || n.contains("mes/ano") || n.contains("periodo")))
                Regex("\\b(0[1-9]|1[0-2])\\s*/\\s*(20\\d{2})\\b").find(n)?.let { d.refYM = "${it.groupValues[2]}-${it.groupValues[1]}" }
        }
        val labels = footerLabels(n)
        val vals = amounts(rows[i])
        if (labels.isNotEmpty()) {
            if (vals.isEmpty()) {
                // cabeçalho do rodapé: os valores vêm na próxima linha com números, na mesma ordem
                val nxt = (i + 1 until minOf(nrows.size, i + 3)).firstOrNull { amounts(rows[it]).isNotEmpty() && footerLabels(nrows[it]).isEmpty() }
                if (nxt != null) {
                    val v2 = amounts(rows[nxt])
                    if (labels.size == 1) { if (labels[0] != "-") set(labels[0], v2.last()) }
                    else labels.take(v2.size).forEachIndexed { k, f -> if (f != "-") set(f, v2[k]) }
                }
            } else if (labels.size == 1) {
                if (labels[0] != "-") set(labels[0], vals.last())
            } else if (vals.size >= labels.size) {
                labels.forEachIndexed { k, f -> if (f != "-") set(f, vals[k]) }
            }
            continue
        }
        if (vals.isEmpty()) continue
        if (n.contains("base") || n.contains("faixa")) continue
        // linhas de verbas: "001 SALARIO 30,00 2.000,00" → descrição + último valor
        val desc = rows[i].replace(MONEY, " ").replace(Regex("^\\s*\\d{1,5}\\s+"), "").replace(Regex("\\s+"), " ").trim(' ', '-', ':', '.')
        if (desc.length < 3 || !desc.any { it.isLetter() }) continue
        val v = vals.last()
        val nd = normTxt(desc)
        val isDisc = DISCOUNT_WORDS.any { nd.contains(it) }
        if (nd.contains("inss") && d.inss == 0.0) d.inss = v
        if ((nd.contains("irrf") || nd.contains("imposto de renda") || nd.contains("i.r.r.f")) && d.irrf == 0.0) d.irrf = v
        if (nd.contains("fgts")) { set("fgts", v); continue }
        d.lines.add(PayslipLine(desc, v, if (isDisc) "desconto" else "provento"))
    }
    // completa o que faltou
    if (d.gross == 0.0) d.gross = round2(d.lines.filter { it.kind == "provento" }.sumOf { it.value })
    if (d.discounts == 0.0) d.discounts = round2(d.lines.filter { it.kind == "desconto" }.sumOf { it.value })
    if (d.net == 0.0 && d.gross > 0) d.net = round2(d.gross - d.discounts)
    if (d.discounts == 0.0 && d.gross > 0 && d.net > 0 && d.gross >= d.net) d.discounts = round2(d.gross - d.net)
    if (d.refYM.isEmpty()) d.refYM = shiftYm(todayISO.take(7), -1)
    return d
}
