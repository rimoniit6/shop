package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        CategoryEntity::class,
        ProductEntity::class,
        StockMovementEntity::class,
        CustomerEntity::class,
        SupplierEntity::class,
        SaleEntity::class,
        SaleItemEntity::class,
        PurchaseEntity::class,
        PurchaseItemEntity::class,
        PaymentEntity::class,
        ExpenseEntity::class,
        SettingsEntity::class,
        SyncQueueEntity::class,
        FileQueueEntity::class,
        DriveFileEntity::class,
        ConflictEntity::class,
        AppMetaEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class ShopDatabase : RoomDatabase() {
    abstract fun shopDao(): ShopDao

    companion object {
        const val DB_NAME = "shopstock_manager.db"

        fun create(context: Context): ShopDatabase =
            Room.databaseBuilder(context.applicationContext, ShopDatabase::class.java, DB_NAME)
                .build()

        fun createInMemory(context: Context): ShopDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, ShopDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}
