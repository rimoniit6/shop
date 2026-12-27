package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.MoneyMath
import com.example.core.SyncClock
import com.example.data.*
import com.example.l10n.LocalStrings
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.QrCodeCanvasView
import com.example.ui.theme.*

@Composable
fun SalesPosScreen(
    products: List<ProductWithStock>,
    customers: List<CustomerWithDue>,
    sales: List<SaleWithItems>,
    cart: List<CartItem>,
    settings: SettingsEntity,
    onAddToCart: (ProductWithStock) -> Unit,
    onUpdateCartItem: (productId: String, qty: Long, price: Long, discount: Long) -> Unit,
    onClearCart: () -> Unit,
    onCheckout: (
        customerId: String?, discountPaisa: Long, vatBps: Int,
        paymentMethod: String, paidPaisa: Long, splitJson: String,
        notes: String, holdOnly: Boolean, onComplete: (SaleEntity) -> Unit
    ) -> Unit,
    onResumeHeld: (SaleWithItems) -> Unit,
    onVoidSale: (String, Boolean) -> Unit,
    onReturnItem: (saleId: String, itemId: String, qty: Long, restock: Boolean, refundMethod: String) -> Unit,
    onSharePdf: (SaleWithItems) -> Unit
) {
    val s = LocalStrings.current
    val bn = settings.language == "bn"
    val cur = settings.currencySymbol

    var tab by remember { mutableIntStateOf(0) } // 0 POS, 1 History, 2 Held
    var search by remember { mutableStateOf("") }
    var showCheckoutDialog by remember { mutableStateOf(false) }
    var selectedReceipt by remember { mutableStateOf<SaleWithItems?>(null) }

    val completedSales = remember(sales) { sales.filter { it.sale.status != "HELD" } }
    val heldSales = remember(sales) { sales.filter { it.sale.status == "HELD" } }

    Column(modifier = Modifier.fillMaxSize()) {
        // Segmented tabs
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(s.posTab) })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("${s.historyTab} (${completedSales.size})") })
            Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("${s.heldTab} (${heldSales.size})") })
        }

        when (tab) {
            0 -> {
                val filteredProds = remember(products, search) {
                    products.filter {
                        search.isBlank() ||
                            it.product.name.contains(search, ignoreCase = true) ||
                            it.product.barcode.contains(search, ignoreCase = true) ||
                            it.product.sku.contains(search, ignoreCase = true)
                    }
                }
                val cartTotal = cart.sumOf { it.lineTotalPaisa }
                val cartCount = cart.size

                Column(modifier = Modifier.weight(1f)) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text(s.searchProducts) },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("pos_search_input")
                    )

                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 152.dp),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(filteredProds, key = { it.product.id }) { pws ->
                            val inCart = cart.firstOrNull { it.product.id == pws.product.id }
                            PosProductTile(
                                pws = pws,
                                inCartQty = inCart?.qtyThousandths,
                                currencySymbol = cur,
                                bengaliDigits = bn,
                                onClick = { onAddToCart(pws) }
                            )
                        }
                    }
                }

                // Sticky bottom cart checkout bar
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    tonalElevation = 4.dp,
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "${s.cart}: ${if (bn) MoneyMath.toBengaliDigits(cartCount.toString()) else cartCount}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = MoneyMath.formatMoney(cartTotal, cur, bn),
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontFamily = JetBrainsMono,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (cart.isNotEmpty()) {
                                IconButton(onClick = onClearCart) {
                                    Icon(Icons.Outlined.DeleteSweep, contentDescription = s.delete)
                                }
                            }
                            Button(
                                onClick = { showCheckoutDialog = true },
                                enabled = cart.isNotEmpty(),
                                modifier = Modifier.testTag("pos_checkout_button")
                            ) {
                                Icon(Icons.Outlined.ShoppingCartCheckout, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(s.checkout)
                            }
                        }
                    }
                }
            }

            1 -> {
                var histSearch by remember { mutableStateOf("") }
                val filteredSales = remember(completedSales, histSearch) {
                    completedSales.filter {
                        histSearch.isBlank() ||
                            it.sale.invoiceNumber.contains(histSearch, ignoreCase = true) ||
                            (it.customerName ?: "").contains(histSearch, ignoreCase = true)
                    }
                }
                OutlinedTextField(
                    value = histSearch,
                    onValueChange = { histSearch = it },
                    placeholder = { Text("INV / Customer...") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().padding(16.dp)
                )
                if (filteredSales.isEmpty()) {
                    EmptyStateCard(s.emptyListTitle, Icons.Outlined.Receipt)
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(filteredSales, key = { it.sale.id }) { swi ->
                            SaleHistoryCard(swi, cur, bn) { selectedReceipt = swi }
                        }
                    }
                }
            }

            2 -> {
                if (heldSales.isEmpty()) {
                    EmptyStateCard(s.emptyListTitle, Icons.Outlined.PauseCircle)
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(heldSales, key = { it.sale.id }) { swi ->
                            ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(swi.sale.invoiceNumber, style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMono))
                                        Text("${swi.items.size} items • ${MoneyMath.formatMoney(swi.sale.totalPaisa, cur, bn)}", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Button(onClick = { onResumeHeld(swi); tab = 0 }) { Text(s.resumeBill) }
                                        IconButton(onClick = { onVoidSale(swi.sale.id, false) }) {
                                            Icon(Icons.Outlined.DeleteOutline, contentDescription = s.voidSale, tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCheckoutDialog) {
        PosCheckoutDialog(
            cart = cart,
            customers = customers,
            settings = settings,
            onUpdateCartItem = onUpdateCartItem,
            onDismiss = { showCheckoutDialog = false },
            onSubmit = { custId, disc, vatBps, method, paid, splitJson, notes, holdOnly ->
                onCheckout(custId, disc, vatBps, method, paid, splitJson, notes, holdOnly) { saved ->
                    showCheckoutDialog = false
                    if (!holdOnly) {
                        selectedReceipt = sales.firstOrNull { it.sale.id == saved.id }
                    }
                }
            }
        )
    }

    selectedReceipt?.let { swi ->
        val fresh = sales.firstOrNull { it.sale.id == swi.sale.id } ?: swi
        ReceiptDetailDialog(
            swi = fresh,
            settings = settings,
            onDismiss = { selectedReceipt = null },
            onSharePdf = { onSharePdf(fresh) },
            onVoid = { restock -> onVoidSale(fresh.sale.id, restock); selectedReceipt = null },
            onReturnItem = { itemId, qty, restock, refundMethod ->
                onReturnItem(fresh.sale.id, itemId, qty, restock, refundMethod)
            }
        )
    }
}

@Composable
private fun PosProductTile(
    pws: ProductWithStock,
    inCartQty: Long?,
    currencySymbol: String,
    bengaliDigits: Boolean,
    onClick: () -> Unit
) {
    ElevatedCard(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (inCartQty != null) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.surface
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = when {
                        pws.isOutOfStock -> StatusErrorBg
                        pws.isLowStock -> StatusOfflineBg
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Text(
                        MoneyMath.formatQty(pws.stockThousandths, bengaliDigits),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                        color = when {
                            pws.isOutOfStock -> StatusError
                            pws.isLowStock -> StatusOffline
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                if (inCartQty != null) {
                    Badge(containerColor = MaterialTheme.colorScheme.primary) {
                        Text(MoneyMath.formatQty(inCartQty, bengaliDigits), color = Color.White)
                    }
                }
            }
            Text(
                pws.product.name,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                minLines = 2
            )
            Text(
                MoneyMath.formatMoney(pws.product.sellingPricePaisa, currencySymbol, bengaliDigits),
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun SaleHistoryCard(
    swi: SaleWithItems,
    currencySymbol: String,
    bengaliDigits: Boolean,
    onClick: () -> Unit
) {
    val s = LocalStrings.current
    val isVoid = swi.sale.status == "VOIDED"
    ElevatedCard(
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    swi.sale.invoiceNumber,
                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold)
                )
                Text(
                    "${swi.customerName ?: s.walkInCustomer} • ${SyncClock.formatShortDate(swi.sale.createdAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        color = if (isVoid) StatusErrorBg else StatusSyncedBg,
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            if (isVoid) s.voided else s.completed,
                            color = if (isVoid) StatusError else StatusSynced,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(50)) {
                        Text(swi.sale.paymentMethod, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    MoneyMath.formatMoney(swi.sale.totalPaisa, currencySymbol, bengaliDigits),
                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold)
                )
                if (swi.duePaisa > 0 && !isVoid) {
                    Text(
                        "${s.dueAmount}: ${MoneyMath.formatMoney(swi.duePaisa, currencySymbol, bengaliDigits)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusError
                    )
                }
            }
        }
    }
}

@Composable
private fun PosCheckoutDialog(
    cart: List<CartItem>,
    customers: List<CustomerWithDue>,
    settings: SettingsEntity,
    onUpdateCartItem: (productId: String, qty: Long, price: Long, discount: Long) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (String?, Long, Int, String, Long, String, String, Boolean) -> Unit
) {
    val s = LocalStrings.current
    val bn = settings.language == "bn"
    val cur = settings.currencySymbol

    var selectedCustomerId by remember { mutableStateOf<String?>(null) }
    var discountText by remember { mutableStateOf("0") }
    var vatText by remember { mutableStateOf((settings.defaultVatBps / 100).toString()) }
    var paymentMethod by remember { mutableStateOf(PaymentMethods.CASH) }
    var paidText by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var splitCash by remember { mutableStateOf("") }
    var splitDigital by remember { mutableStateOf("") }

    val subtotal = cart.sumOf { it.lineTotalPaisa }
    val invDiscount = (MoneyMath.parsePaisa(discountText) ?: 0L).coerceAtMost(subtotal)
    val vatBps = MoneyMath.parseBps(vatText) ?: 0
    val vatPaisa = MoneyMath.applyBasisPoints(subtotal - invDiscount, vatBps)
    val grandTotal = (subtotal - invDiscount) + vatPaisa

    val effectivePaid = when (paymentMethod) {
        PaymentMethods.DUE -> 0L
        PaymentMethods.SPLIT -> (MoneyMath.parsePaisa(splitCash) ?: 0L) + (MoneyMath.parsePaisa(splitDigital) ?: 0L)
        else -> if (paidText.isBlank()) grandTotal else MoneyMath.parsePaisa(paidText) ?: 0L
    }
    val changePaisa = maxOf(0L, effectivePaid - grandTotal)
    val duePaisa = maxOf(0L, grandTotal - effectivePaid)

    val selectedCust = customers.firstOrNull { it.customer.id == selectedCustomerId }
    val exceedsCreditLimit = selectedCust != null &&
        selectedCust.customer.creditLimitPaisa > 0L &&
        (selectedCust.duePaisa + duePaisa) > selectedCust.customer.creditLimitPaisa

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${s.checkout} (${cart.size})") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Editable cart lines
                cart.forEach { ci ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(ci.product.name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                Text(
                                    MoneyMath.formatMoney(ci.unitPricePaisa, cur, bn),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = {
                                    onUpdateCartItem(ci.product.id, ci.qtyThousandths - 1000L, ci.unitPricePaisa, ci.itemDiscountPaisa)
                                }) { Icon(Icons.Outlined.RemoveCircleOutline, contentDescription = "Decrease") }
                                Text(
                                    MoneyMath.formatQty(ci.qtyThousandths, bn),
                                    style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold)
                                )
                                IconButton(onClick = {
                                    onUpdateCartItem(ci.product.id, ci.qtyThousandths + 1000L, ci.unitPricePaisa, ci.itemDiscountPaisa)
                                }) { Icon(Icons.Outlined.AddCircleOutline, contentDescription = "Increase") }
                            }
                        }
                    }
                }

                // Customer selector
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(
                            selected = selectedCustomerId == null,
                            onClick = { selectedCustomerId = null },
                            label = { Text(s.walkInCustomer) }
                        )
                    }
                    items(customers) { c ->
                        FilterChip(
                            selected = selectedCustomerId == c.customer.id,
                            onClick = { selectedCustomerId = c.customer.id },
                            label = { Text(c.customer.name) }
                        )
                    }
                }

                if (exceedsCreditLimit) {
                    Surface(color = StatusErrorBg, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(s.creditLimitWarning, color = StatusError, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(8.dp))
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = discountText, onValueChange = { discountText = it }, label = { Text(s.discount) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    OutlinedTextField(value = vatText, onValueChange = { vatText = it }, label = { Text(s.vatPercent) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                }

                // Payment Methods
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(PaymentMethods.ALL) { m ->
                        FilterChip(selected = paymentMethod == m, onClick = { paymentMethod = m }, label = { Text(m) })
                    }
                }

                when (paymentMethod) {
                    PaymentMethods.SPLIT -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = splitCash, onValueChange = { splitCash = it }, label = { Text("Cash") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                            OutlinedTextField(value = splitDigital, onValueChange = { splitDigital = it }, label = { Text("bKash/Card") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                        }
                    }
                    PaymentMethods.DUE -> {}
                    else -> {
                        OutlinedTextField(
                            value = paidText,
                            onValueChange = { paidText = it },
                            label = { Text(s.paidAmount) },
                            placeholder = { Text(MoneyMath.formatPlainAmount(grandTotal)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text(s.notes) }, singleLine = true, modifier = Modifier.fillMaxWidth())

                HorizontalDivider()
                SummaryLine(s.subtotal, MoneyMath.formatMoney(subtotal, cur, bn))
                if (invDiscount > 0L) SummaryLine(s.discount, "-${MoneyMath.formatMoney(invDiscount, cur, bn)}")
                if (vatPaisa > 0L) SummaryLine(s.vatPercent, MoneyMath.formatMoney(vatPaisa, cur, bn))
                SummaryLine(s.total, MoneyMath.formatMoney(grandTotal, cur, bn), bold = true)
                if (changePaisa > 0L) SummaryLine(s.changeReturn, MoneyMath.formatMoney(changePaisa, cur, bn))
                if (duePaisa > 0L) SummaryLine(s.dueAmount, MoneyMath.formatMoney(duePaisa, cur, bn), color = StatusError)
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    onSubmit(selectedCustomerId, invDiscount, vatBps, paymentMethod, 0L, "", notes, true)
                }) { Text(s.holdBill) }
                Button(
                    onClick = {
                        val splitJson = if (paymentMethod == PaymentMethods.SPLIT) """{"cash":"$splitCash","digital":"$splitDigital"}""" else ""
                        onSubmit(selectedCustomerId, invDiscount, vatBps, paymentMethod, effectivePaid, splitJson, notes, false)
                    },
                    modifier = Modifier.testTag("complete_sale_confirm")
                ) { Text(s.completeSale) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } }
    )
}

@Composable
private fun SummaryLine(label: String, value: String, bold: Boolean = false, color: Color = MaterialTheme.colorScheme.onSurface) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = if (bold) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall)
        Text(
            value,
            style = (if (bold) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall)
                .copy(fontFamily = JetBrainsMono, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal),
            color = color
        )
    }
}

