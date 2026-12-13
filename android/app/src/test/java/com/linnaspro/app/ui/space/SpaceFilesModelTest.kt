package com.linnaspro.app.ui.space

import com.linnaspro.app.SpaceAttachment
import com.linnaspro.app.SpaceMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceFilesModelTest {

    private fun att(id: String, name: String, mime: String, size: Long = 0, created: Long = 0) =
        SpaceAttachment(id = id, name = name, size = size, mime = mime, created = created)

    private fun msg(seq: Long, vararg atts: SpaceAttachment, sender: String = "web", device: String = "PC", created: Long = 0) =
        SpaceMessage(
            seq = seq,
            kind = "file",
            text = "",
            sender = sender,
            clientId = "",
            deviceName = device,
            created = created,
            attachments = atts.toList(),
        )

    @Test
    fun kindByMimeWins() {
        assertEquals(SpaceFileKind.IMAGE, fileKindOf("x.bin", "image/png"))
        assertEquals(SpaceFileKind.VIDEO, fileKindOf("x.bin", "video/mp4"))
        assertEquals(SpaceFileKind.DOC, fileKindOf("x.bin", "application/pdf"))
        assertEquals(SpaceFileKind.DOC, fileKindOf("x.bin", "text/plain"))
    }

    @Test
    fun kindFallsBackToExtension() {
        assertEquals(SpaceFileKind.IMAGE, fileKindOf("a.JPG", ""))
        assertEquals(SpaceFileKind.VIDEO, fileKindOf("clip.mov", "application/octet-stream"))
        assertEquals(SpaceFileKind.DOC, fileKindOf("report.docx", ""))
        assertEquals(SpaceFileKind.DOC, fileKindOf("sheet.xlsx", ""))
        assertEquals(SpaceFileKind.OTHER, fileKindOf("song.mp3", "audio/mpeg"))
        assertEquals(SpaceFileKind.OTHER, fileKindOf("pack.zip", ""))
        assertEquals(SpaceFileKind.OTHER, fileKindOf("noext", ""))
    }

    @Test
    fun formatFileSizeUnits() {
        assertEquals("0 B", formatFileSize(0))
        assertEquals("512 B", formatFileSize(512))
        assertEquals("1.0 KB", formatFileSize(1024))
        assertEquals("1.5 KB", formatFileSize(1536))
        assertEquals("1.0 MB", formatFileSize(1024L * 1024))
        assertEquals("200 MB", formatFileSize(200L * 1024 * 1024))
        assertEquals("1.0 GB", formatFileSize(1024L * 1024 * 1024))
    }

    @Test
    fun collectDedupesByIdAndPrefersAttachmentTime() {
        val entries = collectSpaceFileEntries(
            listOf(
                msg(1, att("a", "one.png", "image/png", created = 111), sender = "me", device = "Phone", created = 10),
                msg(2, att("a", "one.png", "image/png", created = 111), att("b", "two.pdf", "application/pdf", created = 222), created = 20),
            ),
        )
        assertEquals(2, entries.size)
        val a = entries.first { it.attachment.id == "a" }
        assertEquals(111L, a.created)
        assertEquals("me", a.sender)
        assertEquals(1L, a.seq)
    }

    @Test
    fun groupsAreOrderedAndSortedNewestFirst() {
        val groups = groupSpaceFiles(
            collectSpaceFileEntries(
                listOf(
                    msg(1, att("i1", "old.jpg", "image/jpeg", created = 10)),
                    msg(2, att("i2", "new.jpg", "image/jpeg", created = 99)),
                    msg(3, att("v1", "v.mp4", "video/mp4", created = 5)),
                    msg(4, att("o1", "x.zip", "", created = 5)),
                ),
            ),
        )
        assertEquals(listOf(SpaceFileKind.IMAGE, SpaceFileKind.VIDEO, SpaceFileKind.OTHER), groups.map { it.kind })
        // 组内按时间倒序
        assertEquals(listOf("i2", "i1"), groups[0].items.map { it.attachment.id })
        // 没有文档组则不出现
        assertTrue(groups.none { it.kind == SpaceFileKind.DOC })
    }
}
