package com.filex.app.core.update

import android.content.Context
import com.filex.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * Update reminder. Once a day at most, and only while filex is open, it reads the newest release from GitHub.
 * Only the version number and its notes are fetched; no ID, no account and nothing about the phone or its files
 * is sent. The user can turn it off (Settings → About), and it stays off until they've seen that choice once.
 */
object Updates {
    const val REPO = "abdulw2840/filex"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases/latest"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val DAY = 24L * 60 * 60 * 1000

    data class Release(
        val version: String,
        val page: String,
        val apkUrl: String?,
        val apkSize: Long,
        val notes: String,
        val publishedAt: String,
        /** What the APK's contents add up to, as GitHub worked it out. */
        val sha256: String? = null,
    )

    sealed interface Result {
        data class Newer(val release: Release) : Result
        data class UpToDate(val latest: String) : Result
        data class Failed(val reason: String) : Result
    }

    private fun prefs(c: Context) = c.getSharedPreferences("updates", Context.MODE_PRIVATE)

    private val _available = MutableStateFlow<Release?>(null)
    /** A release newer than this build, from the last successful check (null = none known). */
    val available: StateFlow<Release?> = _available.asStateFlow()

    fun autoCheck(c: Context) = prefs(c).getBoolean("auto", true)
    fun setAutoCheck(c: Context, on: Boolean) = prefs(c).edit().putBoolean("auto", on).apply()

    /** The user has seen the "update reminders" choice (no automatic check happens before that). */
    fun choiceShown(c: Context) = prefs(c).getBoolean("asked", false)
    fun markChoiceShown(c: Context) = prefs(c).edit().putBoolean("asked", true).apply()

    fun lastCheck(c: Context) = prefs(c).getLong("lastCheck", 0L)

    /** The version the user answered "Later" to: it doesn't pop up again, but stays visible in Settings and the side menu. */
    fun postponed(c: Context) = prefs(c).getString("postponed", null)
    fun postpone(c: Context, version: String) = prefs(c).edit().putString("postponed", version).apply()

    /** Restores what the last check found (no network). */
    fun load(c: Context) {
        val saved = prefs(c).getString("latest", null) ?: return
        val r = runCatching { parse(JSONObject(saved)) }.getOrNull() ?: return
        _available.value = r.takeIf { isNewer(it.version) }
    }

    /** Checks now if reminders are on, the choice was shown, and the last check is a day old. */
    suspend fun checkIfDue(c: Context) {
        load(c)
        if (!choiceShown(c) || !autoCheck(c)) return
        val last = lastCheck(c)
        val now = System.currentTimeMillis()
        if (now - last in 0 until DAY) return
        check(c)
    }

    /** Asks GitHub for the newest release. Never throws. */
    suspend fun check(c: Context): Result = withContext(Dispatchers.IO) {
        val conn = runCatching { URL(API).openConnection() as HttpURLConnection }.getOrElse { return@withContext Result.Failed("Couldn't start the check") }
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "filex-update-check")
            when (val code = conn.responseCode) {
                200 -> Unit
                403, 429 -> return@withContext Result.Failed("GitHub is busy right now. Try again later.")
                404 -> return@withContext Result.Failed("No release found on GitHub")
                else -> return@withContext Result.Failed("GitHub answered with error $code")
            }
            val body = conn.inputStream.use { input ->
                val buf = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    buf.write(chunk, 0, n)
                    if (buf.size() > 2 * 1024 * 1024) throw IOException("The answer from GitHub was too large")
                }
                buf.toString(Charsets.UTF_8.name())
            }
            val json = JSONObject(body)
            val release = parse(json) ?: return@withContext Result.Failed("GitHub's answer had no version number")
            prefs(c).edit().putLong("lastCheck", System.currentTimeMillis()).putString("latest", trimmed(json).toString()).apply()
            if (isNewer(release.version)) {
                _available.value = release
                Result.Newer(release)
            } else {
                _available.value = null
                Result.UpToDate(release.version)
            }
        } catch (e: UnknownHostException) {
            Result.Failed("No internet connection")
        } catch (e: SocketTimeoutException) {
            Result.Failed("GitHub didn't answer in time")
        } catch (e: javax.net.ssl.SSLException) {
            Result.Failed("The secure connection failed. Check the phone's date and time")
        } catch (e: IOException) {
            Result.Failed(e.message ?: "Network error")
        } catch (e: org.json.JSONException) {
            Result.Failed("GitHub's answer couldn't be read")
        } finally {
            conn.disconnect()
        }
    }

    /** Keeps only what filex shows, so the saved copy stays small. */
    private fun trimmed(j: JSONObject): JSONObject {
        val out = JSONObject()
        for (k in listOf("tag_name", "html_url", "body", "published_at")) if (j.has(k)) out.put(k, j.opt(k))
        val apk = apkAsset(j)
        if (apk != null) out.put("assets", org.json.JSONArray().put(apk))
        return out
    }

    private fun apkAsset(j: JSONObject): JSONObject? {
        val assets = j.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                return JSONObject().put("name", a.optString("name")).put("browser_download_url", a.optString("browser_download_url")).put("size", a.optLong("size")).put("digest", a.optString("digest"))
            }
        }
        return null
    }

    internal fun parse(j: JSONObject): Release? {
        val tag = j.optString("tag_name").trim().removePrefix("v").removePrefix("V")
        if (tag.isEmpty() || !tag.first().isDigit()) return null
        val apk = apkAsset(j)
        val url = apk?.optString("browser_download_url")?.takeIf { it.startsWith(RELEASES_PAGE.substringBefore("/releases") + "/releases/download/") }
        return Release(
            version = tag,
            page = j.optString("html_url").takeIf { it.startsWith("https://github.com/") } ?: RELEASES_PAGE,
            apkUrl = url,
            apkSize = apk?.optLong("size") ?: 0L,
            notes = j.optString("body"),
            publishedAt = j.optString("published_at"),
            sha256 = apk?.optString("digest")?.lowercase()?.removePrefix("sha256:")?.takeIf { it.matches(Regex("[0-9a-f]{64}")) },
        )
    }

    /** True if [remote] (e.g. "0.1.191") is a later version than [local]. */
    fun isNewer(remote: String, local: String = BuildConfig.VERSION_NAME): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split('.', '-', '+').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val a = parts(remote)
        val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** One line of release notes, ready to show: a heading, a bullet point or plain text. */
    data class NoteLine(val text: String, val kind: Kind) {
        enum class Kind { HEADING, BULLET, TEXT }
    }

    /** The release notes as short plain lines: markdown marks and links are removed, headings and bullets kept. */
    fun noteLines(notes: String, max: Int = 14): List<NoteLine> =
        notes.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("<!--") }
            .map { line ->
                val bullet = line.startsWith("- ") || line.startsWith("* ")
                val heading = !bullet && (line.startsWith("#") || (line.length > 4 && line.startsWith("**") && line.endsWith("**")))
                val raw = when {
                    bullet -> line.drop(2)
                    heading -> line.trimStart('#', ' ')
                    else -> line
                }
                val text = raw.replace("**", "").replace("__", "").replace("`", "")
                    .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
                NoteLine(text, if (bullet) NoteLine.Kind.BULLET else if (heading) NoteLine.Kind.HEADING else NoteLine.Kind.TEXT)
            }
            .take(max)
            .toList()
}
