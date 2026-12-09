package com.linnaspro.app

/**
 * 扫码配对成功后的「落会话 + 证书固定」收尾逻辑。
 *
 * 从 MainActivity 抽出来是因为这里同时决定了三件安全相关的事:
 *  1. 会话三元组 + 强制改密 + 多用户标记 + 加密会话元数据必须整体写入,
 *    只写 ServerConfig.token 会让多用户模式配对成功仍弹登录页、重启后丢会话;
 *  2. 二维码里的 TLS 指纹必须在切换地址前固定/校验,否则握手时 TOFU 会把
 *    攻击者伪装的证书当成「首次信任」;
 *  3. 顺序固定:claim 成功 → 校验指纹 → 切 baseUrl → 写会话。baseUrl 一直是旧值
 *    直到 claim 完成,配合 claimHttp 的凭据剥离,旧 token 不会流向新服务器。
 */
object ScannedPairing {

    /**
     * 归一化证书指纹:去掉冒号/空格并转大写。服务端二维码给的是 64 位十六进制
     * (无分隔符),也兼容设置页里展示的 AB:CD:… 形态。格式非法返回 null。
     */
    fun normalizeFingerprint(raw: String?): String? {
        if (raw == null) return null
        val cleaned = raw.trim().replace(":", "").replace(" ", "").uppercase()
        if (cleaned.length != 64) return null
        if (cleaned.any { it !in '0'..'9' && it !in 'A'..'F' }) return null
        return cleaned
    }

    /**
     * 用二维码携带的指纹固定/校验目标服务器。返回 null 表示可以继续连接,
     * 非空字符串是可直接展示给用户的拒绝原因。
     *
     * - 非 TLS 或二维码没带指纹:不改变 TOFU 现状(握手时按既有逻辑处理);
     * - 首次见到该 host:port:写入二维码指纹,后续握手必须与此一致;
     * - 已有固定指纹但不一致:拒绝连接,绝不覆盖既有信任。
     */
    fun applyFingerprint(
        server: Discovery.Server,
        pin: (String, String) -> Unit = { fp, hostPort -> TlsTrust.pin(fp, hostPort) },
        pinned: (String) -> String? = { hostPort -> TlsTrust.pinned(hostPort) },
    ): String? {
        if (!server.tls) return null
        val raw = server.fingerprint?.takeIf { it.isNotBlank() } ?: return null
        val fp = normalizeFingerprint(raw)
            ?: return LinNasProApp.instance?.getString(R.string.pair_tls_fingerprint_invalid)
                ?: "Invalid TLS fingerprint in the QR code; please regenerate it"
        val hostPort = "${server.ip}:${server.port}"
        val known = pinned(hostPort)?.let { normalizeFingerprint(it) }
        if (known == null) {
            pin(fp, hostPort)
            return null
        }
        if (!known.equals(fp, ignoreCase = true)) {
            return LinNasProApp.instance?.getString(
                R.string.pair_tls_fingerprint_mismatch,
                TlsTrust.colonForm(known), TlsTrust.colonForm(fp),
            ) ?: "TLS fingerprint mismatch: pinned ${TlsTrust.colonForm(known)}, scanned ${TlsTrust.colonForm(fp)}"
        }
        return null
    }

    /**
     * 配对成功后一次性写入完整会话。顺序上 baseUrl 最后切:确认所有凭据都备齐,
     * connectAndLoad 不会因为读到「新地址 + 旧会话」而误弹登录页。
     */
    fun saveClaimedSession(result: PairClaimResult, baseUrl: String) {
        ServerConfig.multiUser = result.multiUser
        ServerConfig.setSession(result.token, result.username, result.role)
        ServerConfig.mustChangePassword = result.mustChangePassword
        ServerConfig.baseUrl = baseUrl
        // 登录页用的加密元数据:重启后能直接恢复本次配对出的会话。
        Prefs.saveSessionMeta(result.token, result.username, result.role, baseUrl)
        // 退出登录后仍保留「上次是谁、连的哪台」供指纹/快捷登录使用。
        Prefs.saveIdentity(result.username, baseUrl)
    }
}
