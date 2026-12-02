package com.linnaspro.app

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.TextView
import com.linnaspro.app.domain.NetworkSafety

/**
 * 「公网地址 HTTP 明文」提示文案(非阻断)。
 * 地址框内容变化时由 [bindPublicAddressHint] 控制显隐。
 */
fun publicAddressWarning(ctx: Context): TextView =
    ScreenUi.note(ctx, ctx.getString(R.string.ui_this_address_may_be_reachable))
        .apply {
            setTextColor(ThemeColors.color(ctx, R.attr.lDanger))
            visibility = View.GONE
        }

/** 监听地址输入框,仅在主机可能经公网可达时显示提示;不改变保存 / 连接行为。 */
fun bindPublicAddressHint(input: EditText?, warn: TextView) {
    fun refresh() {
        val addr = input?.text?.toString().orEmpty()
        warn.visibility = if (NetworkSafety.isPubliclyReachable(addr)) View.VISIBLE else View.GONE
    }
    input?.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = refresh()
        override fun afterTextChanged(s: Editable?) = Unit
    })
    refresh()
}
