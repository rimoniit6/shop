package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.BarcodeAndChecksum
import com.example.core.MoneyMath
import com.example.data.DailySalesPoint
import com.example.data.SyncStatusKind
import com.example.data.SyncStatusState
import com.example.l10n.LocalStrings
import com.example.ui.theme.*

@Composable
fun SyncStatusPill(
    status: SyncStatusState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
    val (bg, fg, icon, label) = when (status.kind) {
        SyncStatusKind.SYNCED -> Quad(StatusSyncedBg, StatusSynced, Icons.Outlined.CloudDone, s.syncSynced)
        SyncStatusKind.SYNCING -> Quad(StatusSyncingBg, StatusSyncing, Icons.Outlined.CloudSync, s.syncSyncing)
        SyncStatusKind.OFFLINE -> Quad(
            StatusOfflineBg,
            StatusOffline,
            Icons.Outlined.CloudOff,
            if (status.pendingCount > 0) "${s.syncOffline} (${status.pendingCount})" else s.syncOffline
        )
        SyncStatusKind.ERROR -> Quad(StatusErrorBg, StatusError, Icons.Outlined.ErrorOutline, s.syncError)
    }

    Surface(
        shape = RoundedCornerShape(50),
        color = bg,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .testTag("sync_status_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(15.dp))
            Text(
                text = label,
                color = fg,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1
            )
        }
    }
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

@Composable
fun OfflineBanner(visible: Boolean, pendingCount: Int, modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    AnimatedVisibility(visible = visible, modifier = modifier) {
        Surface(
            color = StatusOfflineBg,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.WifiOff, contentDescription = null, tint = StatusOffline, modifier = Modifier.size(16.dp))
                Text(
                    text = if (pendingCount > 0) "${s.offlineBanner} ($pendingCount)" else s.offlineBanner,
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberOnContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun KpiMetricCard(
    title: String,
    value: String,
    icon: ImageVector,
    tint: Color,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    ElevatedCard(
        modifier = modifier.then(
            if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
        ),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(tint.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = title, tint = tint, modifier = Modifier.size(18.dp))
                }
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = tint,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun SalesBarChart(
    points: List<DailySalesPoint>,
    currencySymbol: String,
    bengaliDigits: Boolean,
    modifier: Modifier = Modifier
) {
    val barPrimary = MaterialTheme.colorScheme.primary
    val barSecondary = MaterialTheme.colorScheme.secondary
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val maxVal = (points.maxOfOrNull { it.salesPaisa } ?: 1L).coerceAtLeast(100L)

    Column(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(145.dp)
                .padding(top = 8.dp, bottom = 4.dp)
        ) {
            val chartH = size.height - 8f
            val count = points.size.coerceAtLeast(1)
            val step = size.width / count
            val barWidth = (step * 0.56f).coerceIn(4f, 44f)

            // Horizontal guide lines
            for (i in 0..2) {
                val y = chartH * i / 2f
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f
                )
            }

            points.forEachIndexed { idx, pt ->
                val ratio = pt.salesPaisa.toFloat() / maxVal.toFloat()
                val h = (ratio * (chartH - 6f)).coerceAtLeast(if (pt.salesPaisa > 0) 6f else 2f)
                val x = idx * step + (step - barWidth) / 2f
                val isLast = idx == points.lastIndex
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        if (isLast) listOf(barSecondary, barSecondary.copy(alpha = 0.7f))
                        else listOf(barPrimary, barPrimary.copy(alpha = 0.55f))
                    ),
                    topLeft = Offset(x, chartH - h),
                    size = Size(barWidth, h),
                    cornerRadius = CornerRadius(6f, 6f)
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val step = if (points.size > 10) 5 else 1
            points.forEachIndexed { idx, pt ->
                if (idx % step == 0 || idx == points.lastIndex) {
                    Text(
                        text = if (bengaliDigits) MoneyMath.toBengaliDigits(pt.label) else pt.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = labelColor
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Max: ${MoneyMath.formatMoney(maxVal, currencySymbol, bengaliDigits, showDecimals = false)}",
            style = MaterialTheme.typography.labelSmall,
            color = labelColor
        )
    }
}

@Composable
fun BarcodeCanvasView(code: String, modifier: Modifier = Modifier) {
    val bits = BarcodeAndChecksum.generateBarcodeBits(code)
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(Color.White, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            val bw = size.width / bits.size.coerceAtLeast(1)
            bits.forEachIndexed { idx, on ->
                if (on) {
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(idx * bw, 0f),
                        size = Size(bw + 0.5f, size.height)
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = code.ifBlank { "—" },
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun QrCodeCanvasView(payload: String, modifier: Modifier = Modifier) {
    val matrix = BarcodeAndChecksum.generateQrMatrix(payload)
    Box(
        modifier = modifier
            .background(Color.White, RoundedCornerShape(10.dp))
            .padding(8.dp)
    ) {
        Canvas(modifier = Modifier.size(112.dp)) {
            val n = matrix.size
            val cell = size.width / n
            for (r in 0 until n) {
                for (c in 0 until n) {
                    if (matrix[r][c]) {
                        drawRect(
                            color = Color.Black,
                            topLeft = Offset(c * cell, r * cell),
                            size = Size(cell + 0.4f, cell + 0.4f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun EmptyStateCard(
    message: String,
    icon: ImageVector = Icons.Outlined.Inbox,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun ConfirmDestructiveDialog(
    title: String,
    message: String,
    confirmText: String,
    cancelText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = { Text(message, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(cancelText) }
        }
    )
}
