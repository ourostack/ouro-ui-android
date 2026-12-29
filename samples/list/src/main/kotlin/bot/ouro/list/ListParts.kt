// How Android draws the parts only this app has, from Ouro HX.
package bot.ouro.list

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import bot.ouro.ui.app.OuroAppPart
import bot.ouro.ui.hx.OuroButton
import bot.ouro.ui.hx.OuroConfirmDialog
import bot.ouro.ui.hx.OuroDensity
import bot.ouro.ui.hx.OuroItem
import bot.ouro.ui.hx.OuroPageHeader
import bot.ouro.ui.hx.OuroScreenPart
import bot.ouro.ui.hx.OuroSeparator
import bot.ouro.ui.hx.OuroSize
import bot.ouro.ui.hx.OuroTextField
import bot.ouro.ui.hx.OuroTone
import bot.ouro.ui.hx.OuroVariant

private val typed = mapOf(
    "text" to mapOf("description" to "The words.", "type" to "string"),
    "edit" to mapOf("description" to "The number of the edit that made them.", "type" to "number"),
)

private fun words(description: String) = mapOf("description" to description, "required" to true, "type" to mapOf("kind" to "string"))
private fun event(description: String, value: Map<String, Any?>? = null) = mapOf("description" to description) + (value?.let { mapOf("value" to it) }.orEmpty())

val listParts = mapOf(
    "App.Page" to OuroAppPart(
        mapOf(
            "description" to "The page.",
            "props" to mapOf("title" to words("What it is called."), "children" to mapOf("description" to "What is on it.", "type" to mapOf("kind" to "children"))),
        ),
    ) { Page() },
    "App.Add" to OuroAppPart(
        mapOf(
            "description" to "Where a person types the next thing.",
            "namedBy" to "label",
            "props" to mapOf("label" to words("What it is called."), "text" to words("What is typed."), "edit" to words("The number of the last edit the app has heard.")),
            "events" to mapOf("change" to event("They typed.", typed), "add" to event("They added it.", typed)),
        ),
    ) { Add() },
    "App.Things" to OuroAppPart(
        mapOf(
            "description" to "The things on the list, one under the other.",
            "props" to mapOf("children" to mapOf("description" to "An App.Thing for each.", "type" to mapOf("kind" to "children"))),
        ),
    ) { Column { children() } },
    "App.Thing" to OuroAppPart(
        mapOf(
            "description" to "One thing on the list.",
            "namedBy" to "name",
            "props" to mapOf("name" to words("What it is.")),
            "events" to mapOf("delete" to event("They want it gone.")),
        ),
    ) { Thing() },
    "App.Confirm" to OuroAppPart(
        mapOf(
            "description" to "Asks before something that can't be undone.",
            "namedBy" to "title",
            // While it is up nothing behind it can be pressed, and a press counts only for the question the person read.
            "covers" to true,
            "exact" to true,
            "props" to mapOf("title" to words("The question."), "label" to words("The button that goes ahead.")),
            "events" to mapOf("confirm" to event("Go ahead."), "cancel" to event("Don't.")),
        ),
    ) { Confirm() },
)

@Composable
private fun OuroScreenPart.Page() {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).safeDrawingPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OuroPageHeader(props["title"] as String)
        children()
    }
}

@Composable
private fun OuroScreenPart.Add() {
    val text = props["text"] as String
    val heard = (props["edit"] as String).toLong()
    var words by remember { mutableStateOf(text) }
    var edit by remember { mutableLongStateOf(heard) }
    // The field shows each letter at once. The app's words count once it has heard everything typed here.
    LaunchedEffect(text, heard) {
        if (heard >= edit) {
            words = text
            edit = heard
        }
    }
    val add = { if (words.isNotBlank()) send("add", mapOf("text" to words, "edit" to edit)) }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.Bottom) {
        OuroTextField(
            props["label"] as String, words,
            onValueChange = {
                words = it
                edit++
                send("change", mapOf("text" to it, "edit" to edit))
            },
            Modifier.weight(1f).focusRequester(focus),
            onSubmit = add,
        )
        OuroButton("Add", onPress = add, enabled = words.isNotBlank())
    }
}

@Composable
private fun OuroScreenPart.Thing() {
    val name = props["name"] as String
    Column {
        OuroItem(name, size = OuroDensity.Sm, actions = {
            OuroButton(
                "Delete", onPress = { send("delete") }, Modifier.semantics { contentDescription = "Delete $name" },
                tone = OuroTone.Destructive, variant = OuroVariant.Plain, size = OuroSize.Sm,
            )
        })
        OuroSeparator()
    }
}

@Composable
private fun OuroScreenPart.Confirm() {
    OuroConfirmDialog(
        open = true,
        onConfirm = { send("confirm") },
        onClose = { send("cancel") },
        title = props["title"] as String,
        confirmLabel = props["label"] as String,
        tone = OuroTone.Destructive,
    )
}
