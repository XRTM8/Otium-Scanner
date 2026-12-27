package com.otium.lab.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import com.otium.lab.BuildConfig
import com.otium.lab.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class UpdateInfo(
    val version: String,
    val notes: String,
    val downloadUrl: String,
    val sha256: String,
    val sizeBytes: Long
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val currentVersion: String) : UpdateState
    data class Available(val update: UpdateInfo) : UpdateState
    data class Downloading(val progress: Float, val downloadedMb: String, val totalMb: String) : UpdateState
    data class ReadyToInstall(val file: File) : UpdateState
    data class Error(val message: String) : UpdateState
}

class UpdateManager(context: Context) {

    private val appContext = context.applicationContext
    private val isDownloading = AtomicBoolean(false)

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val feedUrl = "https://github.com/XRTM8/Otium-Scanner/releases/latest/download/latest.json"
    private val apiFallbackUrl = "https://api.github.com/repos/XRTM8/Otium-Scanner/releases/latest"

    fun checkForUpdates(): Flow<UpdateState> = flow {
        emit(UpdateState.Checking)
        val current = BuildConfig.VERSION_NAME

        try {
            val updateInfo = fetchFeed()
            if (updateInfo != null && isNewer(updateInfo.version, current)) {
                emit(UpdateState.Available(updateInfo))
            } else {
                emit(UpdateState.UpToDate(current))
            }
        } catch (e: Exception) {
            emit(UpdateState.Error(e.localizedMessage ?: appContext.getString(R.string.update_err_check_failed)))
        }
    }.flowOn(Dispatchers.IO)

