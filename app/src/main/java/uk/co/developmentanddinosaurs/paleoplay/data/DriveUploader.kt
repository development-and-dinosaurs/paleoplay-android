package uk.co.developmentanddinosaurs.paleoplay.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

object DriveUploader {
    const val DEFAULT_USAGE_FOLDER = "GamelogUsage"
    const val DEFAULT_SCREENSHOTS_FOLDER = "GamelogScreenshots"

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    @Serializable
    private data class DriveFileItem(
        val id: String,
        val name: String = "",
    )

    @Serializable
    private data class DriveFileListResponse(
        val files: List<DriveFileItem> = emptyList(),
    )

    @Serializable
    private data class DriveCreateMetadata(
        val name: String,
        val mimeType: String? = null,
        val parents: List<String>? = null,
    )

    enum class UploadStatus { UPLOADED, UPDATED, SKIPPED }

    // "Sync now" and the nightly worker run in the same process. uploadFile
    // checks for an existing file and then creates one, so two overlapping
    // syncs would both create it and leave duplicates in Drive. Run one Drive
    // sync at a time; the second then sees the first one's files and skips.
    private val syncLock = Any()

    fun uploadRecentUsage(
        context: Context,
        accessToken: String,
        daysBack: Int = 7,
        includeToday: Boolean = false,
        includedPackages: Set<String> = emptySet(),
        excludedPackages: Set<String> = emptySet(),
        folderName: String = DEFAULT_USAGE_FOLDER,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ExportResult {
        val nowIso = Instant.now().toString()
        if (!UsageCollector.hasUsageAccessPermission(context)) {
            return ExportResult(0, 0, 0, nowIso, "Usage Access permission not granted")
        }

        return try {
            synchronized(syncLock) {
                val folderId = ensureFolder(accessToken, folderName)
                val today = LocalDate.now(zone)
                val dates = buildList {
                    for (offset in daysBack downTo 1) add(today.minusDays(offset.toLong()))
                    if (includeToday) add(today)
                }

                var filesWritten = 0
                var daysWithPlaytime = 0
                var totalMinutes = 0

                for (date in dates) {
                    val export = UsageCollector.collectForDate(
                        context = context,
                        date = date,
                        zone = zone,
                        includedPackages = includedPackages,
                        excludedPackages = excludedPackages,
                    )
                    if (export.games.isEmpty()) continue
                    daysWithPlaytime++
                    totalMinutes += export.games.sumOf { it.minutes }

                    val suffix = export.deviceId.takeIf { it.isNotBlank() }?.let { "-$it" }.orEmpty()
                    val fileName = "usage-${export.date}$suffix.json"
                    val bytes = (json.encodeToString(export) + "\n").toByteArray(Charsets.UTF_8)
                    uploadFile(accessToken, folderId, fileName, "application/json", bytes, overwrite = true)
                    filesWritten++
                }

                ExportResult(filesWritten, daysWithPlaytime, totalMinutes, nowIso)
            }
        } catch (e: Exception) {
            ExportResult(0, 0, 0, nowIso, e.message ?: "Drive usage upload failed")
        }
    }

    fun uploadRecentScreenshots(
        context: Context,
        accessToken: String,
        store: PreferencesStore,
        daysBack: Int = 14,
        folderName: String = DEFAULT_SCREENSHOTS_FOLDER,
    ): ScreenshotSyncResult {
        val nowIso = Instant.now().toString()
        if (!ScreenshotSyncer.hasMediaPermission(context)) {
            return ScreenshotSyncResult(0, 0, 0, nowIso, "Photos permission not granted")
        }

        return try {
            synchronized(syncLock) {
                val folderId = ensureFolder(accessToken, folderName)
                val included = store.getCustomIncludedPackages()
                val excluded = store.getExcludedPackages()
                val trackedApps = UsageCollector.listInstalledApps(context).filter { app ->
                    if (app.isDetectedGame) app.packageName !in excluded else app.packageName in included
                }

                val candidates = ScreenshotSyncer.findRecentGameScreenshots(context, trackedApps, daysBack)
                val alreadyUploaded = store.getCopiedScreenshots().toMutableSet()

                var uploaded = 0
                var skipped = 0

                for (item in candidates) {
                    if (item.displayName in alreadyUploaded) {
                        skipped++
                        continue
                    }
                    val bytes = context.contentResolver.openInputStream(item.mediaUri)?.use { it.readBytes() }
                        ?: continue

                    val status = uploadFile(
                        accessToken = accessToken,
                        folderId = folderId,
                        fileName = item.uploadName,
                        mimeType = item.mimeType,
                        bytes = bytes,
                        overwrite = false,
                    )
                    alreadyUploaded.add(item.displayName)
                    if (status == UploadStatus.SKIPPED) skipped++ else uploaded++
                }

                val trimmed = if (alreadyUploaded.size > 500) {
                    alreadyUploaded.sortedDescending().take(500).toSet()
                } else {
                    alreadyUploaded
                }
                store.setCopiedScreenshots(trimmed)

                ScreenshotSyncResult(
                    copiedCount = uploaded,
                    skippedAlreadyCopied = skipped,
                    matchedTotal = candidates.size,
                    syncedAtIso = nowIso,
                )
            }
        } catch (e: Exception) {
            ScreenshotSyncResult(0, 0, 0, nowIso, e.message ?: "Drive screenshot upload failed")
        }
    }

    private fun ensureFolder(accessToken: String, folderName: String): String {
        val escaped = folderName.replace("'", "\\'")
        val query = "name = '$escaped' and mimeType = 'application/vnd.google-apps.folder' and 'root' in parents and trashed = false"
        val existing = findFileId(accessToken, query)
        if (existing != null) return existing

        val url = URL("https://www.googleapis.com/drive/v3/files?fields=id")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            connectTimeout = 20_000
            readTimeout = 30_000
        }
        val body = json.encodeToString(
            DriveCreateMetadata(
                name = folderName,
                mimeType = "application/vnd.google-apps.folder",
                parents = listOf("root"),
            )
        )
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val resp = readResponse(conn)
        return json.decodeFromString<DriveFileItem>(resp).id
    }

