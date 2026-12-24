package com.linnaspro.app.ui.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.Haptics
import com.linnaspro.app.Prefs
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import java.util.Locale

/** 保险箱目录排序字段(与 Web 端 useVaultSort 保持一致)。 */
enum class VaultSortKey { NAME, TIME, SIZE }

data class VaultSortState(val key: VaultSortKey = VaultSortKey.NAME, val desc: Boolean = false)

internal const val VAULT_SORT_KEY_PREF = "vault_sort_key"
internal const val VAULT_SORT_DESC_PREF = "vault_sort_desc"

internal fun vaultSortLoad(): VaultSortState = runCatching {
    val raw = Prefs.get(VAULT_SORT_KEY_PREF, "NAME")
    val key = VaultSortKey.entries.firstOrNull { it.name == raw } ?: VaultSortKey.NAME
    VaultSortState(key, Prefs.getBool(VAULT_SORT_DESC_PREF, defaultVaultSortDesc(key)))
}.getOrDefault(VaultSortState())

internal fun vaultSortSave(s: VaultSortState) {
    runCatching {
        Prefs.set(VAULT_SORT_KEY_PREF, s.key.name)
        Prefs.setBool(VAULT_SORT_DESC_PREF, s.desc)
    }
}

internal fun defaultVaultSortDesc(key: VaultSortKey): Boolean = key != VaultSortKey.NAME

/** 数字感知比较:第2集排在 第10集 前面(与 Web Intl.Collator numeric 口径一致)。 */
internal fun naturalNameCompare(a: String, b: String): Int {
    val x = a.lowercase(Locale.ROOT)
    val y = b.lowercase(Locale.ROOT)
    var i = 0
    var j = 0
    while (i < x.length && j < y.length) {
        val cx = x[i]
        val cy = y[j]
        if (cx.isDigit() && cy.isDigit()) {
            var ie = i
            while (ie < x.length && x[ie].isDigit()) ie++
            var je = j
            while (je < y.length && y[je].isDigit()) je++
            val nx = x.substring(i, ie).trimStart('0')
            val ny = y.substring(j, je).trimStart('0')
            if (nx.length != ny.length) return nx.length - ny.length
            val c = nx.compareTo(ny)
            if (c != 0) return c
            i = ie
            j = je
        } else {
            if (cx != cy) return cx.compareTo(cy)
            i++
            j++
        }
    }
    return (x.length - i) - (y.length - j)
}

/**
 * 保险箱列表的搜索 + 排序(纯函数,便于单测):
 * - 「.. 返回上级」永远排第一,且不被搜索过滤掉;
 * - 目录永远在文件前面,同一组内按字段与方向排序,字段相等时用自然名称兜底;
 * - 搜索匹配名称与存储库名(不区分大小写),空查询返回全部。
 */
internal fun applyVaultListTools(
    items: List<VaultItem>,
    query: String,
    sort: VaultSortState,
): List<VaultItem> {
    val q = query.trim().lowercase(Locale.ROOT)
    val up = items.firstOrNull { it.up }
    val rest = items.filter { it != up }
    val filtered = if (q.isEmpty()) rest else rest.filter {
        it.name.lowercase(Locale.ROOT).contains(q) || (it.libName?.lowercase(Locale.ROOT)?.contains(q) == true)
    }
    val sign = if (sort.desc) -1 else 1
    val primary: (VaultItem, VaultItem) -> Int = when (sort.key) {
        VaultSortKey.NAME -> { a, b -> naturalNameCompare(a.name, b.name) }
        VaultSortKey.TIME -> { a, b -> a.modTime.compareTo(b.modTime) }
        VaultSortKey.SIZE -> { a, b -> a.size.compareTo(b.size) }
    }
    val sorted = filtered.sortedWith { a, b ->
        if (a.isDir != b.isDir) return@sortedWith if (a.isDir) -1 else 1
        val p = primary(a, b) * sign
        if (p != 0) p else naturalNameCompare(a.name, b.name)
    }
    return if (up != null) listOf(up) + sorted else sorted
}

