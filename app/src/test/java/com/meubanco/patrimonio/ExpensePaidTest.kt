package com.meubanco.patrimonio

import com.meubanco.patrimonio.domain.*
import org.junit.Assert.*
import org.junit.Test

class ExpensePaidTest {
    private fun base(): AppState { val s = AppState(); s.expenses.clear(); s.cash = 1000.0; addExpense(s, "Luz", 120.0, "Contas"); addExpense(s, "Internet", 100.0, "Contas"); return s }

    @Test fun naoDescontaSozinhoEsperaMarcar() {
        val s = base()
        repeat(40) { simulateOneDay(s) }
        assertEquals(1000.0, s.cash, 1e-9)
        assertTrue(s.history.none { it.type == "despesa" })
        // a previsão ainda conta com eles
        assertTrue(project(s, 40).endCash < 1000.0)
    }

    @Test fun marcarPagoEDesfazer() {
        val s = base(); val luz = s.expenses[0]
        assertTrue(payExpense(s, luz.id).ok)
        assertEquals(880.0, s.cash, 1e-9); assertTrue(isExpensePaid(s, luz))
        assertFalse(payExpense(s, luz.id).ok)
        assertEquals(120.0, s.monthlyStats[ymKey(s.simDateISO)]!!.cats["Contas"]!!, 1e-9)
        assertTrue(unpayExpense(s, luz.id).ok)
        assertEquals(1000.0, s.cash, 1e-9); assertFalse(isExpensePaid(s, luz))
        assertEquals(0.0, s.monthlyStats[ymKey(s.simDateISO)]!!.spent, 1e-9)
        assertTrue(payAllPendingExpenses(s).ok); assertEquals(780.0, s.cash, 1e-9)
    }

    @Test fun automaticoSoDescontaPendentes() {
        val s = base(); s.settings.autoPayExpenses = true; s.simDateISO = "2027-01-02"
        payExpense(s, s.expenses[0].id) // luz paga à mão
        val c = s.cash
        repeat(40) { simulateOneDay(s) }
        // até o próximo mês, só a internet (pendente) foi descontada uma vez
        val desc = s.history.filter { it.label.startsWith("Gastos fixos de") }
        assertTrue(desc.isNotEmpty())
        assertEquals(-100.0, desc.last().amount, 1e-9)
        assertTrue(s.cash < c)
    }
}
