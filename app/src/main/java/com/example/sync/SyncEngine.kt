package com.example.sync

import androidx.room.withTransaction
import com.example.core.BarcodeAndChecksum
import com.example.core.SyncClock
import com.example.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min
import kotlin.random.Random

/**
 * Offline-first SyncEngine implementing:
 * 1. Lock with expiry so foreground/background syncs never overlap.
 * 2. Pull-and-merge-first before pushing local changes.
 * 3. Envelope format { "version": 1, "lastUpdated": "...", "records": [] }.
 * 4. Conflict detection saving losing locally-dirty record to `conflicts` table.
 * 5. Conditional dirty clearing (only if local version still equals uploaded version).
 * 6. Exponential backoff (2s, 4s, 8s ... up to 5m with jitter).
 * 7. Daily snapshot backup (backups/YYYY-MM-DD.json, retaining last 30) & restore with safety copy.
 */
class SyncEngine(
    private val database: ShopDatabase,
    private val driveClient: DriveClient,
    private val isOnlineProvider: () -> Boolean = { true },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val dao = database.shopDao()

    private val _status = MutableStateFlow(
        SyncStatusState(
            kind = SyncStatusKind.OFFLINE,
            driveMode = driveClient.modeLabel
        )
    )
    val status: StateFlow<SyncStatusState> = _status.asStateFlow()

    private var debounceJob: Job? = null
    private var retryJob: Job? = null
    private var consecutiveFailures = 0

    @Volatile
    private var lockUntilMs = 0L

    init {
        scope.launch {
            val lastSync = dao.getMeta("last_synced_at")
            val email = dao.getMeta("google_account_email")
            val pending = dao.getAllSyncQueue().size
            _status.value = SyncStatusState(
                kind = if (pending == 0 && lastSync != null && isOnlineProvider()) SyncStatusKind.SYNCED else SyncStatusKind.OFFLINE,
                pendingCount = pending,
                lastSyncedAtIso = lastSync,
                connectedEmail = email,
                driveMode = driveClient.modeLabel
            )
        }
    }

    fun scheduleDebouncedSync(delayMs: Long = 2_000L) {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            val pending = dao.getAllSyncQueue().size
            _status.value = _status.value.copy(
                pendingCount = pending,
                kind = if (!isOnlineProvider()) SyncStatusKind.OFFLINE else _status.value.kind
            )
            delay(delayMs)
            syncNow()
        }
    }

    fun onNetworkReturned() {
        consecutiveFailures = 0
        retryJob?.cancel()
        scope.launch { syncNow() }
    }

    suspend fun refreshStatusMeta() {
        val pending = dao.getAllSyncQueue().size
        val last = dao.getMeta("last_synced_at")
        val email = dao.getMeta("google_account_email")
        _status.value = _status.value.copy(
            pendingCount = pending,
            lastSyncedAtIso = last,
            connectedEmail = email,
            driveMode = driveClient.modeLabel
        )
    }

    suspend fun syncNow(): Result<Unit> {
        val nowMs = System.currentTimeMillis()
        if (nowMs < lockUntilMs) {
            return Result.success(Unit) // Another sync holds active lock
        }
        if (!isOnlineProvider()) {
            val pending = dao.getAllSyncQueue().size
            _status.value = _status.value.copy(
                kind = SyncStatusKind.OFFLINE,
                pendingCount = pending,
                errorMessage = null
            )
            return Result.failure(DriveSyncException.NetworkUnavailable())
        }

        lockUntilMs = nowMs + 60_000L
        _status.value = _status.value.copy(
            kind = SyncStatusKind.SYNCING,
            errorMessage = null,
            pendingCount = dao.getAllSyncQueue().size
        )

        return try {
            // 1. List remote files
            val remoteFiles = driveClient.listFiles().associateBy { it.name }

            // 2. Pull & merge changed files first
            for ((remoteName, remoteMeta) in remoteFiles) {
                if (remoteName.startsWith("backups/") || remoteName.startsWith("conflicts/")) continue
                val cached = dao.getDriveFile(remoteName)
                if (cached != null && cached.checksum == remoteMeta.checksum && remoteMeta.checksum.isNotEmpty()) {
                    continue
                }
                val raw = driveClient.downloadFile(remoteMeta.fileId)
                mergeRemoteEnvelope(remoteName, raw)
                dao.upsertDriveFile(
                    DriveFileEntity(
                        remoteName = remoteName,
                        driveFileId = remoteMeta.fileId,
                        checksum = remoteMeta.checksum,
                        lastModifiedUtc = remoteMeta.modifiedTime,
                        schemaVersion = DRIVE_SCHEMA_VERSION
                    )
                )
            }

            // 3. Push dirty collections / monthly partitions
            val queue = dao.getAllSyncQueue()
            if (queue.isNotEmpty() || remoteFiles.isEmpty()) {
                pushAllDirtyPartitions(remoteFiles)
            }

            // 4. Daily backup (keeps last 30)
            runDailyBackupIfNeeded(remoteFiles)

            // 5. Persist lastSyncedAt
            val syncedAt = SyncClock.nowIso()
            dao.setMeta(AppMetaEntity("last_synced_at", syncedAt))
            consecutiveFailures = 0
            val remaining = dao.getAllSyncQueue().size
            _status.value = _status.value.copy(
                kind = if (remaining == 0) SyncStatusKind.SYNCED else SyncStatusKind.SYNCING,
                pendingCount = remaining,
                lastSyncedAtIso = syncedAt,
                errorMessage = null
            )
            if (remaining > 0 && isOnlineProvider()) {
                // An edit occurred while uploading — schedule a quick follow-up sync
                scheduleDebouncedSync(500L)
            }
            Result.success(Unit)
        } catch (e: DriveSyncException.QuotaExceeded) {
            // Spec: do not retry automatically when Drive is full
            _status.value = _status.value.copy(
                kind = SyncStatusKind.ERROR,
                pendingCount = dao.getAllSyncQueue().size,
                errorMessage = e.message
            )
            Result.failure(e)
        } catch (e: DriveSyncException.Unauthorized) {
            _status.value = _status.value.copy(
                kind = SyncStatusKind.ERROR,
                pendingCount = dao.getAllSyncQueue().size,
                errorMessage = e.message
            )
            Result.failure(e)
        } catch (e: DriveSyncException.CorruptedFile) {
            // Spec: never overwrite or auto-retry an unreadable remote file
            _status.value = _status.value.copy(
                kind = SyncStatusKind.ERROR,
                pendingCount = dao.getAllSyncQueue().size,
                errorMessage = e.message
            )
            Result.failure(e)
        } catch (e: DriveSyncException.NewerSchema) {
            // Spec: never overwrite or auto-retry a file with a newer schema version
            _status.value = _status.value.copy(
                kind = SyncStatusKind.ERROR,
                pendingCount = dao.getAllSyncQueue().size,
                errorMessage = e.message
            )
            Result.failure(e)
        } catch (e: Exception) {
            consecutiveFailures++
            val backoffMs = computeBackoffMs(consecutiveFailures)
            _status.value = _status.value.copy(
                kind = SyncStatusKind.ERROR,
                pendingCount = dao.getAllSyncQueue().size,
                errorMessage = e.message ?: "Sync failed"
            )
            if (isOnlineProvider()) {
                retryJob?.cancel()
                retryJob = scope.launch {
                    delay(backoffMs)
                    syncNow()
                }
            }
            Result.failure(e)
        } finally {
            lockUntilMs = 0L
        }
    }

    private fun computeBackoffMs(attempts: Int): Long {
        val base = 2_000L * (1L shl min(attempts - 1, 8))
        val capped = min(base, 300_000L) // Max 5 minutes
        val jitter = Random.nextLong(0L, 1_000L)
        return capped + jitter
    }

    private suspend fun mergeRemoteEnvelope(remoteName: String, rawJson: String) {
        val root = try {
            JSONObject(rawJson)
        } catch (_: Exception) {
            throw DriveSyncException.CorruptedFile(remoteName)
        }
        val schemaVersion = root.optInt("version", 1)
        if (schemaVersion > DRIVE_SCHEMA_VERSION) {
            throw DriveSyncException.NewerSchema(remoteName, schemaVersion)
        }
        val records = root.optJSONArray("records") ?: return

        database.withTransaction {
            when {
                remoteName == "categories.json" -> mergeCategories(records)
                remoteName == "products.json" -> mergeProducts(records)
                remoteName == "customers.json" -> mergeCustomers(records)
                remoteName == "suppliers.json" -> mergeSuppliers(records)
                remoteName == "purchases.json" -> mergePurchases(records)
                remoteName == "expenses.json" -> mergeExpenses(records)
                remoteName == "settings.json" -> mergeSettings(records)
                remoteName.startsWith("sales-") -> mergeSales(records)
                remoteName.startsWith("stock_movements-") -> mergeStockMovements(records)
                remoteName.startsWith("payments-") -> mergePayments(records)
            }
        }
    }

    private fun remoteWins(localUpdatedAt: String, localVersion: Int, remoteUpdatedAt: String, remoteVersion: Int): Boolean {
        val lMs = SyncClock.parseIsoMillis(localUpdatedAt)
        val rMs = SyncClock.parseIsoMillis(remoteUpdatedAt)
        return when {
            rMs > lMs -> true
            rMs < lMs -> false
            else -> remoteVersion > localVersion
        }
    }

    private suspend fun recordConflict(
        tableName: String,
        recordId: String,
        localSummary: String,
        remoteSummary: String,
        localJson: String,
        remoteJson: String
    ) {
        dao.upsertConflict(
            ConflictEntity(
                id = SyncClock.newId(),
                tableName = tableName,
                recordId = recordId,
                localSummary = localSummary,
                remoteSummary = remoteSummary,
                localJson = localJson,
                remoteJson = remoteJson,
                resolved = false,
                resolution = "",
                createdAt = SyncClock.nowIso()
            )
        )
    }

    private suspend fun mergeCategories(arr: JSONArray) {
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val remote = obj.toCategoryEntity()
            val local = dao.getCategoryById(remote.id)
            if (local == null) {
                dao.upsertCategory(remote)
            } else if (remoteWins(local.updatedAt, local.version, remote.updatedAt, remote.version)) {
                if (local.dirty && local.toJson().toString() != obj.toString()) {
                    recordConflict(SyncTables.CATEGORIES, remote.id, local.name, remote.name, local.toJson().toString(), obj.toString())
                }
                dao.upsertCategory(remote)
            } else if (local.dirty && local.toJson().toString() != obj.toString()) {
                recordConflict(SyncTables.CATEGORIES, remote.id, local.name, remote.name, local.toJson().toString(), obj.toString())
            }
        }
    }

    private suspend fun mergeProducts(arr: JSONArray) {
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val remote = obj.toProductEntity()
            val local = dao.getProductById(remote.id)
            if (local == null) {
                dao.upsertProduct(remote)
            } else {
                val differs = local.name != remote.name ||
                    local.sellingPricePaisa != remote.sellingPricePaisa ||
                    local.purchasePricePaisa != remote.purchasePricePaisa ||
                    local.deleted != remote.deleted ||
                    local.sku != remote.sku ||
                    local.barcode != remote.barcode
                if (remoteWins(local.updatedAt, local.version, remote.updatedAt, remote.version)) {
                    if (local.dirty && differs) {
                        recordConflict(
                            SyncTables.PRODUCTS, remote.id,
                            "${local.name} (${com.example.core.MoneyMath.formatMoney(local.sellingPricePaisa)})",
                            "${remote.name} (${com.example.core.MoneyMath.formatMoney(remote.sellingPricePaisa)})",
                            local.toJson().toString(), obj.toString()
                        )
                    }
                    dao.upsertProduct(remote)
                    dao.removeSyncQueueIfVersion(SyncTables.PRODUCTS, local.id, local.version)
                } else if (local.dirty && differs) {
                    recordConflict(
                        SyncTables.PRODUCTS, remote.id,
                        "${local.name} (${com.example.core.MoneyMath.formatMoney(local.sellingPricePaisa)})",
                        "${remote.name} (${com.example.core.MoneyMath.formatMoney(remote.sellingPricePaisa)})",
                        local.toJson().toString(), obj.toString()
                    )
                }
            }
        }
    }

    private suspend fun mergeStockMovements(arr: JSONArray) {
        for (i in 0 until arr.length()) {
            val remote = arr.getJSONObject(i).toStockMovementEntity()
            val local = dao.getStockMovementById(remote.id)
            if (local == null || remoteWins(local.updatedAt, local.version, remote.updatedAt, remote.version)) {
                dao.upsertStockMovement(remote)
            }
        }
    }

    private suspend fun mergeCustomers(arr: JSONArray) {
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val remote = obj.toCustomerEntity()
            val local = dao.getCustomerById(remote.id)
            if (local == null) {
                dao.upsertCustomer(remote)
            } else if (remoteWins(local.updatedAt, local.version, remote.updatedAt, remote.version)) {
                if (local.dirty && local.name != remote.name) {
                    recordConflict(SyncTables.CUSTOMERS, remote.id, local.name, remote.name, local.toJson().toString(), obj.toString())
                }
                dao.upsertCustomer(remote)
            }
        }
    }

    private suspend fun mergeSuppliers(arr: JSONArray) {
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val remote = obj.toSupplierEntity()
            val local = dao.getSupplierById(remote.id)
            if (local == null || remoteWins(local.updatedAt, local.version, remote.updatedAt, remote.version)) {
                dao.upsertSupplier(remote)
            }
        }
    }

    private suspend fun mergeSales(arr: JSONArray) {
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val remote = obj.toSaleEntity()
            val local = dao.getSaleById(remote.id)
            if (local == null || remoteWins(local.updatedAt, local.version, remote.updatedAt, remote.version)) {
                dao.upsertSale(remote)
                val items = obj.optJSONArray("items") ?: JSONArray()
                for (j in 0 until items.length()) {
                    dao.upsertSaleItem(items.getJSONObject(j).toSaleItemEntity())
                }
            }
        }
    }

    private suspend fun mergePurchases(arr: JSONArray) {
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val remote = obj.toPurchaseEntity()
            val local = dao.getPurchaseById(remote.id)
            if (local == null || remoteWins(local.updatedAt, local.version, remote.updatedAt, remote.version)) {
                dao.upsertPurchase(remote)
                val items = obj.optJSONArray("items") ?: JSONArray()
                for (j in 0 until items.length()) {
                    dao.upsertPurchaseItem(items.getJSONObject(j).toPurchaseItemEntity())
                }
            }
        }
    }

    private suspend fun mergePayments(arr: JSONArray) {
        for (i in 0 until arr.length()) {
            val remote = arr.getJSONObject(i).toPaymentEntity()
            val local = dao.getPaymentById(remote.id)
            if (local == null || remoteWins(local.updatedAt, local.version, remote.updatedAt, remote.version)) {
                dao.upsertPayment(remote)
            }
        }
    }

    private suspend fun mergeExpenses(arr: JSONArray) {
        for (i in 0 until arr.length()) {
            val remote = arr.getJSONObject(i).toExpenseEntity()
            val local = dao.getExpenseById(remote.id)
            if (local == null || remoteWins(local.updatedAt, local.version, remote.updatedAt, remote.version)) {
                dao.upsertExpense(remote)
            }
        }
    }

    private suspend fun mergeSettings(arr: JSONArray) {
        if (arr.length() == 0) return
        val remote = arr.getJSONObject(0).toSettingsEntity()
        val local = dao.getSettings()
        // Never let default fresh-install settings overwrite real ones; invoice sequence takes larger value.
        val localIsFreshDefault = local == null || (!local.onboardingCompleted && local.version <= 1)
        val mergedSeq = maxOf(local?.invoiceSequence ?: 1001L, remote.invoiceSequence)
        if (local == null || localIsFreshDefault || (!local.dirty) || remoteWins(local.updatedAt, local.version, remote.updatedAt, remote.version)) {
            dao.upsertSettings(remote.copy(invoiceSequence = mergedSeq, dirty = false))
            if (local != null) {
                dao.removeSyncQueueIfVersion(SyncTables.SETTINGS, local.id, local.version)
            }
        } else if (mergedSeq > local.invoiceSequence) {
            dao.upsertSettings(local.copy(invoiceSequence = mergedSeq))
        }
    }

    private suspend fun pushAllDirtyPartitions(remoteFiles: Map<String, RemoteDriveFile>) {
        // Categories
        val cats = dao.getAllCategories()
        if (cats.any { it.dirty }) {
            val uploaded = cats.filter { it.dirty }.map { it.id to it.version }
            uploadEnvelope("categories.json", JSONArray().apply { cats.forEach { put(it.toJson()) } }, remoteFiles)
            database.withTransaction {
                uploaded.forEach { (id, v) ->
                    dao.clearCategoryDirty(id, v)
                    dao.removeSyncQueueIfVersion(SyncTables.CATEGORIES, id, v)
                }
            }
        }

        // Products
        val products = dao.getAllProducts()
        if (products.any { it.dirty }) {
            val uploaded = products.filter { it.dirty }.map { it.id to it.version }
            uploadEnvelope("products.json", JSONArray().apply { products.forEach { put(it.toJson()) } }, remoteFiles)
            database.withTransaction {
                uploaded.forEach { (id, v) ->
                    dao.clearProductDirty(id, v)
                    dao.removeSyncQueueIfVersion(SyncTables.PRODUCTS, id, v)
                }
            }
        }

        // Customers
        val customers = dao.getAllCustomers()
        if (customers.any { it.dirty }) {
            val uploaded = customers.filter { it.dirty }.map { it.id to it.version }
            uploadEnvelope("customers.json", JSONArray().apply { customers.forEach { put(it.toJson()) } }, remoteFiles)
            database.withTransaction {
                uploaded.forEach { (id, v) ->
                    dao.clearCustomerDirty(id, v)
                    dao.removeSyncQueueIfVersion(SyncTables.CUSTOMERS, id, v)
                }
            }
        }

        // Suppliers
        val suppliers = dao.getAllSuppliers()
        if (suppliers.any { it.dirty }) {
            val uploaded = suppliers.filter { it.dirty }.map { it.id to it.version }
            uploadEnvelope("suppliers.json", JSONArray().apply { suppliers.forEach { put(it.toJson()) } }, remoteFiles)
            database.withTransaction {
                uploaded.forEach { (id, v) ->
                    dao.clearSupplierDirty(id, v)
                    dao.removeSyncQueueIfVersion(SyncTables.SUPPLIERS, id, v)
                }
            }
        }

        // Purchases (with nested items)
        val purchases = dao.getAllPurchases()
        if (purchases.any { it.dirty }) {
            val allItems = dao.getAllPurchaseItems().groupBy { it.purchaseId }
            val uploaded = purchases.filter { it.dirty }.map { it.id to it.version }
            val arr = JSONArray()
            purchases.forEach { p ->
                val obj = p.toJson()
                obj.put("items", JSONArray().apply { allItems[p.id].orEmpty().forEach { put(it.toJson()) } })
                arr.put(obj)
            }
            uploadEnvelope("purchases.json", arr, remoteFiles)
            database.withTransaction {
                uploaded.forEach { (id, v) ->
                    dao.clearPurchaseDirty(id, v)
                    dao.removeSyncQueueIfVersion(SyncTables.PURCHASES, id, v)
                }
            }
        }

        // Expenses
        val expenses = dao.getAllExpenses()
        if (expenses.any { it.dirty }) {
            val uploaded = expenses.filter { it.dirty }.map { it.id to it.version }
            uploadEnvelope("expenses.json", JSONArray().apply { expenses.forEach { put(it.toJson()) } }, remoteFiles)
            database.withTransaction {
                uploaded.forEach { (id, v) ->
                    dao.clearExpenseDirty(id, v)
                    dao.removeSyncQueueIfVersion(SyncTables.EXPENSES, id, v)
                }
            }
        }

        // Settings
        val settings = dao.getSettings()
        if (settings != null && settings.dirty) {
            uploadEnvelope("settings.json", JSONArray().put(settings.toJson()), remoteFiles)
            database.withTransaction {
                dao.clearSettingsDirty(settings.id, settings.version)
                dao.removeSyncQueueIfVersion(SyncTables.SETTINGS, settings.id, settings.version)
            }
        }

        // Monthly partitioned: Sales
        val allSales = dao.getAllSales()
        val salesByMonth = allSales.groupBy { SyncClock.partitionMonth(it.createdAt) }
        val allSaleItems = dao.getAllSaleItems().groupBy { it.saleId }
        for ((month, monthSales) in salesByMonth) {
            if (monthSales.none { it.dirty }) continue
            val uploaded = monthSales.filter { it.dirty }.map { it.id to it.version }
            val arr = JSONArray()
            monthSales.forEach { s ->
                val obj = s.toJson()
                obj.put("items", JSONArray().apply { allSaleItems[s.id].orEmpty().forEach { put(it.toJson()) } })
                arr.put(obj)
            }
            uploadEnvelope("sales-$month.json", arr, remoteFiles)
            database.withTransaction {
                uploaded.forEach { (id, v) ->
                    dao.clearSaleDirty(id, v)
                    dao.removeSyncQueueIfVersion(SyncTables.SALES, id, v)
                }
            }
        }

        // Monthly partitioned: Stock movements
        val allMoves = dao.getAllStockMovements()
        for ((month, monthMoves) in allMoves.groupBy { SyncClock.partitionMonth(it.createdAt) }) {
            if (monthMoves.none { it.dirty }) continue
            val uploaded = monthMoves.filter { it.dirty }.map { it.id to it.version }
            uploadEnvelope("stock_movements-$month.json", JSONArray().apply { monthMoves.forEach { put(it.toJson()) } }, remoteFiles)
            database.withTransaction {
                uploaded.forEach { (id, v) ->
                    dao.clearStockMovementDirty(id, v)
                    dao.removeSyncQueueIfVersion(SyncTables.STOCK_MOVEMENTS, id, v)
                }
            }
        }

        // Monthly partitioned: Payments
        val allPays = dao.getAllPayments()
        for ((month, monthPays) in allPays.groupBy { SyncClock.partitionMonth(it.createdAt) }) {
            if (monthPays.none { it.dirty }) continue
            val uploaded = monthPays.filter { it.dirty }.map { it.id to it.version }
            uploadEnvelope("payments-$month.json", JSONArray().apply { monthPays.forEach { put(it.toJson()) } }, remoteFiles)
            database.withTransaction {
                uploaded.forEach { (id, v) ->
                    dao.clearPaymentDirty(id, v)
                    dao.removeSyncQueueIfVersion(SyncTables.PAYMENTS, id, v)
                }
            }
        }
    }

    private suspend fun uploadEnvelope(
        remoteName: String,
        records: JSONArray,
        remoteFiles: Map<String, RemoteDriveFile>
    ) {
        val envelope = JSONObject()
            .put("version", DRIVE_SCHEMA_VERSION)
            .put("lastUpdated", SyncClock.nowIso())
            .put("records", records)
            .toString()
        val existingId = dao.getDriveFile(remoteName)?.driveFileId ?: remoteFiles[remoteName]?.fileId
        val uploaded = driveClient.uploadFile(existingId, remoteName, envelope)
        dao.upsertDriveFile(
            DriveFileEntity(
                remoteName = remoteName,
                driveFileId = uploaded.fileId,
                checksum = uploaded.checksum.ifEmpty { BarcodeAndChecksum.sha256Hex(envelope) },
                lastModifiedUtc = uploaded.modifiedTime,
                schemaVersion = DRIVE_SCHEMA_VERSION
            )
        )
    }

    suspend fun createFullSnapshotJson(): String {
        val root = JSONObject()
        root.put("version", DRIVE_SCHEMA_VERSION)
        root.put("exportedAt", SyncClock.nowIso())
        root.put("categories", JSONArray().apply { dao.getAllCategories().forEach { put(it.toJson()) } })
        root.put("products", JSONArray().apply { dao.getAllProducts().forEach { put(it.toJson()) } })
        root.put("stock_movements", JSONArray().apply { dao.getAllStockMovements().forEach { put(it.toJson()) } })
        root.put("customers", JSONArray().apply { dao.getAllCustomers().forEach { put(it.toJson()) } })
        root.put("suppliers", JSONArray().apply { dao.getAllSuppliers().forEach { put(it.toJson()) } })
        root.put("sales", JSONArray().apply { dao.getAllSales().forEach { put(it.toJson()) } })
        root.put("sale_items", JSONArray().apply { dao.getAllSaleItems().forEach { put(it.toJson()) } })
        root.put("purchases", JSONArray().apply { dao.getAllPurchases().forEach { put(it.toJson()) } })
        root.put("purchase_items", JSONArray().apply { dao.getAllPurchaseItems().forEach { put(it.toJson()) } })
        root.put("payments", JSONArray().apply { dao.getAllPayments().forEach { put(it.toJson()) } })
        root.put("expenses", JSONArray().apply { dao.getAllExpenses().forEach { put(it.toJson()) } })
        dao.getSettings()?.let { root.put("settings", it.toJson()) }
        return root.toString()
    }

    private suspend fun runDailyBackupIfNeeded(remoteFiles: Map<String, RemoteDriveFile>) {
        val today = SyncClock.todayKey()
        val lastBackupDay = dao.getMeta("last_backup_day")
        if (lastBackupDay == today) return
        val backupName = "backups/$today.json"
        val snapshot = createFullSnapshotJson()
        val existingId = remoteFiles[backupName]?.fileId
        driveClient.uploadFile(existingId, backupName, snapshot)
        dao.setMeta(AppMetaEntity("last_backup_day", today))

        // Enforce retention limit
        val retention = dao.getSettings()?.backupRetentionDays ?: 30
        val backups = driveClient.listFiles()
            .filter { it.name.startsWith("backups/") && it.name.endsWith(".json") }
            .sortedByDescending { it.name }
        if (backups.size > retention) {
            backups.drop(retention).forEach { old ->
                runCatching { driveClient.deleteFile(old.fileId) }
            }
        }
    }

    suspend fun listAvailableBackups(): List<RemoteDriveFile> {
        return runCatching {
            driveClient.listFiles()
                .filter { it.name.startsWith("backups/") && it.name.endsWith(".json") }
                .sortedByDescending { it.name }
        }.getOrDefault(emptyList())
    }

    suspend fun restoreFromBackup(file: RemoteDriveFile): Result<Unit> = runCatching {
        // Safety copy before destructive restore
        val safetyName = "backups/safety-${SyncClock.todayKey()}-${System.currentTimeMillis() % 10000}.json"
        driveClient.uploadFile(null, safetyName, createFullSnapshotJson())

        val raw = driveClient.downloadFile(file.fileId)
        val root = JSONObject(raw)
        restoreSnapshotJson(root)
    }

    suspend fun restoreSnapshotJson(root: JSONObject) {
        database.withTransaction {
            // Products
            val backupProducts = root.optJSONArray("products") ?: JSONArray()
            val backupProductIds = HashSet<String>()
            for (i in 0 until backupProducts.length()) {
                val p = backupProducts.getJSONObject(i).toProductEntity()
                backupProductIds.add(p.id)
                val local = dao.getProductById(p.id)
                val now = SyncClock.monotonicNowIso(maxIso(p.updatedAt, local?.updatedAt))
                val bumped = p.copy(updatedAt = now, version = maxOf(p.version, local?.version ?: 0) + 1, dirty = true)
                dao.upsertProduct(bumped)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.PRODUCTS, bumped.id, bumped.version, bumped.updatedAt))
            }
            dao.getAllProducts().filter { it.id !in backupProductIds && !it.deleted }.forEach { absent ->
                val now = SyncClock.monotonicNowIso(absent.updatedAt)
                val tomb = absent.copy(deleted = true, updatedAt = now, version = absent.version + 1, dirty = true)
                dao.upsertProduct(tomb)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.PRODUCTS, tomb.id, tomb.version, tomb.updatedAt))
            }

            // Categories
            val cats = root.optJSONArray("categories") ?: JSONArray()
            val catIds = HashSet<String>()
            for (i in 0 until cats.length()) {
                val e = cats.getJSONObject(i).toCategoryEntity()
                catIds.add(e.id)
                val local = dao.getCategoryById(e.id)
                val now = SyncClock.monotonicNowIso(maxIso(e.updatedAt, local?.updatedAt))
                val bumped = e.copy(updatedAt = now, version = maxOf(e.version, local?.version ?: 0) + 1, dirty = true)
                dao.upsertCategory(bumped)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.CATEGORIES, bumped.id, bumped.version, bumped.updatedAt))
            }
            dao.getAllCategories().filter { it.id !in catIds && !it.deleted }.forEach { absent ->
                val now = SyncClock.monotonicNowIso(absent.updatedAt)
                val tomb = absent.copy(deleted = true, updatedAt = now, version = absent.version + 1, dirty = true)
                dao.upsertCategory(tomb)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.CATEGORIES, tomb.id, tomb.version, tomb.updatedAt))
            }

            // Customers
            val custs = root.optJSONArray("customers") ?: JSONArray()
            val custIds = HashSet<String>()
            for (i in 0 until custs.length()) {
                val e = custs.getJSONObject(i).toCustomerEntity()
                custIds.add(e.id)
                val local = dao.getCustomerById(e.id)
                val now = SyncClock.monotonicNowIso(maxIso(e.updatedAt, local?.updatedAt))
                val bumped = e.copy(updatedAt = now, version = maxOf(e.version, local?.version ?: 0) + 1, dirty = true)
                dao.upsertCustomer(bumped)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.CUSTOMERS, bumped.id, bumped.version, bumped.updatedAt))
            }
            dao.getAllCustomers().filter { it.id !in custIds && !it.deleted }.forEach { absent ->
                val now = SyncClock.monotonicNowIso(absent.updatedAt)
                val tomb = absent.copy(deleted = true, updatedAt = now, version = absent.version + 1, dirty = true)
                dao.upsertCustomer(tomb)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.CUSTOMERS, tomb.id, tomb.version, tomb.updatedAt))
            }

            // Suppliers
            val sups = root.optJSONArray("suppliers") ?: JSONArray()
            val supIds = HashSet<String>()
            for (i in 0 until sups.length()) {
                val e = sups.getJSONObject(i).toSupplierEntity()
                supIds.add(e.id)
                val local = dao.getSupplierById(e.id)
                val now = SyncClock.monotonicNowIso(maxIso(e.updatedAt, local?.updatedAt))
                val bumped = e.copy(updatedAt = now, version = maxOf(e.version, local?.version ?: 0) + 1, dirty = true)
                dao.upsertSupplier(bumped)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.SUPPLIERS, bumped.id, bumped.version, bumped.updatedAt))
            }
            dao.getAllSuppliers().filter { it.id !in supIds && !it.deleted }.forEach { absent ->
                val now = SyncClock.monotonicNowIso(absent.updatedAt)
                val tomb = absent.copy(deleted = true, updatedAt = now, version = absent.version + 1, dirty = true)
                dao.upsertSupplier(tomb)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.SUPPLIERS, tomb.id, tomb.version, tomb.updatedAt))
            }

            // Stock movements
            val moves = root.optJSONArray("stock_movements") ?: JSONArray()
            val moveIds = HashSet<String>()
            for (i in 0 until moves.length()) {
                val e = moves.getJSONObject(i).toStockMovementEntity()
                moveIds.add(e.id)
                val local = dao.getStockMovementById(e.id)
                val now = SyncClock.monotonicNowIso(maxIso(e.updatedAt, local?.updatedAt))
                val bumped = e.copy(updatedAt = now, version = maxOf(e.version, local?.version ?: 0) + 1, dirty = true)
                dao.upsertStockMovement(bumped)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.STOCK_MOVEMENTS, bumped.id, bumped.version, bumped.updatedAt, SyncClock.partitionMonth(bumped.createdAt)))
            }
            dao.getAllStockMovements().filter { it.id !in moveIds && !it.deleted }.forEach { absent ->
                val now = SyncClock.monotonicNowIso(absent.updatedAt)
                val tomb = absent.copy(deleted = true, updatedAt = now, version = absent.version + 1, dirty = true)
                dao.upsertStockMovement(tomb)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.STOCK_MOVEMENTS, tomb.id, tomb.version, tomb.updatedAt, SyncClock.partitionMonth(tomb.createdAt)))
            }

            // Sales & items
            val sales = root.optJSONArray("sales") ?: JSONArray()
            val saleIds = HashSet<String>()
            for (i in 0 until sales.length()) {
                val e = sales.getJSONObject(i).toSaleEntity()
                saleIds.add(e.id)
                val local = dao.getSaleById(e.id)
                val now = SyncClock.monotonicNowIso(maxIso(e.updatedAt, local?.updatedAt))
                val bumped = e.copy(updatedAt = now, version = maxOf(e.version, local?.version ?: 0) + 1, dirty = true)
                dao.upsertSale(bumped)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.SALES, bumped.id, bumped.version, bumped.updatedAt, SyncClock.partitionMonth(bumped.createdAt)))
            }
            dao.getAllSales().filter { it.id !in saleIds && !it.deleted }.forEach { absent ->
                val now = SyncClock.monotonicNowIso(absent.updatedAt)
                val tomb = absent.copy(deleted = true, updatedAt = now, version = absent.version + 1, dirty = true)
                dao.upsertSale(tomb)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.SALES, tomb.id, tomb.version, tomb.updatedAt, SyncClock.partitionMonth(tomb.createdAt)))
            }
            val saleItems = root.optJSONArray("sale_items") ?: JSONArray()
            val saleItemIds = HashSet<String>()
            for (i in 0 until saleItems.length()) {
                val si = saleItems.getJSONObject(i).toSaleItemEntity()
                saleItemIds.add(si.id)
                dao.upsertSaleItem(si.copy(dirty = true))
            }
            dao.getAllSaleItems().filter { it.id !in saleItemIds && !it.deleted }.forEach { absent ->
                dao.upsertSaleItem(absent.copy(deleted = true, dirty = true))
            }

            // Purchases & items
            val purchases = root.optJSONArray("purchases") ?: JSONArray()
            val purchaseIds = HashSet<String>()
            for (i in 0 until purchases.length()) {
                val e = purchases.getJSONObject(i).toPurchaseEntity()
                purchaseIds.add(e.id)
                val local = dao.getPurchaseById(e.id)
                val now = SyncClock.monotonicNowIso(maxIso(e.updatedAt, local?.updatedAt))
                val bumped = e.copy(updatedAt = now, version = maxOf(e.version, local?.version ?: 0) + 1, dirty = true)
                dao.upsertPurchase(bumped)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.PURCHASES, bumped.id, bumped.version, bumped.updatedAt))
            }
            dao.getAllPurchases().filter { it.id !in purchaseIds && !it.deleted }.forEach { absent ->
                val now = SyncClock.monotonicNowIso(absent.updatedAt)
                val tomb = absent.copy(deleted = true, updatedAt = now, version = absent.version + 1, dirty = true)
                dao.upsertPurchase(tomb)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.PURCHASES, tomb.id, tomb.version, tomb.updatedAt))
            }
            val purchaseItems = root.optJSONArray("purchase_items") ?: JSONArray()
            val purchaseItemIds = HashSet<String>()
            for (i in 0 until purchaseItems.length()) {
                val pi = purchaseItems.getJSONObject(i).toPurchaseItemEntity()
                purchaseItemIds.add(pi.id)
                dao.upsertPurchaseItem(pi.copy(dirty = true))
            }
            dao.getAllPurchaseItems().filter { it.id !in purchaseItemIds && !it.deleted }.forEach { absent ->
                dao.upsertPurchaseItem(absent.copy(deleted = true, dirty = true))
            }

            // Payments
            val pays = root.optJSONArray("payments") ?: JSONArray()
            val payIds = HashSet<String>()
            for (i in 0 until pays.length()) {
                val e = pays.getJSONObject(i).toPaymentEntity()
                payIds.add(e.id)
                val local = dao.getPaymentById(e.id)
                val now = SyncClock.monotonicNowIso(maxIso(e.updatedAt, local?.updatedAt))
                val bumped = e.copy(updatedAt = now, version = maxOf(e.version, local?.version ?: 0) + 1, dirty = true)
                dao.upsertPayment(bumped)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.PAYMENTS, bumped.id, bumped.version, bumped.updatedAt, SyncClock.partitionMonth(bumped.createdAt)))
            }
            dao.getAllPayments().filter { it.id !in payIds && !it.deleted }.forEach { absent ->
                val now = SyncClock.monotonicNowIso(absent.updatedAt)
                val tomb = absent.copy(deleted = true, updatedAt = now, version = absent.version + 1, dirty = true)
                dao.upsertPayment(tomb)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.PAYMENTS, tomb.id, tomb.version, tomb.updatedAt, SyncClock.partitionMonth(tomb.createdAt)))
            }

            // Expenses
            val exps = root.optJSONArray("expenses") ?: JSONArray()
            val expIds = HashSet<String>()
            for (i in 0 until exps.length()) {
                val e = exps.getJSONObject(i).toExpenseEntity()
                expIds.add(e.id)
                val local = dao.getExpenseById(e.id)
                val now = SyncClock.monotonicNowIso(maxIso(e.updatedAt, local?.updatedAt))
                val bumped = e.copy(updatedAt = now, version = maxOf(e.version, local?.version ?: 0) + 1, dirty = true)
                dao.upsertExpense(bumped)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.EXPENSES, bumped.id, bumped.version, bumped.updatedAt))
            }
            dao.getAllExpenses().filter { it.id !in expIds && !it.deleted }.forEach { absent ->
                val now = SyncClock.monotonicNowIso(absent.updatedAt)
                val tomb = absent.copy(deleted = true, updatedAt = now, version = absent.version + 1, dirty = true)
                dao.upsertExpense(tomb)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.EXPENSES, tomb.id, tomb.version, tomb.updatedAt))
            }

            // Settings
            root.optJSONObject("settings")?.let { sObj ->
                val s = sObj.toSettingsEntity()
                val local = dao.getSettings()
                val now = SyncClock.monotonicNowIso(maxIso(s.updatedAt, local?.updatedAt))
                val bumped = s.copy(
                    updatedAt = now,
                    version = maxOf(s.version, local?.version ?: 0) + 1,
                    invoiceSequence = maxOf(s.invoiceSequence, local?.invoiceSequence ?: 1001L),
                    dirty = true
                )
                dao.upsertSettings(bumped)
                dao.upsertSyncQueue(SyncQueueEntity(SyncTables.SETTINGS, bumped.id, bumped.version, bumped.updatedAt))
            }
        }
        refreshStatusMeta()
    }

    private fun maxIso(a: String?, b: String?): String? {
        val aMs = SyncClock.parseIsoMillis(a)
        val bMs = SyncClock.parseIsoMillis(b)
        return if (aMs >= bMs) a else b
    }

    suspend fun resolveConflict(conflict: ConflictEntity, keepLocal: Boolean) {
        database.withTransaction {
            val chosenJson = if (keepLocal) conflict.localJson else conflict.remoteJson
            val obj = JSONObject(chosenJson)
            when (conflict.tableName) {
                SyncTables.PRODUCTS -> {
                    val p = obj.toProductEntity()
                    val local = dao.getProductById(p.id)
                    val now = SyncClock.monotonicNowIso(maxIso(p.updatedAt, local?.updatedAt))
                    val bumped = p.copy(updatedAt = now, version = maxOf(p.version, local?.version ?: 0) + 1, dirty = true)
                    dao.upsertProduct(bumped)
                    dao.upsertSyncQueue(SyncQueueEntity(SyncTables.PRODUCTS, bumped.id, bumped.version, bumped.updatedAt))
                }
                SyncTables.CATEGORIES -> {
                    val c = obj.toCategoryEntity()
                    val local = dao.getCategoryById(c.id)
                    val now = SyncClock.monotonicNowIso(maxIso(c.updatedAt, local?.updatedAt))
                    val bumped = c.copy(updatedAt = now, version = maxOf(c.version, local?.version ?: 0) + 1, dirty = true)
                    dao.upsertCategory(bumped)
                    dao.upsertSyncQueue(SyncQueueEntity(SyncTables.CATEGORIES, bumped.id, bumped.version, bumped.updatedAt))
                }
                SyncTables.CUSTOMERS -> {
                    val c = obj.toCustomerEntity()
                    val local = dao.getCustomerById(c.id)
                    val now = SyncClock.monotonicNowIso(maxIso(c.updatedAt, local?.updatedAt))
                    val bumped = c.copy(updatedAt = now, version = maxOf(c.version, local?.version ?: 0) + 1, dirty = true)
                    dao.upsertCustomer(bumped)
                    dao.upsertSyncQueue(SyncQueueEntity(SyncTables.CUSTOMERS, bumped.id, bumped.version, bumped.updatedAt))
                }
            }
            dao.markConflictResolved(conflict.id, if (keepLocal) "KEPT_LOCAL" else "KEPT_REMOTE")
        }
        scheduleDebouncedSync(500L)
    }

    suspend fun createSampleConflictForTesting() {
        val firstProduct = dao.getAllProducts().firstOrNull { !it.deleted } ?: return
        val remote = firstProduct.copy(
            sellingPricePaisa = firstProduct.sellingPricePaisa + 1500L,
            version = firstProduct.version + 1,
            updatedAt = SyncClock.nowIso()
        )
        recordConflict(
            tableName = SyncTables.PRODUCTS,
            recordId = firstProduct.id,
            localSummary = "${firstProduct.name} (${firstProduct.sellingPricePaisa / 100.0})",
            remoteSummary = "${remote.name} (${remote.sellingPricePaisa / 100.0})",
            localJson = firstProduct.toJson().toString(),
            remoteJson = remote.toJson().toString()
        )
    }
}

