package com.androidscan.app.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.androidscan.app.AndroidScanApp
import com.androidscan.app.data.ScanEntity
import com.androidscan.app.data.ScanRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

class UploadScanWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val localId = inputData.getString(KEY_LOCAL_ID) ?: return Result.failure()
        val manifestFile = File(applicationContext.filesDir, "jobs/$localId.json")
        if (!manifestFile.exists()) return Result.failure()

        val manifest = JSONObject(manifestFile.readText())
        val title = manifest.optString("title", "Untitled scan")
        val preset = manifest.optString("preset", "standard")
        val pathsJson = manifest.getJSONArray("paths")
        val paths = (0 until pathsJson.length()).map { pathsJson.getString(it) }

        val app = applicationContext as AndroidScanApp
        val dao = app.database.scanDao()
        val repository = ScanRepository.create(applicationContext)
        val existing = dao.getById(localId)
        val base = existing ?: ScanEntity(
            localId = localId,
            serverId = null,
            title = title,
            preset = preset,
            status = "pending_upload",
        )

        return try {
            dao.upsert(base.copy(status = "uploading", progress = 5, error = null))
            val serverId = base.serverId ?: repository.createRemote(title, preset).id
            dao.upsert(
                base.copy(
                    serverId = serverId,
                    status = "uploading",
                    progress = 10,
                    error = null,
                ),
            )

            val uploads = repository.requestUploads(serverId, paths.map { File(it).name }).uploads
            withContext(Dispatchers.IO) {
                uploads.forEachIndexed { index, target ->
                    val file = File(paths[index])
                    if (!file.exists()) {
                        throw IllegalStateException("Missing captured image ${file.name}")
                    }
                    repository.uploadFile(target.putUrl, file)
                }
            }

            repository.submit(serverId)
            dao.upsert(
                base.copy(
                    serverId = serverId,
                    status = "queued",
                    progress = 15,
                    error = null,
                ),
            )
            manifestFile.delete()
            Result.success()
        } catch (e: Exception) {
            dao.upsert(
                base.copy(
                    status = "failed",
                    error = e.message ?: "Upload failed",
                ),
            )
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_LOCAL_ID = "localId"
    }
}
