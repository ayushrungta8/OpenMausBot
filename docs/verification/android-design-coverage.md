# Android design coverage

Use matched, full-window portrait renders at the S24's regular display and
text settings for the visual pass. Keep existing accessibility and functional
behavior. Alternate widths, enlarged text, and RTL visual polish can follow
the S24 pass. Record device review separately. UI operations that write data
run against the disposable fixture.

## Shared controls

| Source | What it owns | Check across screens |
| --- | --- | --- |
| [CompanionTheme](../../android/app/src/main/kotlin/com/openmausbot/companion/ui/CompanionTheme.kt) and [MausPalette](../../android/app/src/main/kotlin/com/openmausbot/companion/ui/MausPalette.kt) | Geist typography, light and dark Material colors, and per-bot accents | Readable type at 200%, contrast, hierarchy, and mascot-colored conversation accents |
| [Chrome](../../android/app/src/main/kotlin/com/openmausbot/companion/ui/Chrome.kt) and [WorkspaceTabs](../../android/app/src/main/kotlin/com/openmausbot/companion/ui/WorkspaceTabs.kt) | Back and icon controls, sheet/capsule surfaces, 48 dp targets, Home/Tasks dock | Consistent actions, selected and disabled states, and clearance from insets and keyboard |
| [AgentProfileSheet](../../android/app/src/main/kotlin/com/openmausbot/companion/ui/AgentProfileSheet.kt) and [RoutineEditorSheet](../../android/app/src/main/kotlin/com/openmausbot/companion/ui/RoutineEditorSheet.kt) | Shared form sections, action and switch rows, picker and text-field patterns | Labels, validation and focus feedback, disclosure, stable action placement |
| [RootScreen](../../android/app/src/main/kotlin/com/openmausbot/companion/ui/RootScreen.kt), [ChatScreen](../../android/app/src/main/kotlin/com/openmausbot/companion/ui/ChatScreen.kt), and [TaskSheet](../../android/app/src/main/kotlin/com/openmausbot/companion/ui/TaskSheet.kt) | Navigation, empty/error feedback, modal and menu entry points | Match repeated row, corner, selection and destructive-action treatments where they serve the same purpose |

## Entry points and states

| Batch | Actual entry points | States and interactions to cover |
| --- | --- | --- |
| Tasks | Bottom Tasks tab or Settings → Workspace → Tasks & Routines. Routine row and its menu open edit, run now, pause/resume, and delete. Plus opens New routine. Run receipts expand and can open a thread. | Loaded, empty, receipts-only, loading, load failure and retry. Enabled/paused/scheduled routines. Editor input and errors, agent selection, unavailable cloud location, one-time/selected-days/interval schedules, date/time, custom interval, Advanced, save/cancel and delete confirmation. Receipt success, running, waiting, failure and thread links. |
| Home | Chats roster, bot tiles/list preference, History and View all, global search, Updates bell, Create menu, group/folder/thread disclosures. | Cards and list, populated and empty Home, attention, unread/working, connecting/offline, local and remote search, no results, active IME, back/cancel and restored query. Updates empty and populated. New bot/group/section and validation or failure. Keep the approved History stack and dock. |
| Chat | Roster, history, search result, receipt or notification. In direct chat, bot identity opens Bot Settings for Threads and Share transcript. The composer has attachments and Stop. Rooms retain their title action and menu. | First open, empty, long replies, streaming, queued/waiting/approval and failed send, drafts, keyboard and attachments. Audio/file/image/location, permissions, upload and preview failures. Thread picker, new/switch/pin/rename/snooze/archive/delete, Markdown/JSON export, confirmation and cancel. |
| Bot, Computer, and Call | Direct bot chat header → bot identity, Computer or Call. Bot Settings → model, appearance, overview, voice and other nested pickers. | Current and disabled choices, persistence and failure. Overview populated/loading/unavailable. Computer idle, waiting, live frame, cloud join confirmation/failure. Call unconfigured, microphone denied, connecting, active, mute/end and failure. |
| Settings | Roster gear; Settings Workspace links, Connections and troubleshooting, notifications, appearance/activity detail, location, Connected Apps, Voice. | Healthy/offline/auth failure, reconnect, switch/add/remove/unpair, location disabled/permission/active, confirmation. Connected Apps inventory loading/empty/unknown/connected/disconnected, connect and remove. Voice unavailable/ready/credential, play preview, save and failure. |
| Onboarding and sharing | Startup welcome, notification education, unpaired/revoked, Pairing → discovered computer or Other ways, QR/code/manual/link. Android share entry and Chat transcript export. | First launch and returning states, disabled/permission/timeout/error and recovery, QR denied/cancel, discovered/empty lists, link/code validation, share target/thread selection, type or size failure, cancel and export path. |

