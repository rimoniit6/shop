package com.example.data

data class ProductWithStock(
    val product: ProductEntity,
    val categoryName: String,
    val supplierName: String?,
    val stockThousandths: Long
) {
    val isOutOfStock: Boolean get() = stockThousandths <= 0L
    val isLowStock: Boolean get() = stockThousandths > 0L && stockThousandths <= product.minStockThousandths
    val stockValuePaisa: Long
        get() = if (stockThousandths <= 0L) 0L
        else (product.purchasePricePaisa * stockThousandths + 500L) / 1000L
}

data class CustomerWithDue(
    val customer: CustomerEntity,
    val totalSalesPaisa: Long,
    val totalReturnsPaisa: Long,
    val totalPaidPaisa: Long,
    val duePaisa: Long,
    val oldestUnpaidIso: String?
) {
    val isOverCreditLimit: Boolean
        get() = customer.creditLimitPaisa > 0L && duePaisa > customer.creditLimitPaisa
}

data class SupplierWithDue(
    val supplier: SupplierEntity,
    val totalPurchasesPaisa: Long,
    val totalReturnsPaisa: Long,
    val totalPaidPaisa: Long,
    val duePaisa: Long
)

data class SaleWithItems(
    val sale: SaleEntity,
    val items: List<SaleItemEntity>,
    val customerName: String?
) {
    val duePaisa: Long
        get() = maxOf(0L, sale.totalPaisa - sale.returnTotalPaisa - sale.paidPaisa)
}

data class PurchaseWithItems(
    val purchase: PurchaseEntity,
    val items: List<PurchaseItemEntity>,
    val supplierName: String?
) {
    val duePaisa: Long
        get() = maxOf(0L, purchase.totalPaisa - purchase.returnTotalPaisa - purchase.paidPaisa)
}

data class CartItem(
    val product: ProductEntity,
    val qtyThousandths: Long,
    val unitPricePaisa: Long,
    val itemDiscountPaisa: Long = 0L,
    val availableStockThousandths: Long = Long.MAX_VALUE
) {
    val grossPaisa: Long
        get() = (unitPricePaisa * qtyThousandths + 500L) / 1000L
    val lineTotalPaisa: Long
        get() = maxOf(0L, grossPaisa - itemDiscountPaisa)
}

data class DailySalesPoint(
    val dayKey: String,
    val label: String,
    val salesPaisa: Long
)

data class ProductSalesStat(
    val productId: String,
    val name: String,
    val qtyThousandths: Long,
    val revenuePaisa: Long
)

data class ProfitAndLossReport(
    val salesExVatPaisa: Long,
    val vatCollectedPaisa: Long,
    val returnsExVatPaisa: Long,
    val cogsPaisa: Long,
    val expensesPaisa: Long,
    val netProfitPaisa: Long
)

data class DueAgingSummary(
    val days0To30: Long,
    val days31To60: Long,
    val days61To90: Long,
    val days90Plus: Long
) {
    val total: Long get() = days0To30 + days31To60 + days61To90 + days90Plus
}

data class LedgerEntry(
    val id: String,
    val dateIso: String,
    val title: String,
    val subtitle: String,
    val debitPaisa: Long,  // Increases due
    val creditPaisa: Long  // Decreases due
)

data class CsvImportPreviewRow(
    val rowNumber: Int,
    val name: String,
    val sku: String,
    val barcode: String,
    val unit: String,
    val purchasePricePaisa: Long,
    val sellingPricePaisa: Long,
    val openingQtyThousandths: Long,
    val minStockThousandths: Long,
    val error: String? = null
)

data class DashboardSnapshot(
    val todaySalesPaisa: Long = 0L,
    val todayBillsCount: Int = 0,
    val stockValuePaisa: Long = 0L,
    val totalCustomerDuePaisa: Long = 0L,
    val totalSupplierDuePaisa: Long = 0L,
    val lowStockCount: Int = 0,
    val outOfStockCount: Int = 0,
    val expiringSoonCount: Int = 0,
    val cashInHandPaisa: Long = 0L,
    val sales7Days: List<DailySalesPoint> = emptyList(),
    val sales30Days: List<DailySalesPoint> = emptyList(),
    val topProducts: List<ProductSalesStat> = emptyList(),
    val pendingSyncCount: Int = 0,
    val conflictCount: Int = 0
)

enum class SyncStatusKind {
    SYNCED,
    SYNCING,
    OFFLINE,
    ERROR
}

data class SyncStatusState(
    val kind: SyncStatusKind = SyncStatusKind.OFFLINE,
    val pendingCount: Int = 0,
    val lastSyncedAtIso: String? = null,
    val errorMessage: String? = null,
    val connectedEmail: String? = null,
    val driveMode: String = "LOCAL_STAGING" // LOCAL_STAGING or GOOGLE_DRIVE
)
