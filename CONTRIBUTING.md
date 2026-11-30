# Contributing to Feather Launcher

Thanks for helping. Bug fixes, fixes for a particular phone, and small improvements are all welcome.

## Before your first pull request

**Sign the Contributor License Agreement.** On your first pull request, the CLA Assistant bot comments with a link: sign in with GitHub and agree once. That covers your present and future contributions. The [CLA](CLA.md) explains what it means: you keep the copyright to your work and give the maintainer permission to use it in Feather Launcher under any license. Feather Launcher stays under the GNU General Public License v3.0, and every version released under it stays available under it.

## Making a change

- **Open an issue first** for anything bigger than a bug fix, so we can agree on the approach before you spend time on it.
- **Keep it focused:** one change per pull request, in the style of the code around it.
- **Test on a phone or emulator,** ideally a small screen and Android 11 as well (Feather supports Android 11 and newer).
- **Run the tests** with `./gradlew test` (they run on your computer, no phone needed). Every pull request runs them too. A fix for a bug that a test could catch comes with that test; see `app/src/test`.
- **Describe what changed and how you tested it** in the pull request.

## How screens work

Every screen follows the same rules, so people find things in the same place everywhere.

- **The top bar** has Back at the left (Close when the screen is something you dismiss, like selecting or adding photos), then the title. Build it with `Components.topBar`.
- **The main action goes at the top right,** as a filled button made with `Components.actionButton`: Save, Apply, Set wallpaper, Add 3. One per screen. Never at the bottom of the page.
- **Name the button after what it does.** Not "Done" or "OK".
- **Never grey the button out.** If something is missing, say what when it's pressed ("Choose a key first").
- **Settings pages save every change straight away** and have no button. A button is only for something you try first and then use (App grid, a wallpaper) or a form you fill in (a shortcut, a filter).
- **Selecting turns the top bar into the selection bar:** Close, how many are selected, and the action (Remove).
- **Choosing one option** works one of these ways, whichever comes first:
  - **On or off:** a switch.
  - **Part of a form you fill in, then Save** (a shortcut, a filter, a limit): two or three short options as buttons in the form.
  - **Changes the whole home screen, so a small picture can't show it** (wallpaper, app grid): its own page, with a preview of the home screen at the top, the options under it and Apply at the top right.
  - **The options are your own pictures** (albums, photos, the wallpaper gallery): a page of pictures, and tapping one picks it.
  - **Everything else:** a row showing the current value, which opens a bottom sheet with a check next to the current one (`Components.choiceSheet`). When the options look different, each gets a small picture in the sheet (`OptionPicture`, a color, an icon shape). A picture of the screen (a theme, the app list) has the phone's own shape, as wallpapers do.
- **Sheets and dialogs** keep their buttons at the bottom.
- **Deleting or turning off** what a page is about is a red row at the end of the page (Delete shortcut, Turn off Photo Shuffle).
- **Ask before anything that can't be undone:** deleting, clearing, removing something the person made, or replacing it (saving a shortcut on a key that already has one). A sheet names what goes and what happens to it, with the action in red: `SettingsActivity.confirm` in Settings. Removing an app or widget from the home screen doesn't ask, since it's put back from the app list, as on other phones.
- **Icons on rows** only where each row goes somewhere different: the main Settings page, Add rows, sheets of actions, and lists where the icon tells the items apart (the kind of shortcut). Rows inside a page about one thing have none, since there the icons would all look alike. Pass `0` as the icon.
- **Setup asks for every permission,** so everything works from the start. Anything skipped there is asked for where it's needed: a page shows the access row once there's a shortcut, limit or filter that won't work without it (like Contacts in Smart Search).
- **Notes under rows** only when the screen can't explain itself. No warnings about what happens anyway.

## Trying your build

Debug builds install as **Feather Dev**, a separate app next to Feather, so testing never touches your real home screen:

```sh
./gradlew installDebug
```

Every pull request also gets a Feather Dev build from GitHub; a comment on the pull request links to it. Any Feather Dev build installs over any other and keeps its settings.
