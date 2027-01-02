package bot.ouro.ui.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Build
import androidx.annotation.RequiresApi
import bot.ouro.ui.hx.composed.ComposedJson
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Tells the app's own server where the code stopped when the app crashes or freezes. Each report waits on the phone and
 * is sent the next time the app opens, or the time after that when there is no network. The newest 50 wait.
 *
 * A report holds the error's type, the functions it went through, the app's version and the phone's model. It never holds
 * the error's message, which can quote what somebody typed. Say in your privacy page that the app sends them.
 *
 * @param address where each report is posted, as JSON with no account and no cookie. The README lists its fields.
 * @param offSetting the setting your shared code saves as true when the person turns reports off. From then on nothing is
 * kept or sent, and what was waiting is deleted. It is read from the same store, so a crash before the shared code starts
 * is reported too.
 */
class OuroCrashReports(val address: String, val offSetting: String? = null)

/** One step of the code that stopped. */
internal data class CrashFrame(
    val function: String? = null,
    val file: String? = null,
    val line: Int? = null,
    val offset: Long? = null,
    val buildId: String? = null,
)

internal data class Crash(
    val frames: List<CrashFrame>,
    val type: String? = null,
    val signal: Int? = null,
    val froze: Boolean = false,
)

/** Turns what Android says about a crash into a [Crash], leaving out every word a person could have written. */
internal object CrashReading {
    const val MOST_FRAMES = 64

    /** The error that started it. A message is left where it is. */
    fun of(error: Throwable): Crash {
        val first = generateSequence(error) { it.cause }.take(20).last()
        return Crash(
            first.stackTrace.take(MOST_FRAMES).map { CrashFrame("${it.className}.${it.methodName}", it.fileName, it.lineNumber.takeIf { line -> line >= 0 }) },
            first.javaClass.name,
        )
    }

    /** The main thread's own steps, from the text Android saves when an app stops answering. */
    fun ofFreeze(trace: InputStream): Crash {
        val main = trace.bufferedReader().lineSequence().dropWhile { !it.startsWith("\"main\"") }.drop(1).takeWhile { it.isNotBlank() }
        val frames = main.mapNotNull { line ->
            JAVA_STEP.matchEntire(line)?.destructured?.let { (function, file, at) -> CrashFrame(function, file.takeIf { ' ' !in it }, at.toIntOrNull()) }
                ?: NATIVE_STEP.find(line)?.destructured?.let { (offset, file, function, build) ->
                    CrashFrame(function.ifEmpty { null }, file, offset = offset.toULongOrNull(16)?.toLong(), buildId = build.ifEmpty { null })
                }
        }
        return Crash(frames.take(MOST_FRAMES).toList(), froze = true)
    }

    private val JAVA_STEP = Regex("""\s+at ([^\s(]+)\(([^:)]*)(?::(\d+))?\)""")
    private val NATIVE_STEP = Regex("""^\s+native: #\d+ pc ([0-9a-f]+)\s+(\S+)(?: \(offset [0-9a-f]+\))?(?: \((?!BuildId)(.+?)(?:\+\d+)?\))?(?: \(BuildId: ([0-9a-f]+)\))?$""")

    /**
     * The thread that crashed, from Android's tombstone. That also holds the log and the memory, which aren't read.
     * Its fields: https://android.googlesource.com/platform/system/core/+/refs/heads/main/debuggerd/proto/tombstone.proto
     */
    fun ofTombstone(bytes: ByteArray): Crash {
        val all = Fields(bytes)
        val signal = all.parts(10).firstOrNull()
        val thread = all.parts(16).firstOrNull { it.number(1) == all.number(6) }?.parts(2)?.firstOrNull()
        val frames = thread?.parts(4).orEmpty().take(MOST_FRAMES).map {
            CrashFrame(it.text(4), it.text(6), offset = it.number(1), buildId = it.text(8))
        }
        return Crash(frames, signal?.text(2), signal?.number(1)?.toInt())
    }

    /** One message of a protocol buffer. */
    private class Fields(bytes: ByteArray) {
        private val numbers = HashMap<Int, Long>()
        private val runs = HashMap<Int, MutableList<ByteArray>>()

        init {
            var at = 0
            fun number(): Long {
                var value = 0L
                var shift = 0
                while (true) {
                    val byte = bytes[at++].toInt()
                    value = value or ((byte and 0x7f).toLong() shl shift)
                    if (byte >= 0) return value
                    shift += 7
                }
            }
            while (at < bytes.size) {
                val tag = number().toInt()
                when (tag and 7) {
                    0 -> numbers[tag ushr 3] = number()
                    1 -> at += 8
                    2 -> {
                        val size = number().toInt()
                        runs.getOrPut(tag ushr 3) { ArrayList() } += bytes.copyOfRange(at, at + size)
                        at += size
                    }
                    5 -> at += 4
                    else -> throw IOException("not a protocol buffer")
                }
            }
        }

