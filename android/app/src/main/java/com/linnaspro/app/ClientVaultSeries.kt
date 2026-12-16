package com.linnaspro.app

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

// ---------- 保险箱「我的系列」(服务端 /api/vault/series* ,按账号保存) ----------

/** 一个系列:条目路径统一用「不带前导斜杠」的保险箱相对路径,和 [VaultEntry.path] 同口径。 */
data class VaultSeries(
    val id: String,
    val name: String,
    val paths: List<String>,
    val cover: String = "",
    val color: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/** 服务端返回的路径带前导斜杠,本地一律用相对路径,避免两套口径混用。 */
internal fun seriesRel(path: String): String = path.trim().trimStart('/')

internal fun JSONObject.toVaultSeries(): VaultSeries {
    val arr = optJSONArray("paths") ?: JSONArray()
    val paths = (0 until arr.length()).map { seriesRel(arr.optString(it)) }.filter { it.isNotBlank() }
    return VaultSeries(
        id = optString("id"),
        name = optString("name"),
        paths = paths,
        cover = optString("cover"),
        color = optString("color"),
        createdAt = optLong("createdAt"),
        updatedAt = optLong("updatedAt"),
    )
}

private fun seriesItems(text: String): List<VaultSeries> {
    val arr = JSONObject(text).optJSONArray("items") ?: JSONArray()
    return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.toVaultSeries() }
}

private const val SERIES_USER_HEADER = "X-Series-User"
private const val SERIES_VAULT_TOKEN_HEADER = "X-Vault-Token"

/**
 * 系列接口带额外的 [user] 头,而不是依赖解锁令牌对应的账号。
 * 多账号在同一台手机上会复用进程内的保险箱会话;令牌归上次解锁的账号时,
 * 不带头就会把系列写进别人的账号。带上 `X-Series-User`,服务端按它归属。
 *
 * 同时必须带解锁令牌:服务端 `seriesOwner` 先校验保险箱解锁会话(缺令牌一律 401
 * 「保险箱未解锁」),再按 `X-Series-User` 归属账号。令牌走请求头,和 Web 端
 * `web/src/api/modules/vault.ts` 的 `vtOpts` 口径一致,不出现在 URL / 日志里。
 */
private fun LinNasProClient.seriesGet(user: String, vt: String): List<VaultSeries> {
    val req = Request.Builder().url(url("/api/vault/series")).withSession()
        .header(SERIES_USER_HEADER, user)
        .header(SERIES_VAULT_TOKEN_HEADER, vt).build()
    http.newCall(req).execute().use { resp ->
        val body = resp.body?.string() ?: ""
        if (resp.code == 401) throw ApiException(ERR_SESSION_EXPIRED)
        if (!resp.isSuccessful) throw apiFailure(resp.code, body)
        return seriesItems(body)
    }
}

private fun LinNasProClient.seriesPost(user: String, vt: String, path: String, json: JSONObject): VaultSeries {
    val body: RequestBody = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
    val req = Request.Builder().url(url(path)).post(body).withSession()
        .header(SERIES_USER_HEADER, user)
        .header(SERIES_VAULT_TOKEN_HEADER, vt).build()
    http.newCall(req).execute().use { resp ->
        val text = resp.body?.string() ?: ""
        if (resp.code == 401) throw ApiException(ERR_SESSION_EXPIRED)
        if (!resp.isSuccessful) throw apiFailure(resp.code, text)
        return JSONObject(text).toVaultSeries()
    }
}

internal fun LinNasProClient.vaultSeriesList(user: String, vt: String): List<VaultSeries> = seriesGet(user, vt)

internal fun LinNasProClient.vaultSeriesCreate(user: String, vt: String, name: String): VaultSeries =
    seriesPost(user, vt, "/api/vault/series", JSONObject().put("name", name))

internal fun LinNasProClient.vaultSeriesRename(user: String, vt: String, id: String, name: String): VaultSeries =
    seriesPost(user, vt, "/api/vault/series/update", JSONObject().put("id", id).put("name", name))

internal fun LinNasProClient.vaultSeriesDelete(user: String, vt: String, id: String) {
    seriesPost(user, vt, "/api/vault/series/delete", JSONObject().put("id", id))
}

/** 加入条目;[paths] 为保险箱相对路径,发送时补前导斜杠。 */
internal fun LinNasProClient.vaultSeriesAdd(user: String, vt: String, id: String, paths: List<String>): VaultSeries =
    seriesPost(user, vt, "/api/vault/series/entries", JSONObject().put("id", id).put("paths", absPaths(paths)))

internal fun LinNasProClient.vaultSeriesRemove(user: String, vt: String, id: String, paths: List<String>): VaultSeries =
    seriesPost(user, vt, "/api/vault/series/entries/remove", JSONObject().put("id", id).put("paths", absPaths(paths)))

/** 改封面:cover 为 "" 或 "@/保险箱路径" 或 http(s);cover 为空时用 color(纯色),两者都空 = 自动。 */
internal fun LinNasProClient.vaultSeriesCover(user: String, vt: String, id: String, cover: String, color: String = ""): VaultSeries =
    seriesPost(user, vt, "/api/vault/series/cover", JSONObject().put("id", id).put("cover", cover).put("color", color))

/** 整表重排:[order] 为相对路径的新顺序。 */
internal fun LinNasProClient.vaultSeriesReorder(user: String, vt: String, id: String, order: List<String>): VaultSeries =
    seriesPost(user, vt, "/api/vault/series/reorder", JSONObject().put("id", id).put("order", absPaths(order)))

/** 单条上移 / 下移。 */
internal fun LinNasProClient.vaultSeriesMove(user: String, vt: String, id: String, path: String, delta: Int): VaultSeries =
    seriesPost(
        user, vt, "/api/vault/series/reorder",
        JSONObject().put("id", id).put("path", "/" + seriesRel(path)).put("delta", delta),
    )

internal fun absPaths(paths: List<String>): JSONArray = JSONArray().also { a -> paths.forEach { a.put("/" + seriesRel(it)) } }
