package com.example

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.MoneyMath
import com.example.core.PinSecurity
import com.example.data.*
import com.example.sync.RemoteDriveFile
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.json.JSONObject

class ShopStockViewModel(private val container: AppContainer) : ViewModel() {
    val repo = container.repository
    val syncEngine = container.syncEngine
    val exportService = container.exportService

    val settings: StateFlow<SettingsEntity> = repo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ShopRepository.defaultSettings())

    val categories: StateFlow<List<CategoryEntity>> = repo.categories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val products: StateFlow<List<ProductWithStock>> = repo.productsWithStock
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val stockMovements: StateFlow<List<StockMovementEntity>> = repo.stockMovements
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val customers: StateFlow<List<CustomerWithDue>> = repo.customersWithDue
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val suppliers: StateFlow<List<SupplierWithDue>> = repo.suppliersWithDue
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sales: StateFlow<List<SaleWithItems>> = repo.salesWithItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val saleItemsRaw: StateFlow<List<SaleItemEntity>> = repo.saleItemsRaw
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val purchases: StateFlow<List<PurchaseWithItems>> = repo.purchasesWithItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val payments: StateFlow<List<PaymentEntity>> = repo.payments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val expenses: StateFlow<List<ExpenseEntity>> = repo.expenses
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val conflicts: StateFlow<List<ConflictEntity>> = repo.unresolvedConflicts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val dashboard: StateFlow<DashboardSnapshot> = repo.observeDashboard()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DashboardSnapshot())

    val syncStatus: StateFlow<SyncStatusState> = syncEngine.status

    // Toast / Snackbar messages
    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toast: SharedFlow<String> = _toast.asSharedFlow()

    // PIN Lock state
    private val _pinEnabled = MutableStateFlow(false)
    val pinEnabled: StateFlow<Boolean> = _pinEnabled.asStateFlow()

    private val _isUnlocked = MutableStateFlow(true)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    private val _pinError = MutableStateFlow<String?>(null)
    val pinError: StateFlow<String?> = _pinError.asStateFlow()

    private var failedPinAttempts = 0
    private var pinLockedUntilMs = 0L

    // Available Drive backups
    private val _backups = MutableStateFlow<List<RemoteDriveFile>>(emptyList())
    val backups: StateFlow<List<RemoteDriveFile>> = _backups.asStateFlow()

    // POS Cart state
    private val _cart = MutableStateFlow<List<CartItem>>(emptyList())
    val cart: StateFlow<List<CartItem>> = _cart.asStateFlow()

    private val _resumingSaleId = MutableStateFlow<String?>(null)
    val resumingSaleId: StateFlow<String?> = _resumingSaleId.asStateFlow()

    init {
        viewModelScope.launch {
            val hash = repo.getMeta("pin_hash")
            val enabled = !hash.isNullOrBlank()
            _pinEnabled.value = enabled
            _isUnlocked.value = !enabled
            refreshBackups()
        }
    }

    fun showToast(msg: String) {
        _toast.tryEmit(msg)
    }

    // --- PIN Lock ---
    fun setPin(newPin: String) {
        if (newPin.length != 4 || !newPin.all { it.isDigit() }) {
            showToast("PIN must be 4 digits")
            return
        }
        viewModelScope.launch {
            val salt = PinSecurity.generateSaltHex()
            val hash = PinSecurity.hashPin(newPin, salt)
            repo.setMeta("pin_salt", salt)
            repo.setMeta("pin_hash", hash)
            _pinEnabled.value = true
            _isUnlocked.value = true
            showToast("PIN lock enabled")
        }
    }

    fun removePin() {
        viewModelScope.launch {
            repo.deleteMeta("pin_salt")
            repo.deleteMeta("pin_hash")
            _pinEnabled.value = false
            _isUnlocked.value = true
            failedPinAttempts = 0
            pinLockedUntilMs = 0L
            showToast("PIN lock removed")
        }
    }

    fun verifyPinAttempt(pin: String) {
        if (PinSecurity.isLockedOut(failedPinAttempts, pinLockedUntilMs)) {
            _pinError.value = "LOCKED"
            return
        }
        viewModelScope.launch {
            val salt = repo.getMeta("pin_salt").orEmpty()
            val hash = repo.getMeta("pin_hash").orEmpty()
            if (PinSecurity.verifyPin(pin, salt, hash)) {
                failedPinAttempts = 0
                pinLockedUntilMs = 0L
                _pinError.value = null
                _isUnlocked.value = true
            } else {
                failedPinAttempts++
                pinLockedUntilMs = PinSecurity.nextLockoutUntil(failedPinAttempts)
                _pinError.value = if (PinSecurity.isLockedOut(failedPinAttempts, pinLockedUntilMs)) "LOCKED" else "WRONG"
            }
        }
    }

    // --- Settings & Onboarding ---
    fun completeOnboarding(shopName: String, shopPhone: String, shopAddress: String, language: String) {
        viewModelScope.launch {
            repo.updateSettings {
                it.copy(
                    shopName = shopName.trim().ifEmpty { it.shopName },
                    shopPhone = shopPhone.trim(),
                    shopAddress = shopAddress.trim(),
                    language = language,
                    onboardingCompleted = true
                )
            }
        }
    }

    fun replayOnboarding() {
        viewModelScope.launch {
            repo.updateSettings { it.copy(onboardingCompleted = false) }
        }
    }

    fun setLanguage(lang: String) {
        viewModelScope.launch { repo.updateSettings { it.copy(language = lang) } }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch { repo.updateSettings { it.copy(themeMode = mode) } }
    }

    fun updateShopSettings(transform: (SettingsEntity) -> SettingsEntity) {
        viewModelScope.launch {
            repo.updateSettings(transform)
            showToast("Settings saved")
        }
    }

    // --- Sync & Backups ---
    fun triggerSyncNow() {
        viewModelScope.launch {
            val res = syncEngine.syncNow()
            if (res.isSuccess) {
                refreshBackups()
                showToast("Sync complete")
            } else {
                showToast(res.exceptionOrNull()?.message ?: "Sync failed")
            }
        }
    }

    fun refreshBackups() {
        viewModelScope.launch {
            _backups.value = syncEngine.listAvailableBackups()
        }
    }

    fun restoreBackup(file: RemoteDriveFile) {
        viewModelScope.launch {
            val res = syncEngine.restoreFromBackup(file)
            if (res.isSuccess) {
                showToast("Backup restored safely")
                refreshBackups()
            } else {
                showToast(res.exceptionOrNull()?.message ?: "Restore failed")
            }
        }
    }

    fun exportZipBackup() {
        viewModelScope.launch {
            runCatching {
                val json = syncEngine.createFullSnapshotJson()
                val zip = exportService.exportBackupZip(json)
                exportService.shareFile(zip, "application/zip", "Export ShopStock Backup")
            }.onFailure {
                showToast(it.message ?: "Export failed")
            }
        }
    }

    fun importZipBackup(uri: Uri) {
        viewModelScope.launch {
            exportService.readSnapshotJsonFromZip(uri).onSuccess { json ->
                runCatching {
                    syncEngine.restoreSnapshotJson(JSONObject(json))
                    showToast("ZIP backup imported")
                }.onFailure {
                    showToast("Invalid backup JSON: ${it.message}")
                }
            }.onFailure {
                showToast(it.message ?: "Failed to read ZIP")
            }
        }
    }

    fun resolveConflict(conflict: ConflictEntity, keepLocal: Boolean) {
        viewModelScope.launch {
            syncEngine.resolveConflict(conflict, keepLocal)
            showToast(if (keepLocal) "Kept local version" else "Kept remote version")
        }
    }

    fun simulateConflict() {
        viewModelScope.launch {
            syncEngine.createSampleConflictForTesting()
            showToast("Sample conflict created for review")
        }
    }

    // --- Products ---
    fun saveCategory(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            repo.saveCategory(name)
            showToast("Category added")
        }
    }

    fun saveProduct(
        existingId: String?,
        name: String,
        sku: String,
        barcode: String,
        categoryId: String?,
        unit: String,
        purchasePricePaisa: Long,
        sellingPricePaisa: Long,
        openingQtyThousandths: Long,
        minStockThousandths: Long,
        supplierId: String?,
        imageUri: String?,
        expiryDate: String?,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            repo.saveProduct(
                existingId = existingId, name = name, sku = sku, barcode = barcode,
                categoryId = categoryId, unit = unit,
                purchasePricePaisa = purchasePricePaisa, sellingPricePaisa = sellingPricePaisa,
                openingQtyThousandths = openingQtyThousandths, minStockThousandths = minStockThousandths,
                supplierId = supplierId, imageUri = imageUri, expiryDate = expiryDate
            ).onSuccess {
                showToast("Product saved")
                onDone()
            }.onFailure {
                showToast(it.message ?: "Failed to save product")
            }
        }
    }

    fun deleteProduct(id: String) {
        viewModelScope.launch {
            repo.deleteProduct(id)
            showToast("Product removed")
        }
    }

    fun adjustStock(productId: String, type: String, deltaThousandths: Long, reason: String) {
        viewModelScope.launch {
            repo.adjustStock(productId, type, deltaThousandths, reason)
                .onSuccess { showToast("Stock updated") }
                .onFailure { showToast(it.message ?: "Failed to update stock") }
        }
    }

    fun exportProductsCsv() {
        viewModelScope.launch {
            runCatching {
                val csv = exportService.exportProductsCsv(products.value)
                exportService.shareFile(csv, "text/csv", "Export Products CSV")
            }.onFailure { showToast(it.message ?: "Export failed") }
        }
    }

    fun importProductsCsv(rows: List<CsvImportPreviewRow>, onDone: () -> Unit) {
        viewModelScope.launch {
            repo.importProductsCsv(rows).onSuccess { count ->
                showToast("Imported $count products")
                onDone()
            }.onFailure {
                showToast(it.message ?: "Import failed")
            }
        }
    }

    // --- POS Cart ---
    fun addToCart(pws: ProductWithStock) {
        val current = _cart.value.toMutableList()
        val idx = current.indexOfFirst { it.product.id == pws.product.id }
        if (idx >= 0) {
            val item = current[idx]
            current[idx] = item.copy(qtyThousandths = item.qtyThousandths + MoneyMath.QTY_SCALE)
        } else {
            current.add(
                CartItem(
                    product = pws.product,
                    qtyThousandths = MoneyMath.QTY_SCALE,
                    unitPricePaisa = pws.product.sellingPricePaisa,
                    availableStockThousandths = pws.stockThousandths
                )
            )
        }
        _cart.value = current
    }

    fun updateCartItem(productId: String, qtyThousandths: Long, unitPricePaisa: Long, itemDiscountPaisa: Long) {
        val current = _cart.value.toMutableList()
        if (qtyThousandths <= 0L) {
            current.removeAll { it.product.id == productId }
        } else {
            val idx = current.indexOfFirst { it.product.id == productId }
            if (idx >= 0) {
                current[idx] = current[idx].copy(
                    qtyThousandths = qtyThousandths,
                    unitPricePaisa = maxOf(0L, unitPricePaisa),
                    itemDiscountPaisa = maxOf(0L, itemDiscountPaisa)
                )
            }
        }
        _cart.value = current
    }

    fun clearCart() {
        _cart.value = emptyList()
        _resumingSaleId.value = null
    }

    fun resumeHeldSale(saleWithItems: SaleWithItems) {
        val prodMap = products.value.associateBy { it.product.id }
        _cart.value = saleWithItems.items.mapNotNull { si ->
            val pws = prodMap[si.productId] ?: return@mapNotNull null
            CartItem(
                product = pws.product,
                qtyThousandths = si.qtyThousandths,
                unitPricePaisa = si.unitPricePaisa,
                itemDiscountPaisa = si.itemDiscountPaisa,
                availableStockThousandths = pws.stockThousandths
            )
        }
        _resumingSaleId.value = saleWithItems.sale.id
        showToast("Resumed ${saleWithItems.sale.invoiceNumber}")
    }

    fun checkoutSale(
        customerId: String?,
        invoiceDiscountPaisa: Long,
        vatBps: Int,
        paymentMethod: String,
        paidAmountPaisa: Long,
        splitBreakdownJson: String = "",
        notes: String = "",
        holdOnly: Boolean = false,
        onComplete: (SaleEntity) -> Unit = {}
    ) {
        val items = _cart.value
        val resuming = _resumingSaleId.value
        viewModelScope.launch {
            repo.completeSale(
                cartItems = items,
                customerId = customerId,
                invoiceDiscountPaisa = invoiceDiscountPaisa,
                vatBps = vatBps,
                paymentMethod = paymentMethod,
                paidAmountPaisa = paidAmountPaisa,
                splitBreakdownJson = splitBreakdownJson,
                notes = notes,
                holdOnly = holdOnly,
                resumingSaleId = resuming
            ).onSuccess { sale ->
                clearCart()
                showToast(if (holdOnly) "Bill held" else "Saved ${sale.invoiceNumber}")
                onComplete(sale)
            }.onFailure {
                showToast(it.message ?: "Checkout failed")
            }
        }
    }

    fun voidSale(saleId: String, restock: Boolean) {
        viewModelScope.launch {
            repo.voidSale(saleId, restock)
                .onSuccess { showToast("Sale voided") }
                .onFailure { showToast(it.message ?: "Void failed") }
        }
    }

    fun returnSaleItem(saleId: String, saleItemId: String, returnQtyThousandths: Long, restock: Boolean, refundMethod: String) {
        viewModelScope.launch {
            repo.returnSaleItem(saleId, saleItemId, returnQtyThousandths, restock, refundMethod)
                .onSuccess { showToast("Return recorded") }
                .onFailure { showToast(it.message ?: "Return failed") }
        }
    }

    fun shareInvoicePdf(saleWithItems: SaleWithItems) {
        viewModelScope.launch {
            runCatching {
                val pdf = exportService.generateInvoicePdf(saleWithItems, settings.value)
                exportService.shareFile(pdf, "application/pdf", "Share Invoice ${saleWithItems.sale.invoiceNumber}")
            }.onFailure { showToast(it.message ?: "PDF error") }
        }
    }

    fun sharePnlPdf(report: ProfitAndLossReport, periodLabel: String) {
        viewModelScope.launch {
            runCatching {
                val pdf = exportService.generateProfitLossPdf(report, periodLabel, settings.value)
                exportService.shareFile(pdf, "application/pdf", "Share P&L Report")
            }.onFailure { showToast(it.message ?: "PDF error") }
        }
    }

    // --- Customers & Dues ---
    fun saveCustomer(
        existingId: String?,
        name: String,
        phone: String,
        address: String,
        openingBalancePaisa: Long,
        creditLimitPaisa: Long,
        notes: String,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            repo.saveCustomer(existingId, name, phone, address, openingBalancePaisa, creditLimitPaisa, notes)
                .onSuccess { showToast("Customer saved"); onDone() }
                .onFailure { showToast(it.message ?: "Error saving customer") }
        }
    }

    fun deleteCustomer(id: String) {
        viewModelScope.launch { repo.deleteCustomer(id); showToast("Customer deleted") }
    }

    fun collectCustomerPayment(customerId: String, amountPaisa: Long, method: String, notes: String) {
        viewModelScope.launch {
            repo.recordCustomerPayment(customerId, amountPaisa, method, notes)
                .onSuccess { showToast("Payment collected") }
                .onFailure { showToast(it.message ?: "Failed") }
        }
    }

    // --- Suppliers & Purchases ---
    fun saveSupplier(existingId: String?, name: String, phone: String, address: String, openingBalancePaisa: Long, notes: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            repo.saveSupplier(existingId, name, phone, address, openingBalancePaisa, notes)
                .onSuccess { showToast("Supplier saved"); onDone() }
                .onFailure { showToast(it.message ?: "Failed") }
        }
    }

    fun paySupplier(supplierId: String, amountPaisa: Long, method: String, notes: String) {
        viewModelScope.launch {
            repo.recordSupplierPayment(supplierId, amountPaisa, method, notes)
                .onSuccess { showToast("Supplier payment recorded") }
                .onFailure { showToast(it.message ?: "Failed") }
        }
    }

    fun createPurchase(
        supplierId: String?,
        productId: String,
        qtyThousandths: Long,
        unitCostPaisa: Long,
        taxPaisa: Long,
        shippingPaisa: Long,
        paidPaisa: Long,
        dueDate: String?,
        method: String,
        notes: String,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            repo.createPurchase(supplierId, productId, qtyThousandths, unitCostPaisa, taxPaisa, shippingPaisa, paidPaisa, dueDate, method, notes)
                .onSuccess { showToast("Purchase saved & stock added"); onDone() }
                .onFailure { showToast(it.message ?: "Failed") }
        }
    }

    fun returnPurchaseItem(purchaseId: String, purchaseItemId: String, qtyThousandths: Long) {
        viewModelScope.launch {
            repo.returnPurchaseItem(purchaseId, purchaseItemId, qtyThousandths)
                .onSuccess { showToast("Purchase return recorded") }
                .onFailure { showToast(it.message ?: "Failed") }
        }
    }

    // --- Expenses ---
    fun saveExpense(category: String, title: String, amountPaisa: Long, expenseDate: String, method: String, recurring: String, receiptUri: String?, notes: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            repo.saveExpense(category, title, amountPaisa, expenseDate, method, recurring, receiptUri, notes)
                .onSuccess { showToast("Expense added"); onDone() }
                .onFailure { showToast(it.message ?: "Failed") }
        }
    }

    fun deleteExpense(id: String) {
        viewModelScope.launch { repo.deleteExpense(id); showToast("Expense removed") }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return ShopStockViewModel(container) as T
                }
            }
    }
}