// --- JSON Serialization Helpers (PIN and tokens are NEVER included) ---
internal fun CategoryEntity.toJson() = JSONObject()
    .put("id", id).put("name", name).put("colorHex", colorHex)
    .put("createdAt", createdAt).put("updatedAt", updatedAt)
    .put("version", version).put("deleted", deleted)

internal fun JSONObject.toCategoryEntity() = CategoryEntity(
    id = getString("id"), name = optString("name"), colorHex = optString("colorHex", "#0F6A57"),
    createdAt = optString("createdAt"), updatedAt = optString("updatedAt"),
    version = optInt("version", 1), deleted = optBoolean("deleted", false), dirty = false
)

internal fun ProductEntity.toJson() = JSONObject()
    .put("id", id).put("name", name).put("sku", sku).put("barcode", barcode)
    .put("categoryId", categoryId ?: JSONObject.NULL).put("unit", unit)
    .put("purchasePricePaisa", purchasePricePaisa).put("sellingPricePaisa", sellingPricePaisa)
    .put("minStockThousandths", minStockThousandths)
    .put("supplierId", supplierId ?: JSONObject.NULL)
    .put("imageUri", imageUri ?: JSONObject.NULL)
    .put("expiryDate", expiryDate ?: JSONObject.NULL)
    .put("createdAt", createdAt).put("updatedAt", updatedAt)
    .put("version", version).put("deleted", deleted)

