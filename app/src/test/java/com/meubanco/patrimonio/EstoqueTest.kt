package com.meubanco.patrimonio

import com.meubanco.patrimonio.domain.*
import org.junit.Assert.*
import org.junit.Test

class EstoqueTest {
    private fun base(): Pair<AppState, Product> {
        val s = AppState(); s.simDateISO = "2027-01-04"
        val arroz = saveProduct(s, null, Product(0, "Arroz", "Alimentos", 25.0))
        saveProductUse(s, arroz, "kg", 5.0, 0.0, 0.0, 0)
        // 100 g por pessoa no almoço, 2 pessoas, todo dia = 0,2 kg/dia
        setMenuPeople(s, 2)
        saveMenuItem(s, MenuItem(0, 0, 1, arroz.id, "", 0.1)); copyMenuDay(s, 0, listOf(1, 2, 3, 4, 5, 6))
        return s to arroz
    }

    @Test fun estoqueDuraEDescontaDaLista() {
        val (s, arroz) = base()
        assertEquals(2, s.shoppingList.single { it.productId == arroz.id && it.fromUso }.quantity) // ~6,1 kg → 2 pacotes
        setHomeStock(s, arroz.id, 4.0)
        assertEquals(20.0, homeDaysLeft(s, arroz)!!, 1e-9)
        assertEquals(1, s.shoppingList.single { it.productId == arroz.id && it.fromUso }.quantity) // falta ~2,1 kg → 1 pacote
        // 10 dias depois sobram 2 kg; a lista volta a pedir 1 pacote... e com 7 kg em casa nada entra
        s.simDateISO = "2027-01-14"
        assertEquals(2.0, homeNow(s, arroz), 1e-9)
        setHomeStock(s, arroz.id, 7.0)
        assertTrue(s.shoppingList.none { it.productId == arroz.id && it.fromUso })
    }

    @Test fun compradosVaoParaOEstoque() {
        val (s, arroz) = base()
        val item = s.shoppingList.single { it.productId == arroz.id && it.fromUso }
        toggleShopItem(s, item.id)
        assertTrue(storeBoughtItems(s).ok)
        assertEquals(10.0, homeNow(s, arroz), 1e-9) // 2 pacotes de 5 kg
        assertTrue(s.shoppingList.none { it.productId == arroz.id && it.fromUso }) // mês coberto
    }

    @Test fun limpezaEntraNoEstoqueENaoNoCardapio() {
        val s = AppState()
        val det = saveProduct(s, null, Product(0, "Detergente", "Limpeza", 3.0))
        saveProductUse(s, det, "ml", 500.0, 50.0, 1.0, 0) // 50 ml por dia
        assertTrue(isCleaning(det))
        assertEquals(50.0 * 365 / 12, monthQty(s, det), 1e-9)
        assertEquals(4, s.shoppingList.single { it.productId == det.id }.quantity) // ~1,52 L → 4 frascos
    }

    @Test fun limiteDoMes() {
        val s = AppState(); s.cash = 1000.0; s.monthlySpendLimit = 300.0
        val r = spendFree(s, 200.0, s.freeSpendCategories.first())
        assertTrue(r.sub.contains("resta"))
        assertEquals(100.0, monthLimitLeft(s), 1e-9)
        assertTrue(spendFree(s, 150.0, s.freeSpendCategories.first()).sub.contains("acima"))
    }
}