        fun number(field: Int) = numbers[field] ?: 0
        fun text(field: Int) = runs[field]?.last()?.decodeToString()
        fun parts(field: Int) = runs[field].orEmpty().map(::Fields)
    }
}

/** The reports that wait on this phone. */
internal class CrashBox(
    private val folder: File,
    /** Read before anything is kept or sent. */
    private val isOff: () -> Boolean,
    /** What every report says of the app and the phone. */
    private val about: () -> Map<String, String?>,
) {
    /** Keeps a crash, unless the person turned reports off. One with an [id] that is waiting already is the same one. */
    @Synchronized
    fun keep(crash: Crash, at: Long, id: String = UUID.randomUUID().toString(), about: Map<String, String?> = this.about()) {
        if (isOff()) return
        folder.mkdirs()
        val made = File(folder, "$id.new")
        made.writeText(written(crash, at, id, about))
        made.renameTo(File(folder, "%020d-%s$KEPT".format(Locale.ROOT, at, id)))
        waiting().dropLast(MOST_WAITING).forEach { it.delete() }
    }

    fun waiting(): List<File> = folder.listFiles { file -> file.name.endsWith(KEPT) }.orEmpty().sortedBy { it.name }

    /** Deletes what waits once the person has turned reports off. */
    @Synchronized
    fun emptyIfOff() { if (isOff()) waiting().forEach { it.delete() } }

    /** Sends the oldest first. [post] gives the server's status, or null when it couldn't be reached. */
    fun send(post: (ByteArray) -> Int?) {
        for (report in waiting()) {
            if (isOff()) break
            // Another process of the app, or a newer report, can have taken its place since.
            val bytes = try { report.readBytes() } catch (_: IOException) { continue }
            val status = post(bytes)
            // The server may take it later. Any other answer is its last word.
            if (status == null || status == 408 || status == 429 || status >= 500) break
            report.delete()
        }
        emptyIfOff()
    }

    private fun written(crash: Crash, at: Long, id: String, about: Map<String, String?>): String {
        val report = linkedMapOf<String, Any?>("kind" to if (crash.froze) "hang" else "crash", "diagnosticId" to id, "platform" to "android")
        for ((name, value) in about) if (value != null) report[name] = value.replace(if (name in VERSIONS) NOT_A_VERSION else NOT_PLAIN, "_").take(80)
        report["timestampEnd"] = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(at))
        crash.type?.let { report["exceptionType"] = it.replace(NOT_A_NAME, "_").take(200) }
        crash.signal?.let { report["signal"] = it.toLong() }
        val frames = crash.frames.map(::written).toMutableList()
        while (true) {
            val text = ComposedJson.stringify(report + ("frames" to frames))
            if (text.length <= MOST_LETTERS) return text
            frames.removeAt(frames.lastIndex)
        }
    }

    private fun written(frame: CrashFrame): Map<String, Any?> = buildMap {
        frame.function?.let { put("function", it.replace(NOT_A_FUNCTION, "_").take(300)) }
        // Only its name: a library's path holds the phone's own folders.
        frame.file?.substringAfterLast('/')?.substringAfterLast('!')?.ifEmpty { null }?.let { put("file", it.replace(NOT_A_FILE, "_").take(200)) }
        frame.line?.let { put("line", it.toLong()) }
        // A jump to a place that isn't code can be further than a JSON number can say.
        frame.offset?.takeIf { it in 0..MOST_EXACT }?.let { put("offset", it) }
        frame.buildId?.takeIf { it.isNotEmpty() }?.let { put("buildId", it.replace(NOT_A_BUILD, "_").take(80)) }
    }

    private companion object {
        const val KEPT = ".report"
        const val MOST_WAITING = 50
        const val MOST_LETTERS = 16_000
        /** The largest whole number every JSON reader gets right. */
        const val MOST_EXACT = 9_007_199_254_740_991L
        val VERSIONS = setOf("appVersion", "buildNumber")
        // Written out, because Android's \w takes every alphabet's letters, and a server's may not.
        val NOT_A_VERSION = Regex("""[^A-Za-z0-9_.+-]""")
        val NOT_PLAIN = Regex("""[^A-Za-z0-9_ .,:()+-]""")
        val NOT_A_NAME = Regex("""[^A-Za-z0-9_.$]""")
        /** What an address or a sentence has, and a function's name doesn't need. */
        val NOT_A_FUNCTION = Regex("""[/#\r\n\u2028\u2029]|: """)
        val NOT_A_FILE = Regex("""[^A-Za-z0-9_.$+-]""")
        val NOT_A_BUILD = Regex("""[^A-Za-z0-9_-]""")
    }
}