internal fun JSONObject.toProductEntity() = ProductEntity(
    id = getString("id"), name = optString("name"), sku = optString("sku"), barcode = optString("barcode"),
    categoryId = optString("categoryId").takeIf { it.isNotBlank() && it != "null" },
    unit = optString("unit", "pcs"),
    purchasePricePaisa = optLong("purchasePricePaisa"), sellingPricePaisa = optLong("sellingPricePaisa"),
    minStockThousandths = optLong("minStockThousandths", 5_000L),
    supplierId = optString("supplierId").takeIf { it.isNotBlank() && it != "null" },
    imageUri = optString("imageUri").takeIf { it.isNotBlank() && it != "null" },
    expiryDate = optString("expiryDate").takeIf { it.isNotBlank() && it != "null" },
    createdAt = optString("createdAt"), updatedAt = optString("updatedAt"),
    version = optInt("version", 1), deleted = optBoolean("deleted", false), dirty = false
)

internal fun StockMovementEntity.toJson() = JSONObject()
    .put("id", id).put("productId", productId).put("type", type)
    .put("quantityDeltaThousandths", quantityDeltaThousandths)
    .put("unitCostPaisa", unitCostPaisa).put("refId", refId ?: JSONObject.NULL).put("reason", reason)
    .put("createdAt", createdAt).put("updatedAt", updatedAt)
    .put("version", version).put("deleted", deleted)

