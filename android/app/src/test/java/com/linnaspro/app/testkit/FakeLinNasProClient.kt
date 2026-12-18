package com.linnaspro.app.testkit

import com.linnaspro.app.LinNasProClient
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException

/**
 * A-P2-12 可复用 Fake 网络层。
 *
 * 以真实 [LinNasProClient] 为基类,仅把共享 OkHttp 客户端替换为「按 path+query 返回
 * 固定响应」的 mock 拦截器。这样 `get`/`post`/`del` 以及上传分片(`http.newCall`)
 * 全部走真实响应解析逻辑(401→ApiException、429→LockoutException、非 2xx→apiFailure、
 * JSON 解析),测试断言的是真实生产行为,而不是跳过解析。
 *
 * 使用方式:
 * ```
 * val fake = FakeLinNasProClient()
 *   .health(ok = true)
 *   .authStatus(multiUser = false)
 *   .libs()
 *   .ls("/lib1", FakeLinNasProClient.lsSuccess("/lib1"))
 *   .uploadFails(code = 500)
 * val repo = NasRepository(fake)   // 真实仓库 + 真实状态机即可端到端断言
 * ```
 */
class FakeLinNasProClient : LinNasProClient() {

    /** 单个端点的固定响应。 */
    data class Stub(
        val code: Int,
        val body: String,
    )

    private val stubs = mutableMapOf<String, Stub>()

    /** 上传链路(init/chunk/complete)是否失败。 */
    private var uploadFailCode: Int? = null

    private val dispatch = Interceptor { chain ->
        val req = chain.request()
        val path = req.url.encodedPath
        val query = req.url.query?.let { "?$it" } ?: ""

        // 上传链路:命中即按配置失败或返回成功形状。
        if (path.startsWith("/api/upload/")) {
            val failCode = uploadFailCode
            if (failCode != null) throw IOException("Fake upload failed (HTTP $failCode)")
            return@Interceptor respond(req, Stub(200, uploadSuccessBody(path)))
        }

        // 精确匹配 path,其次 path+query(便于按 vpath 命中 /api/ls)。
        val stub = stubs[path] ?: stubs["$path$query"]
            ?: Stub(404, """{"error":"not found"}""")
        respond(req, stub)
    }

    init {
        http = OkHttpClient.Builder().addInterceptor(dispatch).build()
    }

    // ---------- 配置入口(链式) ----------

    fun health(ok: Boolean = true, version: String = "2.4.89", name: String = "测试NAS"): FakeLinNasProClient {
        stubs["/api/health"] = Stub(
            if (ok) 200 else 500,
            """{"ok":$ok,"version":"$version","name":"$name"}""",
        )
        return this
    }

    fun authStatus(multiUser: Boolean = false): FakeLinNasProClient {
        stubs["/api/auth/status"] = Stub(
            200,
            """{"multiUser":$multiUser,"userCount":${if (multiUser) 2 else 1},"idleLockMinutes":30}""",
        )
        return this
    }

    /** 401 会话过期场景:返回 401 让 authStatus 抛 ApiException(多用户)。 */
    fun authStatus401(): FakeLinNasProClient {
        stubs["/api/auth/status"] = Stub(401, """{"error":"未登录或登录已过期"}""")
        return this
    }

    fun libs(vararg libs: String = arrayOf("""{"id":"lib1","name":"存储","path":"C:\\data"}""")): FakeLinNasProClient {
        stubs["/api/libs"] = Stub(200, libs.joinToString(",", "[", "]"))
        return this
    }

    fun libsFail(code: Int = 500, error: String = "加载失败"): FakeLinNasProClient {
        stubs["/api/libs"] = Stub(code, """{"error":"$error"}""")
        return this
    }

    /** 403 会话失效 + 改密标记。 */
    fun libs403(error: String = "需要重新登录"): FakeLinNasProClient {
        stubs["/api/libs"] = Stub(403, """{"error":"$error"}""")
        return this
    }

    fun ls(vpath: String, body: String = lsSuccess(vpath)): FakeLinNasProClient {
        // /api/ls?vpath=/lib1 形式;也保留纯 path 匹配兜底。
        stubs["/api/ls?vpath=$vpath"] = Stub(200, body)
        return this
    }

    /** 浏览(ls)返回 403:会话过期 / 权限不足。 */
    fun ls403(vpath: String, error: String = "需要重新登录"): FakeLinNasProClient {
        stubs["/api/ls?vpath=$vpath"] = Stub(403, """{"error":"$error"}""")
        return this
    }

    fun uploadFails(code: Int = 500): FakeLinNasProClient {
        uploadFailCode = code
        return this
    }

    fun uploadOk(): FakeLinNasProClient {
        uploadFailCode = null
        return this
    }

    // ---------- 只读查询 ----------

    fun stubFor(path: String): Stub? = stubs[path]

    fun isUploadFailing(): Boolean = uploadFailCode != null

    // ---------- 内部 ----------

    private fun respond(req: Request, stub: Stub): Response {
        val body = stub.body.toResponseBody("application/json; charset=utf-8".toMediaType())
        return Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(stub.code)
            .message(if (stub.code >= 400) "Fake error" else "OK")
            .body(body)
            .build()
    }

    private fun uploadSuccessBody(path: String): String = when {
        path == "/api/upload/init" ->
            """{"uploadId":"fake-upload-1","received":0,"chunkSize":1048576}"""
        path == "/api/upload/chunk" ->
            """{"received":1048576}"""
        path == "/api/upload/complete" ->
            """{"vpath":"/lib1/fake.bin"}"""
        else -> "{}"
    }

    companion object {
        /** 典型 /api/ls 成功响应(单库、一个文件 + 一个目录)。 */
        fun lsSuccess(vpath: String): String = """
            {"lib":{"id":"lib1","name":"存储","path":"C:\\data"},
             "path":"$vpath",
             "exists":true,
             "entries":[
               {"name":"报告.pdf","path":"$vpath/报告.pdf","size":1024,"modTime":1700000000,"isDir":false,"ext":"pdf"},
               {"name":"文件夹","path":"$vpath/文件夹","size":0,"modTime":1700000000,"isDir":true,"ext":""}
             ]}
        """.trimIndent()
    }
}
