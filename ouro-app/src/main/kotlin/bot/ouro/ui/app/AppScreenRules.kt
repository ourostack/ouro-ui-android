package bot.ouro.ui.app

import bot.ouro.ui.hx.composed.OuroScreenRules

/** Core's checks of a screen, for an app with these parts of its own. A part that is written wrong throws here. */
internal class AppScreenRules(shapes: Map<String, Any?> = emptyMap()) : ScreenRules {
    val catalog = OuroScreenRules.screenCatalog(shapes)

    override fun treeProblems(tree: Any?, lastGood: Json?) = OuroScreenRules.screenTreeProblems(catalog, tree, lastGood).map { "${it.path}: ${it.message}" }

    override fun eventProblems(tree: Json, event: Json, drawn: Json) =
        OuroScreenRules.screenEventProblems(catalog, OuroScreenRules.screenEventTree(tree, drawn, event["id"] as? String), event, drawn).map { "${it.path}: ${it.message}" }
}