internal fun JSONObject.toStockMovementEntity() = StockMovementEntity(
    id = getString("id"), productId = getString("productId"), type = optString("type"),
    quantityDeltaThousandths = optLong("quantityDeltaThousandths"),
    unitCostPaisa = optLong("unitCostPaisa"),
    refId = optString("refId").takeIf { it.isNotBlank() && it != "null" },
    reason = optString("reason"),
    createdAt = optString("createdAt"), updatedAt = optString("updatedAt"),
    version = optInt("version", 1), deleted = optBoolean("deleted", false), dirty = false
)

internal fun CustomerEntity.toJson() = JSONObject()
    .put("id", id).put("name", name).put("phone", phone).put("address", address)
    .put("openingBalancePaisa", openingBalancePaisa).put("creditLimitPaisa", creditLimitPaisa)
    .put("notes", notes).put("createdAt", createdAt).put("updatedAt", updatedAt)
    .put("version", version).put("deleted", deleted)

internal fun JSONObject.toCustomerEntity() = CustomerEntity(
    id = getString("id"), name = optString("name"), phone = optString("phone"), address = optString("address"),
    openingBalancePaisa = optLong("openingBalancePaisa"), creditLimitPaisa = optLong("creditLimitPaisa"),
    notes = optString("notes"), createdAt = optString("createdAt"), updatedAt = optString("updatedAt"),
    version = optInt("version", 1), deleted = optBoolean("deleted", false), dirty = false
)