## Review queue

- **Tasks first.** Lead with routines or receipts, put definitions in optional
  help, and keep load failure distinct from empty. On the editor, the measured
  phone baseline wrapped Saturday by itself and hid Save/Cancel on scroll.
  Verify ordered weekdays, full accessible names, selection, disabled state,
  focus, and a persistent action path.
  Keep the interval menu attached to its value and separate the untouched
  range guidance from validation feedback.
- **Home and search.** The reviewed dock is approved at rest. Check temporarily
  hiding it during focused search with the IME visible, restoring it on back
  and cancel, preserving the query, and using one empty message that accurately
  describes the search scope. The compact nine-bot roster is a separate
  experiment and does not alter the shipped cards.
- **Chat and menu families.** Compare the Home Create and thread menus with
  Chat’s rounded overflow and attachment surfaces. Reuse the appropriate menu
  or sheet pattern. Verify direct chat shortcuts, exact-thread switching
  through Bot Settings, long messages plus attachments, and user-facing
  Overview descriptions and change summaries.
- **Settings and voice.** Continue through actual connector authorization,
  credential changes, Quick replies mutations, location permission,
  unpair confirmation, and TalkBack. Check the shared palette in the
  remaining visual batches.
- **Onboarding and share.** Continue through platform permission prompts,
  live camera and nearby discovery, share-trampoline entry from another
  app, and external chooser recipients.

## Verified batches

**Tasks.** The reviewer approved matched loopback captures at 393 dp and at
320 dp with 200% system text, including the editor window. The signed Tasks
preview `fa321f595600ae5554c22f79ba9ce80a25314743ab8e74ffbacb3c277eb1d49e`
was also checked by the reviewer on the S24. Physical coverage included the
receipts-only landing, expanding a receipt, and opening and scrolling New
routine with a readable 4+3 week and pinned Save and Cancel. No routine was
saved on the device. The reviewer also opened the one-time date picker,
interval presets, and Advanced. Save behavior across those options,
keyboard-focus traversal, and write confirmations remain separate items.

**Home search and menus.** The reviewer verified the signed preview
`6864ea5635bc4c5643a93a51efa46adea3e88853bafa8589f6ac3da094e233b1`
on the S24 with SwiftKey. The dock hid during search, the first Android Back
restored it while retaining the query, and the second returned to the roster.
The reviewer also opened and dismissed rounded Create without creating any
records. The loopback suite additionally checked Clear and Cancel, 200% query
fit, and a real touch opening the exact History thread above the dock.

**Chat title and attachment baseline.** Matched renders at 360 dp and 360 dp
with 200% system text cover the active thread title, a long reply, a PDF
attachment tile, the attachment menu, and the thread picker. The fixture
checks the complete visible sample title, intact one-line Done, and picker
navigation. The reviewer approved the isolated captures, then verified the
signed `51a6bb14f7e800f17448b33ad16f47e624757fb23a1c80c0c21d1a4a2f064ef5`
on the S24 through History, a long-titled chat, the thread picker, the
attachment menu, and back Home. The active marker and Done remained readable.
The installed hash matched and existing pairing was preserved. The reviewer
did not select a file, switch threads, or send a message. The PDF tile was
verified in the fixture.

