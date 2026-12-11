package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-19 typography ratchet: Compose screens must reference LinNasType tokens
 * instead of raw `fontSize = 13.sp` literals. Raw sp values scatter the type
 * scale (13/13.5/14/15/16/17 all coexist) and break font-scale accessibility
 * settings silently.
 *
 * Migration is batched by screen; this guard only locks the direction: the raw
 * count may go down, never up. Messages stay ASCII (I18nGuardTest counts CJK
 * strings as violations).
 */
class TypographyGuardTest {

    /**
     * Scan the WHOLE app source, not just `ui/` (2026-12-11 fix): the old
     * `ui/`-only walk left 57 raw sp literals in root-package screens
     * (StorageActivity 16, LibraryAdminActivity 10, SessionsActivity 8, ...)
     * completely unguarded while the 425 baseline described a number that no
     * longer existed. `compose/LinNasDesign.kt` is excluded because it is the
     * token definition itself.
     */
    private fun appSources(): List<File> =
        File("src/main/java/com/linnaspro/app").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.name != "LinNasDesign.kt" }
            .toList()

    private fun rawSpOccurrences(): Int =
        appSources().sumOf { f ->
            val text = f.readText()
            // strip comments so design-rationale notes (e.g. "15.5sp") don't count
            val code = text.lines().filter { it.isNotBlank() && !it.trimStart().startsWith("//") }.joinToString("\n")
            // token refs like LinNasType.CAPTION.sp carry no digits before ".sp",
            // so the digit-anchored regex only sees raw literals
            Regex("[0-9]+(?:\\.[0-9]+)?\\.sp").findAll(code).count()
        }

    @Test
    fun rawSpCountOnlyDecreases() {
        val raw = rawSpOccurrences()
        // Re-baselined 2026-12-11 against the widened scan (whole app minus the
        // token file): 86. The old "425 over ui/" number was stale - ui/ held 8.
        assertTrue(
            "raw font-size sp literals must only decrease (now=$raw, baseline=86); " +
                "new text must use LinNasType tokens",
            raw <= 86,
        )
    }

    @Test
    fun linNasTypeScaleIsReferenced() {
        // the token scale itself must stay wired (guards against a "migration"
        // that deletes LinNasType and leaves raw values everywhere)
        val design = File("src/main/java/com/linnaspro/app/compose/LinNasDesign.kt")
        assertTrue("LinNasDesign.kt must exist", design.isFile)
        val text = design.readText()
        assertTrue("LinNasType must define a scale", text.contains("object LinNasType"))
        assertTrue(text.contains("CAPTION"))
    }
}
