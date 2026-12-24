package com.linnaspro.app

import org.json.JSONArray
import org.json.JSONObject

// ---------- 保险箱体检(重复 / 损坏)与目录递归搜索 API ----------

data class VaultDupFile(val path: String, val name: String, val size: Long)
data class VaultDupGroup(val size: Long, val hash: String, val files: List<VaultDupFile>, val waste: Long)
internal data class VaultDupStatus(
    val running: Boolean,
    val done: Boolean,
    val scanned: Int,
    val total: Int,
    val current: String,
    val files: Int,
    val groups: List<VaultDupGroup>,
    val error: String,
)
data class VaultDamagedFile(val path: String, val name: String, val reason: String, val size: Long)
internal data class VaultIntegrityStatus(
    val running: Boolean,
    val done: Boolean,
    val scanned: Int,
    val total: Int,
    val current: String,
    val files: Int,
    val damaged: List<VaultDamagedFile>,
    val error: String,
)

private fun parseVaultEntry(o: JSONObject): VaultEntry = VaultEntry(
    o.optString("name"), o.optLong("size"), o.optLong("modTime"), o.optBoolean("isDir"),
    o.optString("path"), o.optString("lib"), o.optString("libName"),
)

/** 当前目录递归搜索:服务端遍历 path 下全部子目录,而不是只过滤当前层。 */
internal fun LinNasProClient.vaultFlatSearch(vt: String, path: String, q: String, limit: Int = 300): List<VaultEntry> {
    val query = buildMap {
        put("vt", vt)
        put("q", q)
        if (path.isNotBlank()) put("path", path)
        put("sort", "name")
        put("order", "asc")
        put("limit", limit.toString())
    }
    val arr = JSONObject(get("/api/vault/flat", query)).optJSONArray("items") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::parseVaultEntry) }
}

internal fun LinNasProClient.vaultDupStatus(vt: String): VaultDupStatus {
    val o = JSONObject(get("/api/vault/dupes", mapOf("vt" to vt)))
    val groups = ArrayList<VaultDupGroup>()
    val ga = o.optJSONArray("groups") ?: JSONArray()
    for (i in 0 until ga.length()) {
        val g = ga.optJSONObject(i) ?: continue
        val files = ArrayList<VaultDupFile>()
        val fa = g.optJSONArray("files") ?: JSONArray()
        for (j in 0 until fa.length()) {
            val f = fa.optJSONObject(j) ?: continue
            files += VaultDupFile(f.optString("path"), f.optString("name"), f.optLong("size"))
        }
        groups += VaultDupGroup(g.optLong("size"), g.optString("hash"), files, g.optLong("waste"))
    }
    return VaultDupStatus(
        running = o.optBoolean("running"),
        done = o.optBoolean("done"),
        scanned = o.optInt("scanned"),
        total = o.optInt("total"),
        current = o.optString("current"),
        files = o.optInt("files"),
        groups = groups,
        error = o.optString("error"),
    )
}

internal fun LinNasProClient.vaultDupScan(vt: String) {
    post("/api/vault/dupes/scan", "{}", mapOf("vt" to vt))
}

internal fun LinNasProClient.vaultIntegrityStatus(vt: String): VaultIntegrityStatus {
    val o = JSONObject(get("/api/vault/integrity", mapOf("vt" to vt)))
    val damaged = ArrayList<VaultDamagedFile>()
    val da = o.optJSONArray("damaged") ?: JSONArray()
    for (i in 0 until da.length()) {
        val d = da.optJSONObject(i) ?: continue
        damaged += VaultDamagedFile(
            d.optString("path"), d.optString("name"), d.optString("reason"), d.optLong("size"),
        )
    }
    return VaultIntegrityStatus(
        running = o.optBoolean("running"),
        done = o.optBoolean("done"),
        scanned = o.optInt("scanned"),
        total = o.optInt("total"),
        current = o.optString("current"),
        files = o.optInt("files"),
        damaged = damaged,
        error = o.optString("error"),
    )
}

internal fun LinNasProClient.vaultIntegrityScan(vt: String) {
    post("/api/vault/integrity/scan", "{}", mapOf("vt" to vt))
}