**Live Chat.** The reviewer approved the isolated inline send error and draft
retention, readable approval choices, and separate file preview actions.
The signed first revision
`b6276f3d197736334dc90d398f03a1984dfcdc5f00f11b9d3fcbaa23dabdf358`
showed a queue resize hiding the active reply at 100% and 200% system text.
The revised signed preview
`de74b2a3e4d31f4167850c7607b20354dc7df74f0e0654b17bfdf68ada81c329`
keeps the full reply above the queue in both 360 dp loopback captures. The
viewport checks fail against the first revision and pass against the revised
preview. A swipe into earlier history verifies that clearing the queue
preserves position and Jump to latest returns to the full reply. The reviewer
approved both queue captures and the scrollback check.

The reviewer installed the revised preview on the S24, verified the
installed hash, and confirmed pairing persisted. The device smoke opened an
existing chat from History, opened and dismissed its attachment menu, and
returned Home. Live queues, approvals, and file actions were outside that
read-only device check. Uploads, external viewer launch, approval outcomes
beyond fixture Deny, and queue management actions still need coverage.

**Picker footer and interval controls.** Matched loopback captures cover the
thread picker on open, after a real swipe, and with its action menu open at
360 dp and 100%/200% system text. The scroll boundary separates the timestamp
from the pinned Done action. At the end of the list, the final timestamp is
fully visible. The action menu and selected-thread marker were verified in
the same fixture. At 393 dp/100% and 320 dp/200%, the routine editor shows
separate Repeat every and Starts rows, preserves the full clock time on one
line inside the wrapping start value, and marks the selected preset in the
shared rounded menu. The fixture switched the preset and canceled the draft.
The reviewer approved both sizes and verified the SHA and signature of
`7ac90338e31c5bf8feee989f61e7950a8fed76a07fc8fb3a8957399a4fb2ad90`.
The isolated suite passed 97 checks and the packaging run passed 88 checks.
The standalone picker build was never installed while the S24 was absent
from Mac USB and ADB. USB later returned, and the reviewer verified the
picker and interval editor in the cumulative Settings build below.
TalkBack and visual checks for nested thread confirmations and custom
intervals remain open.

**Settings, Connected Apps, Voice, and shared palette.** The isolated
comparison covers 393 dp/100% and 320 dp/200%. Healthy connection recovery
opens from Connection help, and recovery is visible for an unavailable
connection. Workspace links use a consistent disclosure. Connected Apps
shows one notice for unknown inventory, then refreshes to connected,
connecting, and available rows. Voice supports retry after a failed setup
lookup. Quick replies has a primary Add reply button and a separate Restore
defaults action. Mutations with live provider credentials were outside the
capture scope.

The Mac reference supplied the shared dark surface and card tones.
Light mode uses the neutral Daylight surfaces from the desktop styles.
Matched Home, Tasks, and Chat renders checked the palette, including the
unchanged sampled fill of a bot-colored outgoing bubble. The signed preview
`86dca2696521cf6fe61d2f1b0cc14637c4ecf2d3071286a830d83fee004a48e3`
passed 43 isolated and 53 packaging checks. The reviewer approved the
captures and palette, verified the installed SHA and pairing on the S24,
and checked Settings, Connected Apps, Voice, the cumulative thread picker,
and the interval editor read-only. No settings or routines were saved.

**Bot Overview, Computer, and Call.** Matched loopback captures cover 393 dp
at 100% and 320 dp at 200% system text. Overview removes HTML comments and
Markdown from the standing-instructions excerpt, uses readable change
labels, and has distinct loading, empty, and local retry states. The
fixture verifies a failed fetch can recover and opens Overview from the
real bot profile route.

