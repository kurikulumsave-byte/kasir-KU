package com.example.util

import android.content.Context
import android.net.Uri
import android.util.Xml
import com.example.domain.model.CashFlowRecord
import com.example.domain.model.FinancialSummary
import com.example.domain.model.Product
import com.example.domain.model.TransactionRecord
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Native Android OOXML (.xlsx) & CSV Reader/Writer with zero heavy JVM dependencies.
 */
object ExcelManager {

    fun createProductImportTemplateXlsx(context: Context): File {
        val headers = listOf(
            "kode_barcode", "nama_produk", "kategori",
            "harga_beli", "harga_jual", "stok", "satuan"
        )
        val samples = listOf(
            listOf("8991001001", "Contoh Produk 1", "Makanan", "5000", "8000", "25", "pcs"),
            listOf("8991001002", "Contoh Produk 2", "Minuman", "3000", "5000", "40", "btl")
        )
        return writeSimpleXlsx(
            context = context,
            fileName = "Template_Import_Produk_KasirKU.xlsx",
            sheetName = "Produk",
            rows = listOf(headers) + samples
        )
    }

    fun exportFinancialReportXlsx(
        context: Context,
        storeName: String,
        periodLabel: String,
        summary: FinancialSummary,
        transactions: List<TransactionRecord>,
        cashFlows: List<CashFlowRecord>
    ): File {
        val rows = mutableListOf<List<String>>()
        rows.add(listOf("LAPORAN KEUANGAN - $storeName"))
        rows.add(listOf("Periode", periodLabel))
        rows.add(listOf(""))
        rows.add(listOf("RINGKASAN KEUANGAN", "NOMINAL (Rp)"))
        rows.add(listOf("Pemasukan Penjualan", summary.pemasukanPenjualan.toString()))
        rows.add(listOf("Kas Masuk Lain", summary.kasMasukLain.toString()))
        rows.add(listOf("Kas Keluar", summary.kasKeluar.toString()))
        rows.add(listOf("Laba Bersih / Selisih", summary.labaBersih.toString()))
        rows.add(listOf("Total Saldo Tunai", summary.saldoTunai.toString()))
        rows.add(listOf("Total Saldo Non-Tunai", summary.saldoNonTunai.toString()))
        rows.add(listOf(""))
        rows.add(listOf("RINCIAN TRANSAKSI PENJUALAN"))
        rows.add(listOf("ID Transaksi", "Tanggal", "Waktu", "Kasir", "Metode Pesanan", "Metode Bayar", "Total", "Status"))
        transactions.forEach { t ->
            rows.add(
                listOf(
                    t.idTransaksi, t.tanggal, t.waktu, t.kasir,
                    t.metodePesanan, t.metodeBayar, t.totalHarga.toString(), t.status
                )
            )
        }
        rows.add(listOf(""))
        rows.add(listOf("RINCIAN ARUS KAS"))
        rows.add(listOf("ID Kas", "Tanggal", "Waktu", "Jenis", "Metode", "Nominal", "Keterangan", "Input Oleh"))
        cashFlows.forEach { c ->
            rows.add(
                listOf(
                    c.idKas, c.tanggal, c.waktu, c.jenisTransaksi,
                    c.metode, c.nominal.toString(), c.keterangan, c.inputOleh
                )
            )
        }

        return writeSimpleXlsx(
            context = context,
            fileName = "Laporan_Keuangan_KasirKU_${System.currentTimeMillis()}.xlsx",
            sheetName = "Laporan_Keuangan",
            rows = rows
        )
    }

    fun exportBarcodeCatalogXlsx(
        context: Context,
        products: List<Product>,
        codeType: String
    ): File {
        val rows = mutableListOf<List<String>>()
        rows.add(listOf("DAFTAR LABEL $codeType PRODUK - KASIR KU"))
        rows.add(listOf("ID Produk", "Kode Barcode/QR", "Nama Produk", "Kategori", "Harga Jual", "Stok", "Satuan"))
        products.forEach { p ->
            rows.add(
                listOf(
                    p.id,
                    p.kodeBarcode.ifBlank { p.id },
                    p.namaProduk,
                    p.kategori,
                    p.hargaJual.toString(),
                    p.stok.toString(),
                    p.satuan
                )
            )
        }
        return writeSimpleXlsx(
            context = context,
            fileName = "Label_${codeType}_KasirKU_${System.currentTimeMillis()}.xlsx",
            sheetName = "Label_Produk",
            rows = rows
        )
    }

