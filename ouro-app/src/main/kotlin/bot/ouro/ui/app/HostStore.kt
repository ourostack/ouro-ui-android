package bot.ouro.ui.app

import bot.ouro.ui.hx.composed.ComposedJson
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.UUID

/** Why a job didn't happen, by the names core gives the reasons. */
internal class JobFailed(val reason: String, cause: Throwable? = null) : Exception(reason, cause)

/** Seals what a brain keeps under a key, so the bytes on disk are no use without the phone's own key. */
internal interface KeyVault {
    fun seal(name: String, bytes: ByteArray): ByteArray

    /** Throws [JobFailed]: `damaged` when these bytes can't be opened, `locked` when the phone won't open them now. */
    fun open(name: String, sealed: ByteArray): ByteArray
}

/** A save's one chance to change the store. Once it is stopped it never does. Guarded by the store. */
internal class Save {
    internal var stopped = false
}

/**
 * Hears of each change to a store's files, in the order they happen and before anyone else can change that file again:
 * the path, and whether there is a file now. A null path means another process may have changed any of them. Keep it
 * from one [HostStore] to the next on the same folders, because it knows the revision its listener has seen.
 */
internal class FileWatch(val changed: (path: String?, saved: Boolean) -> Unit) {
    var revision: Long? = null
}

/**
 * One store: files, settings and keys, and beside them its lock, its revision, the count of starts and the inbox.
 *
 * Everything written is written whole somewhere else first, then moved into place. The revision moves just before the save
 * it counts: a process that ends between the two leaves a revision that is ahead, which only makes another brain read again.
 *
 * [data] may be in the app's backup. [control] must not be: a lock, a count or a sealed key means nothing on another phone.
 */
