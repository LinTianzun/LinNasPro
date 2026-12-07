package com.linnaspro.app.ui.a11y

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics

/**
 * 给「自定义容器 + clickable」补上按钮语义(样式 08)。
 *
 * Compose 里 `Modifier.clickable` 挂在 Row/Box/Column 上时不会自动带 role,
 * TalkBack 只会念内容、不说「按钮」,读屏用户不知道这一行可以点。
 * 用法:`Modifier.clickable { … }.asButton("返回")` —— 只加语义,不改视觉、不改布局。
 *
 * 注意:容器内的 Text 会自动合并成语义名称,所以 [label] 一般传 null(交给 Text),
 * 只有「容器里只有图标、没有任何文字」时才需要显式传名称。
 */
fun Modifier.asButton(label: String? = null, buttonRole: Role = Role.Button): Modifier =
    this.semantics {
        role = buttonRole
        if (!label.isNullOrBlank()) contentDescription = label
    }
