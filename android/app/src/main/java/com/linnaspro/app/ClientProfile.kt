package com.linnaspro.app

import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import java.io.IOException

// 个人中心 API:展示名与头像。头像字节由 App 从存储库选图后裁成 256×256 再上传。

internal fun LinNasProClient.profile(): ServerProfile {
    val o = JSONObject(get("/api/auth/profile"))
    return ServerProfile(
        id = o.optString("id"),
        username = o.optString("username"),
        displayName = o.optString("displayName"),
        role = o.optString("role"),
        avatarUrl = o.optString("avatarUrl"),
        avatarVersion = o.optInt("avatarVersion"),
        hasAvatar = o.optBoolean("hasAvatar"),
        mustChangePassword = o.optBoolean("mustChangePassword"),
    )
}

internal fun LinNasProClient.updateDisplayName(name: String) {
    post("/api/auth/profile", JSONObject().put("displayName", name).toString())
}

internal fun LinNasProClient.uploadAvatar(bytes: ByteArray, name: String) {
    val body = MultipartBody.Builder()
        .setType(MultipartBody.FORM)
        .addFormDataPart("file", name, bytes.toRequestBody("image/jpeg".toMediaType()))
        .build()
    val req = Request.Builder().url(url("/api/auth/avatar")).post(body).build()
    http.newCall(req).execute().use { res ->
        if (!res.isSuccessful) throw IOException("avatar upload failed: ${res.code}")
    }
}

internal fun LinNasProClient.resetAvatar() {
    del("/api/auth/avatar")
}

/** <img> 同类的直链场景:令牌走查询参数,与 /api/thumb 一致。 */
internal fun LinNasProClient.avatarUrl(id: String, version: Int): String =
    url("/api/auth/avatar", mapOf("id" to id, "v" to version.toString()), withToken = true)
