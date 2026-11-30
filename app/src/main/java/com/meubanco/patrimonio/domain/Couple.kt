package com.meubanco.patrimonio.domain

import kotlinx.serialization.Serializable
import kotlin.random.Random

/* ============================================================
   Casal / família: um "pacote" de texto que cada pessoa manda para a outra (WhatsApp, e-mail…).
   Leva as contas divididas criadas neste aparelho, as que foram acertadas aqui e o resumo de gastos do mês.
   Não passa por servidor nenhum.
   ============================================================ */

const val COUPLE_MARK = "ADMONEY-CASAL:"

@Serializable
class CoupleBill(
    val key: String = "", val name: String = "", val amount: Double = 0.0,
    val paidByMe: Boolean = true, val mySharePct: Double = 50.0, val date: String = "", val settled: Boolean = false,
)

@Serializable
class CouplePack(
    val v: Int = 1,
    val from: String = "",
    val name: String = "",
    val ym: String = "",
    val spent: Double = 0.0,
    val cats: Map<String, Double> = emptyMap(),
    val bills: List<CoupleBill> = emptyList(),
    /** contas que vieram do outro aparelho e foram marcadas como acertadas aqui */
    val settledKeys: List<String> = emptyList(),
)

fun ensureCoupleId(s: AppState): String {
    if (s.coupleId.isBlank()) s.coupleId = (1..10).map { "abcdefghjkmnpqrstuvwxyz23456789"[Random.nextInt(31)] }.joinToString("")
    return s.coupleId
}

/** Gastos do mês por categoria (o que o app registrou neste aparelho). */
fun myMonthSpending(s: AppState, ym: String): Pair<Double, Map<String, Double>> {
    val st = s.monthlyStats[ym] ?: return 0.0 to emptyMap()
    return round2(st.spent) to st.cats.filterValues { it > 0 }.mapValues { round2(it.value) }
}

fun buildCouplePack(s: AppState, todayISO: String = AppClock.todayISO()): CouplePack {
    val id = ensureCoupleId(s)
    val ym = ymKey(todayISO)
    val (spent, cats) = myMonthSpending(s, ym)
    val mine = s.sharedBills.filter { it.origin == null }.map {
        CoupleBill("$id#${it.id}", it.name, it.amount, it.paidByMe, it.mySharePct, it.date, it.settled)
    }
    val settled = s.sharedBills.filter { it.origin != null && it.settled }.mapNotNull { it.origin }
    return CouplePack(1, id, s.settings.displayName.ifBlank { "Eu" }, ym, spent, cats, mine, settled)
}

/** Texto para compartilhar: uma linha explicando e o pacote. */
fun couplePackText(s: AppState): String {
    val p = buildCouplePack(s)
    return "Pacote do casal do Admoney. Abra pelo Admoney (Compartilhar → Admoney) para juntar nossas contas.\n" +
        COUPLE_MARK + AppJson.encodeToString(CouplePack.serializer(), p)
}

fun isCouplePack(text: String) = text.contains(COUPLE_MARK)

fun parseCouplePack(text: String): CouplePack? {
    val i = text.indexOf(COUPLE_MARK)
    if (i < 0) return null
    val json = text.substring(i + COUPLE_MARK.length).trim()
    return try { AppJson.decodeFromString(CouplePack.serializer(), json).takeIf { it.from.isNotBlank() } } catch (e: Exception) { null }
}

class CoupleResult(val added: Int, val updated: Int, val settledHere: Int, val error: String? = null)

/**
 * Junta o pacote da outra pessoa:
 * - contas dela entram aqui espelhadas (quem pagou e a parte de cada um invertidos);
 * - contas minhas que ela marcou como acertadas ficam acertadas aqui também;
 * - o resumo de gastos dela vai para "Gastos da casa".
 * Importar o mesmo pacote de novo não duplica nada.
 */
fun applyCouplePack(s: AppState, p: CouplePack, todayISO: String = AppClock.todayISO()): CoupleResult {
    val me = ensureCoupleId(s)
    if (p.from == me) return CoupleResult(0, 0, 0, "Esse pacote foi gerado neste aparelho. Envie para a outra pessoa abrir no celular dela.")
    var added = 0; var updated = 0; var settledHere = 0
    for (b in p.bills) {
        if (b.key.isBlank() || b.amount <= 0) continue
        val cur = s.sharedBills.find { it.origin == b.key }
        if (cur == null) {
            s.sharedBills.add(SharedBill(s.nextSharedId++, b.name, round2(b.amount), !b.paidByMe, round2(100 - b.mySharePct), b.date, b.settled, b.key))
            added++
        } else {
            val changed = cur.name != b.name || cur.amount != round2(b.amount) || cur.paidByMe == b.paidByMe || (b.settled && !cur.settled)
            cur.name = b.name; cur.amount = round2(b.amount); cur.paidByMe = !b.paidByMe; cur.mySharePct = round2(100 - b.mySharePct)
            if (b.settled) cur.settled = true
            if (changed) updated++
        }
    }
    for (k in p.settledKeys) {
        if (!k.startsWith("$me#")) continue
        val id = k.substringAfter('#').toIntOrNull() ?: continue
        s.sharedBills.find { it.origin == null && it.id == id && !it.settled }?.let { it.settled = true; settledHere++ }
    }
    if (p.name.isNotBlank() && p.name != "Eu" && (s.partnerName.isBlank() || s.partnerName == "Parceiro(a)")) s.partnerName = p.name
    s.partnerMonth = PartnerMonth(p.ym, p.name, round2(p.spent), p.cats, todayISO)
    return CoupleResult(added, updated, settledHere)
}

class HouseMonth(val ym: String, val mine: Double, val partner: Double?, val byCat: List<Triple<String, Double, Double>>) {
    val total get() = round2(mine + (partner ?: 0.0))
}

/** Gastos da casa no mês: os meus + os que a outra pessoa enviou (se o pacote for do mesmo mês). */
fun houseMonth(s: AppState, ym: String = ymKey(AppClock.todayISO())): HouseMonth {
    val (mine, myCats) = myMonthSpending(s, ym)
    val pm = s.partnerMonth?.takeIf { it.ym == ym }
    val keys = (myCats.keys + (pm?.cats?.keys ?: emptySet())).toSet()
    val rows = keys.map { k -> Triple(k, myCats[k] ?: 0.0, pm?.cats?.get(k) ?: 0.0) }.sortedByDescending { it.second + it.third }
    return HouseMonth(ym, mine, pm?.spent, rows)
}
