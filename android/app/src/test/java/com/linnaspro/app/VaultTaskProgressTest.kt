package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 保险箱任务进度:后台任务的种类文案映射。
 * move/copy 是本次为「换存储库 / 复制」补的异步任务,不能退回「导入」文案。
 */
class VaultTaskProgressTest {

    @Test
    fun `export move copy use their own kind labels`() {
        assertEquals(R.string.action_export, vaultTaskKindRes("export"))
        assertEquals(R.string.vault_move_verb, vaultTaskKindRes("move"))
        assertEquals(R.string.vault_copy_verb, vaultTaskKindRes("copy"))
    }

    @Test
    fun `unknown or legacy kind falls back to import`() {
        assertEquals(R.string.action_import, vaultTaskKindRes("import"))
        assertEquals(R.string.action_import, vaultTaskKindRes(""))
    }
}
