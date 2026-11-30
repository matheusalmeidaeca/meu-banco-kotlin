package com.meubanco.patrimonio

import com.meubanco.patrimonio.domain.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

/** v60: categoria que aprende, lembrete diário, contas do mês, "quanto posso gastar" e pacote do casal. */
class DiaADiaTest {
    @Before fun clock() { AppClock.today = { LocalDate.of(2026, 11, 20) }; AppClock.nowMs = { 1_795_000_000_000L } }

    private fun base(): AppState = AppState.novo().also {
        it.onboardingCompleted = true; it.simDateISO = "2026-11-20"; it.cash = 2000.0; it.history.clear()
        it.card.enabled = false
    }

    /* ---------- categoria que aprende ---------- */

    @Test fun aprendeCategoriaPeloLugar() {
        val s = base()
        assertNull(learnedCategory(s, "Padaria do Zé"))
        spendFree(s, 12.0, "Lazer", "Padaria do Zé")
        assertEquals("Lazer", learnedCategory(s, "padaria do ze"))
        assertEquals("Lazer", suggestSpendCategory(s, "PADARIA DO ZÉ", "Outro"))
        assertEquals("Outro", suggestSpendCategory(s, "Posto Shell", "Outro"))
        assertTrue(s.history.first().label.endsWith("· Padaria do Zé"))
    }

    @Test fun semLugarNaoAprendeNemMudaORotulo() {
        val s = base(); val antes = s.catRules.size
        spendFree(s, 10.0, "Lazer")
        assertEquals(antes, s.catRules.size)
        assertEquals("Gasto livre — Lazer", s.history.first().label)
    }

    @Test fun categoriaAprendidaQueSumiuNaoESugerida() {
        val s = base(); learnCategory(s, "Cinema Center", "Lazer")
        s.freeSpendCategories.remove("Lazer")
        assertNull(learnedCategory(s, "Cinema Center"))
    }

    /* ---------- lembrete diário ---------- */

    @Test fun lembreteSoQuandoLigadoESemLancamentoHoje() {
        val s = base()
        assertNull(dailyLogReminder(s, "2026-11-20"))            // desligado por padrão
        s.settings.notifyDailyLog = true
        assertNotNull(dailyLogReminder(s, "2026-11-20"))
        spendFree(s, 5.0, "Outro")
        assertNull(dailyLogReminder(s, "2026-11-20"))            // já lançou hoje
    }

    @Test fun lembreteUmaVezPorDia() {
        val s = base(); s.settings.notifyDailyLog = true
        markDailyLogReminded(s, "2026-11-20")
        assertNull(dailyLogReminder(s, "2026-11-20"))
        assertNotNull(dailyLogReminder(s, "2026-11-21"))
    }

    @Test fun lancamentoAutomaticoNaoContaComoLancado() {
        val s = base()
        addHistory(s, "gastolivre", "Assinatura — Netflix", -40.0, category = "Lazer")
        addHistory(s, "despesa", "Gastos fixos", -500.0)
        assertFalse(loggedOn(s, "2026-11-20"))
        addHistory(s, "pix", "Pix enviado para Ana", -10.0)
        assertTrue(loggedOn(s, "2026-11-20"))
    }

    /* ---------- contas do mês ---------- */

    @Test fun contasOrdenadasPorUrgenciaEPagasNoFim() {
        val s = base()
        setBillDueDay(s, 1, 25)   // Aluguel 400
        setBillDueDay(s, 2, 18)   // Energia 100 (vencida há 2 dias)
        setBillDueDay(s, 4, 22)   // Internet 130
        setBillDueDay(s, 3, 10)   // Alimentação 0 -> não entra
        val l = billsOfMonth(s, "2026-11-20")
        assertEquals(listOf("Energia", "Internet", "Aluguel"), l.map { it.expense.name })
        assertTrue(l[0].overdue); assertEquals(-2, l[0].daysLeft)
        setBillPaid(s, 2, "2026-11", true)
        assertEquals(listOf("Internet", "Aluguel", "Energia"), billsOfMonth(s, "2026-11-20").map { it.expense.name })
        val sum = billsSummary(s, "2026-11-20")
        assertEquals(630.0, sum.total, 0.0); assertEquals(100.0, sum.paid, 0.0); assertEquals(530.0, sum.pending, 0.0)
        assertEquals(0, sum.overdue); assertEquals("Internet", sum.nextDue!!.expense.name)
    }

