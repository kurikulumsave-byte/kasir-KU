package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.remote.StartupDestination
import com.example.ui.theme.DangerRed
import com.example.ui.theme.PrimaryBlue
import com.example.ui.theme.PrimaryBlueContainer
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SlateBackground
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateTextMuted
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.SuccessGreenContainer
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberContainer
import com.example.ui.viewmodel.KasirViewModel
import com.example.ui.viewmodel.PendingSetupAction

@Composable
fun SetupDatabaseScreen(
    viewModel: KasirViewModel,
    onNavigateToLogin: () -> Unit,
    onDemoDestination: (StartupDestination) -> Unit = { onNavigateToLogin() }
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val session by viewModel.sessionState.collectAsStateWithLifecycle()
    val showActivationDialog by viewModel.showActivationDialog.collectAsStateWithLifecycle()
    val setupSuccessMessage by viewModel.setupSuccessMessage.collectAsStateWithLifecycle()
    val pendingEmail by viewModel.pendingGoogleEmail.collectAsStateWithLifecycle()
    var showDemoDialog by remember { mutableStateOf(false) }
    var showDisconnectDialog by remember { mutableStateOf(false) }

    BackHandler(enabled = !session.isDatabaseConnected || session.spreadsheetId.isBlank()) {
        activity?.finish()
    }

    val scopeConsentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.handleScopeResolutionResult(result.data) {
            onNavigateToLogin()
        }
    }

    val signInLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.handleGoogleSignInResult(
            data = result.data,
            onLaunchScopeConsent = { pendingIntent ->
                scopeConsentLauncher.launch(
                    IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                )
            },
            onConnectedSuccess = {
                onNavigateToLogin()
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SlateBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Column(
                modifier = Modifier.widthIn(max = 480.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    painter = painterResource(R.drawable.logo_kasir_ku),
                    contentDescription = "Logo Kasir KU",
                    modifier = Modifier
                        .size(96.dp)
                        .clip(RoundedCornerShape(22.dp))
                )
                Spacer(Modifier.height(18.dp))
                Text(
                    text = "Setup Database Google",
                    style = MaterialTheme.typography.headlineMedium,
                    color = SlateTextPrimary,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Hubungkan Kasir KU dengan Google Drive & Google Sheets milik Anda sebagai database cloud yang aman dan real-time.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SlateTextSecondary,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(24.dp))

                if (session.isDatabaseConnected && session.spreadsheetId.isNotBlank() && !session.isDemoMode) {
                    Surface(
                        color = SuccessGreenContainer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.CloudDone, contentDescription = null, tint = SuccessGreen)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Database Terhubung", fontWeight = FontWeight.SemiBold, color = SuccessGreen)
                                    Text(
                                        session.googleAccountEmail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SlateTextPrimary
                                    )
                                }
                                TextButton(
                                    onClick = onNavigateToLogin,
                                    modifier = Modifier.testTag("setup_enter_login_button")
                                ) {
                                    Text("Masuk", fontWeight = FontWeight.SemiBold)
                                }
                            }
                            OutlinedButton(
                                onClick = { showDisconnectDialog = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("disconnect_database_button"),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.2.dp, DangerRed),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = PureWhite,
                                    contentColor = DangerRed
                                )
                            ) {
                                Icon(Icons.Default.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Putuskan Database", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                } else if (session.isDemoMode) {
                    Surface(
                        color = WarningAmberContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Science, contentDescription = null, tint = WarningAmber)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Mode Demo Aktif", fontWeight = FontWeight.SemiBold, color = WarningAmber)
                                Text(
                                    "Maks. 3 produk, 2 kategori, 5 transaksi",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SlateTextPrimary
                                )
                            }
                            TextButton(onClick = { viewModel.resetDemo() }) {
                                Text("Reset Demo")
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }

                // Card 1: Install Database Baru
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = PureWhite),
                    border = BorderStroke(1.dp, SlateBorder),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = PrimaryBlueContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.CloudUpload, contentDescription = null, tint = PrimaryBlue)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text("Pengguna Baru", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Buat folder 'Kasir Ku' & Spreadsheet otomatis",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SlateTextSecondary
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = {
                                viewModel.startGoogleSignIn(
                                    activity = activity,
                                    action = PendingSetupAction.INSTALL_DATABASE,
                                    onLaunchLegacySignIn = { signInLauncher.launch(it) },
                                    onLaunchScopeConsent = { pendingIntent ->
                                        scopeConsentLauncher.launch(
                                            IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                                        )
                                    },
                                    onConnectedSuccess = onNavigateToLogin
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("install_database_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue)
                        ) {
                            Text("Install Database", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Card 2: Hubungkan Database yang Sudah Ada
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = PureWhite),
                    border = BorderStroke(1.dp, SlateBorder),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = SuccessGreenContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Link, contentDescription = null, tint = SuccessGreen)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text("Sudah Pernah Install?", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Sinkronkan kembali folder 'Kasir Ku' dari Google Drive",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SlateTextSecondary
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        OutlinedButton(
                            onClick = {
                                viewModel.startGoogleSignIn(
                                    activity = activity,
                                    action = PendingSetupAction.CONNECT_DATABASE,
                                    onLaunchLegacySignIn = { signInLauncher.launch(it) },
                                    onLaunchScopeConsent = { pendingIntent ->
                                        scopeConsentLauncher.launch(
                                            IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                                        )
                                    },
                                    onConnectedSuccess = onNavigateToLogin
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("connect_database_button"),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.5.dp, PrimaryBlue)
                        ) {
                            Text("Hubungkan dengan Database", color = PrimaryBlue, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Card 3: Menu Demo
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = PureWhite),
                    border = BorderStroke(1.dp, SlateBorder),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = WarningAmberContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Science, contentDescription = null, tint = WarningAmber)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text("Menu Demo", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Uji coba tanpa akun Google (maks. 3 produk, 2 kategori, 5 transaksi)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SlateTextSecondary
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showDemoDialog = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .testTag("open_demo_mode_button"),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.5.dp, WarningAmber),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = WarningAmber)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Buka Menu Demo", fontWeight = FontWeight.SemiBold)
                            }
                            if (session.isDemoMode) {
                                OutlinedButton(
                                    onClick = { viewModel.resetDemo() },
                                    modifier = Modifier
                                        .height(50.dp)
                                        .testTag("setup_reset_demo_button"),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.5.dp, DangerRed),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Reset Demo", modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Reset", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Text(
                    text = "Akses Google Drive (scope drive.file) hanya digunakan untuk menyimpan folder & database Kasir KU milik Anda. Setelah terhubung, penyimpanan lokal aktif otomatis saat offline dan tersinkronisasi kembali saat online.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateTextMuted,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    if (showDemoDialog) {
        AlertDialog(
            onDismissRequest = { showDemoDialog = false },
            icon = { Icon(Icons.Default.Science, contentDescription = null, tint = WarningAmber) },
            title = { Text("Mode Demo Kasir KU") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(color = WarningAmberContainer, shape = RoundedCornerShape(10.dp)) {
                        Text(
                            text = "Batas akses Mode Demo:\n• Maksimal 3 produk\n• Maksimal 2 kategori produk\n• Maksimal 5 transaksi\n• Tersedia menu Reset Demo khusus di Mode Demo",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateTextPrimary,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    Button(
                        onClick = {
                            showDemoDialog = false
                            viewModel.enterDemoMode("Owner", onDemoDestination)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("demo_enter_owner_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue)
                    ) {
                        Text("Masuk sebagai Owner (Demo)", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = {
                            showDemoDialog = false
                            viewModel.enterDemoMode("Kasir", onDemoDestination)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("demo_enter_kasir_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Masuk sebagai Kasir (Demo)", fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(
                        onClick = {
                            showDemoDialog = false
                            viewModel.enterDemoMode(null, onDemoDestination)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("demo_enter_login_button")
                    ) {
                        Text("Login Manual Demo (owner / kasir)")
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showDemoDialog = false }) {
                    Text("Tutup")
                }
            }
        )
    }

    if (showActivationDialog) {
        var code by remember { mutableStateOf("") }
        var errorText by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { viewModel.dismissActivationDialog() },
            icon = { Icon(Icons.Default.Key, contentDescription = null, tint = PrimaryBlue) },
            title = { Text("Kode Aktivasi Developer") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Akun terhubung: $pendingEmail\nMasukkan Kode Aktivasi Developer untuk membuat database otomatis.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateTextSecondary
                    )
                    OutlinedTextField(
                        value = code,
                        onValueChange = {
                            code = it
                            errorText = null
                        },
                        label = { Text("Kode Aktivasi") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = errorText != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("activation_code_input"),
                        shape = RoundedCornerShape(12.dp)
                    )
                    if (errorText != null) {
                        Text(errorText!!, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        errorText = viewModel.submitActivationCode(code)
                    },
                    modifier = Modifier.testTag("activation_submit_button")
                ) {
                    Text("Aktifkan & Install")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissActivationDialog() }) {
                    Text("Batal")
                }
            }
        )
    }

    if (setupSuccessMessage != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissSetupSuccessDialog() },
            icon = { Icon(Icons.Default.CloudDone, contentDescription = null, tint = SuccessGreen) },
            title = { Text("Instalasi Berhasil") },
            text = { Text(setupSuccessMessage!!) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.dismissSetupSuccessDialog()
                        onNavigateToLogin()
                    },
                    modifier = Modifier.testTag("setup_proceed_login_button")
                ) {
                    Text("Lanjut ke Login")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissSetupSuccessDialog() }) {
                    Text("Tutup")
                }
            }
        )
    }

    if (showDisconnectDialog) {
        AlertDialog(
            onDismissRequest = { showDisconnectDialog = false },
            icon = { Icon(Icons.Default.LinkOff, contentDescription = null, tint = DangerRed) },
            title = { Text("Putuskan Database?") },
            text = {
                Text(
                    "Hubungan dengan database Google (${session.googleAccountEmail}) akan diputuskan dan cache data di perangkat ini akan dibersihkan. File Spreadsheet di Google Drive Anda tetap aman dan dapat dihubungkan kembali kapan saja."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDisconnectDialog = false
                        viewModel.disconnectDatabase()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                    modifier = Modifier.testTag("confirm_disconnect_database_button")
                ) {
                    Text("Ya, Putuskan")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisconnectDialog = false }) {
                    Text("Batal")
                }
            }
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
