package com.linnaspro.app

import com.linnaspro.app.ui.media.MediaHeaderState
import com.linnaspro.app.ui.media.MediaSort
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaSortTest {

    @Test
    fun sortParamsMatchServerAndWeb() {
        assertEquals("taken", MediaSort.Taken.param)
        assertEquals("name", MediaSort.Name.param)
        assertEquals("size", MediaSort.Size.param)
        assertEquals(3, MediaSort.values().map { it.param }.toSet().size)
    }

    @Test
    fun headerDefaultsToNewest() {
        assertEquals(MediaSort.Taken, MediaHeaderState().sort)
    }
}