package com.abdownloadmanager.android.pages.browser

import android.webkit.CookieManager
import android.webkit.WebView
import org.json.JSONArray
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Headers.Companion.toHeaders
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

enum class SniffKind { Video, Stream, Audio, App, Archive, Document, Subtitle, File }

data class SniffedItem(
    val url: String,
    val kind: SniffKind,
    val headers: Map<String, String>,
    val page: String?,
    val title: String?,
    val size: Long? = null,
    val label: String? = null,
)

private val extensionKinds: Map<String, SniffKind> = listOf(
    SniffKind.Video to "mp4 mkv webm avi mov 3gp wmv flv mpeg mpg m4v",
    SniffKind.Stream to "m3u8",
    SniffKind.Audio to "mp3 aac m4a wav flac ogg wma amr opus",
    SniffKind.App to "apk apks apkm xapk exe msi deb rpm jar",
    SniffKind.Archive to "zip rar 7z tar gz bz2 xz iso",
    SniffKind.Document to "pdf doc docx xls xlsx ppt pptx odt epub mobi torrent",
    SniffKind.Subtitle to "srt ass vtt",
).flatMap { (kind, list) -> list.split(' ').map { it to kind } }.toMap()

// stream chunks: listing them would bury the real video
private val segmentExtensions = setOf("ts", "m4s")

private fun extensionOf(url: String): String =
    url.substringBefore('#').substringBefore('?')
        .substringAfterLast('/')
        .substringAfterLast('.', "")
        .lowercase()

private fun kindFromContentType(type: String?, disposition: String?): SniffKind? {
    val t = type?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    return when {
        t == "video/mp2t" || t == "video/iso.segment" -> null
        "mpegurl" in t -> SniffKind.Stream
        t.startsWith("video/") -> SniffKind.Video
        t.startsWith("audio/") -> SniffKind.Audio
        t == "application/vnd.android.package-archive" -> SniffKind.App
        t == "application/pdf" -> SniffKind.Document
        t == "application/zip" || "rar" in t || "7z" in t -> SniffKind.Archive
        disposition?.startsWith("attachment", ignoreCase = true) == true -> SniffKind.File
        else -> null
    }
}

// Headers that would make the downloader fetch only a piece of the file
private val partialRequestHeaders =
    setOf("range", "if-range", "if-none-match", "if-modified-since", "accept-encoding")

fun Map<String, String>.withoutPartialRequestHeaders(): Map<String, String> =
    filterKeys { it.lowercase() !in partialRequestHeaders }

private const val MAX_ITEMS_PER_TAB = 300

private const val PAGE_SCAN_SCRIPT = """
(function(){
  var found = [];
  function add(u, hint) { if (u && /^https?:/i.test(u) && found.length < 3000) found.push([u, hint]); }
  document.querySelectorAll('video, video source').forEach(function(e){ add(e.currentSrc || e.src, 'video'); });
  document.querySelectorAll('audio, audio source').forEach(function(e){ add(e.currentSrc || e.src, 'audio'); });
  document.querySelectorAll('a[href]').forEach(function(e){ add(e.href, 'link'); });
  performance.getEntriesByType('resource').forEach(function(e){ add(e.name, 'resource'); });
  return found;
})()
"""