internal class HostStore(
    private val data: File,
    private val control: File,
    private val vault: KeyVault,
    /** Changes when the app is updated, which gives an errand that stopped two brains another try. */
    private val appVersion: String,
    /** Makes a finished move outlast a power cut. */
    private val syncFolder: (File) -> Unit = {},
    private val watch: FileWatch? = null,
) {
    private val files = File(data, "files")

    /** Each file's path, under the same name as the file. That name is a hash, which doesn't give the path back. */
    private val paths = File(data, "paths")
    private val settings = File(data, "settings")
    private val keys = File(control, "keys")
    private val making = File(control, "making")
    private val arriving = File(control, "arriving")
    private val state = File(control, "state.json")

    /** Where other processes leave errands, and ask to carry on. A host watches it. */
    val inbox = File(control, "inbox")

    private var revision = 0L
    private var starts = 0
    private var channel: RandomAccessFile? = null
    private var lock: FileLock? = null

    init {
        for (folder in listOf(files, paths, settings, keys, making, arriving, inbox)) folder.mkdirs()
    }

    // ---- The lock

    val holdsLock get() = synchronized(this) { lock != null }

    /** Takes the lock if nobody has it. A file lock belongs to a whole process, so hosts in this one are kept apart by name. */
    @Synchronized
    fun tryLock(): Boolean {
        if (lock != null) return true
        val name = control.canonicalPath
        synchronized(heldHere) { if (!heldHere.add(name)) return false }
        var opened: RandomAccessFile? = null
        try {
            opened = RandomAccessFile(File(control, "lock"), "rw")
            lock = opened.channel.tryLock()
            if (lock != null) channel = opened
        } finally {
            if (lock == null) {
                opened?.close()
                synchronized(heldHere) { heldHere.remove(name) }
            }
        }
        return lock != null
    }

    @Synchronized
    fun unlock() {
        if (lock == null) return
        // Closing the file lets the lock go as well.
        runCatching { lock?.release() }
        runCatching { channel?.close() }
        lock = null
        channel = null
        synchronized(heldHere) { heldHere.remove(control.canonicalPath) }
    }

    /** What the store says now. Needs the lock. */
    @Synchronized
    fun read(problem: (String) -> Unit): StoreState = read(emptyMap(), problem)

    /** The same, with the entries that are only in memory, each under its place. */
    @Synchronized
    fun read(unwritten: Map<String, InboxEntry>, problem: (String) -> Unit): StoreState {
        val saved = runCatching { HostMessages.obj(ComposedJson.parse(state.readText())) }.getOrNull().orEmpty()
        revision = saved["revision"] as? Long ?: 0
        if (watch != null && watch.revision != revision) {
            watch.changed(null, false)
            watch.revision = revision
        }
        starts = (saved["starts"] as? Long ?: 0).toInt()
        // Left by a process that ended while it was preparing a save.
        making.listFiles()?.forEach { it.delete() }
        arriving.listFiles { file -> file.lastModified() < System.currentTimeMillis() - 3_600_000 }?.forEach { it.delete() }
        return StoreState(revision, starts, entries(unwritten, problem))
    }

    @Synchronized
    fun saveStarts(count: Int) {
        saveState(revision, count)
        starts = count
    }

    private fun saveState(revision: Long, starts: Int) =
        move(prepare(making, ComposedJson.stringify(mapOf("revision" to revision, "starts" to starts.toLong())).toByteArray(), sync = false), state)

    // ---- Files, settings and keys

    fun readFile(path: String): ByteArray = readWhole(fileAt(path)).also {
        // A version from before files could be listed kept no path. A phone with no room for it can still read the file.
        synchronized(this) { if (lock != null) runCatching { keepPath(path) } }
    }

    /** What is saved under [path] for the screen to draw, or null. It needs no lock, because a file is always moved into place whole. */
    fun pictureAt(path: String): ByteArray? = fileAt(path).takeIf { it.exists() }?.readBytes()

    fun writeFile(path: String, bytes: ByteArray, save: Save) = write(fileAt(path), bytes, save, { keepPath(path) }) { watch?.changed(path, true) }

    fun deleteFile(path: String, save: Save) = delete(fileAt(path), save, { watch?.changed(path, false) }) { File(paths, nameFor(path)).delete() }

    /** The path is there before its file is, so a process that ends between the two leaves no file without one. */
    private fun keepPath(path: String) {
        val kept = File(paths, nameFor(path))
        if (!kept.exists()) move(prepare(making, path.toByteArray(), sync = true), kept)
    }

    /** The name of every file straight inside [folder]. It is all of them or a failure, never a part. */
    @Synchronized
    fun listFiles(folder: String): List<String> {
        val saved = files.list() ?: throw IOException("the files can't be listed")
        val start = if (folder.isEmpty() || folder.endsWith('/')) folder else "$folder/"
        return saved.map { name ->
            val kept = File(paths, name)
            if (!kept.exists()) throw JobFailed("unsupported")
            kept.readText().also { if (nameFor(it) != name) throw JobFailed("damaged") }
        }.filter { it.startsWith(start) }.map { it.removePrefix(start) }.filter { it.isNotEmpty() && '/' !in it }
    }

    fun readSetting(key: String): Any? {
        val text = readWhole(File(settings, "${nameFor(key)}.json")).toString(Charsets.UTF_8)
        val saved = runCatching { HostMessages.obj(ComposedJson.parse(text)) }.getOrNull()
        if (saved == null || !saved.containsKey("value")) throw JobFailed("damaged")
        return saved["value"]
    }

    fun writeSetting(key: String, value: Any?, save: Save) =
        write(File(settings, "${nameFor(key)}.json"), ComposedJson.stringify(mapOf("key" to key, "value" to value)).toByteArray(), save)

    fun deleteSetting(key: String, save: Save) = delete(File(settings, "${nameFor(key)}.json"), save)

    fun readKey(key: String): ByteArray = vault.open(key, readWhole(File(keys, nameFor(key))))

    fun writeKey(key: String, bytes: ByteArray, save: Save) = write(File(keys, nameFor(key)), vault.seal(key, bytes), save)

    fun deleteKey(key: String, save: Save) = delete(File(keys, nameFor(key)), save)

    private fun readWhole(file: File): ByteArray {
        if (!file.exists()) throw JobFailed("missing")
        return file.readBytes()
    }

    private fun write(target: File, bytes: ByteArray, save: Save, before: () -> Unit = {}, after: () -> Unit = {}) {
        val made = prepare(making, bytes, sync = true)
        try {
            land(save) {
                before()
                move(made, target)
                after()
            }
        } finally {
            made.delete()
        }
    }

    /** [gone] is called as soon as it isn't there, even if something after that fails or it was gone before. */
    private fun delete(target: File, save: Save, gone: () -> Unit = {}, after: () -> Unit = {}) = land(save) {
        if (!target.exists()) {
            gone()
            throw JobFailed("missing")
        }
        if (!target.delete()) throw JobFailed("refused")
        gone()
        syncFolder(target.parentFile!!)
        after()
    }

    /** A save's last step, and the only one that changes the store. */
    @Synchronized
    private fun land(save: Save, change: () -> Unit) {
        if (save.stopped) throw JobFailed("cancelled")
        if (lock == null) throw JobFailed("locked")
        val before = revision
        saveState(before + 1, starts)
        try {
            change()
            revision = before + 1
            watch?.revision = revision
        } catch (failure: Exception) {
            saveState(before, starts)
            throw failure
        }
    }

    /** After this the save has either landed already or never will. */
    @Synchronized
    fun stop(save: Save) { save.stopped = true }

    /** To core a path is only a name, so `/a`, `a` and `a/b` are three files, and none of them can lead out of this folder. */
    private fun fileAt(path: String) = File(files, nameFor(path))

    // ---- The inbox

    /** Leaves an entry. This needs no lock, because each entry is a file of its own. */
    fun append(entry: InboxEntry, now: Long): Unit = append(entry, placeFor(now))

    /** Leaves an entry in the [place] it was given when it came, however late it is written. */
    fun append(entry: InboxEntry, place: String) {
        move(prepare(arriving, written(entry), sync = true), File(inbox, "$place-${nameFor(entry.id)}$ENTRY"))
        syncFolder(inbox)
    }

    /** Saves an entry's new count of tries. */
    fun count(entry: InboxEntry) {
        val file = fileOf(entry.id) ?: return
        move(prepare(arriving, written(entry), sync = true), file)
    }

    fun delete(entry: InboxEntry) {
        fileOf(entry.id)?.delete()
        syncFolder(inbox)
    }

    /** Throws when the inbox can't be listed, because that doesn't say whether the entry is there. */
    fun has(id: String): Boolean {
        val end = "-${nameFor(id)}$ENTRY"
        return (inbox.list() ?: throw IOException("the inbox can't be listed")).any { it.endsWith(end) }
    }

    /** Every entry, in the order they came. */
    fun entries(problem: (String) -> Unit): List<InboxEntry> = entries(emptyMap(), problem)

    private fun entries(unwritten: Map<String, InboxEntry>, problem: (String) -> Unit): List<InboxEntry> =
        (saved(problem) + unwritten.toList()).sortedBy { it.first }.map { it.second }

    private fun saved(problem: (String) -> Unit): List<Pair<String, InboxEntry>> = entryFiles().mapNotNull { file ->
        val saved = runCatching { HostMessages.obj(ComposedJson.parse(file.readText())) }.getOrNull()
        val id = saved?.get("id") as? String
        when {
            id != null && saved.containsKey("value") ->
                file.name to InboxEntry(id, saved["value"], (saved["tries"] as? Long)?.toInt()?.takeIf { saved["app"] == appVersion })
            // Another process gave it to its brain between the list and the read.
            !file.exists() -> null
            else -> { problem("an inbox entry can't be read"); null }
        }
    }

    /** Asks the host that has the lock to let it go, and every other one to leave it for this one. Answers with the question's name, which says when it was asked. */
    fun askToCarryOn(now: Long): String = "$ASK$now-${UUID.randomUUID()}".also { move(prepare(arriving, ByteArray(0), sync = false), File(inbox, it)) }

    /**
     * Every question to carry on somewhere, by name, with when it was asked. They stay until [forgetAsks], because the first
     * host to see one isn't the only one that has to.
     */
    fun asks(): Map<String, Long> = inbox.listFiles { file -> file.name.startsWith(ASK) }.orEmpty().associate { it.name to (it.name.removePrefix(ASK).substringBefore('-').toLongOrNull() ?: 0) }

    /** Whoever has the lock takes the settled questions away, and a host that closes takes its own. */
    fun forgetAsks(names: Set<String>) = names.forEach { File(inbox, it).delete() }

    private fun entryFiles() = inbox.listFiles { file -> file.name.endsWith(ENTRY) }.orEmpty().sortedBy { it.name }
    private fun fileOf(id: String) = nameFor(id).let { name -> entryFiles().find { it.name.endsWith("-$name$ENTRY") } }
    private fun written(entry: InboxEntry): ByteArray {
        val fields = linkedMapOf("id" to entry.id, "value" to entry.value)
        if (entry.tries != null) {
            fields["tries"] = entry.tries.toLong()
            fields["app"] = appVersion
        }
        return ComposedJson.stringify(fields).toByteArray()
    }

    // ---- Small steps

    private fun prepare(folder: File, bytes: ByteArray, sync: Boolean): File {
        val file = File(folder, UUID.randomUUID().toString())
        try {
            FileOutputStream(file).use { out ->
                out.write(bytes)
                if (sync) out.fd.sync()
            }
        } catch (failure: IOException) {
            file.delete()
            throw failure
        }
        return file
    }

    private fun move(from: File, to: File) {
        if (!from.renameTo(to)) {
            from.delete()
            throw JobFailed("refused")
        }
        if (to != state) syncFolder(to.parentFile!!)
    }

    companion object {
        private const val ENTRY = ".errand"
        private const val ASK = "carry-on-"
        private val heldHere = HashSet<String>()
        private var entriesMade = 0

        private fun nextEntry() = synchronized(heldHere) { ++entriesMade % 1_000_000 }

        /** What an entry's file name starts with. Sorted, these are in the order the entries came. */
        fun placeFor(now: Long): String = "%020d-%06d".format(java.util.Locale.ROOT, now, nextEntry())

        /** A file name for any text at all. */
        private fun nameFor(text: String) =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }

        /** The reason core gives for what went wrong with the phone's storage or its keys. */
        fun reasonFor(failure: Throwable, reading: Boolean): String = when (failure) {
            is JobFailed -> failure.reason
            is GeneralSecurityException -> "locked"
            is IOException -> if (reading) "damaged" else "refused"
            else -> "refused"
        }
    }
}
