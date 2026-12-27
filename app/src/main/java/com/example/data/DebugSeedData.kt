package com.example.data

import androidx.room.withTransaction
import com.example.core.MoneyMath
import com.example.core.SyncClock

/**
 * Populates realistic starter shop records in debug builds on first run only,
 * so the owner immediately experiences charts, low-stock alerts, dues, and receipts.
 */
object DebugSeedData {
    suspend fun seedIfEmpty(database: ShopDatabase) {
        val dao = database.shopDao()
        if (dao.getAllProducts().isNotEmpty() || dao.getMeta("seed_done") == "1") return

        database.withTransaction {
            val nowMs = System.currentTimeMillis()
            val t0 = SyncClock.daysAgoIso(12, nowMs)

            // Categories
            val catGrocery = CategoryEntity(SyncClock.newId(), "Grocery", "#0F6A57", t0, t0, 1, false, true)
            val catDairy = CategoryEntity(SyncClock.newId(), "Dairy & Drinks", "#2B5B84", t0, t0, 1, false, true)
            val catSnacks = CategoryEntity(SyncClock.newId(), "Snacks & Tea", "#C87A19", t0, t0, 1, false, true)
            val catHome = CategoryEntity(SyncClock.newId(), "Household", "#6B4E71", t0, t0, 1, false, true)
            listOf(catGrocery, catDairy, catSnacks, catHome).forEach {
                dao.upsertCategory(it)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.CATEGORIES, it.id, it.version, it.updatedAt))
            }

