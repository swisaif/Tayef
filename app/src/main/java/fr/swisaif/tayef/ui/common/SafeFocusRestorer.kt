package fr.swisaif.tayef.ui.common

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusProperties
import androidx.compose.ui.focus.FocusPropertiesModifierNode
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusRequesterModifierNode
import androidx.compose.ui.focus.restoreFocusedChild
import androidx.compose.ui.focus.saveFocusedChild
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo

/**
 * Redonne le focus à l'élément qui l'avait en dernier quand on revient dans une liste.
 *
 * Remplace `Modifier.focusRestorer()` de Compose 1.7 : celui-ci épingle l'élément focalisé à la
 * sortie, puis le relâche à l'entrée. Si l'élément disparaît entre-temps (catégorie survolée qui
 * change le contenu de la liste, actualisation du catalogue), la bibliothèque lève
 * « Release should only be called once » et l'application se ferme (constaté sur Xiaomi Box).
 *
 * Ici rien n'est épinglé : si l'élément n'est plus composé, le focus suit la recherche habituelle.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.safeFocusRestorer(): Modifier = this then SafeFocusRestorerElement

private object SafeFocusRestorerElement : ModifierNodeElement<SafeFocusRestorerNode>() {
    override fun create() = SafeFocusRestorerNode()

    override fun update(node: SafeFocusRestorerNode) = Unit

    override fun hashCode() = "safeFocusRestorer".hashCode()

    override fun equals(other: Any?) = other === this

    override fun InspectorInfo.inspectableProperties() {
        name = "safeFocusRestorer"
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private class SafeFocusRestorerNode :
    Modifier.Node(),
    FocusPropertiesModifierNode,
    FocusRequesterModifierNode {

    private val onExit: (FocusDirection) -> FocusRequester = {
        saveFocusedChild()
        FocusRequester.Default
    }

    private val onEnter: (FocusDirection) -> FocusRequester = {
        if (restoreFocusedChild()) FocusRequester.Cancel else FocusRequester.Default
    }

    override fun applyFocusProperties(focusProperties: FocusProperties) {
        focusProperties.enter = onEnter
        focusProperties.exit = onExit
    }
}
