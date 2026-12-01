package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.TableView
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.DangerRed
import com.example.ui.theme.PrimaryBlue
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SlateBackground
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateTextMuted
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary
import com.example.ui.theme.SuccessGreen
import com.example.ui.viewmodel.KasirViewModel
import com.example.util.ExcelManager
import com.example.util.Formatters
import com.example.util.PdfExporter
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private enum class ReportFilterType { PER_BULAN, RENTANG_TANGGAL }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinancialReportScreen(viewModel: KasirViewModel) {
    val context = LocalContext.current
    val transactions by viewModel.transactions.collectAsStateWithLifecycle()
    val cashFlows by viewModel.cashFlows.collectAsStateWithLifecycle()
    val storeSettings by viewModel.storeSettings.collectAsStateWithLifecycle()

    var filterType by remember { mutableStateOf(ReportFilterType.PER_BULAN) }
    var selectedYearMonth by remember { mutableStateOf(Formatters.currentMonthYear()) } // yyyy-MM
    var startDate by remember { mutableStateOf(Formatters.todayDate()) }
    var endDate by remember { mutableStateOf(Formatters.todayDate()) }
    var dateTarget by remember { mutableStateOf<String?>(null) }

    val filteredTransactions = remember(transactions, filterType, selectedYearMonth, startDate, endDate) {
        transactions.filter {
            val done = it.status.equals("Selesai", true) || it.status.equals("Lunas", true)
            if (!done) return@filter false
            when (filterType) {
                ReportFilterType.PER_BULAN -> it.tanggal.startsWith(selectedYearMonth)
                ReportFilterType.RENTANG_TANGGAL -> it.tanggal in startDate..endDate
            }
        }
    }

    val filteredCashFlows = remember(cashFlows, filterType, selectedYearMonth, startDate, endDate) {
        cashFlows.filter {
            when (filterType) {
                ReportFilterType.PER_BULAN -> it.tanggal.startsWith(selectedYearMonth)
                ReportFilterType.RENTANG_TANGGAL -> it.tanggal in startDate..endDate
            }
        }
    }

    val summary = remember(filteredTransactions, filteredCashFlows) {
        KasirViewModel.computeSummary(filteredTransactions, filteredCashFlows)
    }

    val periodLabel = if (filterType == ReportFilterType.PER_BULAN) {
        "Bulan $selectedYearMonth"
    } else {
        "$startDate s/d $endDate"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SlateBackground)
    ) {
        // Filter Header
        Surface(color = PureWhite, shadowElevation = 2.dp) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = filterType == ReportFilterType.PER_BULAN,
                        onClick = { filterType = ReportFilterType.PER_BULAN },
                        label = { Text("Per Bulan") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PrimaryBlue,
                            selectedLabelColor = PureWhite
                        )
                    )
                    FilterChip(
                        selected = filterType == ReportFilterType.RENTANG_TANGGAL,
                        onClick = { filterType = ReportFilterType.RENTANG_TANGGAL },
                        label = { Text("Rentang Tanggal") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PrimaryBlue,
                            selectedLabelColor = PureWhite
                        )
                    )
                }

                if (filterType == ReportFilterType.PER_BULAN) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { selectedYearMonth = shiftYearMonth(selectedYearMonth, -1) }) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Bulan sebelumnya")
                        }
                        Text(
                            text = formatMonthLabel(selectedYearMonth),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = PrimaryBlue
                        )
                        IconButton(onClick = { selectedYearMonth = shiftYearMonth(selectedYearMonth, 1) }) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Bulan berikutnya")
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { dateTarget = "start" },
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) { Text("Dari: $startDate") }
                        OutlinedButton(
                            onClick = { dateTarget = "end" },
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) { Text("Sampai: $endDate") }
                    }
                }

                // Export Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            val pdf = PdfExporter.exportFinancialReportPdf(
                                context = context,
                                storeName = storeSettings.namaWarung,
                                periodLabel = periodLabel,
                                summary = summary,
                                transactions = filteredTransactions,
                                cashFlows = filteredCashFlows
                            )
                            PdfExporter.shareOrOpenFile(
                                context,
                                pdf,
                                "application/pdf",
                                "Export Laporan Keuangan PDF"
                            )
                        },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("report_export_pdf_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DangerRed)
                    ) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export PDF")
                    }
                    Button(
                        onClick = {
                            val xlsx = ExcelManager.exportFinancialReportXlsx(
                                context = context,
                                storeName = storeSettings.namaWarung,
                                periodLabel = periodLabel,
                                summary = summary,
                                transactions = filteredTransactions,
                                cashFlows = filteredCashFlows
                            )
                            PdfExporter.shareOrOpenFile(
                                context,
                                xlsx,
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "Export Laporan Keuangan Excel"
                            )
                        },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("report_export_excel_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen)
                    ) {
                        Icon(Icons.Default.TableView, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export Excel")
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = PureWhite),
                    border = BorderStroke(1.dp, SlateBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Ringkasan Arus Kas ($periodLabel)", style = MaterialTheme.typography.titleMedium)
                        HorizontalDivider(color = SlateBorder)
                        ReportRow("Pemasukan Penjualan (${summary.totalTransaksiSelesai} trx)", Formatters.rupiah(summary.pemasukanPenjualan), SuccessGreen)
                        ReportRow("Kas Masuk Lain", Formatters.rupiah(summary.kasMasukLain), SuccessGreen)
                        ReportRow("Kas Keluar", "-${Formatters.rupiah(summary.kasKeluar)}", DangerRed)
                        HorizontalDivider(color = SlateBorder)
                        ReportRow("Selisih / Laba Bersih", Formatters.rupiah(summary.labaBersih), PrimaryBlue, bold = true)
                        ReportRow("Rincian Tunai", Formatters.rupiah(summary.saldoTunai), SlateTextPrimary)
                        ReportRow("Rincian Non-Tunai", Formatters.rupiah(summary.saldoNonTunai), SlateTextPrimary)
                    }
                }
            }

            item {
                Text("Rincian Arus Kas Lain (${filteredCashFlows.size})", style = MaterialTheme.typography.titleMedium)
            }

            if (filteredCashFlows.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = PureWhite),
                        border = BorderStroke(1.dp, SlateBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Tidak ada catatan arus kas lain pada periode ini.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateTextMuted,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(filteredCashFlows, key = { it.idKas }) { kas ->
                    val isMasuk = kas.jenisTransaksi.equals("Masuk", true)
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = PureWhite),
                        border = BorderStroke(1.dp, SlateBorder)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(kas.keterangan, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${kas.tanggal} ${kas.waktu} • ${kas.metode} • Oleh: ${kas.inputOleh}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SlateTextSecondary
                                )
                            }
                            Text(
                                text = "${if (isMasuk) "+" else "-"}${Formatters.rupiah(kas.nominal)}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isMasuk) SuccessGreen else DangerRed
                            )
                        }
                    }
                }
            }
        }
    }

    if (dateTarget != null) {
        val state = rememberDatePickerState(initialSelectedDateMillis = System.currentTimeMillis())
        DatePickerDialog(
            onDismissRequest = { dateTarget = null },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.selectedDateMillis?.let { millis ->
                            val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(millis))
                            if (dateTarget == "start") startDate = dateStr else endDate = dateStr
                        }
                        dateTarget = null
                    }
                ) { Text("Pilih") }
            },
            dismissButton = {
                TextButton(onClick = { dateTarget = null }) { Text("Batal") }
            }
        ) { DatePicker(state = state) }
    }
}

@Composable
private fun ReportRow(label: String, value: String, color: Color, bold: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            color = SlateTextSecondary
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

private fun shiftYearMonth(ym: String, deltaMonths: Int): String {
    return try {
        val sdf = SimpleDateFormat("yyyy-MM", Locale.US)
        val cal = Calendar.getInstance().apply {
            time = sdf.parse(ym) ?: Date()
            add(Calendar.MONTH, deltaMonths)
        }
        sdf.format(cal.time)
    } catch (_: Exception) {
        ym
    }
}

private fun formatMonthLabel(ym: String): String {
    return try {
        val inFmt = SimpleDateFormat("yyyy-MM", Locale.US)
        val outFmt = SimpleDateFormat("MMMM yyyy", Locale.Builder().setLanguage("id").setRegion("ID").build())
        outFmt.format(inFmt.parse(ym) ?: Date())
    } catch (_: Exception) {
        ym
    }
}
