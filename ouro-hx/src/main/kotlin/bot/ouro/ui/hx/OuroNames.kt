// Core's accessible-name rule (name.well-formed) where a control is built: Kotlin makes every control take a name, and this
// checks that a person can hear and say it, in the app its developer runs and in the kit's own tests.
package bot.ouro.ui.hx

import android.content.pm.ApplicationInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Refuses a control whose [name] a person couldn't hear or say, in a debug build: it throws as the control is drawn, with
 * what is wrong and the fix. A release build never throws. Words a person wrote, such as a message or a conversation's
 * title, aren't checked, because no developer can fix them.
 */
@Composable
internal fun OuroNamed(control: String, name: String, part: String = "name") {
    val app = LocalContext.current.applicationInfo
    remember(control, name, part) {
        if (app.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) requireOuroName(control, name, part)
    }
}

/** Throws when [name] breaks core's rule: `The name of this OuroButton, "→", holds no letter or number, …`. */
internal fun requireOuroName(control: String, name: String, part: String = "name") {
    OuroAccessibleName.fault(name)?.let { throw IllegalArgumentException("The $part of this $control, \"$name\", $it") }
}
