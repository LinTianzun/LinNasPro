package com.linnaspro.app
import com.linnaspro.app.ui.sheet.InfoRow
import com.linnaspro.app.ui.sheet.InfoSection
import com.linnaspro.app.ui.sheet.InfoSheet
import com.linnaspro.app.ui.sheet.InfoSheetState
import com.linnaspro.app.ui.sheet.SheetHost

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Movie
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.graphics.drawable.GradientDrawable
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.FileProvider
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import androidx.viewpager2.widget.ViewPager2
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.share.ShareIntake
import com.linnaspro.app.ui.image.ImageBottomPanel
import com.linnaspro.app.ui.image.ImagePageHost
import com.linnaspro.app.ui.image.ImageTopBar
import com.linnaspro.app.ui.image.ImageActionsState
import coil.load
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.google.android.material.progressindicator.CircularProgressIndicator
import kotlinx.coroutines.Dispatchers
import com.linnaspro.app.ui.image.ImageBackdrop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.min

/**
 * 应用内图片浏览器:左右滑动切换、双指缩放 / 双击放大、顶部信息与保存 / 分享 / 详情。
 * 目的是不依赖系统相册或外部看图应用,解决「点图片只弹提示 / 被迫跳外部 App」的问题。
 */
class ImageActivity : AppCompatActivity() {

    private val client = LinNasProClient()
    /** A-18:图片详情(EXIF)走 Compose 详情弹层。 */
    private val sheets = SheetHost(this)

    /** 主题/图片自适应背景(见 [ImageBackdrop])。 */
    private lateinit var rootView: FrameLayout
    private var themeSurface: Int = 0xFF101114.toInt()
    private var themeInk: Int = 0xFF050506.toInt()
    private var lightTheme: Boolean = false
    private var backdropStops: IntArray? = null
    private val toneByIndex = HashMap<Int, Int>()

