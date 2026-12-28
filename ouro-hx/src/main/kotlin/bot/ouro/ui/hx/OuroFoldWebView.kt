package bot.ouro.ui.hx

import android.app.Activity
import android.graphics.Rect
import android.view.ViewTreeObserver
import android.webkit.WebView
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reports the activity's folds to a WebView. Create and close on the main thread. Forward the app's
 * WebViewClient's onPageFinished and onScaleChanged callbacks to [onPageFinished] and [onScaleChanged].
 */
class OuroFoldWebView(private val activity: Activity, private val webView: WebView) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var features: List<FoldingFeature>? = null
    private var lastGeometry: List<Int>? = null
    private var closed = false
    private val onPreDraw = ViewTreeObserver.OnPreDrawListener {
        val geometry = geometry()
        if (geometry != lastGeometry) {
            lastGeometry = geometry
            send()
        }
        true
    }

    init {
        webView.viewTreeObserver.addOnPreDrawListener(onPreDraw)
        scope.launch {
            WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect { info ->
                features = info.displayFeatures.filterIsInstance<FoldingFeature>()
                send()
            }
        }
    }

    /** Call from the app's WebViewClient after every page load, including back navigation. */
    fun onPageFinished() = send()

    /** Call from the app's WebViewClient when the page scale changes. */
    fun onScaleChanged() = send()

    private fun geometry(): List<Int> {
        val location = IntArray(2)
        webView.getLocationInWindow(location)
        return listOf(location[0], location[1], webView.width, webView.height)
    }

    private fun send() {
        val folds = features ?: return
        if (closed || webView.width == 0 || webView.height == 0) return
        val (left, top, width, height) = geometry()
        val density = webView.resources.displayMetrics.density
        val regions = JSONArray()
        for (fold in folds) {
            val bounds = fold.bounds
            val viewBounds = Rect(left, top, left + width, top + height)
            // Rect.intersect excludes the zero-width or zero-height folds WindowManager can report.
            if (bounds.right < viewBounds.left || bounds.left > viewBounds.right ||
                bounds.bottom < viewBounds.top || bounds.top > viewBounds.bottom
            ) continue
            val x = maxOf(bounds.left, viewBounds.left)
            val y = maxOf(bounds.top, viewBounds.top)
            val right = minOf(bounds.right, viewBounds.right)
            val bottom = minOf(bounds.bottom, viewBounds.bottom)
            regions.put(JSONObject()
                .put("x", (x - left) / density)
                .put("y", (y - top) / density)
                .put("width", (right - x) / density)
                .put("height", (bottom - y) / density)
                .put("isActive", fold.isSeparating))
        }
        val kind = if (folds.isEmpty()) "none" else "fullyOpen"
        webView.evaluateJavascript(
            """
            (() => {
              const viewport = window.visualViewport;
              const zoom = viewport && viewport.scale > 0 ? viewport.scale : 1;
              const x = viewport ? viewport.offsetLeft : 0;
              const y = viewport ? viewport.offsetTop : 0;
              const regions = $regions.map(r => ({
                frame: { x: x + r.x / zoom, y: y + r.y / zoom, width: r.width / zoom, height: r.height / zoom },
                isActive: r.isActive
              }));
              const input = { hinge: { kind: "$kind" }, regions };
              window.ouroFoldInput = input;
              window.dispatchEvent(new CustomEvent("ouro-fold-input", { detail: input }));
            })();
            """.trimIndent(),
            null,
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        scope.cancel()
        if (webView.viewTreeObserver.isAlive) webView.viewTreeObserver.removeOnPreDrawListener(onPreDraw)
    }
}
