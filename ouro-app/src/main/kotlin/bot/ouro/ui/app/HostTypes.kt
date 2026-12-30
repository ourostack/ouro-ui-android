package bot.ouro.ui.app

/** Checks a screen and what a person did on it. The part that draws has these rules, so the decisions only ask. */
internal interface ScreenRules {
    /** Why this tree can't be drawn, or an empty list when it can. [lastGood] is the newest one that could. */
    fun treeProblems(tree: Any?, lastGood: Json?): List<String>

    /** Why this event doesn't count on [tree], the newest one, given the tree [drawn] when the person acted. */
    fun eventProblems(tree: Json, event: Json, drawn: Json): List<String>
}

internal enum class HostPlatform { Web, Phone }

/** What was asked of the app and no brain has finished yet: an errand, a link or a push. */
internal data class InboxEntry(
    val id: String,
    val value: Any?,
    /** How many brains have stopped with it. */
    val tries: Int? = null,
)

/** What a host reads beside the brain's files each time it gets the lock, because another process may have changed it. */
internal data class StoreState(val revision: Long, val unprovedStarts: Int, val inbox: List<InboxEntry>)

internal sealed interface HostInput {
    val now: Long

    /** [store] is null when somebody else has the lock; what the app was opened for is then in the inbox as [errand]. */
    data class Open(
        val platform: HostPlatform,
        override val now: Long,
        val store: StoreState?,
        val start: Json,
        val keepAs: String? = null,
        val errand: InboxEntry? = null,
        val inBack: Boolean = false,
    ) : HostInput

    /** Another process has had the lock for a second. */
    data class LockBusy(override val now: Long) : HostInput
    data class LockAcquired(override val now: Long, val store: StoreState, val start: Json) : HostInput

    /** A `life` or `device` message, never a back, which is [Back]. A link or a push comes with the inbox id it is kept under until a brain has answered it. */
    data class Message(val message: Json, val keepAs: String? = null) : HostInput {
        override val now get() = HostMessages.whole(message["now"]) ?: 0
    }

    /** The person went back. */
    data class Back(override val now: Long) : HostInput

    data class Event(val message: Json, val drawn: Json) : HostInput {
        override val now get() = HostMessages.whole(message["now"]) ?: 0
    }

    data class Reply(val reply: Any?, val generation: Int, override val now: Long) : HostInput
    data class JobResult(val id: String, val generation: Int, val answer: Json, override val now: Long) : HostInput
    data class JobTimeout(val id: String, val generation: Int, override val now: Long) : HostInput
    data class InboxArrived(val entry: InboxEntry, override val now: Long) : HostInput
    data class BrainFault(val generation: Int, override val now: Long, val start: Json) : HostInput
    data class TakeoverAsked(override val now: Long) : HostInput
    data class CarryOn(override val now: Long) : HostInput

    /** Android is about to stop letting the app work in the back. */
    data class TimeUp(override val now: Long) : HostInput

    /** [ran] is how long the app has been running since the last one, or since the message in flight was sent. */
    data class Clock(override val now: Long, val ran: Long, val start: Json) : HostInput
}

internal enum class LockAction { Acquire, Release, Wait }
internal enum class InboxAction { Append, Count, Delete }
internal enum class FallbackReason(val wire: String) {
    StoreInUse("store-in-use"),
    Version("version"),
    BrainStopped("brain-stopped"),
    BadStarts("bad-starts"),
}

/** What the host does next. They are done in order. */
internal sealed interface HostEffect {
    data class Lock(val action: LockAction) : HostEffect
    data class Inbox(val action: InboxAction, val entry: InboxEntry) : HostEffect
    data class Send(val message: Json, val generation: Int) : HostEffect
    data class Draw(val tree: Json) : HostEffect
    data class Focus(val id: String) : HostEffect
    data class Say(val words: String) : HostEffect

    /** Nobody will answer this event, so its part stops waiting. */
    data class RefuseEvent(val id: String, val event: String) : HostEffect
    data class StartJob(val job: Json, val generation: Int) : HostEffect
    data class CancelJob(val id: String, val generation: Int) : HostEffect
    data class Fallback(val reason: FallbackReason) : HostEffect
    data object OfferTakeover : HostEffect
    data object AskTakeover : HostEffect

    /** Who has back from now on. Android has it until it's told otherwise. */
    data class BackGoesTo(val brain: Boolean) : HostEffect

    /** Do what Android does for back. */
    data object PlatformBack : HostEffect
    data class DropBrain(val generation: Int) : HostEffect
    data class PersistStarts(val count: Int) : HostEffect
    data class Report(val reason: String) : HostEffect
}
