package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.ui.sheet.FsDirAction
import com.linnaspro.app.ui.sheet.FsDirPickerSheet
import com.linnaspro.app.ui.sheet.FsDirPickerState
import com.linnaspro.app.ui.sheet.FsDirRow
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「添加存储库」选择器:在一个弹层内逐级浏览电脑目录,选中后调用 [LinNasProClient.addLibrary]。
 * 从设置页移到存储库管理后,由 [LibraryAdminActivity] 的右上角「添加」打开。
 * 弹层本体是 Compose 的 [FsDirPickerSheet],这里只负责取数与写入。
 */
fun AppCompatActivity.showAddLibrarySheet(onAdded: () -> Unit = {}) {
    val client = LinNasProClient()
    fun toast(msg: String) = Snack.show(msg)
    val sheets = SheetHost(this)
    // 先声明再用:下面的取数/创建流程会回头调用它重新打开选择器
    var openPicker: (String) -> Unit = {}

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

    // 盘符根,如 C: / C:\ / c:/
    fun isDriveRoot(p: String): Boolean {
        val t = p.trim().trimEnd('\\', '/')
        return t.length == 2 && t[1] == ':' && t[0].isLetter()
    }

    // 未手动改名时,自动填成当前目录名(盘符根用「C盘」)
    fun autoNameOf(p: String): String {
        var nm = p.trimEnd('\\', '/').substringAfterLast('\\').substringAfterLast('/')
        if (nm.isBlank()) return ""
        if (nm.length == 2 && nm[1] == ':') nm = nm.substring(0, 1) + "盘"
        return nm
    }

    fun fallbackName(p: String): String =
        p.trimEnd('\\', '/').substringAfterLast('\\').substringAfterLast('/').ifBlank { p }

    suspend fun loadRows(p: String): List<FsDirRow> = withContext(Dispatchers.IO) {
        val o = try {
            client.fsDirs(p)
        } catch (e: Exception) {
            throw IllegalStateException(
                if (p.isEmpty()) ErrorText.reason(e) else ErrorText.reason(e),
            )
        }
        val out = ArrayList<FsDirRow>()
        if (p.isNotEmpty()) out += FsDirRow(".. 返回上一级", parentOf(p), R.drawable.ic_folder)
        if (p.isEmpty()) {
            val drives = o.optJSONArray("drives")
            if (drives != null) for (i in 0 until drives.length()) {
                val el = drives.opt(i)
                if (el is org.json.JSONObject) {
                    val letter = el.optString("letter").ifBlank { el.optString("name") }
                    val free = el.optLong("freeMB", 0L)
                    val suffix = if (free > 0) " · 剩余 " + formatMb(free) else ""
                    out += FsDirRow("磁盘 " + letter.trimEnd('\\') + suffix, letter, R.drawable.ic_server)
                } else {
                    val s = drives.optString(i)
                    out += FsDirRow("磁盘 $s", s, R.drawable.ic_server)
                }
            }
        } else {
            val dirs = o.optJSONArray("dirs")
            if (dirs != null) for (i in 0 until dirs.length()) {
                val d = dirs.optJSONObject(i) ?: continue
                out += FsDirRow(d.optString("name") + "  /", d.optString("path"), R.drawable.ic_folder)
            }
            out += FsDirRow("✓ 就选这个目录", p, R.drawable.ic_sheet_check, pick = true)
        }
        out
    }

    fun addLibrary(path: String, name: String) {
        val nm = name.ifBlank { fallbackName(path) }.trim()
        // 先关再异步:确认即关,失败用 toast 反馈(与 ConfirmSheet 家族口径一致)
        sheets.dismiss()
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.addLibrary(nm, path) }
                toast("已添加 $nm")
                onAdded()
            } catch (e: Exception) {
                toast(ErrorText.reason(applicationContext, e))
            }
        }
    }

    fun createFolder(base: String, nmRaw: String) {
        val nm = nmRaw.trim()
        if (nm.contains('\\') || nm.contains('/') || nm == "." || nm == "..") {
            toast("名称不能包含 \\ / 或为 . ..")
            return
        }
        val sep = if (base.endsWith('\\')) "" else "\\"
        val target = base + sep + nm
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.fsMkdir(target) }
                toast("已创建 $nm")
                sheets.dismiss()
                openPicker(base)
            } catch (e: Exception) {
                toast(ErrorText.reason(applicationContext, e))
            }
        }
    }

    fun showNewFolder(base: String) {
        if (base.isBlank()) {
            toast("先选择一个磁盘或目录")
            return
        }
        sheets.show {
            InputSheet(
                InputSheetState(
                    title = "新建文件夹",
                    subtitle = "在当前位置下创建新目录",
                    hint = "文件夹名称,如 电影",
                    emptyError = "请输入名称",
                    confirmLabel = "创建",
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = { nm -> createFolder(base, nm) },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }


    openPicker = { startPath ->
        sheets.show {
            FsDirPickerSheet(
                FsDirPickerState(
                    title = getString(R.string.ui_add_library),
                    subtitle = { p ->
                        if (p.isEmpty()) "选一个电脑上的目录,添加后手机上即可像云盘一样浏览" else "位置:$p"
                    },
                    nameHint = "显示名称(留空 = 用目录名)",
                    initialPath = startPath,
                    autoName = ::autoNameOf,
                    load = ::loadRows,
                    extraActions = listOf(
                        FsDirAction("新建文件夹") { path, _ -> showNewFolder(path) },
                    ),
                    primaryLabel = "添加为存储库",
                    cancelLabel = getString(R.string.action_cancel),
                    emptyPathHint = "先选择一个目录",
                    // 路径只在浏览器里点选:没选到目录、或停在磁盘根时就地提示
                    onPrimary = { path, name ->
                        if (path.isBlank()) toast("先选择一个目录")
                        else if (isDriveRoot(path)) toast("这是磁盘根目录,请点进一个子目录再添加")
                        else addLibrary(path, name)
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    openPicker("")
}

/** A-17:与主界面同口径 —— 见 [com.linnaspro.app.FileFormat.sizeMB]。 */
private fun formatMb(mb: Long): String = com.linnaspro.app.FileFormat.sizeMB(mb)
