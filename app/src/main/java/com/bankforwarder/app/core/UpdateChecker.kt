package com.bankforwarder.app.core

/**
 * Update-availability check against the GitHub "latest release" feed of
 * the app repo. Pure Kotlin: the app ships no JSON library (it serialises
 * payloads by hand), so parsing here is targeted string extraction of the
 * few fields it needs — unit-testable on the JVM.
 *
 * NOTE: the GitHub API only serves private-repo releases to
 * authenticated calls. If the repo stays private this feed answers 404
 * and the check quietly reports "no response" — point [FEED_URL] at any
 * endpoint returning the same JSON shape (tag_name / assets /
 * browser_download_url) to use a different host.
 */
object UpdateChecker {

    /** Feed endpoint: latest GitHub release of the app repo. */
    const val FEED_URL =
        "https://api.github.com/repos/ryanowlops/NoticationBank/releases/latest"

    data class UpdateInfo(
        /** Version without the leading "v", e.g. "1.2.0". */
        val version: String,
        /** Direct .apk asset download URL, when the release has one. */
        val apkUrl: String?,
        /** Release page URL (fallback when there is no .apk asset). */
        val pageUrl: String?,
    )

    /** Parse a latest-release JSON body; null when it has no usable tag. */
    fun parseLatestRelease(json: String): UpdateInfo? {
        val tag = extractString(json, "tag_name") ?: return null
        val version = tag.removePrefix("v").removePrefix("V").trim()
        if (version.isBlank()) return null
        return UpdateInfo(
            version = version,
            apkUrl = extractApkUrl(json),
            // First "html_url" in the payload is the release's own page
            // (it precedes the author's in the API response).
            pageUrl = extractString(json, "html_url"),
        )
    }

    /** True when [candidate] is a strictly newer dotted version. */
    fun isNewer(candidate: String, current: String): Boolean =
        compareVersions(candidate, current) > 0

    /** Numeric dotted-version compare ("1.10.0" > "1.9.0"); "v" prefix ok. */
    fun compareVersions(candidate: String, current: String): Int {
        val a = candidate.removePrefix("v").removePrefix("V").split('.')
        val b = current.removePrefix("v").removePrefix("V").split('.')
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrNull(i)?.trim()?.toIntOrNull() ?: 0
            val y = b.getOrNull(i)?.trim()?.toIntOrNull() ?: 0
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    /** Value of the first `"key": "…"` string field, or null. */
    private fun extractString(json: String, key: String): String? {
        val needle = "\"$key\""
        val at = json.indexOf(needle)
        if (at < 0) return null
        val colon = json.indexOf(':', at + needle.length)
        if (colon < 0) return null
        val open = json.indexOf('"', colon)
        if (open < 0) return null
        val close = json.indexOf('"', open + 1)
        if (close < 0) return null
        return json.substring(open + 1, close)
    }

    /** browser_download_url of the first asset whose URL ends in .apk. */
    private fun extractApkUrl(json: String): String? {
        var from = 0
        while (true) {
            val at = json.indexOf("\"browser_download_url\"", from)
            if (at < 0) return null
            val colon = json.indexOf(':', at)
            if (colon < 0) return null
            val open = json.indexOf('"', colon)
            if (open < 0) return null
            val close = json.indexOf('"', open + 1)
            if (close < 0) return null
            val url = json.substring(open + 1, close)
            if (url.endsWith(".apk")) return url
            from = close + 1
        }
    }
}