    @Test fun vencimentoNoDia31EmMesCurto() {
        val s = base(); setBillDueDay(s, 1, 31)
        assertEquals("2026-11-30", billsOfMonth(s, "2026-11-20").single().dueISO)
        assertEquals("2027-02-28", billsOfMonth(s, "2027-02-01").single().dueISO)
    }

    @Test fun pagamentoValeSoParaOMes() {
        val s = base(); setBillDueDay(s, 1, 5)
        setBillPaid(s, 1, "2026-11", true)
        assertTrue(billsOfMonth(s, "2026-11-20").single().paid)
        assertFalse(billsOfMonth(s, "2026-12-01").single().paid)
        setBillPaid(s, 1, "2026-11", false)
        assertFalse(s.billsPaid.containsKey("2026-11"))
    }

    @Test fun avisoDeContaUmaVezPorDiaEDentroDoPrazo() {
        val s = base()
        setBillDueDay(s, 1, 21)   // amanhã
        setBillDueDay(s, 2, 25)   // em 5 dias: fora do prazo de aviso (1 dia)
        setBillDueDay(s, 4, 10)   // vencida há 10 dias: velha demais para avisar
        val n = billsToNotify(s, "2026-11-20")
        assertEquals(listOf("Aluguel"), n.map { it.expense.name })
        assertEquals("Aluguel (${formatBRL(400.0)}) vence amanhã.", billNoticeText(n.single()))
        markBillNotified(s, "2026-11-20", 1)
        assertTrue(billsToNotify(s, "2026-11-20").isEmpty())
        s.settings.notifyBills = false
        assertTrue(billsToNotify(s, "2026-11-21").isEmpty())
    }

    @Test fun backupAntigoSemDiaDeVencimentoAbre() {
        val txt = encodeState(base()).replace(",\"dueDay\":null", "")
        val s = decodeState(txt)
        assertTrue(s.expenses.all { it.dueDay == null })
        assertTrue(billsOfMonth(s, "2026-11-20").isEmpty())
    }

    /* ---------- quanto posso gastar ---------- */

    @Test fun livreDescontaFixosAssinaturasEFaturas() {
        val s = base()   // fixos padrão: 400 + 100 + 0 + 130 + 120 = 750
        s.subscriptions.add(Subscription(1, "Streaming", 40.0, 25))
        s.card.enabled = true; s.card.pendingAmount = 210.0
        val f = freeToSpend(s, "2026-11-20")
        assertEquals(750.0, f.fixedPending, 0.0); assertEquals(40.0, f.subscriptionsPending, 0.0); assertEquals(210.0, f.invoicesPending, 0.0)
        assertEquals(1000.0, f.free, 0.0)
        assertEquals(11, f.daysLeft)   // 20 a 30 de novembro
        assertEquals(round2(1000.0 / 11), f.perDay, 0.0)
        assertTrue(freeToSpendHeadline(f).startsWith("Dá para gastar ${formatBRL(1000.0)}"))
    }

    @Test fun fixosJaPagosNoMesNaoContam() {
        val s = base(); s.lastExpensesPaidYM = "2026-11"
        assertEquals(2000.0, freeToSpend(s, "2026-11-20").free, 0.0)
    }

    @Test fun tetoDeGastoLivreLimitaOPorDia() {
        val s = base(); s.lastExpensesPaidYM = "2026-11"; s.freeSpendMonthlyLimit = 300.0
        spendFree(s, 80.0, "Lazer")
        val f = freeToSpend(s, "2026-11-20")
        assertEquals(220.0, f.freeLimitLeft!!, 0.0)
        assertEquals(20.0, f.perDay, 0.0)
        assertTrue(freeToSpendHeadline(f).startsWith("Pelo seu teto"))
    }

    @Test fun livreNegativoAvisa() {
        val s = base(); s.cash = 100.0
        val f = freeToSpend(s, "2026-11-20")
        assertTrue(f.free < 0); assertEquals(0.0, f.perDay, 0.0)
        assertTrue(freeToSpendHeadline(f).startsWith("Atenção"))
    }

