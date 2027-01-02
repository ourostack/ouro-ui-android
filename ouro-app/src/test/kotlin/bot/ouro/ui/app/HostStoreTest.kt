package bot.ouro.ui.app

import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Turns bytes round, which is enough to show what is on disk isn't what was given. */
internal object TestVault : KeyVault {
    override fun seal(name: String, bytes: ByteArray) = name.toByteArray() + 0 + bytes.reversedArray()
    override fun open(name: String, sealed: ByteArray): ByteArray {
        val head = name.toByteArray() + 0
        if (!sealed.take(head.size).toByteArray().contentEquals(head)) throw JobFailed("damaged", GeneralSecurityException())
        return sealed.drop(head.size).toByteArray().reversedArray()
    }
}

internal fun storeIn(folder: File, version: String = "1", syncFolder: (File) -> Unit = {}, watch: FileWatch? = null) =
    HostStore(File(folder, "data"), File(folder, "control"), TestVault, version, syncFolder, watch)

internal fun reasonOf(what: () -> Unit): String = try {
    what()
    "nothing went wrong"
} catch (failure: JobFailed) {
    failure.reason
}

class HostStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private fun opened(version: String = "1") = storeIn(folder.root, version).also {
        assertTrue(it.tryLock())
        it.read(::fail)
    }

    @Test fun `each file that is saved or gone is told of, and so is what another process may have changed`() {
        val heard = mutableListOf<Pair<String?, Boolean>>()
        val watch = FileWatch { path, saved -> heard += path to saved }
        var syncs = true
        fun open() = storeIn(folder.root, syncFolder = { if (!syncs) throw IOException("full") }, watch = watch).also {
            assertTrue(it.tryLock())
            it.read(::fail)
        }
        fun told(what: () -> Unit): List<Pair<String?, Boolean>> {
            heard.clear()
            what()
            return heard.toList()
        }
        var store = open()
        assertEquals(listOf("a" to true), told { store.writeFile("a", ByteArray(1), Save()) })
        assertEquals(listOf("a" to false), told { store.deleteFile("a", Save()) })
        assertEquals(listOf("a" to false), told { reasonOf { store.deleteFile("a", Save()) } })
        assertEquals(emptyList<Any>(), told { reasonOf { store.writeFile("a", ByteArray(1), Save().also(store::stop)) } })
        store.writeFile("a", ByteArray(1), Save())
        syncs = false
        assertEquals("it went, and something after that failed", listOf("a" to false), told { runCatching { store.deleteFile("a", Save()) } })
        syncs = true
        store.writeSetting("theme", "dark", Save())
        store.unlock()

        assertEquals("nobody else has been there", emptyList<Any>(), told { store = open() })
        store.unlock()
        opened().apply { writeFile("a", ByteArray(2), Save()) }.unlock()
        assertEquals(listOf(null to false), told { store = open() })
        store.unlock()
    }

    @Test fun `what is saved is there for the next brain`() {
        val store = opened()
        store.writeFile("/log", "one".toByteArray(), Save())
        store.writeFile("/log", "two".toByteArray(), Save())
        store.writeSetting("theme", mapOf("dark" to true), Save())
        store.writeKey("token", "secret".toByteArray(), Save())
        store.unlock()

        val next = storeIn(folder.root)
        assertTrue(next.tryLock())
        assertEquals(4, next.read(::fail).revision)
        assertEquals("two", String(next.readFile("/log")))
        assertEquals(mapOf("dark" to true), next.readSetting("theme"))
        assertEquals("secret", String(next.readKey("token")))
        val onDisk = folder.root.walk().filter { it.isFile }.map { it.readText() }
        assertFalse(onDisk.any { "secret" in it })
        next.unlock()
    }

    @Test fun `a path is only a name`() {
        val store = opened()
        val paths = listOf("a", "/a", "a/b", "../a", "..", "a\u0000b", "é".repeat(400))
        for (path in paths) store.writeFile(path, path.toByteArray(), Save())
        for (path in paths) assertEquals(path, String(store.readFile(path)))
        assertEquals(setOf("data", "control"), folder.root.list()!!.toSet())
        store.unlock()
    }

    @Test fun `what isn't there is missing, and what can't be read is damaged`() {
        val store = opened()
        assertEquals("missing", reasonOf { store.readFile("a") })
        assertEquals("missing", reasonOf { store.deleteFile("a", Save()) })
        assertEquals("missing", reasonOf { store.readSetting("a") })
        assertEquals("missing", reasonOf { store.readKey("a") })
        store.writeSetting("a", null, Save())
        assertEquals(null, store.readSetting("a"))
        File(folder.root, "data/settings").listFiles()!!.single().writeText("{\"val")
        assertEquals("damaged", reasonOf { store.readSetting("a") })
        store.unlock()
    }

    @Test fun `a folder lists the files straight inside it`() {
        val store = opened()
        val nobody = emptySet<String>()
        assertEquals(nobody, store.listFiles("notes").toSet())
        for (path in listOf("top", "notes/a", "notes/é b", "notes/", "notes/deep/c", "notesx", "/a")) store.writeFile(path, byteArrayOf(1), Save())
        assertEquals(setOf("a", "é b"), store.listFiles("notes").toSet())
        assertEquals(setOf("a", "é b"), store.listFiles("notes/").toSet())
        assertEquals(setOf("c"), store.listFiles("notes/deep").toSet())
        assertEquals(setOf("top", "notesx"), store.listFiles("").toSet())
        assertEquals(setOf("a"), store.listFiles("/").toSet())
        assertEquals(nobody, store.listFiles("note").toSet())
        store.deleteFile("notes/a", Save())
        assertEquals(setOf("é b"), store.listFiles("notes").toSet())
        store.unlock()
    }

    @Test fun `a list that can't be whole is an error and never a shorter list`() {
        val store = opened()
        store.writeFile("a", byteArrayOf(1), Save())
        store.writeFile("b", byteArrayOf(1), Save())
        val paths = File(folder.root, "data/paths")
        val ofB = paths.listFiles()!!.single { it.readText() == "b" }
        // As a version from before files could be listed left it.
        ofB.delete()
        assertEquals("unsupported", reasonOf { store.listFiles("") })
        store.readFile("b")
        assertEquals(setOf("a", "b"), store.listFiles("").toSet())
        ofB.writeText("c")
        assertEquals("damaged", reasonOf { store.listFiles("") })
        File(folder.root, "data/files").let { it.deleteRecursively(); it.writeText("") }
        assertThrows(IOException::class.java) { store.listFiles("") }
        store.unlock()
    }

    @Test fun `a deleted setting or key is missing, for the next brain too`() {
        val store = opened()
        store.writeSetting("theme", null, Save())
        store.writeKey("token", "secret".toByteArray(), Save())
        store.deleteSetting("theme", Save())
        store.deleteKey("token", Save())
        store.unlock()
        val next = opened()
        assertEquals("missing", reasonOf { next.readSetting("theme") })
        assertEquals("missing", reasonOf { next.readKey("token") })
        val before = next.read(::fail).revision
        assertEquals("missing", reasonOf { next.deleteSetting("theme", Save()) })
        assertEquals("missing", reasonOf { next.deleteKey("token", Save()) })
        assertEquals(before, next.read(::fail).revision)
        next.unlock()
    }

    @Test fun `a stopped save never lands, and a save without the lock is refused`() {
        val store = opened()
        store.writeFile("a", "old".toByteArray(), Save())
        val save = Save().also(store::stop)
        assertEquals("cancelled", reasonOf { store.writeFile("a", "new".toByteArray(), save) })
        assertEquals("cancelled", reasonOf { store.deleteFile("a", save) })
        store.unlock()
        assertEquals("locked", reasonOf { store.writeFile("a", "new".toByteArray(), Save()) })
        assertEquals("old", String(store.readFile("a")))
        assertTrue(store.tryLock())
        assertEquals(1, store.read(::fail).revision)
        assertEquals(0, File(folder.root, "control/making").list()!!.size)
        store.unlock()
    }

    @Test fun `two hosts in one process don't both get the lock`() {
        val first = opened()
        val second = storeIn(folder.root)
        assertFalse(second.tryLock())
        // The try must not have let the first one's lock go.
        assertEquals("busy", inAnotherProcess("try-lock"))
        first.unlock()
        assertTrue(second.tryLock())
        second.unlock()
        assertEquals("got it", inAnotherProcess("try-lock"))
    }

    @Test fun `entries come in order, and an app update gives one another try`() {
        val store = opened()
        store.append(InboxEntry("b", "first"), 10)
        store.append(InboxEntry("a", "second"), 10)
        store.append(InboxEntry("../c", mapOf("link" to "x")), 11)
        store.count(InboxEntry("a", "second", 2))
        assertEquals(
            listOf(InboxEntry("b", "first"), InboxEntry("a", "second", 2), InboxEntry("../c", mapOf("link" to "x"))),
            store.entries(::fail),
        )
        store.delete(InboxEntry("b", "first"))
        store.unlock()
        assertEquals(InboxEntry("a", "second"), storeIn(folder.root, version = "2").entries(::fail).first())
    }

    @Test fun `one unreadable entry doesn't hide the rest`() {
        val store = opened()
        store.append(InboxEntry("a", 1L), 1)
        File(store.inbox, "0-broken.errand").writeText("{")
        val said = mutableListOf<String>()
        assertEquals(listOf(InboxEntry("a", 1L)), store.entries(said::add))
        assertEquals(1, said.size)
        store.unlock()
    }

    @Test fun `ending the app at any moment while it saves leaves the file whole`() {
        repeat(12) { round ->
            val child = anotherProcess("save-for-ever")
            assertEquals("saving", child.inputStream.bufferedReader().readLine())
            Thread.sleep(20L + round * 17)
            child.destroyForcibly()
            assertTrue(child.waitFor(20, TimeUnit.SECONDS))
            val store = opened()
            val saved = store.readFile("/log")
            assertArrayEquals(ByteArray(saved.size) { saved[0] }, saved)
            assertTrue("${saved.size}", saved.size in setOf(SMALL, LARGE))
            assertEquals(0, File(folder.root, "control/making").list()!!.size)
            store.unlock()
        }
    }

    @Test fun `an errand left by another process arrives while this one has the lock`() {
        val store = opened()
        assertEquals("left", inAnotherProcess("leave-errand"))
        assertEquals(listOf(InboxEntry("from-there", "hello")), store.entries(::fail))
        store.unlock()
    }

    private fun inAnotherProcess(what: String): String {
        val child = anotherProcess(what)
        val said = child.inputStream.bufferedReader().readText().trim()
        assertTrue(child.waitFor(20, TimeUnit.SECONDS))
        return said
    }

    private fun anotherProcess(what: String): Process = ProcessBuilder(
        File(System.getProperty("java.home"), "bin/java").path,
        "-cp", System.getProperty("java.class.path"),
        OtherProcess::class.java.name, what, folder.root.path,
    ).redirectErrorStream(true).start()

    internal companion object {
        const val SMALL = 3
        const val LARGE = 3_000_000
    }
}

internal object OtherProcess {
    @JvmStatic fun main(args: Array<String>) {
        val store = storeIn(File(args[1]))
        when (args[0]) {
            "try-lock" -> println(if (store.tryLock()) "got it" else "busy")
            "leave-errand" -> {
                store.append(InboxEntry("from-there", "hello"), 5)
                println("left")
            }
            "save-for-ever" -> {
                check(store.tryLock())
                store.read {}
                store.writeFile("/log", ByteArray(HostStoreTest.SMALL) { 1 }, Save())
                println("saving")
                while (true) {
                    store.writeFile("/log", ByteArray(HostStoreTest.LARGE) { 2 }, Save())
                    store.writeFile("/log", ByteArray(HostStoreTest.SMALL) { 1 }, Save())
                }
            }
        }
    }
}
