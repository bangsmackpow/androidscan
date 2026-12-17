package com.androidscan.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.androidscan.app.AndroidScanApp
import com.androidscan.app.data.ScanEntity
import com.androidscan.app.work.UploadScanWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@Composable
fun CaptureScreen(
    preset: String,
    onBack: () -> Unit,
    onQueued: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val maxImages = if (preset == "draft") 30 else 50
    val sessionId = remember { UUID.randomUUID().toString() }
    val captureDir = remember {
        File(context.filesDir, "captures/$sessionId").apply { mkdirs() }
    }
    val previewView = remember { PreviewView(context) }

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    val title = remember {
        mutableStateOf(
            "Scan " + SimpleDateFormat("MMM d HH:mm", Locale.getDefault()).format(Date()),
        )
    }
    val paths = remember { mutableStateListOf<String>() }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var queueing by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { cameraProvider?.unbindAll() }
    }

    LaunchedEffect(hasPermission) {
        if (!hasPermission) return@LaunchedEffect
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                try {
                    val provider = future.get()
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    val capture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .build()
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        capture,
                    )
                    cameraProvider = provider
                    imageCapture = capture
                } catch (e: Exception) {
                    statusMessage = "Camera error: ${e.message}"
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    val takePhoto: () -> Unit = {
        val capture = imageCapture
        when {
            capture == null -> statusMessage = "Camera is not ready yet"
            paths.size >= maxImages -> statusMessage = "Preset limit reached ($maxImages photos)"
            else -> {
                val index = paths.size
                val file = File(
                    captureDir,
                    "img_${index.toString().padStart(3, '0')}.jpg",
                )
                val options = ImageCapture.OutputFileOptions.Builder(file).build()
                capture.takePicture(
                    options,
                    ContextCompat.getMainExecutor(context),
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(
                            outputFileResults: ImageCapture.OutputFileResults,
                        ) {
                            paths.add(file.absolutePath)
                            statusMessage = null
                        }

                        override fun onError(exception: ImageCaptureException) {
                            statusMessage = "Capture failed: ${exception.message}"
                        }
                    },
                )
            }
        }
    }

    val finish: () -> Unit = {
        if (paths.size < 3) {
            statusMessage = "Take at least 3 photos (30–50 recommended)"
        } else if (!queueing) {
            queueing = true
            scope.launch {
                try {
                    val scanTitle = title.value.trim().ifBlank { "Untitled scan" }
                    val jobsDir = File(context.filesDir, "jobs").apply { mkdirs() }
                    val manifest = JSONObject().apply {
                        put("title", scanTitle)
                        put("preset", preset)
                        put("paths", JSONArray(paths.toList()))
                    }
                    val manifestFile = File(jobsDir, "$sessionId.json")
                    withContext(Dispatchers.IO) {
                        manifestFile.writeText(manifest.toString())
                    }
                    val app = context.applicationContext as AndroidScanApp
                    app.database.scanDao().upsert(
                        ScanEntity(
                            localId = sessionId,
                            serverId = null,
                            title = scanTitle,
                            preset = preset,
                            status = "pending_upload",
                            progress = 0,
                        ),
                    )
                    val request = OneTimeWorkRequestBuilder<UploadScanWorker>()
                        .setInputData(
                            Data.Builder()
                                .putString(UploadScanWorker.KEY_LOCAL_ID, sessionId)
                                .build(),
                        )
                        .setConstraints(
                            Constraints.Builder()
                                .setRequiredNetworkType(NetworkType.CONNECTED)
                                .build(),
                        )
                        .build()
                    WorkManager.getInstance(context).enqueue(request)
                    onQueued(sessionId)
                } catch (e: Exception) {
                    queueing = false
                    statusMessage = "Could not queue upload: ${e.message}"
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onBack) { Text("Back") }
            Spacer(Modifier.width(12.dp))
            Text(
                if (preset == "draft") "Quick draft" else "New scan",
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = title.value,
            onValueChange = { title.value = it },
            label = { Text("Title") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black),
        ) {
            if (hasPermission) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Text(
                "${paths.size}/$maxImages photos",
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
            )
        }

        statusMessage?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = takePhoto,
                enabled = hasPermission && imageCapture != null && paths.size < maxImages,
                modifier = Modifier.weight(1f),
            ) {
                Text("Capture")
            }
            OutlinedButton(
                onClick = finish,
                enabled = paths.size >= 3 && !queueing,
                modifier = Modifier.weight(1f),
            ) {
                Text(if (queueing) "Queueing…" else "Reconstruct")
            }
        }
        Text(
            "Walk around the object keeping ~70% overlap between photos.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
