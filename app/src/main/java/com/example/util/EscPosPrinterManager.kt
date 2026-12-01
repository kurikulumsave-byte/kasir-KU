package com.example.util

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import com.example.domain.model.StoreSettings
import com.example.domain.model.TransactionRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.UUID

data class PrinterDeviceInfo(
    val name: String,
    val address: String,
    val type: String // "Bluetooth" or "Thermal USB"
)

object EscPosPrinterManager {

    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    @SuppressLint("MissingPermission")
    fun getPairedBluetoothPrinters(context: Context): List<PrinterDeviceInfo> {
        return try {
            val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter: BluetoothAdapter? = manager?.adapter
            adapter?.bondedDevices?.map { device ->
                PrinterDeviceInfo(
                    name = device.name ?: "Perangkat Bluetooth",
                    address = device.address ?: "",
                    type = "Bluetooth"
                )
            }?.sortedBy { it.name } ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getConnectedUsbPrinters(context: Context): List<PrinterDeviceInfo> {
        return try {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
            usbManager.deviceList.values.map { dev ->
                PrinterDeviceInfo(
                    name = dev.productName ?: "USB Thermal (${dev.vendorId}:${dev.productId})",
                    address = dev.deviceName,
                    type = "Thermal USB"
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun testPrint(context: Context, settings: StoreSettings): Result<String> =
        withContext(Dispatchers.IO) {
            val dummy = TransactionRecord(
                idTransaksi = "TEST-PRINT-001",
                tanggal = Formatters.todayDate(),
                waktu = Formatters.currentTime(),
                kasir = "Owner",
                metodePesanan = "Bayar Langsung",
                metodeBayar = "Tunai",
                totalHarga = 25000L,
                bayar = 50000L,
                kembalian = 25000L,
                status = "Selesai",
                detailItemJson = TransactionRecord.encodeDetailJson(
                    items = listOf(
                        com.example.domain.model.CartItem(
                            productId = "1",
                            kodeBarcode = "8991001",
                            namaProduk = "Contoh Produk Kasir KU",
                            hargaJual = 25000L,
                            qty = 1,
                            satuan = "pcs"
                        )
                    )
                )
            )
            printReceipt(context, dummy, settings)
        }

    suspend fun printReceipt(
        context: Context,
        transaction: TransactionRecord,
        settings: StoreSettings
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = if (settings.printerModul.equals("v2", ignoreCase = true)) {
                buildRasterEscPosV2(transaction, settings)
            } else {
                buildTextEscPosV1(transaction, settings)
            }

            if (settings.printerTipe.equals("Thermal USB", ignoreCase = true)) {
                sendViaUsb(context, settings.printerAddress, payload)
                "Struk berhasil dikirim ke Printer USB (${settings.printerName.ifBlank { "USB Thermal" }})."
            } else {
                sendViaBluetooth(context, settings.printerAddress, payload)
                "Struk berhasil dicetak via Bluetooth (${settings.printerName.ifBlank { settings.printerAddress }})."
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendViaBluetooth(context: Context, address: String, data: ByteArray) {
        if (address.isBlank()) {
            throw IllegalStateException("Printer Bluetooth belum dipilih. Silakan pilih perangkat di Pengaturan Printer.")
        }
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter
            ?: throw IllegalStateException("Perangkat tidak mendukung Bluetooth.")
        if (!adapter.isEnabled) {
            throw IllegalStateException("Bluetooth belum diaktifkan.")
        }

        val device = adapter.getRemoteDevice(address)
        val socket: BluetoothSocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
        socket.use { sock ->
            runCatching { adapter.cancelDiscovery() }
            sock.connect()
            sock.outputStream.use { out ->
                out.write(data)
                out.flush()
            }
        }
    }

    private fun sendViaUsb(context: Context, deviceName: String, data: ByteArray) {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: throw IllegalStateException("USB Host tidak tersedia pada perangkat ini.")
        val device = usbManager.deviceList.values.firstOrNull { it.deviceName == deviceName }
            ?: usbManager.deviceList.values.firstOrNull()
            ?: throw IllegalStateException("Printer Thermal USB tidak terdeteksi.")

        if (!usbManager.hasPermission(device)) {
            throw IllegalStateException("Izin akses USB untuk printer ${device.productName ?: device.deviceName} belum diberikan.")
        }

        val iface = (0 until device.interfaceCount).map { device.getInterface(it) }
            .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_PRINTER }
            ?: device.getInterface(0)
        val endpoint = (0 until iface.endpointCount).map { iface.getEndpoint(it) }
            .firstOrNull { it.direction == UsbConstants.USB_DIR_OUT }
            ?: throw IllegalStateException("Endpoint output printer USB tidak ditemukan.")

        val conn = usbManager.openDevice(device)
            ?: throw IllegalStateException("Gagal membuka koneksi ke printer USB.")
        try {
            conn.claimInterface(iface, true)
            val chunkSize = 4096
            var offset = 0
            while (offset < data.size) {
                val len = minOf(chunkSize, data.size - offset)
                val slice = data.copyOfRange(offset, offset + len)
                conn.bulkTransfer(endpoint, slice, len, 5000)
                offset += len
            }
        } finally {
            conn.releaseInterface(iface)
            conn.close()
        }
    }

    private fun buildTextEscPosV1(transaction: TransactionRecord, settings: StoreSettings): ByteArray {
        val cols = if (settings.kertasUkuran == "80mm") 48 else 32
        val sep = "-".repeat(cols)
        val out = ByteArrayOutputStream()

        fun cmd(vararg bytes: Int) {
            bytes.forEach { out.write(it) }
        }

        fun line(text: String = "") {
            out.write((text + "\n").toByteArray(Charsets.UTF_8))
        }

        fun twoCol(left: String, right: String): String {
            val maxLeft = (cols - right.length - 1).coerceAtLeast(4)
            val l = left.take(maxLeft)
            val spaces = (cols - l.length - right.length).coerceAtLeast(1)
            return l + " ".repeat(spaces) + right
        }

        cmd(0x1B, 0x40) // ESC @ Initialize
        cmd(0x1B, 0x61, 0x01) // Center
        cmd(0x1B, 0x45, 0x01) // Bold on
        cmd(0x1D, 0x21, 0x01) // Double height
        line(settings.namaWarung.ifBlank { "KASIR KU" })
        cmd(0x1D, 0x21, 0x00)
        cmd(0x1B, 0x45, 0x00)

        if (settings.tampilAlamat && settings.alamat.isNotBlank()) line(settings.alamat)
        if (settings.tampilTelp && settings.noTelepon.isNotBlank()) line("Telp: ${settings.noTelepon}")
        line(sep)

        cmd(0x1B, 0x61, 0x00) // Left align
        line(twoCol("No: ${transaction.idTransaksi.takeLast(12)}", transaction.waktu))
        line(twoCol("Tgl: ${transaction.tanggal}", "Kasir: ${transaction.kasir}"))
        val customer = transaction.parseCustomerName()
        if (customer.isNotBlank()) line("Pelanggan: $customer")
        line(sep)

        transaction.parseItems().forEach { item ->
            line(item.namaProduk)
            line(twoCol("  ${item.qty} x ${Formatters.rupiah(item.hargaJual)}", Formatters.rupiah(item.subtotal)))
        }
        line(sep)

        cmd(0x1B, 0x45, 0x01)
        line(twoCol("TOTAL", Formatters.rupiah(transaction.totalHarga)))
        cmd(0x1B, 0x45, 0x00)
        line(twoCol("Bayar (${transaction.metodeBayar})", Formatters.rupiah(transaction.bayar)))
        line(twoCol("Kembali", Formatters.rupiah(transaction.kembalian)))
        line(sep)

        cmd(0x1B, 0x61, 0x01)
        if (settings.catatanStruk.isNotBlank()) line(settings.catatanStruk)
        line("Powered by Kasir KU")
        line("")
        line("")
        line("")
        cmd(0x1D, 0x56, 0x41, 0x10) // Partial cut

        return out.toByteArray()
    }

    private fun buildRasterEscPosV2(transaction: TransactionRecord, settings: StoreSettings): ByteArray {
        val widthPx = if (settings.kertasUkuran == "80mm") 576 else 384
        val items = transaction.parseItems()
        val estHeight = 360 + items.size * 52
        val bmp = Bitmap.createBitmap(widthPx, estHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp).apply { drawColor(Color.WHITE) }

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 20f
            textAlign = Paint.Align.CENTER
        }
        val leftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 20f
            textAlign = Paint.Align.LEFT
        }
        val rightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 20f
            textAlign = Paint.Align.RIGHT
        }
        val boldLeftPaint = Paint(leftPaint).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val boldRightPaint = Paint(rightPaint).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val linePaint = Paint().apply {
            color = Color.BLACK
            strokeWidth = 2f
        }

        val cx = widthPx / 2f
        var y = 36f
        canvas.drawText(settings.namaWarung.ifBlank { "KASIR KU" }, cx, y, titlePaint)
        y += 28f
        if (settings.tampilAlamat && settings.alamat.isNotBlank()) {
            canvas.drawText(settings.alamat.take(36), cx, y, centerPaint)
            y += 24f
        }
        if (settings.tampilTelp && settings.noTelepon.isNotBlank()) {
            canvas.drawText("Telp: ${settings.noTelepon}", cx, y, centerPaint)
            y += 24f
        }
        canvas.drawLine(8f, y, widthPx - 8f, y, linePaint)
        y += 26f

        canvas.drawText("No: ${transaction.idTransaksi.takeLast(12)}", 8f, y, leftPaint)
        canvas.drawText("${transaction.tanggal} ${transaction.waktu}", widthPx - 8f, y, rightPaint)
        y += 24f
        canvas.drawText("Kasir: ${transaction.kasir}", 8f, y, leftPaint)
        canvas.drawText(transaction.status, widthPx - 8f, y, rightPaint)
        y += 18f
        canvas.drawLine(8f, y, widthPx - 8f, y, linePaint)
        y += 26f

        items.forEach { item ->
            canvas.drawText(item.namaProduk.take(28), 8f, y, boldLeftPaint)
            y += 24f
            canvas.drawText("${item.qty} x ${Formatters.rupiah(item.hargaJual)}", 16f, y, leftPaint)
            canvas.drawText(Formatters.rupiah(item.subtotal), widthPx - 8f, y, rightPaint)
            y += 26f
        }

        canvas.drawLine(8f, y, widthPx - 8f, y, linePaint)
        y += 28f
        canvas.drawText("TOTAL", 8f, y, boldLeftPaint)
        canvas.drawText(Formatters.rupiah(transaction.totalHarga), widthPx - 8f, y, boldRightPaint)
        y += 24f
        canvas.drawText("Bayar (${transaction.metodeBayar})", 8f, y, leftPaint)
        canvas.drawText(Formatters.rupiah(transaction.bayar), widthPx - 8f, y, rightPaint)
        y += 24f
        canvas.drawText("Kembalian", 8f, y, leftPaint)
        canvas.drawText(Formatters.rupiah(transaction.kembalian), widthPx - 8f, y, rightPaint)
        y += 22f
        canvas.drawLine(8f, y, widthPx - 8f, y, linePaint)
        y += 28f
        if (settings.catatanStruk.isNotBlank()) {
            canvas.drawText(settings.catatanStruk.take(36), cx, y, centerPaint)
            y += 26f
        }

        val finalHeight = (y + 24f).toInt().coerceAtMost(bmp.height)
        val cropped = Bitmap.createBitmap(bmp, 0, 0, widthPx, finalHeight)
        return encodeRasterBitmapCommand(cropped)
    }

    private fun encodeRasterBitmapCommand(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x1B, 0x40)) // ESC @
        val widthBytes = (bitmap.width + 7) / 8
        val height = bitmap.height

        // GS v 0 m xL xH yL yH
        out.write(
            byteArrayOf(
                0x1D, 0x76, 0x30, 0x00,
                (widthBytes and 0xFF).toByte(),
                ((widthBytes shr 8) and 0xFF).toByte(),
                (height and 0xFF).toByte(),
                ((height shr 8) and 0xFF).toByte()
            )
        )

        for (y in 0 until height) {
            for (byteIdx in 0 until widthBytes) {
                var b = 0
                for (bit in 0 until 8) {
                    val x = byteIdx * 8 + bit
                    if (x < bitmap.width) {
                        val pixel = bitmap.getPixel(x, y)
                        val lum = (Color.red(pixel) * 299 + Color.green(pixel) * 587 + Color.blue(pixel) * 114) / 1000
                        if (lum < 128) {
                            b = b or (1 shl (7 - bit))
                        }
                    }
                }
                out.write(b)
            }
        }
        out.write(byteArrayOf(0x0A, 0x0A, 0x0A, 0x1D, 0x56, 0x41, 0x10))
        return out.toByteArray()
    }
}
