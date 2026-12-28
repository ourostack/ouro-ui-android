package bot.ouro.ui.hx

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/** Where an app's update has got to. [wire] is the name web, Apple and agents use for the same state. */
enum class OuroUpdateState(val wire: String, val label: String) {
    /** Nobody has looked yet. */
    NotChecked("notChecked", "Not checked"),
    Checking("checking", "Checking"),
    Current("current", "Current"),
    UpdateAvailable("updateAvailable", "Available"),
    /** Downloading it or installing it. */
    Installing("installing", "Installing"),
    ReadyToRelaunch("readyToRelaunch", "Ready"),
    /** This launch is the first on the new version. Move to [Current] on the next one. */
    Installed("installed", "Installed"),
    /** This copy of the app can't update itself. */
    Unavailable("unavailable", "Unavailable"),
    /** The check, the download or the install failed. Say why in [OuroUpdate.message]. */
    Failed("failed", "Failed"),
}

/** What can be done about an update. [wire] is the name agents use. */
enum class OuroUpdateAction(val wire: String) { Check("check"), Download("download"), Relaunch("relaunch") }

/**
 * An app's update, once, for both doors: [OuroUpdateSurface] draws it for people, and an agent reads [toJson] and calls
 * [run]. What can be done now ([action]) follows one rule for both, and an action whose handler is missing is offered to
 * neither.
 *
 * @param current the version running now.
 * @param version the version on offer, downloading, ready or just installed. Leave it out until one is found.
 * @param channel the release channel's name, such as "Beta".
 * @param checked when the last check was, written for the reader: "Checked 9:41 AM".
 * @param progress how far [OuroUpdateState.Installing] has got, from 0 to 1. Leave it out while unknown; a negative number
 * counts as unknown too.
 * @param message why the update failed or is unavailable. It isn't shown in any other state.
 * @param whatsNew what is new in [version], one change per line.
 * @param onCheck starts a check. It is also the retry after a failure.
 * @param onDownload starts the download.
 * @param onRelaunch restarts the app on the new version. Return before the app ends, or an agent never gets its answer.
 * Leave it out when Android restarts the app itself.
 * @param before the state a [OuroUpdateState.Failed] update came from, which is how [status] knows what failed. [copy]
 * fills it in, so pass it only when you build a failed update from nothing. It counts for nothing in any other state.
 */
@Immutable
data class OuroUpdate(
    val appName: String,
    val state: OuroUpdateState,
    val current: String? = null,
    val version: String? = null,
    val channel: String? = null,
    val checked: String? = null,
    val progress: Float? = null,
    val message: String? = null,
    val whatsNew: String? = null,
    val onCheck: (() -> Unit)? = null,
    val onDownload: (() -> Unit)? = null,
    val onRelaunch: (() -> Unit)? = null,
    private var before: OuroUpdateState? = null,
) {
    // Each value notes its own state, and copy hands the note on, so a failed copy knows what it was a copy of.
    init {
        if (state != OuroUpdateState.Failed) before = state
    }

    internal val fraction: Float? get() = progress?.takeIf { state == OuroUpdateState.Installing && it >= 0f }?.coerceAtMost(1f)
    internal val why: String? get() = message?.takeIf { state == OuroUpdateState.Failed || state == OuroUpdateState.Unavailable }

    /** The one thing that can be done now, or null. */
    val action: OuroUpdateAction?
        get() = when (state) {
            OuroUpdateState.NotChecked, OuroUpdateState.Current, OuroUpdateState.Installed, OuroUpdateState.Failed -> OuroUpdateAction.Check
            OuroUpdateState.UpdateAvailable -> OuroUpdateAction.Download
            OuroUpdateState.ReadyToRelaunch -> OuroUpdateAction.Relaunch
            else -> null
        }?.takeIf { handler(it) != null }

    /** The state as one sentence. */
    val status: String
        get() = when (state) {
            OuroUpdateState.NotChecked -> "Updates have not been checked yet."
            OuroUpdateState.Checking -> "Checking for updates…"
            OuroUpdateState.Current -> "$appName is up to date."
            OuroUpdateState.UpdateAvailable -> if (version == null) "An update is available." else "Update $version is available."
            OuroUpdateState.Installing -> if (version == null) "Installing update…" else "Installing update $version…"
            OuroUpdateState.ReadyToRelaunch -> if (version == null) "The update is ready to install." else "Update $version is ready to install."
            OuroUpdateState.Installed -> if (version == null) "$appName was updated." else "$appName was updated to $version."
            OuroUpdateState.Unavailable -> "Updates are unavailable."
            OuroUpdateState.Failed -> when (before) {
                OuroUpdateState.Checking -> "Couldn't check for updates."
                OuroUpdateState.Installing, OuroUpdateState.ReadyToRelaunch -> if (version == null) "The update failed." else "Update $version failed."
                else -> "The update check or install failed."
            }
        }

    /**
     * Does what the button would, for an agent, by the name in [toJson]'s `actions`: `check`, `download` or `relaunch`.
     * Returns what it did and what to do next, or why it can't. Call it on the main thread.
     */
    fun run(action: String): String {
        val now = this.action
        if (now == null || now.wire != action) {
            return "Can't $action now. $status " + when {
                now != null -> "What can be done now: ${now.wire}."
                state == OuroUpdateState.Checking || state == OuroUpdateState.Installing -> "Read the update again to see when that ends."
                else -> "This app can't do that itself."
            }
        }
        handler(now)?.invoke()
        return when (now) {
            OuroUpdateAction.Check -> "Checking for updates. Read the update again for the answer."
            OuroUpdateAction.Download -> "Asked for the download. Android may ask the person to agree first. Read the update again to see how far it is."
            OuroUpdateAction.Relaunch -> "Restarting $appName to finish the update. What is open in it closes."
        }
    }

    /**
     * The update as data for an agent, in the fields web's `describeUpdate` uses, and `status`, the sentence people see.
     * `progress` is null while unknown.
     */
    fun toJson(): JSONObject = JSONObject().put("state", state.wire).put("label", state.label).put("status", status).apply {
        current?.let { put("current", it) }
        version?.let { put("version", it) }
        when (state) {
            OuroUpdateState.Checking -> put("progress", JSONObject.NULL)
            OuroUpdateState.Installing -> put("progress", fraction?.toDouble() ?: JSONObject.NULL)
            else -> Unit
        }
        why?.let { put("message", it) }
        whatsNew?.let { put("whatsNew", JSONObject().apply { version?.let { v -> put("version", v) } }.put("text", it)) }
        put("actions", JSONArray(listOfNotNull(action?.wire)))
    }

    private fun handler(a: OuroUpdateAction) = when (a) {
        OuroUpdateAction.Check -> onCheck
        OuroUpdateAction.Download -> onDownload
        OuroUpdateAction.Relaunch -> onRelaunch
    }
}
