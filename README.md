<!-- ourostack:brand:start -->
<p align="center">
  <a href="https://github.com/ourostack"><img src="https://raw.githubusercontent.com/ourostack/.github/main/brand/headers/ouro-ui-android.webp" alt="Ouro resting his chin on a greenhouse seed tray where phones grow like seedlings, while a small robot lifts one out to check it" width="100%"></a>
</p>
<!-- ourostack:brand:end -->

# Ouro UI for Android

Ouro HX and Ouro AX for Android, part of [Ouro UI](https://ui.ouroboros.bot/).

Ouro UI's native kit for Android: core's components in Jetpack Compose for people, and AppFunctions for agents, both from [ouro-ui-core](https://github.com/ourostack/ouro-ui-core)'s one `defineAction` declaration. The X-ray checks that what agents can call and what people can press agree.

The plan is core's [native-kits decision](https://github.com/ourostack/ouro-ui-core/blob/main/docs/decisions/2026-11-14-native-kits.md) and its [Android record](https://github.com/ourostack/ouro-ui-core/blob/main/docs/decisions/2026-11-14-android-kit.md). There is one Compose kit, component specs are vendored from core by hash, and only the rendering is written here.

## Draw your app's own screens (preview)

`OuroScreen` draws a whole screen from the tree your app's code sends, with the parts an agent's card has except its form fields, a button (`Screen.Button`), a text field (`Screen.TextField`), and parts of your own. The rules are core's [screen components](https://github.com/ourostack/ouro-ui-core/blob/main/docs/decisions/2026-12-29-screen-components.md). It is a preview: names and events can change in any release until an app has shipped with it on iPhone, Android and the web. An app that runs on `OuroApp`, below, doesn't call it: `OuroAppScreen` does.

Declare your own parts, draw each one, and answer what the person does:

```kotlin
val catalog = OuroScreenRules.screenCatalog(
    mapOf(
        "App.Recipe" to mapOf(
            "description" to "A recipe, with a button that adds what it needs to the list.",
            "namedBy" to "title",
            "props" to mapOf("title" to mapOf("description" to "The recipe's name.", "required" to true, "type" to mapOf("kind" to "string"))),
            "events" to mapOf("add" to mapOf("description" to "A person added the ingredients.")),
        ),
    ),
)

OuroScreen(
    catalog,
    tree,
    parts = mapOf("App.Recipe" to {
        OuroCard(title = props["title"] as String) { OuroButton("Add ingredients", onPress = { send("add") }) }
    }),
    onEvent = { event -> tree = answer(event.id, event.name, event.value) },
)
```

- **Events come one at a time.** The next one is checked after `onEvent` returns, against the newest tree and the one the person saw. A second tap on a button you have just disabled does nothing, and with `"exact" to true` a tap on "Delete 3 photos" never deletes five.
- **A tree with problems isn't drawn.** The last good one stays, and `onProblems` says what is wrong. Its buttons still work.
- **Pass an `OuroScreenState` to move the focus** to a button or a part of yours (`state.focus("save")`; a part of yours says what takes it with `Modifier.focusRequester(focus)`) or to tell a part that something it sent wasn't taken (`state.refuse("title")`), which raises the part's `refused` so a field can put the person's words back.
- **An agent's card can't use these parts.** A catalog for agents that names one is refused.

`Screen.Item` is a row in a list. Its `media` and `actions` name the children that go before and after the words, and every other child goes under them, in order. With `pressable` a press anywhere but on a control inside it sends the row's own `press`, and each control sends its own. An emoji `Text` with `mediaSize` `icon` fills the tile, and a `Screen.Picture` can be the `media` too. The native control is `OuroItem`, whose `content` is what goes under the words. `fill` gives the row a colour of your app's own, such as `#4eac63`, the same in light and dark: everything on the row is then drawn in that colour and in black or white, whatever its `tone`. A part of your app's own gets those two as its theme's colours.

`Screen.TextField` shows what a person types at once, and sends `change` with the whole `text` and the number of the `edit` when they pause, when they leave, and before any other event. Keep both, and give them back in the field's `text` and `edit` (a string there):

```kotlin
"Screen.TextField" to mapOf("label" to "To", "text" to draft.text, "edit" to "${draft.edit}")
```

Your text shows only when its `edit` is the person's latest, so a tree that comes late never takes a letter away. To empty the field after `submit`, which Return sends, give `"text" to ""` with the same `edit`. Before you tell your app of something that isn't on the screen, such as the system's back or a link, call `sendTyped()` on the `OuroScreenState` you passed. `OuroAppScreen` does that for you. The native control is `OuroTextField`.

`Screen.Page` with `"fadesIn" to true` fades in over the page before when it becomes the root in place of one with another `id`, such as an app's first page after its first run. From the first moment only the new page can be used, and the focus goes to its title once, or with `hideTitle` to its level 1 `Heading`, or to the page itself when it has none. A page that comes back before it has gone keeps what was typed in it. With reduced motion the new page is simply there. The time and curve are the same in every app, and an app's first page never fades.

`Screen.ReactionRing` lets a person react in two presses: open its button, then choose a `Screen.Reaction`.
Give the ring a spoken `label` and its reactions a `label`, `emoji`, and optionally `mine` or `disabled`.
Its optional `centre` names a display-only child; the other children are reactions, clockwise from the top.
The ring reads `open` only when it first appears. Opening, closing, Escape and outside presses are local;
only choosing a reaction sends `press`, with that reaction's id. Focus starts on the person's own enabled
reaction (otherwise the first), stays inside, and returns to the button. A ring that cannot fit becomes a
scrolling panel. `contentOnly` lets an app's own part require one kind of content too.

The native controls are `OuroReactionRing` (with `OuroRingReaction` choices) and `OuroReaction`.
A reaction can show a picture from your app's own files instead of its emoji: give it `picture`, a path, and `paper` if it needs a colour behind it, as in `Screen.Picture`.

`Screen.Picture` shows a small picture from your app's own files, such as a drawing somebody sent. Save it with a `file-write` job and give its path as `file`, with a spoken `label` and an `emoji`:

```kotlin
"Screen.Picture" to mapOf("label" to "A drawing from Sam", "file" to "pictures/7f3a.png", "emoji" to "👀", "paper" to "#f4e6d0")
```

The emoji shows until the file is there, and the picture then takes its place with nothing moving. The emoji stays if the picture is damaged, over 1024 pixels on a side, or anything but a PNG, a JPEG or a WebP. Use a new path for a new picture: a path keeps its first one until a `file-delete` job. `paper` is a colour behind the picture, the same in light and dark. In a row's `media` the picture is as big as the `mediaSize` says. With `icon`, and anywhere else, it is as big as an emoji in the text, and a screen reader doesn't read one in an icon tile.

The native control is `OuroPicture`. It looks in the `OuroPictures` you provide as `LocalOuroPictures`, which you tell of each file you save or delete (`saved`, `deleted`). `OuroAppScreen` does that for you. Without one, every picture shows its emoji.

`Screen.Page` is a whole screen, so it is the root of its tree, or a tab's page: a bar with its `title`, and its children under it, which scroll. `fill` gives the bar a colour of your app's own, such as `#6b3f1d`, and what is on it is drawn black or white. `layout: "edge"` lets rows run from side to side. A `refreshable` page sends `refresh` when a person pulls it down, presses Ctrl-R or F5, or uses the action a screen reader finds on the title (named by `refreshLabel`). Its spinner turns until your app has answered, and for as long as you set `refreshing`. New rows above the one someone is reading don't move it.

`footer` keeps a page's main button at the bottom: list the ids of the children that go there, such as `footer: ["order"]`, and leave them among the page's children. Each is a `Screen.Button` or a `Text`. Everything else scrolls above them. The footer sits on the keyboard while someone types. Where it would take too much of a short window, such as a phone on its side with large text, it scrolls after the rest instead. `hideTitle` takes the bar away from a page that opens with its own level 1 `Heading`; a screen reader still says the page's `title`. A page with `hideTitle` can't have `fill` or be `refreshable`, because both need the bar.

`Screen.Centered` puts part of a page in the middle, such as the picture, the title and the words that open a welcome page. Give it those as children, and put what follows, such as cards, after it in the page. Only its own children are in the middle, with every line of a `Heading` or a `Text`: a card in it still fills the width, and the words in that card start where they always do. `gap` is the space between its children, as in a `Stack`; put one group in another for a different gap between some of them. The native control is `OuroCentered`. It moves whole blocks, so give your own words that can wrap `textAlign = TextAlign.Center`.

The native control is `OuroPage`. Its footer is the `footer` slot. It fills the window and keeps clear of the system bars by itself, so call `enableEdgeToEdge()` and put no padding or scrolling around it. When the keyboard comes up, the page gets shorter; for that it sets its window to `adjustResize`, unless your app chose another `windowSoftInputMode`. Rows keep their place only on a page drawn from a tree, because that needs their ids. If you draw with `OuroScreenDrawing`, call `OuroScreenState.answer` or `refuse` for each event, or the spinner never stops.

`Screen.ConfirmDialog` asks a question over the screen before something happens, such as deleting a recipe. Put it anywhere in the tree: it takes no space there. It opens when a tree first holds it, and stays until a tree leaves it out. Cancel, Escape and the system's back send `close`; the button named by `confirmLabel` sends `confirm`. While what it started is running, set `busy`: that button turns, and can't be pressed again, but Cancel still works. If the action failed, say so in `description`, which a screen reader reads out when it changes. With two questions in a tree, the last one is on top. A question waits, closed, while a part of yours that `covers` the screen comes after it. The native control is `OuroConfirmDialog`.

`Screen.TabView` is the root for an app's main pages. Give it a spoken `label`, `current` naming a tab's id, and two to five `Screen.Tab` children. Each tab has a short `label`, an `icon` from core's [symbol names](https://github.com/ourostack/ouro-ui-core/blob/v1.18.32/standard/hx/icons.md), and one `Screen.Page`; only the current tab needs to include its page. Android uses its own bottom navigation in a narrow window and a navigation rail from 768 dp, and hides them while the keyboard is up.

Choosing a tab shows it immediately and sends `select` with `{ "tab": "its-id" }`, even when the person goes back before your app answers. Each page keeps its reading position. A tab whose page is left out uses its last page and checks what the person does against the tree that held it; without one it shows an empty page, then a spinner after one second (`loadingLabel` names it). Older replies do not move the latest choice; once that choice is answered or refused, the tree's `current` wins. Pressing the visible tab goes to the top without sending an event. Android Back selects the first tab, then leaves Back to the app or system. With `OuroScreenDrawing`, answer or refuse each `select` in delivery order, after the reply's tree is on screen. These are the original tab contracts from core v1.18.32; `Screen.TwoPages` is tracked in [#305](https://github.com/ourostack/ouro-ui-android/issues/305).

Parts of your own stay composed on retained pages. `OuroScreenPart.inUse` says whether the page is visible: guard a separate Android `Dialog` or `Popup` of your own with it. The kit's modal controls and menus already do that.

## Run your app's shared code (preview)

`OuroApp` runs one app's shared code on Android. That code, its *brain*, takes a message and answers with a screen and the jobs it wants done; it knows nothing about Android. `OuroApp` draws the screen, does the jobs (requests, files, settings, keys), and brings links, pushes and back presses, so an app on several platforms writes its rules once. The rules are core's [app host](https://github.com/ourostack/ouro-ui-core/blob/main/standard/hx/app-host.md). It is a preview: names and messages can change in any release until an app has shipped with it on iPhone, Android and the web.

Add it, make the app once in your `Application`, and show it. This one counts walks, and saves the count:

```kotlin
// build.gradle.kts. This one line is enough: it brings ouro-hx with it.
dependencies { implementation("bot.ouro.ui:ouro-app:0.38.1") }
```

```kotlin
import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import bot.ouro.ui.app.OuroApp
import bot.ouro.ui.app.OuroAppPart
import bot.ouro.ui.app.OuroAppScreen
import bot.ouro.ui.app.OuroBrain
import bot.ouro.ui.app.OuroPacket
import bot.ouro.ui.hx.OuroPageHeader
import bot.ouro.ui.hx.OuroTheme
import bot.ouro.ui.hx.composed.ComposedJson
import bot.ouro.ui.hx.tokens.OuroThemeName

class WalksApp : Application() {
    val walks by lazy { OuroApp(this, parts = walksParts) { WalksBrain() } }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { OuroTheme(OuroThemeName.Pearl, dark = isSystemInDarkTheme()) { OuroAppScreen((application as WalksApp).walks) } }
    }
}

// A part of the app's own: what the brain may put in it, and how Android draws it.
val walksParts = mapOf(
    "App.Page" to OuroAppPart(
        mapOf(
            "description" to "The page.",
            "props" to mapOf(
                "title" to mapOf("description" to "What it is called.", "required" to true, "type" to mapOf("kind" to "string")),
                "children" to mapOf("description" to "What is on it.", "type" to mapOf("kind" to "children")),
            ),
        ),
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).safeDrawingPadding().padding(16.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            OuroPageHeader(props["title"] as String)
            children()
        }
    },
)

// The rules. Nothing below knows about Android.
class WalksBrain : OuroBrain {
    private var walks: Long? = null
    private var words = ""

    override suspend fun reply(message: OuroPacket): OuroPacket {
        val m = ComposedJson.parse(message.json) as Map<*, *>
        val jobs = mutableListOf<Any?>()
        when (m["type"]) {
            "start" -> jobs += job("read", "setting-read", mapOf("key" to "walks"))
            "answer" -> if (m["id"] == "read") {
                val result = m["result"] as Map<*, *>
                if (result["ok"] == true) walks = result["value"] as Long
                // Only "missing" means nothing was saved. After any other error, starting from none would save over it.
                else if (result["error"] == "missing") walks = 0
                else words = "Your walks can't be opened right now."
            }
            "event" -> if (m["id"] == "add") walks?.let {
                walks = it + 1
                // Each job needs an id of its own.
                jobs += job("save-${it + 1}", "setting-write", mapOf("key" to "walks", "value" to it + 1))
            }
        }
        walks?.let { words = "Walks so far: $it" }
        val tree = node(
            "page", "App.Page", mapOf("title" to "Walks"),
            node("count", "Text", mapOf("text" to words)),
            node("add", "Screen.Button", mapOf("label" to "Add a walk", "disabled" to (walks == null))),
        )
        // Until the walks are read there is nothing to show, so Android keeps its launch screen up.
        return OuroPacket(ComposedJson.stringify(mapOf("v" to 3L, "jobs" to jobs) + if (words.isEmpty()) emptyMap() else mapOf("tree" to tree)))
    }

    private fun job(id: String, kind: String, input: Any?) = mapOf("id" to id, "kind" to kind, "input" to input)

    private fun node(id: String, component: String, props: Map<String, Any?>, vararg children: Any?) =
        mapOf("id" to id, "component" to component, "props" to props, "children" to children.toList())
}
```

[`samples/list`](samples/list/src/main/kotlin/bot/ouro/list) is a whole app: it adds what a person types, asks before it deletes, tries a failed save again, and opens as it was left. Its rules are one file with no Android in it. A brain in another language, such as JavaScript in an engine you bundle, is an `OuroBrain` that passes the message on, its JSON and its bytes. One that throws, or takes longer than ten seconds, is stopped, and the person is told.

**Your own parts.** A prop's `kind` is `string`, `strings`, `boolean`, `enum`, `level`, `terms` or `children`; a list of things is a part for each, as `children`. A part tells the brain what a person did with `send("choose")`, or `send("choose", mapOf("name" to name))` when the event declares that value: `"events" to mapOf("choose" to mapOf("description" to "They chose one.", "value" to mapOf("name" to mapOf("description" to "Which.", "type" to "string"))))`. For a text field, copy `App.Add` from the list, which loses no letter to a slow reply. A new `tree` draws only the parts whose props or children changed, so a part that reads anything else that changes, such as a clock, reads it from Compose state.

**What the brain hears.** Every message has `v` (3), `type` and `now` (milliseconds):

| `type` | When, and what comes with it |
|---|---|
| `start` | First. `link` if one opened the app, `device` (`timeZone`, `firstDayOfWeek` from 1 for Monday to 7 for Sunday, `language`, `network` as `online` or `offline`, `textSize`, `reducedMotion`, `foldedShut`), `seed` (32 random bytes, for making ids), and `capabilities`: the job kinds this host does |
| `event` | The person used a part: `id`, `event`, and `value` if the part sent one |
| `answer` | A job ended: its `id`, and `result`, which is `{ok: true, value}` or `{ok: false, error}`, with `error` one of the words below |
| `device` | Something changed. `change` says what, and `value` to what: `link`, `push`, `back`, or one of the names in `device` |
| `errand` | Something kept while no brain could take it: `id`, and `value`, which is `{link}` or `{push}` when it was one. List the id in `errandsDone` in the same reply as the job that saves it: the host waits for that save, and keeps the errand if it fails. One you don't list goes to the next brain, and one can come twice, with the same id |
| `wake` | The time the brain asked for with `wakeAt` |
| `life` | `state` is `foreground`, `background`, or `closing` |

**What it answers.** `v` (3), and any of these: `tree`, the new screen; `jobs`, each `{id, kind, input}`; `cancel`, ids of jobs; `wakeAt`, a time to be woken; `errandsDone`; `focus`, the id of a part; `say`, words for a screen reader; `canBack`, whether back does something on this screen.

- **Give each job an id this brain hasn't used since its `start`.** One with a used id is left out, so a second `save` wouldn't be saved.
- **Local days and weeks come from `timeZone`:** `{name, from, until, offsetSeconds, transitions}`. `offsetSeconds` holds at `from`, and each of `transitions` is `{at, offsetSeconds}`, a clock change before `until`. It covers at least five years back and one ahead.
- **Put `wakeAt` in every reply while you still want it.** A reply without it cancels the last one.
- **Jobs on the same file, setting or key run in the order you asked.** Others run side by side.
- **A job may have `finish: true`,** to carry on when your app calls `close()`. A save always does.

**Bytes go beside the JSON.** Where a message or a reply holds bytes, the JSON has a number: their place in the packet's `bytes`, counted from 0. To save a photo, give the job `"bytes" to 0` and answer `OuroPacket(json, listOf(photo))`. When a `file-read` comes back, its value is a place too: `message.bytes[(result["value"] as Long).toInt()]`. Only the fields marked as bytes here work this way: `seed`, and those in the table below. Give each its own array, and don't change one you have handed over.

| Job | `input` | Its value |
|---|---|---|
| `request` | `url`, `method`, `headers` (names to text) and `retryable`; `body` (bytes) if there is one. With `retryable: true`, an `idempotencyKey` too | `{status, headers, body}`, with header names in lower case and `body` (bytes). Any status is `ok` |
| `file-read`, `file-write`, `file-delete` | `path`, and `bytes` to write | The bytes, for a read |
| `file-list` | `folder` | The names of the files straight inside it. Each is a path once the folder and `/` are put before it; `""` lists the paths with no `/` |
| `setting-read`, `setting-write`, `setting-delete` | `key`, and `value` to write: anything JSON can hold | The value, for a read |
| `key-read`, `key-write`, `key-delete` | `key`, and `bytes` to write | The bytes, for a read. Sealed by the Android Keystore |
| `random` | `count` | That many bytes |
| `action` | `name`, `input` | What your `actions` gives back |
| `share` | `text`, `url` (`https`) or both, and `subject` if you have one | `unknown`, once Android's share sheet has closed |
| `compose` | `text`, and `to` and `subject` if you have them | `unknown`, once the person is back from the email app, where `to` is an email address, or the texting app |
| `App.…` | Yours | What your job gives back |

A job fails with `missing`, `damaged`, `locked`, `offline`, `refused`, `timed-out`, `cancelled` or `unsupported`. Only `missing` means there is nothing there, so never save over what gave any other.

`share` and `compose` only fill in a page; the person sends. Android doesn't say whether they did, so the value is never `sent` or `closed`. One runs at a time, and only while the app's own screen is in front: otherwise it is `refused`. `compose` is `unsupported` on a phone with no app for it. Cancelling one ends the job but leaves the page up.

`file-list` gives every name or fails. It is `unsupported` while the store holds a file saved by a version of `ouro-app` from before it, until that file is read or saved once more.

**What an app adds:**

- **A link that opens the app** needs its `intent-filter`, and `android:launchMode="singleTask"` for an open window to take it. `OuroAppScreen` gives it to the brain. An `https` link opens the browser instead until your site [says the app is yours](https://developer.android.com/training/app-links). For another intent, such as something shared to the app or a tapped notification's data, pass `errand = { intent -> … }`.
- **Requests** need `<uses-permission android:name="android.permission.INTERNET" />` in your manifest. Without it each one fails with `refused`.
- **A push, a widget's button or a sync that is due:** `app.push(value)`, with the app open or not. The brain hears it as `device` with `change: "push"`. In the back it ends once every job that began is done, those of later replies too, so a `CoroutineWorker` for an hourly sync is `walks.push("sync"); Result.success()`. Android gives a widget's or a notification's button only seconds, so have it start a worker that pushes. Android can run a worker twice, so put its `id` in the push when doing it twice would matter. From a process of your app that can't run a brain, use `OuroApp.leaveErrand(context, value)`.
- **A job of your own** is a suspending function that takes the job's `input`, as `ComposedJson.parse` gives it, and gives back what JSON can hold. It runs off the main thread and has 30 seconds. Throw `OuroJobFailed(OuroJobFailure.Missing)`, or another of its reasons, to say why it can't be done; anything else thrown is `refused` and goes to `onProblem`.
- **One of Android's own screens,** such as the photo picker, is a job of your own that asks: `jobs = mapOf("App.pick-photo" to { copyOf(ask(ActivityResultContracts.PickVisualMedia(), PickVisualMediaRequest()) ?: throw OuroJobFailed(OuroJobFailure.Cancelled)) })`. `copyOf` is yours: it copies the photo into the app, because Android's leave to read it ends with the process, and gives back what the brain should know, such as the copy's name. The answer survives a turned phone, but not Android ending the app while the person chooses.
- **Accounts:** give each its own `store`, and `close()` the one a person signs out of after taking its screen away.
- **Faults:** `onProblem` is told each one. A debug build shows the newest on screen.
- **Crash reports:** `crashReports = OuroCrashReports("https://example.com/v1/crashes", offSetting = "reportsOff")` tells your own server where the code stopped. [Below](#crash-reports) is what it sends.

<a id="crash-reports"></a>**Crash reports** cover an error nothing caught, a crash in native code such as Swift or C++, a freeze Android ended the app for, and shared code or a job that stopped while the app went on. Each waits on the phone and is sent the next time the app opens. One your server can't take now (no network, `408`, `429` or `5xx`) is sent at a later opening, and the newest 50 wait. An app that dies within a moment of every start may never send.

- **The off switch is a setting your shared code saves.** While `offSetting` is saved as `true`, nothing is kept or sent, and what was waiting is deleted. The host reads it itself, from the store of the first `OuroApp` your app makes, so a crash before your shared code starts is reported too. For that one, make the `OuroApp` in your `Application`'s `onCreate`.
- **Each is a `POST` of JSON:** `kind` (`crash` or `hang`), `diagnosticId` (the same when one is sent twice), `platform` (`android`), `environment` (`debug` or `production`), `appVersion`, `buildNumber`, `osVersion`, `deviceModel`, `timestampEnd`, `exceptionType` (`java.lang.IllegalStateException`, or a signal such as `SIGSEGV`), `signal`, and up to 64 `frames`, newest first. A frame has what is known of `function`, `file`, `line`, `offset` and `buildId`. All of it is under 16,384 characters.
- **An error's message is never in it,** because it can quote what somebody typed. Nor is anything else your app logged, or an id of the person or the phone. Say in your privacy page that the app sends reports.
- **Keep what makes them readable:** R8's `mapping.txt` for each release, and each native library before its symbols are stripped. `buildId` says which library.
- **Before Android 12** a native crash comes with its signal and no frames, and before Android 11 native crashes and freezes aren't known.

**What it does by itself:** it keeps the last good screen when a new one has problems, checks each press against the newest screen, saves whole files or none, lets only one process write a store and tells the person when another has it, and, once it is open, writes each link and push down as it comes, so the next brain gets any that this one didn't answer, after a crash too.

**What to know before you use it:**

- **Back leaves the app unless the brain says it does something here.** Send `canBack: true` with a screen that back moves within, such as a page opened from a list, and `canBack: false` with one it leaves. It starts as `false` and keeps its last value until a reply changes it. While it is `false` Android takes back at once, shows its back preview as the person drags, and doesn't ask the brain. A dialog or sheet with a window of its own, such as `OuroConfirmDialog`, takes back itself and calls its `onClose`.
- **A stopped brain starts again in a new process,** once the person has left the app. An app with a service running keeps the stopped page until that ends.
- **A link or a push can come twice.** One that the brain hadn't answered, or whose save failed, comes to the next brain as an `errand`. One that two brains stopped with waits for an update of the app.
- **Keys don't move to a new phone.** Files and settings are in Android's backup unless your app turns it off; keys never are.

## Agent cards

An agent can put a card on a person's screen: a recipe, a shopping list, a form with buttons. Android draws two formats with one surface, `OuroComposedSurface`, and both are limited to your catalog: every button is one of your declared actions, with its label, consent class and confirm sheet taken from the catalog, never from the agent.

| Format | Where it is in an MCP tool result | Draw it |
|---|---|---|
| Ouro's composed tree, the source of truth | `structuredContent.ouro` (core's `mcpAppTreeResult`), or `structuredContent.ouro.update` for a change to the card shown (`mcpAppTreeUpdateResult`) | `card.receive(toolResult)` |
| [A2UI](https://a2ui.org/) v1.0 messages (`createSurface`, `updateComponents`, `updateDataModel`, `deleteSurface`) | `structuredContent.a2ui.messages` (core's A2UI `mcpAppToolResult`) | `card.receive(toolResult)`, or `card.receiveA2UI(messages)` for the problems in A2UI's format |

One catalog serves both: generate it from your actions with core's `ouro-a2ui-catalog.mts catalog` (below). A2UI is an adapter onto Ouro's tree, as on web and Apple ([core's decision](https://github.com/ourostack/ouro-ui-core/blob/main/docs/decisions/2026-11-14-composed-ui-own-tree.md)): `OuroA2UI` (`bot.ouro.ui.hx.composed`) is core's `a2ui.mts` in Kotlin. It validates the messages, resolves them into the composed tree and its data model, and the tree must then pass the same checks as one the agent sends itself.

```kotlin
val card = rememberOuroComposedState(catalog)
LaunchedEffect(toolResult) { card.receive(toolResult) }   // structuredContent.ouro or structuredContent.a2ui
OuroComposedSurface(
    card,
    onPress = { press -> runAction(press.action, press.input) },
    onHandoff = { action, how -> openScreenFor(action) },
    // A card that came as A2UI sends each press as A2UI's action message instead.
    onA2UIAction = { message -> val a = message["action"] as Map<*, *>; runAction(a["name"] as String, a["context"] as Map<String, Any?>) },
)
```

A tree or a message stream that fails the checks shows one short alert, "This card can't be shown", in place of the card. `card.receiveA2UI(messages)` returns A2UI's problems in A2UI's own error format (`VALIDATION_FAILED` and the rest, with a JSON pointer into the stream), word for word as core writes them, for the agent to correct. CI runs core's 13 A2UI conformance cases and the sample's card in both formats (What CI proves, below).

What's still missing:

- **One A2UI surface per card.** `receiveA2UI` shows the first surface the messages leave, or the one you name; a stream that makes several needs one `OuroComposedState` each.
- **The whole stream each time.** Pass every message so far, again as more arrive. While the surface is the one the same `createSurface` made, what the person entered stays.
- **No A2UI functions, themes or other catalogs.** As in core: `callRendererFunction` and `agentFunctionResponse` are refused (agents act through their own AppFunctions), a `theme` is refused (your Ouro theme styles the card), and `catalogId` must be your app's catalog, so A2UI's basic catalog isn't drawn.
- **Only `@accessibility.label` is read.** `description` and `hidden` are checked but not drawn, as in core's resolver; and the surface names buttons and fields by their catalog label and field label, so TalkBack doesn't read the `@label` yet either.
- **Limits.** What Ouro UI core refuses, Android refuses in the same words. An A2UI surface may go at most 24 components deep, resolve to at most 5,000 nodes, and copy at most a million characters out of its data (`OuroA2UI.MAX_DEPTH`, `MAX_NODES`, `MAX_SIZE`): a stream names children by id, so nothing else stops a long chain from exhausting the stack, or shared children and templates from multiplying a large data model past what the app's memory holds. A stream, a tree, an update and what a write leaves in the data model may nest at most 256 lists and objects (`OuroComposed.MAX_NESTING`).
- **Names.** Every name in a card is one a person can hear and say: one line, with a letter or number, holding the words it shows and no machine id. An empty label, a `✓` or a commit hash is refused, whether it is written in the card or bound to its data (`OuroAccessibleName`).
- **Two edges differ from JavaScript.** A component id's letters are checked by Unicode category, so a rare letter the JVM and a browser's engine classify differently could pass on one and fail on the other. A data write past the end of a list writes nothing here; in JavaScript it leaves a gap.

## No Android devices here: collaborators welcome

The maintainer owns no Android phone or tablet. Everything in this repository is checked on Android emulators in GitHub's CI, never on a real device. If you have Android devices and want to help, open an issue or a pull request from a fork; you're very welcome. Collaborators join as outside collaborators on this public repository or through forks.

## What's here

| Part | What it is |
|---|---|
| `ouro-hx` (`bot.ouro.ui:ouro-hx`) | `OuroTheme` from core's tokens (six themes, light and dark, increased contrast, reduce motion), `OuroButton`, `OuroBadge`, `OuroCard` and `OuroItem` (Apple's first set), and `OuroCheckbox`, `OuroTextField`, `OuroSwitch`, `OuroSelect`, `OuroField`, `OuroSeparator` and `OuroDescriptionList` and `OuroTabs`, `OuroTabBar` and `OuroSidebar`, `OuroPageHeader`, `OuroUpdateSurface`, the [idea board](#ask-people-for-ideas) (`OuroIdeasRow`, `OuroIdeasBoard`, `OuroIdeasSpot`), `OuroItemGroup`, `OuroSwipeActions`, `OuroReorderable`, `OuroRing` (preview), `OuroConversationList`, `OuroMessage`, `OuroReactionBar`, `OuroMessageList`, `OuroComposer`, `OuroTable`, and the overlays `OuroDialog`, `OuroSheet` and `OuroConfirmDialog` (platform windows drawn from the theme, not Material's `AlertDialog` or `ModalBottomSheet`, so the kit stays free of Material; each has a pane title, a heading and the dismiss action). `OuroComposedSurface` draws an agent's card, as Ouro's composed tree or as A2UI messages (`OuroA2UI`, core's adapter ported). [`OuroReports`](#say-whether-what-somebody-did-worked) says whether what somebody did worked. |
| `ouro-actions` (`bot.ouro.ui:ouro-actions`) | The runtime behind every action. A person's press and an agent's AppFunction call take one path. A person-only action refuses agents with core's typed refusal, and a consequential one asks the person first with a built-in confirmation (`OuroConfirm`), which an app can replace with its own `confirm`. |
| `vendor/core/ouro-actions-android.mts` | Core's Android generator, vendored from its release by SHA-256: action declarations become `OuroActions.kt` (an AppFunction per action an agent may call, none for person-only) and `doors.json` (which door carries which action, and why not). |
| `vendor/core/composed` | Core's composed-tree catalogs and conformance cases. The catalog comes from the release's dist and the cases from the tag's commit, each pinned by SHA-256 in `core-provenance.json`. `ouro-hx`'s ports of core's `composed.mts` and `a2ui.mts` (`bot.ouro.ui.hx.composed`) are tested against every case they hold. |
| `ouro-app` (`bot.ouro.ui:ouro-app`) | `OuroApp` and `OuroAppScreen`, a preview: run an app's shared code, with its files, settings, keys, requests, links and pushes. Tested against every one of core's app host cases. |
| `ouro-feel` (`bot.ouro.ui:ouro-feel`) | A test library: [`assertPicturesMoveOn`](#check-pictures-move-on) fails a Compose UI test when a picture hard cuts to another. |
| `samples/shop` | A shopping list that declares its actions once and opens both doors. Its `composed` screen draws a card an agent composed (`agent-card.mts`) from the app's catalog, and its `a2ui` screen the same card arriving as A2UI messages. CI runs its X-ray and both cards on an emulator. |
| `samples/list` | A list whose rules are one file of shared code, run by `OuroApp`. CI adds, deletes, closes and reopens it on an emulator. |

**Updating core.** `node scripts/provenance.mjs update vX.Y.Z` moves every vendored file to that release, including files with their own `coreTag`. A case file that Kotlin written here must pass (`vendor/core/*.cases.json`) has its own tag, because a core release can change the cases before the Kotlin passes them. To take that release anyway, run `node scripts/provenance.mjs update vX.Y.Z --keep-cases`: every file with its own tag keeps its bytes, hash and tag while everything else moves. Move the case files once the Kotlin passes them. A component spec the Kotlin doesn't match yet can wait the same way: give it a `coreTag` of its own, and take that off once it moves. The reference host is not executed here; `HostCasesTest` reads the cases into Android's own host decisions. `OuroReportsCasesTest` replays the action report cases on `OuroReports` and prints `piece action-reports/<case id>: pass`, `FAIL`, or `missing` when this kit has no type for the Ouro Action state a case needs. `node scripts/provenance.mjs check` verifies each file against its own tag, or the record's default tag when none is set, and reports the file count at each release.

`OuroRing` is core's Turn rule as a control: things round a centre, turned until one is at the top. **It's a preview and may change in any release.** A finger turns it and a flick lets it coast; a tap, the arrow keys, and TalkBack's swipe up and down each choose a thing too. It only ever stops where it was sent, never at random.

```kotlin
var size by remember { mutableStateOf<String?>("m") }
OuroRing(
    "Size",
    size,
    onValueChange = { size = it },
    options = listOf(OuroRingOption("s", "Small", "S"), OuroRingOption("m", "Medium", "M"), OuroRingOption("l", "Large", "L")),
)
```

In `OuroSheet`, a vertical drag inside overflowing content scrolls first. At the scroll edge, the remaining drag toward the sheet's edge moves the sheet; releasing past a third of its size closes it with `OuroCloseReason.Drag`, otherwise it settles back. Side sheets use horizontal drags. The handle and padding still drag to dismiss, including when the body is scrolled; modal and non-modal sheets follow the same rule. CI prints `behaviour sheet/drag-scrollable-body: pass` (or `FAIL`) from a local test of every side, and one line for each of core's shared Sheet cases, which it replays with a real touch drag, the keyboard and TalkBack's dismiss action.

## Use it

Each release is published, signed, to [Maven Central](https://central.sonatype.com/namespace/bot.ouro.ui) as `bot.ouro.ui:ouro-hx` and `bot.ouro.ui:ouro-actions`, from v0.12.1 on, `bot.ouro.ui:ouro-app`, from v0.19.0 on, and the test library `bot.ouro.ui:ouro-feel`, from v0.24.0 on, so an app adds no repository of ours. Your app needs compileSdk 37 or later, even for the components alone. Releases from before v0.12.1 stay on the kit's own Maven repository on GitHub Pages (`https://ourostack.github.io/ouro-ui-android/maven`); add that repository only to use one of them.

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google(); mavenCentral()
    }
}
// build.gradle.kts
dependencies { implementation("bot.ouro.ui:ouro-hx:0.38.1") }
```

Each file on Maven Central carries a signature from the release key in [docs/signing-key.asc](docs/signing-key.asc) (fingerprint `1FAE E44D 0235 4B8B 7AC2  72B7 1801 CC31 80C7 0262`).

From v0.5.0 on, [the release workflow](.github/workflows/release.yml) gives each file it attaches a GitHub build attestation, so you can check that a library was built from its tag: `gh attestation verify ouro-hx-0.38.1.aar --repo ourostack/ouro-ui-android`.

```kotlin
OuroTheme(OuroThemeName.Pearl, dark = isSystemInDarkTheme()) {
    OuroButton("Add to list", onPress = { /* ... */ }, tone = OuroTone.Primary)
}
```

`OuroTheme` also takes a theme of your own, an `OuroTheme` from `bot.ouro.ui.hx.tokens`, in place of a name. An app that is drawn on iPhone or the web too doesn't pick its theme here: it chooses its look once, and core's `ouro-look.mts` makes this one from it ([how](https://github.com/ourostack/ouro-ui-core/blob/main/standard/hx/look.md)).

## Ask people for ideas

"Got an idea?" is an idea board for your app: people write what they wish it did, see what came back, and say which of other people's ideas they want too. Core's [idea board](https://github.com/ourostack/ouro-ui-core/blob/main/standard/hx/ideas.md) says what it does on every platform. The board keeps nothing and sends nothing anywhere itself: it only calls the `OuroIdeasStore` you write over your own service. Without one (`null`) the row and the board show nothing, and no request is made.

Make one `OuroIdeas` outside composition, in your application or a view model, and give it to each part. It outlives a turn of the phone, so `show` passes the place on, and never holds a `NavController`:

```kotlin
// In the view model
val places = Channel<String>(Channel.CONFLATED)
val ideas = OuroIdeas(
    app = "Weeknights",
    questions = listOf("what do you keep having to look up?", "what bugs you every single time?"),
    readBy = emptyList(),          // companies whose AI reads an idea first; the paper names them before Send
    store = IdeaService(api),      // your OuroIdeasStore
    show = { spot -> places.trySend(spot) },
)

// Where your NavController is
LaunchedEffect(navController) { for (spot in places) navController.navigate(placeFor(spot)) }

OuroIdeasRow(ideas, onOpen = { navController.navigate("ideas") })   // in your settings, with the news when there is any
OuroIdeasBoard(ideas)                                               // a screen of its own
OuroIdeasSpot(ideas, "recipe.timer") { StartTimer() }               // round a finished idea, where it is in your app
```

`OuroIdeasStore` has a call for each thing people do. Make each safe to run twice, since a reply can be lost, and throw `OuroIdeasRefusal` with a reason the person can read. `OuroIdeasPage.read(json)`, `OuroIdeaMine.read(json)` and `OuroIdeaOther.read(json)` read your service's replies. A photo reaches `send` as a JPEG at most 1600 pixels long, with its place, date and camera taken off.

An agent uses the same board through `ideas.agent`: `read()` gives what the person sees, `actions()` what can be done now, and `run(OuroIdeasCall.Want(id, on = true))` does one thing as the person would. Bind them to your app's own actions, and ask the person before the ones that reach other people or can't be undone (every one but `want` and `show`). The button for each carries the same id.

## Tell a WebView about the fold

Use a release of `ouro-hx` newer than 0.16.6. For a WebView with JavaScript
enabled, create one `OuroFoldWebView` for the activity and WebView on the main thread.
Forward both callbacks from your existing `WebViewClient`, and close the bridge before destroying the WebView:

```kotlin
import bot.ouro.ui.hx.OuroFoldWebView
import android.webkit.WebView
import android.webkit.WebViewClient

// In the activity, after creating webView:
webView.settings.javaScriptEnabled = true
val fold = OuroFoldWebView(this, webView)
webView.webViewClient = object : WebViewClient() {
    override fun onPageFinished(view: WebView, url: String) {
        super.onPageFinished(view, url)
        fold.onPageFinished()
    }

    override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) {
        super.onScaleChanged(view, oldScale, newScale)
        fold.onScaleChanged()
    }
}
// When the activity no longer uses the WebView:
fold.close()
webView.destroy()
```

Keep your existing client and its other callbacks; the bridge does not install or replace it. Call `onPageFinished`
for every page, including back navigation, and `onScaleChanged` for zoom. Enable JavaScript only for content your app
trusts: the report is visible to the page. The page needs
`<meta name="viewport" content="width=device-width, initial-scale=1">`.

The bridge sets `window.ouroFoldInput` and dispatches `ouro-fold-input` with the same value as `event.detail` when
WindowManager reports a change, the WebView moves or resizes, or the forwarded callbacks run. Frames are fold bounds
relative to the page viewport in CSS pixels. A fold outside the WebView is omitted; with no folding feature the report
is `{ hinge: { kind: "none" }, regions: [] }`. Android does not report an angle: a feature uses `fullyOpen` as a
placeholder, not a measured hinge posture, and `isActive` is WindowManager's `isSeparating`.

The current web `useFoldHostInput` listens for events but does not yet read the retained `window.ouroFoldInput` when it
mounts. A page that subscribes after the last event must read that property itself until the web hook is fixed.
CI exercises the bridge on its emulator with simulated WindowManager features, not a physical foldable.

AppFunctions need AGP 9.1 or later too. Google lists Android 16 (API 36) and later. On CI's API 36 emulator image Android indexed none of the sample's AppFunctions, so CI checks them on Android 17 (API 37). To give agents your actions, declare them once as `shopping.actions.mts` does, then run core's generator into your app's sources. Take `ouro-actions.mts` and `ouro-actions-android.mts` from a [core release](https://github.com/ourostack/ouro-ui-core/releases) into one folder and run `node ouro-actions-android.mts generate <actions.mts> <dir>` (Node 22.18 or later). Declare the generated `<Set>AppFunctionService` in your manifest, as `samples/shop/src/main/AndroidManifest.xml` does.

## Ask the person before a consequential call

A consequential action (one that reaches other people, such as sharing a list) never runs from an agent's AppFunction call until the person says yes. Windows asks with a message box. Android has no system prompt to ask for an app, so `ouro-actions` asks itself, with platform views only (no Compose needed). Call `OuroConfirm.install` once from `Application.onCreate`, after you set your handlers:

```kotlin
class MyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MyActions.bind()                            // each action's perform
        OuroConfirm.install(this, OuroActions.set)  // the built-in confirmation, for each consequential action without a confirm
    }
}
```

What the person sees is the composed card's confirm sheet in platform views: the action's label as a question ("Share list?"), its description, and each prepared value under its label, then Don't and Allow. Don't is the default button. Here is how the call behaves:

- **App on screen:** the confirmation opens at once.
- **App in the background**, an AppFunction call's usual case: a high-priority notification titled with the question. Tapping it opens the confirmation. The notification has no Allow and shows none of the values, so the person reads them before they answer.
- **No notification permission, app in the background:** nothing can ask, so the call is refused with `OuroNeedsPerson`, whose message says why and how to fix it. On Android 13 and later your app asks the person for `POST_NOTIFICATIONS` (the library's manifest declares it): `requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)`, as the sample's agent console does. A notification channel the person turned off counts the same.
- **Waiting:** the call suspends until the person answers or two minutes pass (`OuroConfirm.DEFAULT_TIMEOUT_MS`; pass `timeoutMs` to change it). Don't, Back, tapping outside, leaving the screen and the timeout all mean no, and no runs nothing. The agent gets AppFunctions' denied error with the reason (`The person said no to Share list.`, or that no one answered in time).
- **One answer, for one call:** each pending confirmation has a fresh 128-bit random id. The confirmation activity isn't exported, the notification's `PendingIntent` is immutable and single-use, and the screen reads what to show from the pending confirmation under that id, never from the intent. A stale or forged intent shows nothing and answers nothing.

The question under the title is the action's description, or the `confirm` question its declaration gives, which core's `doors.json` lists under each action's `text`; pass it as `confirmTexts = mapOf("share_shopping_list" to "…")` so the person reads the same words the other doors show.

The values come from the call's input: each field that isn't null, its name as words (`shareWith` is "Share with") and its value as text, without `idempotencyKey`. To use your own labels, or to keep them when R8 renames fields, pass `describe`:

```kotlin
OuroConfirm.install(this, OuroActions.set) { action, input ->
    listOf(OuroConfirmRow("With", (input as ShareShoppingListInput).with))
}
```

To ask another way, set `confirm` on the action yourself: `install` leaves any action that already has one alone. `OuroConfirm.install(this, set, timeoutMs = 30_000)` sets the wait. An action with no `confirm` at all is refused, as before, so nothing consequential runs that no person agreed to.

## Record who called an action, and how the person pressed it

Each action tells your record of every call once it has ended: the action's id, whether a person or an agent called it, and for a person how the press arrived. Set it once for all of them, where you bind your handlers:

```kotlin
OuroActions.set.called = { call, error ->
    audit.write(call.action, call.door.wire, call.origin?.wire, error?.message)   // "add_shopping_list_item", "person", "keyboard", null
}
```

`origin` is core's: `pointer` (a finger, pen or mouse), `keyboard`, or `assistive-technology` (the accessibility click TalkBack, Switch Access and Voice Access use). It is null for an agent's call. An agent's refused call is told too, with the refusal. If your callback throws, the call's own result stands and the error goes to the log. Your handler never gets the origin, so every way of pressing does the same thing. Treat it as a hint, not proof: a program can inject touches and keys, and a service that taps the screen for the person looks like a pointer.

`OuroButton(action, input)` passes the origin for you. When you call `action.press(input, origin)` yourself, read `OuroPress.origin` first in the callback, before you launch a coroutine. A composed card's `PersonPress` carries `origin`, and so does the A2UI action message, in `metadata.extensions.bot_ouroboros_action`.

## Say whether what somebody did worked

Your app can report what somebody did, whether it worked and how long they waited, in the same shape on Android, [web](https://ui.ouroboros.bot/docs/action-reports/) and Apple. This is in `ouro-hx`, in releases newer than 0.27.0. Name the few actions you want to know about, plug in one function where the app starts, and wrap each action:

```kotlin
enum class Did { RecipeSave, SignIn }

// Once, in Application.onCreate:
OuroReports.onActionReport { report -> counts.add(report) }

// Around the action:
OuroButton("Save", onPress = {
    scope.launch { OuroReports.reportAction(Did.RecipeSave) { save(recipe) } }
})
```

`report.toJson()` is then:

```json
{ "action": "recipe-save", "outcome": "worked", "ms": 412 }
```

When the app is trying two versions, pass `saw = OuroActionTry("save-words", "short")`, and the report carries both as `experiment` and `version`.

**Nothing leaves an app that plugged nothing in.** Ouro UI calls no analytics service. Your function decides where a report goes: a service, your own server or a count on the phone. `onActionReport` returns a function that unplugs it.

**What somebody typed stays out.** An action's name is a constant of an enum in your app, so Kotlin refuses a `String`. `RecipeSave` and `RECIPE_SAVE` both become `recipe-save`, and `add_recipe` stays as it is, so an action can have the same name on every platform. Experiments and versions are text, because a service often picks them: don't build one from what a person typed. Every name is lower-case words joined by `-` or `_`, starting with a letter, up to 40 characters, with no three digits together. Anything else is reported as `other`, and the log says so.

**Say it worked only when you know it did:**

| `outcome` | When |
|---|---|
| `worked` | Your function returned. |
| `failed` | It threw, ran out of time (`withTimeout` or `withTimeoutOrNull`), or returned `false`, `null` or a failed `Result`. |
| `cancelled` | Its coroutine was cancelled before it worked. It stays cancelled. |

- **A web response that was refused still returns normally** in Retrofit, OkHttp and Ktor. Say how to read it: `reportAction(Did.RecipeSave, worked = { it.isSuccessful }) { api.save(recipe) }`.
- **When `null` is a good answer,** as in a Firebase task that holds nothing, pass `worked = { true }`.
- **Your function's result is in `answer`:** `val saved = OuroReports.reportAction(Did.RecipeSave) { save(recipe) }.answer`. Its error is thrown as it was.
- **Your function's last line is its answer.** In `{ save(recipe); close() }` a `false` from `save` is lost, so put `save` last, or pass its answer on. An `if` with no `else` loses it too, so check before you call `reportAction`. To answer early, write `return@reportAction`.
- **Catch errors around `reportAction`.** One you catch inside it is reported as `worked`, unless your `catch` ends in `false`.
- **Call it inside `launch`, as above.** When your function returns a coroutine it launched, as `viewModel.save(recipe)` often does, the report waits for it, but `launch` drops a `false`: only an error says it failed. Use `async` to keep the answer.
- **Something saved on the phone to send later** hasn't reached anybody yet. Decide whether the action's name means saved or sent, and report that one.

When the result arrives somewhere else, or your function isn't a suspending one, start the report in the press's callback and finish it where you learn the result. Only the first finish counts:

```kotlin
val finish = OuroReports.startActionReport(Did.SignIn)
// later, where the answer arrives
finish(if (answer.signedIn) OuroActionOutcome.Worked else OuroActionOutcome.Failed)
```

Use it for a sign-in or fingerprint sheet that somebody can close, and finish with `OuroActionOutcome.Cancelled` when they do.

## Show the app's update

Keep the app's update in one place that outlives the screens, and draw it twice: in Settings, and as a banner on the main screen, which shows only while there is something to do, follow or confirm. Leave out the handler of anything your app can't do.

```kotlin
class Updater(private val scope: CoroutineScope) {   // a scope on the main thread
    val update = MutableStateFlow(OuroUpdate("Pantry", OuroUpdateState.NotChecked, current = "1.3", onCheck = ::check, onDownload = ::download, onRelaunch = ::relaunch))

    private fun check() {
        update.update { it.copy(state = OuroUpdateState.Checking, version = null) }
        scope.launch {
            try {
                val new = newestRelease()   // yours: null when there is nothing newer
                update.update { it.copy(state = if (new == null) OuroUpdateState.Current else OuroUpdateState.UpdateAvailable, version = new?.version, whatsNew = new?.notes) }
            } catch (e: IOException) {
                update.update { it.copy(state = OuroUpdateState.Failed, message = "Check your connection.") }
            }
        }
    }

    private fun download() { /* Installing, with progress from 0 to 1, then ReadyToRelaunch or Failed */ }
    private fun relaunch() { /* schedule the restart and return */ }
}

val update by updater.update.collectAsState()
OuroUpdateSurface(update)                                                      // Settings
OuroUpdateSurface(update, presentation = OuroUpdatePresentation.Prominent)     // main screen
```

- **Set `Checking` or `Installing` as soon as the work starts.** The button turns busy and can't start it twice.
- **After a failure the button is "Try again", which calls `onCheck`,** because the offer may have changed since. Leave a check nobody asked for as it was when it fails; the banner would tell people about it.
- **Go to `Failed` with `copy`, as `check` does above.** The copy remembers whether you were checking or installing, so the line says which failed. If you build a new `OuroUpdate` for each state instead, pass `before = OuroUpdateState.Checking` or `before = OuroUpdateState.Installing` with `Failed`; without it the line says "The update check or install failed."
- **On the first launch of a new version set `Installed`,** and `Current` on the next. The banner's Done button closes it for this screen.

An agent does the same through your app's own actions. Return `updater.update.value.toJson()` from the one that reads the update, and `updater.update.value.run("check")`, `run("download")` or `run("relaunch")` from the ones that act, on the main thread and from the value at that moment. Each result says what happened, or why it can't and what can be done now. "Update the app" is a check, a download and a relaunch, with a read between them until the state changes. Say in your relaunch action's description that what is open closes.

## Draw what an agent composed

Android draws Ouro's composed tree: the UI an agent composes for a person, checked against your app's catalog, where every button is one of your declared actions with its consent class. It is the same tree web's `ComposedSurface` and Apple's `ComposedSurface` draw. An MCP tool result carries it as `structuredContent.ouro` (core's `mcpAppTreeResult`).

```kotlin
val catalog = ComposedCatalog.parse(assets.open("shopping.catalog.json").reader().readText())
val card = rememberOuroComposedState(catalog)   // or an OuroComposedState in your ViewModel, to outlive a rotation
LaunchedEffect(toolResultJson) { card.receive(toolResultJson) }   // a tree, or an update to the one shown
OuroComposedSurface(
    card,
    onPress = { press -> runAction(press.action, press.input) },   // read, write, and consequential once confirmed
    onHandoff = { action, how -> openScreenFor(action) },          // person-only: your own screen, never a press
)
```

An agent can change the card it sent without resending it: a tool result's `structuredContent.ouro.update` (core's `mcpAppTreeUpdateResult`, core 0.19.0 on) replaces nodes by id and sets data by JSON Pointer. `card.receive(result)` applies it, or `card.update(update)` applies one you got another way, with core's `applyTreeUpdate`: all of it or nothing. An id the tree lacks or a template's instances share, an unsafe path, or a tree that would fail the checks (a relabeled button, loosened consent) is refused. What the person entered stays across an update, except where the agent changed the value or the list item it sits in, as on web. A result that carries a tree, even a refused one, takes the card's place, so an update never changes a card the agent has since replaced. `rememberOuroComposedState` lasts as long as the composition: keep the state in a ViewModel, or replay the last whole tree and then each update, so a recreated Activity doesn't get an update for a card it no longer shows. If you hold the tree yourself, pass each new `tree` and `data` to the other overload, `OuroComposedSurface(tree, catalog, ...)`, which keeps the person's answers the same way.

Write the catalog from your declarations with core's generator: take `ouro-a2ui-catalog.mts`, `ouro-a2ui.mts`, `ouro-composed.mts`, `ouro-mcp-app.mts` and `ouro-actions.mts` from a core release into one folder, then run `node ouro-a2ui-catalog.mts catalog <actions.mts> <catalog.json>`. `samples/shop` does exactly this, and CI checks that the catalog still matches.

What the surface does:

- It checks the tree with core's validator (`bot.ouro.ui.hx.composed`, core's `composed.mts` ported) and draws none of a tree or update it refuses, so a sender can't relabel a button or loosen its consent. It shows a short alert instead, "This card can't be shown", as web does, and `onRefused` gets the problems.
- Read and write buttons press at once. A consequential one opens a confirm sheet that shows each prepared value under its label, with the id small beside a name. It presses only on confirm. A tree whose sheet would show the person anything other than what is sent is refused, as core 0.18.1's validator says ([ouro-ui-core#88](https://github.com/ourostack/ouro-ui-core/issues/88)), and the surface builds the rows from your catalog and the input anyway. Your `label` resolver names only id fields (those with `shownAs`); every other row shows exactly the value sent.
- A person-only button calls `onHandoff` and never presses.
- A field's `value` or a bound input whose pointer names `__proto__`, `constructor` or `prototype` is refused, and such a pointer writes nothing, as in core 0.18.2 ([ouro-ui-core#91](https://github.com/ourostack/ouro-ui-core/issues/91)). Names a sender chooses (component, action, input field) are the catalog's only when the catalog itself has them.
- Fields (TextField, Checkbox, Select) write the person's answers into the data model, and a button bound to a field sends what they entered.
- The surface doesn't let an agent press anything. Its buttons are the person's; every `PersonPress` is `by = "person"`. An agent calls the action through its own AppFunction.
- PageHeader, Tabs, TabBar, Sidebar, ItemGroup, SwipeActions, Reorderable, ConversationList, Table, Dialog, Sheet, ConfirmDialog, Checkbox, Switch, Select, Field, TextField, Separator, DescriptionList, Badge, Card and Button are Ouro HX's components, checked against core's claims. Core has no spec yet for Heading, Text, Image, Stack, List or Alert, and the surface's Select is its own radio list, so the surface draws those from the theme's tokens. Headings are marked as headings, images are described, lists say how many items they hold, and controls are 48 dp. Select draws one radio button per option.
- TalkBack's own speech for Table is proven in CI's `talkback` job, on a debug-only recording speech engine, once focus is on each node: a column header reads "Recipe, Column heading", the sorted column reads "Serves, sorted descending" and a row reads its cells and "Row 3" (run 44897651590, [ourostack/ouro-ui-android#88](https://github.com/ourostack/ouro-ui-android/issues/88)). The job builds TalkBack from google/talkback at a pinned commit, because the emulator's images (`google_atd`, `google_apis_playstore`) carry no TalkBack that binds. A test-app hook moves TalkBack's accessibility focus to each node for those three, because `adb shell input` touches, swipes and keys did not move it on the CI emulator. TalkBack's own swipe navigation is proven the same way: a debug-only accessibility service dispatches TalkBack's swipe right and swipe left, and from the header TalkBack speaks "Time, Column heading", "Serves, sorted descending", "Rye bread, 18 h, 8, Row 2", "Herb salad, 10 min, 2, Row 3" and "Braised short ribs" going forward, then "Herb salad" and "Rye bread" going back (run 45000461487, [ourostack/ouro-ui-android#90](https://github.com/ourostack/ouro-ui-android/issues/90)). The row press staying one press is read from the semantics, not from speech.

Limits:

- A2UI has its own limits, in Agent cards above. `OuroComposed.read` reads only Ouro's tree; `OuroComposedState.receive` takes either.
- Android refuses a tree more than 100 components deep, which core lets go to about 128 (its limit of 256 lists and objects), so drawing one can't exhaust the stack; no screen comes near either. `ComposedJson` reads JSON up to 512 levels deep, past core's limit, so the validator says where a value goes too deep.
- The default image loader fetches only https URLs, and your app needs the INTERNET permission. Pass `image` to use your own loader.
- Like everything here, it is checked on the CI emulator only, never on a device.

## Check pictures move on

`ouro-feel` is a test library for any Compose app; it doesn't need Ouro HX. It fails a test when a picture is replaced by another in a single frame, and passes when the change has a short fade. Add `androidTestImplementation("bot.ouro.ui:ouro-feel:<version>")`, from v0.24.0 on, and put the check around the action:

```kotlin
import bot.ouro.ui.feel.PicturesMoveOnResult
import bot.ouro.ui.feel.assertPicturesMoveOn

val result = rule.assertPicturesMoveOn {
    rule.onNodeWithTag("next-picture").performClick()
}
assertEquals(PicturesMoveOnResult.Checked, result)
```

**Look at the result, because the check can pass without judging a picture:**

- `Checked`: something as big as a picture changed, and no picture hard cut.
- `NoPictureChanged`: only something that isn't a picture changed, such as words, a button's colour or dark mode.
- `AnimationsDisabled`: Android's animator duration scale is zero, so everything may change at once. Many CI emulators start that way: with `reactivecircus/android-emulator-runner`, set `disable-animations: false`.

It needs Android 8 (API 26) or later. It steps the Compose test clock a frame at a time and watches for 0.7 seconds after the action, so a picture replaced later than that isn't seen. It fails with "could not check" when nothing was drawn differently, when the Compose root changes size, or when the action itself moves the clock past the change, as a long press or a slow swipe does.

These may change at once: words, a selection or a toggle, another tab or page, a picture arriving where a blank was, dark mode turning on or off, and most of the screen (60% or more).

Limits:

- These can hard cut unseen: a picture smaller than 80 dp across or down, one that covers most of the screen, one that is nearly all one colour, one whose flat light backdrop turns dark or the other way round, two that look very alike, and one that never stops moving.
- When Compose rebuilds most of what is around a picture, or the picture itself while a button beside it gives way to another, that counts as another page.
- Opening a page with little on it can be reported as a hard cut, mostly when its pictures have no content description, so give them one.
- Dark mode can be reported as a hard cut on a card in a strong brand colour or a gradient.
- A ripple can hide a cut between two pictures that differ mainly in brightness.
- A fade shorter than a tenth of a second can be reported as a hard cut.
- Pause any video first. A scene change in one can be reported as a hard cut.
- It sees one Compose root, and it can't run while a dialog or popup is open.
- Images that load and animations outside Compose don't follow the test clock, so wait for them before the check.

## What CI proves

- **build:** `ouro-actions`' runtime tests, including the built-in confirmation (what is asked, the wait, the timeout, no permission, the ids; the notification and the screen in Robolectric); the A2UI adapter against core's 13 A2UI conformance cases, each giving exactly its expected trees or problems; and core's claims for every component in Robolectric. The claims are names and roles in the semantics tree, 48 dp touch targets, reduced motion, text that reflows at 200%, and contrast in all six themes with pixels sampled; what a hardware keyboard does, with real key events: the keys core's specs name, Tab order, and focus going back when a panel or menu closes, to the control that took the opener's place if the opener went; names nobody can say being refused; and the same semantics tree in every theme, light and dark, and in increased contrast. It replays core's behaviour cases on Button, Switch, Select, Dialog and Sheet (each input by pointer, keyboard and assistive technology, then the state, the events, the focus and what is announced, where the text TalkBack lands on by itself is worked out from the tree and the **talkback** job hears it) and prints one line per case, such as `behaviour dialog/tab-stays-inside: pass`, for the cross-kit grid. It also checks the snapshots in light, dark, increased contrast and 200% text.
- **talkback:** TalkBack itself, on the emulator, says a table's cells, and as a dialog, a confirmation or a modal sheet opens, its title, then the text box if one takes focus, then its description once.
- **emulator:** the sample on an Android 17 emulator, Google's automated-test image (ATD). The X-ray compares what Android indexed against the declarations. The composed card's buttons are checked as the declared actions: add runs the same handler, share runs only after the person confirms in the card's own sheet, and place order hands off without ordering. An agent's share through its AppFunction asks the person too: Allow runs it, and Don't and Back refuse it, with the app on screen; with the app in the background a notification asks, carries no Allow and none of the values, and opens the same confirmation. The same card arriving as A2UI messages is checked the same way, and its add sends A2UI's action message. Then CI photographs each screen.
- **emulator, for `OuroApp`:** the list is used, closed and opened again as it was. An app opened and closed 50 times, and a screen replaced 200 times, leave nothing in memory. An app ended in the middle of a save leaves the last whole file. Of two processes only one writes, the other's link reaches it, and "Carry on here" moves the app even while it is saving.
- **Ouro Feel:** picture transition cases run as unit tests and the Canvas fixture runs on the CI emulator.
- **generated:** the vendored core files match their release by SHA-256 (the dist's manifest, or the tag's commit for files the dist doesn't carry), the sample's generated Kotlin and composed catalog match its declarations, and its agent card, in both formats, passes core's validators.

## License

MIT
