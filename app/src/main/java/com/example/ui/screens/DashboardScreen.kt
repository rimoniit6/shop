package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.MoneyMath
import com.example.data.DashboardSnapshot
import com.example.data.SettingsEntity
import com.example.l10n.LocalStrings
import com.example.ui.components.KpiMetricCard
import com.example.ui.components.SalesBarChart
import com.example.ui.theme.*

@Composable
fun DashboardScreen(
    dashboard: DashboardSnapshot,
    settings: SettingsEntity,
    onNewSale: () -> Unit,
    onAddProduct: () -> Unit,
    onOpenPurchases: () -> Unit,
    onOpenExpenses: () -> Unit,
    onOpenCustomers: () -> Unit,
    onOpenConflicts: () -> Unit,
    onOpenLowStock: () -> Unit
) {
    val s = LocalStrings.current
    val bn = settings.language == "bn"
    val cur = settings.currencySymbol
    var chartDays by remember { mutableIntStateOf(7) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Hero card: Today's Sales
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(EmeraldPrimary, EmeraldDark)
                        )
                    )
                    .padding(20.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = settings.shopName,
                                style = MaterialTheme.typography.labelMedium,
                                color = MintContainer
                            )
                            Text(
                                text = s.todaySales,
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White.copy(alpha = 0.9f)
                            )
                        }
                        Surface(
                            color = Color.White.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = "${if (bn) MoneyMath.toBengaliDigits(dashboard.todayBillsCount.toString()) else dashboard.todayBillsCount} ${s.bills}",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }

                    Text(
                        text = MoneyMath.formatMoney(dashboard.todaySalesPaisa, cur, bn),
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontFamily = JetBrainsMono,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = Color.White
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${s.pendingChanges}: ${if (bn) MoneyMath.toBengaliDigits(dashboard.pendingSyncCount.toString()) else dashboard.pendingSyncCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MintContainer
                        )
                        Button(
                            onClick = onNewSale,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MintContainer,
                                contentColor = MintOnContainer
                            ),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.testTag("hero_new_sale_button")
                        ) {
                            Icon(Icons.Outlined.PointOfSale, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(s.newSale, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Quick Actions Strip
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(s.quickActions, style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    QuickActionTile(s.newSale, Icons.Outlined.PointOfSale, EmeraldPrimary, onNewSale, Modifier.weight(1f))
                    QuickActionTile(s.addProduct, Icons.Outlined.AddBox, SlateTertiary, onAddProduct, Modifier.weight(1f))
                    QuickActionTile(s.addPurchase, Icons.Outlined.LocalShipping, AmberSecondary, onOpenPurchases, Modifier.weight(1f))
                    QuickActionTile(s.addExpense, Icons.Outlined.Payments, Color(0xFFB45309), onOpenExpenses, Modifier.weight(1f))
                }
            }
        }

        // 2x2 KPI Grid
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    KpiMetricCard(
                        title = s.stockValue,
                        value = MoneyMath.formatMoney(dashboard.stockValuePaisa, cur, bn, showDecimals = false),
                        icon = Icons.Outlined.Inventory2,
                        tint = EmeraldPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    KpiMetricCard(
                        title = s.totalDue,
                        value = MoneyMath.formatMoney(dashboard.totalCustomerDuePaisa, cur, bn, showDecimals = false),
                        icon = Icons.Outlined.AccountBalanceWallet,
                        tint = AmberSecondary,
                        onClick = onOpenCustomers,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    KpiMetricCard(
                        title = s.lowStock,
                        value = if (bn) MoneyMath.toBengaliDigits((dashboard.lowStockCount + dashboard.outOfStockCount).toString())
                        else (dashboard.lowStockCount + dashboard.outOfStockCount).toString(),
                        subtitle = "${s.outOfStock}: ${dashboard.outOfStockCount}",
                        icon = Icons.Outlined.WarningAmber,
                        tint = StatusError,
                        onClick = onOpenLowStock,
                        modifier = Modifier.weight(1f)
                    )
                    KpiMetricCard(
                        title = s.cashInHand,
                        value = MoneyMath.formatMoney(dashboard.cashInHandPaisa, cur, bn, showDecimals = false),
                        icon = Icons.Outlined.Savings,
                        tint = SlateTertiary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Sales Chart (7 or 30 days)
        item {
            ElevatedCard(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(s.salesTrend, style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = chartDays == 7,
                                onClick = { chartDays = 7 },
                                label = { Text(s.days7, style = MaterialTheme.typography.labelSmall) }
                            )
                            FilterChip(
                                selected = chartDays == 30,
                                onClick = { chartDays = 30 },
                                label = { Text(s.days30, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    SalesBarChart(
                        points = if (chartDays == 7) dashboard.sales7Days else dashboard.sales30Days,
                        currencySymbol = cur,
                        bengaliDigits = bn
                    )
                }
            }
        }

        // Shop Modules shortcuts
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(s.manageModules, style = MaterialTheme.typography.titleMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        ModuleChipCard(s.customersDues, Icons.Outlined.Groups, AmberSecondary, dashboard.totalCustomerDuePaisa > 0, null, onOpenCustomers)
                    }
                    item {
                        ModuleChipCard(s.purchasesSuppliers, Icons.Outlined.LocalShipping, SlateTertiary, false, null, onOpenPurchases)
                    }
                    item {
                        ModuleChipCard(s.expenses, Icons.AutoMirrored.Outlined.ReceiptLong, EmeraldPrimary, false, null, onOpenExpenses)
                    }
                    item {
                        ModuleChipCard(
                            s.conflicts,
                            Icons.Outlined.CompareArrows,
                            StatusError,
                            dashboard.conflictCount > 0,
                            if (dashboard.conflictCount > 0) dashboard.conflictCount.toString() else null,
                            onOpenConflicts
                        )
                    }
                }
            }
        }

        // Top Products
        if (dashboard.topProducts.isNotEmpty()) {
            item {
                Text(s.topProducts, style = MaterialTheme.typography.titleMedium)
            }
            items(dashboard.topProducts, key = { it.productId }) { stat ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stat.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
                            Text(
                                "${s.quantity}: ${MoneyMath.formatQty(stat.qtyThousandths, bn)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            MoneyMath.formatMoney(stat.revenuePaisa, cur, bn),
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMono),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickActionTile(
    label: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
            }
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@Composable
private fun ModuleChipCard(
    title: String,
    icon: ImageVector,
    tint: Color,
    highlight: Boolean,
    badge: String?,
    onClick: () -> Unit
) {
    ElevatedCard(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (highlight) tint.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface
        ),
        modifier = Modifier
            .width(156.dp)
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = title, tint = tint, modifier = Modifier.size(22.dp))
                if (badge != null) {
                    Badge(containerColor = StatusError) { Text(badge, color = Color.White) }
                }
            }
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
        }
    }
}
