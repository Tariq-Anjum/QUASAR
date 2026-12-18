package dev.localnotes.core.update

import java.net.URL
import java.util.Locale

object UpdateRules {
    fun canCheck(lastAttempt: Long?, finished: Boolean, now: Long): Boolean =
        !finished && (lastAttempt == null || now - lastAttempt >= 120_000L)

    /** "v1.4.0" is newer than "1.3.9"; anything unreadable is not. */
    fun newer(latest: String, mine: String): Boolean {
        val shape = Regex("\\d{1,6}(\\.\\d{1,6}){0,4}")
        val l = latest.removePrefix("v").removePrefix("V")
        if (!shape.matches(l) || !shape.matches(mine)) return false
        val a = l.split('.').map { it.toInt() }
        val b = mine.split('.').map { it.toInt() }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** The release notes' first lines, without Markdown signs, short enough for a dialog. */
    fun notes(body: String): String {
        val out = StringBuilder()
        for (line in body.split(Regex("\\r?\\n"))) {
            val plain = line.replace(Regex("[#*_`>]"), "").replaceFirst(Regex("^\\s*[-+]\\s+"), "").trim()
            if (plain.isEmpty()) continue
            if (out.isNotEmpty()) out.append('\n')
            out.append(plain)
            if (out.length > 400) return out.substring(0, 397) + "\u2026"
        }
        return out.toString()
    }

    /** The hash listed for a file in a SHA256SUMS text, or null. */
    fun hashFor(sums: String, name: String): String? {
        for (line in sums.split('\n')) {
            val part = line.trim().split(Regex("\\s+\\*?"))
            if (part.size == 2 && part[1] == name && part[0].matches(Regex("[0-9a-fA-F]{64}"))) return part[0].lowercase(Locale.ROOT)
        }
        return null
    }

    /** Only GitHub, only https: the download link leads on to GitHub's file server. */
    fun trusted(url: URL): Boolean {
        val host = url.host.lowercase(Locale.ROOT)
        return url.protocol == "https" && url.userInfo == null && url.port in listOf(-1, 443) &&
            (host == "github.com" || host == "api.github.com" || host.endsWith(".githubusercontent.com"))
    }

}
