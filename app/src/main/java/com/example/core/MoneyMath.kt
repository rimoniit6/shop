package com.example.core

import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.roundToLong

/**
 * Exact integer arithmetic for ShopStock Manager.
 * - Money is stored as Long paisa (100 paisa = 1 currency unit, e.g. ৳1.00).
 * - Quantity is stored as Long thousandths (1000 = 1.000 unit).
 * - Rates (discount %, VAT %) are stored as Int basis points (100 bps = 1%, 1500 bps = 15%).
 */
object MoneyMath {
    const val PAISA_PER_UNIT = 100L
    const val QTY_SCALE = 1000L
    const val BPS_SCALE = 10_000L

    fun lineSubtotalPaisa(unitPricePaisa: Long, qtyThousandths: Long): Long {
        require(unitPricePaisa >= 0L) { "Unit price cannot be negative" }
        require(qtyThousandths >= 0L) { "Quantity cannot be negative" }
        // Exact integer multiply with half-up rounding to avoid float drift
        val numerator = unitPricePaisa * qtyThousandths
        return (numerator + QTY_SCALE / 2L) / QTY_SCALE
    }

    fun applyBasisPoints(amountPaisa: Long, bps: Int): Long {
        if (amountPaisa <= 0L || bps <= 0) return 0L
        val numerator = amountPaisa * bps.toLong()
        return (numerator + BPS_SCALE / 2L) / BPS_SCALE
    }

    fun parsePaisa(input: String): Long? {
        val cleaned = toLatinDigits(input.trim())
            .replace(",", "")
            .replace("৳", "")
            .replace("$", "")
            .trim()
        if (cleaned.isEmpty()) return null
        return try {
            val parts = cleaned.split(".")
            if (parts.size > 2) return null
            val whole = parts[0].ifEmpty { "0" }.toLong()
            if (whole < 0L) return null
            val frac = if (parts.size == 2) {
                val f = parts[1].take(2).padEnd(2, '0')
                f.toLong()
            } else {
                0L
            }
            whole * PAISA_PER_UNIT + frac
        } catch (_: NumberFormatException) {
            null
        }
    }

    fun parseQtyThousandths(input: String): Long? {
        val cleaned = toLatinDigits(input.trim()).replace(",", "").trim()
        if (cleaned.isEmpty()) return null
        return try {
            val parts = cleaned.split(".")
            if (parts.size > 2) return null
            val whole = parts[0].ifEmpty { "0" }.toLong()
            if (whole < 0L) return null
            val frac = if (parts.size == 2) {
                val f = parts[1].take(3).padEnd(3, '0')
                f.toLong()
            } else {
                0L
            }
            whole * QTY_SCALE + frac
        } catch (_: NumberFormatException) {
            null
        }
    }

    fun parseBps(percentInput: String): Int? {
        val cleaned = toLatinDigits(percentInput.trim()).replace("%", "").trim()
        if (cleaned.isEmpty()) return null
        return try {
            val value = cleaned.toDouble()
            if (value < 0.0 || value > 100.0) return null
            (value * 100.0).roundToLong().toInt()
        } catch (_: NumberFormatException) {
            null
        }
    }

    fun formatMoney(
        paisa: Long,
        currencySymbol: String = "৳",
        bengaliDigits: Boolean = false,
        showDecimals: Boolean = true
    ): String {
        val isNegative = paisa < 0L
        val absPaisa = if (isNegative) -paisa else paisa
        val whole = absPaisa / PAISA_PER_UNIT
        val frac = absPaisa % PAISA_PER_UNIT
        val wholeFormatted = DecimalFormat("#,##0").format(whole)
        val raw = if (!showDecimals && frac == 0L) {
            "$currencySymbol$wholeFormatted"
        } else {
            val fracStr = frac.toString().padStart(2, '0')
            "$currencySymbol$wholeFormatted.$fracStr"
        }
        val signed = if (isNegative) "-$raw" else raw
        return if (bengaliDigits) toBengaliDigits(signed) else signed
    }

    fun formatPlainAmount(paisa: Long): String {
        val whole = paisa / PAISA_PER_UNIT
        val frac = kotlin.math.abs(paisa % PAISA_PER_UNIT)
        return if (frac == 0L) "$whole" else "$whole.${frac.toString().padStart(2, '0')}"
    }

