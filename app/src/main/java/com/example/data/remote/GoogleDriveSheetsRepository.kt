package com.example.data.remote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.data.local.CashFlowEntity
import com.example.data.local.CustomerEntity
import com.example.data.local.KasirDao
import com.example.data.local.ProductEntity
import com.example.data.local.SessionPreferences
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.TransactionEntity
import com.example.data.local.TransactionItemEntity
import com.example.data.local.UserEntity
import com.example.domain.model.CashFlowRecord
import com.example.domain.model.Customer
import com.example.domain.model.Product
import com.example.domain.model.SessionState
import com.example.domain.model.StoreSettings
import com.example.domain.model.TransactionRecord
import com.example.domain.model.UserAccount
import com.example.util.Formatters
import com.example.util.NetworkConnectivityMonitor
import com.google.android.gms.common.api.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.HttpException
import java.io.ByteArrayOutputStream

enum class StartupDestination {
    SETUP,
    LOGIN,
    OWNER_MAIN,
    KASIR_MAIN
}

class GoogleDriveSheetsRepository(
    private val context: Context,
    private val dao: KasirDao,
    private val sessionPrefs: SessionPreferences,
    private val authHelper: GoogleAuthHelper,
    private val networkMonitor: NetworkConnectivityMonitor = NetworkConnectivityMonitor(context),
    private val driveApi: GoogleDriveApi = GoogleApiFactory.driveApi,
    private val sheetsApi: GoogleSheetsApi = GoogleApiFactory.sheetsApi
) {
    private val syncMutex = Mutex()

    companion object {
        const val FOLDER_ROOT_NAME = "Kasir Ku"
        const val FOLDER_IMAGE_NAME = "Gambar_Produk"
        const val SPREADSHEET_NAME = "Database_Kasir_KU"
        const val DEV_ACTIVATION_CODE = "130592"

        const val DEMO_DB_ID = "DEMO_MODE_DB"
        const val DEMO_OWNER_ID = "USR-OWNER"
        const val DEMO_KASIR_ID = "USR-KASIR-DEMO"
        const val MAX_DEMO_PRODUCTS = 3
        const val MAX_DEMO_CATEGORIES = 2
        const val MAX_DEMO_TRANSACTIONS = 5

        const val MIME_FOLDER = "application/vnd.google-apps.folder"
        const val MIME_SPREADSHEET = "application/vnd.google-apps.spreadsheet"

        fun countDistinctCategories(products: List<Product>): Int =
            products.map { it.kategori.trim().ifBlank { "Umum" }.lowercase() }.toSet().size

        fun validateDemoProductSave(
            existingProducts: List<Product>,
            editingProductId: String?,
            category: String
        ): String? {
            val isNew = editingProductId.isNullOrBlank() || existingProducts.none { it.id == editingProductId }
            if (isNew && existingProducts.size >= MAX_DEMO_PRODUCTS) {
                return "Batas Mode Demo: maksimal hanya $MAX_DEMO_PRODUCTS produk yang dapat ditambahkan."
            }
            val normalizedNewCategory = category.trim().ifBlank { "Umum" }.lowercase()
            val otherCategories = existingProducts
                .filterNot { it.id == editingProductId }
                .map { it.kategori.trim().ifBlank { "Umum" }.lowercase() }
                .toMutableSet()
            otherCategories.add(normalizedNewCategory)
            if (otherCategories.size > MAX_DEMO_CATEGORIES) {
                return "Batas Mode Demo: maksimal hanya $MAX_DEMO_CATEGORIES kategori produk yang dapat digunakan."
            }
            return null
        }

        fun validateDemoBatchProducts(
            existingProducts: List<Product>,
            incomingProducts: List<Product>
        ): String? {
            if (incomingProducts.isEmpty()) return null
            val merged = linkedMapOf<String, Product>()
            existingProducts.forEach { merged[it.id] = it }
            incomingProducts.forEach { merged[it.id] = it }
            val resultList = merged.values.toList()
            if (resultList.size > MAX_DEMO_PRODUCTS) {
                return "Batas Mode Demo: maksimal hanya $MAX_DEMO_PRODUCTS produk (saat ini ${existingProducts.size}/$MAX_DEMO_PRODUCTS)."
            }
            val categoryCount = countDistinctCategories(resultList)
            if (categoryCount > MAX_DEMO_CATEGORIES) {
                return "Batas Mode Demo: maksimal hanya $MAX_DEMO_CATEGORIES kategori produk (terdeteksi $categoryCount kategori)."
            }
            return null
        }

        fun validateDemoNewTransaction(existingTransactionsCount: Int): String? {
            if (existingTransactionsCount >= MAX_DEMO_TRANSACTIONS) {
                return "Batas Mode Demo: maksimal hanya $MAX_DEMO_TRANSACTIONS transaksi yang dapat dibuat. Gunakan Reset Demo untuk mengulang."
            }
            return null
        }

        const val SHEET_USERS = "Users"
        const val SHEET_PRODUK = "Produk"
        const val SHEET_TRANSAKSI = "Transaksi"
        const val SHEET_ARUS_KAS = "Arus_Kas"
        const val SHEET_PENGATURAN = "Pengaturan_Toko"

        val HEADER_USERS = listOf("id", "nama", "username", "password", "role", "email", "foto_url")
        val HEADER_PRODUK = listOf(
            "id", "kode_barcode", "nama_produk", "kategori",
            "harga_beli", "harga_jual", "stok", "satuan", "foto_url"
        )
        val HEADER_TRANSAKSI = listOf(
            "id_transaksi", "tanggal", "waktu", "kasir", "metode_pesanan",
            "metode_bayar", "total_harga", "bayar", "kembalian", "status", "detail_item_json"
        )
        val HEADER_ARUS_KAS = listOf(
            "id_kas", "tanggal", "waktu", "jenis_transaksi", "metode",
            "nominal", "keterangan", "input_oleh"
        )
        val HEADER_PENGATURAN = listOf(
            "nama_warung", "alamat", "no_telepon", "catatan_struk", "logo_url",
            "printer_modul", "printer_tipe", "kertas_ukuran", "tampil_alamat", "tampil_telp"
        )
    }

    val sessionFlow: Flow<SessionState> = sessionPrefs.sessionFlow
    val usersFlow: Flow<List<UserAccount>> = dao.observeUsers().map { list -> list.map { it.toDomain() } }
    val customersFlow: Flow<List<Customer>> = dao.observeCustomers().map { list -> list.map { it.toDomain() } }
    val productsFlow: Flow<List<Product>> = dao.observeProducts().map { list -> list.map { it.toDomain() } }
    val transactionsFlow: Flow<List<TransactionRecord>> = dao.observeTransactions().map { list -> list.map { it.toDomain() } }
    val cashFlowsFlow: Flow<List<CashFlowRecord>> = dao.observeCashFlows().map { list -> list.map { it.toDomain() } }
    val pendingSyncCountFlow: Flow<Int> = combine(
        dao.observePendingSyncProducts(),
        dao.observePendingSyncTransactions(),
        dao.observePendingSyncCustomers(),
        dao.observePendingSyncCashFlows(),
        dao.observePendingSyncUsers()
    ) { pendingProducts, pendingTransactions, pendingCustomers, pendingCashFlows, pendingUsers ->
        pendingProducts.size + pendingTransactions.size + pendingCustomers.size +
            pendingCashFlows.size + pendingUsers.size
    }

    fun searchProductsFlow(query: String): Flow<List<Product>> =
        dao.searchProducts(query).map { list -> list.map { it.toDomain() } }

    fun searchCustomersFlow(query: String): Flow<List<Customer>> =
        dao.searchCustomers(query).map { list -> list.map { it.toDomain() } }

    val storeSettingsFlow: Flow<StoreSettings> = combine(
        dao.observeStoreSettings(),
        sessionPrefs.printerConfigFlow,
        sessionPrefs.waConfigFlow
    ) { entity, printerCfg, waCfg ->
        val (printerAddr, printerName, showLogo) = printerCfg
        val (waNumber, waBusiness) = waCfg
        entity?.toDomain(showLogo, printerAddr, printerName)?.copy(
            waStoreNumber = waNumber,
            waPreferBusiness = waBusiness
        ) ?: StoreSettings(
            tampilLogo = showLogo,
            printerAddress = printerAddr,
            printerName = printerName,
            waStoreNumber = waNumber,
            waPreferBusiness = waBusiness
        )
    }

    private suspend fun <T> withAuthBearer(
        emailHint: String? = null,
        block: suspend (bearer: String) -> T
    ): T {
        val session = sessionPrefs.sessionFlow.first()
        val email = emailHint ?: session.googleAccountEmail
        var token = authHelper.getAccessToken(email)
        return try {
            block("Bearer $token")
        } catch (e: HttpException) {
            if (e.code() == 401) {
                authHelper.invalidateToken(token)
                token = authHelper.getAccessToken(email)
                block("Bearer $token")
            } else {
                throw e
            }
        }
    }

    suspend fun installDatabase(
        accountEmail: String,
        onProgress: (String) -> Unit
    ): Result<SessionState> = withContext(Dispatchers.IO) {
        runCatching {
            withAuthBearer(accountEmail) { auth ->
                onProgress("Membuat folder '$FOLDER_ROOT_NAME' di Google Drive...")
                val existingRoot = findFolderByName(auth, FOLDER_ROOT_NAME, null)
                val rootFolderId = existingRoot?.id ?: driveApi.createFile(
                    auth,
                    CreateDriveFileRequest(name = FOLDER_ROOT_NAME, mimeType = MIME_FOLDER)
                ).id

                onProgress("Membuat subfolder '$FOLDER_IMAGE_NAME'...")
                val existingImgFolder = findFolderByName(auth, FOLDER_IMAGE_NAME, rootFolderId)
                val imageFolderId = existingImgFolder?.id ?: driveApi.createFile(
                    auth,
                    CreateDriveFileRequest(
                        name = FOLDER_IMAGE_NAME,
                        mimeType = MIME_FOLDER,
                        parents = listOf(rootFolderId)
                    )
                ).id

                onProgress("Membuat file Google Spreadsheet '$SPREADSHEET_NAME'...")
                val existingSheet = findSpreadsheetByName(auth, SPREADSHEET_NAME, rootFolderId)
                val spreadsheetId = existingSheet?.id ?: driveApi.createFile(
                    auth,
                    CreateDriveFileRequest(
                        name = SPREADSHEET_NAME,
                        mimeType = MIME_SPREADSHEET,
                        parents = listOf(rootFolderId)
                    )
                ).id

                onProgress("Menyiapkan 5 struktur sheet & kolom header...")
                ensureSheetsAndHeaders(auth, spreadsheetId, accountEmail)

                sessionPrefs.saveDatabaseConnection(
                    email = accountEmail,
                    rootFolderId = rootFolderId,
                    imageFolderId = imageFolderId,
                    spreadsheetId = spreadsheetId
                )

                onProgress("Menyinkronkan data awal ke cache lokal...")
                pullAllFromSheetsInternal(auth, spreadsheetId, accountEmail)

                sessionPrefs.sessionFlow.first()
            }
        }
    }

    suspend fun connectExistingDatabase(
        accountEmail: String,
        onProgress: (String) -> Unit
    ): Result<SessionState> = withContext(Dispatchers.IO) {
        runCatching {
            withAuthBearer(accountEmail) { auth ->
                onProgress("Mencari folder '$FOLDER_ROOT_NAME' di Google Drive...")
                val rootFolder = findFolderByName(auth, FOLDER_ROOT_NAME, null)
                    ?: throw IllegalStateException("Folder '$FOLDER_ROOT_NAME' tidak ditemukan di Google Drive akun $accountEmail. Gunakan tombol 'Install Database' terlebih dahulu.")

                onProgress("Memverifikasi subfolder '$FOLDER_IMAGE_NAME'...")
                val imgFolder = findFolderByName(auth, FOLDER_IMAGE_NAME, rootFolder.id)
                    ?: driveApi.createFile(
                        auth,
                        CreateDriveFileRequest(
                            name = FOLDER_IMAGE_NAME,
                            mimeType = MIME_FOLDER,
                            parents = listOf(rootFolder.id)
                        )
                    )

                onProgress("Mencari database '$SPREADSHEET_NAME'...")
                val spreadsheet = findSpreadsheetByName(auth, SPREADSHEET_NAME, rootFolder.id)
                    ?: throw IllegalStateException("File '$SPREADSHEET_NAME' tidak ditemukan di dalam folder '$FOLDER_ROOT_NAME'.")

                onProgress("Mengunduh & menyinkronkan data dari Google Sheets...")
                sessionPrefs.saveDatabaseConnection(
                    email = accountEmail,
                    rootFolderId = rootFolder.id,
                    imageFolderId = imgFolder.id,
                    spreadsheetId = spreadsheet.id
                )

                pullAllFromSheetsInternal(auth, spreadsheet.id, accountEmail)
                sessionPrefs.sessionFlow.first()
            }
        }
    }

    private suspend fun findFolderByName(
        auth: String,
        name: String,
        parentId: String?
    ): DriveFileItem? {
        val parentClause = if (parentId != null) " and '$parentId' in parents" else ""
        val q = "name='${escapeQuery(name)}' and mimeType='$MIME_FOLDER' and trashed=false$parentClause"
        return driveApi.listFiles(auth, q).files.firstOrNull()
    }

    private suspend fun findSpreadsheetByName(
        auth: String,
        name: String,
        parentId: String
    ): DriveFileItem? {
        val q = "name='${escapeQuery(name)}' and mimeType='$MIME_SPREADSHEET' and '$parentId' in parents and trashed=false"
        return driveApi.listFiles(auth, q).files.firstOrNull()
    }

    private fun escapeQuery(value: String): String = value.replace("'", "\\'")

    private suspend fun ensureSheetsAndHeaders(
        auth: String,
        spreadsheetId: String,
        ownerEmail: String
    ) {
        val info = sheetsApi.getSpreadsheet(auth, spreadsheetId)
        val existingTitles = info.sheets.map { it.properties.title }.toSet()
        val requests = mutableListOf<Map<String, Any>>()

        val firstSheet = info.sheets.firstOrNull()
        if (firstSheet != null && !existingTitles.contains(SHEET_USERS) && existingTitles.size == 1) {
            requests.add(
                mapOf(
                    "updateSheetProperties" to mapOf(
                        "properties" to mapOf(
                            "sheetId" to firstSheet.properties.sheetId,
                            "title" to SHEET_USERS
                        ),
                        "fields" to "title"
                    )
                )
            )
        } else if (!existingTitles.contains(SHEET_USERS)) {
            requests.add(mapOf("addSheet" to mapOf("properties" to mapOf("title" to SHEET_USERS))))
        }

        listOf(SHEET_PRODUK, SHEET_TRANSAKSI, SHEET_ARUS_KAS, SHEET_PENGATURAN).forEach { title ->
            if (!existingTitles.contains(title)) {
                requests.add(mapOf("addSheet" to mapOf("properties" to mapOf("title" to title))))
            }
        }

        if (requests.isNotEmpty()) {
            sheetsApi.batchUpdate(auth, spreadsheetId, BatchUpdateSpreadsheetRequest(requests))
        }

        // Write headers + default owner if Users is empty
        val existingUsers = sheetsApi.getValues(auth, spreadsheetId, "$SHEET_USERS!A1:G5").values.orEmpty()
        if (existingUsers.size <= 1) {
            sheetsApi.updateValues(
                auth,
                spreadsheetId,
                "$SHEET_USERS!A1:G2",
                body = ValueRangeBody(
                    values = listOf(
                        HEADER_USERS,
                        listOf("USR-OWNER", "Owner", "owner", "owner123", "Owner", ownerEmail, "")
                    )
                )
            )
        }

        writeHeaderIfMissing(auth, spreadsheetId, SHEET_PRODUK, HEADER_PRODUK, "A1:I1")
        writeHeaderIfMissing(auth, spreadsheetId, SHEET_TRANSAKSI, HEADER_TRANSAKSI, "A1:K1")
        writeHeaderIfMissing(auth, spreadsheetId, SHEET_ARUS_KAS, HEADER_ARUS_KAS, "A1:H1")

        val existingSettings = sheetsApi.getValues(auth, spreadsheetId, "$SHEET_PENGATURAN!A1:J2").values.orEmpty()
        if (existingSettings.size <= 1) {
            sheetsApi.updateValues(
                auth,
                spreadsheetId,
                "$SHEET_PENGATURAN!A1:J2",
                body = ValueRangeBody(
                    values = listOf(
                        HEADER_PENGATURAN,
                        listOf(
                            "Warung Kasir KU", "", "", "Terima kasih telah berbelanja!",
                            "", "v1", "Bluetooth", "58mm", "true", "true"
                        )
                    )
                )
            )
        }
    }

    private suspend fun writeHeaderIfMissing(
        auth: String,
        spreadsheetId: String,
        sheetName: String,
        headers: List<String>,
        range: String
    ) {
        val current = sheetsApi.getValues(auth, spreadsheetId, "$sheetName!$range").values.orEmpty()
        if (current.isEmpty()) {
            sheetsApi.updateValues(
                auth,
                spreadsheetId,
                "$sheetName!$range",
                body = ValueRangeBody(values = listOf(headers))
            )
        }
    }

    suspend fun syncAllFromSheets(): Result<Unit> = withContext(Dispatchers.IO) {
        syncBidirectional().map { Unit }
    }

    suspend fun syncPendingOfflineData(): Result<Int> = withContext(Dispatchers.IO) {
        syncBidirectional()
    }

    /**
     * Bidirectional sync between local Room storage and the connected Google Spreadsheet.
     * Local offline changes (pendingSync = true, pending deletions, pending reset) are merged
     * with remote Spreadsheet rows so neither local offline work nor remote updates are lost.
     */
    suspend fun syncBidirectional(): Result<Int> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            runCatching {
                val session = sessionPrefs.sessionFlow.first()
                if (session.isDemoMode || session.spreadsheetId == DEMO_DB_ID) {
                    return@runCatching 0
                }
                if (!session.isDatabaseConnected || session.spreadsheetId.isBlank()) {
                    throw IllegalStateException("Database Google belum terhubung.")
                }
                if (!networkMonitor.isCurrentlyOnline()) {
                    throw IOException("Tidak ada koneksi internet.")
                }

                withAuthBearer(session.googleAccountEmail) { auth ->
                    val spreadsheetId = session.spreadsheetId
                    val fallbackEmail = session.googleAccountEmail
                    var syncedChanges = 0

                    // 1. Users (merge remote + local pending + pending deletions)
                    val deletedUsers = sessionPrefs.getPendingDeletedUsers()
                    val localUsers = dao.getUsersOnce()
                    val pendingUsers = localUsers.filter { it.pendingSync }
                    val remoteUsers = fetchRemoteUsers(auth, spreadsheetId, fallbackEmail)
                    val mergedUsersMap = linkedMapOf<String, UserEntity>()
                    remoteUsers.filterNot { it.id in deletedUsers }.forEach { mergedUsersMap[it.id] = it }
                    pendingUsers.forEach { mergedUsersMap[it.id] = it.copy(pendingSync = false) }
                    if (mergedUsersMap.isEmpty()) {
                        mergedUsersMap["USR-OWNER"] = UserEntity(
                            "USR-OWNER", "Owner", "owner", "owner123", "Owner", fallbackEmail, "", false
                        )
                    }
                    val mergedUsers = mergedUsersMap.values.toList()
                    if (pendingUsers.isNotEmpty() || deletedUsers.isNotEmpty()) {
                        pushUserEntitiesToSheet(auth, spreadsheetId, mergedUsers)
                        sessionPrefs.clearPendingDeletedUsers()
                        syncedChanges += pendingUsers.size + deletedUsers.size
                    }
                    dao.clearUsers()
                    dao.insertUsers(mergedUsers)

                    // 2. Products (merge remote + local pending/stock updates + pending deletions)
                    val deletedProducts = sessionPrefs.getPendingDeletedProducts()
                    val localProducts = dao.getProductsOnce()
                    val pendingProducts = localProducts.filter { it.pendingSync }
                    val remoteProducts = fetchRemoteProducts(auth, spreadsheetId)
                    val mergedProductsMap = linkedMapOf<String, ProductEntity>()
                    remoteProducts.filterNot { it.id in deletedProducts }.forEach { mergedProductsMap[it.id] = it }
                    pendingProducts.forEach { mergedProductsMap[it.id] = it.copy(pendingSync = false) }
                    val mergedProducts = mergedProductsMap.values.toList()
                    if (pendingProducts.isNotEmpty() || deletedProducts.isNotEmpty()) {
                        pushProductEntitiesToSheet(auth, spreadsheetId, mergedProducts)
                        sessionPrefs.clearPendingDeletedProducts()
                        syncedChanges += pendingProducts.size + deletedProducts.size
                    }
                    dao.clearProducts()
                    if (mergedProducts.isNotEmpty()) dao.insertProducts(mergedProducts)

                    // 3. Handle offline Reset Saldo if triggered while offline
                    val pendingReset = sessionPrefs.isPendingResetSaldo()
                    if (pendingReset) {
                        sheetsApi.clearValues(auth, spreadsheetId, "$SHEET_TRANSAKSI!A2:K")
                        sheetsApi.clearValues(auth, spreadsheetId, "$SHEET_ARUS_KAS!A2:H")
                        sessionPrefs.setPendingResetSaldo(false)
                        syncedChanges += 1
                    }

                    // 4. Transactions (merge remote + local pending transactions + link customers & line items)
                    val localTransactions = dao.getTransactionsOnce()
                    val pendingTransactions = localTransactions.filter { it.pendingSync }
                    val remoteTransactions = if (pendingReset) {
                        emptyList()
                    } else {
                        fetchRemoteTransactions(auth, spreadsheetId)
                    }
                    val mergedTrxMap = linkedMapOf<String, TransactionEntity>()
                    remoteTransactions.forEach { mergedTrxMap[it.idTransaksi] = it }
                    pendingTransactions.forEach { mergedTrxMap[it.idTransaksi] = it.copy(pendingSync = false) }
                    val mergedTrx = mergedTrxMap.values.toList()
                    if (pendingTransactions.isNotEmpty()) {
                        pushTransactionEntitiesToSheet(auth, spreadsheetId, mergedTrx)
                        syncedChanges += pendingTransactions.size
                    }
                    dao.clearTransactions()
                    mergedTrx.forEach { entity ->
                        val items = entity.toDomain().parseItems().map {
                            TransactionItemEntity.fromCartItem(entity.idTransaksi, it)
                        }
                        dao.saveTransactionWithItems(entity, items)
                    }

                    // 5. Cash Flows (merge remote + local pending cash flows)
                    val localCashFlows = dao.getCashFlowsOnce()
                    val pendingCashFlows = localCashFlows.filter { it.pendingSync }
                    val remoteCashFlows = if (pendingReset) {
                        emptyList()
                    } else {
                        fetchRemoteCashFlows(auth, spreadsheetId)
                    }
                    val mergedKasMap = linkedMapOf<String, CashFlowEntity>()
                    remoteCashFlows.forEach { mergedKasMap[it.idKas] = it }
                    pendingCashFlows.forEach { mergedKasMap[it.idKas] = it.copy(pendingSync = false) }
                    val mergedKas = mergedKasMap.values.toList()
                    if (pendingCashFlows.isNotEmpty()) {
                        pushCashFlowEntitiesToSheet(auth, spreadsheetId, mergedKas)
                        syncedChanges += pendingCashFlows.size
                    }
                    dao.clearCashFlows()
                    if (mergedKas.isNotEmpty()) dao.insertCashFlows(mergedKas)

                    // 6. Store Settings (push local if edited offline, otherwise pull remote)
                    val localSettings = dao.getStoreSettingsOnce()
                    if (localSettings?.pendingSync == true) {
                        pushStoreSettingsEntityToSheet(auth, spreadsheetId, localSettings)
                        dao.markStoreSettingsSynced()
                        syncedChanges += 1
                    } else {
                        fetchRemoteStoreSettings(auth, spreadsheetId)?.let { remoteSettings ->
                            dao.upsertStoreSettings(remoteSettings)
                        }
                    }

                    // 7. Customers (mark offline customer mutations synced)
                    val pendingCustomers = dao.observePendingSyncCustomers().first()
                    if (pendingCustomers.isNotEmpty()) {
                        dao.markAllCustomersSynced()
                        syncedChanges += pendingCustomers.size
                    }

                    syncedChanges
                }
            }
        }
    }

    private suspend fun fetchRemoteUsers(
        auth: String,
        spreadsheetId: String,
        fallbackEmail: String
    ): List<UserEntity> {
        val usersRows = sheetsApi.getValues(auth, spreadsheetId, "$SHEET_USERS!A2:G").values.orEmpty()
        return usersRows.mapNotNull { row ->
            val id = row.getOrNull(0)?.trim().orEmpty()
            val username = row.getOrNull(2)?.trim().orEmpty()
            if (id.isEmpty() && username.isEmpty()) return@mapNotNull null
            UserEntity(
                id = id.ifEmpty { "USR-${username}" },
                nama = row.getOrNull(1).orEmpty().ifEmpty { "Pengguna" },
                username = username,
                password = row.getOrNull(3).orEmpty(),
                role = row.getOrNull(4).orEmpty().ifEmpty { "Kasir" },
                email = row.getOrNull(5).orEmpty().ifEmpty { fallbackEmail },
                fotoUrl = row.getOrNull(6).orEmpty(),
                pendingSync = false
            )
        }
    }

    private suspend fun fetchRemoteProducts(
        auth: String,
        spreadsheetId: String
    ): List<ProductEntity> {
        val prodRows = sheetsApi.getValues(auth, spreadsheetId, "$SHEET_PRODUK!A2:I").values.orEmpty()
        return prodRows.mapNotNull { row ->
            val id = row.getOrNull(0)?.trim().orEmpty()
            val nama = row.getOrNull(2)?.trim().orEmpty()
            if (id.isEmpty() && nama.isEmpty()) return@mapNotNull null
            ProductEntity(
                id = id.ifEmpty { "PRD-${System.currentTimeMillis()}" },
                kodeBarcode = row.getOrNull(1).orEmpty(),
                namaProduk = nama,
                kategori = row.getOrNull(3).orEmpty().ifEmpty { "Umum" },
                hargaBeli = row.getOrNull(4)?.toLongOrNull() ?: 0L,
                hargaJual = row.getOrNull(5)?.toLongOrNull() ?: 0L,
                stok = row.getOrNull(6)?.toIntOrNull() ?: 0,
                satuan = row.getOrNull(7).orEmpty().ifEmpty { "pcs" },
                fotoUrl = row.getOrNull(8).orEmpty(),
                pendingSync = false
            )
        }
    }

    private suspend fun fetchRemoteTransactions(
        auth: String,
        spreadsheetId: String
    ): List<TransactionEntity> {
        val trxRows = sheetsApi.getValues(auth, spreadsheetId, "$SHEET_TRANSAKSI!A2:K").values.orEmpty()
        return trxRows.mapNotNull { row ->
            val id = row.getOrNull(0)?.trim().orEmpty()
            if (id.isEmpty()) return@mapNotNull null
            val detailJson = row.getOrNull(10).orEmpty()
            val domainPreview = TransactionRecord(
                idTransaksi = id,
                tanggal = row.getOrNull(1).orEmpty(),
                waktu = row.getOrNull(2).orEmpty(),
                kasir = row.getOrNull(3).orEmpty(),
                metodePesanan = row.getOrNull(4).orEmpty(),
                metodeBayar = row.getOrNull(5).orEmpty(),
                totalHarga = row.getOrNull(6)?.toLongOrNull() ?: 0L,
                bayar = row.getOrNull(7)?.toLongOrNull() ?: 0L,
                kembalian = row.getOrNull(8)?.toLongOrNull() ?: 0L,
                status = row.getOrNull(9).orEmpty(),
                detailItemJson = detailJson
            )
            val customerName = domainPreview.parseCustomerName().trim()
            val customerPhone = domainPreview.parseCustomerPhone().trim()
            val matchedCustomer = when {
                customerPhone.isNotBlank() -> dao.getCustomerByPhone(customerPhone)
                customerName.isNotBlank() -> dao.getCustomerByName(customerName)
                else -> null
            }
            TransactionEntity(
                idTransaksi = id,
                tanggal = domainPreview.tanggal,
                waktu = domainPreview.waktu,
                kasir = domainPreview.kasir,
                metodePesanan = domainPreview.metodePesanan,
                metodeBayar = domainPreview.metodeBayar,
                totalHarga = domainPreview.totalHarga,
                bayar = domainPreview.bayar,
                kembalian = domainPreview.kembalian,
                status = domainPreview.status,
                detailItemJson = detailJson,
                customerId = matchedCustomer?.id,
                pendingSync = false
            )
        }
    }

    private suspend fun fetchRemoteCashFlows(
        auth: String,
        spreadsheetId: String
    ): List<CashFlowEntity> {
        val kasRows = sheetsApi.getValues(auth, spreadsheetId, "$SHEET_ARUS_KAS!A2:H").values.orEmpty()
        return kasRows.mapNotNull { row ->
            val id = row.getOrNull(0)?.trim().orEmpty()
            if (id.isEmpty()) return@mapNotNull null
            CashFlowEntity(
                idKas = id,
                tanggal = row.getOrNull(1).orEmpty(),
                waktu = row.getOrNull(2).orEmpty(),
                jenisTransaksi = row.getOrNull(3).orEmpty(),
                metode = row.getOrNull(4).orEmpty(),
                nominal = row.getOrNull(5)?.toLongOrNull() ?: 0L,
                keterangan = row.getOrNull(6).orEmpty(),
                inputOleh = row.getOrNull(7).orEmpty(),
                pendingSync = false
            )
        }
    }

    private suspend fun fetchRemoteStoreSettings(
        auth: String,
        spreadsheetId: String
    ): StoreSettingsEntity? {
        val settingsRows = sheetsApi.getValues(auth, spreadsheetId, "$SHEET_PENGATURAN!A2:J2").values.orEmpty()
        val row = settingsRows.firstOrNull() ?: return null
        return StoreSettingsEntity(
            id = 1,
            namaWarung = row.getOrNull(0).orEmpty().ifEmpty { "Warung Kasir KU" },
            alamat = row.getOrNull(1).orEmpty(),
            noTelepon = row.getOrNull(2).orEmpty(),
            catatanStruk = row.getOrNull(3).orEmpty().ifEmpty { "Terima kasih telah berbelanja!" },
            logoUrl = row.getOrNull(4).orEmpty(),
            printerModul = row.getOrNull(5).orEmpty().ifEmpty { "v1" },
            printerTipe = row.getOrNull(6).orEmpty().ifEmpty { "Bluetooth" },
            kertasUkuran = row.getOrNull(7).orEmpty().ifEmpty { "58mm" },
            tampilAlamat = row.getOrNull(8)?.equals("true", ignoreCase = true) ?: true,
            tampilTelp = row.getOrNull(9)?.equals("true", ignoreCase = true) ?: true,
            pendingSync = false
        )
    }

    private suspend fun pullAllFromSheetsInternal(
        auth: String,
        spreadsheetId: String,
        fallbackEmail: String
    ) {
        val parsedUsers = fetchRemoteUsers(auth, spreadsheetId, fallbackEmail)
        dao.clearUsers()
        if (parsedUsers.isNotEmpty()) {
            dao.insertUsers(parsedUsers)
        } else {
            dao.upsertUser(
                UserEntity("USR-OWNER", "Owner", "owner", "owner123", "Owner", fallbackEmail, "", false)
            )
        }

        val parsedProducts = fetchRemoteProducts(auth, spreadsheetId)
        dao.clearProducts()
        if (parsedProducts.isNotEmpty()) dao.insertProducts(parsedProducts)

        val parsedTrx = fetchRemoteTransactions(auth, spreadsheetId)
        dao.clearTransactions()
        parsedTrx.forEach { entity ->
            val items = entity.toDomain().parseItems().map {
                TransactionItemEntity.fromCartItem(entity.idTransaksi, it)
            }
            dao.saveTransactionWithItems(entity, items)
        }

        val parsedKas = fetchRemoteCashFlows(auth, spreadsheetId)
        dao.clearCashFlows()
        if (parsedKas.isNotEmpty()) dao.insertCashFlows(parsedKas)

        fetchRemoteStoreSettings(auth, spreadsheetId)?.let { dao.upsertStoreSettings(it) }
    }

    // --- Image Upload to Google Drive "Gambar_Produk" ---

    suspend fun uploadImageToDrive(uri: Uri, prefix: String = "img"): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val session = sessionPrefs.sessionFlow.first()
                if (!session.isDatabaseConnected || session.spreadsheetId.isBlank()) {
                    throw IllegalStateException("Database belum terhubung.")
                }
                val bytes = compressUriToJpeg(uri)
                val fileName = "${prefix}_${System.currentTimeMillis()}.jpg"

                if (session.isDemoMode ||
                    session.spreadsheetId == DEMO_DB_ID ||
                    !networkMonitor.isCurrentlyOnline() ||
                    session.imageFolderId.isBlank()
                ) {
                    val dir = java.io.File(context.filesDir, "local_images").apply { mkdirs() }
                    val dest = java.io.File(dir, fileName)
                    dest.writeBytes(bytes)
                    return@runCatching Uri.fromFile(dest).toString()
                }

                val metadataJson = JSONObject().apply {
                    put("name", fileName)
                    put("parents", JSONArray(listOf(session.imageFolderId)))
                }.toString()

                val metadataPart = metadataJson.toRequestBody("application/json; charset=utf-8".toMediaType())
                val fileBody = bytes.toRequestBody("image/jpeg".toMediaType())
                val filePart = MultipartBody.Part.createFormData("file", fileName, fileBody)

                withAuthBearer(session.googleAccountEmail) { auth ->
                    val uploaded = driveApi.uploadMultipartFile(auth, metadataPart, filePart)
                    runCatching { driveApi.createPermission(auth, uploaded.id) }
                    "https://drive.google.com/uc?export=view&id=${uploaded.id}"
                }
            }
        }

    private fun compressUriToJpeg(uri: Uri): ByteArray {
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Gagal membaca gambar yang dipilih.")
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
            ?: return rawBytes
        val maxSide = 800
        val scale = minOf(1f, maxSide.toFloat() / maxOf(decoded.width, decoded.height))
        val target = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else decoded
        val out = ByteArrayOutputStream()
        target.compress(Bitmap.CompressFormat.JPEG, 82, out)
        return out.toByteArray()
    }

    // --- CRUD Sync Helpers ---

    suspend fun upsertUser(user: UserAccount): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val isCloud = isCloudSyncEnabled()
            dao.upsertUser(UserEntity.fromDomain(user, pendingSync = isCloud))
            tryPushUsersOfflineSafe()
        }
    }

    suspend fun deleteUser(userId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            dao.deleteUserById(userId)
            sessionPrefs.addPendingDeletedUser(userId)
            tryPushUsersOfflineSafe()
        }
    }

    // --- Customer CRUD (Offline-First Local Room Storage) ---

    suspend fun upsertCustomer(customer: Customer): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val isCloud = isCloudSyncEnabled()
            dao.upsertCustomer(CustomerEntity.fromDomain(customer, pendingSync = isCloud))
            if (!isCloud) dao.markAllCustomersSynced()
        }
    }

    suspend fun deleteCustomer(customerId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            dao.deleteCustomerById(customerId)
        }
    }

    private suspend fun resolveOrUpsertCustomerFromTransaction(
        existingCustomerId: String?,
        customerName: String,
        customerPhone: String,
        totalHarga: Long,
        status: String,
        pendingSync: Boolean
    ): CustomerEntity? {
        val cleanName = customerName.trim()
        val cleanPhone = customerPhone.trim()
        val existing = when {
            !existingCustomerId.isNullOrBlank() -> dao.getCustomerById(existingCustomerId)
            cleanPhone.isNotBlank() -> dao.getCustomerByPhone(cleanPhone)
            cleanName.isNotBlank() -> dao.getCustomerByName(cleanName)
            else -> null
        }

        if (existing == null && cleanName.isBlank() && cleanPhone.isBlank()) {
            return null
        }

        val now = System.currentTimeMillis()
        val isHutang = status.equals("Hutang", ignoreCase = true)
        val updatedEntity = if (existing != null) {
            existing.copy(
                nama = cleanName.ifBlank { existing.nama },
                noTelepon = cleanPhone.ifBlank { existing.noTelepon },
                totalTransaksi = existing.totalTransaksi + 1,
                totalBelanja = existing.totalBelanja + totalHarga,
                totalHutang = if (isHutang) existing.totalHutang + totalHarga else existing.totalHutang,
                updatedAtMs = now,
                pendingSync = pendingSync
            )
        } else {
            CustomerEntity(
                id = Formatters.generateId("CST"),
                nama = cleanName.ifBlank { cleanPhone },
                noTelepon = cleanPhone,
                totalTransaksi = 1,
                totalBelanja = totalHarga,
                totalHutang = if (isHutang) totalHarga else 0L,
                updatedAtMs = now,
                pendingSync = pendingSync
            )
        }
        dao.upsertCustomer(updatedEntity)
        return updatedEntity
    }

    private suspend fun isCloudSyncEnabled(): Boolean {
        val session = sessionPrefs.sessionFlow.first()
        return session.isDatabaseConnected &&
            session.spreadsheetId.isNotBlank() &&
            !session.isDemoMode &&
            session.spreadsheetId != DEMO_DB_ID
    }

    private fun isOfflineOrNetworkError(e: Throwable): Boolean {
        if (!networkMonitor.isCurrentlyOnline()) return true
        return e is IOException || (e is ApiException && e.statusCode == 7)
    }

    private suspend fun tryPushUsersOfflineSafe() {
        if (!isCloudSyncEnabled() || !networkMonitor.isCurrentlyOnline()) return
        try {
            syncBidirectional().getOrThrow()
        } catch (e: Exception) {
            if (!isOfflineOrNetworkError(e)) throw e
        }
    }

    private suspend fun tryPushProductsOfflineSafe() {
        if (!isCloudSyncEnabled() || !networkMonitor.isCurrentlyOnline()) return
        try {
            syncBidirectional().getOrThrow()
        } catch (e: Exception) {
            if (!isOfflineOrNetworkError(e)) throw e
        }
    }

    private suspend fun tryPushTransactionsOfflineSafe() {
        if (!isCloudSyncEnabled() || !networkMonitor.isCurrentlyOnline()) return
        try {
            syncBidirectional().getOrThrow()
        } catch (e: Exception) {
            if (!isOfflineOrNetworkError(e)) throw e
        }
    }

    private suspend fun tryPushCashFlowsOfflineSafe() {
        if (!isCloudSyncEnabled() || !networkMonitor.isCurrentlyOnline()) return
        try {
            syncBidirectional().getOrThrow()
        } catch (e: Exception) {
            if (!isOfflineOrNetworkError(e)) throw e
        }
    }

    private suspend fun tryPushStoreSettingsOfflineSafe() {
        if (!isCloudSyncEnabled() || !networkMonitor.isCurrentlyOnline()) return
        try {
            syncBidirectional().getOrThrow()
        } catch (e: Exception) {
            if (!isOfflineOrNetworkError(e)) throw e
        }
    }

    suspend fun upsertProduct(product: Product): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val isCloud = isCloudSyncEnabled()
            dao.upsertProduct(ProductEntity.fromDomain(product, pendingSync = isCloud))
            tryPushProductsOfflineSafe()
        }
    }

    suspend fun insertProductsBatch(products: List<Product>): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val isCloud = isCloudSyncEnabled()
            dao.insertProducts(products.map { ProductEntity.fromDomain(it, pendingSync = isCloud) })
            tryPushProductsOfflineSafe()
        }
    }

    suspend fun deleteProduct(productId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            dao.deleteProductById(productId)
            sessionPrefs.addPendingDeletedProduct(productId)
            tryPushProductsOfflineSafe()
        }
    }

    suspend fun saveTransaction(
        transaction: TransactionRecord,
        deductStock: Boolean = true
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val isCloud = isCloudSyncEnabled()
            val resolvedCustomer = resolveOrUpsertCustomerFromTransaction(
                existingCustomerId = transaction.customerId,
                customerName = transaction.parseCustomerName(),
                customerPhone = transaction.parseCustomerPhone(),
                totalHarga = transaction.totalHarga,
                status = transaction.status,
                pendingSync = isCloud
            )
            val txWithCustomer = transaction.copy(
                customerId = resolvedCustomer?.id ?: transaction.customerId
            )
            val txEntity = TransactionEntity.fromDomain(txWithCustomer, pendingSync = isCloud)
            val items = txWithCustomer.parseItems()
            val itemEntities = items.map { TransactionItemEntity.fromCartItem(txWithCustomer.idTransaksi, it) }

            dao.saveTransactionWithItems(txEntity, itemEntities)

            if (deductStock && items.isNotEmpty()) {
                val currentProducts = dao.getProductsOnce().associateBy { it.id }
                items.forEach { item ->
                    val existing = currentProducts[item.productId]
                    if (existing != null) {
                        val newStock = (existing.stok - item.qty).coerceAtLeast(0)
                        dao.updateProductStock(
                            productId = existing.id,
                            newStock = newStock,
                            pendingSync = isCloud
                        )
                    }
                }
            }
            tryPushTransactionsOfflineSafe()
        }
    }

    suspend fun updateTransactionsBatch(updated: List<TransactionRecord>): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val isCloud = isCloudSyncEnabled()
                updated.forEach { tx ->
                    val previous = dao.getTransactionById(tx.idTransaksi)
                    val customerId = tx.customerId ?: previous?.customerId
                    val wasDebt = previous?.status.equals("Hutang", ignoreCase = true)
                    val isNowPaid = tx.status.equals("Selesai", ignoreCase = true) ||
                        tx.status.equals("Lunas", ignoreCase = true)
                    if (wasDebt && isNowPaid && !customerId.isNullOrBlank()) {
                        dao.getCustomerById(customerId)?.let { customer ->
                            dao.upsertCustomer(
                                customer.copy(
                                    totalHutang = (customer.totalHutang - tx.totalHarga).coerceAtLeast(0L),
                                    updatedAtMs = System.currentTimeMillis(),
                                    pendingSync = isCloud
                                )
                            )
                        }
                    }
                    val resolvedTx = tx.copy(customerId = customerId)
                    val txEntity = TransactionEntity.fromDomain(resolvedTx, pendingSync = isCloud)
                    val items = resolvedTx.parseItems().map {
                        TransactionItemEntity.fromCartItem(resolvedTx.idTransaksi, it)
                    }
                    dao.saveTransactionWithItems(txEntity, items)
                }
                tryPushTransactionsOfflineSafe()
            }
        }

    suspend fun appendCashFlow(record: CashFlowRecord): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val isCloud = isCloudSyncEnabled()
            dao.upsertCashFlow(CashFlowEntity.fromDomain(record, pendingSync = isCloud))
            tryPushCashFlowsOfflineSafe()
        }
    }

    suspend fun saveStoreSettings(settings: StoreSettings): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val isCloud = isCloudSyncEnabled()
            dao.upsertStoreSettings(StoreSettingsEntity.fromDomain(settings, pendingSync = isCloud))
            sessionPrefs.savePrinterDevice(settings.printerAddress, settings.printerName)
            sessionPrefs.saveShowLogo(settings.tampilLogo)
            sessionPrefs.saveWhatsAppConfig(settings.waStoreNumber, settings.waPreferBusiness)
            tryPushStoreSettingsOfflineSafe()
        }
    }

    suspend fun resetSaldo(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            dao.clearTransactions()
            dao.clearCashFlows()
            val session = sessionPrefs.sessionFlow.first()
            if (session.isDatabaseConnected &&
                session.spreadsheetId.isNotBlank() &&
                !session.isDemoMode &&
                session.spreadsheetId != DEMO_DB_ID
            ) {
                sessionPrefs.setPendingResetSaldo(true)
                if (networkMonitor.isCurrentlyOnline()) {
                    try {
                        syncBidirectional().getOrThrow()
                    } catch (e: Exception) {
                        if (!isOfflineOrNetworkError(e)) throw e
                    }
                }
            }
        }
    }

    suspend fun resolveStartupDestination(): StartupDestination = withContext(Dispatchers.IO) {
        val session = sessionPrefs.sessionFlow.first()
        if (!session.isDatabaseConnected || session.spreadsheetId.isBlank()) {
            return@withContext StartupDestination.SETUP
        }
        val userId = session.loggedInUserId
        if (userId.isBlank()) {
            return@withContext StartupDestination.LOGIN
        }
        var users = dao.getUsersOnce()
        if (users.isEmpty() && (session.isDemoMode || session.spreadsheetId == DEMO_DB_ID)) {
            seedDemoDataInternal()
            users = dao.getUsersOnce()
        }
        val matched = users.firstOrNull { it.id == userId }
        if (matched != null) {
            if (matched.role != session.loggedInUserRole) {
                sessionPrefs.setLoggedInUserId(matched.id, matched.role)
            }
            return@withContext if (matched.role.equals("Owner", ignoreCase = true)) {
                StartupDestination.OWNER_MAIN
            } else {
                StartupDestination.KASIR_MAIN
            }
        }
        if (users.isEmpty() && session.loggedInUserRole.isNotBlank()) {
            return@withContext if (session.loggedInUserRole.equals("Owner", ignoreCase = true)) {
                StartupDestination.OWNER_MAIN
            } else {
                StartupDestination.KASIR_MAIN
            }
        }
        sessionPrefs.clearUserSession()
        StartupDestination.LOGIN
    }

    suspend fun startDemoDatabase(autoLoginRole: String? = null): Result<StartupDestination> =
        withContext(Dispatchers.IO) {
            runCatching {
                val currentSession = sessionPrefs.sessionFlow.first()
                val alreadyInDemo = currentSession.isDemoMode &&
                    currentSession.isDatabaseConnected &&
                    currentSession.spreadsheetId == DEMO_DB_ID

                if (!alreadyInDemo) {
                    resetDemoInternal()
                    sessionPrefs.saveDatabaseConnection(
                        email = "demo@kasirku.local",
                        rootFolderId = "DEMO_ROOT",
                        imageFolderId = "",
                        spreadsheetId = DEMO_DB_ID,
                        isDemoMode = true
                    )
                }

                when {
                    autoLoginRole.equals("Owner", ignoreCase = true) -> {
                        sessionPrefs.setLoggedInUserId(DEMO_OWNER_ID, "Owner")
                        StartupDestination.OWNER_MAIN
                    }
                    autoLoginRole.equals("Kasir", ignoreCase = true) -> {
                        sessionPrefs.setLoggedInUserId(DEMO_KASIR_ID, "Kasir")
                        StartupDestination.KASIR_MAIN
                    }
                    else -> {
                        sessionPrefs.clearUserSession()
                        StartupDestination.LOGIN
                    }
                }
            }
        }

    suspend fun resetDemoData(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val currentSession = sessionPrefs.sessionFlow.first()
            resetDemoInternal()
            sessionPrefs.saveDatabaseConnection(
                email = "demo@kasirku.local",
                rootFolderId = "DEMO_ROOT",
                imageFolderId = "",
                spreadsheetId = DEMO_DB_ID,
                isDemoMode = true
            )
            if (currentSession.loggedInUserId.isNotBlank()) {
                val keepAsOwner = currentSession.loggedInUserRole.equals("Owner", ignoreCase = true) ||
                    currentSession.loggedInUserId == DEMO_OWNER_ID
                if (keepAsOwner) {
                    sessionPrefs.setLoggedInUserId(DEMO_OWNER_ID, "Owner")
                } else {
                    sessionPrefs.setLoggedInUserId(DEMO_KASIR_ID, "Kasir")
                }
            } else {
                sessionPrefs.clearUserSession()
            }
        }
    }

    suspend fun exitDemoMode(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            clearAllLocalTables()
            sessionPrefs.disconnectDatabase()
        }
    }

    suspend fun disconnectDatabase(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            clearAllLocalTables()
            sessionPrefs.disconnectDatabase()
        }
    }

    private suspend fun resetDemoInternal() {
        clearAllLocalTables()
        sessionPrefs.clearPendingDeletedProducts()
        sessionPrefs.clearPendingDeletedUsers()
        sessionPrefs.setPendingResetSaldo(false)
        seedDemoDataInternal()
    }

    private suspend fun clearAllLocalTables() {
        dao.clearTransactions()
        dao.clearCashFlows()
        dao.clearProducts()
        dao.clearCustomers()
        dao.clearUsers()
    }

    private suspend fun seedDemoDataInternal() {
        dao.insertUsers(
            listOf(
                UserEntity(
                    id = DEMO_OWNER_ID,
                    nama = "Owner Demo",
                    username = "owner",
                    password = "owner123",
                    role = "Owner",
                    email = "demo@kasirku.local",
                    fotoUrl = "",
                    pendingSync = false
                ),
                UserEntity(
                    id = DEMO_KASIR_ID,
                    nama = "Kasir Demo",
                    username = "kasir",
                    password = "kasir123",
                    role = "Kasir",
                    email = "demo@kasirku.local",
                    fotoUrl = "",
                    pendingSync = false
                )
            )
        )
        dao.upsertStoreSettings(
            StoreSettingsEntity(
                id = 1,
                namaWarung = "Toko Demo Kasir KU",
                alamat = "Jl. Contoh Demo No. 1",
                noTelepon = "081234567890",
                catatanStruk = "Struk Mode Demo - Terima kasih!",
                logoUrl = "",
                printerModul = "v1",
                printerTipe = "Bluetooth",
                kertasUkuran = "58mm",
                tampilAlamat = true,
                tampilTelp = true,
                pendingSync = false
            )
        )
    }

    private suspend fun pushUserEntitiesToSheet(
        auth: String,
        spreadsheetId: String,
        users: List<UserEntity>
    ) {
        val rows = users.map { u ->
            listOf(u.id, u.nama, u.username, u.password, u.role, u.email, u.fotoUrl)
        }
        replaceSheetRowsWithAuth(auth, spreadsheetId, SHEET_USERS, "A:G", HEADER_USERS, rows)
    }

    private suspend fun pushProductEntitiesToSheet(
        auth: String,
        spreadsheetId: String,
        products: List<ProductEntity>
    ) {
        val rows = products.map { p ->
            listOf(
                p.id, p.kodeBarcode, p.namaProduk, p.kategori,
                p.hargaBeli.toString(), p.hargaJual.toString(),
                p.stok.toString(), p.satuan, p.fotoUrl
            )
        }
        replaceSheetRowsWithAuth(auth, spreadsheetId, SHEET_PRODUK, "A:I", HEADER_PRODUK, rows)
    }

    private suspend fun pushTransactionEntitiesToSheet(
        auth: String,
        spreadsheetId: String,
        transactions: List<TransactionEntity>
    ) {
        val rows = transactions.map { t ->
            listOf(
                t.idTransaksi, t.tanggal, t.waktu, t.kasir, t.metodePesanan,
                t.metodeBayar, t.totalHarga.toString(), t.bayar.toString(),
                t.kembalian.toString(), t.status, t.detailItemJson
            )
        }
        replaceSheetRowsWithAuth(auth, spreadsheetId, SHEET_TRANSAKSI, "A:K", HEADER_TRANSAKSI, rows)
    }

    private suspend fun pushCashFlowEntitiesToSheet(
        auth: String,
        spreadsheetId: String,
        cashFlows: List<CashFlowEntity>
    ) {
        val rows = cashFlows.map { c ->
            listOf(
                c.idKas, c.tanggal, c.waktu, c.jenisTransaksi,
                c.metode, c.nominal.toString(), c.keterangan, c.inputOleh
            )
        }
        replaceSheetRowsWithAuth(auth, spreadsheetId, SHEET_ARUS_KAS, "A:H", HEADER_ARUS_KAS, rows)
    }

    private suspend fun pushStoreSettingsEntityToSheet(
        auth: String,
        spreadsheetId: String,
        settings: StoreSettingsEntity
    ) {
        sheetsApi.updateValues(
            auth,
            spreadsheetId,
            "$SHEET_PENGATURAN!A1:J2",
            body = ValueRangeBody(
                values = listOf(
                    HEADER_PENGATURAN,
                    listOf(
                        settings.namaWarung,
                        settings.alamat,
                        settings.noTelepon,
                        settings.catatanStruk,
                        settings.logoUrl,
                        settings.printerModul,
                        settings.printerTipe,
                        settings.kertasUkuran,
                        settings.tampilAlamat.toString(),
                        settings.tampilTelp.toString()
                    )
                )
            )
        )
    }

    private suspend fun replaceSheetRowsWithAuth(
        auth: String,
        spreadsheetId: String,
        sheetName: String,
        colRange: String,
        headers: List<String>,
        rows: List<List<Any>>
    ) {
        sheetsApi.clearValues(auth, spreadsheetId, "$sheetName!$colRange")
        val allRows = listOf(headers) + rows
        sheetsApi.updateValues(
            auth,
            spreadsheetId,
            "$sheetName!A1",
            body = ValueRangeBody(values = allRows)
        )
    }
}
