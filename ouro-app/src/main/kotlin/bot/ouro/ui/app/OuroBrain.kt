package bot.ouro.ui.app

/**
 * A message or a reply on its way between the host and the app's shared code. Core's `AppHostPacket`.
 *
 * Bytes never go through [json]: a field that holds them has their place in [bytes] instead, counted from 0, and no two
 * fields name the same place. [Core lists those fields](https://github.com/ourostack/ouro-ui-core/blob/main/standard/hx/app-host.md).
 */
class OuroAppPacket(val json: String, val bytes: List<ByteArray> = emptyList())

/**
 * An app's shared code, as the host sees it: one message in, one reply out.
 *
 * The host asks one thing at a time, always on the same thread, and never the main one. A brain that is also
 * [java.io.Closeable] is closed there when the host is done with it. One that throws, or takes ten seconds over a reply,
 * is stopped, and the person sees the app's fallback page.
 */
fun interface OuroBrain {
    suspend fun reply(message: OuroAppPacket): OuroAppPacket
}