/** Collects downloadable links seen by each browser tab. */
class MediaSniffer(
    private val scope: CoroutineScope,
) {
    private val _items = MutableStateFlow<Map<String, List<SniffedItem>>>(emptyMap())
    val items = _items.asStateFlow()

    private val probed = ConcurrentHashMap.newKeySet<String>()

    // shortcut: ignores the app's proxy settings, reuse the downloader client if a proxy is needed
    private val client = OkHttpClient()

    fun onRequest(tabId: String, url: String, headers: Map<String, String>, page: String?, title: String?) {
        if (!url.startsWith("http", ignoreCase = true)) return
        val extension = extensionOf(url)
        if (extension in segmentExtensions) return
        val kind = extensionKinds[extension]
        // media players send Range; with no extension, ask the server what it is
        val mayBeMedia = headers.keys.any { it.equals("Range", ignoreCase = true) }
        if (kind == null && !mayBeMedia) return
        val item = SniffedItem(url, kind ?: SniffKind.File, prepare(url, headers, page), page, title)
        if (kind != null) add(tabId, item) else probe(tabId, item)
    }

    /** A link found in the page itself. [hint] is video, audio, link or resource. */
    fun onPageElement(
        tabId: String,
        url: String,
        hint: String,
        userAgent: String,
        page: String?,
        title: String?,
    ) {
        val extension = extensionOf(url)
        if (extension in segmentExtensions) return
        val kind = extensionKinds[extension] ?: when (hint) {
            "video" -> SniffKind.Video
            "audio" -> SniffKind.Audio
            else -> return
        }
        val headers = prepare(url, mapOf("User-Agent" to userAgent), page)
        add(tabId, SniffedItem(url, kind, headers, page, title))
    }

    /** Reads video/audio elements, links and loaded resources out of the page. */
    fun scanPage(webView: WebView, tabId: String) {
        webView.evaluateJavascript(PAGE_SCAN_SCRIPT) { result ->
            runCatching {
                val found = JSONArray(result)
                val userAgent = webView.settings.userAgentString
                for (i in 0 until found.length()) {
                    val pair = found.getJSONArray(i)
                    onPageElement(
                        tabId, pair.getString(0), pair.getString(1),
                        userAgent, webView.url, webView.title,
                    )
                }
            }
        }
    }

    fun clear(tabId: String) {
        _items.update { it - tabId }
        probed.removeAll { it.startsWith("$tabId|") }
    }

    /**
     * Replaces an HLS master playlist with one entry per quality.
     * Returns false if there is nothing to choose, so the link can be downloaded directly.
     */
    suspend fun expandStream(tabId: String, item: SniffedItem): Boolean {
        if (item.label != null) return false
        val variants = withContext(Dispatchers.IO) {
            runCatching {
                client.newCall(request(item)).execute().use { response ->
                    val text = response.peekBody(2L * 1024 * 1024).string()
                    parseMaster(text, response.request.url.toString(), item)
                }
            }.getOrDefault(emptyList())
        }
        if (variants.isEmpty()) return false
        _items.update { all ->
            val list = all[tabId].orEmpty()
            val urls = variants.map { it.url }.toSet() + item.url
            all + (tabId to variants + list.filterNot { it.url in urls })
        }
        return true
    }

    private fun parseMaster(text: String, baseUrl: String, source: SniffedItem): List<SniffedItem> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        fun resolve(link: String) = URL(URL(baseUrl), link).toString()
        fun attribute(line: String, name: String) =
            Regex("[:,]$name=(\"[^\"]*\"|[^,]*)").find(line)?.groupValues?.get(1)?.trim('"')

        val result = mutableListOf<SniffedItem>()
        lines.forEachIndexed { index, line ->
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                val link = lines.drop(index + 1).firstOrNull { !it.startsWith("#") } ?: return@forEachIndexed
                val label = attribute(line, "RESOLUTION")
                    ?: attribute(line, "BANDWIDTH")?.toLongOrNull()?.let { "${it / 1000} kbps" }
                    ?: "Stream"
                result += source.copy(url = resolve(link), label = label)
            } else if (line.startsWith("#EXT-X-MEDIA") && attribute(line, "TYPE") == "AUDIO") {
                val link = attribute(line, "URI") ?: return@forEachIndexed
                result += source.copy(url = resolve(link), label = "Audio only ${attribute(line, "NAME").orEmpty()}")
            }
        }
        return result.distinctBy { it.url }
    }

    private fun prepare(url: String, headers: Map<String, String>, page: String?): Map<String, String> {
        val result = headers.withoutPartialRequestHeaders().toMutableMap()
        CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }?.let { result["Cookie"] = it }
        if (page != null && page.startsWith("http") && result.keys.none { it.equals("Referer", true) }) {
            result["Referer"] = page
        }
        return result
    }

    private fun request(item: SniffedItem, extra: Map<String, String> = emptyMap()): Request =
        Request.Builder().url(item.url).headers((item.headers + extra).toHeaders()).build()

    private fun probe(tabId: String, item: SniffedItem) {
        if (!probed.add("$tabId|${item.url}")) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                client.newCall(request(item, mapOf("Range" to "bytes=0-0"))).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val kind = kindFromContentType(
                        response.header("Content-Type"),
                        response.header("Content-Disposition"),
                    ) ?: return@use
                    val size = response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                    add(tabId, item.copy(kind = kind, size = size))
                }
            }
        }
    }

    private fun add(tabId: String, item: SniffedItem) {
        _items.update { all ->
            val list = all[tabId].orEmpty()
            if (list.size >= MAX_ITEMS_PER_TAB || list.any { it.url == item.url }) all
            else all + (tabId to list + item)
        }
    }
}
