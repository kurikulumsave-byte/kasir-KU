package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.CartItem
import com.example.domain.model.TransactionRecord
import com.example.util.BarcodeGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches Kasir KU`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Kasir KU", appName)
    }

    @Test
    fun `transaction detail json roundtrip works`() {
        val items = listOf(
            CartItem("PRD-1", "899001", "Kopi Susu", 18000L, 2, "cup"),
            CartItem("PRD-2", "899002", "Roti Bakar", 12000L, 1, "pcs")
        )
        val json = TransactionRecord.encodeDetailJson(items, "Meja 4")
        val trx = TransactionRecord(
            idTransaksi = "TRX-1",
            tanggal = "2026-11-30",
            waktu = "10:00",
            kasir = "Owner",
            metodePesanan = "Bayar Langsung",
            metodeBayar = "Tunai",
            totalHarga = 48000L,
            bayar = 50000L,
            kembalian = 2000L,
            status = "Selesai",
            detailItemJson = json
        )
        assertEquals("Meja 4", trx.parseCustomerName())
        assertEquals(2, trx.parseItems().size)
        assertEquals(36000L, trx.parseItems()[0].subtotal)
    }

    @Test
    fun `barcode and qr bitmap generation succeeds`() {
        val qr = BarcodeGenerator.generateQrBitmap("8991001001", 200)
        val code128 = BarcodeGenerator.generateCode128Bitmap("8991001001", 300, 100)
        assertNotNull(qr)
        assertNotNull(code128)
    }
}
