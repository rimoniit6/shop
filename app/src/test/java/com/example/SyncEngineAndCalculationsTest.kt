package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.BarcodeAndChecksum
import com.example.core.SyncClock
import com.example.data.*
import com.example.sync.DriveClient
import com.example.sync.DriveSyncException
import com.example.sync.RemoteDriveFile
import com.example.sync.SyncEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Deterministic in-memory Fake Drive implementing appDataFolder semantics for sync tests.
 */
private class FakeDriveClient : DriveClient {
    override val modeLabel: String = "FAKE_DRIVE"
    private val files = linkedMapOf<String, Pair<String, String>>() // fileId -> (name, content)
    private var nextId = 1

    var onBeforeUpload: (suspend (remoteName: String) -> Unit)? = null
    var uploadCount = 0

    override suspend fun listFiles(): List<RemoteDriveFile> {
        return files.map { (id, pair) ->
            RemoteDriveFile(
                fileId = id,
                name = pair.first,
                checksum = BarcodeAndChecksum.sha256Hex(pair.second),
                modifiedTime = SyncClock.nowIso()
            )
        }
    }

    override suspend fun downloadFile(fileId: String): String {
        return files[fileId]?.second ?: error("FakeDrive missing fileId=$fileId")
    }

    override suspend fun uploadFile(
        existingFileId: String?,
        remoteName: String,
        content: String
    ): RemoteDriveFile {
        uploadCount++
        onBeforeUpload?.invoke(remoteName)
        val id = existingFileId ?: files.entries.firstOrNull { it.value.first == remoteName }?.key
            ?: "fake_${nextId++}"
        files[id] = remoteName to content
        return RemoteDriveFile(
            fileId = id,
            name = remoteName,
            checksum = BarcodeAndChecksum.sha256Hex(content),
            modifiedTime = SyncClock.nowIso()
        )
    }

    override suspend fun deleteFile(fileId: String) {
        files.remove(fileId)
    }

    fun putRaw(name: String, content: String): String {
        val id = files.entries.firstOrNull { it.value.first == name }?.key ?: "fake_${nextId++}"
        files[id] = name to content
        return id
    }

    fun getRawByName(name: String): String? =
        files.values.firstOrNull { it.first == name }?.second
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncEngineAndCalculationsTest {
    private lateinit var context: Context
    private lateinit var db: ShopDatabase
    private lateinit var fakeDrive: FakeDriveClient
    private var online = true

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = ShopDatabase.createInMemory(context)
        fakeDrive = FakeDriveClient()
        online = true
    }

    @After
    fun teardown() {
        db.close()
    }

    private fun newEngine(targetDb: ShopDatabase = db, scope: TestScope): SyncEngine {
        return SyncEngine(
            database = targetDb,
            driveClient = fakeDrive,
            isOnlineProvider = { online },
            scope = scope
        )
    }

    @Test
    fun offlineEditsThenReconnectSyncsCleanly() = runTest(UnconfinedTestDispatcher()) {
        val repo = ShopRepository(db)
        val engine = newEngine(scope = this)

        online = false
        val pid = repo.saveProduct(
            null, "Miniket Rice", "R-1", "8941100", null, "kg",
            6000L, 7500L, 20_000L, 5_000L, null, null, null
        ).getOrThrow()

        // While offline, sync fails gracefully and keeps pending queue intact
        val offlineRes = engine.syncNow()
        assertTrue(offlineRes.isFailure)
        assertTrue(offlineRes.exceptionOrNull() is DriveSyncException.NetworkUnavailable)
        assertTrue(db.shopDao().getAllSyncQueue().isNotEmpty())
        assertTrue(db.shopDao().getProductById(pid)!!.dirty)

        // Reconnect: sync uploads everything and clears dirty flags
        online = true
        val onlineRes = engine.syncNow()
        assertTrue(onlineRes.isSuccess)
        assertTrue(db.shopDao().getAllSyncQueue().isEmpty())
        assertFalse(db.shopDao().getProductById(pid)!!.dirty)
        assertNotNull(fakeDrive.getRawByName("products.json"))
    }

