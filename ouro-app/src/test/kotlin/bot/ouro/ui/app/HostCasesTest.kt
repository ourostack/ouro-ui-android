package bot.ouro.ui.app

import bot.ouro.ui.hx.composed.ComposedJson
import java.io.File
import kotlin.io.encoding.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every case in core's app-host.cases.json, replayed through the decisions. None is skipped and none may fail. */
class HostCasesTest {
    private val file = obj(read(ComposedJson.parse(File("../vendor/core/app-host.cases.json").readText())))
    private val cases = (file["cases"] as List<*>).map(::obj)
    private val rules = AppScreenRules(obj(file["parts"]))

    @Test
    fun aRetainedTabPageUsesItsSourceButAnEventFromARemovedTabDoesNot() {
        fun node(id: String, component: String, props: Json, vararg children: Json): Json =
            mapOf("id" to id, "component" to component, "props" to props, "children" to children.toList())
        val button = node("share", "Screen.Button", mapOf("label" to "Share", "exact" to true))
        val feed = node("feed", "Screen.Tab", mapOf("label" to "Feed"), node("feed-page", "Screen.Page", mapOf("title" to "Feed"), button))
        val me = node("me", "Screen.Tab", mapOf("label" to "Me"), node("me-page", "Screen.Page", mapOf("title" to "Me")))
        val source = node("main", "Screen.TabView", mapOf("label" to "Main", "current" to "feed"), feed, me)
        val retained = node("main", "Screen.TabView", mapOf("label" to "Main", "current" to "me"), node("feed", "Screen.Tab", mapOf("label" to "Feed")), me)
        val event = mapOf("id" to "share", "event" to "press")
        assertEquals(emptyList<String>(), rules.treeProblems(retained, source))
        assertEquals(emptyList<String>(), rules.eventProblems(retained, event, source))
        val removed = node("main", "Screen.TabView", mapOf("label" to "Main", "current" to "me"), me)
        assertEquals(listOf("/id: \"share\" is no longer on the screen."), rules.eventProblems(removed, event, source))
        assertEquals(listOf(": An event is { id, event, value?, origin? }."), rules.eventProblems(retained, emptyMap(), source))
    }

    @Test
    fun everyCasePasses() {
        assertTrue("the file holds no cases", cases.isNotEmpty())
        assertEquals("two cases share an id", cases.size, cases.map { it["id"] }.toSet().size)
        val failed = cases.mapNotNull { case -> mismatch(case)?.let { "${case["id"]}: $it" } }
        println("App host cases: ${cases.size - failed.size} of ${cases.size} pass")
        assertTrue("${failed.size} of ${cases.size} cases fail:\n${failed.joinToString("\n") { it.take(700) }}", failed.isEmpty())
    }

    /** How each of core's packets is packed for a brain, or read from one. */
    @Test
    fun everyPacketPasses() {
        val packets = (file["packets"] as List<*>).map(::obj)
        assertTrue("the file holds no packets", packets.isNotEmpty())
        for (case in packets) {
            val why = case["why"] as String
            val value = obj(case["value"])
            val bytes = (case["bytes"] as List<*>).map { Base64.decode(it as String) }
            if (case["only"] == null || case["to"] == "brain") {
                val packed = HostMessages.pack(value)
                assertTrue("$why: packed as ${packed.json}", same(case["json"], ComposedJson.parse(packed.json)))
                if (case["only"] == null) assertTrue("$why: its bytes", same(bytes, packed.bytes))
            }
            if (case["to"] == "brain") {
                val job = case["answers"]?.let { mapOf("id" to value["id"], "kind" to it) }
                assertEquals(why, emptyList<String>(), HostMessages.messageProblems(value, job))
            } else {
                val read = HostMessages.unpack(OuroPacket(ComposedJson.stringify(case["json"]), bytes))
                assertTrue("$why: read as ${written(read)}", same(value, read))
                assertEquals(why, case["only"] == "refused", HostMessages.replyProblems(read).isNotEmpty())
            }
        }
    }

