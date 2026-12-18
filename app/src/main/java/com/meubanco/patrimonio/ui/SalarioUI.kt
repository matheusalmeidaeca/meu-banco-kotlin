package com.meubanco.patrimonio.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.meubanco.patrimonio.data.Store
import com.meubanco.patrimonio.domain.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/* ---------- leitura de texto da foto (ML Kit, no aparelho, sem internet) ---------- */

/** Agrupa as linhas reconhecidas em faixas horizontais, da esquerda para a direita (como a tabela do papel). */
fun ocrRows(t: Text): List<String> {
    val lines = t.textBlocks.flatMap { it.lines }.filter { it.boundingBox != null }
    if (lines.isEmpty()) return t.text.lines()
    val h = lines.map { it.boundingBox!!.height() }.sorted()[lines.size / 2].coerceAtLeast(8)
    val rows = mutableListOf<MutableList<Text.Line>>()
    lines.sortedBy { it.boundingBox!!.centerY() }.forEach { l ->
        val cy = l.boundingBox!!.centerY()
        val r = rows.lastOrNull()
        if (r != null && Math.abs(r.map { it.boundingBox!!.centerY() }.average() - cy) < h * 0.6) r.add(l) else rows.add(mutableListOf(l))
    }
    return rows.map { r -> r.sortedBy { it.boundingBox!!.left }.joinToString("   ") { it.text } }
}

suspend fun readPayslipImage(ctx: Context, uri: Uri): List<String> = suspendCancellableCoroutine { cont ->
    try {
        val img = InputImage.fromFilePath(ctx, uri)
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(img)
            .addOnSuccessListener { cont.resume(ocrRows(it)) }
            .addOnFailureListener { cont.resumeWithException(it) }
    } catch (e: Exception) { cont.resumeWithException(e) }
}

/* ---------- tela: salários recebidos ---------- */

@Composable
fun SalarioSheet(close: () -> Unit) {
    val s = state()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf<Payslip?>(null) }
    var readLines by remember { mutableStateOf<List<PayslipLine>>(emptyList()) }
    var reading by remember { mutableStateOf(false) }
    var del by remember { mutableStateOf<Payslip?>(null) }
    var camUri by remember { mutableStateOf<Uri?>(null) }

    fun read(uri: Uri) {
        reading = true
        scope.launch {
            try {
                val rows = readPayslipImage(ctx, uri)
                val d = parsePayslipText(rows)
                readLines = d.lines
                draft = Payslip(refYM = d.refYM, paidISO = s.simDateISO, gross = d.gross, discounts = d.discounts, net = d.net,
                    inss = d.inss, irrf = d.irrf, fgts = d.fgts, lines = d.lines.toMutableList(), source = "scan")
                if (d.net <= 0) Ui.show("Não achei o valor líquido", "Confira e preencha os campos")
            } catch (e: Exception) { Ui.show("Não consegui ler a foto", "Tente com mais luz e o papel reto") }
            reading = false
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) read(uri) }
    val cam = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> val u = camUri; if (ok && u != null) read(u) }

    Sheet("💼 Salário recebido", close) {
        Muted("O salário só entra na conta quando você lança. Tire foto do contracheque ou digite os valores.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("📷 Foto", Modifier.weight(1f)) {
                try {
                    val dir = File(ctx.cacheDir, "cam").apply { mkdirs() }
                    val f = File(dir, "contracheque.jpg")
                    val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
                    camUri = u; cam.launch(u)
                } catch (e: Exception) { Ui.show("Câmera indisponível", "Use \"Imagem\"") }
            }
            GhostButton("🖼 Imagem", Modifier.weight(1f)) { pick.launch("image/*") }
        }
        GhostButton("✍️ Digitar valores", Modifier.fillMaxWidth()) {
            readLines = emptyList()
            draft = Payslip(refYM = shiftYm(s.simDateISO.take(7), -1), paidISO = s.simDateISO)
        }
        if (reading) Muted("Lendo o contracheque…")
        payslipMonthlyAverage(s)?.let { KV("Média líquida (últimos meses)", money(it)) }
        if (s.payslips.isEmpty()) Muted("Nenhum salário lançado ainda.")
        s.payslips.take(24).forEach { p ->
            Card(onClick = { del = p }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Txt("${PAYSLIP_KINDS[p.kind]} · ${formatMonthLabel(p.refYM)}", bold = true, modifier = Modifier.weight(1f))
                    Txt(money(p.net), bold = true, color = P.green)
                }
                Muted("Recebido em ${formatSimDate(p.paidISO)}" + (if (p.gross > 0) " · bruto ${formatBRL(p.gross)}" else "") +
                    (if (p.discounts > 0) " · descontos ${formatBRL(p.discounts)}" else "") + (if (p.source == "scan") " · 📷" else ""))
            }
        }
    }

    draft?.let { p -> PayslipDialog(p, readLines) { draft = null } }
    del?.let { p ->
        FormDialog("Remover lançamento?", { del = null }, "Remover", {
            handle(Store.mutate { deletePayslip(it, p.id) })
        }) {
            Txt("${PAYSLIP_KINDS[p.kind]} de ${formatMonthLabel(p.refYM)} — ${formatBRL(p.net)}")
            Muted("O valor sai do saldo da conta.")
            if (p.lines.isNotEmpty()) {
                H2("Itens do contracheque")
                p.lines.forEach { l -> KV((if (l.kind == "desconto") "− " else "+ ") + l.label, formatBRL(l.value)) }
            }
        }
    }
}

