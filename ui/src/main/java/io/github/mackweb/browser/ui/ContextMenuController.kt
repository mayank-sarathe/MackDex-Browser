package io.github.mackweb.browser.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import io.github.mackweb.browser.engine.ContextMenuModel
import io.github.mackweb.browser.engine.ContextProbe
import io.github.mackweb.browser.engine.ContextTarget
import io.github.mackweb.browser.engine.CtxAction
import io.github.mackweb.browser.engine.CtxItem
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.UrlPolicy

/**
 * The page context menu: right-click, press-and-hold on a link or image, or Shift+F10. What it offers comes from [ContextMenuModel]
 * (pure, tested); this class draws it in the current theme and runs the chosen action through the objects that own the answer.
 */
class ContextMenuController(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val tabs: TabController,
    private val split: SplitPanes, private val downloads: DownloadController, private val search: SearchBook, private val pageActions: PageActions,
    private val overlays: OverlayHost, private val signals: UiSignals,
) {
    private val kit get() = theme.kit
    private var popup: PopupWindow? = null
    private fun dp(v: Int) = context.dpPx(v)
    fun isShowing() = popup?.isShowing == true
    fun dismiss() { popup?.dismiss(); popup = null }

    fun show(tab: EngineTab, probe: ContextProbe, fromMouse: Boolean) {
        if (tab !== model.current && tab !== model.split) return
        val target = ContextTarget(
            linkUrl = probe.linkUrl, linkText = probe.linkText, imageUrl = probe.imageUrl, selection = probe.selection, editable = probe.editable,
            privateTab = tab.isPrivate, canGoBack = tab.canGoBack, canGoForward = tab.canGoForward, searchEngineName = search.default.name,
        )
        val groups = ContextMenuModel.groups(target)
        dismiss()
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(6)); background = kit.popover() }
        lateinit var pw: PopupWindow
        groups.forEachIndexed { gi, g ->
            if (gi > 0) col.addView(kit.hairline(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(4); bottomMargin = dp(4) })
            g.forEach { item -> col.addView(row(item) { pw.dismiss(); run(item.action, tab, probe) }) }
        }
        pw = PopupWindow(col, dp(264), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        pw.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); pw.elevation = dp(14).toFloat(); pw.isOutsideTouchable = true
        popup = pw
        col.measure(View.MeasureSpec.makeMeasureSpec(dp(264), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val loc = IntArray(2); tab.view.getLocationOnScreen(loc)
        val dm = context.resources.displayMetrics
        val x = (loc[0] + probe.x).coerceIn(dp(8), dm.widthPixels - dp(264) - dp(8))
        val y = (loc[1] + probe.y).coerceIn(dp(8), (dm.heightPixels - col.measuredHeight - dp(8)).coerceAtLeast(dp(8)))
        pw.showAtLocation(tab.view, Gravity.TOP or Gravity.START, x, y)
        kit.animateIn(col)
    }

    private fun row(item: CtxItem, onClick: () -> Unit): View = kit.text(item.label, 14f, if (item.action == CtxAction.INSPECT) kit.accent else kit.ink, false, 1).apply {
        setPadding(dp(16), 0, dp(16), 0); gravity = Gravity.CENTER_VERTICAL; minHeight = dp(40)
        alpha = if (item.enabled) 1f else .38f; isEnabled = item.enabled; contentDescription = item.label
        if (item.enabled) { background = kit.ripple(null); setOnClickListener { onClick() } }
    }

    private fun copy(label: String, text: String) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, text))
        signals.toast("Copied")
    }

    private fun run(a: CtxAction, tab: EngineTab, p: ContextProbe) {
        when (a) {
            CtxAction.OPEN_LINK_TAB -> p.linkUrl?.let { tabs.openTab(it, select = false, private = tab.isPrivate)?.also { signals.toast("Opened in a new tab") } }
            CtxAction.OPEN_LINK_PRIVATE -> p.linkUrl?.let { tabs.openTab(it, select = true, private = true) }
            CtxAction.OPEN_LINK_SPLIT -> p.linkUrl?.let { split.openInSplit(it, private = tab.isPrivate) }
            CtxAction.COPY_LINK -> p.linkUrl?.let { copy("Link", it) }
            CtxAction.COPY_LINK_TEXT -> p.linkText?.let { copy("Link text", it) }
            CtxAction.OPEN_IMAGE_TAB -> p.imageUrl?.let { tabs.openTab(it, select = false, private = tab.isPrivate)?.also { signals.toast("Opened in a new tab") } }
            CtxAction.SAVE_IMAGE -> p.imageUrl?.let { downloads.request(tab, it, tab.userAgent, null, null, -1L) }
            CtxAction.COPY_IMAGE_URL -> p.imageUrl?.let { copy("Image address", it) }
            CtxAction.COPY_SELECTION -> p.selection?.let { copy("Text", it) }
            CtxAction.SEARCH_SELECTION -> p.selection?.trim()?.let { tabs.openTab(search.default.urlFor(it), private = tab.isPrivate) }
            CtxAction.OPEN_SELECTION_URL -> p.selection?.trim()?.let { tabs.openTab(UrlPolicy.resolveInput(it, search.default, search.all()), private = tab.isPrivate) }
            CtxAction.BACK -> pageActions.navigate { it.goBack() }
            CtxAction.FORWARD -> pageActions.navigate { it.goForward() }
            CtxAction.RELOAD -> tab.reload()
            CtxAction.INSPECT -> {
                model.tabs.forEach { it.setRequestLogging(true) }
                // Pick the element now, while the page still has its full size; docking DevTools resizes it.
                val fx = p.x.toDouble() / p.viewWidth.coerceAtLeast(1); val fy = p.y.toDouble() / p.viewHeight.coerceAtLeast(1)
                tab.runScript("window.__mdxInspect=document.elementFromPoint($fx*innerWidth,$fy*innerHeight)")
                overlays.devTools.inspectStashed()
            }
        }
    }
}
