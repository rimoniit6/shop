package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import com.example.data.ExpenseEntity
import com.example.data.PaymentMethods
import com.example.data.SettingsEntity
import com.example.l10n.LocalStrings
import com.example.ui.components.EmptyStateCard
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusError

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpensesScreen(
    expenses: List<ExpenseEntity>,
    settings: SettingsEntity,
    onBack: () -> Unit,
    onSaveExpense: (String, String, Long, String, String, String, String?, String, () -> Unit) -> Unit,
    onDeleteExpense: (String) -> Unit
) {
    BackHandler { onBack() }
    val s = LocalStrings.current
    val bn = settings.language == "bn"
    val cur = settings.currencySymbol
    var showAdd by remember { mutableStateOf(false) }

    val total = expenses.sumOf { it.amountPaisa }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(s.expenses) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text(s.addExpense) }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(s.total, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    Text(
                        MoneyMath.formatMoney(total, cur, bn),
                        style = MaterialTheme.typography.headlineSmall.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
            if (expenses.isEmpty()) {
                EmptyStateCard(s.emptyListTitle, Icons.Outlined.Payments)
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 92.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(expenses, key = { it.id }) { e ->
                        ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(e.title, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${e.category} • ${e.expenseDate} • ${e.method}" +
                                            if (e.recurring != "NONE") " • ${e.recurring}" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        MoneyMath.formatMoney(e.amountPaisa, cur, bn),
                                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold),
                                        color = StatusError
                                    )
                                    IconButton(onClick = { onDeleteExpense(e.id) }) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = s.delete, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        var category by remember { mutableStateOf("MISC") }
        var title by remember { mutableStateOf("") }
        var amtText by remember { mutableStateOf("") }
        var method by remember { mutableStateOf(PaymentMethods.CASH) }
        var recurring by remember { mutableStateOf("NONE") }
        var receiptUri by remember { mutableStateOf<String?>(null) }
        val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) receiptUri = uri.toString()
        }

        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text(s.addExpense) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("RENT", "SALARY", "UTILITY", "TRANSPORT", "MISC")) { c ->
                            FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c) })
                        }
                    }
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(s.expenseTitle) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = amtText, onValueChange = { amtText = it }, label = { Text(s.amount) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf(PaymentMethods.CASH, PaymentMethods.BKASH, PaymentMethods.NAGAD, PaymentMethods.CARD)) { m ->
                            FilterChip(selected = method == m, onClick = { method = m }, label = { Text(m) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("NONE" to s.none, "WEEKLY" to s.weekly, "MONTHLY" to s.monthly).forEach { (k, l) ->
                            FilterChip(selected = recurring == k, onClick = { recurring = k }, label = { Text(l) })
                        }
                    }
                    OutlinedButton(onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (receiptUri == null) "Attach Receipt" else "Receipt Attached ✓")
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val amt = MoneyMath.parsePaisa(amtText) ?: return@Button
                    onSaveExpense(category, title, amt, SyncClock.todayKey(), method, recurring, receiptUri, "") { showAdd = false }
                }) { Text(s.save) }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text(s.cancel) } }
        )
    }
}