    fun importProductsFromUri(context: Context, uri: Uri): Result<List<Product>> = runCatching {
        val mime = context.contentResolver.getType(uri).orEmpty()
        val fileName = uri.lastPathSegment.orEmpty().lowercase()
        val rawRows = if (mime.contains("csv") || mime.contains("text") || fileName.endsWith(".csv")) {
            readCsvRows(context, uri)
        } else {
            readXlsxRows(context, uri)
        }

        if (rawRows.isEmpty()) throw IllegalStateException("File kosong atau format tidak terbaca.")

        val startIdx = if (rawRows.first().any {
                it.contains("nama", ignoreCase = true) || it.contains("produk", ignoreCase = true)
            }
        ) 1 else 0

        val parsed = rawRows.drop(startIdx).mapNotNull { row ->
            val nama = row.getOrNull(1)?.trim().orEmpty()
            if (nama.isBlank()) return@mapNotNull null
            val barcode = row.getOrNull(0)?.trim().orEmpty().ifBlank { Formatters.generateBarcodeNumber() }
            val kategori = row.getOrNull(2)?.trim().orEmpty().ifBlank { "Umum" }
            val hargaBeli = row.getOrNull(3)?.filter { it.isDigit() }?.toLongOrNull() ?: 0L
            val hargaJual = row.getOrNull(4)?.filter { it.isDigit() }?.toLongOrNull() ?: 0L
            val stok = row.getOrNull(5)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
            val satuan = row.getOrNull(6)?.trim().orEmpty().ifBlank { "pcs" }
            Product(
                id = Formatters.generateId("PRD"),
                kodeBarcode = barcode,
                namaProduk = nama,
                kategori = kategori,
                hargaBeli = hargaBeli,
                hargaJual = hargaJual,
                stok = stok,
                satuan = satuan,
                fotoUrl = ""
            )
        }

        if (parsed.isEmpty()) throw IllegalStateException("Tidak ada baris produk valid yang ditemukan.")
        parsed
    }

