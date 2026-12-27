package com.example.data

import com.example.core.MoneyMath
import com.example.core.SyncClock

/**
 * Pure, side-effect-free calculation helpers for stock, dues, cash-in-hand, P&L, and aging.
 * Ensures UI and unit tests share the exact same formulas.
 */
object ShopCalculations {

    fun calculateStockByProduct(movements: List<StockMovementEntity>): Map<String, Long> {
        val map = mutableMapOf<String, Long>()
        for (m in movements) {
            if (!m.deleted) {
                map[m.productId] = (map[m.productId] ?: 0L) + m.quantityDeltaThousandths
            }
        }
        return map
    }

    fun buildProductsWithStock(
        products: List<ProductEntity>,
        categories: List<CategoryEntity>,
        suppliers: List<SupplierEntity>,
        movements: List<StockMovementEntity>
    ): List<ProductWithStock> {
        val catMap = categories.filter { !it.deleted }.associate { it.id to it.name }
        val supMap = suppliers.filter { !it.deleted }.associate { it.id to it.name }
        val stockMap = calculateStockByProduct(movements)
        return products.filter { !it.deleted }.map { p ->
            ProductWithStock(
                product = p,
                categoryName = p.categoryId?.let { catMap[it] } ?: "",
                supplierName = p.supplierId?.let { supMap[it] },
                stockThousandths = stockMap[p.id] ?: 0L
            )
        }
    }

    fun calculateCustomerDue(
        customer: CustomerEntity,
        sales: List<SaleEntity>,
        payments: List<PaymentEntity>
    ): CustomerWithDue {
        val activeSales = sales.filter {
            !it.deleted && it.status == "COMPLETED" && it.customerId == customer.id
        }
        val totalSales = activeSales.sumOf { it.totalPaisa }
        val totalReturns = activeSales.sumOf { it.returnTotalPaisa }
        val totalPaid = payments.filter {
            !it.deleted && it.partyType == "CUSTOMER" && it.partyId == customer.id
        }.sumOf {
            if (it.direction == "IN") it.amountPaisa else -it.amountPaisa
        }
        val due = maxOf(0L, customer.openingBalancePaisa + totalSales - totalReturns - totalPaid)
        val oldestUnpaid = if (due > 0L) {
            activeSales.minByOrNull { it.createdAt }?.createdAt ?: customer.createdAt
        } else null
        return CustomerWithDue(
            customer = customer,
            totalSalesPaisa = totalSales,
            totalReturnsPaisa = totalReturns,
            totalPaidPaisa = totalPaid,
            duePaisa = due,
            oldestUnpaidIso = oldestUnpaid
        )
    }

    fun calculateSupplierDue(
        supplier: SupplierEntity,
        purchases: List<PurchaseEntity>,
        payments: List<PaymentEntity>
    ): SupplierWithDue {
        val activePurchases = purchases.filter {
            !it.deleted && it.status == "COMPLETED" && it.supplierId == supplier.id
        }
        val totalPurchases = activePurchases.sumOf { it.totalPaisa }
        val totalReturns = activePurchases.sumOf { it.returnTotalPaisa }
        val totalPaid = payments.filter {
            !it.deleted && it.partyType == "SUPPLIER" && it.partyId == supplier.id
        }.sumOf {
            if (it.direction == "OUT") it.amountPaisa else -it.amountPaisa
        }
        val due = maxOf(0L, supplier.openingBalancePaisa + totalPurchases - totalReturns - totalPaid)
        return SupplierWithDue(
            supplier = supplier,
            totalPurchasesPaisa = totalPurchases,
            totalReturnsPaisa = totalReturns,
            totalPaidPaisa = totalPaid,
            duePaisa = due
        )
    }

    /**
     * Profit = (Sales ex-VAT - Returns ex-VAT) - COGS - Expenses.
     * VAT is explicitly excluded from revenue and profit.
     */
    fun calculateProfitAndLoss(
        sales: List<SaleEntity>,
        saleItems: List<SaleItemEntity>,
        expenses: List<ExpenseEntity>,
        fromIso: String? = null,
        toIso: String? = null
    ): ProfitAndLossReport {
        val filteredSales = sales.filter { s ->
            !s.deleted && s.status == "COMPLETED" &&
                (fromIso == null || s.createdAt >= fromIso) &&
                (toIso == null || s.createdAt <= toIso)
        }
        val saleIds = filteredSales.mapTo(HashSet()) { it.id }

        val salesExVat = filteredSales.sumOf { maxOf(0L, it.totalPaisa - it.vatPaisa) }
        val vatCollected = filteredSales.sumOf { it.vatPaisa }
        val returnsExVat = filteredSales.sumOf { it.returnExVatPaisa }

        val cogs = saleItems.filter { !it.deleted && it.saleId in saleIds }.sumOf { item ->
            val netQty = maxOf(0L, item.qtyThousandths - item.returnedQtyThousandths)
            MoneyMath.lineSubtotalPaisa(item.unitCostPaisa, netQty)
        }

        val fromDay = fromIso?.take(10)
        val toDay = toIso?.take(10)
        val totalExpenses = expenses.filter { e ->
            !e.deleted &&
                (fromDay == null || e.expenseDate >= fromDay) &&
                (toDay == null || e.expenseDate <= toDay)
        }.sumOf { it.amountPaisa }

        val netProfit = MoneyMath.calculateNetProfitPaisa(
            salesExVatPaisa = salesExVat,
            returnsExVatPaisa = returnsExVat,
            cogsPaisa = cogs,
            expensesPaisa = totalExpenses
        )

        return ProfitAndLossReport(
            salesExVatPaisa = salesExVat,
            vatCollectedPaisa = vatCollected,
            returnsExVatPaisa = returnsExVat,
            cogsPaisa = cogs,
            expensesPaisa = totalExpenses,
            netProfitPaisa = netProfit
        )
    }

    fun calculateCashInHandPaisa(
        payments: List<PaymentEntity>,
        expenses: List<ExpenseEntity>
    ): Long {
        val cashIn = payments.filter {
            !it.deleted && it.method == PaymentMethods.CASH && it.direction == "IN"
        }.sumOf { it.amountPaisa }
        val cashOut = payments.filter {
            !it.deleted && it.method == PaymentMethods.CASH && it.direction == "OUT"
        }.sumOf { it.amountPaisa }
        val cashExpenses = expenses.filter {
            !it.deleted && it.method == PaymentMethods.CASH
        }.sumOf { it.amountPaisa }
        return cashIn - cashOut - cashExpenses
    }

    fun calculateDueAging(
        customers: List<CustomerWithDue>,
        nowMs: Long = System.currentTimeMillis()
    ): DueAgingSummary {
        var d0 = 0L
        var d31 = 0L
        var d61 = 0L
        var d90 = 0L
        for (c in customers) {
            if (c.duePaisa <= 0L) continue
            val ageMs = nowMs - SyncClock.parseIsoMillis(c.oldestUnpaidIso ?: c.customer.createdAt)
            val days = (ageMs / 86_400_000L).coerceAtLeast(0L)
            when {
                days <= 30 -> d0 += c.duePaisa
                days <= 60 -> d31 += c.duePaisa
                days <= 90 -> d61 += c.duePaisa
                else -> d90 += c.duePaisa
            }
        }
        return DueAgingSummary(d0, d31, d61, d90)
    }
}
