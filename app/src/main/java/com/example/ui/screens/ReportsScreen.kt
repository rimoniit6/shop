package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.MoneyMath
import com.example.core.SyncClock
import com.example.data.*
import com.example.l10n.LocalStrings
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSynced

@Composable
fun ReportsScreen(
    products: List<ProductWithStock>,
    sales: List<SaleWithItems>,
    saleItems: List<SaleItemEntity>,
    customers: List<CustomerWithDue>,
    expenses: List<ExpenseEntity>,
    settings: SettingsEntity,
    onExportPnlPdf: (ProfitAndLossReport, String) -> Unit
) {
    val s = LocalStrings.current
    val bn = settings.language == "bn"
    val cur = settings.currencySymbol
    var tab by remember { mutableIntStateOf(0) } // 0 P&L, 1 Sales, 2 Stock, 3 Aging
    var range by remember { mutableIntStateOf(30) } // 7, 30, 0 = all

    val fromIso = remember(range) {
        if (range == 0) null else SyncClock.daysAgoIso(range)
    }
    val rawSales = remember(sales) { sales.map { it.sale } }
    val pnl = remember(rawSales, saleItems, expenses, fromIso) {
        ShopCalculations.calculateProfitAndLoss(rawSales, saleItems, expenses, fromIso = fromIso)
    }
    val aging = remember(customers) { ShopCalculations.calculateDueAging(customers) }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(s.pnlTab) })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(s.salesReportTab) })
            Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text(s.stockReportTab) })
            Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text(s.dueAgingTab) })
        }

        // Date range selector
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(selected = range == 7, onClick = { range = 7 }, label = { Text(s.days7) })
            FilterChip(selected = range == 30, onClick = { range = 30 }, label = { Text(s.days30) })
            FilterChip(selected = range == 0, onClick = { range = 0 }, label = { Text(s.allTime) })
            Spacer(Modifier.weight(1f))
            if (tab == 0) {
                FilledTonalIconButton(onClick = {
                    val label = if (range == 0) s.allTime else "Last $range days"
                    onExportPnlPdf(pnl, label)
                }) {
                    Icon(Icons.Outlined.PictureAsPdf, contentDescription = s.exportPdf)
                }
            }
        }

        when (tab) {
            0 -> {
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        ElevatedCard(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.elevatedCardColors(
                                containerColor = if (pnl.netProfitPaisa >= 0) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer
                            )
                        ) {
                            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(s.netProfit, style = MaterialTheme.typography.labelLarge)
                                Text(
                                    MoneyMath.formatMoney(pnl.netProfitPaisa, cur, bn),
                                    style = MaterialTheme.typography.displaySmall.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold),
                                    color = if (pnl.netProfitPaisa >= 0) StatusSynced else StatusError
                                )
                            }
                        }
                    }
                    item {
                        ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                ReportRow(s.salesExVat, MoneyMath.formatMoney(pnl.salesExVatPaisa, cur, bn), StatusSynced)
                                ReportRow(s.returnsExVat, "-${MoneyMath.formatMoney(pnl.returnsExVatPaisa, cur, bn)}", StatusError)
                                ReportRow(s.cogs, "-${MoneyMath.formatMoney(pnl.cogsPaisa, cur, bn)}", StatusError)
                                ReportRow(s.operatingExpenses, "-${MoneyMath.formatMoney(pnl.expensesPaisa, cur, bn)}", StatusError)
                                HorizontalDivider()
                                ReportRow(s.netProfit, MoneyMath.formatMoney(pnl.netProfitPaisa, cur, bn), if (pnl.netProfitPaisa >= 0) StatusSynced else StatusError, bold = true)
                            }
                        }
                    }
                    item {
                        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                ReportRow("VAT Collected", MoneyMath.formatMoney(pnl.vatCollectedPaisa, cur, bn), MaterialTheme.colorScheme.onSurface)
                                Text(s.vatNote, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            1 -> {
                val byMethod = remember(rawSales, fromIso) {
                    rawSales.filter { !it.deleted && it.status == "COMPLETED" && (fromIso == null || it.createdAt >= fromIso) }
                        .groupBy { it.paymentMethod }
                        .mapValues { (_, list) -> list.sumOf { it.totalPaisa } }
                        .entries.sortedByDescending { it.value }
                }
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item { Text("By Payment Method", style = MaterialTheme.typography.titleMedium) }
                    items(byMethod) { (method, total) ->
                        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(method, style = MaterialTheme.typography.titleSmall)
                                Text(MoneyMath.formatMoney(total, cur, bn), style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold))
                            }
                        }
                    }
                }
            }

            2 -> {
                val totalValue = products.sumOf { it.stockValuePaisa }
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ReportRow(s.stockValue, MoneyMath.formatMoney(totalValue, cur, bn), MaterialTheme.colorScheme.primary, bold = true)
                                ReportRow(s.lowStock, products.count { it.isLowStock }.toString(), StatusError)
                                ReportRow(s.outOfStock, products.count { it.isOutOfStock }.toString(), StatusError)
                            }
                        }
                    }
                    items(products.sortedByDescending { it.stockValuePaisa }, key = { it.product.id }) { p ->
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.product.name, style = MaterialTheme.typography.bodyMedium)
                                    Text("${MoneyMath.formatQty(p.stockThousandths, bn)} ${p.product.unit}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(MoneyMath.formatMoney(p.stockValuePaisa, cur, bn), style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMono))
                            }
                        }
                    }
                }
            }

            3 -> {
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                ReportRow("0–30 days", MoneyMath.formatMoney(aging.days0To30, cur, bn), MaterialTheme.colorScheme.onSurface)
                                ReportRow("31–60 days", MoneyMath.formatMoney(aging.days31To60, cur, bn), MaterialTheme.colorScheme.secondary)
                                ReportRow("61–90 days", MoneyMath.formatMoney(aging.days61To90, cur, bn), StatusError)
                                ReportRow("90+ days", MoneyMath.formatMoney(aging.days90Plus, cur, bn), StatusError)
                                HorizontalDivider()
                                ReportRow(s.totalDue, MoneyMath.formatMoney(aging.total, cur, bn), StatusError, bold = true)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportRow(label: String, value: String, valueColor: Color, bold: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = if (bold) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
        Text(
            value,
            style = (if (bold) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
                .copy(fontFamily = JetBrainsMono, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium),
            color = valueColor
        )
    }
}
