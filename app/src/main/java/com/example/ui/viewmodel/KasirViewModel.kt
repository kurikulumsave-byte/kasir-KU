package com.example.ui.viewmodel

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.KasirDatabase
import com.example.data.local.SessionPreferences
import com.example.data.remote.GoogleAuthHelper
import com.example.data.remote.GoogleAuthStep
import com.example.data.remote.GoogleDriveSheetsRepository
import com.example.data.remote.StartupDestination
import com.example.domain.model.CartItem
import com.example.domain.model.CashFlowRecord
import com.example.domain.model.Customer
import com.example.domain.model.FinancialSummary
import com.example.domain.model.PaymentOrderMode
import com.example.domain.model.Product
import com.example.domain.model.SessionState
import com.example.domain.model.StoreSettings
import com.example.domain.model.TransactionRecord
import com.example.domain.model.UserAccount
import com.example.util.EscPosPrinterManager
import com.example.util.ExcelManager
import com.example.util.Formatters
import com.example.util.NetworkConnectivityMonitor
import com.example.util.WhatsAppManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class PendingSetupAction { NONE, INSTALL_DATABASE, CONNECT_DATABASE }

class KasirViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val sessionPrefs = SessionPreferences(context)
    private val db = KasirDatabase.getInstance(context)
    private val authHelper = GoogleAuthHelper(context)
    private val networkMonitor = NetworkConnectivityMonitor(context)
    val repository = GoogleDriveSheetsRepository(
        context = context,
        dao = db.kasirDao(),
        sessionPrefs = sessionPrefs,
        authHelper = authHelper,
        networkMonitor = networkMonitor
    )

    val isOnline: StateFlow<Boolean> = networkMonitor.isOnline

    val sessionState: StateFlow<SessionState> = repository.sessionFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, SessionState())

    val users: StateFlow<List<UserAccount>> = repository.usersFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val customers: StateFlow<List<Customer>> = repository.customersFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val products: StateFlow<List<Product>> = repository.productsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val transactions: StateFlow<List<TransactionRecord>> = repository.transactionsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val cashFlows: StateFlow<List<CashFlowRecord>> = repository.cashFlowsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val pendingSyncCount: StateFlow<Int> = repository.pendingSyncCountFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val storeSettings: StateFlow<StoreSettings> = repository.storeSettingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, StoreSettings())

    val currentUser: StateFlow<UserAccount?> = combine(sessionState, users) { sess, list ->
        list.firstOrNull { it.id == sess.loggedInUserId }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val financialSummary: StateFlow<FinancialSummary> = combine(transactions, cashFlows) { trxList, kasList ->
        computeSummary(trxList, kasList)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, FinancialSummary())

    private val _cart = MutableStateFlow<List<CartItem>>(emptyList())
    val cart: StateFlow<List<CartItem>> = _cart.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _busyMessage = MutableStateFlow("")
    val busyMessage: StateFlow<String> = _busyMessage.asStateFlow()

    private val _pendingGoogleEmail = MutableStateFlow("")
    val pendingGoogleEmail: StateFlow<String> = _pendingGoogleEmail.asStateFlow()

    private val _showActivationDialog = MutableStateFlow(false)
    val showActivationDialog: StateFlow<Boolean> = _showActivationDialog.asStateFlow()

    private val _setupSuccessMessage = MutableStateFlow<String?>(null)
    val setupSuccessMessage: StateFlow<String?> = _setupSuccessMessage.asStateFlow()

    private val _lastCompletedTransaction = MutableStateFlow<TransactionRecord?>(null)
    val lastCompletedTransaction: StateFlow<TransactionRecord?> = _lastCompletedTransaction.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var pendingSetupAction = PendingSetupAction.NONE
    private var wasOfflineSinceLaunch = false

    init {
        viewModelScope.launch {
            combine(sessionState, isOnline) { sess, online ->
                (sess.isDatabaseConnected &&
                    sess.spreadsheetId.isNotBlank() &&
                    !sess.isDemoMode &&
                    sess.spreadsheetId != GoogleDriveSheetsRepository.DEMO_DB_ID) to online
            }.collect { (isConnected, online) ->
                if (!online) {
                    wasOfflineSinceLaunch = true
                } else if (isConnected) {
                    val hasPending = pendingSyncCount.value > 0 ||
                        sessionPrefs.getPendingDeletedProducts().isNotEmpty() ||
                        sessionPrefs.getPendingDeletedUsers().isNotEmpty() ||
                        sessionPrefs.isPendingResetSaldo()
                    if (wasOfflineSinceLaunch || hasPending) {
                        wasOfflineSinceLaunch = false
                        repository.syncBidirectional().onSuccess { syncedCount ->
                            if (syncedCount > 0) {
                                emitMessage("Koneksi aktif: $syncedCount perubahan lokal otomatis disinkronkan ke Spreadsheet.")
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onCleared() {
        networkMonitor.unregister()
        super.onCleared()
    }

    fun emitMessage(msg: String) {
        _events.tryEmit(msg)
    }

    fun startGoogleSignIn(
        activity: Activity?,
        action: PendingSetupAction,
        onLaunchLegacySignIn: (Intent) -> Unit,
        onLaunchScopeConsent: (PendingIntent) -> Unit,
        onConnectedSuccess: () -> Unit
    ) {
        if (activity == null) {
            emitMessage("Tidak dapat membuka dialog login Google dari konteks saat ini.")
            return
        }
        pendingSetupAction = action
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menghubungkan akun Google..."
            val step = authHelper.signInAndAuthorize(activity)
            _isBusy.value = false
            handleAuthStep(step, onLaunchLegacySignIn, onLaunchScopeConsent, onConnectedSuccess)
        }
    }

    private fun handleAuthStep(
        step: GoogleAuthStep,
        onLaunchLegacySignIn: (Intent) -> Unit,
        onLaunchScopeConsent: (PendingIntent) -> Unit,
        onConnectedSuccess: () -> Unit
    ) {
        when (step) {
            is GoogleAuthStep.Authorized -> proceedAfterAuthorized(step.email, onConnectedSuccess)
            is GoogleAuthStep.NeedsScopeResolution -> {
                _pendingGoogleEmail.value = step.email
                onLaunchScopeConsent(step.pendingIntent)
            }
            is GoogleAuthStep.FallbackToLegacySignIn -> onLaunchLegacySignIn(step.intent)
            is GoogleAuthStep.Cancelled -> {
                emitMessage(step.message)
            }
            is GoogleAuthStep.Failed -> {
                emitMessage(step.message)
            }
        }
    }

    fun handleScopeResolutionResult(data: Intent?, onConnectedSuccess: () -> Unit) {
        val email = _pendingGoogleEmail.value
        val res = authHelper.parseScopeResolutionResult(email, data)
        res.onSuccess {
            proceedAfterAuthorized(email, onConnectedSuccess)
        }.onFailure { err ->
            val msg = err.message ?: "Persetujuan akses Google Drive dibatalkan."
            emitMessage(msg)
        }
    }

    fun handleGoogleSignInResult(
        data: Intent?,
        onLaunchScopeConsent: (PendingIntent) -> Unit,
        onConnectedSuccess: () -> Unit
    ) {
        val result = authHelper.parseSignInResult(data)
        result.onSuccess { account ->
            val email = account.email.orEmpty()
            _pendingGoogleEmail.value = email
            viewModelScope.launch {
                _isBusy.value = true
                _busyMessage.value = "Memverifikasi izin Google Drive..."
                val step = authHelper.authorizeDriveAndSheets(email)
                _isBusy.value = false
                when (step) {
                    is GoogleAuthStep.Authorized -> proceedAfterAuthorized(step.email, onConnectedSuccess)
                    is GoogleAuthStep.NeedsScopeResolution -> onLaunchScopeConsent(step.pendingIntent)
                    is GoogleAuthStep.Cancelled -> emitMessage(step.message)
                    is GoogleAuthStep.Failed -> emitMessage(step.message)
                    is GoogleAuthStep.FallbackToLegacySignIn -> proceedAfterAuthorized(email, onConnectedSuccess)
                }
            }
        }.onFailure { err ->
            val msg = err.message ?: "Gagal menghubungkan akun Google."
            emitMessage(msg)
        }
    }

    private fun proceedAfterAuthorized(email: String, onConnectedSuccess: () -> Unit) {
        _pendingGoogleEmail.value = email
        emitMessage("Akun Google terhubung: $email")
        when (pendingSetupAction) {
            PendingSetupAction.INSTALL_DATABASE -> {
                _showActivationDialog.value = true
            }
            PendingSetupAction.CONNECT_DATABASE -> {
                executeConnectExistingDatabase(email, onConnectedSuccess)
            }
            PendingSetupAction.NONE -> Unit
        }
    }

    fun dismissActivationDialog() {
        _showActivationDialog.value = false
    }

    fun dismissSetupSuccessDialog() {
        _setupSuccessMessage.value = null
    }

    fun submitActivationCode(code: String): String? {
        if (code.trim() != GoogleDriveSheetsRepository.DEV_ACTIVATION_CODE) {
            return "Kode Aktivasi Developer salah! Masukkan kode yang valid."
        }
        val email = _pendingGoogleEmail.value
        if (email.isBlank()) {
            return "Akun Google belum terhubung."
        }
        _showActivationDialog.value = false
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menyiapkan database Google Drive & Sheets..."
            val res = repository.installDatabase(email) { step ->
                _busyMessage.value = step
            }
            _isBusy.value = false
            res.onSuccess {
                _setupSuccessMessage.value =
                    "Database 'Database_Kasir_KU' berhasil di-install di folder 'Kasir Ku' akun $email.\n\nLogin Owner default:\nUsername: owner\nKata Sandi: owner123"
                emitMessage("Install Database berhasil!")
            }.onFailure { err ->
                emitMessage("Gagal install database: ${err.message}")
            }
        }
        return null
    }

    private fun executeConnectExistingDatabase(email: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menghubungkan ke database Google Drive..."
            val res = repository.connectExistingDatabase(email) { step ->
                _busyMessage.value = step
            }
            _isBusy.value = false
            res.onSuccess {
                emitMessage("Berhasil terhubung ke Database_Kasir_KU!")
                onSuccess()
            }.onFailure { err ->
                emitMessage(err.message ?: "Gagal menghubungkan database.")
            }
        }
    }

    fun syncFromGoogleSheets() {
        if (sessionState.value.isDemoMode) {
            emitMessage("Mode Demo berjalan secara lokal (tidak terhubung ke Google Sheets).")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menyinkronkan data dengan Google Sheets..."
            val res = repository.syncAllFromSheets()
            _isBusy.value = false
            res.onSuccess { emitMessage("Data berhasil disinkronkan.") }
                .onFailure { emitMessage("Sinkronisasi gagal: ${it.message}") }
        }
    }

    fun syncPendingOfflineData() {
        if (sessionState.value.isDemoMode) {
            emitMessage("Mode Demo tidak memerlukan sinkronisasi cloud.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Mengunggah data offline ke Google Sheets..."
            val res = repository.syncPendingOfflineData()
            _isBusy.value = false
            res.onSuccess { count ->
                if (count > 0) {
                    emitMessage("$count perubahan offline berhasil disinkronkan.")
                } else {
                    emitMessage("Semua data sudah sinkron.")
                }
            }.onFailure { err ->
                emitMessage("Gagal sinkron data offline: ${err.message}")
            }
        }
    }

    suspend fun resolveStartupDestination(): StartupDestination =
        repository.resolveStartupDestination()

    fun enterDemoMode(autoLoginRole: String?, onReady: (StartupDestination) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menyiapkan Mode Demo..."
            clearCart()
            val res = repository.startDemoDatabase(autoLoginRole)
            _isBusy.value = false
            res.onSuccess { destination ->
                emitMessage("Mode Demo aktif! Batas: 3 produk, 2 kategori, 5 transaksi.")
                onReady(destination)
            }.onFailure { err ->
                emitMessage("Gagal membuka Mode Demo: ${err.message}")
            }
        }
    }

    fun resetDemo(onDone: () -> Unit = {}) {
        if (!sessionState.value.isDemoMode) return
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Mereset data Mode Demo..."
            clearCart()
            _lastCompletedTransaction.value = null
            val res = repository.resetDemoData()
            _isBusy.value = false
            res.onSuccess {
                emitMessage("Data Demo berhasil di-reset ke kondisi awal (0/3 produk, 0/2 kategori, 0/5 transaksi).")
                onDone()
            }.onFailure { err ->
                emitMessage("Gagal reset demo: ${err.message}")
            }
        }
    }

    fun exitDemoToSetup(onDone: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Keluar dari Mode Demo..."
            clearCart()
            _lastCompletedTransaction.value = null
            repository.exitDemoMode()
            _isBusy.value = false
            emitMessage("Keluar dari Mode Demo.")
            onDone()
        }
    }

    fun login(username: String, password: String, onSuccess: (UserAccount) -> Unit) {
        viewModelScope.launch {
            if (username.isBlank() || password.isBlank()) {
                emitMessage("Username dan kata sandi wajib diisi.")
                return@launch
            }
            _isBusy.value = true
            _busyMessage.value = "Memverifikasi akun..."
            // Try syncing latest Users from Google Sheets first (skip in Demo mode; fallback to Room if offline)
            if (!sessionState.value.isDemoMode) {
                runCatching { repository.syncAllFromSheets() }
            }
            val currentUsers = users.value.ifEmpty {
                db.kasirDao().getUsersOnce().map { it.toDomain() }
            }
            val matched = currentUsers.firstOrNull {
                it.username.equals(username.trim(), ignoreCase = false) && it.password == password
            }
            _isBusy.value = false

            if (matched != null) {
                sessionPrefs.setLoggedInUserId(matched.id, matched.role)
                emitMessage("Selamat datang, ${matched.nama} (${matched.role})")
                onSuccess(matched)
            } else {
                emitMessage("Username atau kata sandi tidak sesuai.")
            }
        }
    }

    fun logout(onDone: () -> Unit) {
        viewModelScope.launch {
            clearCart()
            sessionPrefs.clearUserSession()
            onDone()
        }
    }

    fun disconnectDatabase(onDone: () -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Memutuskan hubungan dengan database..."
            clearCart()
            _lastCompletedTransaction.value = null
            _pendingGoogleEmail.value = ""
            _showActivationDialog.value = false
            _setupSuccessMessage.value = null
            runCatching { authHelper.signOutGoogle() }
            val res = repository.disconnectDatabase()
            _isBusy.value = false
            res.onSuccess {
                emitMessage("Hubungan dengan database berhasil diputuskan.")
                onDone()
            }.onFailure { err ->
                emitMessage("Gagal memutuskan database: ${err.message}")
            }
        }
    }

    // --- Cart & POS Operations ---

    fun addToCart(product: Product) {
        if (product.stok <= 0) {
            emitMessage("Stok ${product.namaProduk} habis!")
            return
        }
        val current = _cart.value.toMutableList()
        val idx = current.indexOfFirst { it.productId == product.id }
        if (idx >= 0) {
            val item = current[idx]
            if (item.qty >= product.stok) {
                emitMessage("Stok ${product.namaProduk} hanya tersisa ${product.stok}.")
                return
            }
            current[idx] = item.copy(qty = item.qty + 1)
        } else {
            current.add(
                CartItem(
                    productId = product.id,
                    kodeBarcode = product.kodeBarcode,
                    namaProduk = product.namaProduk,
                    hargaJual = product.hargaJual,
                    qty = 1,
                    satuan = product.satuan,
                    fotoUrl = product.fotoUrl
                )
            )
        }
        _cart.value = current
    }

    fun incrementCartItem(productId: String) {
        val product = products.value.firstOrNull { it.id == productId }
        val current = _cart.value.toMutableList()
        val idx = current.indexOfFirst { it.productId == productId }
        if (idx >= 0) {
            val item = current[idx]
            val maxStock = product?.stok ?: Int.MAX_VALUE
            if (item.qty >= maxStock) {
                emitMessage("Stok maksimal tercapai ($maxStock).")
                return
            }
            current[idx] = item.copy(qty = item.qty + 1)
            _cart.value = current
        }
    }

    fun decrementCartItem(productId: String) {
        val current = _cart.value.toMutableList()
        val idx = current.indexOfFirst { it.productId == productId }
        if (idx >= 0) {
            val item = current[idx]
            if (item.qty <= 1) {
                current.removeAt(idx)
            } else {
                current[idx] = item.copy(qty = item.qty - 1)
            }
            _cart.value = current
        }
    }

    fun removeCartItem(productId: String) {
        _cart.value = _cart.value.filterNot { it.productId == productId }
    }

    fun clearCart() {
        _cart.value = emptyList()
    }

    fun scanBarcodeAddToCart(code: String): Product? {
        val trimmed = code.trim()
        val match = products.value.firstOrNull {
            it.kodeBarcode.equals(trimmed, ignoreCase = true) || it.id.equals(trimmed, ignoreCase = true)
        }
        if (match != null) {
            addToCart(match)
            emitMessage("Ditambahkan: ${match.namaProduk}")
        } else {
            emitMessage("Produk dengan kode '$trimmed' tidak ditemukan.")
        }
        return match
    }

    fun checkoutOrder(
        mode: PaymentOrderMode,
        paymentMethod: String,
        paidAmount: Long,
        customerName: String,
        customerPhone: String = "",
        mergeOrderIds: Set<String>,
        onSuccess: (TransactionRecord) -> Unit
    ) {
        val items = _cart.value
        if (items.isEmpty() && mode != PaymentOrderMode.GABUNGKAN_PESANAN) {
            emitMessage("Keranjang masih kosong.")
            return
        }
        if (sessionState.value.isDemoMode) {
            val demoErr = GoogleDriveSheetsRepository.validateDemoNewTransaction(transactions.value.size)
            if (demoErr != null) {
                emitMessage(demoErr)
                return
            }
        }

        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menyimpan transaksi..."
            val cashierName = currentUser.value?.nama ?: "Kasir"

            if (mode == PaymentOrderMode.GABUNGKAN_PESANAN) {
                if (mergeOrderIds.isEmpty()) {
                    _isBusy.value = false
                    emitMessage("Pilih minimal 1 pesanan yang ingin digabungkan.")
                    return@launch
                }
                val selectedOrders = transactions.value.filter { it.idTransaksi in mergeOrderIds }
                val combinedMap = linkedMapOf<String, CartItem>()
                (selectedOrders.flatMap { it.parseItems() } + items).forEach { ci ->
                    val prev = combinedMap[ci.productId]
                    combinedMap[ci.productId] = if (prev == null) ci else prev.copy(qty = prev.qty + ci.qty)
                }
                val combinedItems = combinedMap.values.toList()
                val total = combinedItems.sumOf { it.subtotal }
                val labelCustomer = customerName.ifBlank {
                    selectedOrders.mapNotNull { it.parseCustomerName().takeIf(String::isNotBlank) }
                        .distinct().joinToString(" + ").ifBlank { "Pesanan Gabungan" }
                }
                val mergedTrx = TransactionRecord(
                    idTransaksi = Formatters.generateId("TRX"),
                    tanggal = Formatters.todayDate(),
                    waktu = Formatters.currentTime(),
                    kasir = cashierName,
                    metodePesanan = mode.label,
                    metodeBayar = "-",
                    totalHarga = total,
                    bayar = 0L,
                    kembalian = 0L,
                    status = "Pending",
                    detailItemJson = TransactionRecord.encodeDetailJson(combinedItems, labelCustomer, customerPhone)
                )
                val updatedOld = selectedOrders.map { it.copy(status = "Digabung") }
                repository.updateTransactionsBatch(updatedOld)
                val res = repository.saveTransaction(mergedTrx, deductStock = items.isNotEmpty())
                _isBusy.value = false
                res.onSuccess {
                    clearCart()
                    _lastCompletedTransaction.value = mergedTrx
                    emitMessage("Pesanan berhasil digabungkan!")
                    onSuccess(mergedTrx)
                }.onFailure { emitMessage("Gagal menyimpan: ${it.message}") }
                return@launch
            }

            val total = items.sumOf { it.subtotal }
            val (status, bayarVal, kembalianVal, methodVal) = when (mode) {
                PaymentOrderMode.BAYAR_LANGSUNG -> {
                    val paid = if (paymentMethod == "Non-Tunai" && paidAmount < total) total else paidAmount
                    if (paid < total) {
                        _isBusy.value = false
                        emitMessage("Nominal pembayaran kurang dari total belanja.")
                        return@launch
                    }
                    Quad("Selesai", paid, (paid - total).coerceAtLeast(0L), paymentMethod)
                }
                PaymentOrderMode.HUTANG -> Quad("Hutang", 0L, 0L, "-")
                PaymentOrderMode.BUAT_PESANAN -> Quad("Pending", 0L, 0L, "-")
                PaymentOrderMode.GABUNGKAN_PESANAN -> Quad("Pending", 0L, 0L, "-")
            }

            val trx = TransactionRecord(
                idTransaksi = Formatters.generateId("TRX"),
                tanggal = Formatters.todayDate(),
                waktu = Formatters.currentTime(),
                kasir = cashierName,
                metodePesanan = mode.label,
                metodeBayar = methodVal,
                totalHarga = total,
                bayar = bayarVal,
                kembalian = kembalianVal,
                status = status,
                detailItemJson = TransactionRecord.encodeDetailJson(items, customerName, customerPhone)
            )
            val res = repository.saveTransaction(trx, deductStock = true)
            _isBusy.value = false
            res.onSuccess {
                clearCart()
                _lastCompletedTransaction.value = trx
                emitMessage("Transaksi $status berhasil disimpan!")
                onSuccess(trx)
            }.onFailure {
                emitMessage("Gagal menyimpan transaksi: ${it.message}")
            }
        }
    }

    fun settlePendingOrder(
        order: TransactionRecord,
        paymentMethod: String,
        paidAmount: Long,
        onSuccess: (TransactionRecord) -> Unit
    ) {
        viewModelScope.launch {
            val total = order.totalHarga
            val paid = if (paymentMethod == "Non-Tunai" && paidAmount < total) total else paidAmount
            if (paid < total) {
                emitMessage("Nominal pembayaran kurang dari total pesanan.")
                return@launch
            }
            _isBusy.value = true
            _busyMessage.value = "Menyelesaikan pembayaran pesanan..."
            val settled = order.copy(
                metodeBayar = paymentMethod,
                bayar = paid,
                kembalian = (paid - total).coerceAtLeast(0L),
                status = "Selesai"
            )
            val res = repository.updateTransactionsBatch(listOf(settled))
            _isBusy.value = false
            res.onSuccess {
                _lastCompletedTransaction.value = settled
                emitMessage("Pesanan ${order.idTransaksi} lunas!")
                onSuccess(settled)
            }.onFailure { emitMessage("Gagal melunasi pesanan: ${it.message}") }
        }
    }

    fun mergePendingOrdersOnly(orderIds: Set<String>) {
        if (orderIds.size < 2) {
            emitMessage("Pilih minimal 2 pesanan untuk digabungkan.")
            return
        }
        if (sessionState.value.isDemoMode) {
            val demoErr = GoogleDriveSheetsRepository.validateDemoNewTransaction(transactions.value.size)
            if (demoErr != null) {
                emitMessage(demoErr)
                return
            }
        }
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menggabungkan pesanan..."
            val selected = transactions.value.filter { it.idTransaksi in orderIds }
            val combinedMap = linkedMapOf<String, CartItem>()
            selected.flatMap { it.parseItems() }.forEach { ci ->
                val prev = combinedMap[ci.productId]
                combinedMap[ci.productId] = if (prev == null) ci else prev.copy(qty = prev.qty + ci.qty)
            }
            val items = combinedMap.values.toList()
            val total = items.sumOf { it.subtotal }
            val names = selected.mapNotNull { it.parseCustomerName().takeIf(String::isNotBlank) }
                .distinct().joinToString(" + ").ifBlank { "Gabungan Pesanan" }
            val merged = TransactionRecord(
                idTransaksi = Formatters.generateId("TRX"),
                tanggal = Formatters.todayDate(),
                waktu = Formatters.currentTime(),
                kasir = currentUser.value?.nama ?: "Kasir",
                metodePesanan = "Gabungkan Pesanan",
                metodeBayar = "-",
                totalHarga = total,
                bayar = 0L,
                kembalian = 0L,
                status = "Pending",
                detailItemJson = TransactionRecord.encodeDetailJson(items, names)
            )
            val oldUpdated = selected.map { it.copy(status = "Digabung") }
            val res = repository.updateTransactionsBatch(oldUpdated + merged)
            _isBusy.value = false
            res.onSuccess { emitMessage("${selected.size} pesanan berhasil digabungkan!") }
                .onFailure { emitMessage("Gagal menggabungkan pesanan: ${it.message}") }
        }
    }

    // --- Cash Flow & Reset Saldo ---

    fun addCashFlow(
        metode: String,
        nominal: Long,
        jenisTransaksi: String,
        tanggal: String,
        waktu: String,
        keterangan: String,
        onDone: () -> Unit
    ) {
        if (nominal <= 0L) {
            emitMessage("Nominal harus lebih dari Rp 0.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menyimpan arus kas..."
            val record = CashFlowRecord(
                idKas = Formatters.generateId("KAS"),
                tanggal = tanggal,
                waktu = waktu,
                jenisTransaksi = jenisTransaksi,
                metode = metode,
                nominal = nominal,
                keterangan = keterangan.ifBlank { "Kas $jenisTransaksi ($metode)" },
                inputOleh = currentUser.value?.nama ?: "Owner"
            )
            val res = repository.appendCashFlow(record)
            _isBusy.value = false
            res.onSuccess {
                emitMessage("Catatan kas $jenisTransaksi berhasil disimpan!")
                onDone()
            }.onFailure { emitMessage("Gagal menyimpan kas: ${it.message}") }
        }
    }

    fun resetSaldoWithOwnerVerification(
        username: String,
        password: String,
        onSuccess: () -> Unit
    ) {
        val owner = users.value.firstOrNull { it.isOwner }
        if (owner == null || owner.username != username.trim() || owner.password != password) {
            emitMessage("Verifikasi gagal! Username atau kata sandi Owner salah.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Mereset seluruh data transaksi & arus kas..."
            val res = repository.resetSaldo()
            _isBusy.value = false
            res.onSuccess {
                emitMessage("Saldo berhasil di-reset menjadi Rp 0.")
                onSuccess()
            }.onFailure { emitMessage("Gagal reset saldo: ${it.message}") }
        }
    }

    // --- Product CRUD & Excel Import ---

    fun saveProduct(
        existingId: String?,
        kodeBarcode: String,
        namaProduk: String,
        kategori: String,
        hargaBeli: Long,
        hargaJual: Long,
        stok: Int,
        satuan: String,
        fotoUrl: String,
        onDone: () -> Unit
    ) {
        if (namaProduk.isBlank()) {
            emitMessage("Nama produk wajib diisi.")
            return
        }
        if (sessionState.value.isDemoMode) {
            val demoErr = GoogleDriveSheetsRepository.validateDemoProductSave(
                existingProducts = products.value,
                editingProductId = existingId,
                category = kategori
            )
            if (demoErr != null) {
                emitMessage(demoErr)
                return
            }
        }
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = if (sessionState.value.isDemoMode) {
                "Menyimpan produk Demo..."
            } else {
                "Menyimpan produk ke Google Sheets..."
            }
            val product = Product(
                id = existingId ?: Formatters.generateId("PRD"),
                kodeBarcode = kodeBarcode.ifBlank { Formatters.generateBarcodeNumber() },
                namaProduk = namaProduk.trim(),
                kategori = kategori.ifBlank { "Umum" }.trim(),
                hargaBeli = hargaBeli,
                hargaJual = hargaJual,
                stok = stok,
                satuan = satuan.ifBlank { "pcs" }.trim(),
                fotoUrl = fotoUrl
            )
            val res = repository.upsertProduct(product)
            _isBusy.value = false
            res.onSuccess {
                emitMessage("Produk '${product.namaProduk}' tersimpan!")
                onDone()
            }.onFailure { emitMessage("Gagal menyimpan produk: ${it.message}") }
        }
    }

    fun saveProductsBatch(newProducts: List<Product>, onDone: () -> Unit) {
        if (newProducts.isEmpty()) {
            emitMessage("Pilih minimal 1 produk.")
            return
        }
        if (sessionState.value.isDemoMode) {
            val demoErr = GoogleDriveSheetsRepository.validateDemoBatchProducts(
                existingProducts = products.value,
                incomingProducts = newProducts
            )
            if (demoErr != null) {
                emitMessage(demoErr)
                return
            }
        }
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menyimpan ${newProducts.size} produk ke database..."
            val res = repository.insertProductsBatch(newProducts)
            _isBusy.value = false
            res.onSuccess {
                emitMessage("${newProducts.size} produk berhasil ditambahkan!")
                onDone()
            }.onFailure { emitMessage("Gagal menyimpan produk: ${it.message}") }
        }
    }

    fun deleteProduct(product: Product) {
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menghapus produk..."
            val res = repository.deleteProduct(product.id)
            _isBusy.value = false
            res.onSuccess { emitMessage("Produk '${product.namaProduk}' dihapus.") }
                .onFailure { emitMessage("Gagal menghapus produk: ${it.message}") }
        }
    }

    fun importProductsFromExcelUri(uri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Membaca file Excel / CSV..."
            val parsed = ExcelManager.importProductsFromUri(context, uri)
            parsed.onSuccess { imported ->
                if (sessionState.value.isDemoMode) {
                    val demoErr = GoogleDriveSheetsRepository.validateDemoBatchProducts(
                        existingProducts = products.value,
                        incomingProducts = imported
                    )
                    if (demoErr != null) {
                        _isBusy.value = false
                        emitMessage(demoErr)
                        return@onSuccess
                    }
                }
                _busyMessage.value = if (sessionState.value.isDemoMode) {
                    "Menyimpan ${imported.size} produk Demo..."
                } else {
                    "Mengunggah ${imported.size} produk ke Google Sheets..."
                }
                val res = repository.insertProductsBatch(imported)
                _isBusy.value = false
                res.onSuccess { emitMessage("${imported.size} produk berhasil di-import!") }
                    .onFailure { emitMessage("Gagal sinkron import: ${it.message}") }
            }.onFailure { err ->
                _isBusy.value = false
                emitMessage("Gagal import file: ${err.message}")
            }
        }
    }

    fun uploadImage(uri: Uri, prefix: String, onUploaded: (String) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Mengunggah gambar ke Google Drive..."
            val res = repository.uploadImageToDrive(uri, prefix)
            _isBusy.value = false
            res.onSuccess { url ->
                emitMessage("Foto berhasil diunggah ke Google Drive!")
                onUploaded(url)
            }.onFailure { err ->
                emitMessage("Gagal unggah foto: ${err.message}")
            }
        }
    }

    // --- Customer CRUD (Offline-First Local Room Storage) ---

    fun saveCustomer(
        existingId: String?,
        nama: String,
        noTelepon: String,
        alamat: String = "",
        catatan: String = "",
        totalHutang: Long = 0L,
        onDone: () -> Unit = {}
    ) {
        if (nama.isBlank()) {
            emitMessage("Nama pelanggan wajib diisi.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menyimpan data pelanggan..."
            val existing = existingId?.let { id -> customers.value.firstOrNull { it.id == id } }
            val customer = Customer(
                id = existingId ?: Formatters.generateId("CST"),
                nama = nama.trim(),
                noTelepon = noTelepon.trim(),
                alamat = alamat.trim(),
                catatan = catatan.trim(),
                totalTransaksi = existing?.totalTransaksi ?: 0,
                totalBelanja = existing?.totalBelanja ?: 0L,
                totalHutang = totalHutang
            )
            val res = repository.upsertCustomer(customer)
            _isBusy.value = false
            res.onSuccess {
                emitMessage("Pelanggan '${customer.nama}' tersimpan!")
                onDone()
            }.onFailure { emitMessage("Gagal menyimpan pelanggan: ${it.message}") }
        }
    }

    fun deleteCustomer(customer: Customer) {
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menghapus data pelanggan..."
            val res = repository.deleteCustomer(customer.id)
            _isBusy.value = false
            res.onSuccess { emitMessage("Pelanggan '${customer.nama}' dihapus.") }
                .onFailure { emitMessage("Gagal menghapus pelanggan: ${it.message}") }
        }
    }

    // --- Cashier CRUD ---

    fun saveCashier(
        existingId: String?,
        nama: String,
        username: String,
        password: String,
        fotoUrl: String,
        onDone: () -> Unit
    ) {
        if (nama.isBlank() || username.isBlank() || password.isBlank()) {
            emitMessage("Nama, username, dan kata sandi wajib diisi.")
            return
        }
        val duplicate = users.value.any {
            it.username.equals(username.trim(), ignoreCase = true) && it.id != existingId
        }
        if (duplicate) {
            emitMessage("Username '$username' sudah digunakan.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menyimpan data kasir..."
            val user = UserAccount(
                id = existingId ?: Formatters.generateId("USR"),
                nama = nama.trim(),
                username = username.trim(),
                password = password,
                role = "Kasir",
                email = sessionState.value.googleAccountEmail,
                fotoUrl = fotoUrl
            )
            val res = repository.upsertUser(user)
            _isBusy.value = false
            res.onSuccess {
                emitMessage("Akun kasir '${user.nama}' tersimpan!")
                onDone()
            }.onFailure { emitMessage("Gagal menyimpan kasir: ${it.message}") }
        }
    }

    fun deleteCashier(user: UserAccount) {
        if (user.isOwner) return
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menghapus akun kasir..."
            val res = repository.deleteUser(user.id)
            _isBusy.value = false
            res.onSuccess { emitMessage("Kasir '${user.nama}' dihapus.") }
                .onFailure { emitMessage("Gagal menghapus kasir: ${it.message}") }
        }
    }

    // --- Owner Profile, Password & Store/Printer Settings ---

    fun updateOwnerProfile(nama: String, fotoUrl: String, onDone: () -> Unit) {
        val owner = currentUser.value ?: return
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Memperbarui profil Owner..."
            val res = repository.upsertUser(owner.copy(nama = nama.trim(), fotoUrl = fotoUrl))
            _isBusy.value = false
            res.onSuccess {
                emitMessage("Profil Owner berhasil diperbarui!")
                onDone()
            }.onFailure { emitMessage("Gagal memperbarui profil: ${it.message}") }
        }
    }

    fun changeOwnerPassword(oldPass: String, newPass: String, onDone: () -> Unit) {
        val owner = currentUser.value ?: return
        if (owner.password != oldPass) {
            emitMessage("Kata sandi lama tidak sesuai.")
            return
        }
        if (newPass.length < 4) {
            emitMessage("Kata sandi baru minimal 4 karakter.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Mengubah kata sandi Owner..."
            val res = repository.upsertUser(owner.copy(password = newPass))
            _isBusy.value = false
            res.onSuccess {
                emitMessage("Kata sandi berhasil diubah!")
                onDone()
            }.onFailure { emitMessage("Gagal mengubah kata sandi: ${it.message}") }
        }
    }

    fun saveStoreSettings(settings: StoreSettings, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Menyimpan pengaturan toko & printer..."
            val res = repository.saveStoreSettings(settings)
            _isBusy.value = false
            res.onSuccess {
                emitMessage("Pengaturan berhasil disimpan!")
                onDone()
            }.onFailure { emitMessage("Gagal menyimpan pengaturan: ${it.message}") }
        }
    }

    fun testPrint(settings: StoreSettings) {
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Mengirim tes cetak ke printer..."
            val res = EscPosPrinterManager.testPrint(context, settings)
            _isBusy.value = false
            res.onSuccess { emitMessage(it) }
                .onFailure { emitMessage("Tes Print gagal: ${it.message}") }
        }
    }

    fun printTransactionReceipt(transaction: TransactionRecord) {
        viewModelScope.launch {
            _isBusy.value = true
            _busyMessage.value = "Mencetak struk..."
            val res = EscPosPrinterManager.printReceipt(context, transaction, storeSettings.value)
            _isBusy.value = false
            res.onSuccess { emitMessage(it) }
                .onFailure { emitMessage("Gagal cetak struk: ${it.message}") }
        }
    }

    fun sendReceiptViaWhatsApp(
        transaction: TransactionRecord,
        customerPhone: String,
        asImage: Boolean
    ) {
        val settings = storeSettings.value
        val res = if (asImage) {
            WhatsAppManager.sendReceiptImage(context, transaction, settings, customerPhone, settings.waPreferBusiness)
        } else {
            WhatsAppManager.sendReceiptText(context, transaction, settings, customerPhone, settings.waPreferBusiness)
        }
        res.onSuccess { emitMessage(it) }
            .onFailure { emitMessage("Gagal membuka WhatsApp: ${it.message}") }
    }

    fun saveWhatsAppConfig(storeNumber: String, preferBusiness: Boolean) {
        viewModelScope.launch {
            sessionPrefs.saveWhatsAppConfig(storeNumber, preferBusiness)
            emitMessage("Pengaturan WhatsApp berhasil disimpan!")
        }
    }

    fun testWhatsAppConnection(phone: String, preferBusiness: Boolean) {
        val storeName = storeSettings.value.namaWarung.ifBlank { "Kasir KU" }
        val res = WhatsAppManager.openDirectWhatsAppChat(
            context = context,
            phone = phone,
            message = "Halo, ini adalah pesan tes koneksi WhatsApp dari aplikasi POS *$storeName* (Kasir KU).",
            preferBusiness = preferBusiness
        )
        res.onSuccess { emitMessage(it) }
            .onFailure { emitMessage("Tes WhatsApp gagal: ${it.message}") }
    }

    companion object {
        fun computeSummary(
            transactions: List<TransactionRecord>,
            cashFlows: List<CashFlowRecord>
        ): FinancialSummary {
            val completed = transactions.filter {
                it.status.equals("Selesai", ignoreCase = true) || it.status.equals("Lunas", ignoreCase = true)
            }
            val pemasukanPenjualan = completed.sumOf { it.totalHarga }
            val tunaiPenjualan = completed.filter { it.metodeBayar.equals("Tunai", ignoreCase = true) }
                .sumOf { it.totalHarga }
            val nonTunaiPenjualan = completed.filter { !it.metodeBayar.equals("Tunai", ignoreCase = true) }
                .sumOf { it.totalHarga }

            val kasMasuk = cashFlows.filter { it.jenisTransaksi.equals("Masuk", ignoreCase = true) }
            val kasKeluar = cashFlows.filter { it.jenisTransaksi.equals("Keluar", ignoreCase = true) }

            val tunaiMasuk = kasMasuk.filter { it.metode.equals("Tunai", ignoreCase = true) }.sumOf { it.nominal }
            val nonTunaiMasuk = kasMasuk.filter { !it.metode.equals("Tunai", ignoreCase = true) }.sumOf { it.nominal }

            val tunaiKeluar = kasKeluar.filter { it.metode.equals("Tunai", ignoreCase = true) }.sumOf { it.nominal }
            val nonTunaiKeluar = kasKeluar.filter { !it.metode.equals("Tunai", ignoreCase = true) }.sumOf { it.nominal }

            val totalMasukLain = kasMasuk.sumOf { it.nominal }
            val totalKeluar = kasKeluar.sumOf { it.nominal }

            val saldoTunai = tunaiPenjualan + tunaiMasuk - tunaiKeluar
            val saldoNonTunai = nonTunaiPenjualan + nonTunaiMasuk - nonTunaiKeluar

            return FinancialSummary(
                totalSaldo = saldoTunai + saldoNonTunai,
                saldoTunai = saldoTunai,
                saldoNonTunai = saldoNonTunai,
                pemasukanPenjualan = pemasukanPenjualan,
                kasMasukLain = totalMasukLain,
                kasKeluar = totalKeluar,
                labaBersih = pemasukanPenjualan + totalMasukLain - totalKeluar,
                totalTransaksiSelesai = completed.size
            )
        }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
