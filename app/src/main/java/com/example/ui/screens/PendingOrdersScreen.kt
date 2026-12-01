package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.TransactionRecord
import com.example.ui.components.ReceiptPreviewDialog
import com.example.ui.theme.DangerRed
import com.example.ui.theme.DangerRedContainer
import com.example.ui.theme.PrimaryBlue
import com.example.ui.theme.PrimaryBlueContainer
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SlateBackground
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateTextMuted
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberContainer
import com.example.ui.viewmodel.KasirViewModel
import com.example.util.Formatters

@Composable
fun PendingOrdersScreen(viewModel: KasirViewModel) {
    val transactions by viewModel.transactions.collectAsStateWithLifecycle()
    val storeSettings by viewModel.storeSettings.collectAsStateWithLifecycle()

    val pendingOrders = remember(transactions) {
        transactions.filter {
            it.status.equals("Pending", true) || it.status.equals("Hutang", true)
        }
    }

    var isMergeMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var settlingOrder by remember { mutableStateOf<TransactionRecord?>(null) }
    var receiptToShow by remember { mutableStateOf<TransactionRecord?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SlateBackground)
    ) {
        Surface(color = PureWhite, shadowElevation = 2.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Pesanan Aktif (${pendingOrders.size})", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Pending, Open Bill & Hutang",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateTextSecondary
                    )
                }
                if (pendingOrders.size >= 2) {
                    if (isMergeMode) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                isMergeMode = false
                                selectedIds = emptySet()
                            }) { Text("Batal") }
                            Button(
                                onClick = {
                                    viewModel.mergePendingOrdersOnly(selectedIds)
                                    isMergeMode = false
                                    selectedIds = emptySet()
                                },
                                enabled = selectedIds.size >= 2,
                                modifier = Modifier.testTag("pending_confirm_merge_button")
                            ) {
                                Text("Gabung (${selectedIds.size})")
                            }
                        }
                    } else {
                        OutlinedButton(
                            onClick = { isMergeMode = true },
                            modifier = Modifier.testTag("pending_merge_mode_button")
                        ) {
                            Icon(Icons.Default.CallMerge, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Gabungkan")
                        }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (pendingOrders.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = PureWhite),
                        border = BorderStroke(1.dp, SlateBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Tidak ada pesanan Pending atau Hutang saat ini.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SlateTextMuted,
                            modifier = Modifier.padding(20.dp)
                        )
                    }
                }
            } else {
                items(pendingOrders, key = { it.idTransaksi }) { order ->
                    val isSelected = order.idTransaksi in selectedIds
                    val isHutang = order.status.equals("Hutang", true)
                    val itemsList = order.parseItems()
                    val customer = order.parseCustomerName().ifBlank { "Pelanggan Umum" }

                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = PureWhite),
                        border = BorderStroke(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) PrimaryBlue else SlateBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = isMergeMode) {
                                selectedIds = if (isSelected) selectedIds - order.idTransaksi
                                else selectedIds + order.idTransaksi
                            }
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isMergeMode) {
                                        Checkbox(
                                            checked = isSelected,
                                            onCheckedChange = {
                                                selectedIds = if (it) selectedIds + order.idTransaksi
                                                else selectedIds - order.idTransaksi
                                            }
                                        )
                                    }
                                    Column {
                                        Text(customer, style = MaterialTheme.typography.titleMedium, color = SlateTextPrimary)
                                        Text(
                                            "${order.idTransaksi.takeLast(12)} • ${order.tanggal} ${order.waktu}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = SlateTextMuted
                                        )
                                    }
                                }
                                Surface(
                                    color = if (isHutang) DangerRedContainer else WarningAmberContainer,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = order.status,
                                        color = if (isHutang) DangerRed else WarningAmber,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            HorizontalDivider(color = SlateBorder)

                            itemsList.take(4).forEach { ci ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        "${ci.qty}x ${ci.namaProduk}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SlateTextSecondary
                                    )
                                    Text(
                                        Formatters.rupiah(ci.subtotal),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SlateTextPrimary
                                    )
                                }
                            }
                            if (itemsList.size > 4) {
                                Text(
                                    "+${itemsList.size - 4} item lainnya",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SlateTextMuted
                                )
                            }

                            HorizontalDivider(color = SlateBorder)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("Total Tagihan", style = MaterialTheme.typography.labelSmall, color = SlateTextMuted)
                                    Text(
                                        Formatters.rupiah(order.totalHarga),
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = PrimaryBlue
                                    )
                                }
                                if (!isMergeMode) {
                                    Button(
                                        onClick = { settlingOrder = order },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen),
                                        modifier = Modifier.height(48.dp).testTag("pending_pay_${order.idTransaksi}")
                                    ) {
                                        Icon(Icons.Default.Payments, contentDescription = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Bayar / Selesaikan")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (settlingOrder != null) {
        SettleOrderDialog(
            order = settlingOrder!!,
            onDismiss = { settlingOrder = null },
            onConfirm = { method, paid ->
                viewModel.settlePendingOrder(settlingOrder!!, method, paid) { completed ->
                    settlingOrder = null
                    receiptToShow = completed
                }
            }
        )
    }

    if (receiptToShow != null) {
        ReceiptPreviewDialog(
            transaction = receiptToShow!!,
            settings = storeSettings,
            onDismiss = { receiptToShow = null },
            onPrintClick = { viewModel.printTransactionReceipt(receiptToShow!!) }
        )
    }
}

@Composable
private fun SettleOrderDialog(
    order: TransactionRecord,
    onDismiss: () -> Unit,
    onConfirm: (String, Long) -> Unit
) {
    var paymentMethod by remember { mutableStateOf("Tunai") }
    var paidText by remember { mutableStateOf(order.totalHarga.toString()) }
    val paidAmount = paidText.toLongOrNull() ?: 0L
    val change = if (paymentMethod == "Non-Tunai") 0L else (paidAmount - order.totalHarga).coerceAtLeast(0L)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Selesaikan Pembayaran") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Total Tagihan: ${Formatters.rupiah(order.totalHarga)}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryBlue
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Tunai", "Non-Tunai").forEach { method ->
                        FilterChip(
                            selected = paymentMethod == method,
                            onClick = {
                                paymentMethod = method
                                if (method == "Non-Tunai") paidText = order.totalHarga.toString()
                            },
                            label = { Text(method) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = PrimaryBlueContainer,
                                selectedLabelColor = PrimaryBlue
                            )
                        )
                    }
                }
                OutlinedTextField(
                    value = paidText,
                    onValueChange = { paidText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Nominal Dibayar (Rp)") },
                    prefix = { Text("Rp ") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )
                Text(
                    "Kembalian: ${Formatters.rupiah(change)}",
                    style = MaterialTheme.typography.titleSmall,
                    color = SuccessGreen
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(paymentMethod, paidAmount) }) {
                Text("Lunasi Sekarang")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}
