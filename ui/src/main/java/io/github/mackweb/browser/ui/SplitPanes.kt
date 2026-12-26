package io.github.mackweb.browser.ui

import android.content.Context
import io.github.mackweb.browser.engine.EngineTab
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.isVisible

/** The page area. It watches touches to learn which of two split panes the user is working in, but never consumes them. */
class PagesLayout(context: Context) : FrameLayout(context) {
    var onPaneTouch: ((Float) -> Unit)? = null
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean { if (ev.actionMasked == MotionEvent.ACTION_DOWN) onPaneTouch?.invoke(ev.x); return false }
}

/** Two pages side by side: positions the tab views, draws the draggable divider and the marker over the active pane. */
class SplitPanes(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, val pages: PagesLayout,
    private val tabs: TabController, private val signals: UiSignals,
) {
    private fun dp(v: Int) = context.dpPx(v)
    /** Set by the chrome on every layout pass: whether the window is wide enough for two panes. */
    var canSplit: () -> Boolean = { false }
    private var ratio = 0.5f

    val divider = View(context).apply { isVisible = false }
    val marker = View(context).apply { isVisible = false }

    init {
        pages.onPaneTouch = { x -> onPaneTouch(x) }
        divider.setOnTouchListener { v, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) v.parent.requestDisallowInterceptTouchEvent(true)
            if (ev.actionMasked == MotionEvent.ACTION_MOVE || ev.actionMasked == MotionEvent.ACTION_DOWN) {
                val l = IntArray(2); pages.getLocationOnScreen(l)
                if (pages.width > 0) { ratio = ((ev.rawX - l[0]) / pages.width).coerceIn(0.3f, 0.7f); layout() }
            }
            true
        }
        pages.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> pages.post { layout() } }
        restyle()
    }

    fun restyle() {
        val k = theme.kit
        val line = GradientDrawable().apply { setColor(k.line) }
        val grab = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(k.faint) }
        divider.background = LayerDrawable(arrayOf(line, grab)).also { ld ->
            ld.setLayerGravity(0, Gravity.CENTER_HORIZONTAL); ld.setLayerWidth(0, 1)
            ld.setLayerGravity(1, Gravity.CENTER); ld.setLayerWidth(1, dp(4)); ld.setLayerHeight(1, dp(40))
        }
    }

    fun layout() {
        val can = canSplit()
        val split = model.split?.takeIf { can && it !== model.current && !it.isSleeping }
        if (split == null && model.split != null && can && model.split === model.current) model.split = null
        val pw = pages.width
        val grip = dp(10)
        val leftW = if (pw > 0) (pw * ratio).toInt() - grip / 2 else ViewGroup.LayoutParams.MATCH_PARENT
        val rightW = if (pw > 0) pw - (pw * ratio).toInt() - grip / 2 else ViewGroup.LayoutParams.MATCH_PARENT
        for (t in model.tabs) {
            if (t.isSleeping) continue
            val v = t.view
            val lp = (v.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            lp.height = FrameLayout.LayoutParams.MATCH_PARENT
            lp.leftMargin = 0
            when {
                t === model.current || t === split -> {
                    val right = if (t === model.current) model.currentOnRight else !model.currentOnRight
                    if (split == null) { lp.width = FrameLayout.LayoutParams.MATCH_PARENT; lp.gravity = Gravity.START }
                    else { lp.width = if (right) rightW else leftW; lp.gravity = Gravity.START; lp.leftMargin = if (right) leftW + grip else 0 }
                    v.visibility = View.VISIBLE
                }
                else -> v.visibility = View.GONE
            }
            v.layoutParams = lp
        }
        divider.isVisible = split != null
        marker.isVisible = split != null
        if (split != null) {
            val dlp = divider.layoutParams as FrameLayout.LayoutParams
            dlp.width = grip; dlp.gravity = Gravity.START; dlp.leftMargin = leftW; divider.layoutParams = dlp
            val mlp = marker.layoutParams as FrameLayout.LayoutParams
            mlp.width = (if (model.currentOnRight) rightW else leftW) - dp(24); mlp.height = dp(2); mlp.gravity = Gravity.TOP or Gravity.START
            mlp.leftMargin = (if (model.currentOnRight) leftW + grip else 0) + dp(12); mlp.topMargin = dp(1)
            marker.background = GradientDrawable().apply { cornerRadius = dp(1).toFloat(); setColor(theme.style.accent) }
            marker.layoutParams = mlp
            divider.bringToFront(); marker.bringToFront()
        }
    }

    private fun onPaneTouch(x: Float) {
        val sp = model.split ?: return
        if (!canSplit()) return
        val right = x > pages.width * ratio
        if (right != model.currentOnRight) {
            val old = model.current
            model.current = sp; model.split = old; model.currentOnRight = right
            sp.onResume()
            signals.refreshStrip(); signals.refreshToolbar(true); layout()
        }
    }

    /** Opens [url] in a new tab shown beside the current one. */
    /** [private]: a link opened from a private tab stays private in the other pane too. */
    fun openInSplit(url: String, private: Boolean = false) {
        if (!canSplit()) { signals.toast("Not enough room for two pages side by side"); tabs.openTab(url, private = private); return }
        val t = tabs.openTab(url, select = false, private = private) ?: return
        tabs.ensureAwake(t)
        model.split = t; model.currentOnRight = false
        t.onResume()
        layout(); signals.refreshStrip()
    }

    /** "Move to Split View": shows [tab] beside the current one (or, if it is the current one, beside another tab). */
    fun showInSplit(tab: EngineTab) {
        if (!canSplit()) { signals.toast("Not enough room for two pages side by side"); return }
        val shown = if (tab === model.current) (model.tabs.firstOrNull { it !== tab } ?: return) else tab
        if (shown !== tab) { model.split = shown; model.currentOnRight = false }
        else { model.split = tab; model.currentOnRight = false }
        tabs.ensureAwake(shown); shown.onResume()
        layout(); signals.refreshStrip()
    }

    fun toggle() {
        if (model.split != null) { model.split = null; layout(); signals.refreshStrip(); return }
        if (!canSplit()) { signals.toast("Not enough room for two pages side by side"); return }
        val other = model.tabs.firstOrNull { it !== model.current } ?: tabs.openTab(null, select = false) ?: return
        tabs.ensureAwake(other)
        model.split = other; model.currentOnRight = false
        other.onResume()
        layout(); signals.refreshStrip()
    }
}
