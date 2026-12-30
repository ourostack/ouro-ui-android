// Which core release a vendored file is at (core-provenance.json). A case file can stay at the release the Kotlin here
// passes while the rest moves on, so a test that compares two files waits until both are at one release.
package bot.ouro.ui.hx

import bot.ouro.ui.hx.composed.ComposedJson
import org.junit.Assume.assumeTrue
import java.io.File

internal class CoreRelease(private val record: Map<*, *>) {
    fun of(path: String): String? = ((record["files"] as Map<*, *>)[path] as Map<*, *>?)?.let { (it["coreTag"] ?: record["coreTag"]) as String }

    /** Why the two can't be compared yet, or null when they can. A file the record doesn't name never stops a test. */
    fun apart(one: String, other: String): String? {
        val a = of(one) ?: return null
        val b = of(other) ?: return null
        return if (a == b) null else "$one is at core $a and $other at $b"
    }

    companion object {
        const val NAMES = "vendor/core/accessible-names.cases.json"
        const val REPLAY = "vendor/core/replay.cases.json"
        const val THEMES = "vendor/core/same-tree.cases.json"
        const val TOKENS = "ouro-hx/src/main/kotlin/bot/ouro/ui/hx/tokens/OuroTokens.kt"

        val here by lazy { CoreRelease(ComposedJson.parse(File("../core-provenance.json").readText()) as Map<*, *>) }

        /** The composed cases that say which names count, so they change with [NAMES]. */
        private val NAME_RULES = setOf("invalid-names.json", "invalid-bound-names.json", "confirm-names.json", "invalid-update-unnamed-field.json")

        /** Whether a composed case waits, because it is at another release than the name cases the Kotlin passes. */
        fun waits(path: String, release: CoreRelease = here): Boolean {
            val why = if (path.substringAfterLast('/') in NAME_RULES) release.apart(NAMES, path) else null
            if (why != null) println("$path waits: $why")
            return why != null
        }

        fun assumeSame(one: String, other: String) = here.apart(one, other).let { assumeTrue(it ?: "", it == null) }
    }
}
