package com.linnaspro.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * 局域网自动发现。三条路并行,任一条命中即可连上,彻底免手输 IP:
 *  1) UDP 广播/单播应答(最可靠;服务端在 UDP 52781 上应答 LINNASPRO_DISCOVER 并每 3s 广播一次)
 *  2) mDNS(NsdManager,服务类型 _linnaspro._tcp.)
 *  3) /24 网段端口扫描(兜底)
 *
 * 端口与标识刻意与上游 LinNAS(HTTP 52700 / 发现 52701、_linnas._tcp.)错开,
 * 这样两套系统同网段并存时手机不会连错。见 docs/COEXISTENCE.md。
 */
object Discovery {
    const val DISCOVERY_PORT = 52781
    const val MAGIC = "LINNASPRO_DISCOVER"

    data class Server(
        val ip: String,
        val name: String,
        val version: String,
        val port: Int = 52780,
        /** 扫码得到的短时效配对码(2.4.28 起走 POST /api/pair/claim 换正式会话)。 */
        val pairCode: String? = null,
        val tls: Boolean = false,
        val fingerprint: String? = null,
    ) {
        val baseUrl: String get() = (if (tls) "https" else "http") + "://$ip:$port"
    }

    fun localIpv4(): String? {
        val ifs = Collections.list(NetworkInterface.getNetworkInterfaces())
        for (i in ifs) {
            try {
                if (!i.isUp || i.isLoopback) continue
            } catch (_: Exception) { continue }
            for (a in Collections.list(i.inetAddresses)) {
                val ip = a as? Inet4Address ?: continue
                val h = ip.hostAddress ?: continue
                if (h.startsWith("192.168.") || h.startsWith("10.") || is172Private(h)) return h
            }
        }
        return null
    }

    private fun is172Private(h: String): Boolean {
        if (!h.startsWith("172.")) return false
        val s = h.split(".").getOrNull(1)?.toIntOrNull() ?: return false
        return s in 16..31
    }

    /** 本机所在子网的定向广播地址,如 192.168.10.255。 */
    private fun subnetBroadcast(): InetAddress? {
        val ifs = Collections.list(NetworkInterface.getNetworkInterfaces())
        for (i in ifs) {
            try {
                if (!i.isUp || i.isLoopback) continue
            } catch (_: Exception) { continue }
            for (addr in i.interfaceAddresses) {
                val bc = addr.broadcast ?: continue
                if (bc is Inet4Address) return bc
            }
        }
        return null
    }

    /** 解析服务端回包(JSON),兼容缺字段。 */
    private fun parsePayload(text: String): Server? {
        return try {
            val o = JSONObject(text)
            val ips = o.optJSONArray("ips")
            val port = o.optInt("port", 52780)
            val name = o.optString("name", "LinNasPro")
            val ver = o.optString("version", "")
            val ip = when {
                ips != null && ips.length() > 0 -> ips.optString(0, "")
                else -> o.optString("ip", "")
            }
            if (ip.isBlank()) null else Server(ip, name, ver, port)
        } catch (_: Exception) {
            null
        }
    }

