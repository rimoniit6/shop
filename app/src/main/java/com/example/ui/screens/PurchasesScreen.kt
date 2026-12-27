package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.MoneyMath
import com.example.core.SyncClock
import com.example.data.*
import com.example.l10n.LocalStrings
import com.example.ui.components.EmptyStateCard
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSynced

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PurchasesScreen(
    purchases: List<PurchaseWithItems>,
    suppliers: List<SupplierWithDue>,
    products: List<ProductWithStock>,
    settings: SettingsEntity,
    onBack: () -> Unit,
    onCreatePurchase: (
        supplierId: String?, productId: String, qty: Long, unitCost: Long,
        tax: Long, shipping: Long, paid: Long, dueDate: String?, method: String, notes: String,
        onDone: () -> Unit
    ) -> Unit,
    onReturnPurchaseItem: (purchaseId: String, itemId: String, qty: Long) -> Unit,
    onSaveSupplier: (String?, String, String, String, Long, String, () -> Unit) -> Unit,
    onPaySupplier: (String, Long, String, String) -> Unit
) {
    BackHandler { onBack() }
    val s = LocalStrings.current
    val bn = settings.language == "bn"
    val cur = settings.currencySymbol
    var tab by remember { mutableIntStateOf(0) }
    var showNewPurchase by remember { mutableStateOf(false) }
    var showNewSupplier by remember { mutableStateOf(false) }
    var payingSupplier by remember { mutableStateOf<SupplierWithDue?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(s.purchasesSuppliers) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { if (tab == 0) showNewPurchase = true else showNewSupplier = true },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text(if (tab == 0) s.newPurchase else s.addSupplier) }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("${s.purchasesTab} (${purchases.size})") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("${s.suppliersTab} (${suppliers.size})") })
            }
            if (tab == 0) {
                if (purchases.isEmpty()) {
                    EmptyStateCard(s.emptyListTitle, Icons.Outlined.LocalShipping)
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 92.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(purchases, key = { it.purchase.id }) { pwi ->
                            ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(pwi.purchase.referenceNumber, style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMono))
                                        Text(
                                            MoneyMath.formatMoney(pwi.purchase.totalPaisa, cur, bn),
                                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold)
                                        )
                                    }
                                    Text(
                                        "${pwi.supplierName ?: "—"} • ${SyncClock.formatShortDate(pwi.purchase.createdAt)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    pwi.items.forEach { item ->
                                        val retLeft = item.qtyThousandths - item.returnedQtyThousandths
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Text("${item.productName} (${MoneyMath.formatQty(item.qtyThousandths, bn)})", style = MaterialTheme.typography.bodySmall)
                                            if (retLeft > 0L) {
                                                TextButton(onClick = { onReturnPurchaseItem(pwi.purchase.id, item.id, minOf(1000L, retLeft)) }) {
                                                    Text("${s.returnPurchase} 1", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                    }
                                    if (pwi.duePaisa > 0L) {
                                        Text("${s.dueAmount}: ${MoneyMath.formatMoney(pwi.duePaisa, cur, bn)}", color = StatusError, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (suppliers.isEmpty()) {
                    EmptyStateCard(s.emptyListTitle, Icons.Outlined.Business)
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 92.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(suppliers, key = { it.supplier.id }) { swd ->
                            ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(swd.supplier.name, style = MaterialTheme.typography.titleMedium)
                                        Text(swd.supplier.phone.ifBlank { swd.supplier.address }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(
                                            "${s.dueAmount}: ${MoneyMath.formatMoney(swd.duePaisa, cur, bn)}",
                                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                                            color = if (swd.duePaisa > 0) StatusError else StatusSynced
                                        )
                                    }
                                    if (swd.duePaisa > 0L) {
                                        OutlinedButton(onClick = { payingSupplier = swd }) { Text(s.paySupplier) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewPurchase) {
        var selectedSupId by remember { mutableStateOf(suppliers.firstOrNull()?.supplier?.id) }
        var selectedProdId by remember { mutableStateOf(products.firstOrNull()?.product?.id) }
        var qtyText by remember { mutableStateOf("10") }
        var costText by remember { mutableStateOf(products.firstOrNull()?.let { MoneyMath.formatPlainAmount(it.product.purchasePricePaisa) }.orEmpty()) }
        var taxText by remember { mutableStateOf("0") }
        var shipText by remember { mutableStateOf("0") }
        var paidText by remember { mutableStateOf("0") }
        var dueDate by remember { mutableStateOf("") }
        var method by remember { mutableStateOf(PaymentMethods.CASH) }

        AlertDialog(
            onDismissRequest = { showNewPurchase = false },
            title = { Text(s.newPurchase) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.productsTitle, style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(products) { p ->
                            FilterChip(selected = selectedProdId == p.product.id, onClick = {
                                selectedProdId = p.product.id
                                costText = MoneyMath.formatPlainAmount(p.product.purchasePricePaisa)
                            }, label = { Text(p.product.name) })
                        }
                    }
                    if (suppliers.isNotEmpty()) {
                        Text(s.suppliersTab, style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(suppliers) { sup ->
                                FilterChip(selected = selectedSupId == sup.supplier.id, onClick = { selectedSupId = sup.supplier.id }, label = { Text(sup.supplier.name) })
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = qtyText, onValueChange = { qtyText = it }, label = { Text(s.quantity) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                        OutlinedTextField(value = costText, onValueChange = { costText = it }, label = { Text(s.purchasePrice) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = taxText, onValueChange = { taxText = it }, label = { Text(s.tax) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                        OutlinedTextField(value = shipText, onValueChange = { shipText = it }, label = { Text(s.shipping) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(value = paidText, onValueChange = { paidText = it }, label = { Text(s.paidAmount) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = dueDate, onValueChange = { dueDate = it }, label = { Text("Due Date (YYYY-MM-DD)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    val pid = selectedProdId ?: return@Button
                    val qty = MoneyMath.parseQtyThousandths(qtyText) ?: return@Button
                    val cost = MoneyMath.parsePaisa(costText) ?: return@Button
                    val tax = MoneyMath.parsePaisa(taxText) ?: 0L
                    val ship = MoneyMath.parsePaisa(shipText) ?: 0L
                    val paid = MoneyMath.parsePaisa(paidText) ?: 0L
                    onCreatePurchase(selectedSupId, pid, qty, cost, tax, ship, paid, dueDate.takeIf { it.isNotBlank() }, method, "") {
                        showNewPurchase = false
                    }
                }) { Text(s.save) }
            },
            dismissButton = { TextButton(onClick = { showNewPurchase = false }) { Text(s.cancel) } }
        )
    }

    if (showNewSupplier) {
        var name by remember { mutableStateOf("") }
        var phone by remember { mutableStateOf("") }
        var address by remember { mutableStateOf("") }
        var openBal by remember { mutableStateOf("0") }
        AlertDialog(
            onDismissRequest = { showNewSupplier = false },
            title = { Text(s.addSupplier) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text(s.phone) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text(s.address) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = openBal, onValueChange = { openBal = it }, label = { Text(s.openingBalance) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    val ob = MoneyMath.parsePaisa(openBal) ?: 0L
                    onSaveSupplier(null, name, phone, address, ob, "") { showNewSupplier = false }
                }) { Text(s.save) }
            },
            dismissButton = { TextButton(onClick = { showNewSupplier = false }) { Text(s.cancel) } }
        )
    }

    payingSupplier?.let { swd ->
        var amtText by remember { mutableStateOf(MoneyMath.formatPlainAmount(swd.duePaisa)) }
        var method by remember { mutableStateOf(PaymentMethods.CASH) }
        AlertDialog(
            onDismissRequest = { payingSupplier = null },
            title = { Text("${s.paySupplier} • ${swd.supplier.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = amtText, onValueChange = { amtText = it }, label = { Text(s.amount) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf(PaymentMethods.CASH, PaymentMethods.BKASH, PaymentMethods.NAGAD, PaymentMethods.CARD)) { m ->
                            FilterChip(selected = method == m, onClick = { method = m }, label = { Text(m) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val amt = MoneyMath.parsePaisa(amtText) ?: return@Button
                    onPaySupplier(swd.supplier.id, amt, method, "Supplier payment")
                    payingSupplier = null
                }) { Text(s.save) }
            },
            dismissButton = { TextButton(onClick = { payingSupplier = null }) { Text(s.cancel) } }
        )
    }
}
