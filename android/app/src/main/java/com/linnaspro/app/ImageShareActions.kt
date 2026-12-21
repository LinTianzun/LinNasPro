package com.linnaspro.app

// 图片浏览器:保存到 SAF 目录 / 分享(第6批从 ImageActivity 抽出,纯搬移无行为变更)。
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

// ---------- 保存 ----------

internal fun ImageActivity.saveCurrent() {
    val url = urls.getOrElse(currentIndex) { "" }
    if (!isHttp(url)) {
        toast(getString(R.string.image_save_network_only))
        return
    }
    val tree = UiPrefs.downloadTreeUri(this)
    if (tree.isBlank()) {
        toast(getString(R.string.download_no_dir))
        return
    }
    val name = names.getOrElse(currentIndex) { "" }.ifBlank { "image_${System.currentTimeMillis()}.jpg" }
    val activity = this
    lifecycleScope.launch {
        val ok = withContext(Dispatchers.IO) { activity.saveToTree(tree, url, name) }
        val where = UiPrefs.downloadTreeName(activity).ifBlank { activity.getString(R.string.download_dir_default) }
        activity.toast(if (ok) activity.getString(R.string.saved_to_named, where) else activity.getString(R.string.save_failed_retry))
    }
}

/** 下载 http(s) 图片字节流,写入用户选的 SAF 下载目录。 */
private fun ImageActivity.saveToTree(treeUri: String, url: String, fileName: String): Boolean {
    return try {
        val tree = Uri.parse(treeUri)
        // tree 只是授权根,createDocument 要的是「目录文档」URI,与 MainActivity.copyToDownloadTree 一致。
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            tree, DocumentsContract.getTreeDocumentId(tree)
        )
        val request = Request.Builder().url(url).build()
        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return false
            val body = resp.body ?: return false
            val doc = DocumentsContract.createDocument(contentResolver, parent, "image/*", fileName)
                ?: return false
            contentResolver.openOutputStream(doc)?.use { out ->
                body.byteStream().use { input -> input.copyTo(out) }
            } ?: return false
        }
        true
    } catch (_: Exception) {
        false
    }
}

// ---------- 分享 ----------

internal fun ImageActivity.shareCurrent() {
    val url = urls.getOrElse(currentIndex) { "" }
    if (url.isBlank()) {
        toast(getString(R.string.image_nothing_to_share))
        return
    }
    val name = names.getOrElse(currentIndex) { "" }
    val activity = this
    lifecycleScope.launch {
        val uri = withContext(Dispatchers.IO) { activity.prepareShareUri(url, name) }
        if (uri == null) {
            activity.toast(activity.getString(R.string.share_failed_retry))
            return@launch
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            activity.startActivity(Intent.createChooser(send, activity.getString(R.string.image_share_title)))
        } catch (_: Exception) {
            activity.toast(activity.getString(R.string.share_no_target))
        }
    }
}

private fun ImageActivity.prepareShareUri(url: String, rawName: String): Uri? {
    return try {
        if (isHttp(url)) {
            var safe = sanitize(rawName)
            if (!safe.contains('.')) safe += ".jpg"
            // 落到 cacheDir/share/:FileProvider 只暴露该子目录,避免把整个 cache 目录(含缩略图)开放出去。
            val shareDir = File(cacheDir, "share").apply { mkdirs() }
            val file = File(shareDir, "share_${System.currentTimeMillis()}_$safe")
            val request = Request.Builder().url(url).build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                file.outputStream().use { out ->
                    body.byteStream().use { input -> input.copyTo(out) }
                }
            }
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        } else {
            val file: File? = if (url.startsWith("file://")) {
                Uri.parse(url).path?.let { File(it) }
            } else {
                File(url)
            }
            if (file == null || !file.isFile) return null
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        }
    } catch (_: Exception) {
        null
    }
}