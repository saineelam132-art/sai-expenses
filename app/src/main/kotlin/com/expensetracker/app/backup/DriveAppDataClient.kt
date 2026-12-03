package com.expensetracker.app.backup

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** One file in the Drive App Data folder. */
data class DriveFile(val id: String, val name: String, val sizeBytes: Long)

/** An HTTP status Drive replied with, so the caller can classify it (see
 * [com.expensetracker.core.backup.BackupPolicy.classifyHttpStatus]). */
class DriveHttpException(val status: Int, override val message: String) : IOException(message)

/**
 * A minimal client for the Drive v3 REST API, scoped entirely to the **App Data folder**.
 *
 * `appDataFolder` is a per-app, per-account hidden folder. It does not appear in the user's Drive
 * UI, it is not shared with anyone, and no other app can read it — only this app signed in as
 * this account. It does count against the account's Drive storage, which is how its existence can
 * be confirmed from outside: Drive's storage figure goes up, with nothing new visible in the file
 * list.
 *
 * **Why hand-rolled HTTP instead of the official client library.** The supported path would be
 * `google-api-services-drive` plus `google-api-client-android`, which drags in Guava, the Apache
 * HTTP legacy stack and a JSON library, needs several `exclude` rules and `packaging` excludes to
 * dedupe, and adds megabytes to the APK. All of that to issue four requests. The Drive REST API
 * is a documented public HTTP interface, `HttpURLConnection` and `org.json` are both in the
 * Android platform, so this costs one dependency (for the OAuth token) instead of a dependency
 * tree — which also keeps this app's network surface small enough to describe in a sentence.
 *
 * Every method takes the access token as a parameter rather than holding one. Tokens expire, and
 * a client that cached one would need its own refresh logic; [BackupRepository] fetches a fresh
 * token per attempt and retries once on a 401, which is simpler and has one place to be wrong.
 */
class DriveAppDataClient {

    /** Lists this app's backups. Only files in `appDataFolder` are visible to this query — the
     * scope granted cannot see anything else in the user's Drive. */
    fun list(accessToken: String): List<DriveFile> {
        val url = "$API/files?spaces=appDataFolder&fields=files(id,name,size)&pageSize=100"
        val body = request(url, "GET", accessToken)
        val files = JSONObject(body).optJSONArray("files") ?: return emptyList()
        return (0 until files.length()).mapNotNull { index ->
            val item = files.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optString("id").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val name = item.optString("name").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            DriveFile(id, name, item.optString("size").toLongOrNull() ?: 0L)
        }
    }

    /**
     * Uploads [file] as a new backup named [name].
     *
     * A multipart upload — metadata and bytes in one request — rather than a resumable one. A
     * resumable upload is three round trips and exists for payloads where restarting is expensive;
     * these snapshots are tens of kilobytes, so restarting one costs nothing and the extra trips
     * would just be more radio time.
     */
    fun upload(accessToken: String, name: String, file: File): DriveFile {
        val boundary = "----expensetracker${System.nanoTime()}"
        val metadata = JSONObject()
            .put("name", name)
            .put("parents", org.json.JSONArray().put("appDataFolder"))
            .toString()

        val connection = open("$UPLOAD_API/files?uploadType=multipart&fields=id,name,size", "POST", accessToken)
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")

        try {
            connection.outputStream.buffered().use { out ->
                out.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray())
                out.write(metadata.toByteArray())
                out.write("\r\n--$boundary\r\nContent-Type: application/gzip\r\n\r\n".toByteArray())
                file.inputStream().use { it.copyTo(out) }
                out.write("\r\n--$boundary--\r\n".toByteArray())
            }
            val body = readResponse(connection)
            val json = JSONObject(body)
            return DriveFile(
                id = json.optString("id"),
                name = json.optString("name", name),
                sizeBytes = json.optString("size").toLongOrNull() ?: file.length(),
            )
        } finally {
            connection.disconnect()
        }
    }

    /** Downloads a backup's bytes into [destination]. */
    fun download(accessToken: String, fileId: String, destination: File): File {
        val connection = open("$API/files/$fileId?alt=media", "GET", accessToken)
        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                throw DriveHttpException(status, errorText(connection, status))
            }
            destination.delete()
            connection.inputStream.use { input ->
                destination.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            return destination
        } finally {
            connection.disconnect()
        }
    }

    /** Deletes a superseded backup, to keep the folder at
     * [com.expensetracker.core.backup.BackupPolicy.GENERATIONS_TO_KEEP] generations. */
    fun delete(accessToken: String, fileId: String) {
        val connection = open("$API/files/$fileId", "DELETE", accessToken)
        try {
            val status = connection.responseCode
            // 404 means it is already gone, which is the state this call wanted.
            if (status !in 200..299 && status != 404) {
                throw DriveHttpException(status, errorText(connection, status))
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun request(url: String, method: String, accessToken: String): String {
        val connection = open(url, method, accessToken)
        return try {
            readResponse(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String, method: String, accessToken: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            setRequestProperty("Authorization", "Bearer $accessToken")
            // Bounded, and short: this runs inside a WorkManager job. A hung socket holding the
            // radio open is worse than a failed backup that retries on the next trigger.
            connectTimeout = CONNECT_TIMEOUT_MILLIS
            readTimeout = READ_TIMEOUT_MILLIS
        }

    private fun readResponse(connection: HttpURLConnection): String {
        val status = connection.responseCode
        if (status !in 200..299) throw DriveHttpException(status, errorText(connection, status))
        return connection.inputStream.bufferedReader().use { it.readText() }
    }

    /**
     * Drive's own error text, which names the actual problem ("storageQuotaExceeded",
     * "insufficientPermissions") where the status code alone would not. Truncated, because it
     * ends up in the local log and an unbounded error body is not worth keeping.
     */
    private fun errorText(connection: HttpURLConnection, status: Int): String {
        val detail = runCatching {
            connection.errorStream?.bufferedReader()?.use { it.readText() }
        }.getOrNull().orEmpty().take(MAX_ERROR_CHARS)
        return if (detail.isBlank()) "Drive returned HTTP $status" else "Drive returned HTTP $status: $detail"
    }

    private companion object {
        const val API = "https://www.googleapis.com/drive/v3"
        const val UPLOAD_API = "https://www.googleapis.com/upload/drive/v3"
        const val CONNECT_TIMEOUT_MILLIS = 15_000
        const val READ_TIMEOUT_MILLIS = 30_000
        const val MAX_ERROR_CHARS = 400
    }
}