/** Listens for this process's crashes, and asks Android about the ones a process can't report itself. */
internal class CrashWatch(private val context: Context, private val reports: OuroCrashReports, private val store: () -> HostStore) {
    private val folder = File(context.noBackupFilesDir, "ouro-app/crashes")
    private val told = HashSet<Any>()

    internal val box = CrashBox(folder, ::isOff, { about(installed()) })

    /** Another handler, such as Android's own, which ends the app, comes after this one. */
    fun listen() {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { box.keep(CrashReading.of(error), System.currentTimeMillis()) }
            next?.uncaughtException(thread, error)
        }
    }

    /** Keeps what stopped the shared code or a job while the app went on. The same one is kept once. */
    fun handled(error: Throwable) {
        val crash = CrashReading.of(error)
        // The phone's storage or its network failed, and not the code.
        if (generateSequence(error) { it.cause }.take(20).any { it is IOException || it is JobFailed }) return
        if (!synchronized(told) { told.add(crash.type to crash.frames.firstOrNull()) }) return
        runCatching { box.keep(crash, System.currentTimeMillis()) }
    }

    fun sendWaiting() {
        runCatching { lookBack() }
        runCatching { box.send(::post) }
    }

    /** The shared code saved a setting, which may be the one that turns reports off. */
    fun saved(setting: String) {
        if (setting == reports.offSetting) runCatching { box.emptyIfOff() }
    }

    private fun post(report: ByteArray): Int? {
        val sent = mapOf("url" to reports.address, "method" to "POST", "headers" to mapOf("Content-Type" to "application/json"), "body" to report)
        return runCatching { (HttpRequests().send(sent) {}["status"] as Long).toInt() }.getOrNull()
    }

    /** A crash in native code, or a freeze, ends the app before it can say anything. Android tells the next start about it. */
    private fun lookBack() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val seen = File(folder, "seen")
        // What happened before the app had reports, or while they were off, stays untold.
        val untold = !seen.exists() || isOff()
        val before = if (untold) emptySet() else seen.readLines().toSet()
        val ends = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 0)
            .associateBy { UUID.nameUUIDFromBytes("${it.pid} ${it.timestamp}".toByteArray()).toString() }
        // Android can list one only after the app has started again, so each is known by its name and not by when it was.
        val settled = ends.filter { (id, end) -> untold || id in before || runCatching { keep(end, id) }.getOrDefault(true) }
        folder.mkdirs()
        seen.writeText(settled.keys.joinToString("\n"))
    }

    /** Whether there is nothing more to learn about it. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun keep(end: ApplicationExitInfo, id: String): Boolean {
        val read: (InputStream) -> Crash = when (end.reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> { trace -> CrashReading.ofTombstone(trace.readBytes()) }
            ApplicationExitInfo.REASON_ANR -> CrashReading::ofFreeze
            else -> return true
        }
        val traced = runCatching { end.traceInputStream?.use(read) }.getOrNull()
        // Android writes a trace a moment after the app is gone. The next start finds it.
        if (traced == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && System.currentTimeMillis() - end.timestamp in 0..60_000) return false
        // Android 11 has no trace of a native crash, and a later one can have thrown it away.
        val crash = traced ?: Crash(emptyList(), signal = end.status.takeIf { it > 0 }, froze = end.reason == ApplicationExitInfo.REASON_ANR)
        val installed = installed()
        // An update since then means it was another version, and Android doesn't say which.
        val about = about(installed) - if (installed.lastUpdateTime > end.timestamp) setOf("appVersion", "buildNumber") else emptySet()
        box.keep(crash, end.timestamp, id, about)
        return true
    }

    /** A setting that can't be read is off: the person may have said so. */
    private fun isOff(): Boolean {
        val name = reports.offSetting ?: return false
        return try {
            store().readSetting(name) == true
        } catch (failure: JobFailed) {
            failure.reason != "missing"
        } catch (_: Exception) {
            true
        }
    }

    private fun installed(): PackageInfo = context.packageManager.getPackageInfo(context.packageName, 0)

    @Suppress("DEPRECATION")
    private fun about(installed: PackageInfo) = mapOf(
        "environment" to if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) "debug" else "production",
        "appVersion" to installed.versionName,
        "buildNumber" to "${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) installed.longVersionCode else installed.versionCode}",
        "osVersion" to Build.VERSION.RELEASE,
        "deviceModel" to Build.MODEL,
    )

    companion object {
        @Volatile var current: CrashWatch? = null
            private set

        /** The first app in this process that has reports is the one that sends them. */
        @Synchronized
        fun start(context: Context, reports: OuroCrashReports, store: () -> HostStore): CrashWatch? {
            if (current != null) return null
            return CrashWatch(context, reports, store).also { current = it; it.listen() }
        }
    }
}