    fun formatQty(thousandths: Long, bengaliDigits: Boolean = false): String {
        val isNegative = thousandths < 0L
        val abs = if (isNegative) -thousandths else thousandths
        val whole = abs / QTY_SCALE
        val frac = abs % QTY_SCALE
        val raw = if (frac == 0L) {
            whole.toString()
        } else {
            val trimmed = frac.toString().padStart(3, '0').trimEnd('0')
            "$whole.$trimmed"
        }
        val signed = if (isNegative) "-$raw" else raw
        return if (bengaliDigits) toBengaliDigits(signed) else signed
    }

    fun formatBps(bps: Int, bengaliDigits: Boolean = false): String {
        val whole = bps / 100
        val frac = bps % 100
        val raw = if (frac == 0) "$whole%" else "$whole.${frac.toString().padStart(2, '0').trimEnd('0')}%"
        return if (bengaliDigits) toBengaliDigits(raw) else raw
    }

    fun formatInvoiceNumber(prefix: String, sequence: Long): String {
        return "${prefix.trim().ifEmpty { "INV" }}-${sequence.toString().padStart(5, '0')}"
    }

    /**
     * Profit = (Sales ex-VAT - Returns ex-VAT) - COGS - Expenses.
     * VAT is explicitly excluded from income.
     */
    fun calculateNetProfitPaisa(
        salesExVatPaisa: Long,
        returnsExVatPaisa: Long,
        cogsPaisa: Long,
        expensesPaisa: Long
    ): Long {
        return (salesExVatPaisa - returnsExVatPaisa) - cogsPaisa - expensesPaisa
    }

    fun toBengaliDigits(input: String): String {
        val bnDigits = charArrayOf('০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯')
        return buildString(input.length) {
            for (ch in input) {
                if (ch in '0'..'9') append(bnDigits[ch - '0']) else append(ch)
            }
        }
    }

    fun toLatinDigits(input: String): String {
        return buildString(input.length) {
            for (ch in input) {
                if (ch in '০'..'৯') append('0' + (ch - '০')) else append(ch)
            }
        }
    }
}

object SyncClock {
    private val isoFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
    }

    private val dayFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
    }

    private val monthFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
    }

    fun newId(): String = UUID.randomUUID().toString()

    fun nowIso(nowMs: Long = System.currentTimeMillis()): String =
        isoFormat.get()!!.format(Date(nowMs))

    fun monotonicNowIso(previousIso: String?, nowMs: Long = System.currentTimeMillis()): String {
        val prevMs = previousIso?.let { parseIsoMillis(it) } ?: 0L
        val target = maxOf(nowMs, prevMs + 1L)
        return nowIso(target)
    }

    fun parseIsoMillis(iso: String?): Long {
        if (iso.isNullOrBlank()) return 0L
        return try {
            isoFormat.get()!!.parse(iso)?.time ?: 0L
        } catch (_: Exception) {
            try {
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(iso)?.time ?: 0L
            } catch (_: Exception) {
                0L
            }
        }
    }

    fun partitionMonth(iso: String): String {
        return if (iso.length >= 7) iso.substring(0, 7) else monthFormat.get()!!.format(Date())
    }

    fun todayKey(nowMs: Long = System.currentTimeMillis()): String =
        dayFormat.get()!!.format(Date(nowMs))

    fun daysAgoIso(days: Int, nowMs: Long = System.currentTimeMillis()): String {
        val millis = nowMs - days * 86_400_000L
        return nowIso(millis)
    }

    fun formatLocalDisplay(iso: String?, pattern: String = "dd MMM yyyy, hh:mm a"): String {
        if (iso.isNullOrBlank()) return "—"
        val ms = parseIsoMillis(iso)
        if (ms <= 0L) return iso
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))
    }

    fun formatShortDate(iso: String?, pattern: String = "dd MMM yyyy"): String {
        if (iso.isNullOrBlank()) return "—"
        val ms = parseIsoMillis(iso)
        if (ms <= 0L) return iso.take(10)
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))
    }
}
