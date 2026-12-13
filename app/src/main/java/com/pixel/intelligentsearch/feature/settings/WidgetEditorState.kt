package com.pixel.intelligentsearch.feature.settings

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import com.pixel.intelligentsearch.core.data.widget.WidgetDefaults
import com.pixel.intelligentsearch.core.data.widget.WidgetDesign
import com.pixel.intelligentsearch.core.data.widget.WidgetDesignSettings
import com.pixel.intelligentsearch.core.data.widget.WidgetProfileDesign
import com.pixel.intelligentsearch.core.data.widget.WidgetProfiles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.roundToInt
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** A read-write view of one field of a design draft held in [state], so the UI keeps binding to plain vars. */
internal fun <T> draftField(
    state: MutableState<WidgetDesignSettings>,
    get: (WidgetDesignSettings) -> T,
    set: (WidgetDesignSettings, T) -> WidgetDesignSettings
) = object : ReadWriteProperty<Any?, T> {
    override fun getValue(thisRef: Any?, property: KProperty<*>): T = get(state.value)
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        state.value = set(state.value, value)
    }
}

/** [value] rounded to the nearest whole number, as a slider value is saved. */
private fun whole(value: Float): Float = value.roundToInt().toFloat()

/**
 * The widget design drafts as plain properties: reading one reads the draft being edited, assigning one updates
 * it. Rebuilt when the user switches design, so [active] always points at that design's draft.
 */
@Stable
internal class WidgetDraftFields(active: MutableState<WidgetDesignSettings>, material: MutableState<WidgetDesignSettings>) {
    var subtheme by draftField(active, { it.subtheme }) { d, v -> d.copy(subtheme = v) }
    var materialGIconTheme by draftField(active, { it.gIconTheme }) { d, v -> d.copy(gIconTheme = v) }
    var customGIconColor by draftField(active, { it.elementColors.gIcon }) { d, v -> d.copy(elementColors = d.elementColors.copy(gIcon = v)) }
    var customMicColor by draftField(active, { it.elementColors.mic }) { d, v -> d.copy(elementColors = d.elementColors.copy(mic = v)) }
    var customShortcut1Color by draftField(active, { it.elementColors.shortcut1 }) { d, v -> d.copy(elementColors = d.elementColors.copy(shortcut1 = v)) }
    var customShortcut2Color by draftField(active, { it.elementColors.shortcut2 }) { d, v -> d.copy(elementColors = d.elementColors.copy(shortcut2 = v)) }
    var customShortcut3Color by draftField(active, { it.elementColors.shortcut3 }) { d, v -> d.copy(elementColors = d.elementColors.copy(shortcut3 = v)) }
    var customActionColor by draftField(active, { it.elementColors.action }) { d, v -> d.copy(elementColors = d.elementColors.copy(action = v)) }
    var customSyncColors by draftField(active, { it.syncColors }) { d, v -> d.copy(syncColors = v) }
    // The Color Studio sliders pass fractions, but a design is saved in whole numbers; the draft keeps whole numbers
    // too, so the preview shows the color the widget will draw once saved.
    var hue by draftField(active, { it.hue }) { d, v -> d.copy(hue = whole(v)) }
    var saturation by draftField(active, { it.saturation }) { d, v -> d.copy(saturation = whole(v)) }
    var lightness by draftField(active, { it.lightness }) { d, v -> d.copy(lightness = whole(v)) }
    var colorOpacity by draftField(active, { it.colorOpacity }) { d, v -> d.copy(colorOpacity = whole(v)) }
    var transparency by draftField(active, { it.transparency }) { d, v -> d.copy(transparency = whole(v)) }
    var showGIcon by draftField(active, { it.showGIcon }) { d, v -> d.copy(showGIcon = v) }
    var showDoodles by draftField(active, { it.showDoodles }) { d, v -> d.copy(showDoodles = v) }
    var showVoice by draftField(active, { it.showVoice }) { d, v -> d.copy(showVoice = v) }
    var shortcut1 by draftField(active, { it.shortcut1 }) { d, v -> d.copy(shortcut1 = v) }
    var shortcut2 by draftField(active, { it.shortcut2 }) { d, v -> d.copy(shortcut2 = v) }
    var shortcut3 by draftField(active, { it.shortcut3 }) { d, v -> d.copy(shortcut3 = v) }
    var slotOrderStr by draftField(active, { it.slotOrder }) { d, v -> d.copy(slotOrder = v) }
    var keepSystemG by draftField(active, { it.keepSystemG }) { d, v -> d.copy(keepSystemG = v) }
    var outlineThickness by draftField(active, { it.outlineThickness }) { d, v -> d.copy(outlineThickness = v) }
    var cornerRadius by draftField(active, { it.cornerRadius }) { d, v -> d.copy(cornerRadius = v) }
    // Material-only settings.
    var lockBlack by draftField(material, { it.lockBlack }) { d, v -> d.copy(lockBlack = v) }
    var lockedPillColor by draftField(material, { it.lockedPillColor }) { d, v -> d.copy(lockedPillColor = v or 0xFF000000.toInt()) }
    var actionIcon by draftField(material, { it.actionIcon }) { d, v -> d.copy(actionIcon = v) }
}

