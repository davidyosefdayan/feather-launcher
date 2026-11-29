# Polish pass

## Agreed

- Keys: a number that has a hold shortcut typed the plain digit in other apps and never reached the T9 keyboard, so its letters couldn't be typed (since 1.7). While a text box is being edited, numbers go straight to the keyboard, and their shortcuts don't run there. It has to be accurate, and the same in every text box. (David, 2026-11-28: "If we could do this accurately, then I think that's acceptable because anyway, people don't expect when they're typing, holding down might actually want to trigger something")
- Keys: * and # keep their shortcuts while typing, as in 1.7: held, one runs its shortcut, and a quick press types the character, so the keyboard's own use of that key is lost. Android gives no way to hand a key back to the keyboard. (David, 2026-11-28: "it works so thats ok")
- Menus opened with a finger don't show Move, which moves things with the arrow keys: on home screen items, on apps in the app list and on category tabs. Opened from the keypad, they do. (David, 2026-11-28: "if I click something with my finger it shouldn't be like you know something that only D-pad control if I hold down it with a d-pad then it makes sense")
- Wallpaper, Set wallpaper: the lock screen and home screen side by side, each with a tick (both ticked to begin with), a "Blur the home screen" switch and a Set wallpaper button. It replaces the list of four (Home and lock screen, Lock screen and blurred home screen, Home screen only, Lock screen only). (David, 2026-11-29: "i like this part this ivery good")

## Open

- Keys, lock screen: a held number runs its shortcut on the lock screen, and a quick press still types the PIN. The number also reaches the lock screen, since a key Feather takes can't be handed back, so on a phone that takes PIN digits there a held number may also be typed as one. Built for David to try. (David's idea, still exploring: "I have one of my shortcuts set up to open the flashlight, and I like using that even when it's on lock screen")
- Wallpaper: the wallpaper screen opens with the current lock screen and home screen side by side and a line naming what is in use (Weather, Photo Shuffle, Light & dark, or the photo's name). Today a photo or color in use isn't marked at all, and Weather, Photo Shuffle and Light & dark only get a small "In use" caption. Android doesn't let an app read the phone's wallpaper (checked on Android 17), so Feather shows what it set itself: nothing until the first wallpaper is set after updating, and "Set from another app" when another app set it. Built for David to try. (Claude's recommendation; David, 2026-11-29: "i need to see it on my phine to really understand")
- Wallpaper, main screen: the current wallpaper sits in a card of its own, with a "Choose a wallpaper" heading over the choices below it, so it doesn't read as one more picture to choose. The other way is how Pixel and Samsung do it: a first screen with only the current wallpaper and a Change wallpaper button, and the choices on a second screen; that costs a tap every time, and after updating the first screen would be nearly empty until a wallpaper is set. The card is built for David to try. (question; David, 2026-11-29: "why is current walappwer and everyhting else alls same kinf of ui in same screen", "the main screen we start on i am unsure about")
- Wallpaper, preview: pinch to zoom in (up to 3 times) and drag, so only part of a picture can be set. Collection photos are downloaded at the screen's size, so they get soft when zoomed far in. Built for David to try. (David's idea, still exploring: "theres no way to zoom in when setting walmpaper, lets say i want to zoom into it and set only na areae")
- Wallpaper, Light & dark: take it out. The wallpaper screen no longer offers a light and dark pair, and "Dim the wallpaper" in Settings stays as the one thing dark mode does to a wallpaper. Samsung has only a dim switch on its wallpaper screen, iPhone has a dim switch and dark versions of its own wallpapers, and Pixel has neither; none lets you choose a second picture. Built for David to try. Not decided: what happens to a pair someone already has. In the trial it keeps changing with dark mode until a new wallpaper is set on the home screen. (David's idea, still exploring, 2026-11-29: "I'm thinking to just drop the whole dark mode", "a lot of people don't use it")
- Wallpaper: wallpapers that come with their own dark version, as Apple's do, instead of a pair people put together. (David's idea, still exploring, 2026-11-29: "It's really more intended for an image that actually has a pair... Maybe we can make custom wallpapers that do that. I don't know")
- Wallpaper, Photo Shuffle: choose a whole album instead of tapping every photo. Android's photo picker can't select an album, so this needs photo access and Feather's own album list. (David's idea, still exploring)
- Wallpaper, Photo Shuffle: see which photos are in the shuffle, and add or remove some. Today choosing photos again replaces them all. (Claude's recommendation)
- Wallpaper, Photo Shuffle: how its card and sheet look. (David's idea, still exploring: "it looks horrible")
- Wallpaper, Weather: tapping it sets it at once, with no preview, unlike every other wallpaper. Open the preview first. (Claude's recommendation)
- Wallpaper, Your photo in light and dark: one photo is used for both, dimmed in dark mode when "Dim the wallpaper" is on. Whether that looks right needs checking on the phone. (question)
- Dark mode: "Dim the wallpaper" follows the phone's dark mode, while app icons follow Feather's Theme setting. Make both follow Feather's Theme. (Claude's recommendation)
- Settings: go through every page and fix wording, order and leftovers. (David's idea, still exploring)
- Settings: a Home screen page for the grid, the dock, and "App names on the home screen" (today under Appearance → Icons). (Claude's recommendation)
- Settings, grid: choose how many apps fit on a page. Today it's 4 across, with the rows fitted to the screen (3 to 7). (David's idea, still exploring)
- Settings, dock: turn the dock off. Android doesn't require one; each launcher draws its own. (David's idea, still exploring)
- Feedback: a way to send feedback from Settings. It could file a GitHub issue (GitHub only takes issues from a signed-in account, so Feather would need a small service in between) or send an email; many keypad phones have no browser or email app. (David's idea, still exploring: "maybe it would just be email or I don't know what but we definitely need some way to get feedback")
- Audit: a general bug and performance check of the whole launcher, now that other people use it. (David's idea, still exploring: "want to make sure it's like bug-free and cleaning, consistent experience")
- Home screen: on a touch phone the first icon is sometimes highlighted when the home screen opens. David isn't sure whether he had pressed an arrow key. Not reproduced yet. (question)
- README says "Requires Android 13 or later"; Feather has installed on Android 11 and newer since #8. (Claude's recommendation: fix the line)

## Rejected

- Keys, lock screen: held numbers stay off on the lock screen of every phone, so a key held in a pocket can't open an app or start a call. (David, 2026-11-28: "these are physical buttons people don't usually by mistake press them")
- Wallpaper, Light & dark: a better sheet for putting the pair together (both pictures shown, coming back until both are chosen, either one your own photo). Tried on the phone. (David, 2026-11-29: "the light mode dark mode thing still makes no sense")
- Wallpaper, Light & dark: an "In dark mode" row under the current wallpaper with Same wallpaper, Dimmed and A different wallpaper. Tried on the emulator; kept on the local branch `wallpaper-in-dark-row`. (David, 2026-11-29: "it makes zero sense at all")

## Deferred

- Keys: a number held while typing opens the phone's Fast dial instead of its shortcut. https://github.com/davidyosefdayan/feather-launcher/issues/49
- Keys: a number held just after unlocking opens the phone's speed dial instead of its shortcut. https://github.com/davidyosefdayan/feather-launcher/issues/50
