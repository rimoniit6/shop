package com.example.data

import androidx.room.withTransaction
import com.example.core.MoneyMath
import com.example.core.SyncClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Offline-first repository.
 * Every business write executes inside a single Room transaction:
 * 1. Saves entity with dirty = true, version + 1, monotonic updatedAt.
 * 2. Upserts the single sync_queue entry for (tableName, recordId).
 * 3. Fires optional onLocalChange callback to schedule debounced background sync.
 */
class ShopRepository(
    private val database: ShopDatabase,
    private val onLocalChange: () -> Unit = {}
) {
    private val dao = database.shopDao()

    val categories: Flow<List<CategoryEntity>> = dao.observeCategories()
    val productsRaw: Flow<List<ProductEntity>> = dao.observeProducts()
    val stockMovements: Flow<List<StockMovementEntity>> = dao.observeStockMovements()
    val customersRaw: Flow<List<CustomerEntity>> = dao.observeCustomers()
    val suppliersRaw: Flow<List<SupplierEntity>> = dao.observeSuppliers()
    val salesRaw: Flow<List<SaleEntity>> = dao.observeSales()
    val saleItemsRaw: Flow<List<SaleItemEntity>> = dao.observeSaleItems()
    val purchasesRaw: Flow<List<PurchaseEntity>> = dao.observePurchases()
    val purchaseItemsRaw: Flow<List<PurchaseItemEntity>> = dao.observePurchaseItems()
    val payments: Flow<List<PaymentEntity>> = dao.observePayments()
    val expenses: Flow<List<ExpenseEntity>> = dao.observeExpenses()
    val pendingSyncCount: Flow<Int> = dao.observePendingSyncCount()
    val unresolvedConflicts: Flow<List<ConflictEntity>> = dao.observeUnresolvedConflicts()
    val conflictCount: Flow<Int> = dao.observeConflictCount()

    val settings: Flow<SettingsEntity> = dao.observeSettings().map {
        it ?: defaultSettings(dirty = false)
    }

    val productsWithStock: Flow<List<ProductWithStock>> = combine(
        productsRaw, categories, suppliersRaw, stockMovements
    ) { products, cats, sups, moves ->
        ShopCalculations.buildProductsWithStock(products, cats, sups, moves)
    }

    val customersWithDue: Flow<List<CustomerWithDue>> = combine(
        customersRaw, salesRaw, payments
    ) { customers, sales, pays ->
        customers.map { ShopCalculations.calculateCustomerDue(it, sales, pays) }
    }

    val suppliersWithDue: Flow<List<SupplierWithDue>> = combine(
        suppliersRaw, purchasesRaw, payments
    ) { suppliers, purchases, pays ->
        suppliers.map { ShopCalculations.calculateSupplierDue(it, purchases, pays) }
    }

    val salesWithItems: Flow<List<SaleWithItems>> = combine(
        salesRaw, saleItemsRaw, customersRaw
    ) { sales, items, customers ->
        val itemsBySale = items.groupBy { it.saleId }
        val custMap = customers.associate { it.id to it.name }
        sales.map { s ->
            SaleWithItems(
                sale = s,
                items = itemsBySale[s.id].orEmpty(),
                customerName = s.customerId?.let { custMap[it] }
            )
        }
    }

    val purchasesWithItems: Flow<List<PurchaseWithItems>> = combine(
        purchasesRaw, purchaseItemsRaw, suppliersRaw
    ) { purchases, items, suppliers ->
        val itemsByPurchase = items.groupBy { it.purchaseId }
        val supMap = suppliers.associate { it.id to it.name }
        purchases.map { p ->
            PurchaseWithItems(
                purchase = p,
                items = itemsByPurchase[p.id].orEmpty(),
                supplierName = p.supplierId?.let { supMap[it] }
            )
        }
    }

    fun observeMovementsForProduct(productId: String): Flow<List<StockMovementEntity>> =
        dao.observeMovementsForProduct(productId)

    fun observeDashboard(): Flow<DashboardSnapshot> {
        val coreFlow = combine(
            productsWithStock,
            customersWithDue,
            suppliersWithDue,
            salesRaw,
            saleItemsRaw
        ) { products, customers, suppliers, sales, items ->
            Tuple5(products, customers, suppliers, sales, items)
        }
        return combine(
            coreFlow,
            payments,
            expenses,
            pendingSyncCount,
            conflictCount
        ) { t, pays, exps, pending, conflicts ->
            val todayKey = SyncClock.todayKey()
            val activeSales = t.sales.filter { !it.deleted && it.status == "COMPLETED" }
            val todaySales = activeSales.filter { it.createdAt.startsWith(todayKey) }
            val stockValue = t.products.sumOf { it.stockValuePaisa }
            val lowStock = t.products.count { it.isLowStock }
            val outOfStock = t.products.count { it.isOutOfStock }
            val expiringLimit = SyncClock.todayKey(System.currentTimeMillis() + 30L * 86_400_000L)
            val expiring = t.products.count { p ->
                val exp = p.product.expiryDate
                !exp.isNullOrBlank() && exp <= expiringLimit && p.stockThousandths > 0L
            }
            val cashInHand = ShopCalculations.calculateCashInHandPaisa(pays, exps)

            val dayFmt = SimpleDateFormat("dd", Locale.US)
            val salesByDay = activeSales.groupBy { it.createdAt.take(10) }
                .mapValues { (_, list) -> list.sumOf { maxOf(0L, it.totalPaisa - it.returnTotalPaisa) } }

            val sales7 = (6 downTo 0).map { offset ->
                val ms = System.currentTimeMillis() - offset * 86_400_000L
                val key = SyncClock.todayKey(ms)
                DailySalesPoint(key, dayFmt.format(Date(ms)), salesByDay[key] ?: 0L)
            }
            val sales30 = (29 downTo 0).map { offset ->
                val ms = System.currentTimeMillis() - offset * 86_400_000L
                val key = SyncClock.todayKey(ms)
                DailySalesPoint(key, dayFmt.format(Date(ms)), salesByDay[key] ?: 0L)
            }

            val completedIds = activeSales.mapTo(HashSet()) { it.id }
            val topProducts = t.saleItems
                .filter { !it.deleted && it.saleId in completedIds }
                .groupBy { it.productId }
                .map { (pid, list) ->
                    ProductSalesStat(
                        productId = pid,
                        name = list.first().productName,
                        qtyThousandths = list.sumOf { maxOf(0L, it.qtyThousandths - it.returnedQtyThousandths) },
                        revenuePaisa = list.sumOf { it.lineTotalPaisa }
                    )
                }
                .sortedByDescending { it.revenuePaisa }
                .take(5)

            DashboardSnapshot(
                todaySalesPaisa = todaySales.sumOf { maxOf(0L, it.totalPaisa - it.returnTotalPaisa) },
                todayBillsCount = todaySales.size,
                stockValuePaisa = stockValue,
                totalCustomerDuePaisa = t.customers.sumOf { it.duePaisa },
                totalSupplierDuePaisa = t.suppliers.sumOf { it.duePaisa },
                lowStockCount = lowStock,
                outOfStockCount = outOfStock,
                expiringSoonCount = expiring,
                cashInHandPaisa = cashInHand,
                sales7Days = sales7,
                sales30Days = sales30,
                topProducts = topProducts,
                pendingSyncCount = pending,
                conflictCount = conflicts
            )
        }
    }

    private data class Tuple5<A, B, C, D, E>(
        val products: A,
        val customers: B,
        val suppliers: C,
        val sales: D,
        val saleItems: E
    )

    private suspend fun enqueue(
        tableName: String,
        recordId: String,
        version: Int,
        updatedAt: String,
        createdAt: String
    ) {
        val partition = when (tableName) {
            SyncTables.SALES, SyncTables.STOCK_MOVEMENTS, SyncTables.PAYMENTS ->
                SyncClock.partitionMonth(createdAt)
            else -> ""
        }
        dao.upsertSyncQueue(SyncQueueEntity(tableName, recordId, version, updatedAt, partition))
    }

    suspend fun getOrCreateSettings(): SettingsEntity {
        return dao.getSettings() ?: defaultSettings(dirty = false).also {
            dao.upsertSettings(it)
        }
    }

    suspend fun updateSettings(transform: (SettingsEntity) -> SettingsEntity) {
        database.withTransaction {
            val current = dao.getSettings() ?: defaultSettings(dirty = false)
            val updatedAt = SyncClock.monotonicNowIso(current.updatedAt)
            val updated = transform(current).copy(
                id = "shop_settings",
                updatedAt = updatedAt,
                version = current.version + 1,
                dirty = true
            )
            dao.upsertSettings(updated)
            enqueue(SyncTables.SETTINGS, updated.id, updated.version, updated.updatedAt, updated.createdAt)
        }
        onLocalChange()
    }

    // --- Categories ---
    suspend fun saveCategory(name: String, colorHex: String = "#0F6A57", existingId: String? = null): String {
        val id = existingId ?: SyncClock.newId()
        database.withTransaction {
            val prev = dao.getCategoryById(id)
            val now = SyncClock.monotonicNowIso(prev?.updatedAt)
            val entity = CategoryEntity(
                id = id,
                name = name.trim(),
                colorHex = colorHex,
                createdAt = prev?.createdAt ?: now,
                updatedAt = now,
                version = (prev?.version ?: 0) + 1,
                deleted = false,
                dirty = true
            )
            dao.upsertCategory(entity)
            enqueue(SyncTables.CATEGORIES, entity.id, entity.version, entity.updatedAt, entity.createdAt)
        }
        onLocalChange()
        return id
    }

    // --- Products & Inventory ---
    suspend fun saveProduct(
        existingId: String? = null,
        name: String,
        sku: String,
        barcode: String,
        categoryId: String?,
        unit: String,
        purchasePricePaisa: Long,
        sellingPricePaisa: Long,
        openingQtyThousandths: Long = 0L,
        minStockThousandths: Long = 5_000L,
        supplierId: String?,
        imageUri: String?,
        expiryDate: String?
    ): Result<String> = runCatching {
        require(name.isNotBlank()) { "Product name is required" }
        require(purchasePricePaisa >= 0L) { "Purchase price cannot be negative" }
        require(sellingPricePaisa >= 0L) { "Selling price cannot be negative" }
        require(minStockThousandths >= 0L) { "Minimum stock cannot be negative" }
        require(openingQtyThousandths >= 0L) { "Opening quantity cannot be negative" }

        val id = existingId ?: SyncClock.newId()
        database.withTransaction {
            val prev = dao.getProductById(id)
            val now = SyncClock.monotonicNowIso(prev?.updatedAt)
            val product = ProductEntity(
                id = id,
                name = name.trim(),
                sku = sku.trim(),
                barcode = barcode.trim().ifEmpty { sku.trim() },
                categoryId = categoryId,
                unit = unit.trim().ifEmpty { "pcs" },
                purchasePricePaisa = purchasePricePaisa,
                sellingPricePaisa = sellingPricePaisa,
                minStockThousandths = minStockThousandths,
                supplierId = supplierId,
                imageUri = imageUri,
                expiryDate = expiryDate?.takeIf { it.isNotBlank() },
                createdAt = prev?.createdAt ?: now,
                updatedAt = now,
                version = (prev?.version ?: 0) + 1,
                deleted = false,
                dirty = true
            )
            dao.upsertProduct(product)
            enqueue(SyncTables.PRODUCTS, product.id, product.version, product.updatedAt, product.createdAt)

            if (prev == null && openingQtyThousandths > 0L) {
                val move = StockMovementEntity(
                    id = SyncClock.newId(),
                    productId = id,
                    type = StockMovementTypes.OPENING,
                    quantityDeltaThousandths = openingQtyThousandths,
                    unitCostPaisa = purchasePricePaisa,
                    refId = id,
                    reason = "Opening stock",
                    createdAt = now,
                    updatedAt = now,
                    version = 1,
                    deleted = false,
                    dirty = true
                )
                dao.upsertStockMovement(move)
                enqueue(SyncTables.STOCK_MOVEMENTS, move.id, move.version, move.updatedAt, move.createdAt)
            }
        }
        onLocalChange()
        id
    }

    suspend fun deleteProduct(id: String) {
        database.withTransaction {
            val prev = dao.getProductById(id) ?: return@withTransaction
            val now = SyncClock.monotonicNowIso(prev.updatedAt)
            val updated = prev.copy(deleted = true, updatedAt = now, version = prev.version + 1, dirty = true)
            dao.upsertProduct(updated)
            enqueue(SyncTables.PRODUCTS, updated.id, updated.version, updated.updatedAt, updated.createdAt)
        }
        onLocalChange()
    }

    suspend fun adjustStock(
        productId: String,
        type: String,
        deltaThousandths: Long,
        reason: String
    ): Result<Unit> = runCatching {
        require(deltaThousandths != 0L) { "Adjustment quantity cannot be zero" }
        val product = dao.getProductById(productId) ?: error("Product not found")
        database.withTransaction {
            val now = SyncClock.monotonicNowIso(null)
            val move = StockMovementEntity(
                id = SyncClock.newId(),
                productId = productId,
                type = type,
                quantityDeltaThousandths = deltaThousandths,
                unitCostPaisa = product.purchasePricePaisa,
                refId = null,
                reason = reason.trim().ifEmpty { type },
                createdAt = now,
                updatedAt = now,
                version = 1,
                deleted = false,
                dirty = true
            )
            dao.upsertStockMovement(move)
            enqueue(SyncTables.STOCK_MOVEMENTS, move.id, move.version, move.updatedAt, move.createdAt)
        }
        onLocalChange()
    }

    suspend fun importProductsCsv(rows: List<CsvImportPreviewRow>): Result<Int> = runCatching {
        val valid = rows.filter { it.error == null }
        require(valid.isNotEmpty()) { "No valid rows to import" }
        require(rows.none { it.error != null }) { "Fix all validation errors before importing" }
        database.withTransaction {
            for (row in valid) {
                val id = SyncClock.newId()
                val now = SyncClock.monotonicNowIso(null)
                val product = ProductEntity(
                    id = id,
                    name = row.name.trim(),
                    sku = row.sku.trim(),
                    barcode = row.barcode.trim().ifEmpty { row.sku.trim() },
                    categoryId = null,
                    unit = row.unit.trim().ifEmpty { "pcs" },
                    purchasePricePaisa = row.purchasePricePaisa,
                    sellingPricePaisa = row.sellingPricePaisa,
                    minStockThousandths = row.minStockThousandths,
                    createdAt = now,
                    updatedAt = now,
                    version = 1,
                    deleted = false,
                    dirty = true
                )
                dao.upsertProduct(product)
                enqueue(SyncTables.PRODUCTS, product.id, product.version, product.updatedAt, product.createdAt)
                if (row.openingQtyThousandths > 0L) {
                    val move = StockMovementEntity(
                        id = SyncClock.newId(),
                        productId = id,
                        type = StockMovementTypes.OPENING,
                        quantityDeltaThousandths = row.openingQtyThousandths,
                        unitCostPaisa = row.purchasePricePaisa,
                        refId = id,
                        reason = "CSV Import",
                        createdAt = now,
                        updatedAt = now,
                        version = 1,
                        deleted = false,
                        dirty = true
                    )
                    dao.upsertStockMovement(move)
                    enqueue(SyncTables.STOCK_MOVEMENTS, move.id, move.version, move.updatedAt, move.createdAt)
                }
            }
        }
        onLocalChange()
        valid.size
    }

    // --- Sales (POS) ---
    suspend fun completeSale(
        cartItems: List<CartItem>,
        customerId: String?,
        invoiceDiscountPaisa: Long,
        vatBps: Int,
        paymentMethod: String,
        paidAmountPaisa: Long,
        splitBreakdownJson: String = "",
        notes: String = "",
        holdOnly: Boolean = false,
        resumingSaleId: String? = null
    ): Result<SaleEntity> = runCatching {
        require(cartItems.isNotEmpty()) { "Cart is empty" }
        require(invoiceDiscountPaisa >= 0L) { "Discount cannot be negative" }
        require(paidAmountPaisa >= 0L) { "Paid amount cannot be negative" }

        lateinit var savedSale: SaleEntity
        database.withTransaction {
            val settings = dao.getSettings() ?: defaultSettings(dirty = false)

            // Validate stock unless holding or overselling is allowed
            if (!holdOnly && !settings.allowOverselling) {
                for (item in cartItems) {
                    val stock = dao.getProductStockThousandths(item.product.id)
                    require(stock >= item.qtyThousandths) {
                        "Insufficient stock for ${item.product.name}"
                    }
                }
            }

            val subtotal = cartItems.sumOf { it.lineTotalPaisa }
            val clampedDiscount = invoiceDiscountPaisa.coerceAtMost(subtotal)
            val taxable = subtotal - clampedDiscount
            val vat = MoneyMath.applyBasisPoints(taxable, vatBps)
            val total = taxable + vat
            val actualPaid = if (holdOnly || paymentMethod == PaymentMethods.DUE) 0L
            else paidAmountPaisa.coerceAtMost(total)

            val prevSale = resumingSaleId?.let { dao.getSaleById(it) }
            val saleId = prevSale?.id ?: SyncClock.newId()
            val now = SyncClock.monotonicNowIso(prevSale?.updatedAt)

            val invoiceNumber = if (prevSale != null && prevSale.invoiceNumber.isNotBlank() && !prevSale.invoiceNumber.startsWith("HOLD")) {
                prevSale.invoiceNumber
            } else if (holdOnly) {
                "HOLD-${System.currentTimeMillis() % 10000}"
            } else {
                val seq = settings.invoiceSequence
                val updatedSettings = settings.copy(
                    invoiceSequence = seq + 1L,
                    updatedAt = SyncClock.monotonicNowIso(settings.updatedAt),
                    version = settings.version + 1,
                    dirty = true
                )
                dao.upsertSettings(updatedSettings)
                enqueue(SyncTables.SETTINGS, updatedSettings.id, updatedSettings.version, updatedSettings.updatedAt, updatedSettings.createdAt)
                MoneyMath.formatInvoiceNumber(settings.invoicePrefix, seq)
            }

            // If resuming a held bill, soft-delete previous held items so replacements stay clean
            if (prevSale != null && prevSale.status == "HELD") {
                for (oldItem in dao.getSaleItemsBySaleId(prevSale.id)) {
                    dao.upsertSaleItem(oldItem.copy(deleted = true, updatedAt = now, version = oldItem.version + 1, dirty = true))
                }
            }

            val sale = SaleEntity(
                id = saleId,
                invoiceNumber = invoiceNumber,
                customerId = customerId,
                status = if (holdOnly) "HELD" else "COMPLETED",
                subtotalPaisa = subtotal,
                discountPaisa = clampedDiscount,
                discountBps = 0,
                vatBps = vatBps,
                vatPaisa = vat,
                totalPaisa = total,
                paidPaisa = actualPaid,
                returnTotalPaisa = 0L,
                returnExVatPaisa = 0L,
                paymentMethod = paymentMethod,
                splitBreakdownJson = splitBreakdownJson,
                notes = notes.trim(),
                createdAt = prevSale?.createdAt ?: now,
                updatedAt = now,
                version = (prevSale?.version ?: 0) + 1,
                deleted = false,
                dirty = true
            )
            dao.upsertSale(sale)
            enqueue(SyncTables.SALES, sale.id, sale.version, sale.updatedAt, sale.createdAt)

            for (ci in cartItems) {
                val si = SaleItemEntity(
                    id = SyncClock.newId(),
                    saleId = saleId,
                    productId = ci.product.id,
                    productName = ci.product.name,
                    unit = ci.product.unit,
                    unitCostPaisa = ci.product.purchasePricePaisa, // Frozen COGS
                    unitPricePaisa = ci.unitPricePaisa,
                    qtyThousandths = ci.qtyThousandths,
                    returnedQtyThousandths = 0L,
                    itemDiscountPaisa = ci.itemDiscountPaisa,
                    lineTotalPaisa = ci.lineTotalPaisa,
                    createdAt = now,
                    updatedAt = now,
                    version = 1,
                    deleted = false,
                    dirty = true
                )
                dao.upsertSaleItem(si)

                if (!holdOnly) {
                    val move = StockMovementEntity(
                        id = SyncClock.newId(),
                        productId = ci.product.id,
                        type = StockMovementTypes.SALE,
                        quantityDeltaThousandths = -ci.qtyThousandths,
                        unitCostPaisa = ci.product.purchasePricePaisa,
                        refId = saleId,
                        reason = "Sale $invoiceNumber",
                        createdAt = now,
                        updatedAt = now,
                        version = 1,
                        deleted = false,
                        dirty = true
                    )
                    dao.upsertStockMovement(move)
                    enqueue(SyncTables.STOCK_MOVEMENTS, move.id, move.version, move.updatedAt, move.createdAt)
                }
            }

            if (!holdOnly && actualPaid > 0L) {
                if (paymentMethod == PaymentMethods.SPLIT && splitBreakdownJson.isNotBlank()) {
                    val splitObj = runCatching { org.json.JSONObject(splitBreakdownJson) }.getOrNull()
                    val cashPart = (splitObj?.optString("cash")?.let { MoneyMath.parsePaisa(it) } ?: 0L).coerceAtLeast(0L)
                    val digitalPart = (splitObj?.optString("digital")?.let { MoneyMath.parsePaisa(it) } ?: 0L).coerceAtLeast(0L)
                    val sum = cashPart + digitalPart
                    if (sum > 0L) {
                        val appliedCash = cashPart.coerceAtMost(actualPaid)
                        val appliedDigital = (actualPaid - appliedCash).coerceAtMost(digitalPart)
                        if (appliedCash > 0L) {
                            val cashPay = PaymentEntity(
                                id = SyncClock.newId(),
                                partyType = "CUSTOMER",
                                partyId = customerId,
                                refId = saleId,
                                direction = "IN",
                                amountPaisa = appliedCash,
                                method = PaymentMethods.CASH,
                                notes = "Split cash for $invoiceNumber",
                                createdAt = now,
                                updatedAt = now,
                                version = 1,
                                deleted = false,
                                dirty = true
                            )
                            dao.upsertPayment(cashPay)
                            enqueue(SyncTables.PAYMENTS, cashPay.id, cashPay.version, cashPay.updatedAt, cashPay.createdAt)
                        }
                        if (appliedDigital > 0L) {
                            val digPay = PaymentEntity(
                                id = SyncClock.newId(),
                                partyType = "CUSTOMER",
                                partyId = customerId,
                                refId = saleId,
                                direction = "IN",
                                amountPaisa = appliedDigital,
                                method = PaymentMethods.BKASH,
                                notes = "Split digital for $invoiceNumber",
                                createdAt = now,
                                updatedAt = now,
                                version = 1,
                                deleted = false,
                                dirty = true
                            )
                            dao.upsertPayment(digPay)
                            enqueue(SyncTables.PAYMENTS, digPay.id, digPay.version, digPay.updatedAt, digPay.createdAt)
                        }
                    } else {
                        val fallbackPay = PaymentEntity(
                            id = SyncClock.newId(),
                            partyType = "CUSTOMER",
                            partyId = customerId,
                            refId = saleId,
                            direction = "IN",
                            amountPaisa = actualPaid,
                            method = PaymentMethods.CASH,
                            notes = "Payment for $invoiceNumber",
                            createdAt = now,
                            updatedAt = now,
                            version = 1,
                            deleted = false,
                            dirty = true
                        )
                        dao.upsertPayment(fallbackPay)
                        enqueue(SyncTables.PAYMENTS, fallbackPay.id, fallbackPay.version, fallbackPay.updatedAt, fallbackPay.createdAt)
                    }
                } else {
                    val effectiveMethod = if (paymentMethod == PaymentMethods.DUE || paymentMethod == PaymentMethods.SPLIT) {
                        PaymentMethods.CASH
                    } else paymentMethod
                    val pay = PaymentEntity(
                        id = SyncClock.newId(),
                        partyType = "CUSTOMER",
                        partyId = customerId,
                        refId = saleId,
                        direction = "IN",
                        amountPaisa = actualPaid,
                        method = effectiveMethod,
                        notes = "Payment for $invoiceNumber",
                        createdAt = now,
                        updatedAt = now,
                        version = 1,
                        deleted = false,
                        dirty = true
                    )
                    dao.upsertPayment(pay)
                    enqueue(SyncTables.PAYMENTS, pay.id, pay.version, pay.updatedAt, pay.createdAt)
                }
            }
            savedSale = sale
        }
        onLocalChange()
        savedSale
    }

    suspend fun voidSale(saleId: String, restock: Boolean = true): Result<Unit> = runCatching {
        database.withTransaction {
            val sale = dao.getSaleById(saleId) ?: error("Sale not found")
            require(sale.status != "VOIDED") { "Sale already voided" }
            val now = SyncClock.monotonicNowIso(sale.updatedAt)
            val updated = sale.copy(
                status = "VOIDED",
                updatedAt = now,
                version = sale.version + 1,
                dirty = true
            )
            dao.upsertSale(updated)
            enqueue(SyncTables.SALES, updated.id, updated.version, updated.updatedAt, updated.createdAt)

            if (sale.status == "COMPLETED" && restock) {
                for (item in dao.getSaleItemsBySaleId(saleId).filter { !it.deleted }) {
                    val remaining = item.qtyThousandths - item.returnedQtyThousandths
                    if (remaining > 0L) {
                        val move = StockMovementEntity(
                            id = SyncClock.newId(),
                            productId = item.productId,
                            type = StockMovementTypes.SALE_VOID,
                            quantityDeltaThousandths = remaining,
                            unitCostPaisa = item.unitCostPaisa,
                            refId = saleId,
                            reason = "Void ${sale.invoiceNumber}",
                            createdAt = now,
                            updatedAt = now,
                            version = 1,
                            deleted = false,
                            dirty = true
                        )
                        dao.upsertStockMovement(move)
                        enqueue(SyncTables.STOCK_MOVEMENTS, move.id, move.version, move.updatedAt, move.createdAt)
                    }
                }
            }

            if (sale.status == "COMPLETED" && sale.paidPaisa > 0L) {
                val alreadyRefunded = dao.getAllPayments()
                    .filter { !it.deleted && it.refId == saleId && it.direction == "OUT" }
                    .sumOf { it.amountPaisa }
                val remainingRefund = maxOf(0L, sale.paidPaisa - alreadyRefunded)
                if (remainingRefund > 0L) {
                    val refund = PaymentEntity(
                        id = SyncClock.newId(),
                        partyType = "CUSTOMER",
                        partyId = sale.customerId,
                        refId = saleId,
                        direction = "OUT",
                        amountPaisa = remainingRefund,
                        method = if (sale.paymentMethod == PaymentMethods.DUE || sale.paymentMethod == PaymentMethods.SPLIT) PaymentMethods.CASH else sale.paymentMethod,
                        notes = "Void refund ${sale.invoiceNumber}",
                        createdAt = now,
                        updatedAt = now,
                        version = 1,
                        deleted = false,
                        dirty = true
                    )
                    dao.upsertPayment(refund)
                    enqueue(SyncTables.PAYMENTS, refund.id, refund.version, refund.updatedAt, refund.createdAt)
                }
            }
        }
        onLocalChange()
    }

    suspend fun returnSaleItem(
        saleId: String,
        saleItemId: String,
        returnQtyThousandths: Long,
        restock: Boolean,
        refundMethod: String = PaymentMethods.CASH
    ): Result<Unit> = runCatching {
        require(returnQtyThousandths > 0L) { "Return quantity must be positive" }
        database.withTransaction {
            val sale = dao.getSaleById(saleId) ?: error("Sale not found")
            require(sale.status == "COMPLETED") { "Only completed sales can be returned" }
            val items = dao.getSaleItemsBySaleId(saleId)
            val item = items.firstOrNull { it.id == saleItemId } ?: error("Item not found")
            val maxReturnable = item.qtyThousandths - item.returnedQtyThousandths
            require(returnQtyThousandths <= maxReturnable) { "Cannot return more than sold" }

            val now = SyncClock.monotonicNowIso(sale.updatedAt)
            val refundExVat = MoneyMath.lineSubtotalPaisa(item.unitPricePaisa, returnQtyThousandths)
            val refundVat = MoneyMath.applyBasisPoints(refundExVat, sale.vatBps)
            val refundTotal = refundExVat + refundVat

            dao.upsertSaleItem(
                item.copy(
                    returnedQtyThousandths = item.returnedQtyThousandths + returnQtyThousandths,
                    updatedAt = now,
                    version = item.version + 1,
                    dirty = true
                )
            )
            val updatedSale = sale.copy(
                returnTotalPaisa = sale.returnTotalPaisa + refundTotal,
                returnExVatPaisa = sale.returnExVatPaisa + refundExVat,
                updatedAt = now,
                version = sale.version + 1,
                dirty = true
            )
            dao.upsertSale(updatedSale)
            enqueue(SyncTables.SALES, updatedSale.id, updatedSale.version, updatedSale.updatedAt, updatedSale.createdAt)

            if (restock) {
                val move = StockMovementEntity(
                    id = SyncClock.newId(),
                    productId = item.productId,
                    type = StockMovementTypes.SALE_RETURN,
                    quantityDeltaThousandths = returnQtyThousandths,
                    unitCostPaisa = item.unitCostPaisa,
                    refId = saleId,
                    reason = "Return ${sale.invoiceNumber}",
                    createdAt = now,
                    updatedAt = now,
                    version = 1,
                    deleted = false,
                    dirty = true
                )
                dao.upsertStockMovement(move)
                enqueue(SyncTables.STOCK_MOVEMENTS, move.id, move.version, move.updatedAt, move.createdAt)
            }

            if (refundMethod != PaymentMethods.DUE) {
                val refundPay = PaymentEntity(
                    id = SyncClock.newId(),
                    partyType = "CUSTOMER",
                    partyId = sale.customerId,
                    refId = saleId,
                    direction = "OUT",
                    amountPaisa = refundTotal,
                    method = refundMethod,
                    notes = "Refund ${sale.invoiceNumber}",
                    createdAt = now,
                    updatedAt = now,
                    version = 1,
                    deleted = false,
                    dirty = true
                )
                dao.upsertPayment(refundPay)
                enqueue(SyncTables.PAYMENTS, refundPay.id, refundPay.version, refundPay.updatedAt, refundPay.createdAt)
            }
        }
        onLocalChange()
    }

    // --- Customers & Dues ---
    suspend fun saveCustomer(
        existingId: String? = null,
        name: String,
        phone: String,
        address: String,
        openingBalancePaisa: Long,
        creditLimitPaisa: Long,
        notes: String
    ): Result<String> = runCatching {
        require(name.isNotBlank()) { "Customer name is required" }
        require(openingBalancePaisa >= 0L) { "Opening balance cannot be negative" }
        require(creditLimitPaisa >= 0L) { "Credit limit cannot be negative" }
        val id = existingId ?: SyncClock.newId()
        database.withTransaction {
            val prev = dao.getCustomerById(id)
            val now = SyncClock.monotonicNowIso(prev?.updatedAt)
            val entity = CustomerEntity(
                id = id,
                name = name.trim(),
                phone = phone.trim(),
                address = address.trim(),
                openingBalancePaisa = openingBalancePaisa,
                creditLimitPaisa = creditLimitPaisa,
                notes = notes.trim(),
                createdAt = prev?.createdAt ?: now,
                updatedAt = now,
                version = (prev?.version ?: 0) + 1,
                deleted = false,
                dirty = true
            )
            dao.upsertCustomer(entity)
            enqueue(SyncTables.CUSTOMERS, entity.id, entity.version, entity.updatedAt, entity.createdAt)
        }
        onLocalChange()
        id
    }

    suspend fun deleteCustomer(id: String) {
        database.withTransaction {
            val prev = dao.getCustomerById(id) ?: return@withTransaction
            val now = SyncClock.monotonicNowIso(prev.updatedAt)
            val updated = prev.copy(deleted = true, updatedAt = now, version = prev.version + 1, dirty = true)
            dao.upsertCustomer(updated)
            enqueue(SyncTables.CUSTOMERS, updated.id, updated.version, updated.updatedAt, updated.createdAt)
        }
        onLocalChange()
    }

    suspend fun recordCustomerPayment(
        customerId: String,
        amountPaisa: Long,
        method: String,
        notes: String
    ): Result<Unit> = runCatching {
        require(amountPaisa > 0L) { "Amount must be positive" }
        database.withTransaction {
            val now = SyncClock.monotonicNowIso(null)
            val pay = PaymentEntity(
                id = SyncClock.newId(),
                partyType = "CUSTOMER",
                partyId = customerId,
                refId = null,
                direction = "IN",
                amountPaisa = amountPaisa,
                method = method,
                notes = notes.trim().ifEmpty { "Due collection" },
                createdAt = now,
                updatedAt = now,
                version = 1,
                deleted = false,
                dirty = true
            )
            dao.upsertPayment(pay)
            enqueue(SyncTables.PAYMENTS, pay.id, pay.version, pay.updatedAt, pay.createdAt)
        }
        onLocalChange()
    }

    // --- Suppliers & Purchases ---
    suspend fun saveSupplier(
        existingId: String? = null,
        name: String,
        phone: String,
        address: String,
        openingBalancePaisa: Long,
        notes: String
    ): Result<String> = runCatching {
        require(name.isNotBlank()) { "Supplier name is required" }
        require(openingBalancePaisa >= 0L) { "Opening balance cannot be negative" }
        val id = existingId ?: SyncClock.newId()
        database.withTransaction {
            val prev = dao.getSupplierById(id)
            val now = SyncClock.monotonicNowIso(prev?.updatedAt)
            val entity = SupplierEntity(
                id = id,
                name = name.trim(),
                phone = phone.trim(),
                address = address.trim(),
                openingBalancePaisa = openingBalancePaisa,
                notes = notes.trim(),
                createdAt = prev?.createdAt ?: now,
                updatedAt = now,
                version = (prev?.version ?: 0) + 1,
                deleted = false,
                dirty = true
            )
            dao.upsertSupplier(entity)
            enqueue(SyncTables.SUPPLIERS, entity.id, entity.version, entity.updatedAt, entity.createdAt)
        }
        onLocalChange()
        id
    }

    suspend fun recordSupplierPayment(
        supplierId: String,
        amountPaisa: Long,
        method: String,
        notes: String
    ): Result<Unit> = runCatching {
        require(amountPaisa > 0L) { "Amount must be positive" }
        database.withTransaction {
            val now = SyncClock.monotonicNowIso(null)
            val pay = PaymentEntity(
                id = SyncClock.newId(),
                partyType = "SUPPLIER",
                partyId = supplierId,
                refId = null,
                direction = "OUT",
                amountPaisa = amountPaisa,
                method = method,
                notes = notes.trim().ifEmpty { "Supplier payment" },
                createdAt = now,
                updatedAt = now,
                version = 1,
                deleted = false,
                dirty = true
            )
            dao.upsertPayment(pay)
            enqueue(SyncTables.PAYMENTS, pay.id, pay.version, pay.updatedAt, pay.createdAt)
        }
        onLocalChange()
    }

    suspend fun createPurchase(
        supplierId: String?,
        productId: String,
        qtyThousandths: Long,
        unitCostPaisa: Long,
        taxPaisa: Long,
        shippingPaisa: Long,
        paidPaisa: Long,
        dueDate: String?,
        method: String,
        notes: String
    ): Result<String> = runCatching {
        require(qtyThousandths > 0L) { "Quantity must be positive" }
        require(unitCostPaisa >= 0L) { "Cost cannot be negative" }
        require(taxPaisa >= 0L && shippingPaisa >= 0L && paidPaisa >= 0L) { "Amounts cannot be negative" }

        val purchaseId = SyncClock.newId()
        database.withTransaction {
            val product = dao.getProductById(productId) ?: error("Product not found")
            val now = SyncClock.monotonicNowIso(null)
            val subtotal = MoneyMath.lineSubtotalPaisa(unitCostPaisa, qtyThousandths)
            val total = subtotal + taxPaisa + shippingPaisa
            val ref = "PO-${System.currentTimeMillis() % 100000}"

            val purchase = PurchaseEntity(
                id = purchaseId,
                referenceNumber = ref,
                supplierId = supplierId,
                status = "COMPLETED",
                subtotalPaisa = subtotal,
                taxPaisa = taxPaisa,
                shippingPaisa = shippingPaisa,
                totalPaisa = total,
                paidPaisa = paidPaisa.coerceAtMost(total),
                returnTotalPaisa = 0L,
                dueDate = dueDate?.takeIf { it.isNotBlank() },
                notes = notes.trim(),
                createdAt = now,
                updatedAt = now,
                version = 1,
                deleted = false,
                dirty = true
            )
            dao.upsertPurchase(purchase)
            enqueue(SyncTables.PURCHASES, purchase.id, purchase.version, purchase.updatedAt, purchase.createdAt)

            dao.upsertPurchaseItem(
                PurchaseItemEntity(
                    id = SyncClock.newId(),
                    purchaseId = purchaseId,
                    productId = productId,
                    productName = product.name,
                    unitCostPaisa = unitCostPaisa,
                    qtyThousandths = qtyThousandths,
                    returnedQtyThousandths = 0L,
                    lineTotalPaisa = subtotal,
                    createdAt = now,
                    updatedAt = now,
                    version = 1,
                    deleted = false,
                    dirty = true
                )
            )

            // Increase stock
            val move = StockMovementEntity(
                id = SyncClock.newId(),
                productId = productId,
                type = StockMovementTypes.PURCHASE,
                quantityDeltaThousandths = qtyThousandths,
                unitCostPaisa = unitCostPaisa,
                refId = purchaseId,
                reason = "Purchase $ref",
                createdAt = now,
                updatedAt = now,
                version = 1,
                deleted = false,
                dirty = true
            )
            dao.upsertStockMovement(move)
            enqueue(SyncTables.STOCK_MOVEMENTS, move.id, move.version, move.updatedAt, move.createdAt)

            if (paidPaisa > 0L) {
                val pay = PaymentEntity(
                    id = SyncClock.newId(),
                    partyType = "SUPPLIER",
                    partyId = supplierId,
                    refId = purchaseId,
                    direction = "OUT",
                    amountPaisa = paidPaisa.coerceAtMost(total),
                    method = method,
                    notes = "Payment for $ref",
                    createdAt = now,
                    updatedAt = now,
                    version = 1,
                    deleted = false,
                    dirty = true
                )
                dao.upsertPayment(pay)
                enqueue(SyncTables.PAYMENTS, pay.id, pay.version, pay.updatedAt, pay.createdAt)
            }
        }
        onLocalChange()
        purchaseId
    }

    suspend fun returnPurchaseItem(
        purchaseId: String,
        purchaseItemId: String,
        returnQtyThousandths: Long
    ): Result<Unit> = runCatching {
        require(returnQtyThousandths > 0L) { "Return quantity must be positive" }
        database.withTransaction {
            val purchase = dao.getPurchaseById(purchaseId) ?: error("Purchase not found")
            val item = dao.getPurchaseItemsByPurchaseId(purchaseId).firstOrNull { it.id == purchaseItemId }
                ?: error("Purchase item not found")
            val maxRet = item.qtyThousandths - item.returnedQtyThousandths
            require(returnQtyThousandths <= maxRet) { "Cannot return more than purchased" }
            val now = SyncClock.monotonicNowIso(purchase.updatedAt)
            val returnAmount = MoneyMath.lineSubtotalPaisa(item.unitCostPaisa, returnQtyThousandths)

            dao.upsertPurchaseItem(
                item.copy(
                    returnedQtyThousandths = item.returnedQtyThousandths + returnQtyThousandths,
                    updatedAt = now,
                    version = item.version + 1,
                    dirty = true
                )
            )
            val updated = purchase.copy(
                returnTotalPaisa = purchase.returnTotalPaisa + returnAmount,
                updatedAt = now,
                version = purchase.version + 1,
                dirty = true
            )
            dao.upsertPurchase(updated)
            enqueue(SyncTables.PURCHASES, updated.id, updated.version, updated.updatedAt, updated.createdAt)

            val move = StockMovementEntity(
                id = SyncClock.newId(),
                productId = item.productId,
                type = StockMovementTypes.PURCHASE_RETURN,
                quantityDeltaThousandths = -returnQtyThousandths,
                unitCostPaisa = item.unitCostPaisa,
                refId = purchaseId,
                reason = "Purchase return ${purchase.referenceNumber}",
                createdAt = now,
                updatedAt = now,
                version = 1,
                deleted = false,
                dirty = true
            )
            dao.upsertStockMovement(move)
            enqueue(SyncTables.STOCK_MOVEMENTS, move.id, move.version, move.updatedAt, move.createdAt)
        }
        onLocalChange()
    }

    // --- Expenses ---
    suspend fun saveExpense(
        category: String,
        title: String,
        amountPaisa: Long,
        expenseDate: String,
        method: String,
        recurring: String,
        receiptImageUri: String?,
        notes: String
    ): Result<String> = runCatching {
        require(title.isNotBlank()) { "Expense title is required" }
        require(amountPaisa > 0L) { "Amount must be positive" }
        val id = SyncClock.newId()
        database.withTransaction {
            val now = SyncClock.monotonicNowIso(null)
            val entity = ExpenseEntity(
                id = id,
                category = category,
                title = title.trim(),
                amountPaisa = amountPaisa,
                expenseDate = expenseDate.ifBlank { SyncClock.todayKey() },
                method = method,
                receiptImageUri = receiptImageUri,
                recurring = recurring,
                recurringSourceId = null,
                notes = notes.trim(),
                createdAt = now,
                updatedAt = now,
                version = 1,
                deleted = false,
                dirty = true
            )
            dao.upsertExpense(entity)
            enqueue(SyncTables.EXPENSES, entity.id, entity.version, entity.updatedAt, entity.createdAt)
        }
        onLocalChange()
        id
    }

    suspend fun deleteExpense(id: String) {
        database.withTransaction {
            val prev = dao.getExpenseById(id) ?: return@withTransaction
            val now = SyncClock.monotonicNowIso(prev.updatedAt)
            val updated = prev.copy(deleted = true, updatedAt = now, version = prev.version + 1, dirty = true)
            dao.upsertExpense(updated)
            enqueue(SyncTables.EXPENSES, updated.id, updated.version, updated.updatedAt, updated.createdAt)
        }
        onLocalChange()
    }

    /**
     * Generates recurring WEEKLY or MONTHLY expenses up to today without duplicates.
     */
    suspend fun generateDueRecurringExpenses() {
        val all = dao.getAllExpenses().filter { !it.deleted }
        val templates = all.filter { it.recurring == "WEEKLY" || it.recurring == "MONTHLY" }
        if (templates.isEmpty()) return
        val today = SyncClock.todayKey()
        val df = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        var createdAny = false
        database.withTransaction {
            for (tpl in templates) {
                val baseDate = runCatching { df.parse(tpl.expenseDate) }.getOrNull() ?: continue
                val cal = Calendar.getInstance().apply { time = baseDate }
                while (true) {
                    if (tpl.recurring == "WEEKLY") cal.add(Calendar.DAY_OF_YEAR, 7)
                    else cal.add(Calendar.MONTH, 1)
                    val nextDate = df.format(cal.time)
                    if (nextDate > today) break
                    val alreadyExists = all.any {
                        it.recurringSourceId == tpl.id && it.expenseDate == nextDate
                    }
                    if (!alreadyExists) {
                        val now = SyncClock.monotonicNowIso(null)
                        val generated = tpl.copy(
                            id = SyncClock.newId(),
                            expenseDate = nextDate,
                            recurring = "NONE",
                            recurringSourceId = tpl.id,
                            createdAt = now,
                            updatedAt = now,
                            version = 1,
                            dirty = true
                        )
                        dao.upsertExpense(generated)
                        enqueue(SyncTables.EXPENSES, generated.id, generated.version, generated.updatedAt, generated.createdAt)
                        createdAny = true
                    }
                }
            }
        }
        if (createdAny) onLocalChange()
    }

    // --- App Meta (local only) ---
    suspend fun getMeta(key: String): String? = dao.getMeta(key)
    fun observeMeta(key: String): Flow<String?> = dao.observeMeta(key)
    suspend fun setMeta(key: String, value: String) = dao.setMeta(AppMetaEntity(key, value))
    suspend fun deleteMeta(key: String) = dao.deleteMeta(key)

    companion object {
        fun defaultSettings(dirty: Boolean = false): SettingsEntity {
            val now = SyncClock.nowIso()
            return SettingsEntity(
                id = "shop_settings",
                shopName = "ShopStock Mart",
                shopAddress = "Station Road, Dhaka",
                shopPhone = "",
                currencySymbol = "৳",
                dateFormat = "dd MMM yyyy",
                language = "en",
                themeMode = "SYSTEM",
                invoicePrefix = "INV",
                invoiceSequence = 1001L,
                receiptWidthMm = 58,
                allowOverselling = false,
                backupRetentionDays = 30,
                onboardingCompleted = false,
                createdAt = now,
                updatedAt = now,
                version = 1,
                deleted = false,
                dirty = dirty
            )
        }
    }
}
