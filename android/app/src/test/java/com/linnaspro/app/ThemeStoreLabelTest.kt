package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 批次1 i18n:i18n 词条化后,ThemeStore 的每个主题都带一个字符串资源 id([ThemeStore.T.labelRes]),
 * 供设置页渲染主题名。这里守几个不变量:
 * 1. 十套主题、key 两两不同;
 * 2. 每个 labelRes 与 style 都是非零的合法资源 id(资源存在性由 I18nGuardTest 的
 *    everyStringHasEnglishTranslation 与编译期 R 生成保证);
 * 3. 各主题显示名词条两两不同,避免设置页出现两个同名色块;
 * 4. 兼容读取方 `.label` 仍返回主题 key(旧中文文案已迁往字符串资源)。
 */
class ThemeStoreLabelTest {

    @Test
    fun tenThemesWithDistinctKeys() {
        val themes = ThemeStore.all
        assertEquals(10, themes.size)
        assertEquals(10, themes.map { it.key }.toSet().size)
    }

    @Test
    fun everyThemeHasValidLabelRes() {
        for (t in ThemeStore.all) {
            assertTrue("主题 ${t.key} 的 labelRes 不应为 0", t.labelRes != 0)
            assertTrue("主题 ${t.key} 的 style 资源不应为 0", t.style != 0)
        }
    }

    @Test
    fun labelsDifferAcrossThemes() {
        val resIds = ThemeStore.all.map { it.labelRes }
        assertEquals(10, resIds.toSet().size)
    }

    @Test
    fun compatLabelReturnsKey() {
        for (t in ThemeStore.all) {
            assertEquals("兼容 .label 应返回 key", t.key, t.label)
        }
    }
}
