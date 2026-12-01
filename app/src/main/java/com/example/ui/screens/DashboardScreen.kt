package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AddCard
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.remote.GoogleDriveSheetsRepository
import com.example.ui.components.CashFlowBottomSheet
import com.example.ui.theme.DangerRed
import com.example.ui.theme.DangerRedContainer
import com.example.ui.theme.PrimaryBlue
import com.example.ui.theme.PrimaryBlueContainer
import com.example.ui.theme.PrimaryBlueDark
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SlateBackground
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.SuccessGreenContainer
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberContainer
import com.example.ui.viewmodel.KasirViewModel
import com.example.util.Formatters

@Composable
fun DashboardScreen(
    viewModel: KasirViewModel,
    onOpenPos: () -> Unit,
    onOpenProducts: () -> Unit,
    onOpenPendingOrders: () -> Unit,
    onOpenHistory: () -> Unit
) {
    val session by viewModel.sessionState.collectAsStateWithLifecycle()
    val summary by viewModel.financialSummary.collectAsStateWithLifecycle()
    val transactions by viewModel.transactions.collectAsStateWithLifecycle()
    val products by viewModel.products.collectAsStateWithLifecycle()

    val pendingCount = remember(transactions) {
        transactions.count {
            it.status.equals("Pending", true) || it.status.equals("Hutang", true)
        }
    }
    val categoryCount = remember(products) {
        GoogleDriveSheetsRepository.countDistinctCategories(products)
    }

    var showCashFlowSheet by remember { mutableStateOf(false) }
    var showResetSaldoDialog by remember { mutableStateOf(false) }
    var showResetDemoDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SlateBackground)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (session.isDemoMode) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = WarningAmberContainer),
                border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Science, contentDescription = null, tint = WarningAmber, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Mode Demo Terbatas",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = WarningAmber
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Produk: ${products.size}/${GoogleDriveSheetsRepository.MAX_DEMO_PRODUCTS} • Kategori: $categoryCount/${GoogleDriveSheetsRepository.MAX_DEMO_CATEGORIES} • Transaksi: ${transactions.size}/${GoogleDriveSheetsRepository.MAX_DEMO_TRANSACTIONS}",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateTextPrimary
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = { showResetDemoDialog = true },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, DangerRed),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("dashboard_reset_demo_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reset Demo", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        // Kartu Ringkasan Saldo
        Card(
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(PrimaryBlue, PrimaryBlueDark)
                        )
                    )
                    .padding(20.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.AccountBalanceWallet,
                                contentDescription = null,
                                tint = PureWhite.copy(alpha = 0.9f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Total Saldo Utama",
                                style = MaterialTheme.typography.titleMedium,
                                color = PureWhite.copy(alpha = 0.9f)
                            )
                        }
                        IconButton(
                            onClick = { viewModel.syncFromGoogleSheets() },
                            modifier = Modifier.testTag("dashboard_sync_button")
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = "Sinkronkan Google Sheets",
                                tint = PureWhite
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = Formatters.rupiah(summary.totalSaldo),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = PureWhite,
                        modifier = Modifier.testTag("dashboard_total_saldo")
                    )

                    Spacer(Modifier.height(18.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SaldoSubBox(
                            icon = Icons.Default.Payments,
                            label = "Uang Tunai (Cash)",
                            amount = Formatters.rupiah(summary.saldoTunai),
                            modifier = Modifier.weight(1f)
                        )
                        SaldoSubBox(
                            icon = Icons.Default.CreditCard,
                            label = "Non-Tunai (QRIS/TF)",
                            amount = Formatters.rupiah(summary.saldoNonTunai),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Action Row: Pemasukan / Pengeluaran & Reset Saldo
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = { showCashFlowSheet = true },
                modifier = Modifier
                    .weight(1.3f)
                    .height(52.dp)
                    .testTag("dashboard_cashflow_button"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen),
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                Icon(Icons.Default.AddCard, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Pemasukan / Pengeluaran", maxLines = 1, style = MaterialTheme.typography.labelLarge)
            }

            OutlinedButton(
                onClick = { showResetSaldoDialog = true },
                modifier = Modifier
                    .weight(0.9f)
                    .height(52.dp)
                    .testTag("dashboard_reset_saldo_button"),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.5.dp, DangerRed),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed),
                contentPadding = PaddingValues(horizontal = 10.dp)
            ) {
                Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Reset Saldo", maxLines = 1, style = MaterialTheme.typography.labelLarge)
            }
        }

        // Quick Access Header
        Text(
            text = "Menu Akses Cepat",
            style = MaterialTheme.typography.titleLarge,
            color = SlateTextPrimary
        )

        // 2x2 Thumbnail Grid berlogo
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                QuickAccessTile(
                    title = "Kasir (POS)",
                    subtitle = "Mulai transaksi penjualan",
                    icon = Icons.Default.PointOfSale,
                    iconBg = PrimaryBlueContainer,
                    iconTint = PrimaryBlue,
                    badgeText = null,
                    testTag = "tile_kasir_pos",
                    onClick = onOpenPos,
                    modifier = Modifier.weight(1f)
                )
                QuickAccessTile(
                    title = "Manajemen Produk",
                    subtitle = "${products.size} produk tersimpan",
                    icon = Icons.Default.Inventory2,
                    iconBg = SuccessGreenContainer,
                    iconTint = SuccessGreen,
                    badgeText = null,
                    testTag = "tile_manajemen_produk",
                    onClick = onOpenProducts,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                QuickAccessTile(
                    title = "Daftar Pesanan",
                    subtitle = "Open bill & hutang",
                    icon = Icons.Default.ReceiptLong,
                    iconBg = WarningAmberContainer,
                    iconTint = WarningAmber,
                    badgeText = if (pendingCount > 0) "$pendingCount" else null,
                    testTag = "tile_daftar_pesanan",
                    onClick = onOpenPendingOrders,
                    modifier = Modifier.weight(1f)
                )
                QuickAccessTile(
                    title = "Riwayat Transaksi",
                    subtitle = "${summary.totalTransaksiSelesai} transaksi selesai",
                    icon = Icons.Default.History,
                    iconBg = Color(0xFFE0E7FF),
                    iconTint = Color(0xFF4338CA),
                    badgeText = null,
                    testTag = "tile_riwayat_transaksi",
                    onClick = onOpenHistory,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    if (showCashFlowSheet) {
        CashFlowBottomSheet(
            onDismiss = { showCashFlowSheet = false },
            onSave = { metode, nominal, jenis, tanggal, waktu, keterangan ->
                viewModel.addCashFlow(metode, nominal, jenis, tanggal, waktu, keterangan) {
                    showCashFlowSheet = false
                }
            }
        )
    }

    if (showResetSaldoDialog) {
        ResetSaldoDialog(
            onDismiss = { showResetSaldoDialog = false },
            onConfirm = { username, password ->
                viewModel.resetSaldoWithOwnerVerification(username, password) {
                    showResetSaldoDialog = false
                }
            }
        )
    }

    if (showResetDemoDialog) {
        AlertDialog(
            onDismissRequest = { showResetDemoDialog = false },
            icon = { Icon(Icons.Default.Science, contentDescription = null, tint = WarningAmber) },
            title = { Text("Reset Mode Demo?") },
            text = {
                Text("Semua data produk, kategori, transaksi, pelanggan, dan arus kas demo akan dikembalikan ke 0.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetDemoDialog = false
                        viewModel.resetDemo()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed)
                ) { Text("Reset Sekarang") }
            },
            dismissButton = {
                TextButton(onClick = { showResetDemoDialog = false }) { Text("Batal") }
            }
        )
    }
}

