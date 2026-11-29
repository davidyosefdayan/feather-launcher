# Polish pass

## Agreed

- Keys: a number that has a hold shortcut typed the plain digit in other apps and never reached the T9 keyboard, so its letters couldn't be typed (since 1.7). While a text box is being edited, numbers go straight to the keyboard, and their shortcuts don't run there. It has to be accurate, and the same in every text box. (David, 2026-11-28: "If we could do this accurately, then I think that's acceptable because anyway, people don't expect when they're typing, holding down might actually want to trigger something")
- Menus opened with a finger don't show Move, which moves things with the arrow keys: on home screen items, on apps in the app list and on category tabs. Opened from the keypad, they do. (David, 2026-11-28: "if I click something with my finger it shouldn't be like you know something that only D-pad control if I hold down it with a d-pad then it makes sense")

## Open

- Keys: * and # keep their shortcuts while typing, as in 1.7: held, one runs its shortcut, and a quick press types the character, so the keyboard's own use of that key is lost. Sending them to the keyboard broke David's hold * to switch keyboards ("that doesn't work anymore because now if I'm already in the key thing I just hold down and it presses a bunch of stars"). Built for David to try. (Claude's recommendation)
- Keys: a number held in a text box is left to the phone, and on David's M5 Android then opens the dialer's Fast dial screen. The phone has no setting for it. Feather can only stop it by taking the number, and then the T9 keyboard can't have it. One way around: when Fast dial opens right after a held number, Feather goes back and runs its own shortcut; it would be made for this kind of phone only. (question)
- Keys, lock screen: a held number runs its shortcut on the lock screen, and a quick press still types the PIN. The number also reaches the lock screen, since a key Feather takes can't be handed back, so on a phone that takes PIN digits there a held number may also be typed as one. Built for David to try. (David's idea, still exploring: "I have one of my shortcuts set up to open the flashlight, and I like using that even when it's on lock screen")
- Keys: a number held just after unlocking opens the phone's speed dial, not Feather's shortcut. For up to about a second after the PIN is accepted, Android still reports the phone as locked, so Feather leaves the number to the phone (measured on an emulator; David saw it "right when I opened the lock screen for the first time"). Android gives no signal for that moment. On a phone with no PIN, Feather could take numbers on the lock screen outright, which would close it there. (question)
- Wallpaper: how the kinds fit together. Weather, Your photo, Photo Shuffle and Light & dark each quietly turn the others off, and nothing shows which one is in use beyond a small "In use" caption. (question)
- Wallpaper, Light & dark: one screen that shows both halves and stays open until both are chosen. Today the first half sends you back to the gallery with a "Now pick the dark one" toast, and the pair has to be opened again. (Claude's recommendation, from David: "we don't have a screen for picking a pair")
- Wallpaper, Light & dark: either half can be your own photo. Today a half can only come from Collections or Colors. (Claude's recommendation)
- Wallpaper, Light & dark: choosing the first half turns off Weather or Photo Shuffle straight away, before there's a pair to replace it. Turn them off only once both halves are chosen. (Claude's recommendation)
- Wallpaper, Photo Shuffle: choose a whole album instead of tapping every photo. Android's photo picker can't select an album, so this needs photo access and Feather's own album list. (David's idea, still exploring)
- Wallpaper, Photo Shuffle: see which photos are in the shuffle, and add or remove some. Today choosing photos again replaces them all. (Claude's recommendation)
- Wallpaper, Photo Shuffle: how its card and sheet look. (David's idea, still exploring: "it looks horrible")
- Wallpaper, Set wallpaper: replace the list of four (Home and lock screen, Lock screen and blurred home screen, Home screen only, Lock screen only) with something clearer. (question)
- Wallpaper, Weather: tapping it sets it at once, with no preview, unlike every other wallpaper. Open the preview first. (Claude's recommendation)
- Wallpaper, Your photo in light and dark: one photo is used for both, dimmed in dark mode when "Dim the wallpaper" is on. Whether that looks right needs checking on the phone. (question)
- Dark mode: "Dim the wallpaper" and the light and dark pair follow the phone's dark mode, while app icons follow Feather's Theme setting. Make all three follow Feather's Theme. (Claude's recommendation)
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