internal fun SupplierEntity.toJson() = JSONObject()
    .put("id", id).put("name", name).put("phone", phone).put("address", address)
    .put("openingBalancePaisa", openingBalancePaisa).put("notes", notes)
    .put("createdAt", createdAt).put("updatedAt", updatedAt)
    .put("version", version).put("deleted", deleted)

internal fun JSONObject.toSupplierEntity() = SupplierEntity(
    id = getString("id"), name = optString("name"), phone = optString("phone"), address = optString("address"),
    openingBalancePaisa = optLong("openingBalancePaisa"), notes = optString("notes"),
    createdAt = optString("createdAt"), updatedAt = optString("updatedAt"),
    version = optInt("version", 1), deleted = optBoolean("deleted", false), dirty = false
)

internal fun SaleEntity.toJson() = JSONObject()
    .put("id", id).put("invoiceNumber", invoiceNumber).put("customerId", customerId ?: JSONObject.NULL)
    .put("status", status).put("subtotalPaisa", subtotalPaisa).put("discountPaisa", discountPaisa)
    .put("discountBps", discountBps).put("vatBps", vatBps).put("vatPaisa", vatPaisa)
    .put("totalPaisa", totalPaisa).put("paidPaisa", paidPaisa)
    .put("returnTotalPaisa", returnTotalPaisa).put("returnExVatPaisa", returnExVatPaisa)
    .put("paymentMethod", paymentMethod).put("splitBreakdownJson", splitBreakdownJson)
    .put("notes", notes).put("createdAt", createdAt).put("updatedAt", updatedAt)
    .put("version", version).put("deleted", deleted)

