package bot.ouro.ui.app

/**
 * An app's shared code, as the host sees it: one JSON message in, one JSON reply out.
 *
 * The host asks one thing at a time, always on the same thread, and never the main one. A brain that is also
 * [java.io.Closeable] is closed there when the host is done with it. One that throws, or takes ten seconds over a reply,
 * is stopped, and the person sees the app's fallback page.
 */
fun interface OuroBrain {
    suspend fun reply(message: String): String
}
