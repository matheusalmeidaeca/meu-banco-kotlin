package com.meubanco.patrimonio

import com.meubanco.patrimonio.domain.*
import org.junit.Assert.*
import org.junit.Test

class UnidadeTest {
    @Test fun macarraoMeioQuiloNaoSuperfatura() {
        val s = AppState()
        val mac = saveProduct(s, null, Product(0, "Macarrão", "Alimentos", 2.50))
        saveProductUse(s, mac, "g", 0.5, 0.0, 0.0, 0) // digitou "0,500 g"
        assertEquals("kg", mac.unit); assertEquals(0.5, mac.packQty, 1e-9)
        assertEquals("R$ 5,00/kg", unitPriceLabel(mac).replace('\u00a0', ' '))
        // 100 g por pessoa (a tela guarda em kg: 0,1)
        saveMenuItem(s, MenuItem(0, 0, 1, mac.id, "", 0.1))
        assertEquals(0.5, menuWeekCost(s), 1e-9)
        assertEquals(1, s.shoppingList.single { it.productId == mac.id }.quantity)
    }

    @Test fun cadastroAntigoEmGramasEhCorrigido() {
        val s = AppState()
        s.products.add(Product(1, "Macarrão", "Alimentos", 2.50, unit = "g", packQty = 0.5)); s.nextProductId = 2
        s.menuItems.add(MenuItem(1, 0, 1, 1, "Macarrão", 100.0)); s.nextMenuId = 2
        val back = decodeState(encodeState(s))
        assertEquals("kg", back.products[0].unit)
        assertEquals(0.1, back.menuItems[0].qty, 1e-9)
        assertEquals(0.5, menuWeekCost(back), 1e-9)
    }

    @Test fun quinhentosGramasContinuaCerto() {
        val s = AppState()
        val mac = saveProduct(s, null, Product(0, "Macarrão", "Alimentos", 2.50))
        saveProductUse(s, mac, "g", 500.0, 0.0, 0.0, 0)
        assertEquals("g", mac.unit)
        assertEquals("R$ 5,00/kg", unitPriceLabel(mac).replace('\u00a0', ' '))
    }

    @Test fun estoqueContadoEmUnidades() {
        val s = AppState(); s.simDateISO = "2027-01-04"
        val mac = saveProduct(s, null, Product(0, "Macarrão", "Alimentos", 2.50))
        saveProductUse(s, mac, "kg", 0.25, 0.0, 0.0, 0) // 1 un = 0,250 kg
        saveMenuItem(s, MenuItem(0, 0, 1, mac.id, "", 0.1)); copyMenuDay(s, 0, listOf(1, 2, 3, 4, 5, 6)) // 100 g por dia
        assertTrue(countsInPacks(mac))
        setHomeStock(s, mac.id, 4.5 * puPack(mac)) // contou 4,5 unidades
        assertEquals("4,5 un (1,125 kg)", fmtStock(mac, homeNow(s, mac)))
        assertEquals(11.25, homeDaysLeft(s, mac)!!, 1e-9)
    }
}