    @Test
    fun bytesAreRefusedWhereNoFieldHoldsThem() {
        fun answered(value: Any?, kind: String? = null) = HostMessages.messageProblems(
            mapOf("v" to 3L, "now" to 1L, "type" to "answer", "id" to "a", "result" to mapOf("ok" to true, "value" to value)),
            kind?.let { mapOf("id" to "a", "kind" to it) },
        )
        val some = byteArrayOf(1)
        assertEquals(emptyList<String>(), answered(some))
        assertEquals(emptyList<String>(), answered(mapOf("body" to some)))
        assertTrue(answered(mapOf("other" to some)).isNotEmpty())
        for (kind in listOf("App.photo", "action", "setting-read")) assertTrue(kind, answered(some, kind).isNotEmpty())
        assertTrue(HostMessages.replyProblems(mapOf("v" to 3L, "say" to some)).isNotEmpty())
        assertTrue(HostMessages.replyProblems(mapOf("v" to 3L, "jobs" to listOf(mapOf("id" to "a", "kind" to "App.photo", "input" to some)))).isNotEmpty())
        fun event(value: Json) = HostMessages.messageProblems(mapOf("v" to 3L, "now" to 1L, "type" to "event", "id" to "a", "event" to "change", "value" to value))
        for (edit in listOf(emptyMap(), mapOf("edit" to 1L))) {
            for (value in listOf(some, mapOf("in" to some), listOf(some))) assertTrue("$edit $value", event(edit + ("value" to value)).isNotEmpty())
            for (value in listOf("words", mapOf("in" to 1L), listOf(true))) assertEquals(emptyList<String>(), event(edit + ("value" to value)))
        }
    }

    @Test
    fun aChangedCaseFails() {
        val case = cases.first { obj(obj((it["steps"] as List<*>)[0])["expect"]).let { e -> (e["effects"] as List<*>).isNotEmpty() } }
        val first = obj((case["steps"] as List<*>)[0])
        val expect = obj(first["expect"])
        fun with(changed: Json) = mismatch(case + ("steps" to listOf(first + ("expect" to changed))))
        assertNull(with(expect))
        assertNotNull(with(expect + ("effects" to (expect["effects"] as List<*>).drop(1))))
        assertNotNull(with(expect + ("state" to mapOf("lock" to "nobody"))))
    }

    /** Core's case takes the field away. Here another part takes over its id, which is the same to the person who typed. */
    @Test
    fun lastWordsCountWhenAnotherPartTakesTheFieldsId() {
        val case = cases.first { it["id"] == "last-words-when-the-field-comes-back" }
        val host = HostDecisions(rules)
        val steps = (case["steps"] as List<*>).map { obj(obj(it)["input"]) }
        steps.take(4).forEach { host.step(input(it)) }
        val note = mapOf("id" to "words", "component" to "Screen.Button", "props" to mapOf("label" to "Note"), "children" to emptyList<Any?>())
        val sent = host.step(input(steps[4] + ("reply" to mapOf("v" to 3L, "tree" to note)))).map(::visible).last()
        assertEquals("send", sent["type"])
        assertEquals(mapOf("text" to "milk", "edit" to 1L), obj(sent["message"])["value"])
        assertEquals("once", listOf("refuse-event"), (host.step(input(steps[3])) + host.step(input(steps[4] + ("reply" to mapOf("v" to 3L))))).map { visible(it)["type"] })
    }

    @Test
    fun largeNumbersAreComparedExactly() {
        assertFalse(same(9007199254740992L, 9007199254740993L))
        assertTrue(same(1L, 1.0))
        assertFalse(same(byteArrayOf(1), byteArrayOf(2)))
    }

    /** The first step that differs from what core says, or null when none does. */
    private fun mismatch(case: Json): String? {
        val host = HostDecisions(rules)
        for ((index, raw) in (case["steps"] as List<*>).withIndex()) {
            val step = obj(raw)
            val expect = obj(step["expect"])
            val at = "step ${index + 1}"
            val got = try {
                host.step(input(obj(step["input"]))).map(::visible)
            } catch (error: Exception) {
                return "$at: $error at ${error.stackTrace.firstOrNull()}"
            }
            if (!same(got, expect["effects"])) {
                return "$at: expected ${written(expect["effects"])}, got ${written(got)}"
            }
            for ((key, value) in obj(expect["state"] ?: emptyMap<String, Any?>())) {
                val now: Any? = when (key) {
                    "phase" -> host.phase.name.lowercase()
                    "lock" -> host.lock.name.lowercase()
                    "revision" -> host.revision
                    "wakeAt" -> host.wakeAt
                    "generation" -> host.generation.toLong()
                    else -> return "$at: this test doesn't know the state $key"
                }
                if (!same(now, value)) {
                    return "$at: $key expected ${ComposedJson.stringify(value)}, got ${ComposedJson.stringify(now)}"
                }
            }
        }
        return null
    }

