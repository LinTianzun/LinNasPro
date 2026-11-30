package com.linnaspro.app.domain

/**
 * 手动输入的服务器地址安全判断(纯逻辑,便于单测)。
 *
 * 服务端只提供 HTTP 明文,局域网 / Tailscale 内问题不大;但用户把地址填成公网 IP 或
 * 公网域名时,账密与 Token 会在公网上明文传输。这里只判断「是否可能经公网可达」,
 * 用于在连接弹层给出非阻断提示,不改变连接行为。
 */
object NetworkSafety {
    /**
     * true 表示该地址很可能经过公网(公网 IPv4 / IPv6、或无法确定归属的主机名)。
     * 私有网段、回环、链路本地、CGNAT / Tailscale(100.64/10)、`.local/.lan/.home/.ts.net`
     * 视为局域网,返回 false。
     */
    fun isPubliclyReachable(addr: String): Boolean {
        val host = extractHost(addr)?.lowercase() ?: return false
        if (host.isEmpty()) return false
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".lan") ||
            host.endsWith(".home") || host.endsWith(".ts.net")
        ) return false
        parseIPv4(host)?.let { return !isPrivateIPv4(it) }
        if (host.contains(':')) return !isPrivateIPv6(host)
        // 普通域名:无法确认归属,按「可能公网」提示(仅提示,不阻断)。
        return true
    }

    /** 从 `http://[::1]:52780/path` 这类地址中取出主机部分;无法解析返回 null。 */
    fun extractHost(addr: String): String? {
        var s = addr.trim()
        s = s.removePrefix("http://").removePrefix("https://").substringBefore('/').substringAfterLast('@')
        if (s.startsWith("[")) return s.substringAfter('[').substringBefore(']').ifBlank { null }
        if (s.count { it == ':' } > 1) return s // 未加括号的 IPv6
        return s.substringBefore(':').ifBlank { null }
    }

    private fun parseIPv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val nums = IntArray(4)
        for ((i, p) in parts.withIndex()) {
            if (p.isEmpty() || p.length > 3 || p.any { !it.isDigit() }) return null
            val v = p.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            nums[i] = v
        }
        return nums
    }

    private fun isPrivateIPv4(a: IntArray): Boolean {
        val x0 = a[0]
        val x1 = a[1]
        return when {
            x0 == 0 || x0 == 10 || x0 == 127 -> true
            x0 == 169 && x1 == 254 -> true
            x0 == 172 && x1 in 16..31 -> true
            x0 == 192 && x1 == 168 -> true
            x0 == 100 && x1 in 64..127 -> true // CGNAT / Tailscale
            x0 >= 224 -> true // 组播 / 保留,不属于可公网访问的单播地址
            else -> false
        }
    }

    private fun isPrivateIPv6(host: String): Boolean {
        if (host == "::" || host == "::1") return true
        return host.startsWith("fe8") || host.startsWith("fe9") ||
            host.startsWith("fea") || host.startsWith("feb") || // 链路本地 fe80::/10
            host.startsWith("fc") || host.startsWith("fd") // 唯一本地地址 fc00::/7
    }
}
