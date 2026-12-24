package com.linnaspro.app

import com.linnaspro.app.ui.search.SearchScope
import com.linnaspro.app.ui.search.SEARCH_TYPE_ALL
import com.linnaspro.app.ui.search.SEARCH_TYPE_DIR
import com.linnaspro.app.ui.search.SEARCH_TYPE_FILE
import com.linnaspro.app.ui.search.searchResultTotal
import com.linnaspro.app.ui.search.searchSnippetLines
import com.linnaspro.app.ui.search.searchSpecFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchScopeTest {

    @Test
    fun allScopeRequestsNamesAndContent() {
        val s = searchSpecFor(SearchScope.All, SEARCH_TYPE_ALL)
        assertEquals(SEARCH_TYPE_ALL, s.nameType)
        assertTrue(s.wantsContent)
    }

    @Test
    fun nameScopeHonorsTypeButSkipsContent() {
        val file = searchSpecFor(SearchScope.Name, SEARCH_TYPE_FILE)
        assertEquals(SEARCH_TYPE_FILE, file.nameType)
        assertTrue(!file.wantsContent)
        val dir = searchSpecFor(SearchScope.Name, SEARCH_TYPE_DIR)
        assertEquals(SEARCH_TYPE_DIR, dir.nameType)
    }

    @Test
    fun dirScopeOverridesType() {
        val s = searchSpecFor(SearchScope.Dir, SEARCH_TYPE_ALL)
        assertEquals(SEARCH_TYPE_DIR, s.nameType)
        assertTrue(!s.wantsContent)
    }

    @Test
    fun contentScopeOnlyRequestsContent() {
        val s = searchSpecFor(SearchScope.Content, SEARCH_TYPE_ALL)
        assertNull(s.nameType)
        assertTrue(s.wantsContent)
    }

    @Test
    fun snippetsKeepAtMostTwoNonEmptyLines() {
        val hit = ContentHit(vpath = "/lib1/a.md", name = "a.md", size = 10, snippets = listOf("  ", " first ", "second", "third"))
        assertEquals(listOf("first", "second"), searchSnippetLines(hit))
    }

    @Test
    fun totalAddsBothKinds() {
        assertEquals(7, searchResultTotal(5, 2))
        assertEquals(0, searchResultTotal(0, 0))
    }
}