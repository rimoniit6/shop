package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ShopDao {
    // Categories
    @Query("SELECT * FROM categories WHERE deleted = 0 ORDER BY name ASC")
    fun observeCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories")
    suspend fun getAllCategories(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun getCategoryById(id: String): CategoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCategory(item: CategoryEntity)

    @Query("UPDATE categories SET dirty = 0 WHERE id = :id AND version = :version")
    suspend fun clearCategoryDirty(id: String, version: Int)

    // Products
    @Query("SELECT * FROM products WHERE deleted = 0 ORDER BY name ASC")
    fun observeProducts(): Flow<List<ProductEntity>>

    @Query("SELECT * FROM products")
    suspend fun getAllProducts(): List<ProductEntity>

    @Query("SELECT * FROM products WHERE id = :id")
    suspend fun getProductById(id: String): ProductEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProduct(item: ProductEntity)

    @Query("UPDATE products SET dirty = 0 WHERE id = :id AND version = :version")
    suspend fun clearProductDirty(id: String, version: Int)

    // Stock movements
    @Query("SELECT * FROM stock_movements WHERE deleted = 0 ORDER BY createdAt DESC")
    fun observeStockMovements(): Flow<List<StockMovementEntity>>

    @Query("SELECT * FROM stock_movements WHERE productId = :productId AND deleted = 0 ORDER BY createdAt DESC")
    fun observeMovementsForProduct(productId: String): Flow<List<StockMovementEntity>>

    @Query("SELECT * FROM stock_movements")
    suspend fun getAllStockMovements(): List<StockMovementEntity>

    @Query("SELECT * FROM stock_movements WHERE id = :id")
    suspend fun getStockMovementById(id: String): StockMovementEntity?

    @Query("SELECT COALESCE(SUM(quantityDeltaThousandths), 0) FROM stock_movements WHERE productId = :productId AND deleted = 0")
    suspend fun getProductStockThousandths(productId: String): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStockMovement(item: StockMovementEntity)

    @Query("UPDATE stock_movements SET dirty = 0 WHERE id = :id AND version = :version")
    suspend fun clearStockMovementDirty(id: String, version: Int)

    // Customers
    @Query("SELECT * FROM customers WHERE deleted = 0 ORDER BY name ASC")
    fun observeCustomers(): Flow<List<CustomerEntity>>

    @Query("SELECT * FROM customers")
    suspend fun getAllCustomers(): List<CustomerEntity>

    @Query("SELECT * FROM customers WHERE id = :id")
    suspend fun getCustomerById(id: String): CustomerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCustomer(item: CustomerEntity)

    @Query("UPDATE customers SET dirty = 0 WHERE id = :id AND version = :version")
    suspend fun clearCustomerDirty(id: String, version: Int)

    // Suppliers
    @Query("SELECT * FROM suppliers WHERE deleted = 0 ORDER BY name ASC")
    fun observeSuppliers(): Flow<List<SupplierEntity>>

    @Query("SELECT * FROM suppliers")
    suspend fun getAllSuppliers(): List<SupplierEntity>

    @Query("SELECT * FROM suppliers WHERE id = :id")
    suspend fun getSupplierById(id: String): SupplierEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSupplier(item: SupplierEntity)

    @Query("UPDATE suppliers SET dirty = 0 WHERE id = :id AND version = :version")
    suspend fun clearSupplierDirty(id: String, version: Int)

    // Sales & items
    @Query("SELECT * FROM sales WHERE deleted = 0 ORDER BY createdAt DESC")
    fun observeSales(): Flow<List<SaleEntity>>

    @Query("SELECT * FROM sale_items WHERE deleted = 0 ORDER BY createdAt ASC")
    fun observeSaleItems(): Flow<List<SaleItemEntity>>

    @Query("SELECT * FROM sales")
    suspend fun getAllSales(): List<SaleEntity>

    @Query("SELECT * FROM sales WHERE id = :id")
    suspend fun getSaleById(id: String): SaleEntity?

    @Query("SELECT * FROM sale_items WHERE saleId = :saleId")
    suspend fun getSaleItemsBySaleId(saleId: String): List<SaleItemEntity>

    @Query("SELECT * FROM sale_items")
    suspend fun getAllSaleItems(): List<SaleItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSale(item: SaleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSaleItem(item: SaleItemEntity)

    @Query("UPDATE sales SET dirty = 0 WHERE id = :id AND version = :version")
    suspend fun clearSaleDirty(id: String, version: Int)

    // Purchases & items
    @Query("SELECT * FROM purchases WHERE deleted = 0 ORDER BY createdAt DESC")
    fun observePurchases(): Flow<List<PurchaseEntity>>

    @Query("SELECT * FROM purchase_items WHERE deleted = 0 ORDER BY createdAt ASC")
    fun observePurchaseItems(): Flow<List<PurchaseItemEntity>>

    @Query("SELECT * FROM purchases")
    suspend fun getAllPurchases(): List<PurchaseEntity>

    @Query("SELECT * FROM purchases WHERE id = :id")
    suspend fun getPurchaseById(id: String): PurchaseEntity?

    @Query("SELECT * FROM purchase_items WHERE purchaseId = :purchaseId")
    suspend fun getPurchaseItemsByPurchaseId(purchaseId: String): List<PurchaseItemEntity>

    @Query("SELECT * FROM purchase_items")
    suspend fun getAllPurchaseItems(): List<PurchaseItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPurchase(item: PurchaseEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPurchaseItem(item: PurchaseItemEntity)

    @Query("UPDATE purchases SET dirty = 0 WHERE id = :id AND version = :version")
    suspend fun clearPurchaseDirty(id: String, version: Int)

    // Payments
    @Query("SELECT * FROM payments WHERE deleted = 0 ORDER BY createdAt DESC")
    fun observePayments(): Flow<List<PaymentEntity>>

    @Query("SELECT * FROM payments")
    suspend fun getAllPayments(): List<PaymentEntity>

    @Query("SELECT * FROM payments WHERE id = :id")
    suspend fun getPaymentById(id: String): PaymentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPayment(item: PaymentEntity)

    @Query("UPDATE payments SET dirty = 0 WHERE id = :id AND version = :version")
    suspend fun clearPaymentDirty(id: String, version: Int)

    // Expenses
    @Query("SELECT * FROM expenses WHERE deleted = 0 ORDER BY expenseDate DESC, createdAt DESC")
    fun observeExpenses(): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expenses")
    suspend fun getAllExpenses(): List<ExpenseEntity>

    @Query("SELECT * FROM expenses WHERE id = :id")
    suspend fun getExpenseById(id: String): ExpenseEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExpense(item: ExpenseEntity)

    @Query("UPDATE expenses SET dirty = 0 WHERE id = :id AND version = :version")
    suspend fun clearExpenseDirty(id: String, version: Int)

    // Settings
    @Query("SELECT * FROM settings WHERE id = 'shop_settings' LIMIT 1")
    fun observeSettings(): Flow<SettingsEntity?>

    @Query("SELECT * FROM settings WHERE id = 'shop_settings' LIMIT 1")
    suspend fun getSettings(): SettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSettings(item: SettingsEntity)

    @Query("UPDATE settings SET dirty = 0 WHERE id = :id AND version = :version")
    suspend fun clearSettingsDirty(id: String, version: Int)

    // Sync queue
    @Query("SELECT * FROM sync_queue ORDER BY updatedAt ASC")
    fun observeSyncQueue(): Flow<List<SyncQueueEntity>>

    @Query("SELECT COUNT(*) FROM sync_queue")
    fun observePendingSyncCount(): Flow<Int>

    @Query("SELECT * FROM sync_queue ORDER BY updatedAt ASC")
    suspend fun getAllSyncQueue(): List<SyncQueueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncQueue(item: SyncQueueEntity)

    @Query("DELETE FROM sync_queue WHERE tableName = :tableName AND recordId = :recordId AND recordVersion = :version")
    suspend fun removeSyncQueueIfVersion(tableName: String, recordId: String, version: Int)

    @Query("DELETE FROM sync_queue")
    suspend fun clearAllSyncQueue()

    // File queue
    @Query("SELECT * FROM file_queue WHERE uploaded = 0")
    suspend fun getPendingFiles(): List<FileQueueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFileQueue(item: FileQueueEntity)

    // Drive files metadata
    @Query("SELECT * FROM drive_files")
    suspend fun getAllDriveFiles(): List<DriveFileEntity>

    @Query("SELECT * FROM drive_files WHERE remoteName = :remoteName LIMIT 1")
    suspend fun getDriveFile(remoteName: String): DriveFileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDriveFile(item: DriveFileEntity)

    // Conflicts
    @Query("SELECT * FROM conflicts WHERE resolved = 0 ORDER BY createdAt DESC")
    fun observeUnresolvedConflicts(): Flow<List<ConflictEntity>>

    @Query("SELECT * FROM conflicts ORDER BY createdAt DESC")
    fun observeAllConflicts(): Flow<List<ConflictEntity>>

    @Query("SELECT COUNT(*) FROM conflicts WHERE resolved = 0")
    fun observeConflictCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConflict(item: ConflictEntity)

    @Query("UPDATE conflicts SET resolved = 1, resolution = :resolution WHERE id = :id")
    suspend fun markConflictResolved(id: String, resolution: String)

    // App metadata (local-only: PIN hash/salt, sync timestamps, lock, Google account email)
    @Query("SELECT value FROM app_meta WHERE `key` = :key LIMIT 1")
    suspend fun getMeta(key: String): String?

    @Query("SELECT value FROM app_meta WHERE `key` = :key LIMIT 1")
    fun observeMeta(key: String): Flow<String?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setMeta(item: AppMetaEntity)

    @Query("DELETE FROM app_meta WHERE `key` = :key")
    suspend fun deleteMeta(key: String)
}
