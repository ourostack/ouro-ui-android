package bot.ouro.ui.hx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreReleaseTest {
    private fun record(vararg held: Pair<String, String?>) =
        CoreRelease(mapOf("coreTag" to "v2.0.0", "files" to held.associate { (path, tag) -> path to if (tag == null) emptyMap() else mapOf("coreTag" to tag) }))

    @Test
    fun a_file_with_its_own_tag_is_at_that_release_and_any_other_at_the_record_s() {
        val r = record("old" to "v1.0.0", "new" to "v2.0.0", "plain" to null)
        assertEquals("old is at core v1.0.0 and plain at v2.0.0", r.apart("old", "plain"))
        assertNull(r.apart("new", "plain"))
        assertNull(r.apart("no such file", "plain"))
    }

    @Test
    fun only_the_name_rule_cases_wait_for_the_name_cases() {
        val names = "vendor/core/composed/cases/invalid-names.json"
        val other = "vendor/core/composed/cases/binding.json"
        val apart = record(CoreRelease.NAMES to "v1.0.0", names to null, other to null)
        assertTrue(CoreRelease.waits(names, apart))
        assertFalse(CoreRelease.waits(other, apart))
        assertFalse(CoreRelease.waits(names, record(CoreRelease.NAMES to "v2.0.0", names to null)))
    }

    @Test
    fun the_files_these_tests_compare_are_recorded() {
        for (path in listOf(CoreRelease.NAMES, CoreRelease.REPLAY, CoreRelease.THEMES, CoreRelease.TOKENS)) assertNotNull(path, CoreRelease.here.of(path))
    }
}