Computer checks cover idle, first-frame waiting, unreadable and valid
synthetic frames, the last frame, offline, cloud confirmation, cancel, and
an in-fixture join denial. No cloud desktop was opened. Call checks cover
setup loading, unconfigured provider, configured provider without a
selected voice, setup failure and retry, and simulated microphone denial.
The real Chat route opens the appropriate Voice or bot settings screen.
Provider updates, Android permission grants, real microphone capture and
playback, an active spoken call, and successful live cloud joins remain
open. The reviewer verified the installed SHA and pairing on the S24,
opened Overview and confirmed readable changes without raw metadata, and
opened and returned from idle Computer without joining. Call's permission,
provider, and recovery states remain fixture-reviewed.
The signed preview `4cd596b675be60df3bc78e82e57f5f234cd5618cec0c59790faed330a66a7080` passed 37 isolated and 103 Android packaging
checks. The reviewer applied the null assertion in the shared
SessionP2Test source and verified all 605 core tests passed.

**Onboarding, pairing, and sharing.** Matched captures cover 393 dp at 100%
and 320 dp at 200% system text. Welcome keeps the centered primary action
visible while the body scrolls. Notification education explains the
connection requirement and the Stay connected setting. The scanner
respects Android Back, simulated camera denial provides a way out, and
scanned pairing displays the original HTTPS or trusted-network notice.
The fixture checks invalid addresses and the full 12-character code.
Separate pairing tests exercise redemption only against disposable servers.

The production-capable debug fixture checks an incoming ACTION_SEND, a scrollable modal with selection
and Cancel, a nonretryable size rejection, recovery from a mocked
connection failure, and a synthetic send to the selected thread. Export
checks Android's chooser intent and readable content URI for Markdown and
JSON. The reviewer approved the renders and verified the installed SHA of
Preview `5125b31c59fa72a2f60434e821bb8bedc29d960d48feaa14b1adddce1b98567b`.
The build passed 46 isolated and 84 packaging checks. The Preview manifest
intentionally removes ShareReceiveActivity, and the installed package
rejected the synthetic incoming share intent. Physical onboarding, pairing,
and outgoing sharing are unverified. Production's incoming share handoff
from another Android app remains open.

**S24 portrait follow-up.** The matched 384 dp × 832 dp fixture at regular
text size showed Home, Settings, and Chat in the same theme and with the same
synthetic conversations. The reviewer approved the tighter alignment of
Settings chrome, gutters, and grouped rows. Home title cards and list rows
keep mascot, name, and live status. History still displays thread titles.
The fixture recorded moving working mascots in both layouts, a still idle
mascot, and still rendering with reduced motion. Startup shows connection
status in the header. The empty roster appears after confirmed hydration.

The direct bot header exposes Computer and Call. Bot Settings contains
Threads and Share transcript. In the loopback fixture, opening another
thread preserves each draft, and the composer Stop request carries the exact
open thread ID. The reviewer approved the S24-format interval popup and
the untouched, invalid, and valid Custom states. No routine was saved.
The Android Markdown table review covered row dividers, cells, and horizontal
scrolling to the last column in an actual fixture transcript.

The reviewer approved the matched thread dialogs. Rename wraps
the full editable title. Snooze and Delete put the selected thread in the
body and keep the action heading short. The thread-navigation tests cover
Cancel, failed rename and retrying failed Delete against the loopback
server. The separate capture test also verifies that a failed Delete keeps
the target and file-retention notice visible. Visual capture lays out the
dialog window directly because native fixture idling did not settle on
that window. The physical Android modal width and keyboard remain open.

The combined signed Preview is
`80dd4fcd8dff1f31bdd9b4774dd45b7f806f13b7827abaad9d0dfcc4db51445a`.
The signing certificate matches the preceding Preview. Verification ran
serially with 609 core tests, 969 Android tests in the main sweep, and 18
thread-navigation tests plus four fixture cases in a separate run. The
packaged Preview has no incoming share activity. The merged Release
manifest declares ShareReceiveActivity and ACTION_SEND. The reviewer
verified the installed SHA on the S24 and observed the revised roster,
direct chat header, and Settings. In Ryan's actual chat, the Markdown table
showed distinct rows and a horizontal swipe reached the entire last column.