    @Test
    fun doubleSyncNeverDuplicatesRecords() = runTest(UnconfinedTestDispatcher()) {
        val repo = ShopRepository(db)
        val engine = newEngine(scope = this)

        repo.saveProduct(null, "Soybean Oil", "O-1", "111", null, "btl", 16000L, 18000L, 10_000L, 2_000L, null, null, null).getOrThrow()
        repo.saveCustomer(null, "Karim", "01711", "Dhaka", 5000L, 50000L, "").getOrThrow()

        assertTrue(engine.syncNow().isSuccess)
        assertTrue(engine.syncNow().isSuccess)

        assertEquals(1, db.shopDao().getAllProducts().size)
        assertEquals(1, db.shopDao().getAllCustomers().size)
        assertEquals(1, db.shopDao().getAllStockMovements().size)
    }

    @Test
    fun editDuringUploadPreservesDirtyFlagForNewVersion() = runTest(UnconfinedTestDispatcher()) {
        val repo = ShopRepository(db)
        val engine = newEngine(scope = this)

        val pid = repo.saveProduct(null, "Tea 400g", "T-1", "222", null, "pcs", 19000L, 22000L, 5_000L, 2_000L, null, null, null).getOrThrow()
        var mutated = false
        fakeDrive.onBeforeUpload = { remoteName ->
            if (remoteName == "products.json" && !mutated) {
                mutated = true
                // Owner edits the price while version 1 is in-flight!
                repo.saveProduct(pid, "Tea 400g", "T-1", "222", null, "pcs", 19000L, 25000L, 0L, 2_000L, null, null, null)
            }
        }

        engine.syncNow()
        assertTrue(mutated)
        val product = db.shopDao().getProductById(pid)!!
        assertEquals(2, product.version)
        assertEquals(25000L, product.sellingPricePaisa)
        // Because version 2 happened mid-upload, dirty flag MUST stay true until the next upload!
        assertTrue(product.dirty)
        assertTrue(db.shopDao().getAllSyncQueue().any { it.tableName == SyncTables.PRODUCTS && it.recordId == pid && it.recordVersion == 2 })
    }

    @Test
    fun conflictingEditsRecordConflictAndAllowResolution() = runTest(UnconfinedTestDispatcher()) {
        val repo = ShopRepository(db)
        val engine = newEngine(scope = this)

        val pid = repo.saveProduct(null, "Sugar", "S-1", "333", null, "kg", 11000L, 13000L, 10_000L, 2_000L, null, null, null).getOrThrow()
        val local = db.shopDao().getProductById(pid)!!

        // Remote has a newer version of the SAME product with a different selling price
        val remoteTime = SyncClock.monotonicNowIso(local.updatedAt, System.currentTimeMillis() + 60_000L)
        val remoteObj = JSONObject()
            .put("id", pid)
            .put("name", "Sugar Premium")
            .put("sku", "S-1")
            .put("barcode", "333")
            .put("unit", "kg")
            .put("purchasePricePaisa", 11000L)
            .put("sellingPricePaisa", 15000L)
            .put("minStockThousandths", 2000L)
            .put("createdAt", local.createdAt)
            .put("updatedAt", remoteTime)
            .put("version", local.version + 1)
            .put("deleted", false)
        val envelope = JSONObject()
            .put("version", 1)
            .put("lastUpdated", remoteTime)
            .put("records", org.json.JSONArray().put(remoteObj))
        fakeDrive.putRaw("products.json", envelope.toString())

        assertTrue(engine.syncNow().isSuccess)

        val conflicts = db.shopDao().getAllDriveFiles() // sanity
        assertNotNull(conflicts)
        val merged = db.shopDao().getProductById(pid)!!
        assertEquals("Sugar Premium", merged.name)
        assertEquals(15000L, merged.sellingPricePaisa)

        val unresolved = db.shopDao().getAllSyncQueue()
        assertTrue(unresolved.isEmpty())

        // Verify conflict row captured both sides
        var foundConflict: ConflictEntity? = null
        db.shopDao().observeUnresolvedConflicts().let { flow ->
            // Read directly via query helper
            val list = db.openHelper.readableDatabase.query("SELECT id, tableName, recordId, localSummary, remoteSummary, localJson, remoteJson, resolved, resolution, createdAt FROM conflicts WHERE resolved = 0")
            if (list.moveToFirst()) {
                foundConflict = ConflictEntity(
                    id = list.getString(0), tableName = list.getString(1), recordId = list.getString(2),
                    localSummary = list.getString(3), remoteSummary = list.getString(4),
                    localJson = list.getString(5), remoteJson = list.getString(6),
                    resolved = list.getInt(7) == 1, resolution = list.getString(8), createdAt = list.getString(9)
                )
            }
            list.close()
        }
        assertNotNull("Conflict row must be saved when dirty local differs from remote", foundConflict)
        engine.resolveConflict(foundConflict!!, keepLocal = true)
        val resolved = db.shopDao().getProductById(pid)!!
        assertEquals(13000L, resolved.sellingPricePaisa)
        assertTrue(resolved.version > remoteObj.getInt("version"))
    }

