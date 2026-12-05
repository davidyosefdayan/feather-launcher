<h1 align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/brand/logo-dark.svg">
    <img src="docs/brand/logo.svg" width="360" alt="Feather Launcher">
  </picture>
</h1>

<p align="center">
  A fast, beautiful launcher for any Android phone,<br>
  fully optimized for keypad phones like the TIQ M5 and Qin F22.
</p>

<p align="center">
  <a href="https://featherlauncher.com/download"><b>Download for Android</b></a>
  &nbsp;·&nbsp;
  <a href="https://featherlauncher.com"><b>featherlauncher.com</b></a>
</p>

<p align="center">
  Free and open source. Android 11 and newer.
</p>

<p align="center">
  <img src="website/src/assets/renders/hero.webp" width="24%" alt="Feather's home screen on a keypad phone">
  <img src="website/src/assets/renders/search.webp" width="24%" alt="Smart Search on a keypad phone">
  <img src="website/src/assets/renders/keyboard.webp" width="24%" alt="Feather Keyboard on a keypad phone">
  <img src="website/src/assets/renders/keypad.webp" width="24%" alt="Moving around with the D-pad on a keypad phone">
</p>

## Features

<table>
  <tr>
    <td width="50%" valign="middle">
      <h3>Smart Search</h3>
      <p>Type a name on the number keys. Smart Search finds contacts, apps, settings and files, and you can call or text a contact from the results. Type a phone number to call it.</p>
    </td>
    <td width="50%" align="center"><img src="website/src/assets/renders/search.webp" width="220" alt="Smart Search on a keypad phone"></td>
  </tr>
  <tr>
    <td width="50%" align="center"><img src="website/src/assets/renders/keyboard.webp" width="220" alt="Feather Keyboard on a keypad phone"></td>
    <td width="50%" valign="middle">
      <h3>Feather Keyboard</h3>
      <p>Type on the screen or on the number keys. Both type into the same word, with the same suggestions. Feather Keyboard has English, Hebrew and Yiddish.</p>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="middle">
      <h3>Zmanim and weather</h3>
      <p>The clock shows the Hebrew date, the parsha and the next zman. Add widgets for Zmanim, Weather, Agenda, Now playing and Notifications. The calendar has Yom Tov, fasts, Rosh Chodesh, the Omer and Daf Yomi.</p>
    </td>
    <td width="50%" align="center"><img src="website/src/assets/renders/zmanim.webp" width="220" alt="Zmanim and weather widgets on a keypad phone"></td>
  </tr>
  <tr>
    <td width="50%" align="center"><img src="website/src/assets/renders/shortcuts.webp" width="220" alt="Key shortcuts on a keypad phone"></td>
    <td width="50%" valign="middle">
      <h3>Key shortcuts</h3>
      <p>Hold a number key to open an app or call a contact. You can add a shortcut to any key, for a press, a hold, a double press or two keys together.</p>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="middle">
      <h3>Full D-pad navigation</h3>
      <p>Every screen works with the arrow keys and OK. Hold OK on an app for more options. The touchscreen works too.</p>
    </td>
    <td width="50%" align="center"><img src="website/src/assets/renders/keypad.webp" width="220" alt="Moving around with the D-pad on a keypad phone"></td>
  </tr>
  <tr>
    <td width="50%" align="center"><img src="website/src/assets/renders/dark.webp" width="220" alt="Dark mode on a keypad phone"></td>
    <td width="50%" valign="middle">
      <h3>Dark mode</h3>
      <p>Dark mode dims your wallpaper and turns the icons dark. It can match your phone, and it can have its own wallpaper.</p>
    </td>
  </tr>
</table>

## Make it yours

<table>
  <tr>
    <td width="40%" valign="middle">
      <h3>App categories</h3>
      <p>Sort your apps into categories, each with its own tab. Or keep all apps in one list.</p>
    </td>
    <td width="60%" align="center">
      <img src="website/src/assets/renders/apps-tabs.webp" width="200" alt="The app list with a tab for each category">
      <img src="website/src/assets/renders/apps-all.webp" width="200" alt="The app list with all apps in one list">
    </td>
  </tr>
  <tr>
    <td width="40%" valign="middle">
      <h3>Wallpapers</h3>
      <p>Choose a photo or a color. Photo Shuffle changes your wallpaper every hour, every day or each time the screen turns on.</p>
    </td>
    <td width="60%" align="center">
      <img src="website/src/assets/renders/wallpaper-shuffle.webp" width="200" alt="Photo Shuffle in the wallpaper settings">
      <img src="website/src/assets/renders/wallpaper-picker.webp" width="200" alt="The wallpaper picker">
    </td>
  </tr>
