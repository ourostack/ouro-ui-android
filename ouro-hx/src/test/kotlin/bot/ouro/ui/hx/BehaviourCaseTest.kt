// Core's behaviour cases (`behaviour` in vendor/core/components/<name>.spec.json) replayed on the kit's components: each
// starts from a spec case, sends inputs by pointer, keyboard and assistive technology, and compares what an agent reads,
// what the app hears, where focus is and what is announced after each. One test per case; each prints the line the
// cross-kit grid reads (`behaviour <spec>/<case id>: pass`), which CI's build job shows.
package bot.ouro.ui.hx

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import bot.ouro.ui.hx.composed.ComposedJson
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalTestApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h1000dp")
class BehaviourCaseTest(private val name: String) {
    companion object {
        private val components = listOf("button", "switch", "select", "dialog", "sheet")

        /** A spec's behaviour cases, read without Android's org.json, which is a stub where parameters are read. */
        private fun behaviour(spec: String) = ((ComposedJson.parse(File("../vendor/core/components/$spec.spec.json").readText()) as Map<*, *>)["behaviour"] as List<*>).map { it as Map<*, *> }

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "behaviour {0}")
        fun names(): List<Array<Any>> = components.flatMap { spec -> behaviour(spec).map { arrayOf<Any>("$spec/${it["id"]}") } }
    }

    @get:Rule
    val rule = createComposeRule()

    private val manager = shadowOf(ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(AccessibilityManager::class.java))

    /** As with TalkBack on: Compose sends accessibility events only while a service listens. */
    @Before
    fun a_screen_reader_is_on() {
        manager.setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
        manager.setEnabled(true)
        manager.setTouchExplorationEnabled(true)
    }

    private lateinit var modes: InputModeManager
    /** How many events had been sent when the case was drawn. */
    private var drawn = 0
    private val fired = mutableListOf<FiredEvent>()
    private var checked by mutableStateOf(false)
    private var value by mutableStateOf<String?>(null)
    private var open by mutableStateOf(false)
    private var shown by mutableStateOf<(@Composable () -> Unit)?>(null)

    // Drawing the start case, with an app that does what the component asks and keeps what it heard.

    @Composable
    private fun Draw(c: SpecCase, opener: ReplayTarget.Node?, presentation: OuroPresentation) {
        val p = c.props
        when (c.kind) {
            // The case's button runs an action, whose label its one stop gives.
            "button" -> OuroButton(p.optString("label").ifEmpty { c.focusOrder.single().substringAfter('"').removeSuffix("\"") }, onPress = { fired += FiredEvent("press", origin = OuroPress.origin?.wire) })
            "switch" -> OuroSwitch(p.getString("label"), checked, { fired += FiredEvent("change", it); checked = it }, description = c.text("description"), required = p.optBoolean("required"))
            "select" -> OuroSelect(
                p.getString("label"), value, { fired += FiredEvent("change", it); value = it },
                c.slot("options")!!.split(", ").map { OuroSelectOption(it.lowercase(), it) },
                placeholder = c.text("placeholder"), error = c.text("error"), required = p.optBoolean("required"),
            )
            "dialog" -> {
                OuroButton(opener!!.name, onPress = { open = true })
                OuroDialog(
                    open,
                    ::close,
                    p.getString("title"), hideTitle = p.optBoolean("hideTitle"), description = c.text("description"), closeLabel = c.text("closeLabel") ?: "Close", presentation = presentation,
                    footer = if (c.slot("footer") != null) ({ SlotWords(c, "footer") }) else null, content = c.slot("content")?.let { words -> { NameField(words) } },
                )
            }
            "sheet" -> {
                if (opener != null) OuroButton(opener.name, onPress = { open = true })
                OuroSheet(
                    open, ::close, p.getString("title"), hideTitle = p.optBoolean("hideTitle"), description = c.text("description"), closeLabel = c.text("closeLabel") ?: "Close",
                    side = OuroSide.entries.first { it.name.equals(c.text("side") ?: "bottom", ignoreCase = true) }, modal = p.optBoolean("modal", true),
                    content = c.slot("content")?.let { words -> { TallList(words.split(", ")) } },
                )
            }
            else -> error("no renderer for ${c.kind}. Fix: add one to BehaviourCaseTest.")
        }
    }

    private fun close(reason: OuroCloseReason) {
        fired += FiredEvent("close", reason = when (reason) { OuroCloseReason.Escape -> "escape"; OuroCloseReason.CloseButton -> "close-button"; OuroCloseReason.OutsidePress -> "outside-press"; OuroCloseReason.Drag -> "drag" })
        open = false
    }

    /** The sheet's list, taller than the screen so it scrolls. Its first row is the slot's one stop. */
    @Composable
    private fun TallList(words: List<String>) = Column {
        words.forEachIndexed { i, word -> BasicText(word, Modifier.fillMaxWidth().height(120.dp).then(if (i == 0) Modifier.testTag("slot:content").focusable() else Modifier)) }
    }

    /** The dialog's "Name field": a text box, which TalkBack goes to when it takes focus. */
    @Composable
    private fun NameField(words: String) {
        var text by remember { mutableStateOf("Lemon orzo") }
        BasicTextField(text, { text = it }, Modifier.testTag("slot:content").semantics { contentDescription = words }, singleLine = true)
    }

    // Reading the screen.

    private fun windows(): List<SemanticsNode> = rule.onAllNodes(isRoot()).fetchSemanticsNodes()
    private fun all(): List<SemanticsNode> = windows().flatMap { it.within() }

    /** The nodes of the window on top, which is the page when nothing is open over it. */
    private fun top(): List<SemanticsNode> = windows().last().within()
    private fun on(n: SemanticsNode): SemanticsNodeInteraction = rule.onNode(SemanticsMatcher("node ${n.id}") { it.id == n.id })

    private fun targetOf(n: SemanticsNode, kind: String): ReplayTarget {
        n.tag()?.takeIf { it.startsWith("slot:") }?.let { return ReplayTarget.Slot(it.removePrefix("slot:")) }
        // The list a select opens is a window of its own, and holds only its options.
        return if (kind == "select" && windows().size > 1) ReplayTarget.Slot("options", n.name()) else ReplayTarget.Node(n.role(), n.name())
    }

    private fun find(t: ReplayTarget, kind: String): SemanticsNode =
        top().firstOrNull { (it.config.contains(SemanticsActions.OnClick) || it.config.contains(SemanticsProperties.Focused)) && targetOf(it, kind) == t } ?: error("$name: $t isn't on the screen")

    /** What TalkBack and an agent read, from the component's own node: never from what the test holds. */
    private fun state(c: SpecCase): Map<String, Any?> = buildMap {
        for (n in all()) {
            n.config.getOrNull(SemanticsProperties.ToggleableState)?.let { put("checked", it == ToggleableState.On) }
            // A node that can collapse is expanded, and one that can expand is collapsed: how Android says which.
            if (n.config.contains(SemanticsActions.Collapse)) put("expanded", true) else if (n.config.contains(SemanticsActions.Expand)) put("expanded", false)
            if (c.kind == "select" && (n.config.contains(SemanticsActions.Collapse) || n.config.contains(SemanticsActions.Expand))) {
                // The words shown are its value only when its state says them too; a placeholder isn't one.
                val shown = n.texts().joinToString(" ")
                if (n.config.getOrNull(SemanticsProperties.StateDescription)?.startsWith(shown) == true) put("value", shown)
            }
        }
        if (c.overlay) put("open", all().any { it.config.getOrNull(SemanticsProperties.PaneTitle) == c.props.getString("title") })
    }

    private fun live(): Map<Int, String> = all().filter { it.config.contains(SemanticsProperties.LiveRegion) }.associate { it.id to it.name() }

    /**
     * What TalkBack says since [from] beyond the focused node: a pane that opened, an announcement, a live region's new
     * words, and the text it lands on.
     */
    private fun announced(from: Int, before: Map<Int, String>): List<String> {
        val events = manager.sentAccessibilityEvents.drop(from)
        val told = events.filter { e ->
            e.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT ||
                e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.contentChangeTypes and AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED == 0
        }.flatMap { e -> e.text.map { it.toString() } }.filter { it.isNotEmpty() }
        val opened = events.any { it.contentChangeTypes and AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED != 0 }
        val landed = if (opened) landing()?.takeIf { it.role() == "text" && !it.focused() }?.name() else null
        return told + listOfNotNull(landed) + live().filter { (id, words) -> id in before && before[id] != words && words.isNotEmpty() }.values
    }

    /**
     * Where TalkBack goes when a panel opens: the text box with focus, or else the first thing after the title.
     * tools/talkback-probe.sh hears the real one do both on CI's emulator.
     */
    private fun landing(): SemanticsNode? =
        top().firstOrNull { it.focused() && it.config.contains(SemanticsActions.SetText) } ?: top().firstOrNull { it.role() != "group" && it.role() != "heading" }

    /**
     * Goes there as TalkBack does, once per panel: by asking the window to give that node accessibility focus. TalkBack may
     * not have said the title until then, so nothing may be announced before it.
     */
    private fun land() {
        if (windows().size < 2) return
        val node = landing() ?: return
        rule.runOnUiThread {
            val provider = (node.root as ViewRootForTest).view.accessibilityNodeProvider
            if (provider.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) == null) {
                val early = manager.sentAccessibilityEvents.drop(drawn).filter { it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT }
                check(early.isEmpty()) { "announced ${early.map { it.text }} before TalkBack reached the panel, when it may not have said the title" }
                check(provider.performAction(node.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)) { "TalkBack couldn't go to ${node.name()}" }
            }
        }
    }

    // Sending an input.

    private val keys = mapOf("Tab" to Key.Tab, "Enter" to Key.Enter, "Space" to Key.Spacebar, "Escape" to Key.Escape, "ArrowUp" to Key.DirectionUp, "ArrowDown" to Key.DirectionDown, "ArrowLeft" to Key.DirectionLeft, "ArrowRight" to Key.DirectionRight)

    private fun send(input: ReplayInput, kind: String) {
        when {
            input.key != null -> on(top().firstOrNull { it.focused() } ?: windows().last()).performKeyInput {
                val key = keys.getValue(input.key.removePrefix("Shift+"))
                if (input.key.startsWith("Shift+")) withKeyDown(Key.ShiftLeft) { pressKey(key) } else pressKey(key)
            }
            input.dismiss -> on(top().first { it.config.contains(SemanticsActions.Dismiss) }).performSemanticsAction(SemanticsActions.Dismiss)
            input.drag != null -> drag(input.drag)
            input.outside -> on(windows().last()).performTouchInput { click(Offset(4f, 4f)) }
            input.origin == "pointer" -> on(find(input.press!!, kind)).performClick()
            else -> on(find(input.press!!, kind)).performSemanticsAction(SemanticsActions.OnClick)
        }
        settle(kind)
    }

    /** A finger down a tenth of the way into the viewport, which must be on the slot's own content, scrolled to its top. */
    private fun drag(d: ReplayDrag) {
        val viewport = top().single { it.config.contains(SemanticsProperties.VerticalScrollAxisRange) }
        val scroll = viewport.config[SemanticsProperties.VerticalScrollAxisRange]
        check(scroll.maxValue() > 0f && scroll.value() == 0f) { "slot ${d.slot} must overflow and be scrolled to its top, not ${scroll.value()} of ${scroll.maxValue()}" }
        val box = viewport.boundsInRoot
        val from = Offset(box.width / 2f, box.height * (1f - d.distance) / 2f)
        val content = top().first { it.tag() == "slot:${d.slot}" }.boundsInRoot
        check(content.contains(box.topLeft + from)) { "the drag would start at ${box.topLeft + from}, outside slot ${d.slot}'s first row $content" }
        on(viewport).performTouchInput { swipe(from, from + Offset(0f, height * d.distance), d.durationMs) }
    }

    /** Lets focus move and Compose send what it batches for screen readers, ten times a second. */
    private fun settle(kind: String) {
        repeat(2) {
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(1000)
            rule.waitForIdle()
            if (kind == "dialog" || kind == "sheet") land()
        }
    }

    /**
     * Draws the case from its start with the dialog as [form], sends each input in turn and says what differed. A step that
     * can't be sent, such as a press on a button that never appeared, ends the case with that as its last problem.
     */
    private fun replay(spec: String, case: Map<*, *>, form: OuroPresentation): List<String> {
        val start = case["start"] as Map<*, *>
        val steps = OuroReplay.steps(case["steps"])
        val c = SpecCase.of(spec).first { it.id == start["case"] }
        drawn = manager.sentAccessibilityEvents.size
        rule.runOnUiThread {
            open = c.overlay && (start["state"] as? Map<*, *>)?.get("open") != false
            checked = c.props.optBoolean("checked")
            value = c.text("value")
            shown = { Draw(c, OuroReplay.target(start["opener"]) as ReplayTarget.Node?, form) }
        }
        val observed = mutableListOf<StepObservation>()
        val stopped = runCatching { observe(spec, c, start, steps, observed) }.exceptionOrNull()
        runCatching {
            rule.runOnUiThread { shown = null }
            settle(spec)
        }
        if (stopped == null) return OuroReplay.problems(steps, observed)
        val at = steps.getOrNull(observed.size)?.let { "Step ${observed.size + 1} (${OuroReplay.inputWords(it.input)})" } ?: "The case"
        return OuroReplay.problems(steps.take(observed.size), observed) + "$at couldn't be replayed: ${"$stopped".replace(Regex("\\s+"), " ")}"
    }

    private fun observe(spec: String, c: SpecCase, start: Map<*, *>, steps: List<BehaviourStep>, observed: MutableList<StepObservation>) {
        settle(spec)
        OuroReplay.target(start["focus"])?.let { t ->
            // A person at a keyboard: in touch mode Android gives a button no focus.
            rule.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
            on(find(t, spec)).performSemanticsAction(SemanticsActions.RequestFocus)
            settle(spec)
        }
        for (step in steps) {
            fired.clear()
            val from = manager.sentAccessibilityEvents.size
            val before = live()
            send(step.input, spec)
            observed += StepObservation(state(c), fired.toList(), top().firstOrNull { it.focused() }?.let { targetOf(it, spec) }, announced(from, before))
        }
    }

    @Test
    fun replays() {
        val (spec, id) = name.split("/")
        val case = behaviour(spec).first { it["id"] == id }
        val unknown = OuroReplay.unknown(case)
        if (unknown.isNotEmpty()) {
            val words = "this replay doesn't know ${unknown.joinToString(", ")}"
            // The replay waits at an older core release than the case, which may use what that release didn't have.
            val apart = CoreRelease.here.apart(CoreRelease.REPLAY, "vendor/core/components/$spec.spec.json")
            if (apart != null) println(OuroReplay.waitingLine(spec, id, "$words: $apart"))
            assumeTrue(words, apart == null)
            val problems = listOf("$words. Fix: teach OuroReplay and BehaviourCaseTest.")
            println(OuroReplay.line(spec, id, problems))
            fail(problems.single())
        }
        rule.setContent {
            modes = LocalInputModeManager.current
            OuroTheme(LIGHT.theme, dark = false, increasedContrast = false, reduceMotion = true) {
                Box(Modifier.fillMaxSize()) { Column { shown?.invoke() } }
            }
        }
        // A phone gets the dialog as a bottom sheet, so it must behave as the centred one does.
        val forms = if (spec == "dialog") listOf(OuroPresentation.Dialog, OuroPresentation.Sheet) else listOf(OuroPresentation.Auto)
        val problems = forms.flatMap { form -> replay(spec, case, form).map { if (form == OuroPresentation.Sheet) "As a bottom sheet: $it" else it } }
        println(OuroReplay.line(spec, id, problems))
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
}
