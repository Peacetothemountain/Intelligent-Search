package com.pixel.intelligentsearch.feature.tabs.gallery

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/*
 * What Gallery keeps between visits: the look that is on, the one before it (the lasting undo), the saved looks and
 * the bar's row in the full preview. One small JSON value in the app's settings ([SettingsManager.GALLERY_LOOKS]),
 * replaced whole on every change, so it is in the app's encrypted backups with the rest. Anything that can't be read
 * leaves Gallery as it starts on a new phone.
 */

/** Gallery's lasting state, as written to and read from [GalleryDisk]. */
internal class GalleryKept(
    /** Null when the stored one couldn't be read; the person's design as the settings have it is on then. */
    val current: Look?,
    val before: Look?,
    val saved: List<Look>,
    val seq: Int,
    val row: Int,
    /** The look of the week and the week it was picked for ("2026-W47" to "meadow"). */
    val hero: Pair<String, String>? = null,
    /** Every setting a look touches as it was before [before] was replaced: what Undo and the Before tile put back. */
    val undoTo: Look? = null,
    /**
     * Whether one or more stored entries couldn't be read (a damaged entry): the valid entries are kept, the raw
     * payload is quarantined out of band, and future saves proceed cleanly instead of freezing persistence.
     */
    val partial: Boolean = false
)

internal object GalleryDisk {
    private const val VERSION = SettingsManager.GALLERY_LOOKS_VERSION
    /** The stored value as it is, to tell whether something else (a restore) has replaced it. */
    fun raw(prefs: SharedPreferences): String = prefs[SettingsManager.GALLERY_LOOKS]

    /** What [kept] is stored as. */
    fun json(kept: GalleryKept): String =
        JSONObject().apply {
            put("version", VERSION)
            kept.current?.let { put("current", it.toJson()) }
            kept.before?.let { put("before", it.toJson()) }
            put("saved", JSONArray().apply { kept.saved.forEach { put(it.toJson()) } })
            put("seq", kept.seq)
            put("row", kept.row)
            kept.hero?.let { (week, id) -> put("heroWeek", week); put("hero", id) }
            kept.undoTo?.let { put("undoTo", it.toJson()) }
        }.toString()

    /** Stores [json] (made by [json]). */
    fun put(prefs: SharedPreferences, json: String) {
        prefs.edit { put(SettingsManager.GALLERY_LOOKS, json) }
    }

    /** Copies a damaged stored payload aside once in no-backup storage so cleaning bad entries never loses raw data. */
    fun quarantineDamaged(context: Context, raw: String) {
        if (raw.isBlank()) return
        runCatching {
            val file = File(context.noBackupFilesDir, "gallery_looks.damaged.json")
            if (!file.exists()) file.writeText(raw)
        }
    }

    /** Whether what is stored was written by a newer schema version than this build understands. */
    fun isNewerVersion(prefs: SharedPreferences): Boolean = runCatching {
        val raw = prefs[SettingsManager.GALLERY_LOOKS]
        if (raw.isBlank()) return false
        JSONObject(raw).optInt("version", 0) > VERSION
    }.getOrDefault(false)

    /**
     * What is stored, or null when nothing is or none of it can be read (another format, a newer version's). Each look
     * is read on its own, so one that can't be read (a built-in look or a value a newer version added) costs only that
     * look, and [GalleryKept.partial] says some were left out.
     */
    fun read(prefs: SharedPreferences): GalleryKept? = runCatching {
        val o = JSONObject(prefs[SettingsManager.GALLERY_LOOKS])
        if (o.optInt("version") != VERSION) return null
        var partial = false
        fun JSONObject.look(): Look? = runCatching { toLook() }.getOrNull().also { if (it == null) partial = true }
        val stored = o.optJSONArray("saved")
        val saved = if (stored == null) emptyList() else List(stored.length()) { stored.optJSONObject(it)?.look() }
            .also { looks -> if (looks.any { it == null }) partial = true }
            .filterNotNull()
            .take(MAX_SAVED_LOOKS)
        GalleryKept(
            current = o.optJSONObject("current")?.look(),
            before = o.optJSONObject("before")?.look(),
            saved = saved,
            seq = o.optInt("seq", 2).coerceAtLeast(0),
            row = o.optInt("row", 5).coerceIn(0, 5),
            hero = o.optString("heroWeek").ifEmpty { null }?.let { w -> o.optString("hero").ifEmpty { null }?.let { w to it } },
            undoTo = o.optJSONObject("undoTo")?.look(),
            partial = partial
        )
    }.getOrNull()

