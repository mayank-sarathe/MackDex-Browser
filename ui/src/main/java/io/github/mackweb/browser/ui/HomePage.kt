package io.github.mackweb.browser.ui

import android.content.Context

/** The built-in Meetings start page. It follows the chrome theme (not just the system one) through a class on the root element. */
class HomePage(private val context: Context, private val theme: ChromeTheme, private val materialYou: () -> Boolean = { false }) {
    private val raw: String = context.resources.openRawResource(R.raw.home).bufferedReader().use { it.readText() }
    /** Meeting tiles carry their official icon as an inline image: `{{mark:meet}}` in the template. */
    private val withMarks: String = Regex("\\{\\{mark:([a-z]+)\\}\\}").replace(raw) { m -> BrandIcons.dataUrl(context, m.groupValues[1])?.let { "<img alt=\"\" src=\"$it\">" }.orEmpty() }
    /**
     * `{{devphoto}}` in the developer strip: the developer's photo from the project README (docs/author.jpg, bundled as dev_photo.webp),
     * inlined so the page still loads nothing from the network.
     */
    private val withPhoto: String = withMarks.replace("{{devphoto}}", try {
        val b = context.resources.openRawResource(R.drawable.dev_photo).use { it.readBytes() }
        "<img class=\"face\" alt=\"Mayank Sarathe\" src=\"data:image/webp;base64," + android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP) + "\">"
    } catch (_: Exception) { "" })
    /** The Classic page as HTML, or the marker that makes the tab load the bundled Material You page when that choice is on. */
    fun html(): String = if (materialYou()) io.github.mackweb.browser.engine.HomePageTarget.MATERIAL_YOU else if (theme.dark) withPhoto.replaceFirst("<html", "<html class=\"dk\"") else withPhoto
}
