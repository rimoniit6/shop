package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object PaymentMethods {
    const val CASH = "CASH"
    const val CARD = "CARD"
    const val BKASH = "BKASH"
    const val NAGAD = "NAGAD"
    const val DUE = "DUE"
    const val SPLIT = "SPLIT"

    val ALL = listOf(CASH, CARD, BKASH, NAGAD, DUE, SPLIT)
}

object StockMovementTypes {
    const val OPENING = "OPENING"
    const val SALE = "SALE"
    const val SALE_RETURN = "SALE_RETURN"
    const val SALE_VOID = "SALE_VOID"
    const val PURCHASE = "PURCHASE"
    const val PURCHASE_RETURN = "PURCHASE_RETURN"
    const val ADJUST_DAMAGE = "ADJUST_DAMAGE"
    const val ADJUST_LOSS = "ADJUST_LOSS"
    const val ADJUST_CORRECTION = "ADJUST_CORRECTION"
}

object SyncTables {
    const val PRODUCTS = "products"
    const val STOCK_MOVEMENTS = "stock_movements"
    const val SALES = "sales"
    const val PURCHASES = "purchases"
    const val PAYMENTS = "payments"
    const val CUSTOMERS = "customers"
    const val SUPPLIERS = "suppliers"
    const val EXPENSES = "expenses"
    const val CATEGORIES = "categories"
    const val SETTINGS = "settings"
}

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val colorHex: String = "#0F6A57",
    val createdAt: String,
    val updatedAt: String,
    val version: Int = 1,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

@Entity(
    tableName = "products",
    indices = [Index("sku"), Index("barcode"), Index("categoryId")]
)
data class ProductEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sku: String = "",
    val barcode: String = "",
    val categoryId: String? = null,
    val unit: String = "pcs",
    val purchasePricePaisa: Long = 0L,
    val sellingPricePaisa: Long = 0L,
    val minStockThousandths: Long = 5_000L,
    val supplierId: String? = null,
    val imageUri: String? = null,
    val expiryDate: String? = null,
    val createdAt: String,
    val updatedAt: String,
    val version: Int = 1,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

