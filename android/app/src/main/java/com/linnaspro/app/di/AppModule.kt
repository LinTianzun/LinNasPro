package com.linnaspro.app.di

import com.linnaspro.app.LinNasProClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Phase C3:Hilt 依赖图装配。
 *
 * [LinNasProClient] 是无参构造、请求期才读 `ServerConfig` 静态量(baseUrl / token),
 * 因此构造时无需任何运行时配置 —— 用 [@Provides] 提供单例即可,行为与现状 1:1。
 * 仓库层 / ViewModel 的注入在各自类上用 `@Inject constructor` / `@HiltViewModel` 完成;
 * 本模块只补客户端这类「没有可注入构造」的外围对象。
 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    /** 全 App 共用一个客户端(请求期读 ServerConfig,线程安全)。 */
    @Provides
    @Singleton
    fun provideClient(): LinNasProClient = LinNasProClient()
}
