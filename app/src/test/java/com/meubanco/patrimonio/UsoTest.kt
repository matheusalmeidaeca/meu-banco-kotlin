package com.meubanco.patrimonio

import com.meubanco.patrimonio.domain.*
import org.junit.Assert.*
import org.junit.Test

class UsoTest {
    @Test fun cardapioCalculaEstoqueQueVaiParaGastosFixos() {
        val s = AppState()
        // arroz: pacote 5 kg por R$ 25 -> R$ 5/kg
        val arroz = saveProduct(s, null, Product(0, "Arroz", "Alimentos", 25.0))
        saveProductUse(s, arroz, "kg", 5.0, 0.0, 0.0, 0)
        // 100 g por pessoa no almoço, 2 pessoas, 7 dias -> 1,4 kg/semana
        setMenuPeople(s, 2)
        assertTrue(saveMenuItem(s, MenuItem(0, 0, 1, arroz.id, "", 0.1)).ok)
        assertTrue(copyMenuDay(s, 0, listOf(1, 2, 3, 4, 5, 6)).ok)
        assertEquals(1.4, menuWeekQty(s, arroz.id), 1e-9)
        val mes = 1.4 / 7.0 * 365.0 / 12.0
        assertEquals(mes, monthQty(s, arroz), 1e-9)          // ~6,08 kg no mês
        assertEquals(2, packsNeeded(s, arroz))                // 2 pacotes de 5 kg
        assertEquals(mes * 5.0, monthCost(s, arroz), 1e-9)   // ~R$ 30,42
        // tudo vai para a lista de compras: 2 pacotes de arroz; sem gasto fixo separado
        val item = s.shoppingList.single { it.fromUso && it.productId == arroz.id }
        assertEquals(2, item.quantity); assertEquals(25.0, item.price, 1e-9)
        assertNull(s.usoLinkedExpenseId)
        val alim = s.expenses.find { it.id == s.shoppingLinkedExpenseId }!!
        assertEquals(50.0, alim.amount, 0.01)
        // marcado continua marcado depois de recalcular; item manual não é mexido
        toggleShopItem(s, item.id)
        addShopItem(s, "Sabão", "Limpeza", 10.0, 1)
        saveMenuItem(s, MenuItem(0, 5, 3, null, "Pizza", 0.0, 70.0))
        assertTrue(s.shoppingList.single { it.fromUso && it.productId == arroz.id }.checked)
        assertEquals(1, s.shoppingList.count { it.name == "Sabão" })
        val pizza = s.shoppingList.single { it.name == "Pizza (cardápio)" }
        assertEquals(round2(70.0 / 7.0 * 365.0 / 12.0), pizza.price, 0.01)
        assertEquals(round2(50.0 + 10.0 + pizza.price), alim.amount, 0.01)
        // item automático não pode ser removido à mão
        removeShopItem(s, pizza.id); assertTrue(s.shoppingList.any { it.id == pizza.id })
        // uso fora do cardápio soma no estoque do mês
        val cafe = saveProduct(s, null, Product(0, "Café", "Alimentos", 20.0))
        saveProductUse(s, cafe, "kg", 0.5, 0.010, 1.0, 0)
        assertEquals(0.010 * 365.0 / 12.0, monthQty(s, cafe), 1e-9)
        // backup ida e volta
        val back = decodeState(encodeState(s))
        assertEquals(8, back.menuItems.size); assertEquals(2, back.menuPeople)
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
    }
}
