// "Got an idea?": how the board reads its page of ideas and what it says about each, ported from ouro-ui-core's
// src/ideas.mts. The rule's page is core's standard/hx/ideas.md, and vendor/core/ideas.cases.json holds the words and the
// cases every kit's copy passes (IdeasCasesTest).
package bot.ouro.ui.hx.ideas

import bot.ouro.ui.hx.OuroAccessibleName
import bot.ouro.ui.hx.composed.ComposedJson
import java.text.Normalizer
import java.util.Locale

/** A drawing of an idea, by the names `OuroIdeasStore.picture` knows its pictures by. */
data class OuroIdeaDrawing(
    /** The app's screen with the idea pencilled on it. */
    val screen: String,
    /** What the drawing shows, in words: what TalkBack reads, and what shows when the picture doesn't. */
    val says: String,
    /** The pencil lines alone, on a clear background. */
    val alone: String? = null,
)

/** Where one of the person's own ideas stands. */
enum class OuroIdeaState(val wire: String) {
    /** Sent, with no answer yet. */
    Sent("sent"),

    /** "Is this what you meant?" */
    Asked("asked"),
    Yes("yes"),
    No("no"),

    /** It's in the app. */
    In("in"),
}

/** Where somebody else's idea stands. */
enum class OuroIdeaPlace(val wire: String) {
    Idea("idea"),
    Building("building"),

    /** It's in the app. */
    In("in"),
    No("no"),
}

/** One of the person's own ideas. */
data class OuroIdeaMine(
    val id: String,
    /** The idea as the person wrote it. Give it back as it was sent: the board knows by it whether a change arrived. */
    val words: String,
    val state: OuroIdeaState,
    /** What came back, in the app's words. */
    val answer: String? = null,
    /** What it would do, in one line. */
    val line: String? = null,
    val drawing: OuroIdeaDrawing? = null,
    /** Where in the app it is, once it's in. */
    val spot: String? = null,
    /** There's news on it that the person hasn't seen. */
    val unseen: Boolean = false,
    /** It's in a newer version than the one that's open. */
    val update: Boolean = false,
    /** Its words can still change. */
    val canChange: Boolean = state == OuroIdeaState.Sent || state == OuroIdeaState.Asked,
    /** The state in the service's own word, which `OuroIdeasStore.saw` hands back. */
    val given: String = state.wire,
) {
    companion object {
        /** One of the person's own ideas from a service's JSON. Throws [IllegalArgumentException] when it can't be read. */
        fun read(json: String): OuroIdeaMine = requireNotNull(readMine(ComposedJson.parse(json))) { "That isn't an idea this version can read." }
    }
}

/** Somebody else's idea. It has no field for whose it is, because the board never says. */
data class OuroIdeaOther(
    val id: String,
    /** Null once its sender took it back. */
    val words: String?,
    val place: OuroIdeaPlace,
    val answer: String? = null,
    val line: String? = null,
    val drawing: OuroIdeaDrawing? = null,
    /** This person said they want it. */
    val wanted: Boolean = false,
    /** How many others want it. It shows only to somebody who wants it too, and only when there's anyone. */
    val count: Int? = null,
    /** False for an idea of the app's own. */
    val canReport: Boolean = true,
    val spot: String? = null,
    val unseen: Boolean = false,
    val update: Boolean = false,
) {
    companion object {
        /** Somebody else's idea from a service's JSON. Throws [IllegalArgumentException] when it can't be read. */
        fun read(json: String): OuroIdeaOther = requireNotNull(readOther(ComposedJson.parse(json))) { "That isn't an idea this version can read." }
    }
}

/** A finished thing somebody else asked for, which this person hasn't met yet. */
data class OuroIdeaNew(val id: String, val spot: String, val name: String)