internal fun JSONObject.toSaleEntity() = SaleEntity(
    id = getString("id"), invoiceNumber = optString("invoiceNumber"),
    customerId = optString("customerId").takeIf { it.isNotBlank() && it != "null" },
    status = optString("status", "COMPLETED"), subtotalPaisa = optLong("subtotalPaisa"),
    discountPaisa = optLong("discountPaisa"), discountBps = optInt("discountBps"),
    vatBps = optInt("vatBps"), vatPaisa = optLong("vatPaisa"),
    totalPaisa = optLong("totalPaisa"), paidPaisa = optLong("paidPaisa"),
    returnTotalPaisa = optLong("returnTotalPaisa"), returnExVatPaisa = optLong("returnExVatPaisa"),
    paymentMethod = optString("paymentMethod", PaymentMethods.CASH),
    splitBreakdownJson = optString("splitBreakdownJson"), notes = optString("notes"),
    createdAt = optString("createdAt"), updatedAt = optString("updatedAt"),
    version = optInt("version", 1), deleted = optBoolean("deleted", false), dirty = false
)

internal fun SaleItemEntity.toJson() = JSONObject()
    .put("id", id).put("saleId", saleId).put("productId", productId)
    .put("productName", productName).put("unit", unit)
    .put("unitCostPaisa", unitCostPaisa).put("unitPricePaisa", unitPricePaisa)
    .put("qtyThousandths", qtyThousandths).put("returnedQtyThousandths", returnedQtyThousandths)
    .put("itemDiscountPaisa", itemDiscountPaisa).put("lineTotalPaisa", lineTotalPaisa)
    .put("createdAt", createdAt).put("updatedAt", updatedAt)
    .put("version", version).put("deleted", deleted)

