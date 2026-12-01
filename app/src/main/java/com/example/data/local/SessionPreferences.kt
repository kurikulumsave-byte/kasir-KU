package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.SessionState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.kasirDataStore: DataStore<Preferences> by preferencesDataStore(name = "kasir_ku_prefs")

class SessionPreferences(private val context: Context) {

    private object Keys {
        val IS_CONNECTED = booleanPreferencesKey("is_database_connected")
        val GOOGLE_EMAIL = stringPreferencesKey("google_account_email")
        val ROOT_FOLDER_ID = stringPreferencesKey("root_folder_id")
        val IMAGE_FOLDER_ID = stringPreferencesKey("image_folder_id")
        val SPREADSHEET_ID = stringPreferencesKey("spreadsheet_id")
        val LOGGED_IN_USER_ID = stringPreferencesKey("logged_in_user_id")
        val LOGGED_IN_USER_ROLE = stringPreferencesKey("logged_in_user_role")
        val IS_DEMO_MODE = booleanPreferencesKey("is_demo_mode")
        val PRINTER_ADDRESS = stringPreferencesKey("printer_address")
        val PRINTER_NAME = stringPreferencesKey("printer_name")
        val TAMPIL_LOGO = booleanPreferencesKey("tampil_logo")
        val WA_STORE_NUMBER = stringPreferencesKey("wa_store_number")
        val WA_PREFER_BUSINESS = booleanPreferencesKey("wa_prefer_business")
        val PENDING_DELETED_PRODUCTS = stringSetPreferencesKey("pending_deleted_products")
        val PENDING_DELETED_USERS = stringSetPreferencesKey("pending_deleted_users")
        val PENDING_RESET_SALDO = booleanPreferencesKey("pending_reset_saldo")
    }

    val sessionFlow: Flow<SessionState> = context.kasirDataStore.data.map { prefs ->
        val rawSpreadsheetId = prefs[Keys.SPREADSHEET_ID] ?: ""
        val validSpreadsheet = rawSpreadsheetId.isNotBlank() && rawSpreadsheetId != "LOCAL_OFFLINE_DB"
        val isDemo = validSpreadsheet && ((prefs[Keys.IS_DEMO_MODE] ?: false) || rawSpreadsheetId == "DEMO_MODE_DB")
        SessionState(
            isDatabaseConnected = (prefs[Keys.IS_CONNECTED] ?: false) && validSpreadsheet,
            googleAccountEmail = if (validSpreadsheet) (prefs[Keys.GOOGLE_EMAIL] ?: "") else "",
            rootFolderId = if (validSpreadsheet) (prefs[Keys.ROOT_FOLDER_ID] ?: "") else "",
            imageFolderId = if (validSpreadsheet) (prefs[Keys.IMAGE_FOLDER_ID] ?: "") else "",
            spreadsheetId = if (validSpreadsheet) rawSpreadsheetId else "",
            loggedInUserId = if (validSpreadsheet) (prefs[Keys.LOGGED_IN_USER_ID] ?: "") else "",
            loggedInUserRole = if (validSpreadsheet) (prefs[Keys.LOGGED_IN_USER_ROLE] ?: "") else "",
            isDemoMode = isDemo
        )
    }

    val printerConfigFlow: Flow<Triple<String, String, Boolean>> = context.kasirDataStore.data.map { prefs ->
        Triple(
            prefs[Keys.PRINTER_ADDRESS] ?: "",
            prefs[Keys.PRINTER_NAME] ?: "",
            prefs[Keys.TAMPIL_LOGO] ?: true
        )
    }

    val waConfigFlow: Flow<Pair<String, Boolean>> = context.kasirDataStore.data.map { prefs ->
        Pair(
            prefs[Keys.WA_STORE_NUMBER] ?: "",
            prefs[Keys.WA_PREFER_BUSINESS] ?: false
        )
    }

    suspend fun saveDatabaseConnection(
        email: String,
        rootFolderId: String,
        imageFolderId: String,
        spreadsheetId: String,
        isDemoMode: Boolean = false
    ) {
        context.kasirDataStore.edit { prefs ->
            prefs[Keys.IS_CONNECTED] = spreadsheetId.isNotBlank()
            prefs[Keys.GOOGLE_EMAIL] = email
            prefs[Keys.ROOT_FOLDER_ID] = rootFolderId
            prefs[Keys.IMAGE_FOLDER_ID] = imageFolderId
            prefs[Keys.SPREADSHEET_ID] = spreadsheetId
            prefs[Keys.IS_DEMO_MODE] = isDemoMode
        }
    }