    @Test
    fun restoreThenSyncTombstonesAbsentRecordsAcrossTables() = runTest(UnconfinedTestDispatcher()) {
        val repo = ShopRepository(db)
        val engine = newEngine(scope = this)

        val p1 = repo.saveProduct(null, "Keep Me", "K-1", "1", null, "pcs", 1000L, 2000L, 5000L, 1000L, null, null, null).getOrThrow()
        val c1 = repo.saveCustomer(null, "Original Cust", "017", "", 0L, 0L, "").getOrThrow()
        assertTrue(engine.syncNow().isSuccess)

        val snapshotJson = engine.createFullSnapshotJson()
        val backupId = fakeDrive.putRaw("backups/2026-12-01.json", snapshotJson)
        val backupFile = RemoteDriveFile(backupId, "backups/2026-12-01.json", "abc", SyncClock.nowIso())

        // Add records AFTER the backup
        val p2 = repo.saveProduct(null, "Remove After Restore", "X-1", "2", null, "pcs", 1000L, 2000L, 5000L, 1000L, null, null, null).getOrThrow()
        val c2 = repo.saveCustomer(null, "Extra Cust", "018", "", 0L, 0L, "").getOrThrow()
        assertTrue(engine.syncNow().isSuccess)

        // Restore older backup
        val restoreRes = engine.restoreFromBackup(backupFile)
        assertTrue(restoreRes.isSuccess)
        assertFalse(db.shopDao().getProductById(p1)!!.deleted)
        assertTrue(db.shopDao().getProductById(p2)!!.deleted)
        assertFalse(db.shopDao().getCustomerById(c1)!!.deleted)
        assertTrue(db.shopDao().getCustomerById(c2)!!.deleted)

        // Push restored tombstones to Drive
        assertTrue(engine.syncNow().isSuccess)
        assertTrue(db.shopDao().getAllSyncQueue().isEmpty())
    }

    @Test
    fun reinstallAndPullRestoresDataAndSettingsWithoutDefaultOverwrite() = runTest(UnconfinedTestDispatcher()) {
        val repo1 = ShopRepository(db)
        val engine1 = newEngine(scope = this)

        repo1.updateSettings { it.copy(shopName = "Rimon General Store", invoiceSequence = 1525L, onboardingCompleted = true) }
        val p1 = repo1.saveProduct(null, "Milk 1L", "M-1", "555", null, "pcs", 8000L, 9500L, 12_000L, 3_000L, null, null, null).getOrThrow()
        val c1 = repo1.saveCustomer(null, "Nusrat", "019", "Uttara", 25000L, 200000L, "").getOrThrow()
        assertTrue(engine1.syncNow().isSuccess)

        // Simulate fresh reinstall: brand new empty DB with default un-onboarded settings
        val freshDb = ShopDatabase.createInMemory(context)
        try {
            freshDb.shopDao().upsertSettings(ShopRepository.defaultSettings(dirty = true))
            val engine2 = newEngine(targetDb = freshDb, scope = this)
            assertTrue(engine2.syncNow().isSuccess)

            assertEquals("Rimon General Store", freshDb.shopDao().getSettings()!!.shopName)
            assertEquals(1525L, freshDb.shopDao().getSettings()!!.invoiceSequence)
            assertNotNull(freshDb.shopDao().getProductById(p1))
            assertEquals(12_000L, freshDb.shopDao().getStockMovementById(freshDb.shopDao().getAllStockMovements().first().id)!!.quantityDeltaThousandths)
            assertNotNull(freshDb.shopDao().getCustomerById(c1))
        } finally {
            freshDb.close()
        }
    }

