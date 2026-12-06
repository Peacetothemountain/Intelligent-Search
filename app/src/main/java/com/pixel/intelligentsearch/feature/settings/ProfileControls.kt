package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.outlined.AccountCircle
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * The profile bar Application Search and Widget Customization share: a chip for each of Profile 1 to [count], its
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
 * The top bar's Reset to Saved State and Save Profile State buttons for [profile], each confirming what it did. [onReset]
 * puts the profile back to its saved state, [onSave] records its current state as that saved state.
 */
@Composable
internal fun ProfileStateActions(profile: Int, onReset: () -> Unit, onSave: () -> Unit) {
    SavedStateActions(
        onReset = onReset,
        onSave = onSave,
        resetMessage = "Profile $profile reset to its saved state.",
        saveMessage = "Profile $profile's reset point saved.",
        saveDescription = "Save Profile State"
    )
}

/** The top bar's Reset to Saved State and Save buttons any page with a saved state uses, each toasting its message. */
@Composable
internal fun SavedStateActions(
    onReset: () -> Unit,
    onSave: () -> Unit,
    resetMessage: String,
    saveMessage: String,
    saveDescription: String
) {
    val context = LocalContext.current
    IconButton(onClick = {
        onReset()
        Toast.makeText(context, resetMessage, Toast.LENGTH_SHORT).show()
    }) {
        Icon(Symbols.Outlined.RestartAlt, contentDescription = "Reset to Saved State")
    }
    IconButton(onClick = {
        onSave()
        Toast.makeText(context, saveMessage, Toast.LENGTH_SHORT).show()
    }) {
        Icon(Symbols.Outlined.Save, contentDescription = saveDescription)
    }
}