    @Test fun idadeDasCotacoes() {
        val now = 1_795_000_000_000L
        assertNull(ageLabel(null, now))
        assertEquals("agora", ageLabel(now - 30_000, now))
        assertEquals("há 15 min", ageLabel(now - 15 * 60_000, now))
        assertEquals("há 3 h", ageLabel(now - 3 * 3_600_000, now))
        assertEquals("há 2 dia(s)", ageLabel(now - 2 * 86_400_000L, now))
        val s = base(); s.market.assetsUpdatedAtMs = now - 4 * 86_400_000L
        assertTrue(quotesStale(s, now))
        s.market.assetsUpdatedAtMs = now - 86_400_000L
        assertFalse(quotesStale(s, now))
    }

    /* ---------- casal ---------- */

    private fun casal(): Pair<AppState, AppState> {
        val ana = base().also { it.settings.displayName = "Ana"; it.coupleId = "aparelhoAna" }
        val beto = base().also { it.settings.displayName = "Beto"; it.coupleId = "aparelhoBeto" }
        return ana to beto
    }

    @Test fun pacoteEspelhaContasESaldoBate() {
        val (ana, beto) = casal()
        ana.sharedBills.add(SharedBill(ana.nextSharedId++, "Mercado", 200.0, paidByMe = true, mySharePct = 50.0, date = "2026-11-19"))
        beto.sharedBills.add(SharedBill(beto.nextSharedId++, "Luz", 120.0, paidByMe = true, mySharePct = 40.0, date = "2026-11-18"))
        val r1 = applyCouplePack(beto, parseCouplePack(couplePackText(ana))!!)
        val r2 = applyCouplePack(ana, parseCouplePack(couplePackText(beto))!!)
        assertEquals(1, r1.added); assertEquals(1, r2.added)
        // Ana: Beto deve 100 (mercado) e Ana deve 72 (60% da luz) -> Beto deve 28
        assertEquals(28.0, sharedBalance(ana), 1e-9)
        assertEquals(-28.0, sharedBalance(beto), 1e-9)
        assertEquals("Beto", ana.partnerName); assertEquals("Ana", beto.partnerName)
    }

    @Test fun reimportarNaoDuplica() {
        val (ana, beto) = casal()
        ana.sharedBills.add(SharedBill(ana.nextSharedId++, "Mercado", 200.0, true, 50.0, "2026-11-19"))
        val txt = couplePackText(ana)
        applyCouplePack(beto, parseCouplePack(txt)!!)
        val r = applyCouplePack(beto, parseCouplePack(txt)!!)
        assertEquals(0, r.added); assertEquals(0, r.updated); assertEquals(1, beto.sharedBills.size)
    }

    @Test fun acertoVoltaParaQuemCriou() {
        val (ana, beto) = casal()
        ana.sharedBills.add(SharedBill(ana.nextSharedId++, "Mercado", 200.0, true, 50.0, "2026-11-19"))
        applyCouplePack(beto, parseCouplePack(couplePackText(ana))!!)
        beto.sharedBills.single().settled = true
        val r = applyCouplePack(ana, parseCouplePack(couplePackText(beto))!!)
        assertEquals(1, r.settledHere)
        assertTrue(ana.sharedBills.single().settled)
        assertEquals(0.0, sharedBalance(ana), 0.0)
    }

    @Test fun pacoteDoProprioAparelhoERecusado() {
        val (ana, _) = casal()
        val r = applyCouplePack(ana, parseCouplePack(couplePackText(ana))!!)
        assertNotNull(r.error)
    }

    @Test fun textoQualquerNaoEPacote() {
        assertFalse(isCouplePack("gastei 20 no mercado"))
        assertNull(parseCouplePack("$COUPLE_MARK{quebrado"))
    }

    @Test fun gastosDaCasaSomamOsDois() {
        val (ana, beto) = casal()
        spendFree(ana, 50.0, "Lazer"); spendFree(beto, 30.0, "Lazer"); spendFree(beto, 20.0, "Presente")
        applyCouplePack(ana, parseCouplePack(couplePackText(beto))!!)
        val h = houseMonth(ana, "2026-11")
        assertEquals(50.0, h.mine, 0.0); assertEquals(50.0, h.partner!!, 0.0); assertEquals(100.0, h.total, 0.0)
        assertEquals(Triple("Lazer", 50.0, 30.0), h.byCat.first())
        assertNull(houseMonth(ana, "2026-12").partner)   // pacote de outro mês não entra
    }
}
