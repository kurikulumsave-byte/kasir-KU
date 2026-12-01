package com.example.util

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.example.domain.model.CashFlowRecord
import com.example.domain.model.FinancialSummary
import com.example.domain.model.Product
import com.example.domain.model.TransactionRecord
import java.io.File
import java.io.FileOutputStream

object PdfExporter {

    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 36f

    fun exportFinancialReportPdf(
        context: Context,
        storeName: String,
        periodLabel: String,
        summary: FinancialSummary,
        transactions: List<TransactionRecord>,
        cashFlows: List<CashFlowRecord>
    ): File {
        val doc = PdfDocument()
        var pageNum = 1
        var pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNum).create()
        var page = doc.startPage(pageInfo)
        var canvas = page.canvas
        var y = MARGIN

        val titlePaint = Paint().apply {
            color = Color.parseColor("#0F172A")
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subtitlePaint = Paint().apply {
            color = Color.parseColor("#475569")
            textSize = 11f
        }
        val sectionPaint = Paint().apply {
            color = Color.parseColor("#1D4ED8")
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bodyPaint = Paint().apply {
            color = Color.parseColor("#0F172A")
            textSize = 10f
        }
        val boldPaint = Paint().apply {
            color = Color.parseColor("#0F172A")
            textSize = 10f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val linePaint = Paint().apply {
            color = Color.parseColor("#E2E8F0")
            strokeWidth = 1f
        }
        val cardBgPaint = Paint().apply {
            color = Color.parseColor("#F8FAFC")
        }

        fun ensureSpace(needed: Float) {
            if (y + needed > PAGE_HEIGHT - MARGIN) {
                doc.finishPage(page)
                pageNum++
                pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNum).create()
                page = doc.startPage(pageInfo)
                canvas = page.canvas
                y = MARGIN
            }
        }

        canvas.drawText("LAPORAN KEUANGAN", MARGIN, y + 16f, titlePaint)
        y += 24f
        canvas.drawText("$storeName • Periode: $periodLabel", MARGIN, y + 10f, subtitlePaint)
        y += 20f
        canvas.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, linePaint)
        y += 16f

        // Summary box
        canvas.drawRect(MARGIN, y, PAGE_WIDTH - MARGIN, y + 116f, cardBgPaint)
        val rows = listOf(
            "Pemasukan Penjualan (${summary.totalTransaksiSelesai} trx)" to Formatters.rupiah(summary.pemasukanPenjualan),
            "Kas Masuk Lain" to Formatters.rupiah(summary.kasMasukLain),
            "Kas Keluar" to Formatters.rupiah(summary.kasKeluar),
            "Laba Bersih / Selisih" to Formatters.rupiah(summary.labaBersih),
            "Rincian Saldo Tunai / Non-Tunai" to "${Formatters.rupiah(summary.saldoTunai)} / ${Formatters.rupiah(summary.saldoNonTunai)}"
        )
        var boxY = y + 18f
        rows.forEach { (label, value) ->
            canvas.drawText(label, MARGIN + 12f, boxY, bodyPaint)
            canvas.drawText(value, PAGE_WIDTH - MARGIN - 180f, boxY, boldPaint)
            boxY += 20f
        }
        y += 134f

        // Transactions Section
        ensureSpace(40f)
        canvas.drawText("Rincian Penjualan", MARGIN, y, sectionPaint)
        y += 18f
        transactions.forEach { t ->
            ensureSpace(22f)
            val line = "${t.tanggal} ${t.waktu} | ${t.kasir} | ${t.metodeBayar} | ${t.status}"
            canvas.drawText(line.take(65), MARGIN, y, bodyPaint)
            canvas.drawText(Formatters.rupiah(t.totalHarga), PAGE_WIDTH - MARGIN - 95f, y, boldPaint)
            y += 16f
        }
        if (transactions.isEmpty()) {
            canvas.drawText("Tidak ada transaksi pada periode ini.", MARGIN, y, subtitlePaint)
            y += 18f
        }

        y += 12f
        ensureSpace(40f)
        canvas.drawText("Rincian Arus Kas Lain", MARGIN, y, sectionPaint)
        y += 18f
        cashFlows.forEach { c ->
            ensureSpace(22f)
            val sign = if (c.jenisTransaksi.equals("Masuk", true)) "+" else "-"
            val line = "${c.tanggal} ${c.waktu} | ${c.jenisTransaksi} (${c.metode}) | ${c.keterangan}"
            canvas.drawText(line.take(64), MARGIN, y, bodyPaint)
            canvas.drawText("$sign${Formatters.rupiah(c.nominal)}", PAGE_WIDTH - MARGIN - 105f, y, boldPaint)
            y += 16f
        }
        if (cashFlows.isEmpty()) {
            canvas.drawText("Tidak ada catatan arus kas pada periode ini.", MARGIN, y, subtitlePaint)
        }

        doc.finishPage(page)

        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "Laporan_Keuangan_KasirKU_${System.currentTimeMillis()}.pdf")
        FileOutputStream(file).use { out -> doc.writeTo(out) }
        doc.close()
        return file
    }

    fun exportBarcodeLabelsPdf(
        context: Context,
        products: List<Product>,
        isQrCode: Boolean
    ): File {
        val doc = PdfDocument()
        val cols = 3
        val rowsPerPage = 5
        val perPage = cols * rowsPerPage
        val cellW = (PAGE_WIDTH - MARGIN * 2) / cols
        val cellH = (PAGE_HEIGHT - MARGIN * 2) / rowsPerPage

        val borderPaint = Paint().apply {
            color = Color.parseColor("#CBD5E1")
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        val namePaint = Paint().apply {
            color = Color.parseColor("#0F172A")
            textSize = 9.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val pricePaint = Paint().apply {
            color = Color.parseColor("#1D4ED8")
            textSize = 10f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val codePaint = Paint().apply {
            color = Color.parseColor("#475569")
            textSize = 8f
            textAlign = Paint.Align.CENTER
        }

        val chunks = products.chunked(perPage).ifEmpty { listOf(emptyList()) }
        chunks.forEachIndexed { pageIndex, pageItems ->
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageIndex + 1).create()
            val page = doc.startPage(pageInfo)
            val canvas = page.canvas

            pageItems.forEachIndexed { idx, product ->
                val col = idx % cols
                val row = idx / cols
                val left = MARGIN + col * cellW + 4f
                val top = MARGIN + row * cellH + 4f
                val right = MARGIN + (col + 1) * cellW - 4f
                val bottom = MARGIN + (row + 1) * cellH - 4f
                val cx = (left + right) / 2f

                canvas.drawRect(left, top, right, bottom, borderPaint)

                val code = product.kodeBarcode.ifBlank { product.id }
                val bmp = if (isQrCode) {
                    BarcodeGenerator.generateQrBitmap(code, 180)
                } else {
                    BarcodeGenerator.generateCode128Bitmap(code, 280, 90)
                }

                canvas.drawText(product.namaProduk.take(22), cx, top + 16f, namePaint)
                if (bmp != null) {
                    val dst = if (isQrCode) {
                        val size = 76
                        Rect((cx - size / 2).toInt(), (top + 24).toInt(), (cx + size / 2).toInt(), (top + 24 + size).toInt())
                    } else {
                        val w = (right - left - 18).toInt()
                        val h = 48
                        Rect((cx - w / 2).toInt(), (top + 36).toInt(), (cx + w / 2).toInt(), (top + 36 + h).toInt())
                    }
                    canvas.drawBitmap(bmp, null, dst, null)
                }
                canvas.drawText(code.take(20), cx, bottom - 22f, codePaint)
                canvas.drawText(Formatters.rupiah(product.hargaJual), cx, bottom - 9f, pricePaint)
            }
            doc.finishPage(page)
        }

        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val tag = if (isQrCode) "QR" else "Barcode"
        val file = File(dir, "Label_${tag}_KasirKU_${System.currentTimeMillis()}.pdf")
        FileOutputStream(file).use { out -> doc.writeTo(out) }
        doc.close()
        return file
    }

    fun shareOrOpenFile(context: Context, file: File, mimeType: String, title: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
