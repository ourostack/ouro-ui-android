// A small ideas service for the tests: it holds ideas as core's standard/hx/ideas.md asks an app's service to, and can lose
// a call on the way, lose its reply, refuse it, or hold it until the test lets it go.
package bot.ouro.ui.hx.ideas

import kotlinx.coroutines.CompletableDeferred
import java.io.IOException

internal class FakeIdeas(var page: OuroIdeasPage = OuroIdeasPage()) : OuroIdeasStore {
    val calls = mutableListOf<String>()
    val seen = mutableListOf<OuroIdeaSeen>()
    val sentIds = mutableListOf<String>()
    val photos = mutableListOf<ByteArray?>()
    private val barred = mutableSetOf<String>()
    private val lostOnTheWay = mutableMapOf<String, Int>()
    private val lostReply = mutableMapOf<String, Int>()
    private val refused = mutableMapOf<String, MutableList<String>>()
    private val held = mutableMapOf<String, CompletableDeferred<Unit>>()
    var pictures: Map<String, ByteArray>? = null

    fun loseCall(call: String, times: Int = 1) { lostOnTheWay[call] = times }
    fun loseReply(call: String, times: Int = 1) { lostReply[call] = times }
    fun refuse(call: String, says: String) { refused.getOrPut(call) { mutableListOf() } += says }
    fun hold(call: String) = CompletableDeferred<Unit>().also { held[call] = it }
    fun mine(id: String) = page.yours.single { it.id == id }
    fun count(call: String) = calls.count { it.substringBefore(' ') == call }

    private fun take(from: MutableMap<String, Int>, call: String) = ((from[call] ?: 0) > 0).also { if (it) from[call] = from[call]!! - 1 }

    private suspend fun <T> on(call: String, about: String = "", work: () -> T): T {
        calls += "$call $about".trim()
        held.remove(call)?.await()
        if (take(lostOnTheWay, call)) throw IOException("no network")
        refused[call]?.removeFirstOrNull()?.let { throw OuroIdeasRefusal(it) }
        val reply = work()
        if (take(lostReply, call)) throw IOException("no reply")
        return reply
    }

    private fun put(idea: OuroIdeaMine) = idea.also { new ->
        page = page.copy(yours = if (page.yours.any { it.id == new.id }) page.yours.map { if (it.id == new.id) new else it } else listOf(new) + page.yours)
    }

    /** The page as it was when it was asked for, as a slow reply holds it. */
    override suspend fun load(): OuroIdeasPage {
        val asked = page
        return on("load") { asked }
    }

    override suspend fun send(id: String, words: String, photo: ByteArray?) = on("send", words) {
        sentIds += id
        photos += photo
        if (id in barred) throw OuroIdeasRefusal("That idea was taken down.")
        page.yours.find { it.id == id } ?: put(OuroIdeaMine(id, words, OuroIdeaState.Sent))
    }

    override suspend fun yes(id: String) = on("yes", id) { put(mine(id).copy(state = OuroIdeaState.Yes, canChange = false)) }

    override suspend fun changeWords(id: String, words: String) = on("changeWords", words) {
        val idea = page.yours.find { it.id == id }
        if (idea == null) barred += id
        if (idea?.canChange != true) throw OuroIdeasRefusal("It's too late to change that one.")
        put(idea.copy(words = words, state = OuroIdeaState.Sent))
    }

    override suspend fun takeDown(id: String) = on("takeDown", id) {
        barred += id
        page = page.copy(yours = page.yours.filter { it.id != id })
    }

    override suspend fun takeAllBack() = on("takeAllBack") {
        page = page.copy(yours = emptyList(), others = page.others.map { it.copy(wanted = false, count = null) })
    }

    override suspend fun want(id: String, wanted: Boolean) = on("want", "$id $wanted") {
        val idea = page.others.single { it.id == id }.copy(wanted = wanted, count = 2.takeIf { wanted })
        page = page.copy(others = page.others.map { if (it.id == id) idea else it })
        idea
    }

    override suspend fun report(id: String) = on("report", id) { page = page.copy(others = page.others.filter { it.id != id }) }

    override suspend fun saw(ideas: List<OuroIdeaSeen>) = on("saw") {
        seen += ideas
        val ids = ideas.map { it.id }
        page = page.copy(yours = page.yours.map { if (it.id in ids) it.copy(unseen = false) else it }, others = page.others.map { if (it.id in ids) it.copy(unseen = false) else it })
    }

    override val picture: (suspend (String) -> ByteArray)?
        get() = pictures?.let { has -> { name -> on("picture", name) { has[name] ?: throw IOException("no picture") } } }
}