    private fun findFileId(accessToken: String, query: String): String? {
        val encodedQ = URLEncoder.encode(query, "UTF-8")
        val url = URL("https://www.googleapis.com/drive/v3/files?q=$encodedQ&fields=files(id,name)&pageSize=1")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Authorization", "Bearer $accessToken")
            connectTimeout = 20_000
            readTimeout = 30_000
        }
        val resp = readResponse(conn)
        val parsed = json.decodeFromString<DriveFileListResponse>(resp)
        return parsed.files.firstOrNull()?.id
    }

    private fun uploadFile(
        accessToken: String,
        folderId: String,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        overwrite: Boolean,
    ): UploadStatus {
        val escaped = fileName.replace("'", "\\'")
        val query = "name = '$escaped' and '$folderId' in parents and trashed = false"
        val existingId = findFileId(accessToken, query)

        if (existingId != null) {
            if (!overwrite) return UploadStatus.SKIPPED
            val url = URL("https://www.googleapis.com/upload/drive/v3/files/$existingId?uploadType=media")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "PATCH"
                doOutput = true
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Content-Type", mimeType)
                connectTimeout = 20_000
                readTimeout = 60_000
            }
            conn.outputStream.use { it.write(bytes) }
            readResponse(conn)
            return UploadStatus.UPDATED
        }

        val boundary = "paleoplay_${UUID.randomUUID().toString().replace("-", "")}"
        val metaJson = json.encodeToString(
            DriveCreateMetadata(
                name = fileName,
                parents = listOf(folderId),
            )
        )
        val bodyBytes = ByteArrayOutputStream().apply {
            write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            write("Content-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray(Charsets.UTF_8))
            write(metaJson.toByteArray(Charsets.UTF_8))
            write("\r\n--$boundary\r\n".toByteArray(Charsets.UTF_8))
            write("Content-Type: $mimeType\r\n\r\n".toByteArray(Charsets.UTF_8))
            write(bytes)
            write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        }.toByteArray()

        val url = URL("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
            connectTimeout = 20_000
            readTimeout = 60_000
        }
        conn.outputStream.use { it.write(bodyBytes) }
        readResponse(conn)
        return UploadStatus.UPLOADED
    }

    private fun readResponse(conn: HttpURLConnection): String {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (code !in 200..299) {
            throw IllegalStateException("Google Drive API HTTP $code: ${text.take(200)}")
        }
        return text
    }
}
