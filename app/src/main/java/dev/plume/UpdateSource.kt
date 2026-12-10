package dev.plume

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Where the newest GrowQuiz comes from: the project's GitHub releases, read directly.
 *
 * The old update host (mylinux, behind BuildConfig.UPDATE_BASE) mirrored GitHub only every three
 * hours and existed for this one job; the question bank and the voice packs still use it, but the
 * app update no longer waits for the mirror. Networks that cannot reach github.com (common in
 * mainland China) fall back to a short list of download accelerators, tried in order for both the
 * version check and the download itself. Accelerators are third-party services and may be slow or
 * gone at any time; a tampered APK is not a risk they introduce, because Android refuses to install
 * an update not signed with the same key as the running app.
 */
object UpdateSource {
    const val REPO = "1zzzzzlll/GrowQuizLauncher"

    /** Plain prefixes: the full GitHub URL is appended. Order = preference; the first that answers wins. */
    val PROXIES = listOf(
        "https://ghfast.top/",
        "https://gh-proxy.com/",
        "https://github.moeyy.xyz/",
    )

    data class Latest(val version: String, val url: String)

    private const val USER_AGENT = "GrowQuiz-Update"
    private const val CONNECT_MS = 10_000
    private const val READ_MS = 15_000
    private const val DOWNLOAD_CONNECT_MS = 12_000
    private const val DOWNLOAD_READ_MS = 30_000

    fun apiUrl() = "https://api.github.com/repos/$REPO/releases/latest"

    fun atomUrl() = "https://github.com/$REPO/releases.atom"

    /** The asset publish_update.py uploads: one fixed name per tag. */
    fun releaseUrl(version: String) = "https://github.com/$REPO/releases/download/v$version/GrowQuiz-v$version.apk"

    /** The direct URL first, then the same URL through every accelerator. */
    fun downloadCandidates(url: String): List<String> = listOf(url) + PROXIES.map { it + url }

    /**
     * GitHub's release JSON names the tag and every asset; the APK asset (or the standard file name
     * for that tag) becomes the download URL. Null when the payload names no usable version.
     */
    fun parseApi(json: String): Latest? {
        val root = try {
            JSONObject(json)
        } catch (_: Exception) {
            return null
        }
        val version = normalize(root.optString("tag_name")) ?: return null
        val assets = root.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                if (!asset.optString("name").endsWith(".apk", ignoreCase = true)) continue
                val url = asset.optString("browser_download_url")
                if (url.startsWith("https://")) return Latest(version, url)
            }
        }
        return Latest(version, releaseUrl(version))
    }

    /**
     * The releases feed lists the newest release first; its tag link (or the entry title) carries
     * the version. The feed needs no API token and no rate budget.
     */
    fun parseAtom(xml: String): String? {
        val start = xml.indexOf("<entry>").takeIf { it >= 0 } ?: return null
        val end = xml.indexOf("</entry>", start).takeIf { it > start } ?: xml.length
        val entry = xml.substring(start, end)
        Regex("releases/tag/([^\"<]+)").find(entry)?.groupValues?.get(1)?.let { return normalize(it) }
        Regex("<title>([^<]+)</title>").find(entry)?.groupValues?.get(1)?.let { return normalize(it) }
        return null
    }

    /** Strips the "v" a tag carries; null unless the rest looks like a version this app compares. */
    private fun normalize(tag: String): String? {
        val version = tag.trim().removePrefix("v").removePrefix("V")
        return version.takeIf { it.matches(Regex("\\d+(\\.\\d+){1,2}")) }
    }

    /**
     * The newest release, from GitHub directly or through an accelerator. Throws when every route
     * fails, so the caller records one failed check and lets the next one retry.
     */
    fun fetchLatest(): Latest {
        val routes = ArrayList<Pair<String, (String) -> Latest?>>()
        routes += apiUrl() to ::parseApi
        routes += atomUrl() to { xml -> parseAtom(xml)?.let { Latest(it, releaseUrl(it)) } }
        for (proxy in PROXIES) {
            routes += (proxy + apiUrl()) to ::parseApi
            routes += (proxy + atomUrl()) to { xml -> parseAtom(xml)?.let { Latest(it, releaseUrl(it)) } }
        }
        var last: Exception? = null
        for ((url, parse) in routes) {
            try {
                parse(fetchText(url))?.let { return it }
            } catch (e: Exception) {
                last = e
            }
        }
        throw IOException("no update source answered (${last?.message ?: "unexpected payload"})")
    }

    /**
     * Downloads [url] into [dest], trying the direct URL and then every accelerator; returns
     * "direct" or the host of the accelerator that worked.
     */
    fun download(url: String, dest: File): String {
        var last: Exception? = null
        for (candidate in downloadCandidates(url)) {
            try {
                fetchToFile(candidate, dest)
                return if (candidate == url) "direct" else candidate.removeSuffix(url).substringAfter("://").substringBefore('/')
            } catch (e: Exception) {
                last = e
            }
        }
        throw IOException("all download routes failed (${last?.message ?: "unknown"})")
    }

    private fun fetchText(url: String): String = open(url, CONNECT_MS, READ_MS).use { input ->
        input.readBytes().decodeToString()
    }

    /** Writes to a ".part" sibling first, so a dropped connection never leaves a half APK behind. */
    private fun fetchToFile(url: String, dest: File) {
        val tmp = File(dest.path + ".part")
        tmp.delete()
        open(url, DOWNLOAD_CONNECT_MS, DOWNLOAD_READ_MS).use { input ->
            tmp.outputStream().use { out -> input.copyTo(out) }
        }
        if (!tmp.renameTo(dest)) {
            dest.writeBytes(tmp.readBytes())
            tmp.delete()
        }
    }

    private fun open(url: String, connectMs: Int, readMs: Int): java.io.InputStream {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectMs
            readTimeout = readMs
            // GitHub answers 403 without a User-Agent; accelerators pass it through.
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/vnd.github+json, application/atom+xml, */*")
        }
        val code = try {
            conn.responseCode
        } catch (e: Exception) {
            conn.disconnect()
            throw e
        }
        if (code !in 200..299) {
            conn.disconnect()
            throw IOException("http $code from ${conn.url?.host}")
        }
        return conn.inputStream
    }
}