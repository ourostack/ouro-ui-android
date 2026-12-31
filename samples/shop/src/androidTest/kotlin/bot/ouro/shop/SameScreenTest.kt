// Core's list journey on CI's emulator: opens its screen, presses each step's key, and after each step reads what
// Android gives an accessibility service, in the order TalkBack reads it. Writes list.android.json, which CI compares
// with web's reading (vendor/core/ouro-same-screen.mts; the rule is core's standard/hx/same-screen.md).
package bot.ouro.shop

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Rect
import android.view.KeyEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import bot.ouro.ui.hx.OuroScreen
import bot.ouro.ui.hx.OuroTheme
import bot.ouro.ui.hx.composed.ComposedNode
import bot.ouro.ui.hx.composed.OuroScreenRules
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class SameScreenTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation by lazy { instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES) }
    private val device by lazy {
        Configurator.getInstance().uiAutomationFlags = UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        UiDevice.getInstance(instrumentation)
    }

    /**
     * Compose links its nodes in reading order only while an accessibility service is on, and a test's own connection
     * doesn't count as one. So the debug build's small service is on for this test, as TalkBack would be on a phone.
     */
    @Before
    fun turnAServiceOn() {
        device.executeShellCommand("settings put secure enabled_accessibility_services bot.ouro.shop/bot.ouro.shop.speech.SwipeService")
        device.executeShellCommand("settings put secure accessibility_enabled 1")
        val manager = instrumentation.targetContext.getSystemService(AccessibilityManager::class.java)
        repeat(40) {
            if (manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).isNotEmpty()) return
            Thread.sleep(250)
        }
        error("the debug build's accessibility service never came on")
    }

    @After
    fun turnItOff() {
        device.executeShellCommand("settings delete secure enabled_accessibility_services")
        Configurator.getInstance().uiAutomationFlags = 0
    }

    /** One node as a screen reader meets it. [stop] is whether Tab can reach it. */
    private data class Node(val role: String, val name: String, val states: List<String>, val value: String, val stop: Boolean, val box: List<Double>)

    // What the accessibility service sees.

    /** TalkBack lands on these; the words inside one are read as part of it, not as nodes of their own. */
    private fun AccessibilityNodeInfo.landsOn() = isClickable || isFocusable || isScreenReaderFocusable

    private fun AccessibilityNodeInfo.children() = (0 until childCount).mapNotNull { getChild(it) }

    private fun AccessibilityNodeInfo.control(): String? = when (className) {
        "android.widget.Button" -> "button"
        "android.widget.CheckBox", "android.widget.Switch" -> "checkbox"
        "android.widget.EditText" -> "textbox"
        else -> null
    }

    /** A control that holds other nodes is a plain View to Android: Compose puts its role on a wordless node inside it. */
    private fun AccessibilityNodeInfo.roleInside() = children()
        .firstNotNullOfOrNull { c -> c.control().takeIf { !c.landsOn() && c.text.isNullOrEmpty() && c.contentDescription.isNullOrEmpty() } }

    private fun AccessibilityNodeInfo.role(): String? = when {
        isHeading -> "heading"
        control() != null -> control()
        landsOn() && roleInside() != null -> roleInside()
        className == "android.widget.ImageView" -> "image"
        className == "android.widget.ProgressBar" -> "progressbar"
        collectionInfo != null -> "group"
        collectionItemInfo != null -> "listitem"
        !text.isNullOrEmpty() -> "text"
        landsOn() && !isClickable && !isFocusable && name().isNotEmpty() -> "text"
        else -> null
    }

    /** Its description, else its words, else the words inside it that TalkBack reads with it. */
    private fun AccessibilityNodeInfo.name(): String {
        fun said(n: AccessibilityNodeInfo): List<String> = (n.contentDescription ?: n.text)?.toString()?.takeIf { it.isNotEmpty() }?.let { listOf(it) }
            ?: n.children().filter { !it.landsOn() }.flatMap { said(it) }
        return if (landsOn()) said(this).joinToString(", ") else (contentDescription ?: text ?: "").toString()
    }

    /** Every node under [root], containers before what they hold, ordered by the "read this before that" links TalkBack follows. */
    private fun inReadingOrder(root: AccessibilityNodeInfo): List<Pair<AccessibilityNodeInfo, Boolean>> {
        class Found(val node: AccessibilityNodeInfo, val depth: Int, val inside: Boolean, val under: MutableList<Int> = mutableListOf())
        val all = mutableListOf<Found>()
        fun collect(n: AccessibilityNodeInfo, depth: Int, inside: Boolean, parents: List<Int>) {
            n.refresh()
            val at = all.size
            all += Found(n, depth, inside && !n.landsOn())
            for (p in parents + at) all[p].under += at
            for (c in n.children()) collect(c, depth + 1, inside || n.landsOn(), parents + at)
        }
        collect(root, 0, false, emptyList())
        val index = all.withIndex().associate { (i, f) -> f.node to i }
        val next = all.withIndex().mapNotNull { (i, f) -> f.node.traversalBefore?.let { index[it] }?.let { i to it } }.toMap()
        val place = mutableMapOf<Int, Int>()
        for (start in next.keys - next.values.toSet()) {
            var i: Int? = start
            while (i != null && i !in place) { place[i] = place.size; i = next[i] }
        }
        assertTrue("Android gave no reading order for this screen", place.isNotEmpty())
        // A container is read as TalkBack enters it, so it takes the place of the first thing in it.
        val key = all.indices.map { i -> all[i].under.mapNotNull { place[it] }.minOrNull() ?: Int.MAX_VALUE }
        return all.indices.sortedWith(compareBy({ key[it] }, { all[it].depth }, { it })).map { all[it].node to all[it].inside }
    }

    private val density get() = instrumentation.targetContext.resources.displayMetrics.density

    private fun read(): List<Node> {
        val frame = rule.onNodeWithTag("journey").fetchSemanticsNode().positionOnScreen
        fun dp(px: Float) = (px / density * 100).roundToInt() / 100.0
        val root = automation.rootInActiveWindow ?: return emptyList()
        return inReadingOrder(root).filter { (n, inside) -> !inside && n.isVisibleToUser }.mapNotNull { (n, _) ->
            val role = n.role()
            check(role != null || !n.landsOn()) { "a stop with no role core has a name for: $n" }
            if (role == null) return@mapNotNull null
            val b = Rect().also { n.getBoundsInScreen(it) }
            val states = listOfNotNull("checked".takeIf { n.isCheckable && n.isChecked }, "disabled".takeIf { !n.isEnabled }, "focused".takeIf { n.isFocused }, "invalid".takeIf { n.isContentInvalid }, "selected".takeIf { n.isSelected })
            val value = n.stateDescription ?: n.text.takeIf { role == "textbox" } ?: ""
            Node(role, n.name(), states, value.toString(), n.isFocusable && n.isEnabled, listOf(dp(b.left - frame.x), dp(b.top - frame.y), dp(b.width().toFloat()), dp(b.height().toFloat())))
        }
    }

    /** The screen once two readings, taken apart, agree: Compose tells accessibility services of a change a moment after it. */
    private fun settled(): List<Node> {
        rule.waitForIdle()
        var last: List<Node>? = null
        repeat(20) {
            Thread.sleep(700)
            val now = read()
            if (now.isNotEmpty() && now == last) return now
            last = now
        }
        error("the screen never settled: $last")
    }

    // Driving it.

    private fun press(key: String): List<Node> {
        when (key) {
            "Tab" -> device.pressKeyCode(KeyEvent.KEYCODE_TAB)
            "Shift+Tab" -> device.pressKeyCode(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)
            "Enter" -> device.pressKeyCode(KeyEvent.KEYCODE_ENTER)
            else -> error("no Android key for $key yet. Fix: add it to SameScreenTest.")
        }
        return settled()
    }

    private fun <T> opened(run: (List<Node>) -> T): T {
        // As a person finds it, before a key is touched: nothing has focus.
        instrumentation.setInTouchMode(true)
        val intent = Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java).putExtra("screen", "list").putExtra("dark", false)
        return ActivityScenario.launch<MainActivity>(intent).use { run(settled()) }
    }

    private fun List<Node>.focused(): String? = singleOrNull { "focused" in it.states }?.name

    /** The stops Tab reaches, by name, from [screen] until one comes round again. */
    private fun walk(screen: List<Node>): List<String> {
        val out = listOfNotNull(screen.focused()).toMutableList()
        repeat(12) {
            val at = press("Tab").focused()
            if (at == null || at in out) return out
            out += at
        }
        error("Tab never came round: $out")
    }

    /** A row's actions sit above its content on the screen, so reading by height would reach them first. */
    @Test
    fun a_row_is_read_before_its_content_and_its_content_before_its_actions() {
        fun button(id: String, label: String) = ComposedNode(id, "Screen.Button", mapOf("label" to label), emptyList())
        val row = ComposedNode(
            "maya", "Screen.Item",
            mapOf("title" to "Maya", "description" to "6 minutes ago", "pressable" to true, "actions" to listOf("react")),
            listOf(button("react", "React"), ComposedNode("said", "Text", mapOf("text" to "A quiet one."), emptyList()), button("like", "Like")),
        )
        // What each stop says, or the first thing inside it says; a group and that first thing are one stop to a person.
        fun words(node: AccessibilityNodeInfo): String? = (node.text ?: node.contentDescription)?.toString()?.takeIf { it.isNotEmpty() }
            ?: node.children().firstNotNullOfOrNull(::words)
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? = node.apply { refresh() }.takeIf { it.isClickable && words(it) == "Maya" } ?: node.children().firstNotNullOfOrNull(::find)
        fun order(): List<String> {
            rule.waitForIdle()
            val first = automation.rootInActiveWindow?.let(::find) ?: return emptyList()
            return generateSequence(first) { it.traversalBefore }.take(50).mapNotNull(::words).toList().let { all -> all.filterIndexed { i, said -> i == 0 || said != all[i - 1] } }
        }
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            activity.onActivity { it.setContent { OuroTheme { OuroScreen(OuroScreenRules.screenCatalog(), row, onEvent = {}) } } }
            val wanted = listOf("Maya", "A quiet one.", "Like", "React")
            var read = order()
            for (i in 0 until 40) { if (read == wanted) break; Thread.sleep(250); read = order() }
            assertEquals(wanted, read)
        }
    }

    @Test
    fun the_list_journey_is_read_as_a_screen_reader_reads_it() {
        val journey = JSONObject(InstrumentationRegistry.getInstrumentation().context.assets.open("list.journey.json").bufferedReader().readText())
        val steps = journey.getJSONArray("steps").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        // The focus order is what Tab does, walked on screens of its own so the journey's steps start where the last one ended.
        val order = mapOf(
            false to opened { walk(it) },
            true to opened { press("Tab"); walk(press("Enter")) },
        )
        val out = JSONObject()
        val size = opened { first ->
            for ((i, step) in steps.withIndex()) {
                val nodes = if (i == 0) first else press(step.getString("key"))
                val stops = order.getValue(nodes.any { it.role == "button" && it.name == "Untitled recipe" })
                assertEquals("${step.getString("id")}: every control Android calls focusable is one Tab reaches", nodes.filter { it.stop }.map { it.name }.sorted(), stops.sorted())
                out.put(step.getString("id"), JSONArray(nodes.map { n ->
                    JSONObject().put("role", n.role).put("name", n.name).also { j ->
                        if (n.states.isNotEmpty()) j.put("states", JSONArray(n.states))
                        if (n.value.isNotEmpty()) j.put("value", n.value)
                        if (n.stop) j.put("focus", stops.indexOf(n.name) + 1)
                        j.put("box", JSONObject().put("x", n.box[0]).put("y", n.box[1]).put("width", n.box[2]).put("height", n.box[3]))
                    }
                }))
            }
            rule.onNodeWithTag("journey").fetchSemanticsNode().size
        }
        val reading = JSONObject()
            .put("journey", journey.getString("name")).put("version", journey.getString("version")).put("platform", "android")
            .put("screen", JSONObject().put("width", (size.width / density).roundToInt()).put("height", (size.height / density).roundToInt()))
            .put("steps", out)
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: error("no additionalTestOutputDir: run this with Gradle's connectedDebugAndroidTest")
        File(folder).mkdirs()
        File(folder, "list.android.json").writeText(reading.toString(2) + "\n")
    }
}
