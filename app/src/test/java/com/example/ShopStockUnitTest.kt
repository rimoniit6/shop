package com.example

import com.example.core.MoneyMath
import com.example.core.PinSecurity
import com.example.core.SyncClock
import com.example.data.*
import org.junit.Assert.*
import org.junit.Test

class ShopStockUnitTest {

    @Test
    fun exactMoneyQtyAndBasisPointsMath() {
        // 1.500 kg at ৳135.50/kg = 203.25 -> 20325 paisa
        assertEquals(20325L, MoneyMath.lineSubtotalPaisa(13550L, 1500L))
        // 15% VAT on ৳1,000.00 = ৳150.00
        assertEquals(15000L, MoneyMath.applyBasisPoints(100_000L, 1500))
        // Parsing Bengali digits works cleanly
        assertEquals(12550L, MoneyMath.parsePaisa("১২৫.৫০"))
        assertEquals(2500L, MoneyMath.parseQtyThousandths("২.৫"))
        assertEquals("INV-01042", MoneyMath.formatInvoiceNumber("INV", 1042L))
        assertEquals("৳1,250.50", MoneyMath.formatMoney(125050L, "৳", bengaliDigits = false))
    }

    @Test
    fun derivedStockIgnoresTombstones() {
        val now = SyncClock.nowIso()
        val moves = listOf(
            StockMovementEntity("1", "p1", StockMovementTypes.OPENING, 10_000L, 1000L, null, "", now, now),
            StockMovementEntity("2", "p1", StockMovementTypes.PURCHASE, 5_000L, 1000L, null, "", now, now),
            StockMovementEntity("3", "p1", StockMovementTypes.SALE, -3_000L, 1000L, null, "", now, now),
            StockMovementEntity("4", "p1", StockMovementTypes.SALE_RETURN, 1_000L, 1000L, null, "", now, now),
            StockMovementEntity("5", "p1", StockMovementTypes.ADJUST_DAMAGE, -500L, 1000L, null, "", now, now),
            // Deleted movement must be ignored
            StockMovementEntity("6", "p1", StockMovementTypes.SALE, -9_000L, 1000L, null, "", now, now, deleted = true)
        )
        val stock = ShopCalculations.calculateStockByProduct(moves)
        assertEquals(12_500L, stock["p1"])
    }

    @Test
    fun customerDueCalculationAndCreditLimit() {
        val now = SyncClock.nowIso()
        val customer = CustomerEntity("c1", "Karim", openingBalancePaisa = 50_000L, creditLimitPaisa = 100_000L, createdAt = now, updatedAt = now)
        val sales = listOf(
            SaleEntity("s1", "INV-1", "c1", "COMPLETED", totalPaisa = 80_000L, returnTotalPaisa = 10_000L, createdAt = now, updatedAt = now)
        )
        val pays = listOf(
            PaymentEntity("p1", "CUSTOMER", "c1", "s1", "IN", 15_000L, PaymentMethods.CASH, "", now, now)
        )
        val result = ShopCalculations.calculateCustomerDue(customer, sales, pays)
        // 50,000 opening + 80,000 sale - 10,000 return - 15,000 paid = 105,000
        assertEquals(105_000L, result.duePaisa)
        assertTrue(result.isOverCreditLimit)
    }

    @Test
    fun profitAndLossExcludesVatFromIncome() {
        val now = SyncClock.nowIso()
        val sales = listOf(
            SaleEntity(
                id = "s1", invoiceNumber = "INV-1", status = "COMPLETED",
                subtotalPaisa = 100_000L, vatPaisa = 15_000L, totalPaisa = 115_000L,
                returnTotalPaisa = 23_000L, returnExVatPaisa = 20_000L,
                createdAt = now, updatedAt = now
            )
        )
        val saleItems = listOf(
            SaleItemEntity(
                id = "si1", saleId = "s1", productId = "p1", productName = "Rice",
                unitCostPaisa = 60_000L, unitPricePaisa = 100_000L,
                qtyThousandths = 1000L, returnedQtyThousandths = 200L,
                lineTotalPaisa = 100_000L, createdAt = now, updatedAt = now
            )
        )
        val expenses = listOf(
            ExpenseEntity("e1", "RENT", "Rent", 10_000L, SyncClock.todayKey(), PaymentMethods.CASH, createdAt = now, updatedAt = now)
        )
        val pnl = ShopCalculations.calculateProfitAndLoss(sales, saleItems, expenses)
        // Sales ex-VAT = 100,000; Returns ex-VAT = 20,000; COGS = 60,000 * 0.8 = 48,000; Expenses = 10,000
        // Net Profit = (100,000 - 20,000) - 48,000 - 10,000 = 22,000 (VAT 15,000 excluded!)
        assertEquals(100_000L, pnl.salesExVatPaisa)
        assertEquals(15_000L, pnl.vatCollectedPaisa)
        assertEquals(20_000L, pnl.returnsExVatPaisa)
        assertEquals(48_000L, pnl.cogsPaisa)
        assertEquals(10_000L, pnl.expensesPaisa)
        assertEquals(22_000L, pnl.netProfitPaisa)
    }

    @Test
    fun pinSecuritySaltedHashAndLockout() {
        val salt = PinSecurity.generateSaltHex()
        val hash = PinSecurity.hashPin("4829", salt)
        assertTrue(PinSecurity.verifyPin("4829", salt, hash))
        assertFalse(PinSecurity.verifyPin("1234", salt, hash))
        val lockUntil = PinSecurity.nextLockoutUntil(5, nowMs = 1_000L)
        assertTrue(PinSecurity.isLockedOut(5, lockUntil, nowMs = 5_000L))
        assertFalse(PinSecurity.isLockedOut(5, lockUntil, nowMs = 40_000L))
    }

    @Test
    fun monotonicIsoClockAlwaysAdvances() {
        val first = SyncClock.monotonicNowIso(null, nowMs = 1_700_000_000_000L)
        val second = SyncClock.monotonicNowIso(first, nowMs = 1_699_999_000_000L) // Simulated clock skew backward
        assertTrue(SyncClock.parseIsoMillis(second) > SyncClock.parseIsoMillis(first))
    }
}
