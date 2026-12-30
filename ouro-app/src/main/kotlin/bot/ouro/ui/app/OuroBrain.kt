package bot.ouro.ui.app

/**
 * An app's shared code, as the host sees it: one message in, one reply out.
 *
 * The host asks one thing at a time, always on the same thread, and never the main one. A brain that is also
 * [java.io.Closeable] is closed there when the host is done with it. One that throws, or takes ten seconds over a reply,
 * is stopped, and the person sees the app's fallback page.
 */
fun interface OuroBrain {
    suspend fun reply(message: OuroPacket): OuroPacket
}

/**
 * A message or a reply: its JSON, and the bytes that go beside it.
 *
 * A field that holds bytes, such as a file's, has their place in [bytes] in the JSON, counted from 0. Give each field an
 * array of its own: a job whose place isn't in the list, or was named by an earlier job, is refused. An array isn't copied
 * on the way, so don't change one once it's in a packet.
 */
class OuroPacket(val json: String, val bytes: List<ByteArray> = emptyList())