            // Suppliers
            val sup1 = SupplierEntity(SyncClock.newId(), "Square Consumer Foods", "01711-223344", "Tejgaon, Dhaka", 250000L, "Tuesday delivery", t0, t0, 1, false, true)
            val sup2 = SupplierEntity(SyncClock.newId(), "Pran-RFL Depot", "01819-556677", "Mirpur 10, Dhaka", 0L, "Net 15 days", t0, t0, 1, false, true)
            listOf(sup1, sup2).forEach {
                dao.upsertSupplier(it)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.SUPPLIERS, it.id, it.version, it.updatedAt))
            }

            // Customers
            val cust1 = CustomerEntity(SyncClock.newId(), "Karim Mia", "01712-901234", "House 14, Block C", 50000L, 500000L, "Regular monthly account", t0, t0, 1, false, true)
            val cust2 = CustomerEntity(SyncClock.newId(), "Nusrat Jahan", "01911-334455", "Road 5, Uttara", 0L, 300000L, "Prefers bKash", t0, t0, 1, false, true)
            val cust3 = CustomerEntity(SyncClock.newId(), "Rafiq Hardware", "01670-889900", "Bazar Lane", 120000L, 400000L, "Pays weekly", t0, t0, 1, false, true)
            listOf(cust1, cust2, cust3).forEach {
                dao.upsertCustomer(it)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.CUSTOMERS, it.id, it.version, it.updatedAt))
            }

            // Products
            val soonExpiry = SyncClock.todayKey(nowMs + 10L * 86_400_000L)
            data class SeedProd(val name: String, val sku: String, val barcode: String, val cat: String, val unit: String, val buy: Long, val sell: Long, val qty: Long, val min: Long, val sup: String?, val exp: String?)
            val defs = listOf(
                SeedProd("Miniket Rice (5kg)", "GRC-101", "8941100101", catGrocery.id, "bag", 34000L, 38500L, 28000L, 8000L, sup1.id, null),
                SeedProd("Soybean Oil (1L)", "GRC-102", "8941100102", catGrocery.id, "btl", 16200L, 18000L, 5000L, 10000L, sup1.id, null),
                SeedProd("Fresh Sugar (1kg)", "GRC-103", "8941100103", catGrocery.id, "kg", 11800L, 13500L, 32500L, 10000L, sup1.id, null),
                SeedProd("UHT Milk (1L)", "DRY-201", "8941100201", catDairy.id, "pcs", 8200L, 9500L, 4000L, 6000L, sup2.id, soonExpiry),
                SeedProd("Mango Juice (250ml)", "DRY-202", "8941100202", catDairy.id, "pcs", 2200L, 3000L, 45000L, 12000L, sup2.id, null),
                SeedProd("Ispahani Tea (400g)", "SNK-301", "8941100301", catSnacks.id, "pcs", 19500L, 22500L, 14000L, 5000L, sup1.id, null),
                SeedProd("Butter Cookies", "SNK-302", "8941100302", catSnacks.id, "pcs", 4500L, 6000L, 0L, 8000L, sup2.id, null),
                SeedProd("Dishwash Liquid", "HOM-401", "8941100401", catHome.id, "btl", 9800L, 12000L, 18000L, 5000L, sup1.id, null)
            )
            val prodEntities = defs.map { d ->
                val p = ProductEntity(SyncClock.newId(), d.name, d.sku, d.barcode, d.cat, d.unit, d.buy, d.sell, d.min, d.sup, null, d.exp, t0, t0, 1, false, true)
                dao.upsertProduct(p)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.PRODUCTS, p.id, p.version, p.updatedAt))
                if (d.qty > 0L) {
                    val m = StockMovementEntity(SyncClock.newId(), p.id, StockMovementTypes.OPENING, d.qty, d.buy, p.id, "Opening stock", t0, t0, 1, false, true)
                    dao.upsertStockMovement(m)
                    dao.upsertSyncQueue(SyncQueueEntity(SyncTables.STOCK_MOVEMENTS, m.id, m.version, m.updatedAt, SyncClock.partitionMonth(m.createdAt)))
                }
                p
            }

            // Recent sales across last 7 days so dashboard chart looks lively immediately
            var seq = 1001L
            val dayOffsets = listOf(6, 5, 4, 3, 2, 1, 0, 0)
            val methods = listOf(
                PaymentMethods.CASH, PaymentMethods.BKASH, PaymentMethods.CASH,
                PaymentMethods.DUE, PaymentMethods.NAGAD, PaymentMethods.CARD,
                PaymentMethods.CASH, PaymentMethods.BKASH
            )
            dayOffsets.forEachIndexed { idx, daysAgo ->
                val ts = SyncClock.daysAgoIso(daysAgo, nowMs - idx * 3600_000L)
                val pA = prodEntities[idx % prodEntities.size]
                val pB = prodEntities[(idx + 2) % prodEntities.size]
                val qA = ((idx % 3) + 1) * 1000L
                val qB = 2000L
                val lA = MoneyMath.lineSubtotalPaisa(pA.sellingPricePaisa, qA)
                val lB = MoneyMath.lineSubtotalPaisa(pB.sellingPricePaisa, qB)
                val subtotal = lA + lB
                val method = methods[idx]
                val paid = if (method == PaymentMethods.DUE) 0L else subtotal
                val custId = when (idx % 3) {
                    0 -> cust1.id
                    1 -> cust2.id
                    else -> null
                }
                val saleId = SyncClock.newId()
                val inv = MoneyMath.formatInvoiceNumber("INV", seq++)
                val sale = SaleEntity(saleId, inv, custId, "COMPLETED", subtotal, 0L, 0, 0, 0L, subtotal, paid, 0L, 0L, method, "", "", ts, ts, 1, false, true)
                dao.upsertSale(sale)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.SALES, sale.id, sale.version, sale.updatedAt, SyncClock.partitionMonth(sale.createdAt)))

                listOf(Triple(pA, qA, lA), Triple(pB, qB, lB)).forEach { (prod, qty, lineTotal) ->
                    dao.upsertSaleItem(SaleItemEntity(SyncClock.newId(), saleId, prod.id, prod.name, prod.unit, prod.purchasePricePaisa, prod.sellingPricePaisa, qty, 0L, 0L, lineTotal, ts, ts, 1, false, true))
                }
                if (paid > 0L) {
                    val pay = PaymentEntity(SyncClock.newId(), "CUSTOMER", custId, saleId, "IN", paid, method, "Sale $inv", ts, ts, 1, false, true)
                    dao.upsertPayment(pay)
                    dao.upsertSyncQueue(SyncQueueEntity(SyncTables.PAYMENTS, pay.id, pay.version, pay.updatedAt, SyncClock.partitionMonth(pay.createdAt)))
                }
            }

            // Sample Expenses
            val e1 = ExpenseEntity(SyncClock.newId(), "RENT", "Shop Rent", 850000L, SyncClock.todayKey(nowMs - 5L * 86_400_000L), PaymentMethods.CASH, null, "MONTHLY", null, "Ground floor", t0, t0, 1, false, true)
            val e2 = ExpenseEntity(SyncClock.newId(), "UTILITY", "Electricity Bill", 145000L, SyncClock.todayKey(nowMs - 2L * 86_400_000L), PaymentMethods.BKASH, null, "NONE", null, "DESCO prepaid", t0, t0, 1, false, true)
            listOf(e1, e2).forEach {
                dao.upsertExpense(it)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.EXPENSES, it.id, it.version, it.updatedAt))
            }

            // Update settings sequence
            val settings = ShopRepository.defaultSettings(dirty = true).copy(
                invoiceSequence = seq,
                onboardingCompleted = false
            )
            dao.upsertSettings(settings)
            dao.upsertSyncQueue(SyncQueueEntity(SyncTables.SETTINGS, settings.id, settings.version, settings.updatedAt))
            dao.setMeta(AppMetaEntity("seed_done", "1"))
        }
    }
}
