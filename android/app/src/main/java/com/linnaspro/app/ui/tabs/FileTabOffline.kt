package com.linnaspro.app.ui.tabs

import android.content.Context
import com.linnaspro.app.Entry
import com.linnaspro.app.LsResp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.LinkedHashMap

/** 一条目录列表缓存:条目、总数与写入时间戳。 */
data class CachedDir(val entries: List<Entry>, val total: Int, val at: Long)

/**
 * 文件页目录列表的离线缓存:内存 LRU(最多 [maxEntries] 个目录)+ 磁盘 JSON。
 *
 * 磁盘缓存让进程重启后仍能离线展示;单目录只保留最近一次成功结果。
 * key 用虚拟路径(lib+path),与 Web 端 `dir:${path}` 口径一致。
 */
class DirListCache(private val context: Context?, private val maxEntries: Int = 30) {
    private val memory = object : LinkedHashMap<String, CachedDir>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedDir>?): Boolean =
            size > maxEntries
    }

    private val dir: File? = context?.filesDir?.let { File(it, "offline-dir-cache") }

    @Synchronized
    fun put(path: String, resp: LsResp): CachedDir {
        val cached = CachedDir(resp.entries, resp.entries.size, System.currentTimeMillis())
        memory[path] = cached
        writeDisk(path, cached)
        return cached
    }

    @Synchronized
    fun get(path: String): CachedDir? {
        memory[path]?.let { return it }
        val fromDisk = readDisk(path) ?: return null
        memory[path] = fromDisk
        return fromDisk
    }

    private fun fileFor(path: String): File? {
        val base = dir ?: return null
        if (!base.exists() && !base.mkdirs()) return null
        val name = Integer.toHexString(path.hashCode()) + ".json"
        return File(base, name)
    }

    private fun writeDisk(path: String, cached: CachedDir) {
        val f = fileFor(path) ?: return
        runCatching {
            val arr = JSONArray()
            for (e in cached.entries) {
                arr.put(
                    JSONObject()
                        .put("name", e.name)
                        .put("isDir", e.isDir)
                        .put("size", e.size)
                        .put("modTime", e.modTime)
                        .put("vpath", e.vpath ?: JSONObject.NULL),
                )
            }
            val obj = JSONObject()
                .put("path", path)
                .put("at", cached.at)
                .put("total", cached.total)
                .put("entries", arr)
            f.writeText(obj.toString())
        }
    }

    private fun readDisk(path: String): CachedDir? {
        val f = fileFor(path) ?: return null
        if (!f.exists()) return null
        return runCatching {
            val obj = JSONObject(f.readText())
            val arr = obj.optJSONArray("entries") ?: JSONArray()
            val entries = ArrayList<Entry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val vpath = if (o.isNull("vpath")) null else o.optString("vpath").ifBlank { null }
                entries.add(
                    Entry(
                        name = o.optString("name"),
                        isDir = o.optBoolean("isDir"),
                        size = o.optLong("size"),
                        modTime = o.optLong("modTime"),
                        vpath = vpath,
                    ),
                )
            }
            CachedDir(entries, obj.optInt("total", entries.size), obj.optLong("at", 0L))
        }.getOrNull()
    }
}
