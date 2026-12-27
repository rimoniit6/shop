package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import com.example.services.ExportService
import com.example.ui.components.EmptyStateCard
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSynced

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomersScreen(
    customers: List<CustomerWithDue>,
    sales: List<SaleWithItems>,
    payments: List<PaymentEntity>,
    settings: SettingsEntity,
    exportService: ExportService,
    onBack: () -> Unit,
    onSaveCustomer: (String?, String, String, String, Long, Long, String, () -> Unit) -> Unit,
    onDeleteCustomer: (String) -> Unit,
    onCollectPayment: (String, Long, String, String) -> Unit
) {
    BackHandler { onBack() }
    val s = LocalStrings.current
    val bn = settings.language == "bn"
    val cur = settings.currencySymbol

    var showEditor by remember { mutableStateOf(false) }
    var collectingFor by remember { mutableStateOf<CustomerWithDue?>(null) }
    var ledgerCustomer by remember { mutableStateOf<CustomerWithDue?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(s.customersDues) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showEditor = true },
                icon = { Icon(Icons.Outlined.PersonAdd, contentDescription = null) },
                text = { Text(s.addCustomer) }
            )
        }
    ) { padding ->
        if (customers.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding)) {
                EmptyStateCard(s.emptyListTitle, Icons.Outlined.Groups)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 92.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(customers, key = { it.customer.id }) { cwd ->
                    ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(cwd.customer.name, style = MaterialTheme.typography.titleMedium)
                                    Text(cwd.customer.phone.ifBlank { cwd.customer.address }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        MoneyMath.formatMoney(cwd.duePaisa, cur, bn),
                                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold),
                                        color = if (cwd.duePaisa > 0) StatusError else StatusSynced
                                    )
                                    if (cwd.isOverCreditLimit) {
                                        Text("Over limit!", style = MaterialTheme.typography.labelSmall, color = StatusError)
                                    }
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (cwd.duePaisa > 0L) {
                                    Button(onClick = { collectingFor = cwd }, modifier = Modifier.weight(1f)) {
                                        Text(s.collectPayment)
                                    }
                                }
                                OutlinedButton(onClick = { ledgerCustomer = cwd }, modifier = Modifier.weight(1f)) {
                                    Text(s.ledger)
                                }
                                if (cwd.duePaisa > 0L && cwd.customer.phone.isNotBlank()) {
                                    val msg = "Assalamu Alaikum ${cwd.customer.name}, friendly reminder from ${settings.shopName}: pending balance is ${MoneyMath.formatMoney(cwd.duePaisa, cur, bn)}. Thank you!"
                                    IconButton(onClick = { exportService.sendSmsReminder(cwd.customer.phone, msg) }) {
                                        Icon(Icons.Outlined.Sms, contentDescription = s.smsReminder)
                                    }
                                    IconButton(onClick = { exportService.sendWhatsAppReminder(cwd.customer.phone, msg) }) {
                                        Icon(Icons.Outlined.Chat, contentDescription = s.whatsappReminder, tint = StatusSynced)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        var name by remember { mutableStateOf("") }
        var phone by remember { mutableStateOf("") }
        var address by remember { mutableStateOf("") }
        var openBal by remember { mutableStateOf("0") }
        var creditLimit by remember { mutableStateOf("0") }
        var notes by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text(s.addCustomer) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text(s.phone) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text(s.address) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = openBal, onValueChange = { openBal = it }, label = { Text(s.openingBalance) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                        OutlinedTextField(value = creditLimit, onValueChange = { creditLimit = it }, label = { Text(s.creditLimit) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text(s.notes) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    val ob = MoneyMath.parsePaisa(openBal) ?: 0L
                    val cl = MoneyMath.parsePaisa(creditLimit) ?: 0L
                    onSaveCustomer(null, name, phone, address, ob, cl, notes) { showEditor = false }
                }) { Text(s.save) }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text(s.cancel) } }
        )
    }

    collectingFor?.let { cwd ->
        var amtText by remember { mutableStateOf(MoneyMath.formatPlainAmount(cwd.duePaisa)) }
        var method by remember { mutableStateOf(PaymentMethods.CASH) }
        AlertDialog(
            onDismissRequest = { collectingFor = null },
            title = { Text("${s.collectPayment} • ${cwd.customer.name}") },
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
                    onCollectPayment(cwd.customer.id, amt, method, "Due collected")
                    collectingFor = null
                }) { Text(s.save) }
            },
            dismissButton = { TextButton(onClick = { collectingFor = null }) { Text(s.cancel) } }
        )
    }

    ledgerCustomer?.let { cwd ->
        val entries = remember(cwd, sales, payments) {
            val list = mutableListOf<LedgerEntry>()
            if (cwd.customer.openingBalancePaisa > 0L) {
                list.add(LedgerEntry("open", cwd.customer.createdAt, s.openingBalance, "", cwd.customer.openingBalancePaisa, 0L))
            }
            sales.filter { it.sale.customerId == cwd.customer.id && it.sale.status == "COMPLETED" }.forEach { swi ->
                list.add(LedgerEntry(swi.sale.id, swi.sale.createdAt, swi.sale.invoiceNumber, swi.sale.paymentMethod, swi.sale.totalPaisa - swi.sale.returnTotalPaisa, 0L))
            }
            payments.filter { it.partyType == "CUSTOMER" && it.partyId == cwd.customer.id }.forEach { p ->
                list.add(LedgerEntry(p.id, p.createdAt, "${p.direction} • ${p.method}", p.notes, if (p.direction == "OUT") p.amountPaisa else 0L, if (p.direction == "IN") p.amountPaisa else 0L))
            }
            list.sortedByDescending { it.dateIso }
        }
        AlertDialog(
            onDismissRequest = { ledgerCustomer = null },
            title = { Text("${cwd.customer.name} • ${s.ledger}") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(entries, key = { it.id }) { e ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(e.title, style = MaterialTheme.typography.labelMedium)
                                Text(SyncClock.formatShortDate(e.dateIso), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (e.debitPaisa > 0) {
                                Text("+${MoneyMath.formatMoney(e.debitPaisa, cur, bn)}", color = StatusError, style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono))
                            } else {
                                Text("-${MoneyMath.formatMoney(e.creditPaisa, cur, bn)}", color = StatusSynced, style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { ledgerCustomer = null }) { Text(s.close) }
            },
            dismissButton = {
                TextButton(onClick = { onDeleteCustomer(cwd.customer.id); ledgerCustomer = null }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text(s.delete)
                }
            }
        )
    }
}
