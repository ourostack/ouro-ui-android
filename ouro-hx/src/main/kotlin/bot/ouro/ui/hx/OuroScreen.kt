package bot.ouro.ui.hx

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.ouro.ui.actions.OuroPressOrigin
import bot.ouro.ui.hx.composed.ComposedNode
import bot.ouro.ui.hx.composed.OuroScreenRules
import bot.ouro.ui.hx.composed.ScreenCatalog
import bot.ouro.ui.hx.composed.TreeProblem
import kotlinx.coroutines.channels.Channel

/** Emits an event declared by an app-owned screen part. */
typealias ScreenEventEmitter = (event: String, value: Map<String, Any?>?) -> Unit

/** Draws one app-owned part. Call [children] where the part's child content belongs. */
typealias ScreenPartRenderer = @Composable (
    node: ComposedNode,
    emit: ScreenEventEmitter,
    children: @Composable () -> Unit,
) -> Unit

private data class ScreenSnapshot(
    val raw: Any?,
    val node: ComposedNode,
    val catalog: ScreenCatalog,
    val appParts: Map<String, ScreenPartRenderer>,
)
private data class IncomingScreen(val raw: Any?, val problems: List<TreeProblem>)
private data class QueuedScreenEvent(val raw: Map<String, Any?>, val drawn: Any?)

private val screenBuiltins = setOf(
    "Screen.Button", "Card", "Stack", "Heading", "Text", "Image", "Badge",
    "List", "DescriptionList", "Separator", "Alert",
)

/**
 * Draws an app's own screen tree with Ouro's native components. Screen parts have their own catalog and event door;
 * this entry point never passes its catalog to the agent-card renderer.
 *
 * A refused tree leaves the last good tree and its renderers on screen and reports its problems. Events are checked
 * serially against the newest incoming raw tree (and refused while it is invalid) and the raw tree on screen when acted.
 */
@Composable
fun OuroScreen(
    catalog: ScreenCatalog,
    tree: Any?,
    appParts: Map<String, ScreenPartRenderer> = emptyMap(),
    onEvent: suspend (Map<String, Any?>) -> Unit,
    onProblems: (List<TreeProblem>) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val treeProblems = remember(catalog, tree) { OuroScreenRules.screenTreeProblems(catalog, tree) }
    val parsed = remember(catalog, tree, treeProblems) {
        if (treeProblems.isEmpty()) tree as? ComposedNode ?: ComposedNode.fromJson(tree) else null
    }
    val missingRenderers = remember(catalog, tree, appParts, parsed) {
        val issues = mutableListOf<TreeProblem>()
        fun visit(node: ComposedNode, path: String) {
            if (node.component !in screenBuiltins) {
                if (node.component.startsWith("App.") && node.component !in appParts) {
                    issues += TreeProblem("$path/component", "${node.component} has no app part renderer.")
                } else if (!node.component.startsWith("App.")) {
                    issues += TreeProblem("$path/component", "${node.component} has no screen renderer.")
                }
            }
            node.children.forEachIndexed { index, child -> visit(child, "$path/children/$index") }
        }
        parsed?.let { visit(it, "") }
        issues
    }
    val problems = treeProblems + missingRenderers
    val incoming = if (problems.isEmpty() && parsed != null) {
        ScreenSnapshot(tree, parsed, catalog, appParts.toMap())
    } else {
        null
    }
    val lastGood = remember { mutableStateOf(incoming) }
    val latestIncoming = remember { mutableStateOf(IncomingScreen(tree, problems)) }
    SideEffect {
        latestIncoming.value = IncomingScreen(tree, problems)
        if (incoming != null) lastGood.value = incoming
    }
    LaunchedEffect(catalog, tree, problems, onProblems) {
        onProblems(problems)
    }

    val eventQueue = remember { Channel<QueuedScreenEvent>(Channel.UNLIMITED) }
    DisposableEffect(eventQueue) {
        onDispose { eventQueue.close() }
    }
    val currentCatalog by rememberUpdatedState(catalog)
    val currentOnEvent by rememberUpdatedState(onEvent)
    LaunchedEffect(eventQueue) {
        for (queued in eventQueue) {
            val newest = latestIncoming.value
            if (newest.problems.isEmpty() &&
                OuroScreenRules.screenEventProblems(currentCatalog, newest.raw, queued.raw, queued.drawn).isEmpty()
            ) {
                currentOnEvent(queued.raw)
                withFrameNanos { }
            }
        }
    }

    val displayed = incoming ?: lastGood.value
    val drawnTree = displayed?.raw
    val root = displayed?.node
    if (root != null && drawnTree != null) {
        Column(modifier) {
            key(root.id) {
                ScreenNodeContent(root, displayed.catalog, displayed.appParts, drawnTree, eventQueue)
            }
        }
    }
}

