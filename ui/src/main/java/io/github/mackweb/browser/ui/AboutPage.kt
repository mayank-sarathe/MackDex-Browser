package io.github.mackweb.browser.ui

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Where the developer's links live. Every URL below was read from the MackDex repository (the sibling project), not made up.
 * [DONATE_URL] shows the Sponsor row on the About page (GitHub Sponsors; the README also lists Razorpay for UPI and card).
 */
object AboutLinks {
    const val GITHUB_PROFILE = "https://github.com/mayank-sarathe"
    const val INSTAGRAM = "https://www.instagram.com/dynamic_mack"
    const val LINKEDIN = "https://www.linkedin.com/in/mayank-sarathe"
    const val DISCORD = "https://discord.gg/jEbw6UYEkN"
    /** This browser's own repository (the git remote of this project). Starring, sharing and feedback point here. */
    const val BROWSER_REPO = "https://github.com/mayank-sarathe/Mack-Web-Browser"
    const val SMART_DOCK = "https://github.com/axel358/smartdock"
    const val GPL3 = "https://www.gnu.org/licenses/gpl-3.0.html"
    /** Set to a donation page (GitHub Sponsors, Buy Me a Coffee, Ko-fi, a UPI link) to show the Sponsor row. Empty means hidden. */
    const val MACKDEX_REPO = "https://github.com/mayank-sarathe/MackDex"
    const val MACKDEX_RELEASES = "https://github.com/mayank-sarathe/MackDex/releases"
    /** VisionPath's public page. The source repository is private, so links go to the showcase only. */
    const val VISIONPATH_SHOWCASE = "https://github.com/mayank-sarathe/VisionPath-Showcase"
    const val DONATE_URL = "https://github.com/sponsors/mayank-sarathe"
}

/** What the About page reads from the app. */
interface AboutHost {
    fun appVersion(): String
    fun engineName(): String
    fun filterEngineName(): String
    fun blockedToday(): Int
    fun close()
}

/** About, Support, Contact and Credits in one full-page overlay, in the same card language as MackDex's own About and Support screens. */
class AboutPage(private val context: Context, private var kit: Kit, private val host: AboutHost) {
    enum class Tab(val label: String) { ABOUT("About"), PROJECTS("Projects"), SUPPORT("Support"), CONTACT("Contact"), CREDITS("Credits") }

    val root = FrameLayout(context).apply { visibility = View.GONE; isClickable = true }
    val isOpen get() = root.visibility == View.VISIBLE
    private var tab = Tab.ABOUT
    private var content: LinearLayout? = null
    /** True when the page area is narrower than a phone column (measured, so a side rail or split window counts). */
    private var narrow = false
    private var kind = 0
    private var subject = ""
    private var message = ""
    private var includeInfo = true

    private object Brand { val GITHUB = Color.parseColor("#FF24292F"); val DISCORD = Color.parseColor("#FF5865F2"); val INSTAGRAM = Color.parseColor("#FFD62976"); val LINKEDIN = Color.parseColor("#FF0A66C2"); val STAR = Color.parseColor("#FFE0A100"); val HEART = Color.parseColor("#FFE5484D") }

    fun restyle(k: Kit) { kit = k; if (isOpen) build() }
    fun open(t: Tab = Tab.ABOUT) { tab = t; root.visibility = View.VISIBLE; build() }
    fun close() { root.visibility = View.GONE; host.close() }

    private fun dp(v: Int) = kit.dp(v)

