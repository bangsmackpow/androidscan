package com.androidscan.app.data

import com.google.gson.annotations.SerializedName

data class CreateScanRequest(
    val title: String,
    val preset: String,
)

data class UploadRequest(
    val files: List<String>,
)

data class UploadTarget(
    val name: String,
    val key: String,
    @SerializedName("put_url") val putUrl: String,
)

data class UploadResponse(
    @SerializedName("scan_id") val scanId: String,
    val uploads: List<UploadTarget>,
)

data class ScanDto(
    val id: String,
    val title: String,
    val preset: String = "standard",
    val status: String,
    val progress: Int = 0,
    val error: String? = null,
    @SerializedName("artifact_url") val artifactUrl: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    @SerializedName("updated_at") val updatedAt: String? = null,
)