/** The board as one person sees it. */
data class OuroIdeasPage(
    /** False while sending is shut. */
    val open: Boolean = true,
    val yours: List<OuroIdeaMine> = emptyList(),
    val others: List<OuroIdeaOther> = emptyList(),
    val new: OuroIdeaNew? = null,
    /** The companies whose AI reads an idea first, when it differs from what the app said. */
    val readBy: List<String>? = null,
) {
    companion object {
        /**
         * The page a service's JSON holds. What this version can't read is left out and the rest stays, so a newer
         * service never empties the board. Throws [IllegalArgumentException] when it is no page at all.
         */
        fun read(json: String): OuroIdeasPage = readPage(ComposedJson.parse(json))
    }
}

/**
 * What a store throws to refuse with a reason to show, such as "That idea isn't here any more." After any other exception
 * the board takes the call as one that may have arrived, and asks the person to try again.
 */
class OuroIdeasRefusal(val says: String) : Exception(says)

/** The board's words, which Ouro UI's kits share. */
internal object IdeasWords {
    const val title = "Got an idea?"
    const val yourIdea = "Your idea"
    const val yours = "Yours"
    const val building = "Being built"
    const val ideas = "Ideas"
    const val findRest = "Start writing to find the rest."
    const val addPicture = "Add a picture"
    const val removePicture = "Take the picture off"
    const val pictureAdded = "Added. Only we see it."
    const val pictureFailed = "That picture didn't open. Try another."
    const val send = "Send"
    const val sending = "Sending"
    const val sent = "Sent. You'll usually get an answer in a few minutes."
    const val replaces = "This replaces what you sent."
    const val leaveIt = "Leave it as it was"
    const val shut = "We're behind, so this is shut for now."
    const val meant = "Is this what you meant?"
    const val question = "We like it! Is this what you meant?"
    const val yes = "Yes, that!"
    const val changeWords = "Change my words"
    const val seeOthers = "See the other ideas"
    const val notNow = "Not now"
    const val showMe = "Show me"
    const val takeDown = "Take it down"
    const val tellMe = "Tell me on this {device}"
    const val want = "I want this"
    const val wantBuilding = "Tell me when it's in"
    const val wantedIn = "You wanted this too"
    const val willTell = "We'll tell you when it's in the app."
    const val report = "Report this"
    const val takeBack = "Take back my ideas"
    const val takeBackSays = "This takes down everything you've sent, and everything you said you want."
    const val takeBackYes = "Take them back"
    const val takeBackNo = "Keep them"
    const val newer = "It's in the newest version. Update the app to get it."
    const val isNew = "New"
    const val anIdea = "An idea"
    const val tryAgain = "Try again"
    const val didNotLoad = "This didn't load. Check your connection."
    const val didNotSend = "That didn't send. Check your connection and send it again."
    const val didNotGoThrough = "That didn't go through. Check your connection and try again."
    const val newInApp = "New in {app}"
    const val newThing = "New: {name}"
    const val everyoneSees = "Everyone can see your idea, without your name."
    const val onlyWeSee = "Only we see your idea."
    const val oneReads = "{company}'s AI reads it first."
    const val moreRead = "{companies} AI read it first."
    const val tellMePhone = "Tell me on my phone"
    const val loading = "Loading ideas"
    const val expanded = "Expanded"
    const val collapsed = "Collapsed"
    const val noAnswer = "No answer yet."
    const val yesPlain = "Yes! We'll tell you when it's in the app."
    const val noPlain = "We're not doing this one."
    const val wantedByOne = "You and 1 other want this. We'll tell you when it's in the app."
    const val wantedByMore = "You and {count} others want this. We'll tell you when it's in the app."
    const val newsDrawing = "There's a drawing of your idea"
    const val newsAnswer = "There's an answer"
    const val newsIn = "It's in: {words}"
    const val newsWantedIn = "Something you wanted is in"
    const val newsWanted = "There's news on one you wanted"
}

private fun Map<*, *>.text(key: String): String? = this[key]?.let { it as? String ?: throw IllegalArgumentException("The store gave \"$key\" as something other than words.") }