    private fun build() {
        root.removeAllViews(); root.setBackgroundColor(kit.surfaceCanvas)
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(16), dp(8)); setBackgroundColor(kit.surfaceChrome) }
        bar.addView(kit.icon("close", kit.mute, 18).apply { setPadding(dp(9), dp(9), dp(9), dp(9)); background = kit.ripple(null, dp(20)); contentDescription = "Close About and Support"; setOnClickListener { close() } }, LinearLayout.LayoutParams(dp(40), dp(40)))
        bar.addView(kit.text("About & Support", 20f, kit.ink, true).apply { setPadding(dp(8), 0, 0, 0) })
        col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(kit.hairline())
        var tabsLp: FrameLayout.LayoutParams? = null
        val tabs = FrameLayout(context).apply { setPadding(dp(16), dp(14), dp(16), dp(4)) }
        tabs.addView(kit.segmented(Tab.entries.map { it.label }, tab.ordinal) { tab = Tab.entries[it]; renderContent() }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL).also { tabsLp = it })
        col.addView(tabs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val sv = ScrollView(context).apply { isFillViewport = true }
        val holder = FrameLayout(context)
        content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(32)) }
        val contentLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL)
        holder.addView(content, contentLp)
        holder.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or2, _ ->
            val w = r - l
            if (w == or2 - ol) return@addOnLayoutChangeListener
            val cw = minOf(dp(640), w); val tw = minOf(dp(520), w - dp(32))
            if (contentLp.width != cw) { contentLp.width = cw; content?.layoutParams = contentLp }
            tabsLp?.let { if (it.width != tw) { it.width = tw; (tabs.getChildAt(0)).layoutParams = it } }
            val n = w < dp(440)
            if (n != narrow) { narrow = n; renderContent() }
        }
        sv.addView(holder)
        col.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        renderContent()
    }

    private fun renderContent() {
        val c = content ?: return
        c.removeAllViews()
        when (tab) { Tab.ABOUT -> about(c); Tab.PROJECTS -> projects(c); Tab.SUPPORT -> support(c); Tab.CONTACT -> contact(c); Tab.CREDITS -> credits(c) }
    }

    // ---- building blocks ----

    private fun label(t: String) = kit.text(t.uppercase(), 11f, kit.faint, true).apply { letterSpacing = .08f; setPadding(dp(6), dp(18), dp(4), dp(8)) }

    private fun group(vararg rows: View?): LinearLayout {
        val card = kit.card()
        rows.filterNotNull().forEachIndexed { i, r -> if (i > 0) card.addView(kit.hairline(64)); card.addView(r) }
        return card
    }

    /** A rounded square holding a white glyph on [bg], like MackDex's list icons. */
    private fun badge(res: Int, bg: Int): View = FrameLayout(context).apply {
        background = kit.shape(bg, dp(10)); layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
        addView(ImageView(context).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(Color.WHITE) }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
    }

    private fun linkRow(res: Int, bg: Int, title: String, sub: String?, onClick: () -> Unit): View =
        kit.row(badge(res, bg), title, sub, kit.icon("chevron", kit.faint, 16), onClick).apply { minimumHeight = dp(60) }

    private fun open(url: String) {
        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) { Toast.makeText(context, "No app can open this link", Toast.LENGTH_SHORT).show() }
    }

    private fun share() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "I am using Mack Web Browser, a free open-source desktop-style browser for Android: ${AboutLinks.BROWSER_REPO}")
        try { context.startActivity(Intent.createChooser(send, "Tell a friend").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    private fun appIcon(sizePx: Int): View = ImageView(context).apply {
        setImageResource(R.drawable.brand_logo); setBackgroundColor(Color.WHITE) // always the white tile, in Light and Dark
        outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, v.width * .24f) } }
        clipToOutline = true; layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
    }

    // ---- tabs ----

    private fun about(c: LinearLayout) {
        val hero = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(12), 0, dp(6)) }
        hero.addView(appIcon(dp(76)))
        hero.addView(kit.text("Mack Web Browser", 22f, kit.ink, true).apply { setPadding(0, dp(12), 0, 0); gravity = Gravity.CENTER_HORIZONTAL }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        hero.addView(kit.text("Version ${host.appVersion()} · GPL-3", 13f, kit.mute).apply { setPadding(0, dp(2), 0, 0); gravity = Gravity.CENTER_HORIZONTAL }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        c.addView(hero)

        val me = LinearLayout(context).apply { orientation = if (narrow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; gravity = if (narrow) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL; setPadding(dp(18), dp(16), dp(18), dp(16)); background = kit.shape(kit.surfaceCard, kit.radius, kit.line) }
        me.addView(ImageView(context).apply {
            setImageResource(R.drawable.dev_avatar); scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(kit.surfacePill) }
            outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true
        }, LinearLayout.LayoutParams(dp(84), dp(84)).apply { if (narrow) bottomMargin = dp(12) else marginEnd = dp(18) })
        val who = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        who.addView(kit.text("Created and developed by".uppercase(), 11f, kit.faint, true).apply { letterSpacing = .06f })
        who.addView(kit.text("Mayank Sarathe", 22f, kit.ink, true))
        who.addView(kit.text("also known as Dynamic_Mack", 12.5f, kit.mute))
        who.addView(kit.text("Mack Web Browser is the standalone companion to MackDex: a desktop-class Android browser with built-in ad blocking, separate profiles and real developer tools, designed and built by one developer. If it makes your tablet better, say hello.", 13f, kit.mute).apply { setPadding(0, dp(8), 0, 0) })
        me.addView(who, if (narrow) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) else LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        c.addView(me, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        c.addView(label("Find me online"))
        c.addView(group(
            linkRow(R.drawable.ic_github, Brand.GITHUB, "GitHub", "@mayank-sarathe") { open(AboutLinks.GITHUB_PROFILE) },
            linkRow(R.drawable.ic_instagram, Brand.INSTAGRAM, "Instagram", "@dynamic_mack") { open(AboutLinks.INSTAGRAM) },
            linkRow(R.drawable.ic_linkedin, Brand.LINKEDIN, "LinkedIn", "Mayank Sarathe") { open(AboutLinks.LINKEDIN) },
        ))
    }

    /** One project: its drawing, name, status tag, what it is, what it does, an optional honest note, and where to go. */
    private fun project(c: LinearLayout, art: Int, name: String, tag: String, tagColor: Int, headline: String, body: String, points: List<String>, note: String?, vararg links: View) {
        val card = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(6)); background = kit.shape(kit.surfaceCard, kit.radius, kit.line) }
        card.addView(ImageView(context).apply {
            setImageResource(art); scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true; contentDescription = "$name illustration"
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(14).toFloat()) } }
            clipToOutline = true
        // Full width on a phone; capped on a tablet, where a full-width drawing pushed the text below the fold.
        }, LinearLayout.LayoutParams(if (narrow) ViewGroup.LayoutParams.MATCH_PARENT else dp(340), ViewGroup.LayoutParams.WRAP_CONTENT))
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(2), dp(14), 0, 0) }
        head.addView(kit.text(name, 22f, kit.ink, true))
        head.addView(kit.text(tag.uppercase(), 10.5f, tagColor, true).apply { letterSpacing = .06f; setPadding(dp(8), dp(3), dp(8), dp(3)); background = kit.shape((tagColor and 0x00FFFFFF) or 0x26000000, dp(20)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
        card.addView(head)
        card.addView(kit.text(headline, 15f, kit.ink, true).apply { setPadding(dp(2), dp(6), 0, 0) })
        card.addView(kit.text(body, 13.5f, kit.mute).apply { setPadding(dp(2), dp(6), 0, dp(4)) })
        points.forEach { p -> card.addView(kit.text("•  $p", 13.5f, kit.ink).apply { setPadding(dp(2), dp(6), 0, 0) }) }
        note?.let { card.addView(kit.text(it, 12.5f, kit.ink).apply { setPadding(dp(10), dp(8), dp(10), dp(8)); background = kit.shape((kit.heart and 0x00FFFFFF) or 0x1F000000, dp(10)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }) }
        card.addView(View(context), LinearLayout.LayoutParams(1, dp(8)))
        links.forEachIndexed { i, r -> if (i > 0) card.addView(kit.hairline(64)); card.addView(r) }
        c.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
    }

    private fun projects(c: LinearLayout) {
        val blue = kit.accent; val coral = kit.heart
        c.addView(kit.text("More from Dynamic Mack", 22f, kit.ink, true).apply { setPadding(dp(2), dp(14), 0, 0) })
        c.addView(kit.text("Mack Web Browser is one of three projects by the same developer, Mayank Sarathe. Here are the other two. These are his own projects, not paid ads, and nothing is loaded until you open a link.", 13.5f, kit.mute).apply { setPadding(dp(2), dp(6), 0, 0) })
        project(c, R.drawable.proj_mackdex, "MackDex", "Free · open source", blue,
            "Turn your Android phone or tablet into a desktop computer.",
            "Add a keyboard, a mouse and a screen, and your Android apps open in windows on a real desktop. It is the app Mack was first built for.",
            listOf(
                "Four familiar desktops in one app: macOS, Windows 11, Windows 10 and ChromeOS.",
                "No root, no Shizuku and no PC needed. It pairs once with Wireless debugging and runs its own helper.",
                "A built-in terminal, a dock or taskbar, a launcher and keyboard shortcuts.",
                "Works with Mack: launched from MackDex, Mack takes on the same look, and Work Mode lets Mack share your screen in a web meeting.",
                "Needs Android 11 or newer. No account, no analytics, no server.",
            ), null,
            linkRow(R.drawable.ic_github, Brand.GITHUB, "MackDex on GitHub", "Screenshots, the install guide and the source") { open(AboutLinks.MACKDEX_REPO) },
            linkRow(R.drawable.ic_star_small, Brand.STAR, "Download MackDex", "The APK is on the Releases page") { open(AboutLinks.MACKDEX_RELEASES) })
        project(c, R.drawable.proj_visionpath, "VisionPath", "Prototype · in development", coral,
            "A low-cost smart white cane that senses ahead at head, knee and ground level.",
            "A cane feels only what its tip touches. VisionPath adds sensors to an ordinary white cane and tells the hand what is ahead with a different vibration rhythm for each level.",
            listOf(
                "One small ESP32 board, three distance sensors and a water probe at the tip.",
                "Vibration alerts tuned for crowded streets, with a Street mode.",
                "A phone app, VisionPath Link, over an encrypted Bluetooth link, with a view for the cane user and one for a caregiver.",
                "Built as an MCA Semester III project in the joint programme of IIT Patna and IIIT Ranchi.",
            ),
            "Honest status: VisionPath is a student prototype, not a product or a medical device. It has not been tested with blind or low-vision people yet, and it does not detect drops such as steps down, kerbs and holes. It supports a white cane and mobility training and never replaces them.",
            linkRow(R.drawable.ic_github, Brand.GITHUB, "VisionPath showcase", "Pictures, test results and where it stands today") { open(AboutLinks.VISIONPATH_SHOWCASE) })
        c.addView(label("The developer"))
        c.addView(group(
            kit.row(badge(R.drawable.ic_heart_small, Brand.HEART), "Support the work", "Star, share or sponsor. Always optional.", kit.icon("chevron", kit.faint, 16)) { tab = Tab.SUPPORT; build() }.apply { minimumHeight = dp(60) },
            linkRow(R.drawable.ic_github, Brand.GITHUB, "Mayank Sarathe on GitHub", "@mayank-sarathe") { open(AboutLinks.GITHUB_PROFILE) },
        ))
    }

    private fun support(c: LinearLayout) {
        val hero = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(8), dp(14), dp(8), dp(8)) }
        hero.addView(FrameLayout(context).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor((kit.heart and 0x00FFFFFF) or 0x26000000) }
            addView(ImageView(context).apply { setImageResource(R.drawable.ic_heart_small); imageTintList = ColorStateList.valueOf(kit.heart) }, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
            layoutParams = LinearLayout.LayoutParams(dp(76), dp(76))
        })
        hero.addView(kit.text("Support Mack Web Browser", 22f, kit.ink, true).apply { setPadding(0, dp(12), 0, 0); gravity = Gravity.CENTER })
        hero.addView(kit.text("Mack Web Browser is free, open source and built by one person. If it makes your tablet or phone better, here are a few ways to help it grow.", 13.5f, kit.mute).apply { setPadding(0, dp(6), 0, 0); gravity = Gravity.CENTER })
        c.addView(hero)

        c.addView(label("Help in a minute, for free"))
        c.addView(group(
            linkRow(R.drawable.ic_star_small, Brand.STAR, "Star on GitHub", "The simplest way to help other people find it") { open(AboutLinks.BROWSER_REPO) },
            linkRow(R.drawable.ic_discord, Brand.DISCORD, "Join the Discord community", "Chat with other MackDex users and the developer") { open(AboutLinks.DISCORD) },
            linkRow(R.drawable.ic_heart_small, Brand.HEART, "Tell a friend", "Share Mack Web Browser with someone who would like it") { share() },
            kit.row(badge(R.drawable.ic_github, Brand.GITHUB), "Send feedback", "Report a bug or suggest an idea", kit.icon("chevron", kit.faint, 16)) { tab = Tab.CONTACT; build() }.apply { minimumHeight = dp(60) },
        ))
        if (AboutLinks.DONATE_URL.isNotBlank()) {
            c.addView(label("Sponsor the project"))
            c.addView(group(linkRow(R.drawable.ic_heart_small, Brand.HEART, "Sponsor / Donate", "Help fund the work. Always optional.") { open(AboutLinks.DONATE_URL) }))
        }
        c.addView(label("Follow the developer"))
        c.addView(group(
            linkRow(R.drawable.ic_instagram, Brand.INSTAGRAM, "Instagram", "@dynamic_mack") { open(AboutLinks.INSTAGRAM) },
            linkRow(R.drawable.ic_linkedin, Brand.LINKEDIN, "LinkedIn", "Mayank Sarathe") { open(AboutLinks.LINKEDIN) },
        ))
        c.addView(kit.text("Thank you for using Mack Web Browser.", 13f, kit.mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(18), 0, 0) })
    }

    private fun contact(c: LinearLayout) {
        c.addView(kit.text("Found a bug or have an idea? Write it here and it opens as a new issue on the Mack Web Browser GitHub page, where the developer reads it. You need a free GitHub account, and no email address is involved.", 13f, kit.mute).apply { setPadding(dp(4), dp(10), dp(4), dp(10)) })
        val form = kit.card(14)
        form.addView(kit.segmented(listOf("Bug", "Idea", "Question"), kind) { kind = it })
        form.addView(View(context), LinearLayout.LayoutParams(1, dp(12)))
        val (box, subjectField) = kit.field("Subject", subject, "Subject")
        subjectField.addTextChangedListener(watch { subject = it })
        form.addView(box)
        val msg = EditText(context).apply {
            setText(message); hint = "What happened, or what would you like?"; textSize = 14f; setTextColor(kit.ink); setHintTextColor(kit.faint)
            minLines = 6; gravity = Gravity.TOP or Gravity.START; setPadding(dp(12), dp(10), dp(12), dp(10)); background = kit.shape(kit.surfacePill, kit.radius)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            addTextChangedListener(watch { message = it })
        }
        form.addView(kit.text("Message", 12f, kit.mute, true).apply { setPadding(dp(2), 0, 0, dp(4)) })
        form.addView(msg, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        form.addView(kit.toggleRow("Include device and app version", null, includeInfo, { includeInfo = it }))
        c.addView(form)
        c.addView(kit.smallButton("Send on GitHub", primary = true) {
            if (subject.isBlank()) { Toast.makeText(context, "Write a subject first.", Toast.LENGTH_SHORT).show(); return@smallButton }
            val name = listOf("Bug", "Idea", "Question")[kind]
            val body = buildString {
                append(message.trim())
                if (includeInfo) append("\n\n---\nMack Web Browser ${host.appVersion()} · Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL} · ${host.engineName()}")
            }
            val labelName = listOf("bug", "enhancement", "question")[kind]
            open("${AboutLinks.BROWSER_REPO}/issues/new?labels=${Uri.encode(labelName)}&title=${Uri.encode("[$name] ${subject.trim()}")}&body=${Uri.encode(body)}")
        }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(16) } })
    }

    private fun watch(onText: (String) -> Unit) = object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) { onText(s?.toString().orEmpty()) }
    }

    private fun credits(c: LinearLayout) {
        c.addView(label("Open-source credits"))
        c.addView(group(
            linkRow(R.drawable.ic_github, Brand.GITHUB, "Smart Dock 1.15.0", "By axel358 and contributors · GPL-3. MackDex is based on it.") { open(AboutLinks.SMART_DOCK) },
            kit.row(infoBadge("shield"), "Brave adblock-rust", "Ad and tracker blocking engine · MPL-2.0", null, null).apply { minimumHeight = dp(60) },
            kit.row(infoBadge("code"), "EasyList and EasyPrivacy", "Filter lists bundled with the app · CC BY-SA 3.0", null, null).apply { minimumHeight = dp(60) },
            linkRow(R.drawable.ic_github, Brand.GITHUB, "Mack Web Browser", "GPL-3 · free software, no warranty") { open(AboutLinks.GPL3) },
        ))
        c.addView(label("Engine and limits"))
        c.addView(group(
            kit.row(infoBadge("tools"), "Web engine", host.engineName(), null, null).apply { minimumHeight = dp(60) },
            kit.row(infoBadge("shield"), "Filter engine", host.filterEngineName(), null, null).apply { minimumHeight = dp(60) },
            kit.row(infoBadge("shield"), "Blocked today", "${host.blockedToday()} requests", null, null).apply { minimumHeight = dp(60) },
        ))
        val limits = kit.card(14)
        limits.addView(kit.text("Known WebView limits", 14f, kit.ink, true))
        limits.addView(kit.text("Pages run in Android System WebView, so the browser has no extensions and no sync. WebView adds an X-Requested-With header with this app's id to requests; versions that offer a switch have it turned off automatically, others (WebView 159 included) cannot remove it. Passkeys, Credential Manager and Chrome sync are not available.", 12.5f, kit.mute).apply { setPadding(0, dp(6), 0, 0) })
        c.addView(limits, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
    }

    private fun infoBadge(icon: String): View = FrameLayout(context).apply {
        background = kit.shape(kit.surfacePill, dp(10)); layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
        addView(kit.icon(icon, kit.mute, 20), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
    }
}
