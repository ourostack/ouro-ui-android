package bot.ouro.ui.hx

import android.app.Dialog
import android.view.ViewTreeObserver
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowViewRootImpl

/** Gives a dialog's window focus once it is first laid out, as Android does. Robolectric alone never gives it. */
@Implements(Dialog::class)
class FocusedDialog : ShadowDialog() {
    @RealObject private lateinit var dialog: Dialog

    @Implementation
    override fun show() {
        super.show()
        val decor = dialog.window!!.decorView
        decor.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                decor.viewTreeObserver.removeOnGlobalLayoutListener(this)
                dialog.windowFocus(true)
            }
        })
    }
}

internal fun Dialog.windowFocus(has: Boolean) = Shadow.extract<ShadowViewRootImpl>(window!!.decorView.parent).callWindowFocusChanged(has)