private fun Map<*, *>.flag(key: String): Boolean? = this[key]?.let { it as? Boolean ?: throw IllegalArgumentException("The store gave \"$key\" as something other than true or false.") }

private fun Map<*, *>.needed(key: String): String = requireNotNull(text(key)) { "The store left out \"$key\"." }

private fun Map<*, *>.list(key: String): List<*> = this[key].let { if (it == null) emptyList<Any>() else it as? List<*> ?: throw IllegalArgumentException("The store gave \"$key\" as something other than a list.") }

private fun Map<*, *>.whole(key: String): Int {
    val value = this[key] ?: return 0
    val number = (value as? Number)?.toDouble()
    require(number != null && number % 1.0 == 0.0) { "The store gave \"$key\" as something other than a whole number." }
    return number.toInt()
}

/** What [read] makes of some fields, or null when they can't be read: that part is left out, and the rest stays. */
private fun <T> readable(value: Any?, read: (Map<*, *>) -> T): T? = (value as? Map<*, *>)?.let {
    try {
        read(it)
    } catch (_: IllegalArgumentException) {
        null
    }
}

private fun readDrawing(value: Any?) = readable(value) { OuroIdeaDrawing(screen = it.needed("screen"), says = it.needed("says"), alone = it.text("alone")) }

// A state newer than this file has no words here, so its idea is left out rather than shown wrong.
private val states = OuroIdeaState.entries.associateBy { it.wire } + mapOf("deciding" to OuroIdeaState.Sent, "kept" to OuroIdeaState.No)
private val places = OuroIdeaPlace.entries.associateBy { it.wire }

internal fun readMine(value: Any?): OuroIdeaMine? = readable(value) {
    val from = it.needed("state")
    val state = requireNotNull(states[from]) { "\"$from\" is not a state this version knows." }
    OuroIdeaMine(
        id = it.needed("id"),
        words = it.needed("words"),
        state = state,
        answer = it.text("answer"),
        line = it.text("line"),
        drawing = readDrawing(it["drawing"]),
        spot = it.text("spot"),
        unseen = it.flag("unseen") ?: false,
        update = it.flag("update") ?: false,
        canChange = it.flag("canChange") ?: (state == OuroIdeaState.Sent || state == OuroIdeaState.Asked),
        given = from,
    )
}

internal fun readOther(value: Any?): OuroIdeaOther? = readable(value) {
    val place = it.needed("place")
    val count = it.whole("count")
    val wanted = it.flag("wanted") ?: false
    OuroIdeaOther(
        id = it.needed("id"),
        words = it.text("words"),
        place = requireNotNull(places[place]) { "\"$place\" is not a place this version knows." },
        answer = it.text("answer"),
        line = it.text("line"),
        drawing = readDrawing(it["drawing"]),
        wanted = wanted,
        count = count.takeIf { wanted && count > 0 },
        canReport = it.flag("canReport") ?: true,
        spot = it.text("spot"),
        unseen = it.flag("unseen") ?: false,
        update = it.flag("update") ?: false,
    )
}

internal fun readPage(value: Any?): OuroIdeasPage {
    require(value is Map<*, *>) { "That isn't a page of ideas." }
    val readBy = value["readBy"] as? List<*>
    return OuroIdeasPage(
        open = value.flag("open") ?: true,
        yours = value.list("yours").mapNotNull(::readMine),
        others = value.list("others").mapNotNull(::readOther),
        new = readable(value["new"]) { OuroIdeaNew(it.needed("id"), it.needed("spot"), it.needed("name")) },
        readBy = readBy?.filterIsInstance<String>()?.takeIf { it.size == readBy.size },
    )
}

/** The words to show for a failure: the service's own after a refusal, or [otherwise]. */
internal fun problemWords(error: Exception, otherwise: String): String = (error as? OuroIdeasRefusal)?.says ?: otherwise