@Composable
private fun PayslipDialog(p: Payslip, lines: List<PayslipLine>, close: () -> Unit) {
    var kind by remember { mutableStateOf(p.kind) }
    var ref by remember { mutableStateOf(p.refYM) }
    var paid by remember { mutableStateOf(p.paidISO) }
    var gross by remember { mutableStateOf<Double?>(p.gross.takeIf { it > 0 }) }
    var disc by remember { mutableStateOf<Double?>(p.discounts.takeIf { it > 0 }) }
    var net by remember { mutableStateOf<Double?>(p.net.takeIf { it > 0 }) }
    var inss by remember { mutableStateOf<Double?>(p.inss.takeIf { it > 0 }) }
    var irrf by remember { mutableStateOf<Double?>(p.irrf.takeIf { it > 0 }) }
    var fgts by remember { mutableStateOf<Double?>(p.fgts.takeIf { it > 0 }) }
    FormDialog(if (p.source == "scan") "Confira o contracheque" else "Lançar salário", close, "Lançar", {
        val n = net ?: ((gross ?: 0.0) - (disc ?: 0.0))
        handle(Store.mutate {
            addPayslip(it, Payslip(0, ref.trim(), paid, kind, gross ?: 0.0, disc ?: 0.0, round2(n), inss ?: 0.0, irrf ?: 0.0, fgts ?: 0.0,
                p.lines, p.source))
        })
    }) {
        if (p.source == "scan") Muted("Li a foto e preenchi o que achei. Confira cada valor antes de lançar.")
        ChipRow(PAYSLIP_KINDS.toList(), kind) { kind = it }
        Field(ref, { ref = it }, "Mês de referência (AAAA-MM)")
        DateField("Dia em que caiu na conta", paid, { paid = it }, defaultYear = paid.take(4).toIntOrNull() ?: 2026)
        NumField(gross, { gross = it }, "Total bruto (vencimentos)", suffix = "R$")
        NumField(disc, { disc = it }, "Total de descontos", suffix = "R$")
        NumField(net, { net = it }, "Líquido recebido", suffix = "R$")
        if ((gross ?: 0.0) > 0 && (disc ?: 0.0) > 0 && net != null && Math.abs((gross!! - disc!!) - net!!) > 0.05)
            Txt("Bruto − descontos dá ${formatBRL(gross!! - disc!!)}; confira.", color = P.gold, style = T.small)
        NumField(inss, { inss = it }, "INSS (opcional)", suffix = "R$")
        NumField(irrf, { irrf = it }, "IRRF (opcional)", suffix = "R$")
        NumField(fgts, { fgts = it }, "FGTS depositado (opcional)", suffix = "R$")
        if (lines.isNotEmpty()) {
            H2("Itens lidos")
            lines.forEach { l -> KV((if (l.kind == "desconto") "− " else "+ ") + l.label, formatBRL(l.value)) }
        }
    }
}
