package com.linnaspro.app.ui.doc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpubImageMarkersTest {
    @Test
    fun parsesValidMarkers() {
        assertEquals("pic1-abcDEF_9", EpubImageMarkers.assetId("[[img:pic1-abcDEF_9]]"))
        assertEquals("abc", EpubImageMarkers.assetId("  [[img:abc]]  "))
        assertTrue(EpubImageMarkers.isImageParagraph("[[img:cover]]"))
    }

    @Test
    fun rejectsUnsafeOrInlineMarkers() {
        assertNull(EpubImageMarkers.assetId("[[img:../secret]]"))
        assertNull(EpubImageMarkers.assetId("文字 [[img:abc]] 结尾"))
        assertNull(EpubImageMarkers.assetId("[[img:]]"))
        assertNull(EpubImageMarkers.assetId("x[[img:abc]]"))
        assertFalse(EpubImageMarkers.isImageParagraph("普通正文"))
    }
}