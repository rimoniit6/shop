package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.SyncStatusKind
import com.example.l10n.LocalStrings
import com.example.l10n.stringsFor
import com.example.ui.components.OfflineBanner
import com.example.ui.components.SyncStatusPill
import com.example.ui.screens.*
import com.example.ui.theme.ShopStockTheme

private enum class MainTab { DASHBOARD, PRODUCTS, SALES, REPORTS, SETTINGS }
private enum class SubScreen { NONE, PURCHASES, CUSTOMERS, EXPENSES, CONFLICTS }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appContainer = (application as ShopStockApplication).container

        setContent {
            val vm: ShopStockViewModel = viewModel(factory = ShopStockViewModel.factory(appContainer))
            val settings by vm.settings.collectAsStateWithLifecycle()
            val syncStatus by vm.syncStatus.collectAsStateWithLifecycle()
            val pinEnabled by vm.pinEnabled.collectAsStateWithLifecycle()
            val isUnlocked by vm.isUnlocked.collectAsStateWithLifecycle()
            val pinError by vm.pinError.collectAsStateWithLifecycle()

            val strings = remember(settings.language) { stringsFor(settings.language) }

            CompositionLocalProvider(LocalStrings provides strings) {
                ShopStockTheme(themeMode = settings.themeMode, language = settings.language) {
                    when {
                        !settings.onboardingCompleted -> {
                            OnboardingScreen(
                                settings = settings,
                                onLanguageChange = vm::setLanguage,
                                onComplete = vm::completeOnboarding
                            )
                        }
                        pinEnabled && !isUnlocked -> {
                            PinLockScreen(
                                errorState = pinError,
                                onSubmitPin = vm::verifyPinAttempt
                            )
                        }
                        else -> {
                            ShopStockShell(vm = vm, syncStatus = syncStatus)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShopStockShell(
    vm: ShopStockViewModel,
    syncStatus: com.example.data.SyncStatusState
) {
    val s = LocalStrings.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val dashboard by vm.dashboard.collectAsStateWithLifecycle()
    val products by vm.products.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val movements by vm.stockMovements.collectAsStateWithLifecycle()
    val customers by vm.customers.collectAsStateWithLifecycle()
    val suppliers by vm.suppliers.collectAsStateWithLifecycle()
    val sales by vm.sales.collectAsStateWithLifecycle()
    val saleItems by vm.saleItemsRaw.collectAsStateWithLifecycle()
    val purchases by vm.purchases.collectAsStateWithLifecycle()
    val payments by vm.payments.collectAsStateWithLifecycle()
    val expenses by vm.expenses.collectAsStateWithLifecycle()
    val conflicts by vm.conflicts.collectAsStateWithLifecycle()
    val backups by vm.backups.collectAsStateWithLifecycle()
    val cart by vm.cart.collectAsStateWithLifecycle()
    val pinEnabled by vm.pinEnabled.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(MainTab.DASHBOARD) }
    var subScreen by remember { mutableStateOf(SubScreen.NONE) }
    var productInitialFilter by remember { mutableStateOf("ALL") }
    var showSyncDetailsDialog by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        vm.toast.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }

    // Secondary module screens take over with BackHandler
    when (subScreen) {
        SubScreen.PURCHASES -> {
            PurchasesScreen(
                purchases = purchases,
                suppliers = suppliers,
                products = products,
                settings = settings,
                onBack = { subScreen = SubScreen.NONE },
                onCreatePurchase = vm::createPurchase,
                onReturnPurchaseItem = vm::returnPurchaseItem,
                onSaveSupplier = vm::saveSupplier,
                onPaySupplier = vm::paySupplier
            )
            return
        }
        SubScreen.CUSTOMERS -> {
            CustomersScreen(
                customers = customers,
                sales = sales,
                payments = payments,
                settings = settings,
                exportService = vm.exportService,
                onBack = { subScreen = SubScreen.NONE },
                onSaveCustomer = vm::saveCustomer,
                onDeleteCustomer = vm::deleteCustomer,
                onCollectPayment = vm::collectCustomerPayment
            )
            return
        }
        SubScreen.EXPENSES -> {
            ExpensesScreen(
                expenses = expenses,
                settings = settings,
                onBack = { subScreen = SubScreen.NONE },
                onSaveExpense = vm::saveExpense,
                onDeleteExpense = vm::deleteExpense
            )
            return
        }
        SubScreen.CONFLICTS -> {
            ConflictsScreen(
                conflicts = conflicts,
                onBack = { subScreen = SubScreen.NONE },
                onResolve = vm::resolveConflict,
                onSimulateConflict = vm::simulateConflict
            )
            return
        }
        SubScreen.NONE -> Unit
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        val navItems = listOf(
            Triple(MainTab.DASHBOARD, s.navDashboard, Icons.Filled.Dashboard to Icons.Outlined.Dashboard),
            Triple(MainTab.PRODUCTS, s.navProducts, Icons.Filled.Inventory2 to Icons.Outlined.Inventory2),
            Triple(MainTab.SALES, s.navSales, Icons.Filled.PointOfSale to Icons.Outlined.PointOfSale),
            Triple(MainTab.REPORTS, s.navReports, Icons.Filled.BarChart to Icons.Outlined.BarChart),
            Triple(MainTab.SETTINGS, s.navSettings, Icons.Filled.Settings to Icons.Outlined.Settings)
        )

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Text(
                                text = when (currentTab) {
                                    MainTab.DASHBOARD -> s.appName
                                    MainTab.PRODUCTS -> s.productsTitle
                                    MainTab.SALES -> s.navSales
                                    MainTab.REPORTS -> s.navReports
                                    MainTab.SETTINGS -> s.navSettings
                                },
                                fontWeight = FontWeight.Bold
                            )
                        },
                        actions = {
                            SyncStatusPill(
                                status = syncStatus,
                                onClick = { showSyncDetailsDialog = true },
                                modifier = Modifier.padding(end = 8.dp)
                            )
                        }
                    )
                    OfflineBanner(
                        visible = syncStatus.kind == SyncStatusKind.OFFLINE,
                        pendingCount = syncStatus.pendingCount
                    )
                }
            },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar {
                        navItems.forEach { (tab, label, icons) ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    if (tab != MainTab.PRODUCTS) productInitialFilter = "ALL"
                                    currentTab = tab
                                },
                                icon = {
                                    Icon(
                                        if (selected) icons.first else icons.second,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label, maxLines = 1) },
                                modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail {
                        navItems.forEach { (tab, label, icons) ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    if (tab != MainTab.PRODUCTS) productInitialFilter = "ALL"
                                    currentTab = tab
                                },
                                icon = { Icon(if (selected) icons.first else icons.second, contentDescription = label) },
                                label = { Text(label) }
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    when (currentTab) {
                        MainTab.DASHBOARD -> DashboardScreen(
                            dashboard = dashboard,
                            settings = settings,
                            onNewSale = { currentTab = MainTab.SALES },
                            onAddProduct = { productInitialFilter = "ALL"; currentTab = MainTab.PRODUCTS },
                            onOpenPurchases = { subScreen = SubScreen.PURCHASES },
                            onOpenExpenses = { subScreen = SubScreen.EXPENSES },
                            onOpenCustomers = { subScreen = SubScreen.CUSTOMERS },
                            onOpenConflicts = { subScreen = SubScreen.CONFLICTS },
                            onOpenLowStock = { productInitialFilter = "LOW"; currentTab = MainTab.PRODUCTS }
                        )
                        MainTab.PRODUCTS -> ProductsScreen(
                            products = products,
                            categories = categories,
                            suppliers = suppliers,
                            movements = movements,
                            settings = settings,
                            exportService = vm.exportService,
                            initialFilter = productInitialFilter,
                            onSaveProduct = vm::saveProduct,
                            onDeleteProduct = vm::deleteProduct,
                            onAdjustStock = vm::adjustStock,
                            onExportCsv = vm::exportProductsCsv,
                            onImportCsv = vm::importProductsCsv,
                            onAddCategory = vm::saveCategory
                        )
                        MainTab.SALES -> SalesPosScreen(
                            products = products,
                            customers = customers,
                            sales = sales,
                            cart = cart,
                            settings = settings,
                            onAddToCart = vm::addToCart,
                            onUpdateCartItem = vm::updateCartItem,
                            onClearCart = vm::clearCart,
                            onCheckout = vm::checkoutSale,
                            onResumeHeld = vm::resumeHeldSale,
                            onVoidSale = vm::voidSale,
                            onReturnItem = vm::returnSaleItem,
                            onSharePdf = vm::shareInvoicePdf
                        )
                        MainTab.REPORTS -> ReportsScreen(
                            products = products,
                            sales = sales,
                            saleItems = saleItems,
                            customers = customers,
                            expenses = expenses,
                            settings = settings,
                            onExportPnlPdf = vm::sharePnlPdf
                        )
                        MainTab.SETTINGS -> SettingsScreen(
                            settings = settings,
                            syncStatus = syncStatus,
                            conflictCount = conflicts.size,
                            pinEnabled = pinEnabled,
                            backups = backups,
                            onLanguageChange = vm::setLanguage,
                            onThemeChange = vm::setThemeMode,
                            onUpdateSettings = vm::updateShopSettings,
                            onSyncNow = vm::triggerSyncNow,
                            onOpenConflicts = { subScreen = SubScreen.CONFLICTS },
                            onSetPin = vm::setPin,
                            onRemovePin = vm::removePin,
                            onRestoreBackup = vm::restoreBackup,
                            onExportZip = vm::exportZipBackup,
                            onImportZip = vm::importZipBackup,
                            onReplayOnboarding = vm::replayOnboarding
                        )
                    }
                }
            }
        }
    }

    if (showSyncDetailsDialog) {
        AlertDialog(
            onDismissRequest = { showSyncDetailsDialog = false },
            title = { Text(s.googleDriveSync) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${s.pendingChanges}: ${syncStatus.pendingCount}")
                    Text("Mode: ${syncStatus.driveMode}")
                    if (!syncStatus.errorMessage.isNullOrBlank()) {
                        Text(syncStatus.errorMessage!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = { vm.triggerSyncNow(); showSyncDetailsDialog = false }) {
                    Text(s.syncNow)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSyncDetailsDialog = false }) { Text(s.close) }
            }
        )
    }
}
