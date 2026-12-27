package io.github.brnzhg.simplescores.sync

import io.github.brnzhg.simplescores.data.FormatJson
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Google refused our token. */
class SignInNeeded : IOException("Google Drive needs a new sign-in")

/**
 * The library in Google Drive. Each file carries its path in a `path` property, so people can rename or
 * move things without breaking anything. The folders are only there to be tidy:
 * PDFs in "SimpleScores", everything else in a folder inside it.
 */
class DriveRemote(private val token: suspend (rejected: String?) -> String) : Remote {
    @Serializable
    private data class DriveFile(val id: String, val md5Checksum: String? = null, val properties: Map<String, String> = emptyMap())
    @Serializable
    private data class FileList(val files: List<DriveFile> = emptyList(), val nextPageToken: String? = null)
    @Serializable
    private data class About(val user: User)
    @Serializable
    private data class User(val emailAddress: String? = null, val permissionId: String)

    data class Account(val id: String, val email: String?)

    private var folders: Map<String, String> = emptyMap()
    private val folderLock = Mutex()

    suspend fun account(): Account {
        val url = "$API/about".toHttpUrl().newBuilder().addQueryParameter("fields", "user(emailAddress,permissionId)").build()
        val user = json(Request.Builder().url(url), About.serializer()).user
        return Account(user.permissionId, user.emailAddress)
    }

    override suspend fun list(): List<Remote.Entry> {
        val all = mutableListOf<DriveFile>()
        var page: String? = null
        do {
            val url = "$API/files".toHttpUrl().newBuilder()
                .addQueryParameter("q", "trashed = false")
                .addQueryParameter("orderBy", "createdTime")
                .addQueryParameter("pageSize", "1000")
                .addQueryParameter("fields", "nextPageToken,files(id,md5Checksum,properties)")
                .apply { page?.let { addQueryParameter("pageToken", it) } }.build()
            val result = json(Request.Builder().url(url), FileList.serializer())
            all += result.files
            page = result.nextPageToken
        } while (page != null)
        folders = all.filter { it.properties[FOLDER] != null }.reversed().associate { it.properties.getValue(FOLDER) to it.id }
        return all.mapNotNull { f -> f.properties["path"]?.let { path -> f.md5Checksum?.let { Remote.Entry(f.id, path, it) } } }
    }

    override suspend fun md5(id: String): String? =
        json(Request.Builder().url(fileUrl(id, "id,md5Checksum")), DriveFile.serializer()).md5Checksum

    override suspend fun <T> download(id: String, read: (InputStream) -> T): T =
        call(Request.Builder().url("$API/files".toHttpUrl().newBuilder().addPathSegment(id).addQueryParameter("alt", "media").build())) {
            read(it.body.byteStream())
        }

    override suspend fun create(path: String, name: String, content: Remote.Content) {
        val isPdf = content is Remote.Content.Pdf
        val metadata = buildJsonObject {
            put("name", name)
            put("parents", buildJsonArray { add(folder(if (isPdf) ROOT else DATA)) })
            putJsonObject("properties") { put("path", path) }
        }
        when (content) {
            is Remote.Content.Bytes -> {
                val body = MultipartBody.Builder().setType("multipart/related".toMediaType())
                    .addPart(metadata.body()).addPart(content.bytes.toRequestBody(JSON)).build()
                call(Request.Builder().url("$UPLOAD?uploadType=multipart&fields=id").post(body)) {}
            }
            is Remote.Content.Pdf -> {
                // Drive's own way to send files over 5 MB: ask for an address, then send the file there.
                val address = call(
                    Request.Builder().url("$UPLOAD?uploadType=resumable&fields=id").post(metadata.body()).header("X-Upload-Content-Type", "application/pdf"),
                ) { it.header("Location") ?: throw IOException("Drive gave no upload address") }
                call(Request.Builder().url(address).put(content.file.asRequestBody("application/pdf".toMediaType()))) {}
            }
        }
    }

    override suspend fun update(id: String, bytes: ByteArray) {
        val url = UPLOAD.toHttpUrl().newBuilder().addPathSegment(id).addQueryParameter("uploadType", "media").addQueryParameter("fields", "id").build()
        call(Request.Builder().url(url).patch(bytes.toRequestBody(JSON))) {}
    }

    /** To the Drive trash, where it can still be got back for 30 days. */
    override suspend fun trash(id: String) {
        call(Request.Builder().url(fileUrl(id, "id")).patch(buildJsonObject { put("trashed", true) }.body())) {}
    }

    private suspend fun folder(kind: String): String = folderLock.withLock { folderLocked(kind) }

    private suspend fun folderLocked(kind: String): String = folders[kind] ?: run {
        val parent = if (kind == DATA) folderLocked(ROOT) else null
        val metadata = buildJsonObject {
            put("name", if (kind == ROOT) "SimpleScores" else "App data (please don't edit)")
            put("mimeType", "application/vnd.google-apps.folder")
            parent?.let { put("parents", buildJsonArray { add(it) }) }
            putJsonObject("properties") { put(FOLDER, kind) }
        }
        json(Request.Builder().url("$API/files?fields=id").post(metadata.body()), DriveFile.serializer()).id
            .also { folders = folders + (kind to it) }
    }

    private fun fileUrl(id: String, fields: String): HttpUrl =
        "$API/files".toHttpUrl().newBuilder().addPathSegment(id).addQueryParameter("fields", fields).build()

    private fun JsonObject.body(): RequestBody = toString().toRequestBody(JSON)

    private suspend fun <T> json(request: Request.Builder, type: kotlinx.serialization.KSerializer<T>): T =
        call(request) { FormatJson.decodeFromString(type, it.body.string()) }

    private suspend fun <T> call(request: Request.Builder, read: (Response) -> T): T = withContext(Dispatchers.IO) {
        var rejected: String? = null
        var attempt = 0
        while (true) {
            val current = token(rejected)
            http.newCall(request.header("Authorization", "Bearer $current").build()).execute().use { response ->
                when {
                    response.isSuccessful -> return@withContext read(response)
                    response.code == 401 -> if (rejected != null) throw SignInNeeded() else rejected = current
                    attempt >= MAX_RETRIES || !response.isWorthRetrying() ->
                        throw IOException("Google Drive answered ${response.code}: ${response.peekBody(500).string()}")
                }
            }
            if (rejected != current) delay(1000L shl attempt++)
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    private fun Response.isWorthRetrying() =
        code == 429 || code >= 500 || code == 403 && peekBody(2000).string().contains("rateLimit", ignoreCase = true)

    private companion object {
        const val API = "https://www.googleapis.com/drive/v3"
        const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
        const val FOLDER = "folder"
        const val ROOT = "root"
        const val DATA = "data"
        const val MAX_RETRIES = 3
        val JSON = "application/json; charset=UTF-8".toMediaType()
        val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
    }
}
