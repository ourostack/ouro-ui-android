package bot.ouro.ui.app

import android.content.Intent
import android.net.Uri
import java.net.URLEncoder

/** The system's pages for core's `share` and `compose`, filled in for the person to send. */
internal object SendPages {
    fun share(input: Json): Intent {
        val words = listOfNotNull(input["text"], input["url"]).joinToString("\n")
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, words)
        (input["subject"] as String?)?.let { send.putExtra(Intent.EXTRA_SUBJECT, it) }
        return Intent.createChooser(send, null)
    }

    fun compose(input: Json): Intent {
        val words = input["text"] as String
        val to = input["to"] as String?
        val send = Intent(Intent.ACTION_SENDTO)
        return if (to != null && '@' in to) send.setData(Uri.parse(emailLink(to, words, input["subject"] as String?)))
        else send.setData(Uri.parse(textLink(to))).putExtra("sms_body", words)
    }

    /** The words of a text go beside its link, where Android says to put them, so nothing in them can change it. */
    fun textLink(to: String?): String = "smsto:" + encoded(to.orEmpty())

    fun emailLink(to: String, words: String, subject: String?): String =
        "mailto:" + encoded(to).replace("%40", "@") + "?" +
            (subject?.let { "subject=" + encoded(it) + "&" }.orEmpty()) +
            // A line in an email link ends in both, by RFC 6068.
            "body=" + encoded(words.replace("\r\n", "\n").replace("\n", "\r\n"))

    private fun encoded(words: String) = URLEncoder.encode(words, "UTF-8").replace("+", "%20")
}