@Composable
private fun ReceiptDetailDialog(
    swi: SaleWithItems,
    settings: SettingsEntity,
    onDismiss: () -> Unit,
    onSharePdf: () -> Unit,
    onVoid: (Boolean) -> Unit,
    onReturnItem: (itemId: String, qty: Long, restock: Boolean, refundMethod: String) -> Unit
) {
    val s = LocalStrings.current
    val bn = settings.language == "bn"
    val cur = settings.currencySymbol
    var restock by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(settings.shopName, style = MaterialTheme.typography.titleLarge)
                Text("${swi.sale.invoiceNumber} • ${settings.receiptWidthMm}mm", style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono))
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "${swi.customerName ?: s.walkInCustomer}\n${SyncClock.formatLocalDisplay(swi.sale.createdAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider()
                swi.items.forEach { item ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(item.productName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Text(MoneyMath.formatMoney(item.lineTotalPaisa, cur, bn), style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${MoneyMath.formatQty(item.qtyThousandths, bn)} × ${MoneyMath.formatMoney(item.unitPricePaisa, cur, bn)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val returnable = item.qtyThousandths - item.returnedQtyThousandths
                            if (swi.sale.status == "COMPLETED" && returnable > 0L) {
                                TextButton(onClick = {
                                    onReturnItem(item.id, minOf(1000L, returnable), restock, PaymentMethods.CASH)
                                }) { Text("${s.returnItem} 1", style = MaterialTheme.typography.labelSmall) }
                            }
                        }
                    }
                }
                HorizontalDivider()
                SummaryLine(s.subtotal, MoneyMath.formatMoney(swi.sale.subtotalPaisa, cur, bn))
                if (swi.sale.discountPaisa > 0L) SummaryLine(s.discount, "-${MoneyMath.formatMoney(swi.sale.discountPaisa, cur, bn)}")
                if (swi.sale.vatPaisa > 0L) SummaryLine(s.vatPercent, MoneyMath.formatMoney(swi.sale.vatPaisa, cur, bn))
                SummaryLine(s.total, MoneyMath.formatMoney(swi.sale.totalPaisa, cur, bn), bold = true)
                SummaryLine(s.paidAmount, MoneyMath.formatMoney(swi.sale.paidPaisa, cur, bn))
                if (swi.sale.returnTotalPaisa > 0L) SummaryLine(s.returnItem, "-${MoneyMath.formatMoney(swi.sale.returnTotalPaisa, cur, bn)}")
                if (swi.duePaisa > 0L) SummaryLine(s.dueAmount, MoneyMath.formatMoney(swi.duePaisa, cur, bn), color = StatusError)

                Spacer(Modifier.height(4.dp))
                QrCodeCanvasView("${swi.sale.invoiceNumber}|${swi.sale.totalPaisa}")
                Text(settings.invoiceFooter, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)

                if (swi.sale.status == "COMPLETED") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = restock, onCheckedChange = { restock = it })
                        Text(s.restockItem, style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(
                        onClick = { onVoid(restock) },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) { Text(s.voidSale) }
                }
            }
        },
        confirmButton = {
            Button(onClick = onSharePdf) {
                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(s.receiptPdf)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.close) } }
    )
}