    private fun readCsvRows(context: Context, uri: Uri): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BufferedReader(InputStreamReader(stream)).useLines { lines ->
                lines.forEach { line ->
                    if (line.isNotBlank()) {
                        val delimiter = if (line.contains(';')) ';' else ','
                        rows.add(line.split(delimiter).map { it.trim().removeSurrounding("\"") })
                    }
                }
            }
        }
        return rows
    }

    private fun readXlsxRows(context: Context, uri: Uri): List<List<String>> {
        val sharedStrings = mutableListOf<String>()
        var sheetXmlBytes: ByteArray? = null

        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    when {
                        entry.name == "xl/sharedStrings.xml" -> {
                            val bytes = zip.readBytes()
                            sharedStrings.addAll(parseSharedStrings(bytes))
                        }
                        entry.name.startsWith("xl/worksheets/sheet") && sheetXmlBytes == null -> {
                            sheetXmlBytes = zip.readBytes()
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }

        val sheetBytes = sheetXmlBytes
            ?: throw IllegalStateException("File .xlsx tidak valid (sheet tidak ditemukan).")
        return parseSheetXml(sheetBytes, sharedStrings)
    }

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val list = mutableListOf<String>()
        val parser = Xml.newPullParser()
        parser.setInput(xmlBytes.inputStream(), "UTF-8")
        var inSi = false
        val currentText = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "si") {
                        inSi = true
                        currentText.clear()
                    } else if (inSi && parser.name == "t") {
                        currentText.append(parser.nextText())
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "si") {
                        list.add(currentText.toString())
                        inSi = false
                    }
                }
            }
            event = parser.next()
        }
        return list
    }

    private fun parseSheetXml(xmlBytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val parser = Xml.newPullParser()
        parser.setInput(xmlBytes.inputStream(), "UTF-8")
        var currentRow = mutableListOf<String>()
        var cellType = ""
        var cellColIdx = -1
        var event = parser.eventType

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "row" -> currentRow = mutableListOf()
                        "c" -> {
                            cellType = parser.getAttributeValue(null, "t").orEmpty()
                            val ref = parser.getAttributeValue(null, "r").orEmpty()
                            cellColIdx = colRefToIndex(ref)
                        }
                        "v" -> {
                            val rawVal = parser.nextText()
                            val resolved = if (cellType == "s") {
                                rawVal.toIntOrNull()?.let { sharedStrings.getOrNull(it) }.orEmpty()
                            } else rawVal
                            fillCellAt(currentRow, cellColIdx, resolved)
                        }
                        "t" -> {
                            if (cellType == "inlineStr") {
                                fillCellAt(currentRow, cellColIdx, parser.nextText())
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "row" && currentRow.any { it.isNotBlank() }) {
                        rows.add(currentRow)
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    private fun fillCellAt(row: MutableList<String>, colIdx: Int, value: String) {
        val idx = if (colIdx >= 0) colIdx else row.size
        while (row.size <= idx) row.add("")
        row[idx] = value
    }

    private fun colRefToIndex(ref: String): Int {
        val letters = ref.takeWhile { it.isLetter() }.uppercase()
        if (letters.isEmpty()) return -1
        var idx = 0
        for (ch in letters) {
            idx = idx * 26 + (ch - 'A' + 1)
        }
        return idx - 1
    }

    private fun writeSimpleXlsx(
        context: Context,
        fileName: String,
        sheetName: String,
        rows: List<List<String>>
    ): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val outFile = File(dir, fileName)

        ZipOutputStream(FileOutputStream(outFile)).use { zip ->
            writeZipEntry(zip, "[Content_Types].xml", CONTENT_TYPES_XML)
            writeZipEntry(zip, "_rels/.rels", RELS_XML)
            writeZipEntry(zip, "xl/_rels/workbook.xml.rels", WORKBOOK_RELS_XML)
            writeZipEntry(zip, "xl/workbook.xml", buildWorkbookXml(escapeXml(sheetName)))
            writeZipEntry(zip, "xl/styles.xml", STYLES_XML)
            writeZipEntry(zip, "xl/worksheets/sheet1.xml", buildSheetXml(rows))
        }
        return outFile
    }

    private fun writeZipEntry(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun buildSheetXml(rows: List<List<String>>): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
        rows.forEachIndexed { rIdx, row ->
            val rowNum = rIdx + 1
            sb.append("""<row r="$rowNum">""")
            row.forEachIndexed { cIdx, value ->
                val cellRef = "${indexToColRef(cIdx)}$rowNum"
                val style = if (rIdx == 0) """ s="1"""" else ""
                sb.append("""<c r="$cellRef" t="inlineStr"$style><is><t>${escapeXml(value)}</t></is></c>""")
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    private fun indexToColRef(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.append(('A' + (n % 26)))
            n = (n / 26) - 1
        }
        return sb.reverse().toString()
    }

    private fun escapeXml(raw: String): String {
        return raw
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }

    private fun buildWorkbookXml(sheetName: String): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                  xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
            <sheets>
                <sheet name="$sheetName" sheetId="1" r:id="rId1"/>
            </sheets>
        </workbook>
    """.trimIndent()

    private val CONTENT_TYPES_XML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
            <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
            <Default Extension="xml" ContentType="application/xml"/>
            <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
            <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
            <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
        </Types>
    """.trimIndent()

    private val RELS_XML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
        </Relationships>
    """.trimIndent()

    private val WORKBOOK_RELS_XML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
            <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
        </Relationships>
    """.trimIndent()

    private val STYLES_XML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
            <fonts count="2">
                <font><sz val="11"/><name val="Calibri"/></font>
                <font><b/><sz val="11"/><name val="Calibri"/></font>
            </fonts>
            <fills count="2">
                <fill><patternFill patternType="none"/></fill>
                <fill><patternFill patternType="gray125"/></fill>
            </fills>
            <borders count="1"><border/></borders>
            <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
            <cellXfs count="2">
                <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
                <xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>
            </cellXfs>
        </styleSheet>
    """.trimIndent()
}
