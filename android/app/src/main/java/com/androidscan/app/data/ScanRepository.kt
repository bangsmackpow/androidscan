package com.androidscan.app.data

import android.content.Context
import com.androidscan.app.AndroidScanApp
import com.androidscan.app.BuildConfig
import kotlinx.coroutines.flow.Flow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File
import java.util.concurrent.TimeUnit

class ScanRepository(
    private val dao: ScanDao,
    private val api: ApiService,
    private val http: OkHttpClient,
) {
    fun observeScans(): Flow<List<ScanEntity>> = dao.observeAll()

    suspend fun getScan(localId: String): ScanEntity? = dao.getById(localId)

    suspend fun upsert(scan: ScanEntity) = dao.upsert(scan)

    suspend fun createRemote(title: String, preset: String): ScanDto =
        api.createScan(CreateScanRequest(title = title, preset = preset))

    suspend fun requestUploads(serverId: String, files: List<String>): UploadResponse =
        api.requestUploads(serverId, UploadRequest(files = files))

    suspend fun uploadFile(putUrl: String, file: File) {
        val request = Request.Builder()
            .url(putUrl)
            .put(file.asRequestBody("image/jpeg".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException(
                    "Upload failed for ${file.name}: HTTP ${response.code}",
                )
            }
        }
    }

    suspend fun submit(serverId: String): ScanDto = api.submitScan(serverId)

    suspend fun refresh(scan: ScanEntity): ScanEntity {
        val serverId = scan.serverId ?: return scan
        val dto = api.getScan(serverId)
        val updated = scan.copy(
            title = dto.title,
            status = dto.status,
            progress = dto.progress,
            error = dto.error,
            artifactUrl = dto.artifactUrl,
        )
        dao.upsert(updated)
        return updated
    }

    suspend fun refreshActive() {
        for (scan in dao.getActive()) {
            val waitingForUpload =
                scan.serverId == null ||
                    scan.status == "pending_upload" ||
                    scan.status == "uploading"
            if (!waitingForUpload) {
                runCatching { refresh(scan) }
            }
        }
    }

    companion object {
        fun create(context: Context): ScanRepository {
            val baseUrl = if (BuildConfig.API_BASE_URL.endsWith("/")) {
                BuildConfig.API_BASE_URL
            } else {
                BuildConfig.API_BASE_URL + "/"
            }
            val http = OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.MINUTES)
                .readTimeout(60, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val builder = chain.request().newBuilder()
                    if (BuildConfig.API_TOKEN.isNotBlank()) {
                        builder.header("Authorization", "Bearer ${BuildConfig.API_TOKEN}")
                    }
                    chain.proceed(builder.build())
                }
                .build()
            val api = Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(http)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(ApiService::class.java)
            val app = context.applicationContext as AndroidScanApp
            return ScanRepository(
                dao = app.database.scanDao(),
                api = api,
                http = http,
            )
        }
    }
}
