# Mack Web Browser – Privacy Policy

_Last updated: 2026-12-27_

Mack Web Browser is a free, open-source (GPL-3) Android browser. The developer
does not operate any server for it and does not collect, receive, sell or share
your data.

## What stays on your device

Browsing history, bookmarks, tabs, downloads, site permissions, settings,
profiles and cookies are stored only on your device, inside the app's private
storage. Nothing is uploaded to the developer.

## Speed features that touch the network

- **Early connections (preconnect):** only when you act. Focusing the address bar on the Start Page opens a connection to your
  default search engine's address; pressing a Start Page shortcut or a bookmark opens one to that site's address, a moment before the
  page loads. Nothing is contacted at startup, while idle or in the background, and typed text is never used for it.
- **Data Saver / Fast Browse (off by default):** when you turn it on in Settings, page loads carry a `Save-Data: on` request header
  and pages are asked to lazy-load images and not autoplay video. No request is blocked and nothing is sent anywhere new.
- **Filter-list updates (on by default, Wi-Fi/unmetered only, can be turned off in Settings → Privacy & Shields):** the app downloads public ad-blocking
  lists over HTTPS from `easylist.to`, `ublockorigin.github.io` and `filters.adtidy.org`, and in Maximum mode also from `raw.githubusercontent.com`
  (HaGeZi). Each request is a plain GET that carries no cookies, no account and no identifier; the user agent is the generic `MackWebBrowser-FilterUpdate`.
  The servers see your IP address like any download. "Check for filter updates now" does the same on any network.
- **The developer's project list (rides with the filter-list updates):** the Start Page and About & Support show a short list of the
  developer's other projects ("More from Dynamic Mack"). A copy ships inside the app. About once a day, under the same conditions as the
  filter lists (HTTPS, Wi-Fi/unmetered only, only while "Auto-update filter lists" is on), the app downloads one small public file,
  `docs/projects.json` of this project, from `raw.githubusercontent.com`. It is the same kind of plain GET: no cookies, no account, no
  identifier, the generic `MackWebBrowser-FilterUpdate` user agent. GitHub sees your IP address like any download; the developer receives
  nothing and cannot tell who fetched it. The file is treated as plain text, and links in it are only accepted when they point at the
  developer's own GitHub account. If you hide the section (Customize → "Projects card" / "Projects button"), the file is not downloaded at all.
- **SponsorBlock (off by default; nothing is sent while it is off):** when you turn it on, watching a YouTube video sends the first 4 hex characters of the
  SHA-256 of the video id to `sponsor.ajay.app` (never the id, your account or the page address), and the app picks the matching video locally.
- **Shield filter cache:** the compiled ad-blocking engine is stored in the app's private storage so it starts faster.

## Signing in with Google (optional)

If you choose to sign in with Google, the app asks Google for the basic
`openid`, `email` and `profile` scopes only. It receives your name, email
address and profile picture. These are stored locally on your device to show
your name and avatar in the browser and in your local profile. They are not sent
to the developer or to any third party.

You can sign out at any time from the profile card; this removes the stored
name, email and picture from the device. You can also revoke the app's access
in your Google Account under Security → Third-party access.

Use of information received from Google APIs adheres to the
[Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy),
including the Limited Use requirements.

## Syncing with Google Drive (optional, off until you press it)

If you press **Sync now** (Settings → Profiles) on a profile signed in with Google, the app asks Google for the `drive.appdata`
permission. It uses it to keep one small file with your bookmarks and New Tab shortcuts (titles and addresses) in the app's private
`appDataFolder` in **your own** Google Drive, so your other devices running this app can merge them. That folder is hidden from your
normal Drive view, only this app can read it, and the app cannot see any other file in your Drive. Nothing is sent to the developer or
any third party. Passwords, history, cookies and downloads are never synced. You can revoke the permission in your Google Account
(Security → Third-party access), which also lets you delete the app's hidden Drive data.

## Screen sharing (optional, asked every time)

A website can ask to share your screen (for example in a meeting). The browser shows its own consent dialog first. Frames then come
either from the MackDex app on your device (only if you turned on "Let Mack share the screen" there and both apps are
signed with the same key), or from Android's own screen-capture prompt, which you must accept. Frames go only to the page you
allowed, for as long as you share; they are not stored and not sent to the developer.

## Privacy stats on the Start Page
The Start Page shows how many trackers and ads Shields blocked, with an estimate of the data and time saved. These counters are kept per profile in the browser's private storage on your device. They are never sent anywhere, and clearing the profile's data resets them.

## Material You Start Page (optional)
The optional Material You Start Page runs entirely from files bundled in the app. Its original weather, location lookup, proxy, stock
wallpaper and Google Fonts requests were removed, so it contacts no server of its own (`api.weatherapi.com`, `ipinfo.io`,
`mynt-proxy.rhythmcorehq.com`, `picsum.photos` and `fonts.googleapis.com` are never called). Its Shields counters, the To-Do list,
wallpaper and settings stay in the page's local storage on your device. The **MDX IPC** / **Local** chip is a local check of whether the
MackDex app on the same device answers; it sends nothing over the network.

## Websites you visit

Websites you open can set their own cookies and see your IP address, like in any
browser. Their handling of your data is governed by their own policies.

## Contact

Questions: open an issue at
<https://github.com/mayank-sarathe/Mack-Web-Browser/issues>.

## Changes

Changes to this policy are published in this file in the project repository.