@Composable
private fun SaldoSubBox(
    icon: ImageVector,
    label: String,
    amount: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = PureWhite.copy(alpha = 0.14f),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = PureWhite, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.labelSmall, color = PureWhite.copy(alpha = 0.9f))
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = amount,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = PureWhite
            )
        }
    }
}

@Composable
private fun QuickAccessTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    badgeText: String?,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PureWhite),
        border = BorderStroke(1.dp, SlateBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Surface(
                    color = iconBg,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = title, tint = iconTint, modifier = Modifier.size(26.dp))
                    }
                }
                if (badgeText != null) {
                    Badge(containerColor = DangerRed, contentColor = PureWhite) {
                        Text(badgeText, modifier = Modifier.padding(horizontal = 4.dp))
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = SlateTextPrimary,
                maxLines = 1
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = SlateTextSecondary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ResetSaldoDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = DangerRed) },
        title = { Text("Peringatan Reset Saldo", color = DangerRed) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(color = DangerRedContainer, shape = RoundedCornerShape(10.dp)) {
                    Text(
                        text = "Tindakan ini akan MENGHAPUS SELURUH data pada sheet Transaksi & Arus_Kas sehingga saldo kembali menjadi Rp 0 dan tidak dapat dibatalkan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = DangerRed,
                        modifier = Modifier.padding(10.dp)
                    )
                }
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username Owner") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("reset_username_input"),
                    shape = RoundedCornerShape(12.dp)
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Kata Sandi Owner") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().testTag("reset_password_input"),
                    shape = RoundedCornerShape(12.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(username, password) },
                colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                modifier = Modifier.testTag("reset_confirm_button")
            ) {
                Text("Reset Sekarang")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}
