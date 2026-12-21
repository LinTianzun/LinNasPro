package com.linnaspro.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 压缩包内容预览(/api/zip/list)响应解析单测。 */
@RunWith(RobolectricTestRunner::class)
class ArchiveListingTest {
    @Test
    fun parsesEntriesAndSummary() {
        val o = JSONObject(
            """{"name":"a.zip","size":123,"dir":"sub","total":5,"files":3,"totalSize":4096,"truncated":true,
               "entries":[
                 {"name":"sub/dir/","rel":"dir","isDir":true,"size":2048},
                 {"name":"sub/a.txt","rel":"a.txt","isDir":false,"size":1024,"encrypted":true},
                 {"name":"../evil","rel":"evil","isDir":false,"size":1,"unsafe":true}
               ]}""",
        )
        val listing = ArchiveListing.parse(o)
        assertEquals("a.zip", listing.name)
        assertEquals("sub", listing.dir)
        assertEquals(3, listing.files)
        assertEquals(4096L, listing.totalSize)
        assertTrue(listing.truncated)
        assertEquals(3, listing.entries.size)
        val dir = listing.entries[0]
        assertTrue(dir.isDir)
        assertEquals("dir", dir.rel)
        assertEquals(2048L, dir.size)
        val file = listing.entries[1]
        assertFalse(file.isDir)
        assertTrue(file.encrypted)
        assertTrue(listing.entries[2].unsafe)
    }

    @Test
    fun parsesTextAndToleratesMissingFields() {
        val listing = ArchiveListing.parse(
            """{"name":"b.tar","entries":[{"name":"x/y.mp4","isDir":false,"size":10}]}""",
        )
        assertEquals("b.tar", listing.name)
        assertEquals("", listing.dir)
        assertFalse(listing.truncated)
        assertEquals("y.mp4", listing.entries[0].rel)
        val empty = ArchiveListing.parse("{}")
        assertTrue(empty.entries.isEmpty())
        assertEquals(0, empty.files)
    }
}