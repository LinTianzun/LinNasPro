package com.linnaspro.app.ui.me

import android.content.Context

/** 「我的」页分组展开状态的持久化(SharedPreferences,逗号分隔下标)。 */
object MeGroupsPrefs {
    private const val FILE = "me_groups"
    private const val KEY = "expanded"

    fun expanded(ctx: Context): Set<Int> {
        val raw = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
            ?: return defaultExpandedGroups()
        return raw.split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in MeGroupKeys.all }
            .toSet()
            .ifEmpty { emptySet() }
    }

    fun save(ctx: Context, expanded: Set<Int>) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY, expanded.sorted().joinToString(","))
            .apply()
    }
}
