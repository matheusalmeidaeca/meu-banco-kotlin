package com.meubanco.patrimonio

import com.meubanco.patrimonio.domain.*
import org.junit.Assert.*
import org.junit.Test

class VencimentoTest {
    @Test fun vencimentoEOrdem() {
        val s = AppState(); s.expenses.clear(); s.simDateISO = "2027-02-08"
        addExpense(s, "Aluguel", 400.0, "Moradia", 10)
        addExpense(s, "Internet", 130.0, "Contas", 5)
        addExpense(s, "Energia", 140.0, "Contas", 31) // fevereiro: vira dia 28
        addExpense(s, "Empréstimo", 642.0, "Outros")
        assertEquals("2027-02-28", expenseDueISO(s, s.expenses[2]))
        assertEquals(2, expenseDaysToDue(s, s.expenses[0]))
        assertTrue(expenseDueLabel(s, s.expenses[1]).contains("atrasado há 3 dias"))
        assertEquals(listOf("Internet", "Aluguel", "Energia", "Empréstimo"), expensesByDue(s).map { it.name })
        assertEquals(listOf("Aluguel", "Internet"), billsDueSoon(s).map { it.name })
        payExpense(s, s.expenses[1].id)
        assertEquals(listOf("Aluguel"), billsDueSoon(s).map { it.name })
        assertEquals(5, decodeState(encodeState(s)).expenses[1].dueDay)
    }
}