/** UI state the widget editor's sections share for as long as the screen is open: dialogs, sheets, drag state. */
@Stable
internal class WidgetEditorState(initialSlotItemHeightPx: Float) {
    val pendingCustomShortcutTypes = mutableStateMapOf<String, String>()
    val pendingCustomShortcutValues = mutableStateMapOf<String, String>()
    var showShortcutSheet by mutableStateOf(false)
    var showCustomUrlDialogFor by mutableStateOf<String?>(null)
    var showCustomAppDialogFor by mutableStateOf<String?>(null)
    var customInputValue by mutableStateOf("")
    var expandedDropdownFor by mutableStateOf<String?>(null)
    var showHexInput by mutableStateOf(false)
    var tempHexInput by mutableStateOf("")
    var showCustomHexDialog by mutableStateOf(false)
    var tempCustomHexInput by mutableStateOf("")
    var activeShortcutSlot by mutableIntStateOf(1)
    var draggingSlotKey by mutableStateOf<String?>(null)
    var slotItemHeightPx by mutableFloatStateOf(initialSlotItemHeightPx)
    var itemDragOffset by mutableFloatStateOf(0f)
    var selectedTabName by mutableStateOf("Appearance")
}

private val WidgetDraftJson = Json { ignoreUnknownKeys = true }
private const val PAIR_SEP = "\u0000"

/**
 * Persists a single [WidgetDesignSettings] draft across configuration changes and process death by reusing
 * [WidgetProfiles]'s JSON representation.
 */