internal fun JSONObject.toSaleItemEntity() = SaleItemEntity(
    id = getString("id"), saleId = getString("saleId"), productId = getString("productId"),
    productName = optString("productName"), unit = optString("unit", "pcs"),
    unitCostPaisa = optLong("unitCostPaisa"), unitPricePaisa = optLong("unitPricePaisa"),
    qtyThousandths = optLong("qtyThousandths"), returnedQtyThousandths = optLong("returnedQtyThousandths"),
    itemDiscountPaisa = optLong("itemDiscountPaisa"), lineTotalPaisa = optLong("lineTotalPaisa"),
    createdAt = optString("createdAt"), updatedAt = optString("updatedAt"),
    version = optInt("version", 1), deleted = optBoolean("deleted", false), dirty = false
)

internal fun PurchaseEntity.toJson() = JSONObject()
    .put("id", id).put("referenceNumber", referenceNumber).put("supplierId", supplierId ?: JSONObject.NULL)
    .put("status", status).put("subtotalPaisa", subtotalPaisa).put("taxPaisa", taxPaisa)
    .put("shippingPaisa", shippingPaisa).put("totalPaisa", totalPaisa).put("paidPaisa", paidPaisa)
    .put("returnTotalPaisa", returnTotalPaisa).put("dueDate", dueDate ?: JSONObject.NULL)
    .put("notes", notes).put("createdAt", createdAt).put("updatedAt", updatedAt)
    .put("version", version).put("deleted", deleted)

