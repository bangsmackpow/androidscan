package com.androidscan.app.data

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path

interface ApiService {
    @GET("api/scans")
    suspend fun listScans(): List<ScanDto>

    @POST("api/scans")
    suspend fun createScan(@Body request: CreateScanRequest): ScanDto

    @POST("api/scans/{id}/uploads")
    suspend fun requestUploads(
        @Path("id") id: String,
        @Body request: UploadRequest,
    ): UploadResponse

    @POST("api/scans/{id}/submit")
    suspend fun submitScan(@Path("id") id: String): ScanDto

    @GET("api/scans/{id}")
    suspend fun getScan(@Path("id") id: String): ScanDto
}