    companion object {
        private const val EXTRA_VPATHS = "vpaths"
        private const val EXTRA_NAMES = "names"
        private const val EXTRA_URLS = "urls"
        private const val EXTRA_INDEX = "start_index"

        /** 只有保险箱来源的图片才禁止截屏/录屏(见 oncreate 的 FLAG_SECURE 分支)。 */
        private const val EXTRA_SECURE = "secure"

        /**
         * urls 与 vpaths/names 一一对应;url 可以是 http(s) 绝对地址(已含 token 查询参数),
         * 也可以是 file:// 或本地绝对路径。
         */
        fun start(
            ctx: Context,
            vpaths: ArrayList<String>,
            names: ArrayList<String>,
            urls: ArrayList<String>,
            startIndex: Int,
            secure: Boolean = false,
        ) {
            val n = maxOf(vpaths.size, names.size, urls.size)
            // 容错:长度不一致时不足补空串,保证三项一一对应,避免越界。
            val v = ArrayList<String>(n)
            val nm = ArrayList<String>(n)
            val us = ArrayList<String>(n)
            for (i in 0 until n) {
                v.add(vpaths.getOrElse(i) { "" })
                nm.add(names.getOrElse(i) { "" })
                us.add(urls.getOrElse(i) { "" })
            }
            val intent = Intent(ctx, ImageActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_VPATHS, v)
                putStringArrayListExtra(EXTRA_NAMES, nm)
                putStringArrayListExtra(EXTRA_URLS, us)
                putExtra(EXTRA_INDEX, startIndex.coerceIn(0, maxOf(0, n - 1)))
                putExtra(EXTRA_SECURE, secure)
                if (ctx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        }
    }

    private lateinit var vpaths: ArrayList<String>
    private lateinit var names: ArrayList<String>
    private lateinit var urls: ArrayList<String>

    private var pager0: ViewPager2? = null

    /** 胶片条当前页(Compose state,和 pager 双向同步)。 */
    private val stripIndex = androidx.compose.runtime.mutableStateOf(0)
    private var stripData: List<Any> = emptyList()

    // chrome 全部交给 Compose:标题/计数/可否保存都是 state,顶栏不再有 View 引用。
    private val chromeVisible = androidx.compose.runtime.mutableStateOf(true)
    private val titleText = androidx.compose.runtime.mutableStateOf("")
    private val indexText = androidx.compose.runtime.mutableStateOf("")
    private val canSaveImage = androidx.compose.runtime.mutableStateOf(false)
    private val imageState = ImageActionsState()

    private var currentIndex = 0
    // AND-P-03:这些请求只取图片字节,用全应用共享的客户端,不再单独建连接池。
    private val httpClient: OkHttpClient get() = SharedHttp.client

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        // 评审 P1/P2:保险箱图片禁止截屏 / 录屏。普通相册 / 文件图片不设,否则用户连自己的
        // 照片都截不了(2026-12-11 用户反馈「为什么图片查看器不让截图」)。
        if (intent.getBooleanExtra(EXTRA_SECURE, false)) {
            window.setFlags(
                android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE,
            )
        }
        // 内容延伸到系统栏下方,图片全屏铺满。
        WindowCompat.setDecorFitsSystemWindows(window, false)

        // 根容器由代码建(ComposeView 作为唯一子 View),背景仍由 [ImageBackdrop] 逐页混色。
        rootView = FrameLayout(this)
        setContentView(rootView)

        lightTheme = !ThemeStore.all[ThemeStore.index(this)].dark
        themeSurface = ThemeColors.color(this, R.attr.lSurface)
        themeInk = ThemeColors.color(this, R.attr.lInk)
        paintBackdrop(null, animate = false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = backdropStops?.getOrNull(1) ?: Color.parseColor("#050506")
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        vpaths = intent.getStringArrayListExtra(EXTRA_VPATHS) ?: arrayListOf()
        names = intent.getStringArrayListExtra(EXTRA_NAMES) ?: arrayListOf()
        urls = intent.getStringArrayListExtra(EXTRA_URLS) ?: arrayListOf()
        normalize()
        applyOfflineSources()

        if (urls.isEmpty()) {
            toast(getString(R.string.image_no_images))
            finish()
            return
        }
        currentIndex = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(0, urls.size - 1)
        stripData = urls.map { imageData(it) }
        stripIndex.value = currentIndex
        updateChrome()

        // pager 先建好,Compose 只负责把它挂进树(页面仍是自绘缩放 ImageView + GIF Movie)。
        val pager = ViewPager2(this).apply {
            adapter = ImagePagerAdapter(urls, names)
            offscreenPageLimit = 1
            setCurrentItem(currentIndex, false)
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    currentIndex = position
                    stripIndex.value = position
                    updateChrome()
                }
            })
        }
        pager0 = pager

        // 「减少动画」时 chrome 直接切终态,不做淡入淡出。
        val fadeMs = if (UiMotion.enabled(this)) 200 else 0
        rootView.addView(
            ComposeView(this).apply {
                setContent {
                    LinNasTheme {
                        Box(Modifier.fillMaxSize()) {
                            ImagePageHost(pager, Modifier.fillMaxSize())
                            AnimatedVisibility(
                                visible = chromeVisible.value,
                                enter = fadeIn(tween(fadeMs)),
                                exit = fadeOut(tween(fadeMs)),
                                modifier = Modifier.align(Alignment.TopCenter),
                            ) {
                                ImageTopBar(
                                    name = titleText.value,
                                    indexText = indexText.value,
                                    canSave = canSaveImage.value,
                                    favorite = imageState.favorite,
                                    onBack = { finish() },
                                    onSave = { saveCurrent() },
                                    onInfo = { showInfo() },
                                    onFav = { toggleFavorite() },
                                )
                            }
                            AnimatedVisibility(
                                visible = chromeVisible.value,
                                enter = fadeIn(tween(fadeMs)),
                                exit = fadeOut(tween(fadeMs)),
                                modifier = Modifier.align(Alignment.BottomCenter),
                            ) {
                                ImageBottomPanel(
                                    stripData = stripData,
                                    selected = stripIndex.value,
                                    onPick = { pos -> pager.setCurrentItem(pos, true) },
                                    state = imageState,
                                    onFav = { toggleFavorite() },
                                    onShare = { shareCurrent() },
                                )
                            }
                        }
                    }
                }
            },
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })
    }

    /**
     * 图片解码完成:抽主色 → 重画背景。
     *
     * 主色抽取要缩图,放到 IO 线程;换页时只接受当前页的结果,避免快速滑动时背景来回闪。
     */
    private fun onImageLoaded(index: Int, drawable: android.graphics.drawable.Drawable?) {
        val bmp = (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return
        lifecycleScope.launch {
            val tone = withContext(Dispatchers.Default) {
                runCatching { ImageBackdrop.averageColor(bmp) }.getOrDefault(0)
            }
            if (tone == 0) return@launch
            toneByIndex[index] = tone
            if (index == currentIndex) paintBackdrop(tone, animate = true)
        }
    }

    /** 铺背景:主题底 + 图片主色,260ms 渐变过渡(用户切页时不会硬跳色)。 */
    private fun paintBackdrop(dominant: Int?, animate: Boolean) {
        val target = ImageBackdrop.stops(themeSurface, themeInk, dominant, lightTheme)
        val from = backdropStops
        backdropStops = target
        if (rootView == null) return
        if (!animate || from == null) {
            rootView.background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, target,
            )
            window.navigationBarColor = target[1]
            return
        }
        val drawable = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, from,
        )
        rootView.background = drawable
        val eval = android.animation.ArgbEvaluator()
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260L
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val c0 = eval.evaluate(f, from[0], target[0]) as Int
                val c1 = eval.evaluate(f, from[1], target[1]) as Int
                drawable.colors = intArrayOf(c0, c1)
                window.navigationBarColor = c1
            }
            start()
        }
    }

    /** 把 http/file/content URI 原样交给 Coil,裸本地路径转 File(避免被当成非法 Uri)。 */
    private fun imageData(url: String): Any = when {
        url.startsWith("http://") || url.startsWith("https://") ||
            url.startsWith("file://") || url.startsWith("content://") -> url
        url.isBlank() -> ""
        else -> java.io.File(url)
    }

    /** 三个列表对齐到同一长度(不足补空串),让下标访问始终安全。 */
    private fun normalize() {
        val n = maxOf(vpaths.size, names.size, urls.size)
        if (vpaths.size == n && names.size == n && urls.size == n) return
        val v = ArrayList<String>(n)
        val nm = ArrayList<String>(n)
        val us = ArrayList<String>(n)
        for (i in 0 until n) {
            v.add(vpaths.getOrElse(i) { "" })
            nm.add(names.getOrElse(i) { "" })
            us.add(urls.getOrElse(i) { "" })
        }
        vpaths = v
        names = nm
        urls = us
    }

    /**
     * 离线优先:命中本机缓存(vpath → 已下载文件)时把 http(s) 地址换成 file://,
     * 相册在断网 / 飞行模式下也能翻页;未命中的保留服务端地址。
     */
    private fun applyOfflineSources() {
        if (urls.isEmpty() || vpaths.isEmpty()) return
        // B5:主线程不查库也不扫 stat,只读 OfflineStore 的内存索引(索引由启动时后台预热)。
        // 索引命中但文件已被外部删除时,由 Coil 加载失败后显示占位,不阻塞首帧。
        val hits = runCatching { OfflineStore.localFilesCached(this, vpaths) }.getOrDefault(emptyMap())
        if (hits.isEmpty()) return
        for (i in urls.indices) {
            val file = hits[vpaths.getOrElse(i) { "" }] ?: continue
            urls[i] = "file://" + file.absolutePath
        }
    }

    /** 当前页来自本地缓存时刷新 lastAccess,让「自动清理」按最近播放时间排序。 */
    private fun touchCurrentOffline() {
        val vpath = vpaths.getOrElse(currentIndex) { "" }
        val url = urls.getOrElse(currentIndex) { "" }
        if (vpath.isBlank() || !url.startsWith("file://")) return
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { OfflineStore.touch(this@ImageActivity, vpath) } }
        }
    }

    private fun updateChrome() {
        titleText.value = names.getOrElse(currentIndex) { "" }.ifBlank { getString(R.string.image_default_name) }
        indexText.value = "${currentIndex + 1} / ${urls.size}"
        // 保存只对 http(s) 网络图片开放,其余置灰但仍显示。
        canSaveImage.value = isHttp(urls.getOrElse(currentIndex) { "" })
        loadImageMeta()
        touchCurrentOffline()
    }

    /** 点击画面切换顶栏 / 底栏显隐(Compose 侧按 200ms 淡入淡出)。 */
    private fun toggleChrome() {
        chromeVisible.value = !chromeVisible.value
    }

    // ---------- 保存 ----------

    private fun saveCurrent() {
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
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { saveToTree(tree, url, name) }
            val where = UiPrefs.downloadTreeName(this@ImageActivity).ifBlank { getString(R.string.download_dir_default) }
            toast(if (ok) getString(R.string.saved_to_named, where) else getString(R.string.save_failed_retry))
        }
    }

    /** 下载 http(s) 图片字节流,写入用户选的 SAF 下载目录。 */
    private fun saveToTree(treeUri: String, url: String, fileName: String): Boolean {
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

    private fun shareCurrent() {
        val url = urls.getOrElse(currentIndex) { "" }
        if (url.isBlank()) {
            toast(getString(R.string.image_nothing_to_share))
            return
        }
        val name = names.getOrElse(currentIndex) { "" }
        lifecycleScope.launch {
            val uri = withContext(Dispatchers.IO) { prepareShareUri(url, name) }
            if (uri == null) {
                toast(getString(R.string.share_failed_retry))
                return@launch
            }
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                startActivity(Intent.createChooser(send, getString(R.string.image_share_title)))
            } catch (_: Exception) {
                toast(getString(R.string.share_no_target))
            }
        }
    }

    private fun prepareShareUri(url: String, rawName: String): Uri? {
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

    // ---------- v6 信息卡 ----------

    /** 拉取 EXIF / 位置信息填充底部信息卡;失败时保留占位符。 */
    private fun loadImageMeta() {
        val vp = vpaths.getOrElse(currentIndex) { "" }
        val name = names.getOrElse(currentIndex) { "" }.ifBlank { vp.substringAfterLast('/') }
        imageState.shotText = "—"
        imageState.dimText = "—"
        imageState.sizeText = "—"
        imageState.positionText = vp.substringBeforeLast('/', "").ifBlank { "—" }
        imageState.cameraText = "—"
        imageState.libraryText = "—"
        lifecycleScope.launch {
            // 收藏状态是 Room 查询,统一进协程(此前主线程 runBlocking,ANR 风险)。
            imageState.favorite = FavoritesStore.isFavorite(this@ImageActivity, vp)
            val info = if (vp.startsWith("/")) {
                withContext(Dispatchers.IO) { runCatching { client.info(vp) }.getOrNull() }
            } else null
            val libs = withContext(Dispatchers.IO) { runCatching { client.libs() }.getOrDefault(emptyList()) }
            if (info != null) {
                if (info.width > 0 && info.height > 0) imageState.dimText = "${info.width}×${info.height}"
                if (info.size > 0) imageState.sizeText = ShareIntake.humanSize(info.size)
                if (info.shotTime > 0) imageState.shotText = stamp(info.shotTime * 1000L)
                if (info.camera.isNotEmpty()) imageState.cameraText = info.camera
            }
            val lib = libs.firstOrNull { vp == "/" + it.id || vp.startsWith("/" + it.id + "/") }
            if (lib != null) {
                imageState.libraryText = lib.name + "/" + lib.id + (if (lib.readOnly) " · " + getString(R.string.files_read_only) else "")
            }
            if (name.isNotBlank()) {
                // 名称无法从 info 取到时保持顶栏一致
            }
        }
    }

    private fun toggleFavorite() {
        val vp = vpaths.getOrElse(currentIndex) { "" }
        if (!vp.startsWith("/")) {
            toast(getString(R.string.image_fav_need_file))
            return
        }
        val ref = FavoritesStore.Ref(
            vpath = vp,
            name = names.getOrElse(currentIndex) { "" }.ifBlank { vp.substringAfterLast('/') },
        )
        lifecycleScope.launch {
            val now = ServerFavorites.toggle(this@ImageActivity, client, ref)
            imageState.favorite = now
            toast(getString(if (now) R.string.image_fav_added else R.string.image_fav_removed))
        }
    }

    // ---------- 详情 ----------

    private fun showInfo() {
        val name = names.getOrElse(currentIndex) { "" }
        val vp = vpaths.getOrElse(currentIndex) { "" }
        val url = urls.getOrElse(currentIndex) { "" }
        lifecycleScope.launch {
            // 局域网内 /api/info 很快;失败时静默降级为仅文件信息
            val info = if (vp.isNotBlank() && vp.startsWith("/")) {
                withContext(Dispatchers.IO) { runCatching { client.info(vp) }.getOrNull() }
            } else null
            val rows = mutableListOf<InfoRow>()
            rows += InfoRow(getString(R.string.label_file_name), name.ifBlank { "—" })
            rows += InfoRow(getString(R.string.label_virtual_path), vp.ifBlank { "—" }, mono = true)
            rows += InfoRow(getString(R.string.label_url), url.ifBlank { "—" }, mono = true)
            if (info != null) {
                if (info.width > 0 && info.height > 0) rows += InfoRow(getString(R.string.exif_size), "${info.width}×${info.height}")
                if (info.size > 0) rows += InfoRow(getString(R.string.exif_bytes), ShareIntake.humanSize(info.size))
                if (info.shotTime > 0) rows += InfoRow(getString(R.string.exif_shot), stamp(info.shotTime * 1000L))
                if (info.camera.isNotEmpty()) rows += InfoRow(getString(R.string.exif_camera), info.camera)
                if (info.lens.isNotEmpty()) rows += InfoRow(getString(R.string.exif_lens), info.lens)
                if (info.focalLength.isNotEmpty()) rows += InfoRow(getString(R.string.exif_focal), info.focalLength)
                if (info.fNumber.isNotEmpty()) rows += InfoRow(getString(R.string.exif_aperture), info.fNumber)
                if (info.exposure.isNotEmpty()) rows += InfoRow(getString(R.string.exif_shutter), info.exposure)
                if (info.iso > 0) rows += InfoRow(getString(R.string.exif_iso), info.iso.toString())
            }
            sheets.show {
                InfoSheet(
                    InfoSheetState(
                        title = getString(R.string.image_details_title),
                        subtitle = name.ifBlank { getString(R.string.image_default_name) },
                        sections = listOf(InfoSection(getString(R.string.image_details_title), rows)),
                        closeLabel = getString(R.string.action_close),
                    ),
                    onDismiss = { sheets.dismiss() },
                )
            }
        }
    }

    private fun stamp(ms: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))

    // ---------- 工具 ----------

    private fun isHttp(url: String) = url.startsWith("http://") || url.startsWith("https://")

    private fun sanitize(name: String): String =
        name.replace(Regex("[^\\w.\\-]"), "_").trim('_', '.', '-')
            .ifBlank { "image_${System.currentTimeMillis()}.jpg" }

    private fun toast(msg: String) {
        Snack.show(msg)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** B4:动图原始字节上限 —— 超过 32MB 视为异常图,直接走失败态,避免一次解码撑爆堆。 */
    private val MAX_IMAGE_BYTES = 32L * 1024 * 1024

    // ---------- 动图(GIF) ----------

    /** 按文件名或 URL(去查询串)判断是否为 GIF,交给动画解码而不是 Coil 的静态首帧。 */
    private fun isGifUrl(url: String, name: String): Boolean {
        if (name.lowercase().endsWith(".gif")) return true
        return url.lowercase().substringBefore('?').endsWith(".gif")
    }

    /** 取图片原始字节:网络走本 Activity 的 OkHttp(URL 已含 token),本地直接读文件。 */
    private fun fetchBytes(url: String): ByteArray? = try {
        when {
            url.startsWith("http://") || url.startsWith("https://") -> {
                val req = Request.Builder().url(url).build()
                httpClient.newCall(req).execute().use { r ->
                    val body = if (r.isSuccessful) r.body else null
                    if (body == null || body.contentLength() > MAX_IMAGE_BYTES) null else readLimited(body.byteStream())
                }
            }
            url.isBlank() -> null
            else -> {
                val f = if (url.startsWith("file://")) Uri.parse(url).path?.let { File(it) } else File(url)
                f?.takeIf { it.isFile && it.length() <= MAX_IMAGE_BYTES }?.readBytes()
            }
        }
    } catch (_: Exception) {
        null
    }

    /** 读取至多 [MAX_IMAGE_BYTES] 的字节;超限返回 null(服务端返回的 contentLength 可能未知)。 */
    private fun readLimited(input: java.io.InputStream): ByteArray? = input.use {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = it.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_IMAGE_BYTES) return null
            out.write(buf, 0, n)
        }
        out.toByteArray()
    }

    /** 把 GIF 字节解码成可播放动画的 Drawable:API 28+ 用 ImageDecoder,旧版本退回 Movie。 */
    private fun decodeAnimated(bytes: ByteArray): Drawable? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // AnimatedImageDrawable 不会自己开始播放,必须显式 start(),否则只停在第一帧。
            val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes)))
            if (d is android.graphics.drawable.AnimatedImageDrawable) {
                d.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
                d.start()
            }
            d
        } else {
            Movie.decodeByteArray(bytes, 0, bytes.size)?.let { MovieDrawable(it) }
        }
    } catch (_: Exception) {
        null
    }

    /**
     * API 28 以下的 GIF 兜底实现:`android.graphics.Movie` 虽已废弃但可用,
     * 按自身 intrinsic 尺寸绘制(ImageView 的 MATRIX 会先把画布缩放到目标大小)。
     */
    private class MovieDrawable(private val movie: Movie) : Drawable() {
        private var startMs = 0L
        private val tick = Runnable { invalidateSelf() }

        override fun getIntrinsicWidth(): Int = movie.width()
        override fun getIntrinsicHeight(): Int = movie.height()

        override fun draw(canvas: Canvas) {
            val now = android.os.SystemClock.uptimeMillis()
            if (startMs == 0L) startMs = now
            val dur = movie.duration().let { if (it <= 0) 1000 else it }
            movie.setTime(((now - startMs) % dur).toInt())
            movie.draw(canvas, 0f, 0f)
            unscheduleSelf(tick)
            scheduleSelf(tick, now + 16)
        }

        override fun setAlpha(alpha: Int) {}

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    // ---------- 可缩放图片 ----------

    /**
     * 支持双指缩放(1x~5x,中心跟随手指)、双击 2.5x/复原、放大后单指拖动平移。
     * 放大时禁止父级 ViewPager2 拦截横向滑动,避免与翻页冲突。
     */
    class ZoomableImageView(ctx: Context) : AppCompatImageView(ctx) {

        /** 单击(非双击)回调,用于切换顶栏/底栏显隐。 */
        var onTap: (() -> Unit)? = null

        private val maxScale = 5f
        private var zoom = 1f // 相对「适屏基准」的缩放倍数,1f = 适屏
        private val matrix = Matrix()
        private val vals = FloatArray(9)
        private var lastX = 0f
        private var lastY = 0f

        private val scaleDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val target = (zoom * detector.scaleFactor).coerceIn(1f, maxScale)
                val applied = target / zoom
                if (applied != 1f) {
                    // 以双指焦点为缩放中心,跟随手指。
                    matrix.postScale(applied, applied, detector.focusX, detector.focusY)
                    zoom = target
                    imageMatrix = matrix
                    fixTranslate()
                }
                return true
            }
        })

        private val gestureDetector = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onTap?.invoke()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (zoom > 1.05f) {
                    resetToFit()
                } else {
                    val target = 2.5f
                    val applied = target / zoom
                    matrix.postScale(applied, applied, e.x, e.y)
                    zoom = target
                    imageMatrix = matrix
                    fixTranslate()
                }
                return true
            }
        })

        init {
            // Kotlin 不继承父类的嵌套类型,ScaleType 需全限定。
            scaleType = android.widget.ImageView.ScaleType.MATRIX
            isClickable = true
        }

        override fun setImageDrawable(drawable: Drawable?) {
            super.setImageDrawable(drawable)
            // 图片尺寸要等 View 完成布局才知道:先算一次(未布局时是空操作),
            // 真正的适屏交给 onLayout(见下),不依赖 post 的执行时机。
            resetToFit()
            post { if (zoom <= 1.02f) resetToFit() }
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            // 关键兜底:大图首次进入时 drawable 可能在布局前就设好,post 里 width 还是 0,
            // 矩阵留成 1:1(4000px 原图直接铺满屏)。这里在真正拿到尺寸后再适屏一次。
            if (zoom <= 1.02f) resetToFit()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            // 未放大时跟随尺寸变化重新适屏(如旋转、分屏)。
            if (zoom <= 1.02f) post { resetToFit() }
        }

        // 无障碍:自定义触摸处理需同时提供 performClick,让 TalkBack 的「点击」动作生效。
        override fun performClick(): Boolean {
            super.performClick()
            return true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            // 放大状态禁止父级(ViewPager2)拦截,否则横滑会被翻页吃掉。
            parent?.requestDisallowInterceptTouchEvent(zoom > 1.02f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.x
                    lastY = event.y
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!scaleDetector.isInProgress && zoom > 1.02f) {
                        val dx = event.x - lastX
                        val dy = event.y - lastY
                        if (abs(dx) + abs(dy) > 2f) {
                            matrix.postTranslate(dx, dy)
                            imageMatrix = matrix
                            fixTranslate()
                        }
                        lastX = event.x
                        lastY = event.y
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            return true
        }

        /** 按 drawable 尺寸与 View 尺寸计算居中适屏初始矩阵。 */
        fun resetToFit() {
            val d = drawable
            val dw = d?.intrinsicWidth?.toFloat() ?: 0f
            val dh = d?.intrinsicHeight?.toFloat() ?: 0f
            val vw = width.toFloat()
            val vh = height.toFloat()
            matrix.reset()
            zoom = 1f
            if (dw <= 0f || dh <= 0f || vw <= 0f || vh <= 0f) {
                imageMatrix = matrix
                return
            }
            val fit = min(vw / dw, vh / dh)
            matrix.postScale(fit, fit)
            matrix.postTranslate((vw - dw * fit) / 2f, (vh - dh * fit) / 2f)
            imageMatrix = matrix
        }

        /** 限制平移:内容小于视口时居中,大于视口时不允许拖出边界。 */
        private fun fixTranslate() {
            val d = drawable ?: return
            val dw = d.intrinsicWidth.toFloat()
            val dh = d.intrinsicHeight.toFloat()
            if (dw <= 0f || dh <= 0f) return
            matrix.getValues(vals)
            val total = vals[Matrix.MSCALE_X]
            val cw = dw * total
            val ch = dh * total
            val vw = width.toFloat()
            val vh = height.toFloat()
            vals[Matrix.MTRANS_X] = if (cw <= vw) (vw - cw) / 2f else vals[Matrix.MTRANS_X].coerceIn(vw - cw, 0f)
            vals[Matrix.MTRANS_Y] = if (ch <= vh) (vh - ch) / 2f else vals[Matrix.MTRANS_Y].coerceIn(vh - ch, 0f)
            matrix.setValues(vals)
            imageMatrix = matrix
        }
    }

    // ---------- 翻页适配器 ----------

    private inner class ImagePagerAdapter(
        private val urls: List<String>,
        private val names: List<String>,
    ) : RecyclerView.Adapter<ImagePagerAdapter.Holder>() {

        inner class Holder(
            itemView: View,
            val zoom: ZoomableImageView,
            val progress: CircularProgressIndicator,
            val errorBox: LinearLayout,
        ) : RecyclerView.ViewHolder(itemView)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            // 每页 = 可缩放图片 + 加载中圈 + 失败提示,全部代码构建,避免额外布局文件。
            val root = FrameLayout(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                // 透明底:让根布局的深灰渐变透过来,图片左右留白处不再是死黑。
                setBackgroundColor(Color.TRANSPARENT)
            }
            val zoom = ZoomableImageView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                onTap = { toggleChrome() }
            }
            val progress = CircularProgressIndicator(ctx).apply {
                isIndeterminate = true
                setIndicatorColor(Color.WHITE)
                trackThickness = dp(3)
                layoutParams = FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER)
            }
            val errorBox = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                visibility = View.GONE
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
                addView(TextView(ctx).apply {
                    text = ctx.getString(R.string.image_load_failed)
                    setTextColor(Color.WHITE)
                    textSize = 15f
                })
                addView(TextView(ctx).apply {
                    text = ctx.getString(R.string.image_tap_retry)
                    setTextColor(Color.parseColor("#7FB4FF"))
                    textSize = 14f
                    setPadding(0, dp(10), 0, 0)
                })
            }
            root.addView(zoom)
            root.addView(progress)
            root.addView(errorBox)
            return Holder(root, zoom, progress, errorBox)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.zoom.resetToFit()
            bindLoad(holder, position)
        }

        override fun getItemCount(): Int = urls.size

        private fun bindLoad(holder: Holder, position: Int) {
            holder.progress.visibility = View.VISIBLE
            holder.errorBox.visibility = View.GONE
            holder.errorBox.setOnClickListener { bindLoad(holder, position) }
            val url = urls.getOrElse(position) { "" }
            // GIF 动图:Coil 默认只解首帧,这里单独取字节解码成动画 Drawable 播放。
            if (isGifUrl(url, names.getOrElse(position) { "" })) {
                // B4:原来是每次都起一个裸 Thread(快速翻页会堆几十个线程、不受生命周期约束、
                // 结果还可能回填到已复用的 ViewHolder 上)。改为 Activity 作用域协程 + URL 标签校验。
                holder.zoom.tag = url
                lifecycleScope.launch(Dispatchers.IO) {
                    val bytes = fetchBytes(url)
                    val d = bytes?.let { decodeAnimated(it) }
                    withContext(Dispatchers.Main) {
                        if (holder.zoom.tag != url) return@withContext
                        holder.progress.visibility = View.GONE
                        if (d != null) {
                            holder.errorBox.visibility = View.GONE
                            holder.zoom.setImageDrawable(d)
                            holder.zoom.post { holder.zoom.resetToFit() }
                        } else {
                            holder.errorBox.visibility = View.VISIBLE
                        }
                    }
                }
                return
            }
            holder.zoom.load(toData(url)) {
                crossfade(true)
                listener(object : ImageRequest.Listener {
                    override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                        holder.progress.visibility = View.GONE
                        holder.errorBox.visibility = View.GONE
                        onImageLoaded(position, result.drawable)
                        // 图片解码完成后再按视口重算缩放:onBind 时 drawable 还是旧图/空图,
                        // 提前 resetToFit 会把 4000px 原图按 1:1 画出来(看起来像铺满背景)。
                        holder.zoom.post { holder.zoom.resetToFit() }
                    }

                    override fun onError(request: ImageRequest, result: ErrorResult) {
                        holder.progress.visibility = View.GONE
                        holder.errorBox.visibility = View.VISIBLE
                    }
                })
            }
        }

        /** http/file/content 直接交给 Coil;裸本地路径转 File,避免解析成非法 Uri。 */
        private fun toData(url: String): Any = imageData(url)
    }
}
