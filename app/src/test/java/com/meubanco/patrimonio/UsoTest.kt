package com.meubanco.patrimonio

import com.meubanco.patrimonio.domain.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsoTest {
    @Test fun usoECardapioEntramNosGastosFixos() {
        val s = AppState()
        // arroz: 5000 g por R$ 25, usa 200 g 1x por dia -> R$ 1/dia
        saveUsoItem(s, null, UsoItem(0, "Arroz", "g", 25.0, 5000.0, 200.0, 1.0, 0))
        val e = s.expenses.find { it.id == s.usoLinkedExpenseId }!!
        assertEquals(round2(365.0 / 12.0), e.amount, 0.01)
        // cardápio: 100 g de arroz por pessoa no almoço de segunda, 2 pessoas -> R$ 1/semana
        val arroz = s.usoItems.first()
        saveMenuItem(s, MenuItem(0, 0, 1, arroz.id, "Arroz", 100.0, 0.0))
        setMenuPeople(s, 2)
        assertEquals(1.0, menuWeekCost(s), 1e-9)
        val m = s.expenses.find { it.id == s.menuLinkedExpenseId }!!
        assertEquals(round2(365.0 / 12.0 / 7.0), m.amount, 0.01)
        // só no cardápio: some do uso
        saveUsoItem(s, arroz.id, UsoItem(arroz.id, "Arroz", "g", 25.0, 5000.0, 200.0, 1.0, 0, menuOnly = true))
        assertNull(s.usoLinkedExpenseId)
        // round-trip do backup
        val back = decodeState(encodeState(s))
        assertEquals(1, back.menuItems.size); assertEquals(2, back.menuPeople); assertEquals(true, back.usoItems[0].menuOnly)
    }
}
