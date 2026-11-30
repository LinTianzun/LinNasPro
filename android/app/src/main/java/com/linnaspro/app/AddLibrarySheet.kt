package com.linnaspro.app

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「添加存储库」选择器:在一个 Sheet 内逐级浏览电脑目录,选中后调用 [LinNasProClient.addLibrary]。
 * 从设置页移到存储库管理后,由 [LibraryAdminActivity] 的右上角「添加」打开。
 */
fun AppCompatActivity.showAddLibrarySheet(onAdded: () -> Unit = {}) {
    val client = LinNasProClient()
    fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    val sheet = Sheet(this, "添加存储库", "选一个电脑上的目录,添加后手机上即可像云盘一样浏览")
    var cur = ""              // 当前浏览的电脑路径("" = 磁盘列表)
    var seq = 0               // 请求序号:丢弃过期/乱序回调,防连点闪烁
    var nameEdited = false    // 用户是否手动改过名称
    var suppressWatch = false // 程序自动填名时抑制 TextWatcher 误标记

    sheet.section("选择目录")
    val area = sheet.customArea()
    val crumb = TextView(this).apply {
        setTextColor(ThemeColors.textDim(this@showAddLibrarySheet))
        textSize = 12f
        setPadding(dp(4), 0, dp(4), dp(8))
        text = "位置:电脑(选择磁盘)"
    }
    area.addView(crumb)
    val rowsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    area.addView(rowsBox)

    sheet.section("存储库名称")
    sheet.input("显示名称(留空 = 用目录名)", "")
    val nameEt = sheet.inputView(0)
    nameEt?.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) { if (!suppressWatch) nameEdited = true }
    })

    // 父级:盘符根(C:\)回到磁盘列表;其余回到上一级目录
    fun parentOf(p: String): String {
        if (p.isBlank()) return ""
        val t = p.trimEnd('\\', '/')
        if (t.length <= 2) return ""                    // "C:" -> 磁盘列表
        val i = t.lastIndexOf('\\')
        if (i < 0) return ""
        val par = t.substring(0, i)
        return if (par.length == 2 && par[1] == ':') par + "\\" else par  // "C:" -> "C:\"
    }

    // 未手动改名时,自动填成当前目录名(盘符根用「C盘」)
    fun nameAuto() {
        if (nameEdited) return
        var nm = cur.trimEnd('\\', '/').substringAfterLast('\\').substringAfterLast('/')
        if (nm.isBlank()) return
        if (nm.length == 2 && nm[1] == ':') nm = nm.substring(0, 1) + "盘"
        suppressWatch = true
        nameEt?.setText(nm)
        nameEt?.setSelection(nm.length)
        suppressWatch = false
    }

    fun addCurrent() {
        if (cur.isBlank()) { toast("先选择一个目录"); return }
        val nm = sheet.value(0).ifBlank {
            cur.trimEnd('\\', '/').substringAfterLast('\\').substringAfterLast('/').ifBlank { cur }
        }.trim()
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.addLibrary(nm, cur) }
                sheet.dismiss()
                toast("已添加 $nm")
                onAdded()
            } catch (e: Exception) { toast("添加失败: ${e.message}") }
        }
    }

    // 只在这一层数据变化时整体重建 rowsBox,请求期间先放「加载中…」占位,避免逐行异步 addView 闪烁
    fun reload() {
        val mySeq = ++seq
        val path = cur
        crumb.text = if (path.isEmpty()) "位置:电脑(选择磁盘)" else "位置:$path"
        rowsBox.removeAllViews()
        if (path.isNotEmpty()) {
            rowsBox.addView(ScreenUi.row(this, R.drawable.ic_folder, ".. 返回上一级", onClick = {
                cur = parentOf(path); nameAuto(); reload()
            }))
        }
        val loading = TextView(this).apply {
            text = "加载中…"
            setTextColor(ThemeColors.textDim(this@showAddLibrarySheet))
            textSize = 12f
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        rowsBox.addView(loading)
        lifecycleScope.launch {
            val o = try {
                withContext(Dispatchers.IO) { client.fsDirs(path) }
            } catch (e: Exception) {
                if (mySeq == seq && sheet.isShowing()) {
                    rowsBox.removeView(loading)
                    rowsBox.addView(TextView(this@showAddLibrarySheet).apply {
                        text = if (path.isEmpty()) "读取失败: ${e.message}" else "路径不存在或不可读: ${e.message}"
                        setTextColor(ThemeColors.textDim(this@showAddLibrarySheet))
                        textSize = 12f
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                    })
                    if (path.isNotEmpty()) toast("路径不存在或不可读")
                }
                return@launch
            }
            if (mySeq != seq || !sheet.isShowing()) return@launch
            rowsBox.removeView(loading)
            if (path.isEmpty()) {
                val drives = o.optJSONArray("drives")
                if (drives != null) for (i in 0 until drives.length()) {
                    val el = drives.opt(i)
                    if (el is org.json.JSONObject) {
                        val letter = el.optString("letter").ifBlank { el.optString("name") }
                        val free = el.optLong("freeMB", 0L)
                        rowsBox.addView(ScreenUi.row(this@showAddLibrarySheet, R.drawable.ic_server,
                            "磁盘 " + letter.trimEnd('\\') + if (free > 0) " · 剩余 " + formatMb(free) else "",
                            onClick = { cur = letter; nameAuto(); reload() }))
                    } else {
                        val s = drives.optString(i)
                        rowsBox.addView(ScreenUi.row(this@showAddLibrarySheet, R.drawable.ic_server, "磁盘 $s",
                            onClick = { cur = s; nameAuto(); reload() }))
                    }
                }
            } else {
                val dirs = o.optJSONArray("dirs")
                if (dirs != null) for (i in 0 until dirs.length()) {
                    val d = dirs.optJSONObject(i) ?: continue
                    rowsBox.addView(ScreenUi.row(this@showAddLibrarySheet, R.drawable.ic_folder,
                        d.optString("name") + "  /",
                        onClick = { cur = d.optString("path"); nameAuto(); reload() }))
                }
                rowsBox.addView(ScreenUi.row(this@showAddLibrarySheet, R.drawable.ic_sheet_check,
                    "✓ 就选这个目录", onClick = { addCurrent() }))
            }
        }
    }

    // 兜底:手动粘贴完整路径,进入后照常逐级浏览/校验(统一走 Sheet,与其余弹层一致)
    sheet.tonal("手动输入路径") {
        val input = Sheet(this, "手动输入路径", "粘贴或输入电脑上的完整路径,不存在时会自动创建")
        input.input("完整路径,如 D:\\电影", cur, InputType.TYPE_CLASS_TEXT)
        fun submit() {
            val p = input.value(0).trim()
            if (p.isBlank()) {
                input.inputView(0)?.error = "请输入完整路径"
                return
            }
            if (!p.contains(':') && !p.startsWith("\\\\")) {
                input.inputView(0)?.error = "请输入绝对路径,如 D:\\电影"
                return
            }
            lifecycleScope.launch {
                val ok = try {
                    withContext(Dispatchers.IO) { client.fsMkdir(p) }
                    true
                } catch (e: Exception) {
                    // 目录已存在等情况交给 addCurrent 兜底;仅提示网络类失败
                    withContext(Dispatchers.Main) { toast("无法连接服务端: ${e.message}") }
                    false
                }
                if (!ok) return@launch
                cur = if (p.endsWith('\\')) p else p + "\\"   // 与 fsDirs 的目录风格一致,便于继续下钻
                nameAuto()
                input.dismiss()
                reload()
            }
        }
        input.onEnter { submit() }
        input.primary("创建并进入") { submit() }
        input.tonal("取消") { input.dismiss() }
        input.show()
    }
    // 在当前位置下新建子文件夹,建完刷新列表即可点选
    sheet.tonal("新建文件夹") {
        val mk = Sheet(this, "新建文件夹", "在当前位置下创建新目录")
        mk.input("文件夹名称,如 电影", "", InputType.TYPE_CLASS_TEXT)
        fun create() {
            val nm = mk.value(0).trim()
            if (nm.isBlank()) { mk.inputView(0)?.error = "请输入名称"; return }
            if (nm.contains('\\') || nm.contains('/') || nm == "." || nm == "..") {
                mk.inputView(0)?.error = "名称不能包含 \\ / 或为 . .."
                return
            }
            val base = cur.ifBlank { toast("先选择一个磁盘或目录"); return }
            val sep = if (base.endsWith('\\')) "" else "\\"
            val target = base + sep + nm
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { client.fsMkdir(target) }
                    mk.dismiss()
                    toast("已创建 $nm")
                    reload()
                } catch (e: Exception) {
                    mk.inputView(0)?.error = "创建失败: ${e.message}"
                }
            }
        }
        mk.onEnter { create() }
        mk.primary("创建") { create() }
        mk.tonal("取消") { mk.dismiss() }
        mk.show()
    }
    sheet.primary("添加为存储库") { addCurrent() }
    sheet.show()
    reload()
}

/** MB → 「1.2 TB / 812 GB / 123 MB」,与主界面同口径(1024 进制)。 */
private fun formatMb(mb: Long): String {
    if (mb <= 0) return "0 MB"
    val tb = mb / 1024.0 / 1024.0
    return when {
        tb >= 1 -> String.format(java.util.Locale.US, "%.1f TB", tb)
        mb >= 1024 -> String.format(java.util.Locale.US, "%.0f GB", mb / 1024.0)
        else -> "$mb MB"
    }
}