**Routine actions at S24 portrait size.** Matched 384 × 832 renders at
regular text size cover the routine menu, a held Run now request, and the
Delete confirmation and failure. The routine menu uses the shared rounded
surface. Pending writes disable routine actions and show progress on the
affected row or confirmation. The loopback fixture verified one Run now
request, both Pause and Resume payloads, cancellation without a Delete
request, and a successful retry after Delete failed. An accepted run receipt
and the removal of a deleted routine remain visible when the follow-up
refresh fails. Past receipts remain available. A separate test covered an
initial routine load failure and recovery.
The signed Preview `09b3b2d60ac84cc0d60e6e6d61df83749ae968d1eaebdf052e43cf021d57688c` uses
the same signing certificate as the installed S24 build. The full core
suite passed 609 tests, the focused Android suite passed 81, and three
isolated UI cases passed. The reviewer approved the normal-portrait renders
and verified the SHA, signing certificate, source fingerprints, and logs.
The candidate awaits physical S24 verification.

**Populated Home Updates and creation forms.** Matched loopback renders
cover 384 × 832 with regular text size. Updates places the exact thread
title above the bot name, flattens Markdown previews, and displays an
activity indicator for working threads. Queued items have their own text
and a thread disclosure. Structured questions link to the full in-chat
card. The fixture sent a simple answer with its original label and thread
ID, then opened and marked the selected sibling thread read without
switching the computer's active thread.

The Group and Section forms keep their actions visible while scrolling
the roster. The fixture tested a disappearing group member, cancel with
no write, a blank group name omitted from the request, section name length
and Chief conflict, and the trimmed name for an existing section. Both
forms kept their drafts and selected bots after a loopback failure and
accepted retry. Successful group creation opened the group. Successful
section assignment updated the roster and kept the form open for Done or
another section. Modal keyboard behavior and production write paths
remain device checks.
Signed Preview `f907b1782f50f15610be4241efd1c7da099e5653e4661bbd727da6a6d76cd662` matches
the installed Preview signing certificate. All 609 core and 121 focused
Android tests passed. The three loopback UI cases passed on the baseline
and revised sources at regular S24 size. The reviewer approved the captures
and verified the SHA, certificate, source fingerprints, and passing logs.
The S24 remains on `80dd4fcd`, and the approved packages are available.

**Routine editor Save and retry.** The 384 × 832 loopback fixture opened
Edit from the action menu of the second of two routines. A held request
locked submitted controls. A failed Save left the draft, selected agent,
and cadence visible. Retry sent the same PATCH to the exact routine ID,
preserving the pause flag, interval anchor, duration, and timeout. The
accepted edit replaced the old row when the follow-up load failed, and
the other routine was untouched. The New routine path checked disabled
Save on incomplete input and a single POST with the trimmed text, selected
agent, and selected days. The interval popup and previous Routine Actions
also passed their normal-size fixture checks.
Signed Preview `521f4a9e8778e00e71330f70e42b389630e2ed6a62f31bb56c18705d21eeda6d` matches
the installed signing certificate. All 609 core tests, 81 focused Android
tests, and five revised fixture checks passed. Both matched baseline editor
cases passed. The reviewer approved the S24-format retry and verified the
package, source hashes, and fixture reports. The device Save, native keyboard
and modal behavior, and live routine writes remain open.