@Composable
private fun ScreenNodeContent(
    node: ComposedNode,
    catalog: ScreenCatalog,
    appParts: Map<String, ScreenPartRenderer>,
    drawnTree: Any,
    eventQueue: Channel<QueuedScreenEvent>,
) {
    val props = node.props
    val tag = Modifier.testTag("screen.${node.id}")
    fun emit(event: String, value: Map<String, Any?>?, origin: String? = OuroPress.origin?.wire) {
        val message = linkedMapOf<String, Any?>("id" to node.id, "event" to event)
        if (!value.isNullOrEmpty()) message["value"] = value
        origin?.let { message["origin"] = it }
        eventQueue.trySend(QueuedScreenEvent(message, drawnTree))
    }

    when (node.component) {
        "Screen.Button" -> {
            val visibleLabel = props["label"] as? String ?: ""
            val buttonModifier = (props["@label"] as? String)
                ?.let { tag.semantics { contentDescription = it } }
                ?: tag
            OuroButton(
                label = visibleLabel,
                onPress = {
                    emit("press", null, (OuroPress.origin ?: OuroPressOrigin.Pointer).wire)
                },
                modifier = buttonModifier,
                tone = screenTone(props["tone"] as? String),
                variant = screenVariant(props["variant"] as? String),
                size = screenSize(props["size"] as? String),
                enabled = props["disabled"] != true,
                busy = props["busy"] == true,
            )
            ScreenNodeChildren(node, catalog, appParts, drawnTree, eventQueue)
        }
        "Card" -> OuroCard(tag, content = { ScreenNodeChildren(node, catalog, appParts, drawnTree, eventQueue) })
        "Stack" -> Stack(node, tag) { ScreenNodeChildren(node, catalog, appParts, drawnTree, eventQueue) }
        "Heading" -> {
            val size = when ((props["level"] as? Number)?.toInt()) {
                1 -> 24.sp
                3 -> 17.sp
                else -> 20.sp
            }
            val color = OuroColor.readable(Ouro.look.colors.foreground, Ouro.surface, Ouro.look.textContrast)
            BasicText(
                props["text"] as? String ?: "",
                tag.semantics { heading() },
                style = androidx.compose.ui.text.TextStyle(color = color, fontSize = size, lineHeight = size * 1.3f, fontWeight = FontWeight.SemiBold),
            )
            ScreenNodeChildren(node, catalog, appParts, drawnTree, eventQueue)
        }
        "Text" -> {
            val base = if (props["tone"] == "muted") Ouro.look.colors.mutedForeground else Ouro.look.colors.foreground
            val color = OuroColor.readable(base, Ouro.surface, Ouro.look.textContrast)
            BasicText(props["text"] as? String ?: "", tag, style = androidx.compose.ui.text.TextStyle(color = color, fontSize = 16.sp, lineHeight = 22.sp))
            ScreenNodeChildren(node, catalog, appParts, drawnTree, eventQueue)
        }
        "Image" -> {
            OuroRemoteImage(
                props["url"] as? String ?: "",
                props["description"] as? String ?: "",
                tag.fillMaxWidth().aspectRatio(screenAspect(props["aspect"] as? String)).clip(RoundedCornerShape(Ouro.look.radius)),
            )
            ScreenNodeChildren(node, catalog, appParts, drawnTree, eventQueue)
        }
        "Badge" -> {
            OuroBadge(props["text"] as? String ?: "", tag, tone = screenTone(props["tone"] as? String ?: "neutral"))
            ScreenNodeChildren(node, catalog, appParts, drawnTree, eventQueue)
        }
        "List" -> {
            val items = (props["items"] as? List<*>).orEmpty()
            val color = OuroColor.readable(Ouro.look.colors.foreground, Ouro.surface, Ouro.look.textContrast)
            val markerColor = OuroColor.readable(Ouro.look.colors.mutedForeground, Ouro.surface, Ouro.look.textContrast)
            Column(tag.semantics { collectionInfo = CollectionInfo(items.size, 1) }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items.forEachIndexed { index, value ->
                    androidx.compose.foundation.layout.Row(
                        Modifier.semantics(mergeDescendants = true) { collectionItemInfo = CollectionItemInfo(index, 1, 0, 1) },
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BasicText(if (props["ordered"] == true) "${index + 1}." else "•", Modifier.clearAndSetSemantics {}, style = androidx.compose.ui.text.TextStyle(color = markerColor, fontSize = 16.sp, lineHeight = 22.sp))
                        BasicText(value.toString(), style = androidx.compose.ui.text.TextStyle(color = color, fontSize = 16.sp, lineHeight = 22.sp))
                    }
                }
            }
            ScreenNodeChildren(node, catalog, appParts, drawnTree, eventQueue)
        }
        "DescriptionList" -> {
            val items = (props["items"] as? List<*>).orEmpty().mapNotNull { raw ->
                val pair = raw as? Map<*, *> ?: return@mapNotNull null
                OuroDescriptionItem(pair["term"]?.toString().orEmpty(), pair["detail"]?.toString().orEmpty())
            }
            OuroDescriptionList(items, tag)
            ScreenNodeChildren(node, catalog, appParts, drawnTree, eventQueue)
        }
        "Separator" -> {
            OuroSeparator(tag)
            ScreenNodeChildren(node, catalog, appParts, drawnTree, eventQueue)
        }
        "Alert" -> {
            val tone = screenTone(props["tone"] as? String ?: "info")
            val paint = OuroPaint.resolve(Ouro.look.colors, tone, OuroVariant.Soft, Ouro.look.textContrast, Ouro.surface)
            val body = OuroColor.readable(Ouro.look.colors.foreground, paint.fill, Ouro.look.textContrast)
            val shape = RoundedCornerShape(Ouro.look.radius)
            Column(
                tag.fillMaxWidth().background(paint.fill, shape).border(1.dp, paint.edge, shape).padding(16.dp)
                    .semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BasicText(props["title"] as? String ?: "", style = androidx.compose.ui.text.TextStyle(color = paint.label, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold))
                (props["text"] as? String)?.let { BasicText(it, style = androidx.compose.ui.text.TextStyle(color = body, fontSize = 14.sp, lineHeight = 20.sp)) }
                ScreenNodeChildren(node, catalog, appParts, drawnTree, eventQueue)
            }
        }
        else -> {
            val renderer = if (node.component.startsWith("App.")) appParts[node.component] else null
            if (renderer != null) {
                val customLabel = props["@label"] as? String
                val partModifier = customLabel?.let { tag.semantics { contentDescription = it } } ?: tag
                Column(partModifier) {
                    renderer(node, { event, value -> emit(event, value) }) {
                        ScreenNodeChildren(node, catalog, appParts, drawnTree, eventQueue)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScreenNodeChildren(
    node: ComposedNode,
    catalog: ScreenCatalog,
    appParts: Map<String, ScreenPartRenderer>,
    drawnTree: Any,
    eventQueue: Channel<QueuedScreenEvent>,
) {
    node.children.forEach { child ->
        key(child.id) { ScreenNodeContent(child, catalog, appParts, drawnTree, eventQueue) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Stack(node: ComposedNode, modifier: Modifier, content: @Composable () -> Unit) {
    val gap = when (node.props["gap"] as? String) {
        "none" -> 0.dp
        "small" -> 8.dp
        "large" -> 24.dp
        else -> 16.dp
    }
    if (node.props["direction"] == "horizontal") {
        FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) { content() }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) { content() }
    }
}

private fun screenTone(value: String?): OuroTone = when (value?.lowercase()) {
    "secondary", "neutral" -> OuroTone.Secondary
    "destructive", "danger" -> OuroTone.Destructive
    "success" -> OuroTone.Success
    "warning" -> OuroTone.Warning
    else -> OuroTone.Primary
}

private fun screenVariant(value: String?): OuroVariant = when (value?.lowercase()) {
    "soft" -> OuroVariant.Soft
    "outline" -> OuroVariant.Outline
    "plain" -> OuroVariant.Plain
    else -> OuroVariant.Solid
}

private fun screenSize(value: String?): OuroSize = when (value?.lowercase()) {
    "sm" -> OuroSize.Sm
    "lg" -> OuroSize.Lg
    else -> OuroSize.Md
}

private fun screenAspect(value: String?): Float = when (value?.lowercase()) {
    "square" -> 1f
    "portrait" -> 3f / 4f
    "wide" -> 16f / 9f
    else -> 4f / 3f
}
