package bot.ouro.shop

import android.graphics.Rect
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.window.layout.FoldingFeature
import androidx.window.testing.layout.FoldingFeature as TestFoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import bot.ouro.ui.hx.OuroFoldWebView
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class FoldWebViewTest {
    @get:Rule val folds = WindowLayoutInfoPublisherRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var webView: WebView
    private lateinit var bridge: OuroFoldWebView
    private var pageLoaded = CountDownLatch(1)

    private fun read(script: String): String {
        val result = AtomicReference<String>()
        val done = CountDownLatch(1)
        instrumentation.runOnMainSync {
            webView.evaluateJavascript(script) { result.set(it); done.countDown() }
        }
        check(done.await(10, TimeUnit.SECONDS)) { "WebView did not answer" }
        return result.get()
    }

    private fun awaitReport(predicate: (JSONObject) -> Boolean): JSONObject {
        val until = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < until) {
            val raw = read("JSON.stringify(window.ouroFoldInput || null)")
            val value = JSONTokener(raw).nextValue()
            if (value is String && value != "null") {
                val report = JSONObject(value)
                if (predicate(report)) return report
            }
            Thread.sleep(100)
        }
        error("WebView did not receive the expected fold")
    }

    private fun load() {
        pageLoaded = CountDownLatch(1)
        instrumentation.runOnMainSync {
            webView.loadDataWithBaseURL(
                null,
                """<meta name="viewport" content="width=device-width, initial-scale=1">
                   <script>
                   window.addEventListener("ouro-fold-input", e => {
                     window.eventMatches = JSON.stringify(e.detail) === JSON.stringify(window.ouroFoldInput);
                     const region = e.detail.regions.find(r => r.isActive);
                     document.body.textContent = !region ? "single" :
                       region.frame.height > region.frame.width ? "book" : "tabletop";
                   });
                   </script>""",
                "text/html", "UTF-8", null,
            )
        }
        check(pageLoaded.await(15, TimeUnit.SECONDS)) { "WebView did not load the page" }
    }

    @Test
    fun reports_each_fold_and_the_current_fold_to_a_later_page() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                webView = WebView(activity)
                webView.settings.javaScriptEnabled = true
                activity.setContentView(webView, ViewGroup.LayoutParams(-1, -1))
                bridge = OuroFoldWebView(activity, webView)
                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) { bridge.onPageFinished(); pageLoaded.countDown() }
                    override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) { bridge.onScaleChanged() }
                }
            }
            try {
                load()
                folds.overrideWindowLayoutInfo(TestWindowLayoutInfo())
                awaitReport { it.getJSONObject("hinge").getString("kind") == "none" }
                assertEquals("\"single\"", read("document.body.textContent"))

                val bounds = AtomicReference<Rect>()
                instrumentation.runOnMainSync {
                    val location = IntArray(2)
                    webView.getLocationInWindow(location)
                    bounds.set(Rect(location[0], location[1], location[0] + webView.width, location[1] + webView.height))
                }
                assertTrue(bounds.get().width() > 0 && bounds.get().height() > 0)
                val vertical = TestFoldingFeature(bounds.get(), orientation = FoldingFeature.Orientation.VERTICAL)
                folds.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(vertical)))
                val book = awaitReport { (it.getJSONArray("regions").optJSONObject(0)?.getJSONObject("frame")?.getDouble("height") ?: 0.0) > 0 }
                val bookFrame = book.getJSONArray("regions").getJSONObject(0).getJSONObject("frame")
                assertEquals(0.0, bookFrame.getDouble("width"), 0.01)
                val density = instrumentation.targetContext.resources.displayMetrics.density
                assertEquals((vertical.bounds.left - bounds.get().left) / density.toDouble(), bookFrame.getDouble("x"), 0.01)
                assertEquals(bounds.get().height() / density.toDouble(), bookFrame.getDouble("height"), 0.01)
                assertTrue(book.getJSONArray("regions").getJSONObject(0).getBoolean("isActive"))
                assertEquals("true", read("window.eventMatches"))
                assertEquals("\"book\"", read("document.body.textContent"))

                load()
                val afterLoad = awaitReport { it.getJSONArray("regions").length() == 1 }
                assertEquals(bookFrame.getDouble("x"), afterLoad.getJSONArray("regions").getJSONObject(0).getJSONObject("frame").getDouble("x"), 0.01)
                assertEquals("\"book\"", read("document.body.textContent"))

                val horizontal = TestFoldingFeature(bounds.get(), orientation = FoldingFeature.Orientation.HORIZONTAL)
                folds.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(horizontal)))
                val tabletop = awaitReport {
                    val frame = it.getJSONArray("regions").optJSONObject(0)?.optJSONObject("frame")
                    frame != null && frame.getDouble("width") > 0 && frame.getDouble("height") == 0.0
                }
                assertTrue(tabletop.getJSONArray("regions").getJSONObject(0).getBoolean("isActive"))
                assertEquals("\"tabletop\"", read("document.body.textContent"))
                val tabletopFrame = tabletop.getJSONArray("regions").getJSONObject(0).getJSONObject("frame")
                assertEquals((horizontal.bounds.top - bounds.get().top) / density.toDouble(), tabletopFrame.getDouble("y"), 0.01)
                folds.overrideWindowLayoutInfo(TestWindowLayoutInfo())
                awaitReport { it.getJSONObject("hinge").getString("kind") == "none" && it.getJSONArray("regions").length() == 0 }
                assertEquals("\"single\"", read("document.body.textContent"))
            } finally {
                instrumentation.runOnMainSync { bridge.close(); webView.destroy() }
            }
        }
    }
}
