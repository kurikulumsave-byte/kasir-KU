package com.example.data.remote

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.util.concurrent.TimeUnit

// --- Drive API v3 Models ---

@JsonClass(generateAdapter = true)
data class DriveFileListResponse(
    val files: List<DriveFileItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class DriveFileItem(
    val id: String = "",
    val name: String = "",
    val mimeType: String = "",
    val parents: List<String>? = null
)

@JsonClass(generateAdapter = true)
data class CreateDriveFileRequest(
    val name: String,
    val mimeType: String,
    val parents: List<String>? = null
)

@JsonClass(generateAdapter = true)
data class DrivePermissionRequest(
    val role: String = "reader",
    val type: String = "anyone"
)

// --- Sheets API v4 Models ---

@JsonClass(generateAdapter = true)
data class SpreadsheetInfoResponse(
    val spreadsheetId: String = "",
    val sheets: List<SheetMeta> = emptyList()
)

@JsonClass(generateAdapter = true)
data class SheetMeta(
    val properties: SheetProperties = SheetProperties()
)

@JsonClass(generateAdapter = true)
data class SheetProperties(
    val sheetId: Int = 0,
    val title: String = ""
)

@JsonClass(generateAdapter = true)
data class ValueRangeBody(
    val range: String? = null,
    val majorDimension: String = "ROWS",
    val values: List<List<Any>> = emptyList()
)

@JsonClass(generateAdapter = true)
data class ValueRangeReadResponse(
    val range: String? = null,
    val values: List<List<String>>? = null
)

@JsonClass(generateAdapter = true)
data class BatchUpdateSpreadsheetRequest(
    val requests: List<Map<String, Any>>
)

@JsonClass(generateAdapter = true)
data class ClearValuesRequest(
    val dummy: String? = null
)

interface GoogleDriveApi {

    @GET("drive/v3/files")
    suspend fun listFiles(
        @Header("Authorization") authHeader: String,
        @Query("q") query: String,
        @Query("fields") fields: String = "files(id,name,mimeType,parents)",
        @Query("spaces") spaces: String = "drive",
        @Query("pageSize") pageSize: Int = 20
    ): DriveFileListResponse

    @POST("drive/v3/files")
    suspend fun createFile(
        @Header("Authorization") authHeader: String,
        @Body request: CreateDriveFileRequest,
        @Query("fields") fields: String = "id,name,mimeType"
    ): DriveFileItem

    @Multipart
    @POST("upload/drive/v3/files?uploadType=multipart&fields=id,name,webViewLink")
    suspend fun uploadMultipartFile(
        @Header("Authorization") authHeader: String,
        @Part("metadata") metadata: RequestBody,
        @Part file: MultipartBody.Part
    ): DriveFileItem

    @POST("drive/v3/files/{fileId}/permissions")
    suspend fun createPermission(
        @Header("Authorization") authHeader: String,
        @Path("fileId") fileId: String,
        @Body permission: DrivePermissionRequest = DrivePermissionRequest()
    )
}

interface GoogleSheetsApi {

    @GET("v4/spreadsheets/{spreadsheetId}")
    suspend fun getSpreadsheet(
        @Header("Authorization") authHeader: String,
        @Path("spreadsheetId") spreadsheetId: String,
        @Query("fields") fields: String = "spreadsheetId,sheets.properties(sheetId,title)"
    ): SpreadsheetInfoResponse

    @POST("v4/spreadsheets/{spreadsheetId}:batchUpdate")
    suspend fun batchUpdate(
        @Header("Authorization") authHeader: String,
        @Path("spreadsheetId") spreadsheetId: String,
        @Body body: BatchUpdateSpreadsheetRequest
    )

    @GET("v4/spreadsheets/{spreadsheetId}/values/{range}")
    suspend fun getValues(
        @Header("Authorization") authHeader: String,
        @Path("spreadsheetId") spreadsheetId: String,
        @Path("range", encoded = true) range: String
    ): ValueRangeReadResponse

    @PUT("v4/spreadsheets/{spreadsheetId}/values/{range}")
    suspend fun updateValues(
        @Header("Authorization") authHeader: String,
        @Path("spreadsheetId") spreadsheetId: String,
        @Path("range", encoded = true) range: String,
        @Query("valueInputOption") valueInputOption: String = "USER_ENTERED",
        @Body body: ValueRangeBody
    )

    @POST("v4/spreadsheets/{spreadsheetId}/values/{range}:append")
    suspend fun appendValues(
        @Header("Authorization") authHeader: String,
        @Path("spreadsheetId") spreadsheetId: String,
        @Path("range", encoded = true) range: String,
        @Query("valueInputOption") valueInputOption: String = "USER_ENTERED",
        @Query("insertDataOption") insertDataOption: String = "INSERT_ROWS",
        @Body body: ValueRangeBody
    )

    @POST("v4/spreadsheets/{spreadsheetId}/values/{range}:clear")
    suspend fun clearValues(
        @Header("Authorization") authHeader: String,
        @Path("spreadsheetId") spreadsheetId: String,
        @Path("range", encoded = true) range: String,
        @Body body: Map<String, Any> = emptyMap()
    )
}

object GoogleApiFactory {
    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .addInterceptor(
            HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
            }
        )
        .build()

    val driveApi: GoogleDriveApi = Retrofit.Builder()
        .baseUrl("https://www.googleapis.com/")
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(GoogleDriveApi::class.java)

    val sheetsApi: GoogleSheetsApi = Retrofit.Builder()
        .baseUrl("https://sheets.googleapis.com/")
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(GoogleSheetsApi::class.java)
}
