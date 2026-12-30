package dev.ztnet.mobile.update

import dev.ztnet.mobile.net.arr
import dev.ztnet.mobile.net.obj
import dev.ztnet.mobile.net.str
import kotlinx.serialization.json.Json

/** Una release pubblicata su GitHub con un APK allegato. */
data class Release(val version: String, val notes: String, val apkUrl: String) {
    fun isNewerThan(current: String): Boolean {
        val a = numbers(version) ?: return false
        val b = numbers(current) ?: return false
        for (i in 0..2) if (a[i] != b[i]) return a[i] > b[i]
        return false
    }

    companion object {
        private val VERSION = Regex("""v?(\d{1,4})\.(\d{1,4})\.(\d{1,4})""")

        private fun numbers(text: String): List<Int>? =
            VERSION.matchEntire(text.trim())?.groupValues?.drop(1)?.map(String::toInt)

        /** Risposta di `releases/latest`. Null se l'etichetta non è vX.Y.Z o manca l'APK. */
        fun parse(body: String, allowHttp: Boolean): Release? {
            val o = runCatching { Json.parseToJsonElement(body) }.getOrNull().obj()
            val tag = o.str("tag_name")?.takeIf { numbers(it) != null } ?: return null
            val url = o["assets"].arr().map { it.obj() }
                .firstOrNull { it.str("name").orEmpty().endsWith(".apk", ignoreCase = true) }
                ?.str("browser_download_url") ?: return null
            if (!url.startsWith("https://") && !allowHttp) return null
            return Release(tag.trim().removePrefix("v"), o.str("body").orEmpty().trim(), url)
        }
    }
}