    @Test
    fun corruptedAndNewerSchemaFilesAreNeverOverwritten() = runTest(UnconfinedTestDispatcher()) {
        val engine = newEngine(scope = this)
        fakeDrive.putRaw("products.json", "{not valid json!!")
        val r1 = engine.syncNow()
        assertTrue(r1.isFailure)
        assertTrue(r1.exceptionOrNull() is DriveSyncException.CorruptedFile)
        assertEquals("{not valid json!!", fakeDrive.getRawByName("products.json"))

        fakeDrive.putRaw("products.json", """{"version": 99, "records": []}""")
        val r2 = engine.syncNow()
        assertTrue(r2.isFailure)
        assertTrue(r2.exceptionOrNull() is DriveSyncException.NewerSchema)
        assertEquals("""{"version": 99, "records": []}""", fakeDrive.getRawByName("products.json"))
    }

    @Test
    fun repositoryEndToEndStockDueCashSplitAndProfitMath() = runTest(UnconfinedTestDispatcher()) {
        val repo = ShopRepository(db)

        val pid = repo.saveProduct(null, "Rice", "R1", "111", null, "kg", 5000L, 10000L, 10_000L, 2_000L, null, null, null).getOrThrow()
        val cid = repo.saveCustomer(null, "Karim", "017", "", 0L, 100_000L, "").getOrThrow()
        val product = db.shopDao().getProductById(pid)!!

        // Sell 4kg @ ৳100 = ৳400, VAT 10% = ৳40, Total = ৳440.
        // Split payment: Cash ৳200 + bKash ৳140 = ৳340 paid, ৳100 due.
        val sale = repo.completeSale(
            cartItems = listOf(CartItem(product, 4_000L, 10000L)),
            customerId = cid,
            invoiceDiscountPaisa = 0L,
            vatBps = 1000,
            paymentMethod = PaymentMethods.SPLIT,
            paidAmountPaisa = 34000L,
            splitBreakdownJson = """{"cash":"200","digital":"140"}"""
        ).getOrThrow()

        // Expense: ৳50 cash
        repo.saveExpense("TRANSPORT", "Rickshaw", 5000L, SyncClock.todayKey(), PaymentMethods.CASH, "NONE", null, "").getOrThrow()

        // Verify stock = 10 - 4 = 6kg
        assertEquals(6_000L, db.shopDao().getProductStockThousandths(pid))

        // Verify cash in hand = Cash in (200) - Cash expense (50) = 150 (NOT 340 - 50!)
        val cashInHand = ShopCalculations.calculateCashInHandPaisa(db.shopDao().getAllPayments(), db.shopDao().getAllExpenses())
        assertEquals(15000L, cashInHand)

        // Verify customer due = 440 - 340 = 100
        val due = ShopCalculations.calculateCustomerDue(db.shopDao().getCustomerById(cid)!!, db.shopDao().getAllSales(), db.shopDao().getAllPayments())
        assertEquals(10000L, due.duePaisa)

        // Verify profit = Sales ex-VAT (400) - COGS (4*50=200) - Expense (50) = 150 (VAT 40 excluded!)
        val pnl = ShopCalculations.calculateProfitAndLoss(db.shopDao().getAllSales(), db.shopDao().getAllSaleItems(), db.shopDao().getAllExpenses())
        assertEquals(15000L, pnl.netProfitPaisa)
        assertEquals(4000L, pnl.vatCollectedPaisa)

        // Partial return of 1kg with cash refund (৳110 incl VAT), THEN void remaining sale.
        val saleItemId = db.shopDao().getSaleItemsBySaleId(sale.id).first().id
        repo.returnSaleItem(sale.id, saleItemId, 1_000L, restock = true, refundMethod = PaymentMethods.CASH).getOrThrow()
        repo.voidSale(sale.id, restock = true).getOrThrow()

        // All 10kg must be back in stock (6 + 1 + 3 = 10)
        assertEquals(10_000L, db.shopDao().getProductStockThousandths(pid))
        // Customer due must be 0 after void (and total refunded must equal total paid ৳340, never over-refunded!)
        val finalDue = ShopCalculations.calculateCustomerDue(db.shopDao().getCustomerById(cid)!!, db.shopDao().getAllSales(), db.shopDao().getAllPayments())
        assertEquals(0L, finalDue.duePaisa)
        val totalOut = db.shopDao().getAllPayments().filter { it.refId == sale.id && it.direction == "OUT" }.sumOf { it.amountPaisa }
        assertEquals(34000L, totalOut)
    }
}