    private fun input(i: Json): HostInput {
        val now = i["now"] as? Long ?: 0
        val start = i["start"]?.let(::obj).orEmpty()
        return when (i["type"]) {
            "open" -> HostInput.Open(
                platform = if (i["platform"] == "phone") HostPlatform.Phone else HostPlatform.Web,
                now = now,
                store = if (i["lock"] == "acquired") store(obj(i["store"])) else null,
                start = start,
                keepAs = i["keepAs"] as String?,
                errand = i["errand"]?.let { entry(obj(it)) },
                inBack = i["inBack"] == true,
            )
            "lock-busy" -> HostInput.LockBusy(now)
            "lock-acquired" -> HostInput.LockAcquired(now, store(obj(i["store"])), start)
            "message" -> HostInput.Message(obj(i["message"]), i["keepAs"] as String?)
            "event" -> HostInput.Event(obj(i["message"]), obj(i["drawn"]))
            "back" -> HostInput.Back(now)
            "reply" -> HostInput.Reply(i["reply"], generation(i), now)
            "job-result" -> HostInput.JobResult(i["id"] as String, generation(i), obj(i["answer"]), now)
            "job-timeout" -> HostInput.JobTimeout(i["id"] as String, generation(i), now)
            "inbox-arrived" -> HostInput.InboxArrived(entry(obj(i["entry"])), now)
            "brain-fault" -> HostInput.BrainFault(generation(i), now, start)
            "takeover-asked" -> HostInput.TakeoverAsked(now)
            "carry-on" -> HostInput.CarryOn(now)
            "time-up" -> HostInput.TimeUp(now)
            "clock" -> HostInput.Clock(now, i["ran"] as Long, start)
            else -> throw IllegalArgumentException("this test doesn't know the input ${i["type"]}")
        }
    }

    private fun generation(i: Json) = (i["generation"] as Long).toInt()
    private fun store(s: Json) =
        StoreState(s["revision"] as Long, (s["unprovedStarts"] as Long).toInt(), (s["inbox"] as List<*>).map { entry(obj(it)) })

    private fun entry(e: Json) = InboxEntry(e["id"] as String, e["value"], (e["tries"] as Long?)?.toInt())
    private fun written(e: InboxEntry): Json =
        mapOf("id" to e.id, "value" to e.value) + listOfNotNull(e.tries?.let { "tries" to it.toLong() })

    /** An effect as the cases write it, without the generation or a report's reason, which core leaves to each host. */
    private fun visible(e: HostEffect): Json = when (e) {
        is HostEffect.Lock -> mapOf("type" to "lock", "action" to e.action.name.lowercase())
        is HostEffect.Inbox -> mapOf("type" to "inbox", "action" to e.action.name.lowercase(), "entry" to written(e.entry))
        is HostEffect.Send -> mapOf("type" to "send", "message" to e.message)
        is HostEffect.Draw -> mapOf("type" to "draw", "tree" to e.tree)
        is HostEffect.Focus -> mapOf("type" to "focus", "id" to e.id)
        is HostEffect.Say -> mapOf("type" to "say", "words" to e.words)
        is HostEffect.RefuseEvent -> mapOf("type" to "refuse-event", "id" to e.id, "event" to e.event)
        is HostEffect.BackGoesTo -> mapOf("type" to "back-goes-to", "to" to if (e.brain) "brain" else "platform")
        is HostEffect.PlatformBack -> mapOf("type" to "platform-back")
        is HostEffect.StartJob -> mapOf("type" to "start-job", "job" to e.job)
        is HostEffect.CancelJob -> mapOf("type" to "cancel-job", "id" to e.id)
        is HostEffect.Fallback -> mapOf("type" to "fallback", "reason" to e.reason.wire)
        is HostEffect.OfferTakeover -> mapOf("type" to "offer-takeover")
        is HostEffect.AskTakeover -> mapOf("type" to "ask-takeover")
        is HostEffect.DropBrain -> mapOf("type" to "drop-brain")
        is HostEffect.PersistStarts -> mapOf("type" to "persist-starts", "count" to e.count.toLong())
        is HostEffect.Report -> mapOf("type" to "report")
    }

    /** The cases write bytes as `{"$bytes": "<base64>"}`. No message holds that. */
    private fun read(v: Any?): Any? = when (v) {
        is Map<*, *> -> (v["\$bytes"] as? String)?.let { Base64.decode(it) } ?: v.mapValues { read(it.value) }
        is List<*> -> v.map(::read)
        else -> v
    }

    private fun written(v: Any?): String {
        fun plain(x: Any?): Any? = when (x) {
            is ByteArray -> mapOf("\$bytes" to Base64.encode(x))
            is Map<*, *> -> x.mapValues { plain(it.value) }
            is List<*> -> x.map(::plain)
            else -> x
        }
        return ComposedJson.stringify(plain(v))
    }

    private fun obj(v: Any?): Json = HostMessages.obj(v) ?: throw IllegalArgumentException("expected an object, got $v")
}
