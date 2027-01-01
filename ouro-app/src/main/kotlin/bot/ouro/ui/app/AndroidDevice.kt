package bot.ouro.ui.app

import android.animation.ValueAnimator
import android.app.ActivityManager
import android.app.LocaleManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.res.Resources
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.FileObserver
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.system.Os
import android.system.OsConstants
import java.io.Closeable
import java.io.File
import java.util.Locale
import java.util.TimeZone

/** The phone, as a host needs it. */
internal class AndroidDevice(private val app: Context) : HostDevice {
    private val hinge = Hinge.of(app)
    private var zone: Json? = null
    private val connections = app.getSystemService(ConnectivityManager::class.java)

    override fun now() = System.currentTimeMillis()
    override fun awake() = SystemClock.uptimeMillis()

    override fun describe(): Json {
        val settings = app.resources.configuration
        val locale = if (Build.VERSION.SDK_INT >= 24) settings.locales[0] else Locale.getDefault()
        return mapOf(
            "timeZone" to CalendarContext.timeZone(TimeZone.getDefault(), now(), zone).also { zone = it },
            "firstDayOfWeek" to CalendarContext.firstDayOfWeek(regionOfTheSystem()),
            "language" to locale.toLanguageTag(),
            "network" to if (isOnline()) "online" else "offline",
            "textSize" to settings.fontScale.toDouble(),
            "reducedMotion" to isStill(),
            "foldedShut" to (hinge?.isShut() == true),
        )
    }

    /** A person can give this app a language of its own, which doesn't move them to another region. */
    private fun regionOfTheSystem(): Locale {
        val theirs = if (Build.VERSION.SDK_INT >= 33) app.getSystemService(LocaleManager::class.java)?.systemLocales else null
        return theirs?.takeIf { !it.isEmpty }?.get(0) ?: Resources.getSystem().configuration.locales[0]
    }

    override fun lookAgain() { hinge?.listenAgain() }

    private fun isOnline(): Boolean = runCatching {
        connections.getNetworkCapabilities(connections.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(true)

    private fun isStill(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) !ValueAnimator.areAnimatorsEnabled()
        else Settings.Global.getFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    override fun watchChanges(changed: () -> Unit): Closeable {
        val network = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = changed()
            override fun onLost(network: Network) = changed()
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = changed()
        }
        val settings = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) = changed()
            @Deprecated("Android calls it no more", ReplaceWith(""))
            override fun onLowMemory() = Unit
        }
        val clock = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = changed()
        }
        // An app may be out of callbacks. What the phone says is read again on each return anyway.
        val watchesNetwork = runCatching { connections.registerDefaultNetworkCallback(network) }.isSuccess
        app.registerComponentCallbacks(settings)
        app.registerReceiver(clock, IntentFilter().apply {
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_LOCALE_CHANGED)
        })
        hinge?.listen(changed)
        return Closeable {
            if (watchesNetwork) runCatching { connections.unregisterNetworkCallback(network) }
            app.unregisterComponentCallbacks(settings)
            runCatching { app.unregisterReceiver(clock) }
            hinge?.close()
        }
    }

    override fun watch(folder: File, changed: () -> Unit): Closeable {
        // An entry is moved in whole, so nothing here is half written.
        @Suppress("DEPRECATION") // The one that takes a File is from Android 10.
        val observer = object : FileObserver(folder.path, MOVED_TO) {
            override fun onEvent(event: Int, path: String?) = changed()
        }
        observer.startWatching()
        return Closeable { observer.stopWatching() }
    }

    override fun endProcess() {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        // Anything lower is a screen, a service or a player that works for the person.
        if (state.importance >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED) Process.killProcess(Process.myPid())
    }
}

/** Makes what was moved into [folder] outlast a power cut. */
internal fun syncFolder(folder: File) {
    runCatching {
        val open = Os.open(folder.path, OsConstants.O_RDONLY, 0)
        try {
            Os.fsync(open)
        } finally {
            Os.close(open)
        }
    }
}