internal fun widgetDesignSettingsSaver(
    design: WidgetDesign,
    defaults: WidgetDefaults
): Saver<WidgetDesignSettings, String> = Saver(
    save = { settings -> WidgetProfiles.valuesOf(design, settings).toString() },
    restore = { raw ->
        val json = runCatching { WidgetDraftJson.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        json?.let { WidgetProfiles.settingsFrom(design, it, defaults) }
    }
)

/** Decodes a serialized [WidgetProfileDesign] written by [WidgetProfiles.encode]. */
internal fun decodeWidgetProfileDesign(
    raw: String,
    defaults: WidgetDefaults
): WidgetProfileDesign? {
    val json = runCatching { WidgetDraftJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    val designName = (json["design"] as? JsonPrimitive)?.contentOrNull ?: return null
    val design = WidgetDesign.entries.firstOrNull { it.name == designName } ?: return null
    val systemObj = json[WidgetDesign.SYSTEM.name] as? JsonObject ?: return null
    val materialObj = json[WidgetDesign.MATERIAL.name] as? JsonObject ?: return null
    return WidgetProfileDesign(
        design = design,
        system = WidgetProfiles.settingsFrom(WidgetDesign.SYSTEM, systemObj, defaults),
        material = WidgetProfiles.settingsFrom(WidgetDesign.MATERIAL, materialObj, defaults)
    )
}

/**
 * Persists unsaved edits made on inactive widget profiles ([WidgetProfileDesign] map) across process death.
 */
internal fun leftProfilesSaver(
    defaults: WidgetDefaults
): Saver<SnapshotStateMap<Int, WidgetProfileDesign>, ArrayList<String>> = Saver(
    save = { map ->
        ArrayList<String>(map.size).apply {
            for ((id, profileDesign) in map) {
                add("$id|${WidgetProfiles.encode(profileDesign)}")
            }
        }
    },
    restore = { encoded ->
        mutableStateMapOf<Int, WidgetProfileDesign>().apply {
            for (entry in encoded) {
                val sep = entry.indexOf('|')
                if (sep <= 0) continue
                val id = entry.substring(0, sep).toIntOrNull() ?: continue
                val decoded = decodeWidgetProfileDesign(entry.substring(sep + 1), defaults) ?: continue
                put(id, decoded)
            }
        }
    }
)

/**
 * Persists [WidgetEditorState] UI selections and pending custom shortcut overrides across process death.
 */
internal fun widgetEditorStateSaver(
    initialSlotItemHeightPx: Float
): Saver<WidgetEditorState, Any> = listSaver(
    save = { state ->
        listOf(
            state.selectedTabName,
            state.tempHexInput,
            state.tempCustomHexInput,
            state.customInputValue,
            state.activeShortcutSlot,
            ArrayList(state.pendingCustomShortcutTypes.entries.map { "${it.key}$PAIR_SEP${it.value}" }),
            ArrayList(state.pendingCustomShortcutValues.entries.map { "${it.key}$PAIR_SEP${it.value}" })
        )
    },
    restore = { saved ->
        WidgetEditorState(initialSlotItemHeightPx).apply {
            val rawTab = saved.getOrNull(0) as? String ?: "Appearance"
            selectedTabName = if (rawTab == "Color Studio") "Colors" else rawTab
            tempHexInput = saved.getOrNull(1) as? String ?: ""
            tempCustomHexInput = saved.getOrNull(2) as? String ?: ""
            customInputValue = saved.getOrNull(3) as? String ?: ""
            activeShortcutSlot = (saved.getOrNull(4) as? Int) ?: 1
            @Suppress("UNCHECKED_CAST")
            (saved.getOrNull(5) as? List<String>).orEmpty().forEach { entry ->
                val idx = entry.indexOf(PAIR_SEP)
                if (idx > 0) pendingCustomShortcutTypes[entry.substring(0, idx)] = entry.substring(idx + 1)
            }
            @Suppress("UNCHECKED_CAST")
            (saved.getOrNull(6) as? List<String>).orEmpty().forEach { entry ->
                val idx = entry.indexOf(PAIR_SEP)
                if (idx > 0) pendingCustomShortcutValues[entry.substring(0, idx)] = entry.substring(idx + 1)
            }
        }
    }
)

/**
 * The element being colored by the Custom G style's sliders, and their Hue, Saturation and Brightness (HSV, 0..360 and
 * 0..100); starts over when the user switches design.
 */
@Stable
internal class WidgetColorSelection {
    var activeCustomColorTarget by mutableStateOf("g_icon")
    var customIconHue by mutableFloatStateOf(0f)
    var customIconSat by mutableFloatStateOf(100f)
    var customIconVal by mutableFloatStateOf(100f)

    /** The color the sliders are on: the one they last picked or were put on, null before either. */
    private var shown: Int? = null

    /**
     * Puts the sliders on [color], the color of the element being edited, unless they are already on it. A color set
     * anywhere but the sliders (another element, another profile, Reset, the hex field) moves them, so they never show
     * one color while the next touch picks from another. A color they picked themselves leaves them exactly where
     * they are: it holds only whole steps of 1/255, and a grey or black has no hue (or black no saturation) to give
     * back. A grey keeps the hue the sliders had.
     */
    fun show(color: Int) {
        if (color == shown) return
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(color, hsv)
        if (hsv[1] > 0f && hsv[2] > 0f) customIconHue = hsv[0]
        customIconSat = hsv[1] * 100f
        customIconVal = hsv[2] * 100f
        shown = color
    }

    /** Moves the sliders to [hue], [saturation] and [brightness] and gives the opaque color they pick there. */
    fun pick(hue: Float = customIconHue, saturation: Float = customIconSat, brightness: Float = customIconVal): Int {
        customIconHue = hue
        customIconSat = saturation
        customIconVal = brightness
        val color = android.graphics.Color.HSVToColor(
            floatArrayOf(hue, (saturation / 100f).coerceIn(0f, 1f), (brightness / 100f).coerceIn(0f, 1f))
        )
        shown = color
        return color
    }
}
