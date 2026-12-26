# Floating pill, action buttons and clipboard: implementation plan

Written 2026-12-25 against main at `7dcd101`. All seven steps are built. **The Essential Key works, with a keyboard open and without** (results under Probe).

Mock-ups: [Sooner Said floating pill](https://claude.ai/artifact/ErUpNGDQz6tsvPyHWR2MQ5).

## Decided

- **Option A** gets built, whatever the Essential Key turns out to allow: a small floating pill, and a keyboard button that never changes size.
- **Nothing in the app is named after one phone's key.** Any button that can start Sooner Said is an "action button". The Essential Key is the first one tested.
- **Someone without such a button** starts from the keyboard, or from a widget on the home screen. A quick settings tile comes along at little cost.
- With a text field active the text goes there. Without one it goes to the clipboard.

Settled since: Nothing's two settings were changed on the phone, and nothing had to be disabled. Started in field A and finished in field B, the text is copied by itself.

## Order of work

| | Change | Needs | Works on its own as |
| --- | --- | --- | --- |
| 1 | Probe, debug build only | Phone | An answer about the key |
| 2 | Take separated from the keyboard | – | No visible change |
| 3 | Pill and fixed button | 2 | The new look, inserting as today |
| 4 | Delivery to field or clipboard | 2, 3 | Dictation that survives a closed keyboard |
| 5 | Widget and tile | 4 | Starting without a keyboard, on any phone |
| 6 | Action button | 4, probe | Starting with a key |
| 7 | Texts, privacy, release | All | Version 2.0.0 |

Each is one pull request. 2 to 5 don't wait for the probe. Each one runs:

```
./gradlew :app:testDebugUnitTest :app:lintDebug
python tools/evaluate.py --check
java tools/VerifyScreens.java
```

## Design

### One take, several ways to start it

All ways to start call the same three functions on `DictationService`, and none keeps state of its own:

```kotlin
enum class Trigger { Keyboard, Key, Widget, Tile, App }

fun start(by: Trigger, held: Boolean = false)
fun finish()
fun toggle(by: Trigger)
```

| State | `toggle` | Key goes down (hold) | Key comes up (hold) |
| --- | --- | --- | --- |
| Idle | Start | Start after 300 ms | – |
| Starting | Ignore | Ignore | Cancel, if this press started it |
| Listening | Finish | Ignore | Finish, if this press started it |
| Finishing | Ignore | Ignore | Ignore |
| Failed | Try again | Start a new take; the failed one stays saved | – |

A release only counts for the press that started the take. So a take started with the key and finished on the pill isn't finished twice.

Before any start: phone unlocked, screen on, key for ElevenLabs present, microphone allowed. If one of the last two is missing, the app opens, as now.

### Pill

- 112 × 52 dp, 10 dp from the left edge, centered 40% down. In the same place with and without a keyboard. In landscape the same share of the height, clear of the cutout.
- It says what is happening. Beside it is one round 48 dp button with the one thing to do about it: cancel, undo, retry or dismiss.
- While a key is held there is no round button. Letting go is how you finish.
- `PenLine` is used as it is: loops for speech, a flat line and a beating pen while finishing.
- It follows the button's style. Problems are pink in Signature.
- TalkBack hears results and problems. It hears nothing while the microphone is on.

| State | Pill | Button | Leaves after |
| --- | --- | --- | --- |
| Starting | Dimmed pen | – | – |
| Listening, held | Handwriting | – | – |
| Listening, tapped | Handwriting, tap to finish | Cancel | – |
| Finishing | Flat line, beating pen | Cancel | – |
| Inserted | Check | Undo | 6 s |
| Copied | Check, "Copied" | – | 2.5 s |
| Copy offered | "Copy" | Dismiss | 30 s |
| Cancelled after 2 s or more | Cross | Undo | 6 s |
| Not sent | "Not sent" | Try again | 6 s |
| Microphone problem | "No microphone" or "No sound" | – | 2.5 s |
| Refused | "Not in password fields" or "Not in this app" | – | 2.5 s |

Times go through `getRecommendedTimeoutMillis`, as today.

### Keyboard button

Always 56 × 44 dp, where it is now. Opening quote to start, closing quote to finish, dots while finishing. It offers nothing else.

### Where the text goes

The field is noted at the start and again when recording stops.

| At the start | When recording stops | When the text is ready | Result |
| --- | --- | --- | --- |
| Field A | Field A, unchanged | Unchanged | Insert, Undo |
| Field A | Field A, unchanged | Changed | Clipboard, Copied |
| Field A | Another field, no field, or cursor moved | – | Clipboard, Copied |
| None | Field B | B unchanged since the stop | Insert, Undo |
| None | Field B | B changed | Clipboard, Copied |
| None | None | Anything | Clipboard, Copied |
| Private field at the start or the stop | Anything but an unchanged field | – | Offer Copy, never by itself |
| Can't tell whether it is a password field or an excluded app | – | – | Offer Copy |
| Password field or excluded app, at any of the three | – | – | Refused, two buzzes, nothing copied |
| Any | Insert sent, not confirmed | – | Offer Copy: copying by itself would suggest it wasn't inserted |

"None, then B" is fixed at the stop, not when the text is ready. Otherwise a tap during the second of cleanup decides where the text lands.

What stays: never insert on a guess, never send a text twice, clips are marked sensitive, takes stay in history unless private.

**Two decisions in [architecture.md](architecture.md) change:**

- The clipboard is no longer only behind a tap. A copy replaces what was there, and the app can't read that first, so there is no undo. Hence a setting, "Copy when there is no text field". Off means Copy is offered instead.
- Closing the keyboard no longer stops recording. The rule was there so that audio never runs without a control on screen. The pill is that control now.

## 1. Probe

A second accessibility service in `app/src/debug`, sharing nothing with `DictationService`. Files: `ProbeService.kt`, `res/xml/probe_service.xml`, and an entry in the debug manifest.

It logs each key without a known key code (action, scan code, repeats, down time, `isCanceled`, keyguard, screen), so never what is typed. On a 300 ms hold it shows a plain capsule, starts a microphone service, and logs time to first sample and loudest level. On release it copies a fixed sentence. No audio is kept or sent.

Before it is installed, `adb shell getevent -lp` and `getevent -l` show the key's device and code without any app.

Read from the Phone (4a) Pro (A069P, Nothing OS `C5.0-261207-1917`, Android 17) on 2026-12-25, without changing anything:

- The key is on the internal device `gpio-keys`, shared with volume up. Its scan code is 250 (`0xfa`), and that device's key layout gives it no name. So the scan code is the only thing to recognize it by.
- Nothing's Essential apps are all enabled.
- Pressed by hand, with Nothing's settings as they were: a hold with no keyboard starts Nothing's recorder with a screenshot, a hold with a keyboard starts Essential Voice, a double press opens Essential Space. All five presses arrived with a clean down and up.

**How Nothing handles the key.** Read from `NtEssentialKeyImpl` in the phone's `nt-services.jar`. It runs in `interceptKeyBeforeQueueing`, before any accessibility service, so consuming the key can't stop it. All three actions go through one package, `com.nothing.ntessentialrecorder`. The key is still passed on afterwards: on the home screen it reached the launcher. Whether it reaches an accessibility service, and with a keyboard open, is for the probe.

Two of Nothing's own settings make it stand down for a hold, with nothing disabled. Both are confirmed on the phone:

| Setting on the phone | Stored as | Effect |
| --- | --- | --- |
| Essential Voice > Customize Essential Key: no action for hold and double press | `nt_essential_voice_action_hold` and `_double_click` = 2 (`NO_ACTION`) | With a keyboard open, Nothing does nothing |
| Essential Key Settings > Activate with Single Tap Before Use: on | `nt_essential_key_mistouch_prevention` = 1 | Without a keyboard, Nothing ignores a press unless another came less than 2 s before. Essential Space's actions then need a tap first |

The catch: every release counts as that tap. Without a keyboard, a second hold less than 2 s after the last one also wakes Nothing's recorder. In both tries it stopped by itself.

`nt_block_essential_key` = 1 only means "Disabled When Screen Is Off or Locked". It is on already, and should stay on.

This version has no setting that lets the key open an app of your choice, though the recorder contains unused text for it ("to open %1$s"). If Nothing turns that on, "Dictate" from step 6 works with it as it is.

**Results, 2026-12-25**, with both settings changed and the probe installed. Nine presses, from the phone's log:

| Test | Result |
| --- | --- |
| Hold on the home screen | **Passed**, 6 of 6. Down and up both reach the accessibility service, 4 to 16 ms late |
| Hold in an app, no keyboard | **Passed**, 1 of 1, in the probe's own screen |
| Microphone with no keyboard | **Passed**, 7 of 7. Android allowed the start and did not silence it. Live 455 to 621 ms after the press, 300 of which are the hold |
| Copy without a field | **Passed**, 7 of 7 |
| Phone locked, screen off | **Passed**, 1 of 1. The key still arrives, so the app's own check for the lock is needed |
| Second hold within 2 s | **Works, with a reservation**. Nothing's recorder does wake up, both times, but stopped before a screenshot or recording. Why is not known, so don't count on it |
| Hold with a keyboard open | **Passed**, 1 of 1, in the Google app. The keyboard stayed open and Essential Voice did not start ("not enabled") |
| Full-screen video, app swiped away, split screen, rotation, taps beside the pill | Not tried |
| Volume keys and Bluetooth keyboard | Not tried |

Most takes were nearly silent (highest level 44 to 196, against 1756 in the first). Either nothing was said or the level is too low; a spoken take has to settle it before step 6 is done.

For step 6: start the microphone on key down and throw it away if the key comes up within 300 ms. That should save most of the hold, so the first word isn't lost.

| # | Try | Passes when | If not |
| --- | --- | --- | --- |
| 1 | Hold, with a keyboard and without | Down and up arrive, 20 times in 20 | No down: step 6 ships without support for this key. No up: press to start and stop only |
| 2 | With Nothing's settings as they are | **Failed on 2026-12-25**: Nothing's actions run | 3 |
| 3 | With both settings above changed. Also two holds in quick succession | Only the probe reacts, with **and** without a keyboard | 4 |
| 4 | With only `com.nothing.ntessentialrecorder` disabled (undone with `pm enable`) | Only the probe reacts | Ship without support for this key |
| 5 | Hold on the home screen, in Chrome, in a full-screen video, with the app swiped away | Microphone live within 300 ms, level above zero | Show the pill first and retry, then a notification to tap |
| 6 | Hold while locked, and with the screen off | Nothing starts | Check before anything else |
| 7 | Capsule over a focused field, split screen, rotation | Cursor and keyboard stay, taps beside it go through | Attach to the display instead |
| 8 | Release without a field | It pastes. Note what Android itself shows | Notification with a copy action |
| 9 | Volume keys, and typing on a Bluetooth keyboard | No delay you can notice | – |

**4 turns off Essential Voice, the recorder and the key's screenshots until undone, so it is only done after you say so.** It is only needed if 3 fails. 5 and 7 matter most: steps 3 to 5 rest on them too.

## 2. Take separated from the keyboard

**Built 2026-12-25.** Nothing you can see has changed. 147 unit tests pass and the rendered screens are the same to the pixel. Not yet tried on the phone.

- `toggle()` and `start()` no longer ask about the keyboard. Only `pressed()`, the keyboard button's own tap, does.
- A take can start without a field. It then has no `Target`, an empty `Place`, and its text is kept for the next field, as withheld text is today. Nothing in the app starts one yet.
- `Spot.kt` says what the cursor is in: `None`, `Field`, `Private` or `Refused`. `awake()` is a check of its own.
- Screen off and an interruption by Android end a take themselves, through `stopTake()`, instead of by way of the keyboard.
- `TakeTest` drives the real service. Its first eight tests were written against the old code and passed there before anything changed.

**For step 4 to remove:** `withoutKeyboard()`, which ends the take when the keyboard goes and marks the field as changed; `editor.invalidate()` in `place()` when the keyboard's window changes; and `bar.visible` in `insert()`. Taking them out earlier would have changed where text goes. Once they are gone, a lock with the screen on has to end a take too, from `awake()`.

**Moved to the steps that use them:**

- Step 4: what the cursor is in without a field (`isPassword` of the focused node, the app in front), and `Unknown`. **Until then nothing may call `start()` without a field**, since password fields and excluded apps aren't checked there.
- Step 6: `Trigger` and `held`, with the key's rows of the state table and their tests.

## 3. Pill and fixed button

**Built 2026-12-25.** 152 unit tests pass, and the rendered pill matches the mock-up in all three styles.

**Smoke tested 2026-12-25** on the Nothing Phone (4a) Pro with Gboard, Signature style, offline with text supplied by a temporary script. Nothing to fix:

- Listening, cancel, insert, undo, finish by tapping the pill, not sent, try again, put away, copy offered and copied all work.
- Taps around the pill reach the app, and the keyboard still types during a take.
- Closing the keyboard ends the take. In landscape the pill is clear of the camera. No button in a password field.
- 12 transitions looked at frame by frame: no flicker or jump.
- Not tried: real transcription, locking the phone during a take, other styles, TalkBack.

Different from what is written below:

- "Insert here" is gone already, not in step 4: the fixed button has no room for it. Text that can't go in its field is offered as Copy for 30 s, and is in the list of recent dictations.
- While "Not sent" shows, the keyboard button sends that recording again, as before.
- The pill has no "Not in password fields" or "Not in this app" yet. Nothing can start there until steps 4 to 6.
- A pill is never shown on a locked phone or with the screen off.

New:

- `Pill.kt`: states and drawing. Takes over `starting`, `listening`, `working`, `failed`, `offer`, `level` and `haptic` from `KeyboardBar`. Uses `Spring`, `Part`, `Fade`, `Swap` and `PenLine`.
- `PillWindow.kt`: a `TYPE_ACCESSIBILITY_OVERLAY` window with `FLAG_NOT_FOCUSABLE`, `FLAG_NOT_TOUCH_MODAL` and `FLAG_LAYOUT_IN_SCREEN`. One size, large enough for the widest state, with `setTouchableRegion` around what is drawn. That is how `Strip` avoids stutter.

The window is added **before** `MicService.start`. Android counts it as a visible window of the app, a second ground for the microphone. It is removed once nothing is shown.

Changed:

- `KeyboardBar.kt` shrinks to a button with three looks. `Strip`, the springs and the growing bar leave it. `KeyboardSurface.kt` stays as it is.
- `ButtonLook.kt`: `bar`, `end` and the like now describe the pill. No new colors.
- `Look.kt`: `BarPicture` becomes `PillPicture`. `StylePage` shows the pill above the keyboard's end.
- News about a saved recording that became text still waits for an open keyboard, so that no pill turns up out of nowhere.

Tests: `KeyboardBarTest` becomes `PillTest`. "Moves from anything to anything", "never leaves the two ends", "what leaves can't be pressed", slow double tap, large text and small phone all move over. "Has no words on it" becomes "words only for results and problems". New: the button keeps its size in every state, touch region equals what is drawn, right-to-left. New pictures for the pill in three styles, light and dark.

## 4. Delivery

**Built 2026-12-25.** 163 unit tests pass. Smoke tested on the Nothing Phone (4a) Pro, offline with text supplied by a temporary script. All of this worked:

- Keyboard closed during a take: it goes on, and the text goes in its field, with Undo.
- Home during a take, and a take started and finished at home: Copied. Android shows its own clipboard card too, with the text hidden.
- Started at home, finished in a field: inserted there. Started in one field, finished in another: copied, and not put in the other.
- Password field and excluded app: refused, nothing copied. Switch off: Copy is offered.
- Not tried: real transcription, and locking the phone during a take.

Different from what is written below:

- `decide` takes one `unchanged`, for the field the text is for, instead of two.
- With the keyboard closed and the cursor still in an unchanged field, the text goes in that field.
- On a locked phone nothing is copied. The text waits for the next time a keyboard opens, and is in the list of recent dictations unless private.
- `Refused` became `Password` and `Excluded`, so that the pill can say which.
- The switch is under Language and accounts until the "Ways to start" page exists.
- No new cases in `tools/cases.json`: most of them have no context already.
- `toggle()` now checks the app in front when there is no field, so steps 5 and 6 can call it.

New `Delivery.kt`, without Android in it:

```kotlin
sealed interface Outcome { Insert, Copy, OfferCopy, Refuse }

fun decide(start: Spot, stop: Spot, now: Spot, sameAsStart: Boolean, sameSinceStop: Boolean, autoCopy: Boolean): Outcome
```

- `finish()` notes the spot at the stop before anything else runs.
- `deliver()` asks `decide`, then calls `insert`, `copy` or `pill.offer`. If the insert is withheld before it was sent, it goes the way of a changed field.
- `news` stays for unconfirmed inserts.
- `copy()` in `Recent.kt` reports failure. Then the pill offers Copy again, and the text is in history.
- Cleanup without a field gets an empty `Place`. Add two cases without context to `tools/cases.json`.
- `Settings.autoCopy`, on by default.

Tests: `DeliveryTest`, one per row of the table, plus every combination of `Spot` to show that none inserts unless the field is known and unchanged.

## 5. Widget and tile

**Built 2026-12-25.** On the phone, both start and finish a take, and the tile closes the shade first. The widget was tried in a test page, not on the home screen itself. There is no `Trigger`: nothing needed to know what a take was started with, except a held press.

- **Widget:** `DictateWidget.kt`, an `AppWidgetProvider` with one `RemoteViews` layout, 1 × 1 and resizable to 2 × 1. Opening quote, closing quote while recording. A widget can't show the handwriting; the pill does that.
- Its tap goes to a receiver that isn't exported and calls `toggle(Trigger.Widget)`. If the service is off, it opens the app where it can be turned on.
- **Tile:** `DictateTile.kt`. Active while recording. Closes the shade with `GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE` first, so that the field underneath has focus again.
- Both are told of each change by the `state` setter, and once more when the service connects, so neither shows a take that ended with a crash.
- From the app they are added with `requestPinAppWidget` and `requestAddTileService`.

Tests: widget for idle, recording and service off. On the phone: tap to first sample, since a launcher adds delay.

## 6. Action button

**Built 2026-12-25.** On the phone: learning, holding with and without a keyboard and at home, a short press, press to start and stop, and "Dictate". The phone doesn't let a script press the real button, so the events were handed to the service. That real presses reach a service is known from the probe, which is gone now.

Different from what is written below:

- One press is enough to learn a button. If it doesn't come up within three seconds, or comes up at once, only "press to start and stop" is offered.
- The page listens for as long as it is open, not for 15 seconds.
- The switch for "Dictate" is on the help page.
- A failed take that couldn't be saved is tried again by the button, not thrown away.

Phones offer their button in two ways, so there are two ways to connect it:

| | How | For example |
| --- | --- | --- |
| **The phone sends a key** | Sooner Said learns it and listens for it | Essential Key; Motorola's AI key, by [another app's account](https://github.com/pratyushtripathi-in/nothingAction) |
| **The phone opens an app** | Its settings are pointed at "Dictate" | Samsung's side button, double press > [Open app](https://www.howtogeek.com/samsung-galaxy-side-button-does-more-than-you-think/) |

The first allows hold to talk. The second can only start and stop.

**Learning a key.** `ActionKey.kt` holds the rules without Android: `KeyIdentity(scanCode, keyCode, device)`, matching, and the hold timer.

- The page asks, the service listens for 15 seconds, and the first usable key is shown for you to confirm. Then it asks for one hold, to see whether the release arrives. Without a release, only "press to start and stop" is offered.
- Never learned: power, volume, home, back, recents, anything that types, and anything on an external device.
- Matching is by scan code and device, or by key code if there is no scan code. No list of phones. A known code is only used to say "Essential Key" instead of "Button 250".
- The hold is 300 ms. `onKeyEvent` compares and returns. Android allows 500 ms, and it sees every hardware key.
- `canRequestFilterKeyEvents` is declared in `accessibility_service.xml`. `flagRequestFilterKeyEvents` is only set while a key is learned or being learned.

**Opened as an app.** `DictateActivity` has no screen: it calls `toggle(Trigger.App)` and ends. Its launcher entry "Dictate" is an `activity-alias` that is off until you turn it on, so nobody gets a second icon unasked. While on, another app could open it too. It takes no input, checks the lock, and the pill always shows. It also serves as a launcher shortcut.

Opening it takes focus from the field for a moment. The delivery table covers that: no field at the start, the field back at the stop.

**In the app.** The "Button" row on the main screen becomes "Ways to start", with four entries:

- **Keyboard button**: position and style, today's page
- **Action button**: not set, or the button's name and what it does
- **Home screen widget**: add
- **Quick settings tile**: add

plus the switch "Copy when there is no text field".

The action button page: *Press your button* > *Found* > hold to talk, or press to start and stop > test > remove. If nothing arrives: "Your phone may only let this button open an app", which leads to the second way. If the phone's own action runs too, a help page says to change it in the phone's settings. That page may name brands, and is the only one that does. What it says about Nothing comes from the probe.

`Screen` gains `Start`, `Key` and `KeyHelp`. `Settings` gains `actionKey` and `actionHold`.

Tests: `ActionKeyTest` for repeats, missing release, two quick presses, cancelled press, keys never learned, and release after the pill finished the take. `FlowTest` through the page, with and without a key found. Pictures of all three screens.

## 7. Texts and release

**Built 2026-12-25.** Version 2.0.0. "What's new" shows once to people who already use the app. Until then nothing is copied by itself.

- `strings.xml`: `accessibility_description`, `permission_detail`, `sharing_detail`, `audio_detail` ("Closing the keyboard also stops recording" is no longer true), `try_help`.
- `PRIVACY.md`: "Clipboard writes require an explicit tap" is no longer true. Add the key filter, what it looks at and what it ignores, and the check of the app in front when there is no field.
- `README.md`, `architecture.md` and `phone-checklist.md`, with this plan's probe results.
- Consent: people who already use the app agreed to less. Show what changed once, before the first automatic copy. The key filter is only used after someone sets a button.
- The Play declaration covers key filtering, before any Play release.
- Update from 1.3.0 on the phone. If Android switches the service off because of the new capability, say so in the release notes. The main screen already asks to turn it back on.

## Done when

- Keyboard button, field active: pill at the left, button keeps its size, text at the cursor.
- Widget on the home screen: tap, talk, tap, Copied, and it pastes.
- Learned key held on the home screen: the same, by letting go. Nothing else on the phone reacts.
- Started with one, finished with another: works, and once.
- Keyboard closed in the middle of a take: recording goes on.
- Started without a field, tapped into one while talking: inserted there.
- Started in A, finished in B: on the clipboard, never in B.
- Tapped into a field after the stop: on the clipboard, not in the field.
- Password field, excluded app or locked phone: nothing is recorded.
- The pill never takes the cursor, and taps beside it reach the app.
- A phone without an action button never sees anything about a particular brand.

## Not in this

Recording with the screen off, translation, dragging the pill, several learned buttons, and disabling a phone maker's apps from inside Sooner Said.

## Evidence

What the original brief says, where this differs:

| The brief | Found |
| --- | --- |
| Long and double press are unclaimed by Nothing OS | Wrong. A long press starts Essential Voice with a keyboard open, and takes a screenshot for Essential Space without. A double press opens Essential Space ([Android Central](https://www.androidcentral.com/phones/nothing-phones/nothing-phone-4a-pro-tips-and-tricks)). A later update lets you choose which press starts Essential Voice ([Beebom](https://gadgets.beebom.com/news/nothing-phone-4a-pro-update-brings-lock-lens-and-essential-voice-controls)) |
| `onKeyEvent` keeps the press from the system | Wrong on this phone: Nothing acts before the accessibility filter (see Probe). [Essential Remap](https://github.com/AbdulKus/essential_remap) disables Nothing's packages first. [Another app](https://github.com/albertcyriac04-lgtm/essential-key-remapper), for the CMF Phone 2 Pro, says consuming the key is enough |
| Scan code 250 on Phone (3) | Essential Remap matches 250 with `KEYCODE_UNKNOWN`, and lists the (4a) Pro as tested |
| The microphone may not start from the background | Probably fine. The [documentation](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start) names no exemption for accessibility services, but Android binds them with `BIND_ALLOW_BACKGROUND_ACTIVITY_STARTS`, which `shouldAllowFgsWhileInUsePermissionLocked` accepts. The [checklist](phone-checklist.md) has takes in Chrome and Settings |
| Essential Voice inserts or copies | Not confirmed by any source found |
| Pill at the bottom center | Left edge, as you asked, and where Essential Voice shows its own ([photo](https://gadgets.beebom.com/stories/nothings-new-essential-voice-ai-feature-changed-how-i-send-text-messages)) |

Android source, main branch, read 2026-12-25. It may differ from Android 17 on the phone: `AccessibilityServiceConnection.java`, `ActiveServices.java`, `InputDispatcher.cpp`, `WindowState.java` (`onSurfaceShownChanged`), `ClipboardService.java` (writing needs no focus), `KeyEventDispatcher.java` (500 ms).

Android 17's [background audio rules](https://developer.android.com/about/versions/17/changes/bg-audio) cover audio focus. The app asks for it after its microphone service has started, and that order has to stay. Android 13 and later also show a notice of their own when something is copied, so "Copied" may appear twice. The probe shows whether it does.