**Bot Settings and routine retry copy.** Matched 384 × 832 loopback captures
start in a populated History conversation and enter Bot Settings through
the bot identity. The pinned title and Done leave room for the model choices.
The provider, model, reasoning, and avatar shape menus mark the selection.
Model Apply and profile Save show pending, rejected, and accepted states
in place. The fixture retried the same model payload on the opened sibling
thread, preserving the desktop's active thread and model. It retried an
avatar shape change with only that field in the bot profile patch. The
routine editor's generic 503 now says “Couldn’t save the routine. Try again.”
Specific validation and connection advice still pass through.
Preview `a9d5482fe6b42dc625b4cbc3f1f2acfe21c9ba82648ba143fa199de3ce3b84d6`
uses the installed Preview certificate. All 609 core tests, 137 focused
Android tests, and three revised fixture checks passed. The Android suite
checked the direct header, thread switching, and both choices in the export
format chooser. Preview omits incoming Android sharing and Release declares
it. The independent reviewer approved the 384 × 832 Bot Settings and
routine retry renders and verified the Preview SHA, v2 certificate against
the installed build, source fingerprints, and Android and fixture totals.
Physical verification of this package is pending.

**Home → Create → New bot.** The 384 × 832 regular-text baseline looked
idle during a held create request and offered only OK after a generic
server error. The revision shows progress below Search and a dismissible
inline error with Retry. The New bot menu row cannot start another request
while the first is held. Group and Section remain available. The fixture
tapped the disabled row, rejected one POST, then retried deliberately.
Both the exact destination and the conversation loaded came from the bot
returned by the retry, even with another Scout in the roster. A second
case left for Tasks and returned during a held request. The duplicate
guard persisted, and success while on Tasks added the bot without taking
over that screen. Group, Section, Updates, connecting and confirmed-empty
Home passed the cumulative S24-format fixture checks.
Signed Preview `fb4de30398e243c1bfcc940de426152fed5c798ae365363c21f8b9a22dd1c418`
matches the S24's installed Preview certificate. Verification passed 609
core tests, 57 focused Android tests, seven revised fixtures, and the
matched baseline create case. Independent review approved the normal-size
progress and retry captures and verified the APK, signing certificate,
source fingerprints, and byte-identical resting Home, Create menu, and
opened chat. The initial full Android run was stopped after swap filled.
A serial rerun on the same sources passed all 988 Android tests with
bounded heaps and a fresh test worker every ten classes.
Physical S24 verification of this candidate remains open.

**Existing group chat.** The 384 × 832 regular-text fixture opened the
populated Mobile launch review group from Home. The baseline clipped the
group name to one line and rendered Brief's blue sender label at 3.95:1
against the dark bubble. The revision fits the sample name on two lines and
raises the measured sender contrast to 4.54:1, preserving the mascot hue.
The chat header and its active thread label stay in place. Tapping the title
opens the group thread picker, which marks the current thread. The fixture
switched to the exact sibling thread, verified the New thread and Share
transcript menu entries, and checked that Markdown and JSON exports targeted
the selected thread. Returning to Home and reopening the group kept that
thread selected. The export callback was stubbed, so Android's external
share sheet and delivery remain device checks.
Signed Preview `d63c6b0478970accec89aa6d8226c0d08126a9ffb6ed99bd29715cb3786111a6`
matches the installed Preview's v2 certificate. The 30 focused checks
included the populated group fixture, both theme palettes, and the
direct-bot header and export route. The independent reviewer approved all
six captures at regular S24 size, verified the APK and source hashes, v2
signature, and focused XML, and confirmed all three compared header regions
match pixel for pixel. The reviewer measured Brief at 3.948:1 before and
4.543:1 after, with Scout at 4.602:1 in both. All 989 Android tests passed
in the independent serial full run on the same source fingerprints.

**Cumulative Preview on the S24.** Installed `d63c6b0` in place after
Ayush returned, verified the full installed APK SHA, and confirmed the
existing pairing reached Connected. The phone reported 1080 × 2340,
450 dpi, and its existing 0.8 font scale. Physical checks covered Home
and History, Search with SwiftKey, the Create menu and New group form,
Tasks and its routine editor and anchored interval menu, Chat, horizontal
scrolling to the far column of an existing Markdown table, Bot Settings,
the thread picker and Rename dialog with SwiftKey, Settings, Connected
Apps, Voice, idle Computer, and the unconfigured Call state. Markdown
export opened the Android share chooser with an attached file. The
chooser, rename, and routine draft were dismissed and the app was left
on connected Home. This pass used existing connections and conversations
and did not submit any edits or choose an external share recipient.
The live Home did not show a group. The populated group interaction and
create, retry, and save mutations remain verified by the isolated fixtures.