    private fun isTrustedDownloadUrl(rawUrl: String): Boolean {
        val uri = runCatching { android.net.Uri.parse(rawUrl) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        return host == "github.com" ||
            host == "api.github.com" ||
            host == "raw.githubusercontent.com" ||
            host == "objects.githubusercontent.com" ||
            host == "release-assets.githubusercontent.com" ||
            host.endsWith(".githubusercontent.com")
    }

    private fun executeTrustedCall(initialRequest: Request, maxRedirects: Int = 5): Response {
        var currentRequest = initialRequest
        var redirects = 0
        while (true) {
            val urlString = currentRequest.url.toString()
            if (!isTrustedDownloadUrl(urlString)) {
                throw SecurityException(appContext.getString(R.string.update_err_untrusted_url))
            }
            val response = client.newCall(currentRequest).execute()
            val code = response.code
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException(appContext.getString(R.string.update_err_untrusted_url))
                }
                if (++redirects > maxRedirects) {
                    throw IllegalStateException(appContext.getString(R.string.update_err_too_many_redirects))
                }
                val nextUrl = currentRequest.url.resolve(location)
                    ?: throw SecurityException(appContext.getString(R.string.update_err_untrusted_url))
                currentRequest = currentRequest.newBuilder().url(nextUrl).build()
                continue
            }
            return response
        }
    }

    private fun readBoundedString(body: ResponseBody, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        body.byteStream().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                total += read
                if (total > maxBytes) {
                    throw IllegalStateException("Response exceeded size limit")
                }
                out.write(buf, 0, read)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    fun downloadUpdate(update: UpdateInfo): Flow<UpdateState> = flow {
        if (!isTrustedDownloadUrl(update.downloadUrl)) {
            emit(UpdateState.Error(appContext.getString(R.string.update_err_untrusted_url)))
            return@flow
        }
        if (!isDownloading.compareAndSet(false, true)) {
            emit(UpdateState.Error(appContext.getString(R.string.update_err_already_downloading)))
            return@flow
        }

        val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(updatesDir, "Otium-update.apk")

        try {
            emit(
                UpdateState.Downloading(
                    0f,
                    "0.0",
                    String.format(Locale.US, "%.1f", update.sizeBytes / (1024f * 1024f))
                )
            )
            if (apkFile.exists()) apkFile.delete()

            val request = Request.Builder().url(update.downloadUrl).build()
            executeTrustedCall(request).use { response ->
                if (!response.isSuccessful) {
                    emit(UpdateState.Error(appContext.getString(R.string.update_err_http_code, response.code)))
                    return@flow
                }

                val body = response.body
                    ?: throw IllegalStateException(appContext.getString(R.string.update_err_empty_body))
                val totalBytes = if (update.sizeBytes > 0) update.sizeBytes else body.contentLength()
                var downloaded = 0L
                var lastEmitTime = 0L
                var lastEmitPercent = -1

                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(8192)

                body.byteStream().use { input ->
                    FileOutputStream(apkFile).use { output ->
                        var bytesRead: Int
                        while (input.read(buffer).also { bytesRead = it } != -1) {
                            output.write(buffer, 0, bytesRead)
                            digest.update(buffer, 0, bytesRead)
                            downloaded += bytesRead

                            val progress = if (totalBytes > 0) downloaded.toFloat() / totalBytes else 0f
                            val percent = (progress * 100f).toInt()
                            val now = System.currentTimeMillis()
                            if (percent != lastEmitPercent || now - lastEmitTime >= 120L) {
                                lastEmitPercent = percent
                                lastEmitTime = now
                                val downMb = String.format(Locale.US, "%.1f", downloaded / (1024f * 1024f))
                                val totMb = String.format(Locale.US, "%.1f", totalBytes / (1024f * 1024f))
                                emit(UpdateState.Downloading(progress, downMb, totMb))
                            }
                        }
                    }
                }

                // Verify SHA-256 checksum strictly
                if (update.sha256.isBlank()) {
                    apkFile.delete()
                    emit(UpdateState.Error(appContext.getString(R.string.update_err_sha_missing)))
                    return@flow
                }
                val computedHash = digest.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
                if (!computedHash.equals(update.sha256, ignoreCase = true)) {
                    apkFile.delete()
                    emit(UpdateState.Error(appContext.getString(R.string.update_err_sha_mismatch)))
                    return@flow
                }

                // Verify signing certificate matches currently installed package (when retrievable)
                if (!verifyApkSignature(apkFile)) {
                    apkFile.delete()
                    emit(UpdateState.Error(appContext.getString(R.string.update_err_sig_mismatch)))
                    return@flow
                }

                emit(UpdateState.ReadyToInstall(apkFile))
            }
        } catch (e: Exception) {
            apkFile.delete()
            emit(UpdateState.Error(e.localizedMessage ?: appContext.getString(R.string.update_err_download_failed)))
        } finally {
            isDownloading.set(false)
        }
    }.flowOn(Dispatchers.IO)

    private fun verifyApkSignature(apkFile: File): Boolean {
        val installedDigests = getInstalledSignatureDigests()
        if (installedDigests.isEmpty()) return true

        val archiveInfo = getArchivePackageInfo(apkFile) ?: return false
        if (archiveInfo.packageName != appContext.packageName) return false
        val archiveDigests = extractSignatureDigests(archiveInfo)
        return archiveDigests.isNotEmpty() && archiveDigests.any { it in installedDigests }
    }

    @Suppress("DEPRECATION")
    private fun getInstalledSignatureDigests(): Set<String> {
        return runCatching {
            val pm = appContext.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(appContext.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageInfo(appContext.packageName, flags)
            }
            extractSignatureDigests(pkgInfo)
        }.getOrDefault(emptySet())
    }

    @Suppress("DEPRECATION")
    private fun getArchivePackageInfo(apkFile: File): PackageInfo? {
        return runCatching {
            val pm = appContext.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun extractSignatureDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
            else signingInfo.signingCertificateHistory
        } else {
            info.signatures
        } ?: return emptySet()

        val md = MessageDigest.getInstance("SHA-256")
        return signatures.map { sig ->
            md.reset()
            md.digest(sig.toByteArray()).joinToString("") { String.format(Locale.US, "%02x", it) }
        }.toSet()
    }

    fun installApk(file: File) {
        if (!file.exists() || !file.isFile) {
            Toast.makeText(
                appContext,
                appContext.getString(R.string.update_err_file_missing),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!appContext.packageManager.canRequestPackageInstalls()) {
                    val settingsIntent = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = android.net.Uri.parse("package:${appContext.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    appContext.startActivity(settingsIntent)
                    return
                }
            }

            val uri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                file
            )

            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(
                appContext,
                appContext.getString(R.string.update_err_installer_failed),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun fetchFeed(): UpdateInfo? {
        val is64Bit = Build.SUPPORTED_ABIS.contains("arm64-v8a")

        // Try raw static feed first (0 GitHub API rate limits)
        try {
            val req = Request.Builder().url(feedUrl).build()
            executeTrustedCall(req).use { res ->
                val body = res.body
                if (res.isSuccessful && body != null) {
                    val json = JSONObject(readBoundedString(body, MAX_JSON_BYTES))
                    val version = json.getString("version").removePrefix("v").trim()
                    val notes = json.optString("notes", "")
                    val assets = json.optJSONObject("assets")

                    val chosenAsset = if (is64Bit && assets?.has("androidArm64") == true) {
                        assets.getJSONObject("androidArm64")
                    } else if (assets?.has("androidUniversal") == true) {
                        assets.getJSONObject("androidUniversal")
                    } else {
                        assets?.optJSONObject("androidApk")
                    }

                    if (chosenAsset != null) {
                        return UpdateInfo(
                            version = version,
                            notes = notes,
                            downloadUrl = chosenAsset.getString("url"),
                            sha256 = chosenAsset.optString("sha256", ""),
                            sizeBytes = chosenAsset.optLong("size", 0L)
                        )
                    }
                }
            }
        } catch (_: Exception) {
            // Fallback to GitHub Releases API
        }

        // Tier 2: GitHub Releases API fallback
        try {
            val apiReq = Request.Builder()
                .url(apiFallbackUrl)
                .header("Accept", "application/vnd.github.v3+json")
                .build()

            executeTrustedCall(apiReq).use { res ->
                val body = res.body
                if (res.isSuccessful && body != null) {
                    val json = JSONObject(readBoundedString(body, MAX_JSON_BYTES))
                    val tag = json.getString("tag_name").removePrefix("v").trim()
                    val notes = json.optString("body", "")
                    val assetsArray = json.optJSONArray("assets")

                    var downloadUrl = ""
                    var shaUrl = ""
                    var size = 0L

                    if (assetsArray != null) {
                        for (i in 0 until assetsArray.length()) {
                            val asset = assetsArray.getJSONObject(i)
                            val name = asset.getString("name")
                            if (name.endsWith(".apk", ignoreCase = true) && !name.endsWith(".sha256", ignoreCase = true)) {
                                if (is64Bit && name.contains("arm64-v8a", ignoreCase = true)) {
                                    downloadUrl = asset.getString("browser_download_url")
                                    size = asset.optLong("size", 0L)
                                } else if (downloadUrl.isBlank()) {
                                    downloadUrl = asset.getString("browser_download_url")
                                    size = asset.optLong("size", 0L)
                                }
                            }
                        }
                        if (downloadUrl.isNotBlank()) {
                            val expectedShaName = downloadUrl.substringAfterLast('/') + ".sha256"
                            for (i in 0 until assetsArray.length()) {
                                val asset = assetsArray.getJSONObject(i)
                                if (asset.getString("name") == expectedShaName) {
                                    shaUrl = asset.getString("browser_download_url")
                                    break
                                }
                            }
                        }
                    }

                    val sha256 = if (shaUrl.isNotBlank()) {
                        runCatching {
                            executeTrustedCall(Request.Builder().url(shaUrl).build()).use { shaRes ->
                                val shaBody = shaRes.body
                                if (shaRes.isSuccessful && shaBody != null) {
                                    readBoundedString(shaBody, MAX_SHA_BYTES)
                                        .trim()
                                        .split(Regex("\\s+"))
                                        .firstOrNull()
                                        .orEmpty()
                                } else ""
                            }
                        }.getOrDefault("")
                    } else ""

                    if (downloadUrl.isNotBlank() && sha256.isNotBlank()) {
                        return UpdateInfo(
                            version = tag,
                            notes = notes,
                            downloadUrl = downloadUrl,
                            sha256 = sha256,
                            sizeBytes = size
                        )
                    }
                }
            }
        } catch (_: Exception) {}

        return null
    }

    private fun isNewer(candidate: String, current: String): Boolean {
        val candParts = candidate.split("-")[0].split(".").map { it.toIntOrNull() ?: 0 }
        val currParts = current.split("-")[0].split(".").map { it.toIntOrNull() ?: 0 }

        for (i in 0 until maxOf(candParts.size, currParts.size)) {
            val c = candParts.getOrElse(i) { 0 }
            val cur = currParts.getOrElse(i) { 0 }
            if (c > cur) return true
            if (c < cur) return false
        }
        return false
    }

    companion object {
        private const val MAX_JSON_BYTES = 256 * 1024
        private const val MAX_SHA_BYTES = 4 * 1024
    }
}
