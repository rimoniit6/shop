package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.core.MoneyMath
import com.example.core.SyncClock
import com.example.data.*
import com.example.l10n.LocalStrings
import com.example.services.ExportService
import com.example.ui.components.BarcodeCanvasView
import com.example.ui.components.ConfirmDestructiveDialog
import com.example.ui.components.EmptyStateCard
import com.example.ui.theme.*

@Composable
fun ProductsScreen(
    products: List<ProductWithStock>,
    categories: List<CategoryEntity>,
    suppliers: List<SupplierWithDue>,
    movements: List<StockMovementEntity>,
    settings: SettingsEntity,
    exportService: ExportService,
    initialFilter: String = "ALL",
    onSaveProduct: (
        existingId: String?, name: String, sku: String, barcode: String,
        categoryId: String?, unit: String, buyPaisa: Long, sellPaisa: Long,
        openingQty: Long, minStock: Long, supplierId: String?, imageUri: String?, expiryDate: String?,
        onDone: () -> Unit
    ) -> Unit,
    onDeleteProduct: (String) -> Unit,
    onAdjustStock: (productId: String, type: String, delta: Long, reason: String) -> Unit,
    onExportCsv: () -> Unit,
    onImportCsv: (List<CsvImportPreviewRow>, () -> Unit) -> Unit,
    onAddCategory: (String) -> Unit
) {
    val s = LocalStrings.current
    val bn = settings.language == "bn"
    val cur = settings.currencySymbol
    val context = LocalContext.current

    var query by remember { mutableStateOf("") }
    var filter by remember(initialFilter) { mutableStateOf(initialFilter) }
    var editingProduct by remember { mutableStateOf<ProductWithStock?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var adjustingProduct by remember { mutableStateOf<ProductWithStock?>(null) }
    var barcodeProduct by remember { mutableStateOf<ProductWithStock?>(null) }
    var historyProduct by remember { mutableStateOf<ProductWithStock?>(null) }
    var deletingProduct by remember { mutableStateOf<ProductWithStock?>(null) }
    var showCsvPreview by remember { mutableStateOf<List<CsvImportPreviewRow>?>(null) }
    var showAddCategoryDialog by remember { mutableStateOf(false) }

    val csvPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText().orEmpty()
                showCsvPreview = exportService.parseProductsCsvPreview(text)
            }
        }
    }

    val soonExpiry = remember { SyncClock.todayKey(System.currentTimeMillis() + 30L * 86_400_000L) }
    val filtered = remember(products, query, filter) {
        products.filter { pws ->
            val matchesQuery = query.isBlank() ||
                pws.product.name.contains(query, ignoreCase = true) ||
                pws.product.sku.contains(query, ignoreCase = true) ||
                pws.product.barcode.contains(query, ignoreCase = true)
            val matchesFilter = when (filter) {
                "LOW" -> pws.isLowStock
                "OUT" -> pws.isOutOfStock
                "EXP" -> !pws.product.expiryDate.isNullOrBlank() && pws.product.expiryDate <= soonExpiry
                else -> true
            }
            matchesQuery && matchesFilter
        }
    }

    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { editingProduct = null; showAddDialog = true },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text(s.addProduct) },
                modifier = Modifier.testTag("add_product_fab")
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            // Search & CSV actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(s.searchProducts, maxLines = 1) },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Clear, contentDescription = "Clear") }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).testTag("products_search_input")
                )
                IconButton(onClick = { csvPicker.launch("text/*") }) {
                    Icon(Icons.Outlined.FileUpload, contentDescription = s.importCsv)
                }
                IconButton(onClick = onExportCsv) {
                    Icon(Icons.Outlined.FileDownload, contentDescription = s.exportCsv)
                }
            }

            // Filter Chips
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val filters = listOf(
                    "ALL" to s.filterAll,
                    "LOW" to s.filterLow,
                    "OUT" to s.filterOut,
                    "EXP" to s.filterExpiring
                )
                items(filters) { (key, label) ->
                    FilterChip(
                        selected = filter == key,
                        onClick = { filter = key },
                        label = { Text(label) }
                    )
                }
                item {
                    AssistChip(
                        onClick = { showAddCategoryDialog = true },
                        leadingIcon = { Icon(Icons.Outlined.Category, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("+ ${s.category}") }
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            if (filtered.isEmpty()) {
                EmptyStateCard(s.emptyListTitle, Icons.Outlined.Inventory2)
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filtered, key = { it.product.id }) { pws ->
                        ProductRowCard(
                            pws = pws,
                            currencySymbol = cur,
                            bengaliDigits = bn,
                            onEdit = { editingProduct = pws; showAddDialog = true },
                            onAdjust = { adjustingProduct = pws },
                            onBarcode = { barcodeProduct = pws },
                            onHistory = { historyProduct = pws },
                            onDelete = { deletingProduct = pws }
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        ProductEditorDialog(
            initial = editingProduct,
            categories = categories,
            suppliers = suppliers,
            onDismiss = { showAddDialog = false },
            onSave = { name, sku, barcode, catId, unit, buy, sell, openQty, minStock, supId, imgUri, exp ->
                onSaveProduct(
                    editingProduct?.product?.id, name, sku, barcode, catId, unit,
                    buy, sell, openQty, minStock, supId, imgUri, exp
                ) { showAddDialog = false }
            }
        )
    }

    if (showAddCategoryDialog) {
        var catName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddCategoryDialog = false },
            title = { Text(s.category) },
            text = {
                OutlinedTextField(
                    value = catName,
                    onValueChange = { catName = it },
                    label = { Text(s.category) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = { onAddCategory(catName); showAddCategoryDialog = false }) { Text(s.save) }
            },
            dismissButton = {
                TextButton(onClick = { showAddCategoryDialog = false }) { Text(s.cancel) }
            }
        )
    }

    adjustingProduct?.let { pws ->
        AdjustStockDialog(
            product = pws,
            bengaliDigits = bn,
            onDismiss = { adjustingProduct = null },
            onConfirm = { type, delta, reason ->
                onAdjustStock(pws.product.id, type, delta, reason)
                adjustingProduct = null
            }
        )
    }

    barcodeProduct?.let { pws ->
        AlertDialog(
            onDismissRequest = { barcodeProduct = null },
            title = { Text(pws.product.name) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    BarcodeCanvasView(pws.product.barcode.ifBlank { pws.product.sku.ifBlank { pws.product.id.take(10) } })
                    Spacer(Modifier.height(10.dp))
                    Text(
                        MoneyMath.formatMoney(pws.product.sellingPricePaisa, cur, bn),
                        style = MaterialTheme.typography.titleLarge.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            },
            confirmButton = { TextButton(onClick = { barcodeProduct = null }) { Text(s.close) } }
        )
    }

    historyProduct?.let { pws ->
        val prodMoves = movements.filter { it.productId == pws.product.id }
        AlertDialog(
            onDismissRequest = { historyProduct = null },
            title = { Text("${s.movementHistory}: ${pws.product.name}") },
            text = {
                if (prodMoves.isEmpty()) {
                    Text(s.emptyListTitle)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(prodMoves, key = { it.id }) { m ->
                            val isPos = m.quantityDeltaThousandths >= 0
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(m.type, style = MaterialTheme.typography.labelMedium)
                                    Text(
                                        "${m.reason} • ${SyncClock.formatShortDate(m.createdAt)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = (if (isPos) "+" else "") + MoneyMath.formatQty(m.quantityDeltaThousandths, bn),
                                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMono),
                                    color = if (isPos) StatusSynced else StatusError
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { historyProduct = null }) { Text(s.close) } }
        )
    }

    deletingProduct?.let { pws ->
        ConfirmDestructiveDialog(
            title = s.confirmDelete,
            message = "${pws.product.name}\n${s.confirmDeleteMsg}",
            confirmText = s.delete,
            cancelText = s.cancel,
            onConfirm = { onDeleteProduct(pws.product.id); deletingProduct = null },
            onDismiss = { deletingProduct = null }
        )
    }

    showCsvPreview?.let { rows ->
        val hasErrors = rows.any { it.error != null }
        AlertDialog(
            onDismissRequest = { showCsvPreview = null },
            title = { Text("${s.importCsv} (${rows.size})") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(rows) { r ->
                        Surface(
                            color = if (r.error != null) StatusErrorBg else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(8.dp)) {
                                Text("#${r.rowNumber} ${r.name}", style = MaterialTheme.typography.labelMedium)
                                Text(
                                    r.error ?: "Buy: ${MoneyMath.formatPlainAmount(r.purchasePricePaisa)} • Sell: ${MoneyMath.formatPlainAmount(r.sellingPricePaisa)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (r.error != null) StatusError else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = rows.isNotEmpty() && !hasErrors,
                    onClick = { onImportCsv(rows) { showCsvPreview = null } }
                ) { Text(s.save) }
            },
            dismissButton = { TextButton(onClick = { showCsvPreview = null }) { Text(s.cancel) } }
        )
    }
}

@Composable
private fun ProductRowCard(
    pws: ProductWithStock,
    currencySymbol: String,
    bengaliDigits: Boolean,
    onEdit: () -> Unit,
    onAdjust: () -> Unit,
    onBarcode: () -> Unit,
    onHistory: () -> Unit,
    onDelete: () -> Unit
) {
    val s = LocalStrings.current
    val badgeBg = when {
        pws.isOutOfStock -> StatusErrorBg
        pws.isLowStock -> StatusOfflineBg
        else -> StatusSyncedBg
    }
    val badgeFg = when {
        pws.isOutOfStock -> StatusError
        pws.isLowStock -> StatusOffline
        else -> StatusSynced
    }

    ElevatedCard(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!pws.product.imageUri.isNullOrBlank()) {
                    AsyncImage(
                        model = Uri.parse(pws.product.imageUri),
                        contentDescription = pws.product.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = pws.product.name.take(2).uppercase(),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(pws.product.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Text(
                        listOfNotNull(
                            pws.categoryName.takeIf { it.isNotBlank() },
                            pws.product.sku.takeIf { it.isNotBlank() }
                        ).joinToString(" • ").ifBlank { pws.product.unit },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(color = badgeBg, shape = RoundedCornerShape(50)) {
                    Text(
                        text = "${MoneyMath.formatQty(pws.stockThousandths, bengaliDigits)} ${pws.product.unit}",
                        color = badgeFg,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        "${s.purchasePrice}: ${MoneyMath.formatMoney(pws.product.purchasePricePaisa, currencySymbol, bengaliDigits, false)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        MoneyMath.formatMoney(pws.product.sellingPricePaisa, currencySymbol, bengaliDigits),
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                IconButton(onClick = onEdit) { Icon(Icons.Outlined.Edit, contentDescription = s.editProduct, modifier = Modifier.size(20.dp)) }
                IconButton(onClick = onAdjust) { Icon(Icons.Outlined.Tune, contentDescription = s.adjustStock, modifier = Modifier.size(20.dp)) }
                IconButton(onClick = onBarcode) { Icon(Icons.Outlined.QrCode2, contentDescription = s.barcode, modifier = Modifier.size(20.dp)) }
                IconButton(onClick = onHistory) { Icon(Icons.Outlined.History, contentDescription = s.movementHistory, modifier = Modifier.size(20.dp)) }
                IconButton(onClick = onDelete) { Icon(Icons.Outlined.DeleteOutline, contentDescription = s.delete, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp)) }
            }
        }
    }
}

@Composable
private fun ProductEditorDialog(
    initial: ProductWithStock?,
    categories: List<CategoryEntity>,
    suppliers: List<SupplierWithDue>,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String?, String, Long, Long, Long, Long, String?, String?, String?) -> Unit
) {
    val s = LocalStrings.current
    var name by remember { mutableStateOf(initial?.product?.name.orEmpty()) }
    var sku by remember { mutableStateOf(initial?.product?.sku.orEmpty()) }
    var barcode by remember { mutableStateOf(initial?.product?.barcode.orEmpty()) }
    var unit by remember { mutableStateOf(initial?.product?.unit ?: "pcs") }
    var buyText by remember { mutableStateOf(initial?.let { MoneyMath.formatPlainAmount(it.product.purchasePricePaisa) }.orEmpty()) }
    var sellText by remember { mutableStateOf(initial?.let { MoneyMath.formatPlainAmount(it.product.sellingPricePaisa) }.orEmpty()) }
    var openQtyText by remember { mutableStateOf("") }
    var minStockText by remember { mutableStateOf(initial?.let { MoneyMath.formatQty(it.product.minStockThousandths) } ?: "5") }
    var expiry by remember { mutableStateOf(initial?.product?.expiryDate.orEmpty()) }
    var selectedCatId by remember { mutableStateOf(initial?.product?.categoryId) }
    var selectedSupId by remember { mutableStateOf(initial?.product?.supplierId) }
    var imageUri by remember { mutableStateOf(initial?.product?.imageUri) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) imageUri = uri.toString()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) s.addProduct else s.editProduct) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (imageUri == null) "Pick Product Photo" else "Photo Selected ✓")
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(s.productName) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("prod_name_input"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = sku, onValueChange = { sku = it }, label = { Text(s.sku) }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = unit, onValueChange = { unit = it }, label = { Text(s.unit) }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = barcode, onValueChange = { barcode = it }, label = { Text(s.barcode) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = buyText, onValueChange = { buyText = it }, label = { Text(s.purchasePrice) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f).testTag("prod_buy_input"))
                    OutlinedTextField(value = sellText, onValueChange = { sellText = it }, label = { Text(s.sellingPrice) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f).testTag("prod_sell_input"))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (initial == null) {
                        OutlinedTextField(value = openQtyText, onValueChange = { openQtyText = it }, label = { Text(s.openingQty) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(value = minStockText, onValueChange = { minStockText = it }, label = { Text(s.minStock) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = expiry, onValueChange = { expiry = it }, label = { Text(s.expiryDate) }, singleLine = true, modifier = Modifier.fillMaxWidth())

                if (categories.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(categories) { c ->
                            FilterChip(
                                selected = selectedCatId == c.id,
                                onClick = { selectedCatId = if (selectedCatId == c.id) null else c.id },
                                label = { Text(c.name) }
                            )
                        }
                    }
                }
                if (suppliers.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(suppliers) { sup ->
                            FilterChip(
                                selected = selectedSupId == sup.supplier.id,
                                onClick = { selectedSupId = if (selectedSupId == sup.supplier.id) null else sup.supplier.id },
                                label = { Text(sup.supplier.name) }
                            )
                        }
                    }
                }
                if (errorMsg != null) {
                    Text(errorMsg!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val buy = MoneyMath.parsePaisa(buyText)
                    val sell = MoneyMath.parsePaisa(sellText)
                    val openQty = if (openQtyText.isBlank()) 0L else MoneyMath.parseQtyThousandths(openQtyText)
                    val minQty = if (minStockText.isBlank()) 5_000L else MoneyMath.parseQtyThousandths(minStockText)
                    when {
                        name.isBlank() -> errorMsg = "Enter product name"
                        buy == null -> errorMsg = "Invalid purchase price"
                        sell == null -> errorMsg = "Invalid selling price"
                        openQty == null || minQty == null -> errorMsg = "Invalid quantity"
                        else -> onSave(name, sku, barcode, selectedCatId, unit, buy, sell, openQty, minQty, selectedSupId, imageUri, expiry.takeIf { it.isNotBlank() })
                    }
                },
                modifier = Modifier.testTag("save_product_button")
            ) { Text(s.save) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } }
    )
}

@Composable
private fun AdjustStockDialog(
    product: ProductWithStock,
    bengaliDigits: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (type: String, deltaThousandths: Long, reason: String) -> Unit
) {
    val s = LocalStrings.current
    var type by remember { mutableStateOf(StockMovementTypes.ADJUST_CORRECTION) }
    var isAdd by remember { mutableStateOf(false) }
    var qtyText by remember { mutableStateOf("1") }
    var reason by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${s.adjustStock} • ${product.product.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${s.inStock}: ${MoneyMath.formatQty(product.stockThousandths, bengaliDigits)} ${product.product.unit}")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        StockMovementTypes.ADJUST_DAMAGE to s.damage,
                        StockMovementTypes.ADJUST_LOSS to s.loss,
                        StockMovementTypes.ADJUST_CORRECTION to s.correction
                    ).forEach { (k, l) ->
                        FilterChip(selected = type == k, onClick = {
                            type = k
                            if (k != StockMovementTypes.ADJUST_CORRECTION) isAdd = false
                        }, label = { Text(l) })
                    }
                }
                if (type == StockMovementTypes.ADJUST_CORRECTION) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = isAdd, onClick = { isAdd = true }, label = { Text("+ Add") })
                        FilterChip(selected = !isAdd, onClick = { isAdd = false }, label = { Text("- Remove") })
                    }
                }
                OutlinedTextField(
                    value = qtyText,
                    onValueChange = { qtyText = it },
                    label = { Text(s.quantity) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text(s.reason) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val q = MoneyMath.parseQtyThousandths(qtyText) ?: return@Button
                if (q > 0L) {
                    onConfirm(type, if (isAdd) q else -q, reason)
                }
            }) { Text(s.save) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } }
    )
}
