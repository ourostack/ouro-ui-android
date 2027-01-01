package bot.ouro.ui.app

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Test

class SendPagesTest {
    @Test fun `nothing in the words can change an email's link`() {
        val link = SendPages.emailLink("a+b&c?@example.com", "50% & more?\nbcc=x#1 + é", "Yes & no")
        assertEquals(
            "mailto:a%2Bb%26c%3F@example.com?subject=Yes%20%26%20no&body=50%25%20%26%20more%3F%0D%0Abcc%3Dx%231%20%2B%20%C3%A9",
            link,
        )
        assertEquals("a+b&c?@example.com?subject=Yes & no&body=50% & more?\r\nbcc=x#1 + é", URI(link).schemeSpecificPart)
        assertEquals("mailto:a@example.com?body=hi", SendPages.emailLink("a@example.com", "hi", null))
    }

    @Test fun `a text goes to one number, or to none yet`() {
        assertEquals("smsto:%2B44%2020%3Fbody%3Dx", SendPages.textLink("+44 20?body=x"))
        assertEquals("smsto:", SendPages.textLink(null))
    }
}
