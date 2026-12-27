// Core's accessible-name cases, vendored by SHA-256, against the kit's port: each name's problems, in order.
package bot.ouro.ui.hx

import bot.ouro.ui.hx.composed.ComposedJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OuroAccessibleNameTest {
    private val cases = ((ComposedJson.parse(File("../vendor/core/accessible-names.cases.json").readText()) as Map<*, *>)["cases"] as List<*>).map { it as Map<*, *> }

    @Test
    fun every_case_core_gives_has_the_problems_it_says() {
        assertTrue(cases.size >= 40)
        val wrong = cases.mapNotNull { c ->
            val got = OuroAccessibleName.problems(c["name"] as String, c["visible"] as String?).map { it.wire }
            if (got == c["problems"]) null else "${c["why"]} ${ComposedJson.stringify(c["name"])}: $got, not ${c["problems"]}"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun a_fault_says_every_problem_and_its_fix_and_a_good_name_has_none() {
        assertNull(OuroAccessibleName.fault("Add Lemons to list", "Lemons"))
        assertTrue(OuroAccessibleName.fault(null)!!.startsWith("is empty, "))
        val both = OuroAccessibleName.fault("9fceb02", "Save")!!
        assertTrue(both, both.startsWith("holds a hex id, \"9fceb02\", which no person can read or say"))
        assertTrue(both, both.contains(" It also leaves out \"Save\", the words it shows"))
    }
}
