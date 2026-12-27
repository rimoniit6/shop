package com.example.sync

import com.example.core.BarcodeAndChecksum
import com.example.core.SyncClock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

const val DRIVE_SCHEMA_VERSION = 1

data class RemoteDriveFile(
    val fileId: String,
    val name: String,
    val checksum: String,
    val modifiedTime: String
)

sealed class DriveSyncException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    class Unauthorized(msg: String = "Token expired (401). Please sign in again.") : DriveSyncException(msg)
    class RateLimited(msg: String = "Rate limited (429). Backing off.") : DriveSyncException(msg)
    class QuotaExceeded(msg: String = "Google Drive storage is full.") : DriveSyncException(msg)
    class ServerError(code: Int, msg: String = "Drive server error ($code).") : DriveSyncException(msg)
    class NetworkUnavailable(msg: String = "No internet connection.") : DriveSyncException(msg)
    class CorruptedFile(name: String) : DriveSyncException("Unreadable remote file: $name")
    class NewerSchema(name: String, found: Int) : DriveSyncException("Remote file $name uses newer schema v$found")
}

interface DriveClient {
    val modeLabel: String
    suspend fun listFiles(): List<RemoteDriveFile>
    suspend fun downloadFile(fileId: String): String
    suspend fun uploadFile(existingFileId: String?, remoteName: String, content: String): RemoteDriveFile
    suspend fun deleteFile(fileId: String)
}

/**
 * Persisted local Drive appDataFolder staging store used in offline mode or before
 * a Google Cloud Web Client ID is configured. Stores identical JSON envelopes and checksums.
 */
class LocalStagingDriveClient(private val rootDir: File) : DriveClient {
    override val modeLabel: String = "LOCAL_STAGING"

    init {
        if (!rootDir.exists()) rootDir.mkdirs()
    }

    private fun safeFile(name: String): File {
        val sanitized = name.replace("..", "").replace("/", "__")
        return File(rootDir, sanitized)
    }

    override suspend fun listFiles(): List<RemoteDriveFile> {
        val files = rootDir.listFiles() ?: return emptyList()
        return files.filter { it.isFile && it.name.endsWith(".json") }.map { f ->
            val content = f.readText(Charsets.UTF_8)
            RemoteDriveFile(
                fileId = "local_${f.name}",
                name = f.name.replace("__", "/"),
                checksum = BarcodeAndChecksum.sha256Hex(content),
                modifiedTime = SyncClock.nowIso(f.lastModified())
            )
        }
    }

    override suspend fun downloadFile(fileId: String): String {
        val fileName = fileId.removePrefix("local_")
        val file = File(rootDir, fileName)
        if (!file.exists()) throw IOException("File not found: $fileName")
        return file.readText(Charsets.UTF_8)
    }

    override suspend fun uploadFile(
        existingFileId: String?,
        remoteName: String,
        content: String
    ): RemoteDriveFile {
        val target = safeFile(remoteName)
        target.parentFile?.mkdirs()
        target.writeText(content, Charsets.UTF_8)
        return RemoteDriveFile(
            fileId = "local_${target.name}",
            name = remoteName,
            checksum = BarcodeAndChecksum.sha256Hex(content),
            modifiedTime = SyncClock.nowIso(target.lastModified())
        )
    }

    override suspend fun deleteFile(fileId: String) {
        val fileName = fileId.removePrefix("local_")
        File(rootDir, fileName).delete()
    }
}

/**
 * Real Google Drive v3 REST API client scoped strictly to appDataFolder.
 * Uses Bearer token obtained via Android Google Sign-In / OAuth2.
 */
class GoogleDriveRestClient(
    private val httpClient: OkHttpClient = OkHttpClient(),
    private val tokenProvider: suspend () -> String?
) : DriveClient {
    override val modeLabel: String = "GOOGLE_DRIVE"

    private suspend fun requireToken(): String =
        tokenProvider() ?: throw DriveSyncException.Unauthorized("Missing OAuth access token.")

    private fun mapHttpError(code: Int, body: String): DriveSyncException {
        return when {
            code == 401 -> DriveSyncException.Unauthorized()
            code == 429 -> DriveSyncException.RateLimited()
            code == 403 && body.contains("storageQuotaExceeded", ignoreCase = true) ->
                DriveSyncException.QuotaExceeded()
            code == 403 && (body.contains("rateLimit", ignoreCase = true) || body.contains("userRateLimit", ignoreCase = true)) ->
                DriveSyncException.RateLimited("Drive API 403 rate limit.")
            code in 500..599 -> DriveSyncException.ServerError(code)
            else -> DriveSyncException.ServerError(code, "Drive HTTP $code")
        }
    }

    override suspend fun listFiles(): List<RemoteDriveFile> {
        val token = requireToken()
        val url = "https://www.googleapis.com/drive/v3/files" +
            "?spaces=appDataFolder&pageSize=200" +
            "&fields=files(id,name,md5Checksum,modifiedTime)"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw mapHttpError(resp.code, body)
            val arr = JSONObject(body).optJSONArray("files") ?: JSONArray()
            return List(arr.length()) { i ->
                val obj = arr.getJSONObject(i)
                RemoteDriveFile(
                    fileId = obj.getString("id"),
                    name = obj.getString("name"),
                    checksum = obj.optString("md5Checksum", ""),
                    modifiedTime = obj.optString("modifiedTime", "")
                )
            }
        }
    }

    override suspend fun downloadFile(fileId: String): String {
        val token = requireToken()
        val url = "https://www.googleapis.com/drive/v3/files/$fileId?alt=media"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw mapHttpError(resp.code, body)
            return body
        }
    }

    override suspend fun uploadFile(
        existingFileId: String?,
        remoteName: String,
        content: String
    ): RemoteDriveFile {
        val token = requireToken()
        val mediaType = "application/json; charset=utf-8".toMediaType()
        val req = if (existingFileId != null) {
            Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files/$existingFileId?uploadType=media&fields=id,name,md5Checksum,modifiedTime")
                .header("Authorization", "Bearer $token")
                .patch(content.toRequestBody(mediaType))
                .build()
        } else {
            val boundary = "shopstock_${System.currentTimeMillis()}"
            val metaJson = JSONObject()
                .put("name", remoteName)
                .put("parents", JSONArray().put("appDataFolder"))
                .toString()
            val multipart = buildString {
                append("--$boundary\r\n")
                append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                append(metaJson).append("\r\n")
                append("--$boundary\r\n")
                append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                append(content).append("\r\n")
                append("--$boundary--\r\n")
            }
            Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,md5Checksum,modifiedTime")
                .header("Authorization", "Bearer $token")
                .post(multipart.toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
                .build()
        }
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw mapHttpError(resp.code, body)
            val obj = JSONObject(body)
            return RemoteDriveFile(
                fileId = obj.getString("id"),
                name = obj.optString("name", remoteName),
                checksum = obj.optString("md5Checksum", BarcodeAndChecksum.sha256Hex(content)),
                modifiedTime = obj.optString("modifiedTime", SyncClock.nowIso())
            )
        }
    }

    override suspend fun deleteFile(fileId: String) {
        val token = requireToken()
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId")
            .header("Authorization", "Bearer $token")
            .delete()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 404) {
                throw mapHttpError(resp.code, resp.body?.string().orEmpty())
            }
        }
    }
}
