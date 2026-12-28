package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * The profile bar the quick app panel and Widget Customization share: a chip for each of Profile 1 to [count], its
 * outlined icon filled while it's the [selected] one.
 */
@Composable
internal fun ProfileSelector(count: Int, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    ShellSelector(
        options = (1..count).toList(),
        selected = selected,
        onSelect = onSelect,
        modifier = modifier,
        itemHeight = 60.dp,
        // Material 3 1.5 Connected Button Group: outer rounded ends, 8dp inner corners, 2dp gap, chosen profile as pill.
        gap = androidx.compose.material3.ButtonGroupDefaults.ConnectedSpaceBetween,
        contentPadding = 0.dp,
        indicatorShape = RoundedCornerShape(percent = 50),
        unselectedBorder = FilterChipDefaults.filterChipBorder(enabled = true, selected = false),
        connected = true
    ) { id, isSelected ->
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 2.dp)
        ) {
            Icon(
                if (isSelected) Symbols.Filled.AccountCircle else Symbols.Outlined.AccountCircle,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(2.dp))
            // Where "Profile 2" doesn't fit on one line (large text, a narrow screen) the chip shows just the number:
            // the chip is one line tall, and a second line under "Profile" was cut off.
            OneLineLabel(
                "Profile $id",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                shortText = "$id",
                shortWhenWrapped = true
            )
        }
    }
}

/**
 * Compact profile selector pill embedded in the pinned Widget Live Preview card header, replacing the tall
 * 5-chip strip above the tabs so the preview remains pinned without crowding smaller screens.
 */
@Composable
internal fun CompactProfileSelectorPill(
    count: Int,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    dirtyProfiles: Set<Int> = emptySet()
) {
    var expanded by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(percent = 50)
    val scheme = MaterialTheme.colorScheme
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .heightIn(min = 44.dp)
                .clip(shape)
                .background(scheme.secondaryContainer.copy(alpha = 0.85f))
                .border(1.dp, scheme.outlineVariant.copy(alpha = 0.45f), shape)
                .bouncyClickable(shape = shape) { expanded = true }
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag("widget_profile_pill"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Symbols.Filled.AccountCircle,
                contentDescription = null,
                tint = scheme.onSecondaryContainer,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "Profile $selected",
                style = MaterialTheme.typography.labelLarge,
                autoSize = oneLineAutoSize(MaterialTheme.typography.labelLarge),
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSecondaryContainer,
                maxLines = 1,
                softWrap = false
            )
            if (selected in dirtyProfiles) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(scheme.primary)
                )
            }
            Icon(
                imageVector = if (expanded) Symbols.Filled.ArrowDropUp else Symbols.Filled.ArrowDropDown,
                contentDescription = "Switch widget profile",
                tint = scheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp)
            )
        }

        DropdownMenuPopup(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.verticalScroll(rememberScrollState()),
            properties = com.pixel.intelligentsearch.core.ui.rememberBlurredPopupProperties()
        ) {
            DropdownMenuGroup(
                shapes = MenuDefaults.groupShape(0, 1),
                containerColor = com.pixel.intelligentsearch.core.ui.MenuStyle.containerColor(),
                border = com.pixel.intelligentsearch.core.ui.MenuStyle.border()
            ) {
                for (id in 1..count) {
                    val isSelected = id == selected
                    val isDirty = id in dirtyProfiles
                    val leading: @Composable () -> Unit = {
                        Icon(
                            imageVector = if (isSelected) Symbols.Filled.AccountCircle else Symbols.Outlined.AccountCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    SelectableDropdownMenuItem(
                        selected = isSelected,
                        onClick = {
                            expanded = false
                            onSelect(id)
                        },
                        text = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Profile $id",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                )
                                if (isDirty) {
                                    Text(
                                        text = "Unsaved",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.primary
                                    )
                                }
                            }
                        },
                        shapes = MenuDefaults.itemShape(id - 1, count),
                        colors = MenuDefaults.selectableItemColors(),
                        leadingIcon = leading,
                        selectedLeadingIcon = leading,
                        trailingContent = if (isSelected) {
                            {
                                Icon(
                                    imageVector = Symbols.Filled.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else null
                    )
                }
            }
        }
    }
}

/**
 * The top bar's Reset to Saved State and Save Profile State buttons for [profile], each confirming what it did. [onReset]
 * puts the profile back to its saved state, [onSave] records its current state as that saved state.
 */
@Composable
internal fun ProfileStateActions(
    profile: Int,
    onReset: () -> Unit,
    onSave: () -> Unit,
    enabled: Boolean = true
) {
    SavedStateActions(
        onReset = onReset,
        onSave = onSave,
        resetMessage = "Profile $profile reset to its saved state.",
        saveMessage = "Profile $profile's reset point saved.",
        saveDescription = "Save profile state",
        enabled = enabled
    )
}

/** The top bar's Reset to Saved State and Save buttons any page with a saved state uses, each toasting its message. */
@Composable
internal fun SavedStateActions(
    onReset: () -> Unit,
    onSave: () -> Unit,
    resetMessage: String,
    saveMessage: String,
    saveDescription: String,
    enabled: Boolean = true
) {
    val context = LocalContext.current
    IconButton(enabled = enabled, onClick = {
        onReset()
        Toast.makeText(context, resetMessage, Toast.LENGTH_SHORT).show()
    }) {
        Icon(Symbols.Outlined.RestartAlt, contentDescription = "Reset to saved state")
    }
    IconButton(enabled = enabled, onClick = {
        onSave()
        Toast.makeText(context, saveMessage, Toast.LENGTH_SHORT).show()
    }) {
        Icon(Symbols.Outlined.Save, contentDescription = saveDescription)
    }
}
