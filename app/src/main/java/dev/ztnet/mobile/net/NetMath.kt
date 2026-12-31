package dev.ztnet.mobile.net

/** Controlli sugli indirizzi, fatti prima di mandare una modifica al controller. */
object NetMath {
    private val nodeId = Regex("^[0-9a-f]{10}$")
    private val networkId = Regex("^[0-9a-f]{16}$")
    private val domain = Regex("^(?=.{1,253}$)([a-zA-Z0-9_]([a-zA-Z0-9_-]{0,61}[a-zA-Z0-9])?)(\\.[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)*$")

    fun isNodeId(s: String) = nodeId.matches(s)

    fun isNetworkId(s: String) = networkId.matches(s)

    fun isDomain(s: String) = domain.matches(s)

    fun isIpv4(s: String): Boolean = parseIpv4(s) != null

    fun parseIpv4(s: String): Long? {
        val parts = s.split('.')
        if (parts.size != 4) return null
        var out = 0L
        for (p in parts) {
            if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
            if (p.length > 1 && p[0] == '0') return null
            val n = p.toInt()
            if (n > 255) return null
            out = out * 256 + n
        }
        return out
    }

    fun isIpv6(s: String): Boolean {
        if (s.count { it == ':' } < 2 || s.contains(":::")) return false
        val halves = s.split("::")
        if (halves.size > 2) return false
        var groups = 0
        for ((index, half) in halves.withIndex()) {
            if (half.isEmpty()) continue
            val parts = half.split(':')
            for ((i, p) in parts.withIndex()) {
                val lastOfAll = index == halves.lastIndex && i == parts.lastIndex
                if (lastOfAll && p.contains('.')) {
                    if (!isIpv4(p)) return false
                    groups += 2
                } else {
                    if (p.isEmpty() || p.length > 4 || !p.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return false
                    groups++
                }
            }
        }
        return if (halves.size == 2) groups < 8 else groups == 8
    }

    fun isIp(s: String) = isIpv4(s) || isIpv6(s)

    fun isCidr(s: String): Boolean {
        val slash = s.indexOf('/')
        if (slash < 0) return false
        val bits = s.substring(slash + 1).takeIf { it.length in 1..3 && it.all(Char::isDigit) }?.toInt() ?: return false
        val ip = s.substring(0, slash)
        return (isIpv4(ip) && bits <= 32) || (isIpv6(ip) && bits <= 128)
    }

    /** Intervallo valido: stessa famiglia e, per IPv4, inizio non oltre la fine. */
    fun isRange(start: String, end: String): Boolean {
        val a = parseIpv4(start)
        val b = parseIpv4(end)
        if (a != null && b != null) return a <= b
        return isIpv6(start) && isIpv6(end)
    }
}
