package com.meubanco.patrimonio

import com.meubanco.patrimonio.domain.*
import org.junit.Assert.*
import org.junit.Test

class PayslipTest {
    @Test fun cltNaoRecebeSalarioSimulado() {
        val s = AppState(); s.income.incomeType = "empregado"; s.cash = 0.0
        repeat(70) { simulateOneDay(s) }
        assertTrue(s.history.none { it.type == "renda" })
        assertEquals(0.0, s.income.totalReceived, 0.0)
    }

    @Test fun lancarEDesfazer() {
        val s = AppState(); s.cash = 100.0
        val r = addPayslip(s, Payslip(refYM = "2026-11", gross = 2000.0, discounts = 250.0, net = 1750.0, fgts = 160.0))
        assertTrue(r.ok)
        assertEquals(1850.0, s.cash, 1e-9); assertEquals(160.0, s.fgts.balance, 1e-9)
        assertEquals(1750.0, s.monthlyStats[ymKey(s.simDateISO)]!!.income, 1e-9)
        assertEquals(1750.0, estimatedMonthlyIncome(s), 1e-9)
        assertTrue(deletePayslip(s, s.payslips[0].id).ok)
        assertEquals(100.0, s.cash, 1e-9); assertEquals(0.0, s.fgts.balance, 1e-9)
        assertEquals(0.0, s.monthlyStats[ymKey(s.simDateISO)]!!.income, 1e-9)
        assertFalse(addPayslip(s, Payslip(refYM = "2026-11", net = 0.0)).ok)
    }

    @Test fun leContrachequeTipico() {
        val rows = listOf(
            "MERCADO EXEMPLO LTDA   CNPJ 00.000.000/0001-00",
            "Recibo de Pagamento de Salário   Referência: Novembro de 2026",
            "Cód.   Descrição   Referência   Vencimentos   Descontos",
            "001   SALARIO   30,00   2.000,00",
            "050   HORAS EXTRAS 50%   10,00   136,36",
            "998   INSS   9,00   175,40",
            "999   IRRF   0,00   12,30",
            "Total de Vencimentos   Total de Descontos",
            "2.136,36   187,70",
            "Valor Líquido   1.948,66",
            "Salário Base   Sal. Contr. INSS   Base Cálc. FGTS   FGTS do Mês   Base Cálc. IRRF   Faixa IRRF",
            "2.000,00   2.136,36   2.136,36   170,91   1.960,96   7,5",
        )
        val d = parsePayslipText(rows)
        assertEquals("2026-11", d.refYM)
        assertEquals(2136.36, d.gross, 1e-9)
        assertEquals(187.70, d.discounts, 1e-9)
        assertEquals(1948.66, d.net, 1e-9)
        assertEquals(175.40, d.inss, 1e-9)
        assertEquals(12.30, d.irrf, 1e-9)
        assertEquals(170.91, d.fgts, 1e-9)
        assertEquals(listOf("SALARIO", "HORAS EXTRAS 50%", "INSS", "IRRF"), d.lines.map { it.label })
        assertEquals("desconto", d.lines.first { it.label == "INSS" }.kind)
    }

    @Test fun semTotaisCalculaPelosItens() {
        val d = parsePayslipText(listOf("Mês/Ano 10/2026", "SALARIO 1.500,00", "INSS 112,50", "VALE TRANSPORTE 90,00"))
        assertEquals("2026-10", d.refYM)
        assertEquals(1500.0, d.gross, 1e-9); assertEquals(202.5, d.discounts, 1e-9); assertEquals(1297.5, d.net, 1e-9)
    }
}