    /** 监听 UDP 广播,收集服务端 beacon(每 3s 一次)。 */
    suspend fun listenBeacon(
        timeoutMs: Long = 2600,
        onFound: (Server) -> Unit = {},
    ): List<Server> = withContext(Dispatchers.IO) {
        val out = LinkedHashMap<String, Server>()
        var sock: DatagramSocket? = null
        try {
            sock = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 700
                bind(java.net.InetSocketAddress(DISCOVERY_PORT))
            }
            val buf = ByteArray(2048)
            val deadline = System.currentTimeMillis() + timeoutMs
            // 同时主动发一次探测,唤起可能没在广播的服务端
            try {
                val probe = MAGIC.toByteArray()
                listOfNotNull(
                    InetAddress.getByName("255.255.255.255"),
                    subnetBroadcast(),
                ).forEach { a ->
                    try {
                        sock.send(DatagramPacket(probe, probe.size, a, DISCOVERY_PORT))
                    } catch (_: Exception) { }
                }
            } catch (_: Exception) { }
            while (isActive && System.currentTimeMillis() < deadline) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(pkt)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    break
                }
                val s = parsePayload(String(pkt.data, 0, pkt.length, Charsets.UTF_8)) ?: continue
                if (out.putIfAbsent("${s.ip}:${s.port}", s) == null) onFound(s)
            }
        } catch (_: Exception) {
            // 端口可能被占用/无权限,交给其它发现方式
        } finally {
            try { sock?.close() } catch (_: Exception) { }
        }
        out.values.toList()
    }

    /** mDNS 发现:通过 NsdManager 查找 _linnaspro._tcp. 服务。 */
    suspend fun mdns(
        timeoutMs: Long = 2500,
        onFound: (Server) -> Unit = {},
    ): List<Server> = withContext(Dispatchers.IO) {
        MdnsDiscovery.discover(timeoutMs, onFound)
    }

    /** 兜底:/24 网段端口扫描。 */
    suspend fun scan(
        port: Int = 52780,
        onFound: (Server) -> Unit = {},
    ): List<Server> = withContext(Dispatchers.IO) {
        val local = localIpv4() ?: return@withContext emptyList()
        val prefix = local.substringBeforeLast('.')
        val client = TlsTrust.configure(OkHttpClient.Builder())
            .connectTimeout(250, TimeUnit.MILLISECONDS)
            .readTimeout(500, TimeUnit.MILLISECONDS)
            .build()
        val sem = Semaphore(64)
        val found = Collections.synchronizedList(mutableListOf<Server>())
        coroutineScope {
            (1..254).map { n ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        val ip = "$prefix.$n"
                        try {
                            val req = Request.Builder().url("http://$ip:$port/api/health").build()
                            client.newCall(req).execute().use { r ->
                                if (r.isSuccessful) {
                                    val body = r.body?.string() ?: ""
                                    val o = JSONObject(body)
                                    if (o.optBoolean("ok")) {
                                        val s = Server(ip, o.optString("name", "LinNasPro"), o.optString("version", ""), port)
                                        found.add(s)
                                        onFound(s)
                                    }
                                }
                            }
                        } catch (_: Exception) { }
                    }
                }
            }.awaitAll()
        }
        found.toList()
    }

    /**
     * 综合发现:UDP 广播 + mDNS + 端口扫描并行进行,结果去重后回调。
     * A-P2-5:第一个结果到达后只留 300~500ms 的聚合窗口就返回(不再干等满 3 秒)。
     * 需要完整窗口(旧行为)时显式传 fullWindow = true。
     */
    suspend fun discover(
        port: Int = 52780,
        totalTimeoutMs: Long = 3000,
        aggregateWindowMs: Long = 400,
        fullWindow: Boolean = false,
        onFound: (Server) -> Unit = {},
    ): List<Server> = withContext(Dispatchers.IO) {
        val seen = LinkedHashMap<String, Server>()
        val lock = Any()
        val firstHit = Channel<Unit>(Channel.CONFLATED)
        fun add(s: Server) {
            val key = "${s.ip}:${s.port}"
            val isNew = synchronized(lock) { seen.putIfAbsent(key, s) == null }
            if (isNew) {
                firstHit.trySend(Unit)
                try { onFound(s) } catch (_: Exception) { }
            }
        }
        coroutineScope {
            val a = launch { listenBeacon { add(it) } }
            val b = launch { mdns { add(it) } }
            val c = launch { scan(port) { add(it) } }
            if (fullWindow) {
                delay(totalTimeoutMs)
            } else {
                val got = withTimeoutOrNull(totalTimeoutMs) { firstHit.receive() }
                if (got != null) delay(aggregateWindowMs)
            }
            a.cancel(); b.cancel()
            c.cancel()
            a.join(); b.join(); c.join()
        }
        synchronized(lock) { seen.values.toList() }
    }

    /**
     * 解析二维码内容,支持:
     *
     * 评审安全 #16:二维码里的 `token` 是**长期有效的全局口令**,屏幕被拍照 / 截图转发
     * 就等于口令外泄。彻底修法(一次性 60s 票据)需要服务端提供 `POST /api/pair/ticket`,
     * 已登记在 docs/ANDROID_QUALITY_BACKLOG.md,与 TLS 同批推进;客户端这里只做说明,
     * 不再额外放大该口令的可见范围。
     *  - linnas://pair?ip=192.168.1.5&port=52780&name=LinNasPro&token=xxx
     *  - http://192.168.1.5:52780[...]
     */
    fun parsePair(text: String): Server? {
        val t = text.trim()
        try {
            if (t.startsWith("linnas://", ignoreCase = true)) {
                val u = URI(t)
                val q = u.rawQuery ?: ""
                val params = q.split("&").mapNotNull { kv ->
                    val i = kv.indexOf('='); if (i <= 0) null else
                        URLDecoder.decode(kv.substring(0, i), "UTF-8") to
                            URLDecoder.decode(kv.substring(i + 1), "UTF-8")
                }.toMap()
                val ip = params["ip"] ?: return null
                val port = params["port"]?.toIntOrNull() ?: 52780
                val name = params["name"] ?: "LinNasPro"
                // code 是规范字段;token 仅为兼容 2.4.x 服务端(PairInfoForConnect 两个都带同一枚码)。
                // 这里只取出码,不再像旧版那样直接当永久凭据存进 ServerConfig。
                val code = params["code"]?.takeIf { it.isNotBlank() }
                    ?: params["token"]?.takeIf { it.isNotBlank() }
                return Server(
                    ip, name, "", port,
                    pairCode = code,
                    tls = params["tls"] == "1",
                    fingerprint = params["fp"]?.takeIf { it.isNotBlank() },
                )
            }
            if (t.startsWith("http://", true) || t.startsWith("https://", true)) {
                val u = URI(t)
                val host = u.host ?: return null
                val p = if (u.port > 0) u.port else 52780
                return Server(host, "LinNasPro", "", p)
            }
        } catch (_: Exception) { }
        // 退化:纯 ip 或 ip:port
        val m = Regex("^(\\d{1,3}(?:\\.\\d{1,3}){3})(?::(\\d{1,5}))?$").find(t)
        if (m != null) {
            val ip = m.groupValues[1]
            val p = m.groupValues.getOrNull(2)?.toIntOrNull() ?: 52780
            return Server(ip, "LinNasPro", "", p)
        }
        return null
    }
}
