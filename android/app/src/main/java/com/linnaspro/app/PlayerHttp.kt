package com.linnaspro.app

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 播放器专用的 HTTP 客户端(ExoPlayer 的数据源走 OkHttp)。
 *
 * 为什么不用 media3 自带的 `DefaultHttpDataSource`:它内部走 `HttpURLConnection`,
 * 遇到 302 跳到别的主机时,自定义请求头(包括 `X-Token`)会**原样跟过去** ——
 * 令牌就跟着出了局域网。改成 `OkHttpDataSource` 后,每一次真实网络请求
 * (含重定向的每一跳)都会经过我们自己的拦截器,跨主机时把凭据头剥掉。
 *
 * 为什么**同时**挂应用级与网络级两个剥凭据拦截器:
 * OkHttp 的应用级拦截器一次调用只跑一遍,重定向的每一跳由
 * `RetryAndFollowUpInterceptor` 在内部重建请求,**不会**再次经过应用级拦截器
 * (OkHttp 自己只会删 `Authorization`)。网络级拦截器位于重定向之下,每一跳都跑,
 * 所以跨主机的那一跳也能把 `X-Token` / 设备标识头摘干净。
 *
 * 令牌仍然只走请求头(B7):媒体 URL 里不出现 `?token=`。
 */
object PlayerHttp {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            // 局域网读盘 / 转码偶有抖动,放宽超时,避免误判为网络错误。
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            // 局域网瞬断(切 WiFi / 休眠唤醒)后自动重试一次建连,减少播放失败。
            .retryOnConnectionFailure(true)
            // 跨主机重定向时剥掉凭据头:先剥,再(仅对自家 host)补令牌。
            .addInterceptor(crossHostCredentialStripInterceptor())
            // 重定向的每一跳都要再剥一次(见文件头说明)。
            .addNetworkInterceptor(crossHostCredentialStripNetworkInterceptor())
            // 只对自家 host:port 补 X-Token。
            .addInterceptor(serverTokenInterceptor())
            // TLS(B6):自签证书走 TOFU 固定指纹,不依赖系统 CA。
            .let { TlsTrust.configure(it) }
            .build()
    }
}
