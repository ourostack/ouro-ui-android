package bot.ouro.ui.hx

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.ImageViewCompat
import androidx.emoji2.emojipicker.EmojiPickerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Android's picker supplies the localized emoji, categories, recents and skin-tone variants. It has no picture picker;
 * `pictures` is accepted by the screen contract but does not enable `pickPicture` on Android.
 */
@Composable
internal fun OuroEmojiPicker(
    label: String,
    closeLabel: String,
    refused: Int,
    modifier: Modifier = Modifier,
    onPick: (String) -> Unit,
    onClose: () -> Unit,
) {
    var open by remember { mutableStateOf(true) }
    val pick by rememberUpdatedState(onPick)
    val close by rememberUpdatedState(onClose)
    val colors = Ouro.look.colors
    val reduceMotion = Ouro.look.reduceMotion
    val surface = colors.popover
    val foreground = OuroColor.readable(colors.popoverForeground, surface, Ouro.look.textContrast)
    val muted = OuroColor.readable(colors.mutedForeground, surface, Ouro.look.textContrast)
    val selected = OuroColor.readable(colors.accent, surface, Ouro.look.textContrast)
    val focusRing = OuroColor.readable(colors.ring, surface, OuroColor.INCREASED_LINE_CONTRAST)
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val sheetHeight = screenHeight * 0.7f
    val pickerHeight = (sheetHeight - 132.dp).coerceAtLeast(0.dp)
    val first = remember { FocusRequester() }

    LaunchedEffect(refused) {
        if (refused > 0) open = true
    }
    LaunchedEffect(open) {
        if (open) {
            withFrameNanos {}
            runCatching { first.requestFocus() }
        }
    }

    if (open) {
        fun dismiss() {
            if (open) {
                open = false
                close()
            }
        }
        fun configure(view: EmojiPickerView, columns: Int) {
            if (view.emojiGridColumns != columns) view.emojiGridColumns = columns
            view.setBackgroundColor(surface.toArgb())
            view.setOnEmojiPickedListener { item ->
                if (open) {
                    open = false
                    pick(item.emoji)
                }
            }
            sizePickerCategoryTargets(view, foreground.toArgb(), muted.toArgb(), selected.toArgb(), focusRing.toArgb(), reduceMotion)
            tintPickerText(view, foreground.toArgb(), muted.toArgb(), selected.toArgb())
        }
        OuroEmojiPickerSheet(
            open = true,
            onClose = { dismiss() },
            title = label,
            closeLabel = closeLabel,
            modifier = modifier.fillMaxWidth().heightIn(max = sheetHeight),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().height(pickerHeight)) {
                val columns = (maxWidth / (OuroMinTarget + 2.dp)).toInt().coerceAtLeast(1)
                AndroidView(
                    factory = { context ->
                        EmojiPickerView(context).apply {
                            configure(this, columns)
                            isFocusable = true
                            isFocusableInTouchMode = true
                        }
                    },
                    modifier = Modifier.fillMaxSize().testTag("emoji-picker.native").focusRequester(first).focusable(),
                    update = { configure(it, columns) },
                )
            }
        }
    }
}

internal fun emojiPickerRecyclerViews(view: View): List<RecyclerView> =
    view.descendants().filterIsInstance<RecyclerView>().toList()

private fun sizePickerCategoryTargets(
    view: EmojiPickerView,
    foreground: Int,
    muted: Int,
    selected: Int,
    focusRing: Int,
    reduceMotion: Boolean,
) {
    val target = (OuroMinTarget.value * view.resources.displayMetrics.density).toInt()
    fun prepare() {
        val header = emojiPickerRecyclerViews(view).firstOrNull() ?: return
        val categoryLayout = header.layoutManager as? EmojiPickerCategoryLayoutManager
        if (categoryLayout == null || categoryLayout.target != target) {
            header.layoutManager = EmojiPickerCategoryLayoutManager(header.context, target)
        }
        if (header.layoutParams.height != target) header.layoutParams = header.layoutParams.apply { height = target }
        fun size(child: View) {
            if (child.layoutParams.width != target || child.layoutParams.height != target) {
                child.layoutParams = child.layoutParams.apply {
                    width = target
                    height = target
                }
            }
            if (child.isClickable) {
                child.isFocusable = true
                child.isFocusableInTouchMode = true
                installPickerFocusRing(child, target, focusRing)
            }
        }
        header.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View?, child: View?) {
                child?.let(::size)
            }

            override fun onChildViewRemoved(parent: View?, child: View?) = Unit
        })
        for (index in 0 until header.childCount) size(header.getChildAt(index))
        tintPickerText(header, foreground, muted, selected)
        emojiPickerRecyclerViews(view).getOrNull(1)?.let { body ->
            fun prepareEmoji(child: View) {
                if (child.isClickable) {
                    child.isFocusable = true
                    child.isFocusableInTouchMode = true
                    installPickerFocusRing(child, target, focusRing)
                    child.setOnTouchListener { pressed, event ->
                        val scale = if (reduceMotion) 1f else OuroTokens.Press.scale
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> pressed.animate().scaleX(scale).scaleY(scale).start()
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> pressed.animate().scaleX(1f).scaleY(1f).start()
                        }
                        false
                    }
                }
            }
            body.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
                override fun onChildViewAdded(parent: View?, child: View?) {
                    child?.let { tintPickerText(it, foreground, muted, selected) }
                    child?.let(::prepareEmoji)
                }

                override fun onChildViewRemoved(parent: View?, child: View?) = Unit
            })
            for (index in 0 until body.childCount) prepareEmoji(body.getChildAt(index))
            tintPickerText(body, foreground, muted, selected)
        }
    }
    view.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
        override fun onChildViewAdded(parent: View?, child: View?) {
            view.post(::prepare)
        }

        override fun onChildViewRemoved(parent: View?, child: View?) = Unit
    })
    prepare()
}

private fun installPickerFocusRing(view: View, target: Int, color: Int) {
    fun draw(focused: Boolean) {
        view.foreground = if (focused) {
            GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = target / 4f
                setStroke((target / 24f).toInt().coerceAtLeast(1), color)
            }
        } else null
    }
    view.setOnFocusChangeListener { _, focused -> draw(focused) }
    draw(view.isFocused)
}

private class EmojiPickerCategoryLayoutManager(context: Context, val target: Int) :
    LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false) {
    override fun checkLayoutParams(lp: RecyclerView.LayoutParams): Boolean {
        lp.width = target
        lp.height = target
        return true
    }
}

private fun tintPickerText(view: View, foreground: Int, muted: Int, selected: Int) {
    for (child in view.descendants()) {
        when (child) {
            is TextView -> child.setTextColor(foreground)
            is ImageView -> ImageViewCompat.setImageTintList(
                child,
                ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf(android.R.attr.state_activated), intArrayOf()),
                    intArrayOf(selected, selected, muted),
                ),
            )
        }
    }
}

private fun View.descendants(): Sequence<View> = sequence {
    yield(this@descendants)
    if (this@descendants is ViewGroup) {
        for (index in 0 until this@descendants.childCount) yieldAll(this@descendants.getChildAt(index).descendants())
    }
}