    private fun StyleSpec.toJson() = JSONObject().apply {
        subtheme?.let { put("subtheme", it) }
        gIcon?.let { put("gIcon", it) }
        hue?.let { put("hue", it) }
        saturation?.let { put("saturation", it) }
        lightness?.let { put("lightness", it) }
        colorOpacity?.let { put("colorOpacity", it) }
        transparency?.let { put("transparency", it) }
        outline?.let { put("outline", it) }
        corner?.let { put("corner", it) }
        lockBlack?.let { put("lockBlack", it) }
        lockedPill?.let { put("lockedPill", it) }
    }

    private fun JSONObject.toStyle(): StyleSpec {
        fun int(k: String) = if (has(k)) getInt(k) else null
        return StyleSpec(
            subtheme = optString("subtheme").ifEmpty { null }, gIcon = optString("gIcon").ifEmpty { null },
            hue = int("hue")?.coerceIn(0, 360),
            saturation = int("saturation")?.coerceIn(0, 100),
            lightness = int("lightness")?.coerceIn(0, 100),
            colorOpacity = int("colorOpacity")?.coerceIn(0, 100),
            transparency = int("transparency")?.coerceIn(0, 100),
            outline = int("outline")?.coerceIn(0, 12),
            corner = int("corner")?.coerceIn(0, 40),
            lockBlack = if (has("lockBlack")) getBoolean("lockBlack") else null,
            lockedPill = int("lockedPill")?.let { it or 0xFF000000.toInt() }
        )
    }

    /** A built-in look by its id alone (its words and values come from this build); any other look in full. */
    private fun Look.toJson(): JSONObject {
        val builtin = if (origin == Origin.BuiltIn) BUILT_IN_LOOKS.firstOrNull { it.id == id } else null
        if (builtin != null) {
            return JSONObject().put("ref", id).apply {
                if (hero != builtin.hero) put("hero", hero.name)
            }
        }
        val q = search
        return JSONObject().apply {
            put("id", id); put("name", name); put("desc", desc); put("dyn", dyn); put("hero", hero.name)
            put("tags", JSONArray(tags.toList()))
            put("system", system.toJson()); put("material", material.toJson())
            put("search", JSONObject().apply {
                put("theme", q.theme.name); put("wallpaper", q.wallpaper); put("blur", q.blur); put("transparency", q.transparency)
                put("pillOpacity", q.pillOpacity); put("stars", q.stars); q.clock?.let { put("clock", it) }
                q.appTheme?.let { put("appTheme", it) }
            })
            season?.let { put("season", it.name) }
            note?.let { put("note", it) }
            put("origin", origin.name)
            base?.let { put("base", it) }
        }
    }

    private fun JSONObject.toLook(): Look {
        if (has("ref")) {
            val base = BUILT_IN_LOOKS.first { it.id == getString("ref") }
            val heroOverride = if (has("hero")) Design.entries.firstOrNull { it.name == optString("hero") } else null
            return if (heroOverride != null && heroOverride != base.hero) base.copy(hero = heroOverride) else base
        }
        val q = getJSONObject("search")
        return Look(
            id = getString("id"), name = getString("name"), desc = optString("desc"), dyn = getBoolean("dyn"),
            hero = Design.valueOf(getString("hero")),
            tags = getJSONArray("tags").let { a -> List(a.length()) { a.getString(it) }.toSet() },
            system = getJSONObject("system").toStyle(), material = getJSONObject("material").toStyle(),
            search = SearchLook(
                theme = ThemeChoice.valueOf(q.getString("theme")), wallpaper = q.getBoolean("wallpaper"),
                blur = q.getInt("blur").coerceIn(0, 100),
                transparency = q.getInt("transparency").coerceIn(0, 100),
                pillOpacity = q.getInt("pillOpacity").coerceIn(0, 100),
                stars = q.getBoolean("stars"),
                clock = q.optString("clock").ifEmpty { null },
                appTheme = q.optString("appTheme").ifEmpty { null }
            ),
            season = optString("season").ifEmpty { null }?.let { Season.valueOf(it) },
            note = optString("note").ifEmpty { null },
            origin = Origin.valueOf(getString("origin")),
            base = optString("base").ifEmpty { null }
        )
    }
}