</table>

## Spend less time on your phone

<table>
  <tr>
    <td width="40%" valign="middle">
      <h3>App limits</h3>
      <p>Block apps, or add a wait before they open, all day or on a schedule. A blocked app's icon turns gray, and the app stays blocked however you open it.</p>
    </td>
    <td width="60%" align="center">
      <img src="website/src/assets/renders/limits-locked.webp" width="200" alt="The home screen with blocked apps in gray">
      <img src="website/src/assets/renders/limits-block.webp" width="200" alt="The screen a blocked app shows">
    </td>
  </tr>
  <tr>
    <td width="40%" valign="middle">
      <h3>Notification filters</h3>
      <p>Hide all notifications from an app, or only the ones that mention certain words. Filters also hide notifications you can't swipe away.</p>
    </td>
    <td width="60%" align="center">
      <img src="website/src/assets/renders/front-filters.webp" width="200" alt="Notification filters">
    </td>
  </tr>
</table>

## More features

- **Swipe typing, emoji and voice typing.** Feather Keyboard also learns the words you type and puts in Hebrew final letters for you.
- **Custom categories.** Add your own categories and choose the apps in each one.
- **Hidden apps.** Hide apps on their own page, with a PIN if you want one.
- **Notification badges.** An app's icon shows how many notifications it has.
- **Backup and restore.** Save your setup to a file and restore it on another phone.
- **Setup over adb.** Load categories, hidden apps, shortcuts and filters from a JSON file to set up many phones the same way ([below](#bringing-in-a-setup)).
- **Open source.** Plain Kotlin and platform Views, no AndroidX and no third-party libraries, so it opens instantly even on slow phones.

<details>
<summary><b>Everything Feather does, in detail</b></summary>


**Home screen and app list**
- Pages, a dock, folders and widgets. Drag a widget over another and they swap places.
- A clock with the date, the Hebrew date and parsha, and under it the weather and what's coming up next.
- Widgets in Android's own style, colored from your wallpaper: Agenda, Weather, Now playing, Zmanim and Notifications.
- A Jewish calendar (Yom Tov, fasts, Rosh Chodesh, the parsha, the Omer and Daf Yomi) and zmanim for your location.
- An app list grouped into categories (with tabs) or all at once (with category chips). Drag apps to reorder them or move them between categories.
- Hidden apps, kept on their own page behind an optional PIN.
- A red badge with the number of notifications an app has, as on iPhone (folders add up their apps'), and a dot on apps you've installed but haven't opened yet.
- Colors taken from your wallpaper, and an iOS-style dark mode: dark or tinted icons, a dimmed wallpaper, and an optional light and dark wallpaper pair that switches by itself.
- A built-in wallpaper picker: your photos, calm colors, and free photos from Unsplash photographers.

**Smart Search**
- Apps, contacts (any of their numbers), app shortcuts, phone settings and files, with T9 and letter matching.
- Type a number on the home screen to dial it; the Call key places the call.

**Made for keypads**
- Every screen works with the arrow keys and OK, with a clear highlight. Hold OK on anything for its menu, and move icons, widgets, categories and apps with the arrows.
- Hold a number to open its app. Hold Up for search, Down for the app list, Left and Right for pages and categories.
- Key shortcuts: press, hold, double press or two keys together, in all apps, the home screen or one app. Open apps, call people, toggle the flashlight, switch keyboards and more.

**Feather Keyboard**
- One keyboard for the keypad and the screen: T9 on the number keys, and a touch keyboard with swipe typing, both with the same suggestion bar.
- English, Hebrew and Yiddish, with Hebrew final letters put in for you. It learns your words and suggests your contacts' names, and never suggests curses.
- On the keypad: # changes the mode (T9, abc, 123), * changes the letters (each language, and capitals), 1 types symbols and emoji.
- Emoji with search, emoji suggested beside words, voice typing, and what you just copied, ready to paste.

**Calmer phone**
- **App limits:** block chosen apps or make them wait before opening, all day or between two times on the days you pick, however they're opened. Changing limits can need a wait, a PIN or a restart.
- **Notification filters:** hide notifications by app and by words or patterns, always or during an app limit, with a history of what was hidden.

</details>

## Install

Download the newest APK from [featherlauncher.com/download](https://featherlauncher.com/download) (or the [releases page](https://github.com/davidyosefdayan/feather-launcher/releases)) and install it, or build it yourself:

```sh
./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

The first time it opens, a short welcome sets it as your home screen and lets you choose how apps are arranged. Other permissions are only asked for when you turn on the feature that needs them (accessibility for App limits and key shortcuts, notification access for filters, contacts for search). Everything is optional.

Requires Android 11 or later.

### Feather Dev and betas

**Feather Dev** is a separate app for trying out work that isn't released yet. It installs next to Feather, with its own settings, so your real home screen isn't touched. It has an orange icon. Build and install it with:

```sh
./gradlew installDebug
```

Test builds of branches and pull requests go to Feather Dev, never over the real Feather. Every pull request gets a Feather Dev build on GitHub, linked in a comment. Every Feather Dev build is signed with the same public test key (`app/feather-dev.jks`), so any one installs over any other and keeps its settings. Feather Dev doesn't update itself.

To copy your setup into Feather Dev, use **Settings → Backup and restore**: save a backup in Feather, then restore it in Feather Dev (or the other way round). To switch which one is your home screen, use **Settings → Default home app** in either one, or your phone's Settings → Apps → Default apps → Home app.

**Betas:** every merge to `main` builds the real Feather as the [beta](https://github.com/davidyosefdayan/feather-launcher/releases/tag/beta) pre-release, replacing the one before. It installs over Feather, and the next release updates it as usual. To get each new beta through the app's updater, turn on **Settings → Updates → Get beta updates** (on by itself once a beta is installed); turned off, it waits for the next release.

### Updates

Once a day the app checks this repository's releases. When there's a newer version, a notification says so (on Android 13 and newer, once notifications are allowed), **Update available** shows at the top of Settings, and the home screen's menu puts a dot on Settings. Update downloads the APK, checks it against the release's checksum, and hands it to Android, which only accepts it if it's signed with the same key. The first time, Android asks you to allow Feather Launcher to install apps. Once it's installed, the home screen shows what's new, from the notes of every release since the version you had.

**What Feather counts:** the daily check goes through featherlauncher.com, which counts it so we know how many phones use Feather. It sends the Feather version, whether it's a beta, and the Android version, and nothing else: no ID, no phone number, no list of apps. Cloudflare, which runs the site, also notes the country it comes from. Feather sends us nothing else, apart from feedback you choose to send. (Weather and place names come from Open-Meteo and OpenStreetMap, and photos from Picsum, straight from your phone; none of that is counted.) If featherlauncher.com doesn't answer, the app asks GitHub directly. Feather Dev isn't counted.

To try the whole update on an emulator without GitHub, build two release-signed versions that read releases from your computer, install the older one, and serve the newer one with a `releases` file shaped like GitHub's [list of releases](https://docs.github.com/en/rest/releases/releases#list-releases) (`tag_name`, `published_at`, `body`, and an `assets` entry with `browser_download_url`, `size` and `digest`):

```sh
./gradlew :app:assembleRelease -PupdateFeed=http://10.0.2.2:8000 -PtestVersion=1.7.1 -PtestCode=150   # install this one
./gradlew :app:assembleRelease -PupdateFeed=http://10.0.2.2:8000 -PtestVersion=1.8 -PtestCode=151     # serve this one
python3 -m http.server 8000 --directory my-feed
```

These options are only for that test: never publish a build made with them.

To publish a release:

1. Raise the version (`val release`) in `app/build.gradle.kts`. The `versionCode` is the number of commits, so it goes up by itself.
2. Build from an up-to-date `main` with `./gradlew :app:assembleRelease`, signed with the release key (`setup/keystore.properties`). Every release must use the same key, or phones can't update to it.
3. Create a GitHub release tagged `v` plus the version name (`v1.1`) and attach the APK as `FeatherLauncher-1.1.apk`.
4. Write the release notes as a changelog of what this version changed, not install steps (those are here): a sentence on what the release is about, then short plain items under **New**, **Changed** and **Fixed**, saying where to find new things (Settings → App limits), and a **Full changelog** link comparing with the last version. The app shows these notes before and after updating, with New, Changed and Fixed as labels, and leaves out the compare link. Write them for people who don't know what GitHub or an APK is.

## Bringing in a setup

Categories, hidden apps, key shortcuts and notification filters can be loaded from a JSON file over adb, which is handy when setting up several phones the same way. See [`docs/setup-example.json`](docs/setup-example.json):

```sh
adb shell am broadcast -a app.featherlauncher.SETUP -n app.featherlauncher/.SetupImport \
    --es json64 "$(base64 < my-setup.json | tr -d '\n')"
```

Only adb can send it. Every part is optional: `categories` and `hidden` replace the app list layout, and `shortcuts` and `filters` are added to what's there.

## Design

- Flat and modern: no borders except a faint hairline on surfaces over the wallpaper, no card inside a card, rounded highlights, even padding, and corner radii that nest.
- Icons are [MingCute](https://github.com/Richard9394/MingCute) line icons (filled for selected states).
- Surfaces on the wallpaper take its color. Menus and sheets follow light or dark mode.
- Tapping moves, holding acts: on the keypad, holding a key never just moves the highlight.

## Code map

| File | What it does |
| --- | --- |
| `HomeActivity` | The home screen activity: panels (app list and Smart Search), keys, menus, app list drags |
| `HomeScreen`, `Workspace` | Pages, dock, widgets and folders, and how they're saved |
| `AppRepository`, `IconShape`, `IconLooks` | Installed apps and their icons, including dark and tinted icons |
| `Categories`, `Category` | App list categories |
| `SmartSearch`, `Search`, `Contacts`, `Shortcuts` | Search, with T9 |
| `Overlays`, `Components`, `Ui`, `Theme` | The design system: menus, sheets, rows, spacing, type and colors |
| `SettingsActivity` and `*Settings` | Settings pages |
| `LauncherService` | Accessibility service: App limits and key shortcuts |
| `AppLimits`, `LimitActivity`, `LimitSettings`, `MediaGuard` | App limits |
| `KeyShortcuts`, `KeyActionRunner` | Key shortcuts |
| `NotificationService`, `NotificationFilters` | Notification filters |
| `NotificationBadges`, `IconBadges` | Notification counts on app icons, and the other marks drawn on icons |
| `Updates` | Updates from GitHub releases |
| `ClockInfo`, `Glance`, `Zmanim`, `JewishCalendar`, `SecondCalendar` | The clock's lines, zmanim and calendars |
| `Widgets`, `WidgetView`, `FeatherWidgets`, `NotificationsWidget`, `WidgetStyle`, `Weather` | Other apps' widgets, the widget list, and Feather's own widgets |
| `WallpaperActivity`, `DarkMode` | Wallpapers and dark mode |
| `Setup`, `SetupImport` | First-run checklist, and loading a setup over adb |
| `keyboard` module, `KeyboardPage` | Feather Keyboard (the input method, its views and data) and its settings |
| `typing` module | The keyboard's engine in plain Kotlin: word lists, T9, suggestions and swipe typing, with tests |

## License

GNU General Public License v3.0; see [LICENSE](LICENSE). You're free to use, change and share Feather Launcher, including your own versions, as long as they stay open source under the same license.

Contributors sign a [Contributor License Agreement](CLA.md) once, on their first pull request: they keep the copyright to their work and let the maintainer use it under any license. See [CONTRIBUTING.md](CONTRIBUTING.md).

The [MingCute](https://github.com/Richard9394/MingCute) icons are under the Apache License 2.0 ([docs/MINGCUTE_LICENSE](docs/MINGCUTE_LICENSE)).

Feather Keyboard's word lists and emoji names come from:
- English: [Traditional T9](https://github.com/sspanak/tt9)'s list (Apache License 2.0), built from [SCOWL](http://wordlist.aspell.net).
- Hebrew: Traditional T9's list, from [eyaler/hebrew_wordlists](https://github.com/eyaler/hebrew_wordlists) and Hspell (AGPL-3.0).
- Yiddish: word counts from the [Leipzig Corpora Collection](https://wortschatz.uni-leipzig.de) (CC BY 4.0).
- Next-word suggestions (English and Hebrew): counted from sentences in the [Leipzig Corpora Collection](https://wortschatz.uni-leipzig.de) (CC BY 4.0).
- Emoji names: the [Unicode CLDR](https://cldr.unicode.org) annotations (Unicode License v3, in `keyboard/src/main/assets/emoji/LICENSE-unicode.txt`).

Details are in [keyboard/dictionaries/README.md](keyboard/dictionaries/README.md).