internal fun JSONObject.toPurchaseEntity() = PurchaseEntity(
    id = getString("id"), referenceNumber = optString("referenceNumber"),
    supplierId = optString("supplierId").takeIf { it.isNotBlank() && it != "null" },
    status = optString("status", "COMPLETED"), subtotalPaisa = optLong("subtotalPaisa"),
    taxPaisa = optLong("taxPaisa"), shippingPaisa = optLong("shippingPaisa"),
    totalPaisa = optLong("totalPaisa"), paidPaisa = optLong("paidPaisa"),
    returnTotalPaisa = optLong("returnTotalPaisa"),
    dueDate = optString("dueDate").takeIf { it.isNotBlank() && it != "null" },
    notes = optString("notes"), createdAt = optString("createdAt"), updatedAt = optString("updatedAt"),
    version = optInt("version", 1), deleted = optBoolean("deleted", false), dirty = false
)

internal fun PurchaseItemEntity.toJson() = JSONObject()
    .put("id", id).put("purchaseId", purchaseId).put("productId", productId)
    .put("productName", productName).put("unitCostPaisa", unitCostPaisa)
    .put("qtyThousandths", qtyThousandths).put("returnedQtyThousandths", returnedQtyThousandths)
    .put("lineTotalPaisa", lineTotalPaisa).put("createdAt", createdAt).put("updatedAt", updatedAt)
    .put("version", version).put("deleted", deleted)

internal fun JSONObject.toPurchaseItemEntity() = PurchaseItemEntity(
    id = getString("id"), purchaseId = getString("purchaseId"), productId = getString("productId"),
    productName = optString("productName"), unitCostPaisa = optLong("unitCostPaisa"),
    qtyThousandths = optLong("qtyThousandths"), returnedQtyThousandths = optLong("returnedQtyThousandths"),
    lineTotalPaisa = optLong("lineTotalPaisa"), createdAt = optString("createdAt"), updatedAt = optString("updatedAt"),
    version = optInt("version", 1), deleted = optBoolean("deleted", false), dirty = false
)

internal fun PaymentEntity.toJson() = JSONObject()
    .put("id", id).put("partyType", partyType).put("partyId", partyId ?: JSONObject.NULL)
    .put("refId", refId ?: JSONObject.NULL).put("direction", direction)
    .put("amountPaisa", amountPaisa).put("method", method).put("notes", notes)
    .put("createdAt", createdAt).put("updatedAt", updatedAt)
    .put("version", version).put("deleted", deleted)

internal fun JSONObject.toPaymentEntity() = PaymentEntity(
    id = getString("id"), partyType = optString("partyType"),
    partyId = optString("partyId").takeIf { it.isNotBlank() && it != "null" },
    refId = optString("refId").takeIf { it.isNotBlank() && it != "null" },
    direction = optString("direction"), amountPaisa = optLong("amountPaisa"),
    method = optString("method", PaymentMethods.CASH), notes = optString("notes"),
    createdAt = optString("createdAt"), updatedAt = optString("updatedAt"),
    version = optInt("version", 1), deleted = optBoolean("deleted", false), dirty = false
)

internal fun ExpenseEntity.toJson() = JSONObject()
    .put("id", id).put("category", category).put("title", title)
    .put("amountPaisa", amountPaisa).put("expenseDate", expenseDate)
    .put("method", method).put("receiptImageUri", receiptImageUri ?: JSONObject.NULL)
    .put("recurring", recurring).put("recurringSourceId", recurringSourceId ?: JSONObject.NULL)
    .put("notes", notes).put("createdAt", createdAt).put("updatedAt", updatedAt)
    .put("version", version).put("deleted", deleted)

internal fun JSONObject.toExpenseEntity() = ExpenseEntity(
    id = getString("id"), category = optString("category", "MISC"), title = optString("title"),
    amountPaisa = optLong("amountPaisa"), expenseDate = optString("expenseDate"),
    method = optString("method", PaymentMethods.CASH),
    receiptImageUri = optString("receiptImageUri").takeIf { it.isNotBlank() && it != "null" },
    recurring = optString("recurring", "NONE"),
    recurringSourceId = optString("recurringSourceId").takeIf { it.isNotBlank() && it != "null" },
    notes = optString("notes"), createdAt = optString("createdAt"), updatedAt = optString("updatedAt"),
    version = optInt("version", 1), deleted = optBoolean("deleted", false), dirty = false
)

internal fun SettingsEntity.toJson() = JSONObject()
    .put("id", id).put("shopName", shopName).put("shopAddress", shopAddress).put("shopPhone", shopPhone)
    .put("vatNumber", vatNumber).put("defaultVatBps", defaultVatBps)
    .put("invoiceFooter", invoiceFooter).put("currencySymbol", currencySymbol)
    .put("dateFormat", dateFormat).put("language", language).put("themeMode", themeMode)
    .put("invoicePrefix", invoicePrefix).put("invoiceSequence", invoiceSequence)
    .put("receiptWidthMm", receiptWidthMm).put("allowOverselling", allowOverselling)
    .put("backupRetentionDays", backupRetentionDays).put("onboardingCompleted", onboardingCompleted)
    .put("createdAt", createdAt).put("updatedAt", updatedAt)
    .put("version", version).put("deleted", deleted)

internal fun JSONObject.toSettingsEntity() = SettingsEntity(
    id = optString("id", "shop_settings"), shopName = optString("shopName", "ShopStock Mart"),
    shopAddress = optString("shopAddress"), shopPhone = optString("shopPhone"),
    vatNumber = optString("vatNumber"), defaultVatBps = optInt("defaultVatBps", 0),
    invoiceFooter = optString("invoiceFooter", "Thank you for your business!"),
    currencySymbol = optString("currencySymbol", "৳"), dateFormat = optString("dateFormat", "dd MMM yyyy"),
    language = optString("language", "en"), themeMode = optString("themeMode", "SYSTEM"),
    invoicePrefix = optString("invoicePrefix", "INV"), invoiceSequence = optLong("invoiceSequence", 1001L),
    receiptWidthMm = optInt("receiptWidthMm", 58), allowOverselling = optBoolean("allowOverselling", false),
    backupRetentionDays = optInt("backupRetentionDays", 30),
    onboardingCompleted = optBoolean("onboardingCompleted", false),
    createdAt = optString("createdAt", SyncClock.nowIso()), updatedAt = optString("updatedAt", SyncClock.nowIso()),
    version = optInt("version", 1), deleted = optBoolean("deleted", false), dirty = false
)
