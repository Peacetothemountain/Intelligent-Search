package com.pixel.intelligentsearch.core.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalFocusManager

/**
 * For a field of several lines (a pasted code): a keyboard's Tab and Shift+Tab move on to the next or previous control
 * rather than type a tab character, so what follows the field can be reached. Its text never holds a tab.
 */
fun Modifier.tabMovesFocus(): Modifier = this then TabMovesFocusElement

private object TabMovesFocusElement : ModifierNodeElement<TabMovesFocusNode>() {
    override fun create(): TabMovesFocusNode = TabMovesFocusNode()
    override fun update(node: TabMovesFocusNode) = Unit
    override fun InspectorInfo.inspectableProperties() {
        name = "tabMovesFocus"
    }
    override fun hashCode(): Int = 0x54414246
    override fun equals(other: Any?): Boolean = other === this
}

private class TabMovesFocusNode : Modifier.Node(), KeyInputModifierNode, CompositionLocalConsumerModifierNode {
    override fun onPreKeyEvent(event: KeyEvent): Boolean {
        if (event.key != Key.Tab) return false
        if (event.type == KeyEventType.KeyDown) {
            currentValueOf(LocalFocusManager).moveFocus(
                if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next
            )
        }
        return true
    }

    override fun onKeyEvent(event: KeyEvent): Boolean = false
}