**Floating chat controls.** Preview `de63c55a` was installed in place on
the S24. Direct chat uses matching 48 dp Back, bot identity, and Computer
controls. Call moved beside dictation. The header divider is gone and
scrolled content fades into the canvas at the top edge. The window draws
the app canvas behind the system bars and keeps the existing safe insets.
Device captures confirmed the even header, Call and Computer routes,
SwiftKey clearance, and removal of the gray gesture strip. All 42 focused
Android tests passed on this revision.

**Frosted chat edges.** Preview `0eea7a3c` was installed and hash-verified
on the S24. The transcript scrolls under the header and input, with a
localized blur and translucent gradient at each edge. The input surface
is translucent. Measured padding keeps the latest message and jump action
clear of the composer. Physical captures confirmed visible content behind
both edges while scrolling, a clear latest reply after Jump to latest,
and composer clearance with SwiftKey. All 33 focused checks passed.

**History stack.** Preview `f46fc3c9` was installed and hash-verified
on the S24. The three collapsed cards overlap with stepped widths and
distinct surface shades, so adjacent cards from the same bot read as
separate layers. The exposed title area stays clear of the overlap.
Physical checks confirmed that the middle card opens its thread and
View all expands into separate cards. All 33 focused checks passed.

**Archived threads in History.** An isolated roster test reproduced an
archived card lingering when the thread was still active on the computer.
Home now excludes archived threads from the stack and View all. The test
verified removal after the archive update, preservation of the sibling
card, and restoration after unarchive. All 35 focused checks passed.
Signed Preview `9b73994f` is staged while the S24 is disconnected.

**MausBot 2.0.0 parity pass.** Preview exposes the existing Android share
receiver under the Preview app label, including single and multiple items.
Settings adds persistent Haptics, Color my messages, and Compact,
Standard, and Comfortable list spacing. Defaults preserve the current
presentation. Chat reads version-one widget cards, lists, and tables
through the regular thread loader. Simple Confirm and Cancel responses
send the original widget revision to the selected bot thread. A loopback
case verified that a failed Confirm can retry with an identical request ID.
The 60 focused tests passed. S24 verification remains open.

**Morning Preview.** Adds widget fields, list choices, date, time, and
day pickers, scoped form submissions, and bar, line, and area charts
with a view of the underlying values. The Android Needs you home-screen
widget also uses the existing Updates count. Fifty-eight focused
checks passed, including form values and identical exact-thread retry,
and opening chart data. The signed APK declares the widget and the
existing background notification service. Device placement, picker
interaction, and background delivery remain phone checks.

Embedded bot pages, MCP apps, app language selection, and wider share
types remain parity work. Android background alerts use Stay connected.
Firebase push requires a Preview app registration and a server-side
sender that targets the new app registration.

## Remaining coverage

- S24 platform permission prompts, TalkBack, a real QR scan
  and nearby discovery, revocation recovery, the production share handoff
  from another app, and an external outgoing chooser recipient. Live notification
  delivery with Stay connected enabled and disabled remains open.
- Physical checks of Snooze and Delete dialogs, routine actions and writes,
  populated Home Updates, bot creation and its retry, group and section
  submissions, and populated group chat. Alternate-width and RTL polish
  and the compact roster experiment remain open.
- Live provider authorization and credential changes, location and unpair
  mutations, avatar file selection and generation, live model and profile
  writes, real call audio and cloud joins, real share uploads and
  destination variants, plus the other editor and delivery failure states
  in the entry-point table above.

The installed Home and dock have separate prior review evidence. Baseline
screen visits and inventory entries do not constitute whole-app visual signoff.
