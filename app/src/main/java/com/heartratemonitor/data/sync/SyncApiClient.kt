package com.heartratemonitor.data.sync

import com.google.gson.Gson
import com.heartratemonitor.data.pref.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * HTTP client for syncing data to Cloudflare Workers
 */
@Singleton
class SyncApiClient @Inject constructor(
    private val preferencesManager: PreferencesManager
) {

    private val gson = Gson()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun syncData(request: SyncRequest): SyncResponse = withContext(Dispatchers.IO) {
        val auth = authOrError() ?: return@withContext SyncResponse(
            success = false,
            message = "请先在设置中配置同步 Token"
        )

        var syncedHR = 0
        var syncedTS = 0
        var syncedAlarm = 0

        val heartRateChunks = request.heartRates.chunked(BATCH_SIZE).ifEmpty { listOf(emptyList()) }
        val timerChunks = request.timerSessions.chunked(BATCH_SIZE).ifEmpty { listOf(emptyList()) }
        val alarmChunks = request.alarmRecords.chunked(BATCH_SIZE).ifEmpty { listOf(emptyList()) }
        val rounds = maxOf(heartRateChunks.size, timerChunks.size, alarmChunks.size)

        for (index in 0 until rounds) {
            val chunk = SyncRequest(
                heartRates = heartRateChunks.getOrElse(index) { emptyList() },
                timerSessions = timerChunks.getOrElse(index) { emptyList() },
                alarmRecords = alarmChunks.getOrElse(index) { emptyList() }
            )
            if (chunk.heartRates.isEmpty() && chunk.timerSessions.isEmpty() && chunk.alarmRecords.isEmpty()) {
                continue
            }
            val response = postSync(chunk, auth)
            if (!response.success) {
                return@withContext response
            }
            syncedHR += response.syncedHeartRates
            syncedTS += response.syncedTimerSessions
            syncedAlarm += response.syncedAlarmRecords
        }

        SyncResponse(
            success = true,
            syncedHeartRates = syncedHR,
            syncedTimerSessions = syncedTS,
            syncedAlarmRecords = syncedAlarm
        )
    }

    suspend fun fetchData(): FetchResponse = withContext(Dispatchers.IO) {
        val auth = authOrError() ?: return@withContext FetchResponse(
            success = false,
            message = "请先在设置中配置同步 Token"
        )
        val httpRequest = authorizedRequest(auth)
            .url(ApiConfig.SYNC_API_URL)
            .get()
            .build()

        try {
            val response = httpClient.newCall(httpRequest).execute()
            val responseBody = response.body?.string()

            if (response.isSuccessful && responseBody != null) {
                gson.fromJson(responseBody, FetchResponse::class.java)
                    ?: FetchResponse(success = false, message = "empty response")
            } else {
                FetchResponse(
                    success = false,
                    message = publicHttpError(response.code)
                )
            }
        } catch (_: Exception) {
            FetchResponse(success = false, message = "Network error")
        }
    }

    suspend fun deleteData(request: DeleteRequest): DeleteResponse = withContext(Dispatchers.IO) {
        val auth = authOrError() ?: return@withContext DeleteResponse(
            success = false,
            message = "请先在设置中配置同步 Token"
        )
        val json = gson.toJson(request)
        val body = json.toRequestBody(jsonMediaType)

        val httpRequest = authorizedRequest(auth)
            .url(ApiConfig.SYNC_API_URL)
            .delete(body)
            .build()

        try {
            val response = httpClient.newCall(httpRequest).execute()
            val responseBody = response.body?.string()

            if (response.isSuccessful && responseBody != null) {
                gson.fromJson(responseBody, DeleteResponse::class.java)
                    ?: DeleteResponse(success = false, message = "empty response")
            } else {
                DeleteResponse(
                    success = false,
                    message = publicHttpError(response.code)
                )
            }
        } catch (_: Exception) {
            DeleteResponse(success = false, message = "Network error")
        }
    }

    private fun postSync(request: SyncRequest, auth: AuthHeaders): SyncResponse {
        val json = gson.toJson(request)
        val body = json.toRequestBody(jsonMediaType)
        val httpRequest = authorizedRequest(auth)
            .url(ApiConfig.SYNC_API_URL)
            .post(body)
            .build()
        return try {
            val response = httpClient.newCall(httpRequest).execute()
            val responseBody = response.body?.string()
            if (response.isSuccessful && responseBody != null) {
                gson.fromJson(responseBody, SyncResponse::class.java)
                    ?: SyncResponse(success = false, message = "empty response")
            } else {
                SyncResponse(success = false, message = publicHttpError(response.code))
            }
        } catch (_: Exception) {
            SyncResponse(success = false, message = "Network error")
        }
    }

    private fun authorizedRequest(auth: AuthHeaders): Request.Builder {
        return Request.Builder()
            .addHeader("Authorization", "Bearer ${auth.token}")
            .addHeader("X-User-Id", auth.userId)
    }

    private fun authOrError(): AuthHeaders? {
        val token = preferencesManager.getSyncToken()?.trim().orEmpty()
        if (token.isBlank()) return null
        return AuthHeaders(token = token, userId = preferencesManager.getSyncDeviceId())
    }

    private fun publicHttpError(code: Int): String {
        return when (code) {
            401, 403 -> "同步鉴权失败，请检查 Token"
            413 -> "同步数据过大，请稍后重试"
            else -> "HTTP $code"
        }
    }

    private data class AuthHeaders(val token: String, val userId: String)

    companion object {
        const val BATCH_SIZE = 500
    }
}
