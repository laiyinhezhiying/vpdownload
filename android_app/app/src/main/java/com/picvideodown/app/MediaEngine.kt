package com.picvideodown.app

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.util.concurrent.TimeUnit

data class DownloadConfig(
    val mode: String = "auto",      // auto | video | audio | images
    val quality: String = "best",   // best | 1080p | 720p
    val cookieFile: File? = null,
    val proxy: String = ""
)

object MediaEngine {
    private val platformRules = listOf(
        "xiaohongshu" to listOf("xiaohongshu", "xhslink"),
        "weibo" to listOf("weibo", "t.cn"),
        "bilibili" to listOf("bilibili", "b23.tv", "bili2233"),
        "douyin" to listOf("douyin", "iesdouyin"),
        "kuaishou" to listOf("kuaishou", "chenzhongtech"),
        "x" to listOf("x.com", "twitter", "t.co"),
        "instagram" to listOf("instagram", "instagr.am")
    )

    val platformLabels = mapOf(
        "xiaohongshu" to "小红书",
        "weibo" to "微博",
        "bilibili" to "B站",
        "douyin" to "抖音",
        "kuaishou" to "快手",
        "x" to "X (Twitter)",
        "instagram" to "Instagram",
        "other" to "其他"
    )

    fun extractUrls(rawText: String): List<String> {
        val scheme = "https?" + "://"
        val regex = Regex(scheme + "[^\\s\"'<>，。！？、；：【】（）()]+")
        val seen = LinkedHashSet<String>()
        regex.findAll(rawText).forEach { match ->
            val cleaned = match.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '，', '。', '；', '：', '！', '？', '）', '】')
            if (cleaned.isNotBlank()) seen.add(cleaned)
        }
        return seen.toList()
    }

    fun detectPlatform(url: String): String {
        val host = try {
            URI(url).host?.lowercase() ?: url.lowercase()
        } catch (_: Exception) {
            url.lowercase()
        }
        for ((platform, keys) in platformRules) {
            if (keys.any { host.contains(it) }) return platform
        }
        return "other"
    }

    fun normalizeProxy(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if ("://" in trimmed) trimmed else "http" + "://" + trimmed
    }

    fun downloadOne(
        context: Context,
        url: String,
        config: DownloadConfig,
        processId: String,
        onProgress: (Float) -> Unit,
        onLog: (String) -> Unit
    ): Boolean {
        val platform = detectPlatform(url)
        val label = platformLabels[platform] ?: platform
        onLog("\n=== 开始处理 [$label] $url ===")

        val tempDir = File(context.cacheDir, "dl_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val ok = when (config.mode) {
                "images" -> downloadImagesFallback(url, platform, config, tempDir, onLog)
                "video", "audio" -> runYtDlp(url, config, tempDir, processId, onProgress, onLog)
                else -> {
                    val videoOk = runYtDlp(url, config, tempDir, processId, onProgress, onLog)
                    if (videoOk && tempDir.listFiles()?.isNotEmpty() == true) {
                        true
                    } else {
                        onLog("[切换] 未获取到视频流，尝试提取页面高清图片...")
                        downloadImagesFallback(url, platform, config, tempDir, onLog)
                    }
                }
            }

            if (!ok) {
                onLog("[失败] [$label] 下载失败。如遇登录墙，请导入 cookies.txt 或检查代理。")
                return false
            }

            val files = tempDir.listFiles()?.filter { it.isFile && it.length() > 0 } ?: emptyList()
            if (files.isEmpty()) {
                onLog("[失败] 未生成有效媒体文件。")
                return false
            }

            var savedCount = 0
            for (file in files) {
                if (exportToPublicDownloads(context, file, platform)) {
                    savedCount++
                    onLog("  已保存: Download/PicVideoDown/$platform/${file.name}")
                }
            }
            onLog("[完成] [$label] 共保存 $savedCount 个文件")
            return savedCount > 0
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun runYtDlp(
        url: String,
        config: DownloadConfig,
        tempDir: File,
        processId: String,
        onProgress: (Float) -> Unit,
        onLog: (String) -> Unit
    ): Boolean {
        return try {
            val request = YoutubeDLRequest(url)
            request.addOption("--no-warnings")
            request.addOption("--merge-output-format", "mp4")
            request.addOption("-o", File(tempDir, "%(uploader|unknown)s_%(title).50s_%(id)s.%(ext)s").absolutePath)

            if (config.mode == "audio") {
                request.addOption("-x")
                request.addOption("--audio-format", "mp3")
                request.addOption("--audio-quality", "0")
            } else {
                val fmt = when (config.quality) {
                    "1080p" -> "bv*[height<=1080]+ba/b[height<=1080]/best"
                    "720p" -> "bv*[height<=720]+ba/b[height<=720]/best"
                    else -> "bv*+ba/best"
                }
                request.addOption("-f", fmt)
            }

            val proxy = normalizeProxy(config.proxy)
            if (proxy.isNotEmpty()) {
                request.addOption("--proxy", proxy)
            }

            config.cookieFile?.takeIf { it.exists() && it.length() > 0 }?.let {
                request.addOption("--cookies", it.absolutePath)
            }

            onLog("[yt-dlp] 解析并下载中...")
            YoutubeDL.getInstance().execute(request, processId) { progress, _, line ->
                if (progress >= 0f) onProgress(progress)
                if (!line.isNullOrBlank()) onLog("  $line")
            }
            true
        } catch (e: Exception) {
            onLog("[yt-dlp] 未完成: ${e.message}")
            false
        }
    }

    private fun buildHttpClient(config: DownloadConfig): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)

        val proxyStr = normalizeProxy(config.proxy)
        if (proxyStr.isNotEmpty()) {
            try {
                val uri = URI(proxyStr)
                val host = uri.host
                val port = if (uri.port > 0) uri.port else 7890
                if (!host.isNullOrBlank()) {
                    val type = if (uri.scheme?.startsWith("socks") == true) Proxy.Type.SOCKS else Proxy.Type.HTTP
                    builder.proxy(Proxy(type, InetSocketAddress(host, port)))
                }
            } catch (_: Exception) {
            }
        }
        return builder.build()
    }

    private fun readCookieHeader(cookieFile: File?, targetUrl: String): String? {
        if (cookieFile == null || !cookieFile.exists()) return null
        val host = try {
            URI(targetUrl).host?.lowercase() ?: ""
        } catch (_: Exception) {
            ""
        }
        val pairs = mutableListOf<String>()
        cookieFile.forEachLine { line ->
            val t = line.trim()
            if (t.isNotEmpty() && !t.startsWith("#")) {
                val parts = t.split('\t')
                if (parts.size >= 7) {
                    val domain = parts[0].trimStart('.').lowercase()
                    if (host.isEmpty() || host.endsWith(domain)) {
                        pairs.add("${parts[5]}=${parts[6]}")
                    }
                }
            }
        }
        return if (pairs.isNotEmpty()) pairs.joinToString("; ") else null
    }

    private fun downloadImagesFallback(
        url: String,
        platform: String,
        config: DownloadConfig,
        tempDir: File,
        onLog: (String) -> Unit
    ): Boolean {
        return try {
            val client = buildHttpClient(config)
            val reqBuilder = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
                )
            readCookieHeader(config.cookieFile, url)?.let { reqBuilder.header("Cookie", it) }

            val html = client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    onLog("[图集提取] 页面返回状态码 ${resp.code}")
                    return false
                }
                resp.body?.string() ?: ""
            }

            val imgUrls = LinkedHashSet<String>()
            val scheme = "https?" + "://"

            // 1. 提取小红书 / 通用 JSON 中的高清图链
            val jsonImgRegex = Regex("\"(?:urlDefault|urlPre|large_url|display_url|media_url_https)\"\\s*:\\s*\"(" + scheme + "[^\"]+)\"")
            jsonImgRegex.findAll(html).forEach { m ->
                val raw = m.groupValues[1].replace("\\u002F", "/").replace("\\/", "/")
                imgUrls.add(raw)
            }

            // 2. 提取 OpenGraph og:image 作为兜底
            if (imgUrls.isEmpty()) {
                val ogRegex = Regex("<meta[^>]+property=[\"']og:image[\"'][^>]+content=[\"'](" + scheme + "[^\"']+)[\"']", RegexOption.IGNORE_CASE)
                ogRegex.findAll(html).forEach { m ->
                    imgUrls.add(m.groupValues[1].replace("&amp;", "&"))
                }
            }

            if (imgUrls.isEmpty()) {
                onLog("[图集提取] 未在页面中发现可直接下载的图片（可能需要登录 Cookies）。")
                return false
            }

            onLog("[图集提取] 发现 ${imgUrls.size} 张图片，开始下载...")
            var index = 1
            for (imgUrl in imgUrls) {
                val imgReq = Request.Builder()
                    .url(imgUrl)
                    .header("Referer", url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                    .build()
                client.newCall(imgReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val contentType = resp.header("Content-Type") ?: "image/jpeg"
                        val ext = when {
                            contentType.contains("png") -> "png"
                            contentType.contains("webp") -> "webp"
                            contentType.contains("gif") -> "gif"
                            else -> "jpg"
                        }
                        val outFile = File(tempDir, "${platform}_${System.currentTimeMillis()}_${index}.$ext")
                        resp.body?.byteStream()?.use { input ->
                            outFile.outputStream().use { output -> input.copyTo(output) }
                        }
                        index++
                    }
                }
            }
            index > 1
        } catch (e: Exception) {
            onLog("[图集提取] 异常: ${e.message}")
            false
        }
    }

    private fun exportToPublicDownloads(context: Context, source: File, platform: String): Boolean {
        val mime = guessMimeType(source.name)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, source.name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/PicVideoDown/$platform")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "PicVideoDown/$platform"
            ).apply { mkdirs() }
            val dest = File(dir, source.name)
            source.copyTo(dest, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mime), null)
            true
        }
    }

    private fun guessMimeType(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "jpg", "jpeg" -> "image/jpeg"
            else -> "application/octet-stream"
        }
    }
}