@Composable
private fun VaultSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lin = LocalLinNasColors.current
    Row(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(lin.surfaceHigh)
            .border(1.dp, lin.outline.copy(alpha = 0.55f), RoundedCornerShape(13.dp))
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_search), null, tint = lin.textDim, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    stringResource(R.string.vault_search_hint),
                    fontSize = LinNasType.BODY_SMALL.sp,
                    color = lin.textDim.copy(alpha = 0.7f),
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = LinNasType.BODY_SMALL.sp, color = lin.text),
                cursorBrush = SolidColor(lin.primary),
                modifier = Modifier.fillMaxWidth().testTag("vault-search-input"),
            )
        }
        if (query.isNotEmpty()) {
            val clearDesc = stringResource(R.string.vault_search_clear)
            Box(
                Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onQueryChange("") }
                    .testTag("vault-search-clear"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_close), clearDesc, tint = lin.textDim, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
internal fun VaultListToolbar(
    query: String,
    onQueryChange: (String) -> Unit,
    sort: VaultSortState,
    onSortChange: (VaultSortState) -> Unit,
    shownCount: Int,
    modifier: Modifier = Modifier,
) {
    val lin = LocalLinNasColors.current
    val view = LocalView.current
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VaultSearchField(query, onQueryChange, Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Box {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(lin.surfaceHigh)
                    .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    .clickable {
                        Haptics.selection(view)
                        menuOpen = true
                    }
                    .testTag("vault-sort-btn"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(
                        when {
                            sort.key == VaultSortKey.NAME && !sort.desc -> R.drawable.ic_sort_up
                            sort.desc -> R.drawable.ic_sort_down
                            else -> R.drawable.ic_sort
                        },
                    ),
                    stringResource(R.string.vault_sort),
                    tint = lin.textDim,
                    modifier = Modifier.size(18.dp),
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                val options = listOf(
                    Triple(VaultSortKey.NAME, R.string.vault_sort_name, R.drawable.ic_sort_up),
                    Triple(VaultSortKey.TIME, R.string.vault_sort_time, R.drawable.ic_history),
                    Triple(VaultSortKey.SIZE, R.string.vault_sort_size, R.drawable.ic_archive),
                )
                options.forEach { (key, label, icon) ->
                    val on = sort.key == key
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(label),
                                color = if (on) lin.primary else lin.text,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                fontSize = LinNasType.BODY_SMALL.sp,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                painterResource(icon), null,
                                tint = if (on) lin.primary else lin.textDim,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingIcon = if (on) {
                            { Icon(painterResource(R.drawable.ic_sheet_check), null, tint = lin.primary, modifier = Modifier.size(16.dp)) }
                        } else null,
                        onClick = {
                            menuOpen = false
                            val next = VaultSortState(key, defaultVaultSortDesc(key))
                            vaultSortSave(next)
                            onSortChange(next)
                        },
                        modifier = Modifier.testTag("vault-sort-${key.name.lowercase(Locale.ROOT)}"),
                    )
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                if (sort.desc) R.string.vault_sort_asc else R.string.vault_sort_desc,
                            ),
                            color = lin.textDim,
                            fontSize = LinNasType.BODY_SMALL.sp,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            painterResource(if (sort.desc) R.drawable.ic_sort_up else R.drawable.ic_sort_down), null,
                            tint = lin.textDim, modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        menuOpen = false
                        val next = sort.copy(desc = !sort.desc)
                        vaultSortSave(next)
                        onSortChange(next)
                    },
                    modifier = Modifier.testTag("vault-sort-dir"),
                )
            }
        }
    }
    if (query.isNotEmpty()) {
        val ctx = LocalContext.current
        Text(
            text = if (shownCount > 0) ctx.getString(R.string.vault_search_count, shownCount)
            else ctx.getString(R.string.vault_search_none),
            color = lin.textDim,
            fontSize = LinNasType.CAPTION.sp,
            modifier = Modifier.padding(start = 18.dp, top = 2.dp, bottom = 4.dp),
        )
    }
}