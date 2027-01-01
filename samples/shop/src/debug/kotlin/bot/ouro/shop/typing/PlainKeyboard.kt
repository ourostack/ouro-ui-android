package bot.ouro.shop.typing

import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.view.View
import android.widget.FrameLayout

/** A keyboard with no keys, always 260 dp tall: the emulator's test image has none to count on, and a test needs one that really covers the screen. */
class PlainKeyboard : InputMethodService() {
    override fun onCreateInputView(): View = FrameLayout(this).apply {
        setBackgroundColor(Color.GRAY)
        addView(View(context), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, (260 * resources.displayMetrics.density).toInt()))
    }

    // The emulator has a hardware keyboard, which would keep this one down.
    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }

    override fun onEvaluateFullscreenMode() = false
}
