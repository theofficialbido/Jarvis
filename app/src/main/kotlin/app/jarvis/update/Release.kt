package app.jarvis.update

import org.json.JSONObject

/** The latest GitHub release: version, notes and the APK asset to download. */
data class Release(
    val version: String,
    val name: String,
    val notes: String,
    val pageUrl: String,
    val apkUrl: String,
    val apkSize: Long,
) {
    fun toJson(): String = JSONObject()
        .put("version", version).put("name", name).put("notes", notes)
        .put("pageUrl", pageUrl).put("apkUrl", apkUrl).put("apkSize", apkSize).toString()

    companion object {
        /** Far above any real build; stops a broken or hostile answer from filling the phone. */
        const val MAX_APK = 300L * 1024 * 1024

        fun fromJson(json: String): Release? = runCatching {
            val o = JSONObject(json)
            Release(o.getString("version"), o.optString("name"), o.optString("notes"), o.optString("pageUrl"),
                o.getString("apkUrl"), o.optLong("apkSize"))
        }.getOrNull()

        /** Parses the `releases/latest` response. Returns null for drafts, pre-releases, odd version names or releases without a usable APK. */
        fun parse(json: String): Release? = runCatching {
            val o = JSONObject(json)
            if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
            val tag = o.getString("tag_name").trim().removePrefix("v").removePrefix("V")
            if (!tag.matches(Regex("\\d+(\\.\\d+){0,3}([-+][0-9A-Za-z.-]+)?"))) return null
            val assets = o.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                    if (!a.getString("browser_download_url").startsWith("https://") || a.optLong("size") !in 1..MAX_APK) return null
                    return Release(tag, o.optString("name"), o.optString("body"), o.optString("html_url"),
                        a.getString("browser_download_url"), a.optLong("size"))
                }
            }
            null
        }.getOrNull()
    }
}

object Versions {
    /** Drops a leading v and any suffix such as -debug or +build. */
    fun clean(v: String): String = v.trim().removePrefix("v").removePrefix("V").takeWhile { it != '-' && it != '+' && !it.isWhitespace() }

    private fun parts(v: String) = clean(v).split('.').map { it.toIntOrNull() ?: 0 }

    /** Numeric, per dot-separated part: 1.9 < 1.10, and 1.0.0 == 1.0. */
    fun compare(a: String, b: String): Int {
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    fun isNewer(candidate: String, installed: String) = compare(candidate, installed) > 0
}