@Entity(
    tableName = "stock_movements",
    indices = [Index("productId"), Index("createdAt")]
)
data class StockMovementEntity(
    @PrimaryKey val id: String,
    val productId: String,
    val type: String,
    val quantityDeltaThousandths: Long,
    val unitCostPaisa: Long = 0L,
    val refId: String? = null,
    val reason: String = "",
    val createdAt: String,
    val updatedAt: String,
    val version: Int = 1,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

@Entity(tableName = "customers")
data class CustomerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val phone: String = "",
    val address: String = "",
    val openingBalancePaisa: Long = 0L,
    val creditLimitPaisa: Long = 0L,
    val notes: String = "",
    val createdAt: String,
    val updatedAt: String,
    val version: Int = 1,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

@Entity(tableName = "suppliers")
data class SupplierEntity(
    @PrimaryKey val id: String,
    val name: String,
    val phone: String = "",
    val address: String = "",
    val openingBalancePaisa: Long = 0L,
    val notes: String = "",
    val createdAt: String,
    val updatedAt: String,
    val version: Int = 1,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

@Entity(
    tableName = "sales",
    indices = [Index("invoiceNumber"), Index("customerId"), Index("createdAt"), Index("status")]
)
data class SaleEntity(
    @PrimaryKey val id: String,
    val invoiceNumber: String,
    val customerId: String? = null,
    val status: String = "COMPLETED", // COMPLETED, HELD, VOIDED
    val subtotalPaisa: Long = 0L,
    val discountPaisa: Long = 0L,
    val discountBps: Int = 0,
    val vatBps: Int = 0,
    val vatPaisa: Long = 0L,
    val totalPaisa: Long = 0L,
    val paidPaisa: Long = 0L,
    val returnTotalPaisa: Long = 0L,
    val returnExVatPaisa: Long = 0L,
    val paymentMethod: String = PaymentMethods.CASH,
    val splitBreakdownJson: String = "",
    val notes: String = "",
    val createdAt: String,
    val updatedAt: String,
    val version: Int = 1,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

@Entity(
    tableName = "sale_items",
    indices = [Index("saleId"), Index("productId")]
)
data class SaleItemEntity(
    @PrimaryKey val id: String,
    val saleId: String,
    val productId: String,
    val productName: String,       // Frozen at sale time
    val unit: String = "pcs",      // Frozen at sale time
    val unitCostPaisa: Long,       // Frozen at sale time for exact COGS
    val unitPricePaisa: Long,
    val qtyThousandths: Long,
    val returnedQtyThousandths: Long = 0L,
    val itemDiscountPaisa: Long = 0L,
    val lineTotalPaisa: Long,
    val createdAt: String,
    val updatedAt: String,
    val version: Int = 1,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

@Entity(
    tableName = "purchases",
    indices = [Index("supplierId"), Index("createdAt")]
)
data class PurchaseEntity(
    @PrimaryKey val id: String,
    val referenceNumber: String,
    val supplierId: String? = null,
    val status: String = "COMPLETED", // COMPLETED, VOIDED
    val subtotalPaisa: Long = 0L,
    val taxPaisa: Long = 0L,
    val shippingPaisa: Long = 0L,
    val totalPaisa: Long = 0L,
    val paidPaisa: Long = 0L,
    val returnTotalPaisa: Long = 0L,
    val dueDate: String? = null,
    val notes: String = "",
    val createdAt: String,
    val updatedAt: String,
    val version: Int = 1,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

@Entity(
    tableName = "purchase_items",
    indices = [Index("purchaseId"), Index("productId")]
)
data class PurchaseItemEntity(
    @PrimaryKey val id: String,
    val purchaseId: String,
    val productId: String,
    val productName: String,
    val unitCostPaisa: Long,
    val qtyThousandths: Long,
    val returnedQtyThousandths: Long = 0L,
    val lineTotalPaisa: Long,
    val createdAt: String,
    val updatedAt: String,
    val version: Int = 1,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

@Entity(
    tableName = "payments",
    indices = [Index("partyId"), Index("refId"), Index("createdAt")]
)
data class PaymentEntity(
    @PrimaryKey val id: String,
    val partyType: String, // CUSTOMER, SUPPLIER
    val partyId: String? = null,
    val refId: String? = null, // saleId or purchaseId
    val direction: String, // IN (received from customer), OUT (paid to supplier or refund)
    val amountPaisa: Long,
    val method: String = PaymentMethods.CASH,
    val notes: String = "",
    val createdAt: String,
    val updatedAt: String,
    val version: Int = 1,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

@Entity(
    tableName = "expenses",
    indices = [Index("category"), Index("expenseDate")]
)
data class ExpenseEntity(
    @PrimaryKey val id: String,
    val category: String, // RENT, SALARY, UTILITY, TRANSPORT, MISC
    val title: String,
    val amountPaisa: Long,
    val expenseDate: String, // YYYY-MM-DD
    val method: String = PaymentMethods.CASH,
    val receiptImageUri: String? = null,
    val recurring: String = "NONE", // NONE, WEEKLY, MONTHLY
    val recurringSourceId: String? = null,
    val notes: String = "",
    val createdAt: String,
    val updatedAt: String,
    val version: Int = 1,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

@Entity(tableName = "settings")
data class SettingsEntity(
    @PrimaryKey val id: String = "shop_settings",
    val shopName: String = "My Shop",
    val shopAddress: String = "",
    val shopPhone: String = "",
    val shopLogoUri: String? = null,
    val vatNumber: String = "",
    val defaultVatBps: Int = 0,
    val invoiceFooter: String = "Thank you for your business!",
    val currencySymbol: String = "৳",
    val dateFormat: String = "dd MMM yyyy",
    val language: String = "en", // en, bn
    val themeMode: String = "SYSTEM", // LIGHT, DARK, SYSTEM
    val invoicePrefix: String = "INV",
    val invoiceSequence: Long = 1001L,
    val receiptWidthMm: Int = 58, // 58 or 80
    val allowOverselling: Boolean = false,
    val backupRetentionDays: Int = 30,
    val onboardingCompleted: Boolean = false,
    val createdAt: String,
    val updatedAt: String,
    val version: Int = 1,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

@Entity(
    tableName = "sync_queue",
    primaryKeys = ["tableName", "recordId"]
)
data class SyncQueueEntity(
    val tableName: String,
    val recordId: String,
    val recordVersion: Int,
    val updatedAt: String,
    val partitionKey: String = "" // e.g., YYYY-MM for monthly partitioned tables
)

@Entity(tableName = "file_queue")
data class FileQueueEntity(
    @PrimaryKey val id: String,
    val localPath: String,
    val remoteName: String,
    val mimeType: String,
    val uploaded: Boolean = false,
    val attempts: Int = 0,
    val lastError: String? = null,
    val createdAt: String
)

@Entity(tableName = "drive_files")
data class DriveFileEntity(
    @PrimaryKey val remoteName: String,
    val driveFileId: String,
    val checksum: String = "",
    val lastModifiedUtc: String = "",
    val schemaVersion: Int = 1
)

@Entity(tableName = "conflicts")
data class ConflictEntity(
    @PrimaryKey val id: String,
    val tableName: String,
    val recordId: String,
    val localSummary: String,
    val remoteSummary: String,
    val localJson: String,
    val remoteJson: String,
    val resolved: Boolean = false,
    val resolution: String = "", // KEPT_LOCAL, KEPT_REMOTE
    val createdAt: String
)

@Entity(tableName = "app_meta")
data class AppMetaEntity(
    @PrimaryKey val key: String,
    val value: String
)