/** What the writer says before Send: who can see the idea, and whose AI reads it first. */
internal fun beforeSend(whoSees: String?, board: Boolean, readBy: List<String>): String {
    val who = whoSees ?: if (board) IdeasWords.everyoneSees else IdeasWords.onlyWeSee
    val owned = readBy.map { "$it's" }
    return when (owned.size) {
        0 -> who
        1 -> "$who ${IdeasWords.oneReads.replace("{company}", readBy[0])}"
        2 -> "$who ${IdeasWords.moreRead.replace("{companies}", owned.joinToString(" and "))}"
        else -> "$who ${IdeasWords.moreRead.replace("{companies}", owned.dropLast(1).joinToString(", ") + ", and " + owned.last())}"
    }
}

/** What came back on one of the person's own ideas. [sent] is what to say right after they sent it here. */
internal fun comeBack(idea: OuroIdeaMine, sent: String? = null): String? = when (idea.state) {
    OuroIdeaState.Sent -> idea.answer ?: sent ?: IdeasWords.noAnswer
    OuroIdeaState.Yes -> idea.answer ?: IdeasWords.yesPlain
    OuroIdeaState.No -> idea.answer ?: IdeasWords.noPlain
    OuroIdeaState.In -> if (idea.update) IdeasWords.newer else idea.answer
    OuroIdeaState.Asked -> idea.answer
}

internal val OuroIdeaOther.canWant get() = place == OuroIdeaPlace.Idea || place == OuroIdeaPlace.Building

/** How many want it with this person, and that they'll hear. Null until they want it: a count is never a reason to. */
internal fun wantedCount(idea: OuroIdeaOther): String? {
    if (!idea.wanted || !idea.canWant) return null
    val count = idea.count ?: 0
    return when {
        count < 1 -> IdeasWords.willTell
        count == 1 -> IdeasWords.wantedByOne
        else -> IdeasWords.wantedByMore.replace("{count}", String.format(Locale.US, "%,d", count))
    }
}

/** The line under somebody else's idea. */
internal fun statusFor(idea: OuroIdeaOther): String? = when {
    idea.place == OuroIdeaPlace.No -> idea.answer
    idea.place != OuroIdeaPlace.In -> wantedCount(idea)
    idea.update -> IdeasWords.newer
    else -> IdeasWords.wantedIn.takeIf { idea.wanted }
}

// What JavaScript's \s matches, and U+0085, written out because the JVM's \s is ASCII alone.
private val spaces = Regex("[\\u0009-\\u000D\\u0020\\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+")

private fun oneLine(words: String) = words.replace(spaces, " ").trim(' ')

/**
 * A button's name when several on the page share its title: "I want this: a shopping list". It is the title alone when the
 * idea has nothing that can be read aloud in one line.
 */
internal fun nameFor(title: String, words: String?, line: String?, drawing: OuroIdeaDrawing?): String {
    val about = oneLine(words ?: line ?: drawing?.says ?: "")
    return if (about.isEmpty() || about.any { it.category == CharCategory.CONTROL } || OuroAccessibleName.machineIdIn(about) != null) title else "$title: $about"
}

/** The news the row says under "Got an idea?", and the idea it is about. */
internal class IdeasNews(
    val says: String,
    /** The question to ask. */
    val asked: OuroIdeaMine? = null,
    /** The finished idea's id. */
    val arrived: String? = null,
    /** The id of an idea with any other news. */
    val told: String? = null,
)

