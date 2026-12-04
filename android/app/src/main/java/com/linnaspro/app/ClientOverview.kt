package com.linnaspro.app

import com.linnaspro.app.data.Overview
import com.linnaspro.app.data.parseOverview
import org.json.JSONObject

/** 首页概览(/api/overview):存储总量/索引进度/回收站·分享·设备计数等一次取回。 */
internal fun LinNasProClient.overview(): Overview =
    parseOverview(JSONObject(get("/api/overview")))
