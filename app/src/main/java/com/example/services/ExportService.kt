package com.example.services

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.core.BarcodeAndChecksum
import com.example.core.MoneyMath
import com.example.core.SyncClock
import com.example.data.CsvImportPreviewRow
import com.example.data.ProductWithStock
import com.example.data.ProfitAndLossReport
import com.example.data.SaleWithItems
import com.example.data.SettingsEntity
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Handles PDF invoices/thermal receipts (rendered via Android's HarfBuzz text shaper for crisp Bengali conjuncts),
 * RFC-4180 CSV export/import preview, full ZIP export/import, and Share / WhatsApp / SMS intents.
 */
class ExportService(private val context: Context) {

    private fun exportDir(): File {
        val dir = File(context.cacheDir, "exports")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun uriForFile(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    fun shareFile(file: File, mimeType: String, chooserTitle: String) {
        val uri = uriForFile(file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    fun sendSmsReminder(phone: String, message: String) {
        val uri = Uri.parse("smsto:${phone.trim()}")
        val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun sendWhatsAppReminder(phone: String, message: String) {
        val digits = phone.filter { it.isDigit() }
        val encoded = URLEncoder.encode(message, "UTF-8")
        val url = if (digits.isNotEmpty()) "https://wa.me/$digits?text=$encoded" else "https://wa.me/?text=$encoded"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun generateInvoicePdf(saleWithItems: SaleWithItems, settings: SettingsEntity): File {
        val isThermal58 = settings.receiptWidthMm == 58
        val pageWidth = if (isThermal58) 226 else 310
        val estimatedHeight = 360 + (saleWithItems.items.size * 28)
        val doc = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, estimatedHeight, 1).create()
        val page = doc.startPage(pageInfo)
        val canvas = page.canvas

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = 9.5f
        }
        val boldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 10f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val linePaint = Paint().apply {
            color = Color.GRAY
            strokeWidth = 0.8f
        }

        val cx = pageWidth / 2f
        val left = 12f
        val right = pageWidth - 12f
        var y = 26f

        canvas.drawText(settings.shopName, cx, y, titlePaint); y += 14f
        bodyPaint.textAlign = Paint.Align.CENTER
        if (settings.shopAddress.isNotBlank()) { canvas.drawText(settings.shopAddress, cx, y, bodyPaint); y += 12f }
        if (settings.shopPhone.isNotBlank()) { canvas.drawText("Tel: ${settings.shopPhone}", cx, y, bodyPaint); y += 12f }
        if (settings.vatNumber.isNotBlank()) { canvas.drawText("VAT: ${settings.vatNumber}", cx, y, bodyPaint); y += 12f }

        canvas.drawLine(left, y, right, y, linePaint); y += 14f
        bodyPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("Invoice: ${saleWithItems.sale.invoiceNumber}", left, y, boldPaint); y += 12f
        canvas.drawText("Date: ${SyncClock.formatLocalDisplay(saleWithItems.sale.createdAt, "dd MMM yy, hh:mm a")}", left, y, bodyPaint); y += 12f
        canvas.drawText("Customer: ${saleWithItems.customerName ?: "Walk-in"}", left, y, bodyPaint); y += 12f
        canvas.drawLine(left, y, right, y, linePaint); y += 14f

        val bn = settings.language == "bn"
        val cur = settings.currencySymbol
        for (item in saleWithItems.items) {
            bodyPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(item.productName, left, y, boldPaint); y += 12f
            val qtyStr = "${MoneyMath.formatQty(item.qtyThousandths, bn)} x ${MoneyMath.formatMoney(item.unitPricePaisa, cur, bn)}"
            canvas.drawText(qtyStr, left, y, bodyPaint)
            bodyPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(MoneyMath.formatMoney(item.lineTotalPaisa, cur, bn), right, y, bodyPaint)
            y += 14f
        }

        canvas.drawLine(left, y, right, y, linePaint); y += 14f
        fun drawRow(label: String, value: String, bold: Boolean = false) {
            val p = if (bold) boldPaint else bodyPaint
            p.textAlign = Paint.Align.LEFT; canvas.drawText(label, left, y, p)
            p.textAlign = Paint.Align.RIGHT; canvas.drawText(value, right, y, p)
            y += 13f
        }
        drawRow("Subtotal", MoneyMath.formatMoney(saleWithItems.sale.subtotalPaisa, cur, bn))
        if (saleWithItems.sale.discountPaisa > 0L) {
            drawRow("Discount", "-${MoneyMath.formatMoney(saleWithItems.sale.discountPaisa, cur, bn)}")
        }
        if (saleWithItems.sale.vatPaisa > 0L) {
            drawRow("VAT", MoneyMath.formatMoney(saleWithItems.sale.vatPaisa, cur, bn))
        }
        drawRow("TOTAL", MoneyMath.formatMoney(saleWithItems.sale.totalPaisa, cur, bn), bold = true)
        drawRow("Paid (${saleWithItems.sale.paymentMethod})", MoneyMath.formatMoney(saleWithItems.sale.paidPaisa, cur, bn))
        if (saleWithItems.duePaisa > 0L) {
            drawRow("Due", MoneyMath.formatMoney(saleWithItems.duePaisa, cur, bn), bold = true)
        }

        y += 8f
        // QR Code verification matrix
        val qr = BarcodeAndChecksum.generateQrMatrix("${saleWithItems.sale.invoiceNumber}|${saleWithItems.sale.totalPaisa}")
        val cell = 2.6f
        val qrSize = qr.size * cell
        val qrLeft = cx - qrSize / 2f
        val qrPaint = Paint().apply { color = Color.BLACK }
        for (r in qr.indices) {
            for (c in qr[r].indices) {
                if (qr[r][c]) {
                    canvas.drawRect(qrLeft + c * cell, y + r * cell, qrLeft + (c + 1) * cell, y + (r + 1) * cell, qrPaint)
                }
            }
        }
        y += qrSize + 16f
        bodyPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(settings.invoiceFooter, cx, y, bodyPaint)

        doc.finishPage(page)
        val outFile = File(exportDir(), "${saleWithItems.sale.invoiceNumber}.pdf")
        FileOutputStream(outFile).use { doc.writeTo(it) }
        doc.close()
        return outFile
    }

    fun generateProfitLossPdf(
        report: ProfitAndLossReport,
        periodLabel: String,
        settings: SettingsEntity
    ): File {
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val canvas = page.canvas
        val hPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 106, 87)
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = 13f
        }
        val boldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        val cur = settings.currencySymbol
        val bn = settings.language == "bn"
        var y = 60f
        canvas.drawText("${settings.shopName} — Profit & Loss", 40f, y, hPaint); y += 26f
        canvas.drawText("Period: $periodLabel", 40f, y, bPaint); y += 18f
        canvas.drawText("Generated: ${SyncClock.formatLocalDisplay(SyncClock.nowIso())}", 40f, y, bPaint); y += 36f

        fun drawLine(label: String, value: String, strong: Boolean = false) {
            val p = if (strong) boldPaint else bPaint
            p.textAlign = Paint.Align.LEFT; canvas.drawText(label, 40f, y, p)
            p.textAlign = Paint.Align.RIGHT; canvas.drawText(value, 540f, y, p)
            y += 28f
        }
        drawLine("Sales (ex-VAT)", MoneyMath.formatMoney(report.salesExVatPaisa, cur, bn))
        drawLine("Returns (ex-VAT)", "-${MoneyMath.formatMoney(report.returnsExVatPaisa, cur, bn)}")
        drawLine("Cost of Goods Sold (COGS)", "-${MoneyMath.formatMoney(report.cogsPaisa, cur, bn)}")
        drawLine("Operating Expenses", "-${MoneyMath.formatMoney(report.expensesPaisa, cur, bn)}")
        y += 10f
        drawLine("Net Profit", MoneyMath.formatMoney(report.netProfitPaisa, cur, bn), strong = true)
        y += 16f
        drawLine("VAT Collected (not counted as income)", MoneyMath.formatMoney(report.vatCollectedPaisa, cur, bn))

        doc.finishPage(page)
        val outFile = File(exportDir(), "shopstock_pnl_${SyncClock.todayKey()}.pdf")
        FileOutputStream(outFile).use { doc.writeTo(it) }
        doc.close()
        return outFile
    }

    fun exportProductsCsv(products: List<ProductWithStock>): File {
        val sb = StringBuilder()
        sb.appendLine("name,sku,barcode,unit,purchase_price,selling_price,stock_qty,min_stock")
        for (p in products) {
            fun esc(v: String) = if (v.contains(",") || v.contains("\"")) "\"${v.replace("\"", "\"\"")}\"" else v
            sb.appendLine(
                listOf(
                    esc(p.product.name),
                    esc(p.product.sku),
                    esc(p.product.barcode),
                    esc(p.product.unit),
                    MoneyMath.formatPlainAmount(p.product.purchasePricePaisa),
                    MoneyMath.formatPlainAmount(p.product.sellingPricePaisa),
                    MoneyMath.formatQty(p.stockThousandths),
                    MoneyMath.formatQty(p.product.minStockThousandths)
                ).joinToString(",")
            )
        }
        val file = File(exportDir(), "products_${SyncClock.todayKey()}.csv")
        file.writeText(sb.toString(), Charsets.UTF_8)
        return file
    }

    fun parseProductsCsvPreview(csvText: String): List<CsvImportPreviewRow> {
        val lines = csvText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()
        val dataLines = if (lines.first().lowercase().contains("name")) lines.drop(1) else lines
        return dataLines.mapIndexed { idx, line ->
            val cols = line.split(",").map { it.trim().removeSurrounding("\"") }
            val name = cols.getOrNull(0).orEmpty()
            val sku = cols.getOrNull(1).orEmpty()
            val barcode = cols.getOrNull(2).orEmpty()
            val unit = cols.getOrNull(3).orEmpty().ifEmpty { "pcs" }
            val buy = MoneyMath.parsePaisa(cols.getOrNull(4).orEmpty())
            val sell = MoneyMath.parsePaisa(cols.getOrNull(5).orEmpty())
            val qty = cols.getOrNull(6)?.let { MoneyMath.parseQtyThousandths(it) } ?: 0L
            val minStock = cols.getOrNull(7)?.let { MoneyMath.parseQtyThousandths(it) } ?: 5_000L
            val err = when {
                name.isBlank() -> "Missing name"
                buy == null -> "Invalid purchase price"
                sell == null -> "Invalid selling price"
                else -> null
            }
            CsvImportPreviewRow(
                rowNumber = idx + 1,
                name = name,
                sku = sku,
                barcode = barcode,
                unit = unit,
                purchasePricePaisa = buy ?: 0L,
                sellingPricePaisa = sell ?: 0L,
                openingQtyThousandths = qty,
                minStockThousandths = minStock,
                error = err
            )
        }
    }

    fun exportBackupZip(snapshotJson: String): File {
        val file = File(exportDir(), "shopstock_backup_${SyncClock.todayKey()}.zip")
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            zos.putNextEntry(ZipEntry("shopstock_snapshot.json"))
            zos.write(snapshotJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return file
    }

    fun readSnapshotJsonFromZip(uri: Uri): Result<String> = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            ZipInputStream(stream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name.endsWith(".json")) {
                        return@runCatching zis.readBytes().toString(Charsets.UTF_8)
                    }
                    entry = zis.nextEntry
                }
            }
        }
        error("No JSON snapshot found in ZIP file")
    }
}