/** One thing at a time. A question they have read and left gives way to news they haven't seen, or it would hide every later answer. */
internal fun newsFor(page: OuroIdeasPage, drawings: Boolean): IdeasNews? {
    fun ask(idea: OuroIdeaMine) = IdeasNews(if (drawings && idea.drawing != null) IdeasWords.newsDrawing else IdeasWords.newsAnswer, asked = idea)
    fun isIn(id: String, words: String?) = IdeasNews(words?.let { IdeasWords.newsIn.replace("{words}", oneLine(it)) } ?: IdeasWords.newsWantedIn, arrived = id)
    val mine = page.yours.filter { it.unseen }
    val wanted = page.others.filter { it.wanted && it.unseen }
    mine.find { it.state == OuroIdeaState.Asked }?.let { return ask(it) }
    mine.find { it.state == OuroIdeaState.In }?.let { return isIn(it.id, it.words) }
    wanted.find { it.place == OuroIdeaPlace.In }?.let { return isIn(it.id, it.words) }
    mine.firstOrNull()?.let { return IdeasNews(IdeasWords.newsAnswer, told = it.id) }
    wanted.firstOrNull()?.let { return IdeasNews(IdeasWords.newsWanted, told = it.id) }
    return page.yours.find { it.state == OuroIdeaState.Asked }?.let(::ask)
}

// Words too common to find an idea by.
private val common = (
    "the and for you your can could would should that this with have want wish when what from like more make add get let its but not are was were one some " +
        "there they them then than app please into just also how who why all"
    ).split(" ").toSet()

private val marks = Regex("\\p{M}")
private val between = Regex("[^\\p{L}\\p{N}]+")

private fun keys(words: String): List<String> {
    // Capitals first, because ß becomes SS only that way.
    val folded = Normalizer.normalize(words, Normalizer.Form.NFKD).replace(marks, "").uppercase(Locale.ROOT).lowercase(Locale.ROOT)
    return folded.split(between).filter { it.length > 2 && it !in common }
}

/** The board's sections, in order. */
internal data class IdeasSections(
    /** The person's own ideas that aren't in yet. */
    val waiting: List<OuroIdeaMine>,
    /** The person's own ideas that are in. */
    val arrived: List<OuroIdeaMine>,
    /** Everybody else's that are in. */
    val isNew: List<OuroIdeaOther>,
    val building: List<OuroIdeaOther>,
    val ideas: List<OuroIdeaOther>,
    /** Some aren't shown until the person writes. */
    val isCut: Boolean,
)

private const val SHOWN_AT_ONCE = 12

/**
 * The board's sections for what the person is writing. A board with more than twelve in a part is cut to the first twelve,
 * plus any they want or have news on, until their words find the rest. [kept] stay whatever comes of that: news they've
 * just seen, and one they've just stopped wanting, never go from under them.
 */
internal fun sectionsFor(yours: List<OuroIdeaMine>, others: List<OuroIdeaOther>, draft: String, kept: Set<String> = emptySet()): IdeasSections {
    val (arrived, waiting) = yours.partition { it.state == OuroIdeaState.In }
    val isNew = others.filter { it.place == OuroIdeaPlace.In }
    val building = others.filter { it.place == OuroIdeaPlace.Building }
    val ideas = others.filter { it.place == OuroIdeaPlace.No && it.wanted } + others.filter { it.place == OuroIdeaPlace.Idea }
    val parts = listOf(isNew, building, ideas)
    if (parts.all { it.size <= SHOWN_AT_ONCE }) return IdeasSections(waiting, arrived, isNew, building, ideas, isCut = false)
    val written = keys(draft)
    val found = if (written.isEmpty()) emptySet() else parts.flatten().filter { idea ->
        keys("${idea.words.orEmpty()} ${idea.line.orEmpty()}").any { has -> written.any { has.startsWith(it) || it.startsWith(has) } }
    }.mapTo(mutableSetOf()) { it.id }
    fun cut(part: List<OuroIdeaOther>): List<OuroIdeaOther> {
        if (found.isNotEmpty()) return part.filter { it.id in found }
        var plain = 0
        return part.filter { it.wanted || it.unseen || it.id in kept || plain++ < SHOWN_AT_ONCE }
    }
    return IdeasSections(waiting, arrived, cut(isNew), cut(building), cut(ideas), isCut = found.isEmpty())
}
