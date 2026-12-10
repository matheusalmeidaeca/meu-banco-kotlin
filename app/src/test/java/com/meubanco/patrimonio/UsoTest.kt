package com.meubanco.patrimonio

import com.meubanco.patrimonio.domain.*
import org.junit.Assert.*
import org.junit.Test

class UsoTest {
    @Test fun cardapioUsaProdutosEEstoque() {
        val s = AppState()
        // arroz: pacote 5 kg por R$ 25 -> R$ 5/kg
        val arroz = saveProduct(s, null, Product(0, "Arroz", "Alimentos", 25.0))
        saveProductUse(s, arroz, "kg", 5.0, 0.0, 0.0, 0.0, 0)
        // sem estoque, o cardápio não aceita
        assertFalse(saveMenuItem(s, MenuItem(0, 0, 1, arroz.id, "", 0.1)).ok)
        assertTrue(setStock(s, arroz.id, 1.0).ok)
        // 100 g por pessoa, 2 pessoas -> 0,2 kg = R$ 1
        setMenuPeople(s, 2)
        assertTrue(saveMenuItem(s, MenuItem(0, 0, 1, arroz.id, "", 0.1)).ok)
        assertEquals(1.0, menuWeekCost(s), 1e-9)
        // copiar para 4 dias -> 1,0 kg: cabe; para 5 dias -> 1,2 kg: não cabe
        assertTrue(copyMenuDay(s, 0, listOf(1, 2, 3, 4)).ok)
        assertFalse(copyMenuDay(s, 0, listOf(5)).ok)
        assertEquals(5, s.menuItems.size)
        // aumentar pessoas estoura o estoque -> bloqueado
        assertFalse(setMenuPeople(s, 3).ok); assertEquals(2, s.menuPeople)
        // estoque não pode ficar abaixo do que o cardápio usa
        assertFalse(setStock(s, arroz.id, 0.5).ok)
        // gasto fixo único "Gastos por uso" = R$ 5/semana
        val e = s.expenses.find { it.id == s.usoLinkedExpenseId }!!
        assertEquals("Gastos por uso", e.name)
        assertEquals(round2(5.0 / 7.0 * 365.0 / 12.0), e.amount, 0.01)
        // uso fora do cardápio soma junto: 1 kg por semana de detergente? (aqui: 10 g por dia de café)
        val cafe = saveProduct(s, null, Product(0, "Café", "Alimentos", 20.0))
        saveProductUse(s, cafe, "kg", 0.5, 0.5, 0.010, 1.0, 0)
        assertEquals(5.0 / 7.0 + 0.4, usoDailyTotal(s), 1e-9)
        // backup ida e volta
        val back = decodeState(encodeState(s))
        assertEquals(5, back.menuItems.size); assertEquals(1.0, back.products.first { it.name == "Arroz" }.stock, 1e-9)
    }

    @Test fun migraV61() {
        val s = AppState()
        s.usoItems.add(UsoItem(1, "Feijão", "g", 8.0, 1000.0, 0.0, 0.0, 0, true))
        s.menuItems.add(MenuItem(1, 0, 1, null, "Feijão", 80.0, 0.0, usoId = 1))
        s.nextMenuId = 2
        val back = decodeState(encodeState(s))
        val f = back.products.first { it.name == "Feijão" }
        assertEquals(f.id, back.menuItems[0].productId)
        assertTrue(back.usoItems.isEmpty())
        assertEquals(80.0, f.stock, 1e-9)
    }
}