    suspend fun setLoggedInUserId(userId: String, userRole: String = "") {
        context.kasirDataStore.edit { prefs ->
            prefs[Keys.LOGGED_IN_USER_ID] = userId
            prefs[Keys.LOGGED_IN_USER_ROLE] = userRole
        }
    }

    suspend fun clearUserSession() {
        context.kasirDataStore.edit { prefs ->
            prefs[Keys.LOGGED_IN_USER_ID] = ""
            prefs[Keys.LOGGED_IN_USER_ROLE] = ""
        }
    }

    suspend fun disconnectDatabase() {
        context.kasirDataStore.edit { prefs ->
            prefs[Keys.IS_CONNECTED] = false
            prefs[Keys.GOOGLE_EMAIL] = ""
            prefs[Keys.ROOT_FOLDER_ID] = ""
            prefs[Keys.IMAGE_FOLDER_ID] = ""
            prefs[Keys.SPREADSHEET_ID] = ""
            prefs[Keys.LOGGED_IN_USER_ID] = ""
            prefs[Keys.LOGGED_IN_USER_ROLE] = ""
            prefs[Keys.IS_DEMO_MODE] = false
            prefs.remove(Keys.PENDING_DELETED_PRODUCTS)
            prefs.remove(Keys.PENDING_DELETED_USERS)
            prefs.remove(Keys.PENDING_RESET_SALDO)
        }
    }

    suspend fun savePrinterDevice(address: String, name: String) {
        context.kasirDataStore.edit { prefs ->
            prefs[Keys.PRINTER_ADDRESS] = address
            prefs[Keys.PRINTER_NAME] = name
        }
    }

    suspend fun saveShowLogo(showLogo: Boolean) {
        context.kasirDataStore.edit { prefs ->
            prefs[Keys.TAMPIL_LOGO] = showLogo
        }
    }

    suspend fun saveWhatsAppConfig(storeNumber: String, preferBusiness: Boolean) {
        context.kasirDataStore.edit { prefs ->
            prefs[Keys.WA_STORE_NUMBER] = storeNumber.trim()
            prefs[Keys.WA_PREFER_BUSINESS] = preferBusiness
        }
    }

    suspend fun addPendingDeletedProduct(productId: String) {
        context.kasirDataStore.edit { prefs ->
            val current = prefs[Keys.PENDING_DELETED_PRODUCTS].orEmpty().toMutableSet()
            current.add(productId)
            prefs[Keys.PENDING_DELETED_PRODUCTS] = current
        }
    }

    suspend fun getPendingDeletedProducts(): Set<String> =
        context.kasirDataStore.data.first()[Keys.PENDING_DELETED_PRODUCTS].orEmpty()

    suspend fun clearPendingDeletedProducts() {
        context.kasirDataStore.edit { prefs -> prefs.remove(Keys.PENDING_DELETED_PRODUCTS) }
    }

    suspend fun addPendingDeletedUser(userId: String) {
        context.kasirDataStore.edit { prefs ->
            val current = prefs[Keys.PENDING_DELETED_USERS].orEmpty().toMutableSet()
            current.add(userId)
            prefs[Keys.PENDING_DELETED_USERS] = current
        }
    }

    suspend fun getPendingDeletedUsers(): Set<String> =
        context.kasirDataStore.data.first()[Keys.PENDING_DELETED_USERS].orEmpty()

    suspend fun clearPendingDeletedUsers() {
        context.kasirDataStore.edit { prefs -> prefs.remove(Keys.PENDING_DELETED_USERS) }
    }

    suspend fun setPendingResetSaldo(pending: Boolean) {
        context.kasirDataStore.edit { prefs ->
            prefs[Keys.PENDING_RESET_SALDO] = pending
        }
    }

    suspend fun isPendingResetSaldo(): Boolean =
        context.kasirDataStore.data.first()[Keys.PENDING_RESET_SALDO] ?: false
}
