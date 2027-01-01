// The theme the components read: core's colours for a theme and mode, raised for increased contrast, and whether
// motion is reduced. Each follows the system setting unless the app passes it.
package bot.ouro.ui.hx

import android.animation.ValueAnimator
import android.app.UiModeManager
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import bot.ouro.ui.hx.tokens.OuroColors
import bot.ouro.ui.hx.tokens.OuroThemeName
import bot.ouro.ui.hx.tokens.OuroTokens
import bot.ouro.ui.hx.tokens.OuroTheme as AppTheme

/** What the components draw with, provided by [OuroTheme]. */
data class OuroLook(
    val name: OuroThemeName,
    val dark: Boolean,
    /** Android's contrast setting is Medium or High: text reads at 7:1 and lines at 3:1. */
    val increasedContrast: Boolean,
    /** Android's Remove animations is on: nothing moves, presses don't scale. */
    val reduceMotion: Boolean,
    val colors: OuroColors,
    /** The theme's base corner radius for surfaces. */
    val radius: Dp,
    /** The corners controls use instead of [radius], when set. */
    val controlRadius: Dp? = null,
    /** Heading font families, in preference order. */
    val heading: List<String>? = null,
) {
    /** The contrast the components' words reach: 4.5:1, or 7:1 with increased contrast. */
    val textContrast: Double get() = if (increasedContrast) OuroColor.INCREASED_TEXT_CONTRAST else OuroColor.TEXT_CONTRAST

    companion object {
        /** The look for a theme and settings. */
        fun of(
            name: OuroThemeName,
            dark: Boolean,
            increasedContrast: Boolean = false,
            reduceMotion: Boolean = false,
            controlRadius: Dp? = null,
            heading: List<String>? = null,
        ): OuroLook = of(OuroTokens.theme(name), dark, increasedContrast, reduceMotion, controlRadius, heading)

        /** The look for a theme of the app's own. Its name is the theme it started from. */
        fun of(
            theme: AppTheme,
            dark: Boolean,
            increasedContrast: Boolean = false,
            reduceMotion: Boolean = false,
            controlRadius: Dp? = null,
            heading: List<String>? = null,
        ): OuroLook {
            val base = theme.colors(dark)
            return OuroLook(
                theme.name,
                dark,
                increasedContrast,
                reduceMotion,
                if (increasedContrast) OuroColor.increasedContrast(base) else base,
                theme.radius,
                controlRadius,
                heading,
            )
        }
    }
}

/** The look the components read. Outside [OuroTheme] it is Pearl in light mode. */
val LocalOuroLook = staticCompositionLocalOf { OuroLook.of(OuroTokens.defaultTheme, dark = false) }

/** The surface components sit on, when it isn't the page: an outlined [OuroCard] sets its card colour for what it holds. */
val LocalOuroSurface = compositionLocalOf<Color?> { null }

/** The current look: `Ouro.look.colors.primary`. */
object Ouro {
    val look: OuroLook
        @Composable @ReadOnlyComposable
        get() = LocalOuroLook.current

    /** What components draw on and measure their contrast against: the card they sit in, else the page. */
    val surface: Color
        @Composable @ReadOnlyComposable
        get() = LocalOuroSurface.current ?: LocalOuroLook.current.colors.background
}

@Composable
fun OuroTheme(
    name: OuroThemeName = OuroTokens.defaultTheme,
    dark: Boolean = isSystemInDarkTheme(),
    increasedContrast: Boolean = systemIncreasedContrast(),
    reduceMotion: Boolean = systemReduceMotion(),
    content: @Composable () -> Unit,
) = OuroTheme(name, dark, increasedContrast, reduceMotion, controlRadius = null, content = content)

@Composable
fun OuroTheme(
    theme: AppTheme,
    dark: Boolean = isSystemInDarkTheme(),
    increasedContrast: Boolean = systemIncreasedContrast(),
    reduceMotion: Boolean = systemReduceMotion(),
    content: @Composable () -> Unit,
) = OuroTheme(theme, dark, increasedContrast, reduceMotion, controlRadius = null, content = content)

/**
 * Ouro HX for [content]: [name]'s colours in light or dark mode, raised for increased contrast, with motion reduced
 * when the person asks. Each setting follows the system unless passed. [controlRadius] and [heading] let an app pass
 * the corresponding values from its shared look.
 */
@Composable
fun OuroTheme(
    name: OuroThemeName = OuroTokens.defaultTheme,
    dark: Boolean = isSystemInDarkTheme(),
    increasedContrast: Boolean = systemIncreasedContrast(),
    reduceMotion: Boolean = systemReduceMotion(),
    controlRadius: Dp? = null,
    heading: List<String>? = null,
    content: @Composable () -> Unit,
) = OuroTheme(OuroTokens.theme(name), dark, increasedContrast, reduceMotion, controlRadius, heading, content)

/**
 * Ouro HX for [content] in a theme of the app's own, such as the `AppLook` core's `ouro-look.mts` makes from the app's
 * one look. The rest is as in the theme by name. [controlRadius] and [heading] let an app pass the corresponding values
 * from its shared look.
 */
@Composable
fun OuroTheme(
    theme: AppTheme,
    dark: Boolean = isSystemInDarkTheme(),
    increasedContrast: Boolean = systemIncreasedContrast(),
    reduceMotion: Boolean = systemReduceMotion(),
    controlRadius: Dp? = null,
    heading: List<String>? = null,
    content: @Composable () -> Unit,
) {
    val look = remember(theme, dark, increasedContrast, reduceMotion, controlRadius, heading) {
        OuroLook.of(theme, dark, increasedContrast, reduceMotion, controlRadius, heading)
    }
    CompositionLocalProvider(LocalOuroLook provides look, content = content)
}

/** Android's contrast setting (Settings, Accessibility, Color and motion, Contrast) at Medium or High. Android 14 and later. */
@Composable
fun systemIncreasedContrast(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
    val context = LocalContext.current
    val ui = remember(context) { context.getSystemService(UiModeManager::class.java) } ?: return false
    var contrast by remember(ui) { mutableFloatStateOf(runCatching { ui.contrast }.getOrDefault(0f)) }
    DisposableEffect(ui) {
        val listener = UiModeManager.ContrastChangeListener { contrast = it }
        runCatching { ui.addContrastChangeListener(context.mainExecutor, listener) }
        onDispose { runCatching { ui.removeContrastChangeListener(listener) } }
    }
    return contrast >= 0.5f
}

/** Android's Remove animations (animator duration scale 0). */
@Composable
fun systemReduceMotion(): Boolean = remember { Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled() }
