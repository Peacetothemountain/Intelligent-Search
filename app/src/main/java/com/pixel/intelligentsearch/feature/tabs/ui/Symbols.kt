package com.pixel.intelligentsearch.feature.tabs.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.ui.symbols.Symbols as CoreSymbols

/**
 * The icons Gallery and Wellbeing use, in the one style the whole preview draws: Material Symbols Rounded at weight 400,
 * as Settings and the pill draw theirs (Intelligent Search's Symbols.kt, Android 17's own Settings). Outlined unless
 * the name says filled. Icons already in [CoreSymbols] delegate directly to avoid duplicate SVG path strings and caches;
 * tab-only icons are built on first access without `by lazy` wrapper overhead.
 *
 * Gallery's drawn search page keeps the glyphs Intelligent Search's search page itself draws (GallerySearchPage).
 */
internal object Symbols {
    val ArrowBack: ImageVector get() = CoreSymbols.AutoMirrored.Outlined.ArrowBack
    val ArrowForward: ImageVector get() = CoreSymbols.AutoMirrored.Filled.ArrowForward

    /** Material Symbols Rounded "arrow_upward". */
    val ArrowUpward: ImageVector
        get() = _arrowUpward ?: symbol("ArrowUpward", "M440-647 244-451q-12 12-28 11.5T188-452q-11-12-11.5-28t11.5-28l264-264q6-6 13-8.5t15-2.5q8 0 15 2.5t13 8.5l264 264q11 11 11 27.5T772-452q-12 12-28.5 12T715-452L520-647v447q0 17-11.5 28.5T480-160q-17 0-28.5-11.5T440-200v-447Z").also { _arrowUpward = it }
    private var _arrowUpward: ImageVector? = null

    /** Material Symbols Rounded "arrow_downward". */
    val ArrowDownward: ImageVector
        get() = _arrowDownward ?: symbol("ArrowDownward", "M440-313v-447q0-17 11.5-28.5T480-800q17 0 28.5 11.5T520-760v447l196-196q12-12 28-11.5t28 12.5q11 12 11.5 28T772-452L508-188q-6 6-13 8.5t-15 2.5q-8 0-15-2.5t-13-8.5L188-452q-11-11-11-27.5t11-28.5q12-12 28.5-12t28.5 12l195 195Z").also { _arrowDownward = it }
    private var _arrowDownward: ImageVector? = null

    val AutoAwesome: ImageVector get() = CoreSymbols.Outlined.AutoAwesome

    /** Material Symbols Rounded "bedtime". */
    val Bedtime: ImageVector
        get() = _bedtime ?: symbol("Bedtime", "M484-80q-84 0-157.5-32t-128-86.5Q144-253 112-326.5T80-484q0-128 72-232t193-146q22-8 41 5.5t18 36.5q-3 85 27 162t90 137q60 60 137 90t162 27q26-1 38.5 17.5T863-345q-44 120-147.5 192.5T484-80Zm0-80q88 0 163-44t118-121q-86-8-163-43.5T464-465q-61-61-97-138t-43-163q-77 43-120.5 118.5T160-484q0 135 94.5 229.5T484-160Zm-20-305Z").also { _bedtime = it }
    private var _bedtime: ImageVector? = null

    val Bookmark: ImageVector get() = CoreSymbols.Outlined.BookmarkBorder
    val BookmarkFilled: ImageVector get() = CoreSymbols.Filled.Bookmark

    /** Material Symbols Rounded "bookmark_add". */
    val BookmarkAdd: ImageVector
        get() = _bookmarkAdd ?: symbol("BookmarkAdd", "m480-240-168 72q-40 17-76-6.5T200-241v-519q0-33 23.5-56.5T280-840h200q17 0 28.5 11.5T520-800q0 17-11.5 28.5T480-760H280v518l200-86 200 86v-238q0-17 11.5-28.5T720-520q17 0 28.5 11.5T760-480v239q0 43-36 66.5t-76 6.5l-168-72Zm0-520H280h240-40Zm200 80h-40q-17 0-28.5-11.5T600-720q0-17 11.5-28.5T640-760h40v-40q0-17 11.5-28.5T720-840q17 0 28.5 11.5T760-800v40h40q17 0 28.5 11.5T840-720q0 17-11.5 28.5T800-680h-40v40q0 17-11.5 28.5T720-600q-17 0-28.5-11.5T680-640v-40Z").also { _bookmarkAdd = it }
    private var _bookmarkAdd: ImageVector? = null

    /** Material Symbols Rounded "bookmarks". */
    val Bookmarks: ImageVector
        get() = _bookmarks ?: symbol("Bookmarks", "m400-200-182 91q-20 10-39-1.5T160-145v-495q0-33 23.5-56.5T240-720h320q33 0 56.5 23.5T640-640v495q0 23-19 34.5t-39 1.5l-182-91Zm-160-1 122-66q18-10 38-10t38 10l122 66v-439H240v439Zm491.5-50.5Q720-263 720-280v-520H320q-17 0-28.5-11.5T280-840q0-17 11.5-28.5T320-880h400q33 0 56.5 23.5T800-800v520q0 17-11.5 28.5T760-240q-17 0-28.5-11.5ZM240-640h320-320Z").also { _bookmarks = it }
    private var _bookmarks: ImageVector? = null

    val CalendarMonth: ImageVector get() = CoreSymbols.Outlined.CalendarMonth
    val Check: ImageVector get() = CoreSymbols.Outlined.Check

    val ChevronLeft: ImageVector get() = CoreSymbols.Outlined.ChevronLeft

    val ChevronRight: ImageVector get() = CoreSymbols.AutoMirrored.Outlined.KeyboardArrowRight
    val Close: ImageVector get() = CoreSymbols.Outlined.Close
    val ContentCopy: ImageVector get() = CoreSymbols.Outlined.ContentCopy
    val Contrast: ImageVector get() = CoreSymbols.Outlined.Contrast
    val DarkMode: ImageVector get() = CoreSymbols.Outlined.DarkMode
    val Delete: ImageVector get() = CoreSymbols.Outlined.Delete
    val DragHandle: ImageVector get() = CoreSymbols.Outlined.DragHandle
    val Edit: ImageVector get() = CoreSymbols.Outlined.Edit
    val History: ImageVector get() = CoreSymbols.Outlined.History

    /** Material Symbols Rounded "hourglass_top", filled. */
    val HourglassTop: ImageVector
        get() = _hourglassTop ?: symbol("HourglassTop", "M320-160h320v-120q0-66-47-113t-113-47q-66 0-113 47t-47 113v120ZM200-80q-17 0-28.5-11.5T160-120q0-17 11.5-28.5T200-160h40v-120q0-61 28.5-114.5T348-480q-51-32-79.5-85.5T240-680v-120h-40q-17 0-28.5-11.5T160-840q0-17 11.5-28.5T200-880h560q17 0 28.5 11.5T800-840q0 17-11.5 28.5T760-800h-40v120q0 61-28.5 114.5T612-480q51 32 79.5 85.5T720-280v120h40q17 0 28.5 11.5T800-120q0 17-11.5 28.5T760-80H200Z").also { _hourglassTop = it }
    private var _hourglassTop: ImageVector? = null

    val Info: ImageVector get() = CoreSymbols.Outlined.Info

    /** Material Symbols Rounded "ios_share". */
    val IosShare: ImageVector
        get() = _iosShare ?: symbol("IosShare", "M240-80q-33 0-56.5-23.5T160-160v-400q0-33 23.5-56.5T240-640h80q17 0 28.5 11.5T360-600q0 17-11.5 28.5T320-560h-80v400h480v-400h-80q-17 0-28.5-11.5T600-600q0-17 11.5-28.5T640-640h80q33 0 56.5 23.5T800-560v400q0 33-23.5 56.5T720-80H240Zm211.5-251.5Q440-343 440-360v-407l-36 36q-12 12-28 11.5T348-732q-11-12-11.5-28t11.5-28l104-104q6-6 13-8.5t15-2.5q8 0 15 2.5t13 8.5l104 104q11 11 11 27.5T612-732q-12 12-28.5 12T555-732l-35-35v407q0 17-11.5 28.5T480-320q-17 0-28.5-11.5Z").also { _iosShare = it }
    private var _iosShare: ImageVector? = null

    val LightMode: ImageVector get() = CoreSymbols.Outlined.LightMode
    val Lock: ImageVector get() = CoreSymbols.Outlined.Lock

    val MoreVert: ImageVector get() = CoreSymbols.Outlined.MoreVert

    val Notifications: ImageVector get() = CoreSymbols.Outlined.Notifications

    val OpenInNew: ImageVector get() = CoreSymbols.AutoMirrored.Outlined.OpenInNew

    /** Material Symbols Rounded "radio_button_checked". */
    val RadioButtonChecked: ImageVector
        get() = _radioButtonChecked ?: symbol("RadioButtonChecked", "M621.5-338.5Q680-397 680-480t-58.5-141.5Q563-680 480-680t-141.5 58.5Q280-563 280-480t58.5 141.5Q397-280 480-280t141.5-58.5ZM480-80q-83 0-156-31.5T197-197q-54-54-85.5-127T80-480q0-83 31.5-156T197-763q54-54 127-85.5T480-880q83 0 156 31.5T763-763q54 54 85.5 127T880-480q0 83-31.5 156T763-197q-54 54-127 85.5T480-80Zm0-80q134 0 227-93t93-227q0-134-93-227t-227-93q-134 0-227 93t-93 227q0 134 93 227t227 93Z").also { _radioButtonChecked = it }
    private var _radioButtonChecked: ImageVector? = null

    /** Material Symbols Rounded "radio_button_unchecked". */
    val RadioButtonUnchecked: ImageVector
        get() = _radioButtonUnchecked ?: symbol("RadioButtonUnchecked", "M480-80q-83 0-156-31.5T197-197q-54-54-85.5-127T80-480q0-83 31.5-156T197-763q54-54 127-85.5T480-880q83 0 156 31.5T763-763q54 54 85.5 127T880-480q0 83-31.5 156T763-197q-54 54-127 85.5T480-80Zm0-80q134 0 227-93t93-227q0-134-93-227t-227-93q-134 0-227 93t-93 227q0 134 93 227t227 93Z").also { _radioButtonUnchecked = it }
    private var _radioButtonUnchecked: ImageVector? = null

    /** Material Symbols Rounded "swap_horiz". */
    val SwapHoriz: ImageVector
        get() = _swapHoriz ?: symbol("SwapHoriz", "m233-320 75 75q11 11 11 27.5T308-189q-12 12-28.5 12T251-189L108-332q-6-6-8.5-13T97-360q0-8 2.5-15t8.5-13l144-144q12-12 28-11.5t28 12.5q11 12 11.5 28T308-475l-75 75h247q17 0 28.5 11.5T520-360q0 17-11.5 28.5T480-320H233Zm494-240H480q-17 0-28.5-11.5T440-600q0-17 11.5-28.5T480-640h247l-75-75q-11-11-11-27.5t11-28.5q12-12 28.5-12t28.5 12l143 143q6 6 8.5 13t2.5 15q0 8-2.5 15t-8.5 13L708-428q-12 12-28 11.5T652-429q-11-12-11.5-28t11.5-28l75-75Z").also { _swapHoriz = it }
    private var _swapHoriz: ImageVector? = null

    val Timer: ImageVector get() = CoreSymbols.Outlined.Timer
    val Tune: ImageVector get() = CoreSymbols.Outlined.Tune

    /** Material Symbols Rounded "undo". */
    val Undo: ImageVector
        get() = _undo ?: symbol("Undo", "M320-200q-17 0-28.5-11.5T280-240q0-17 11.5-28.5T320-280h244q63 0 109.5-40T720-420q0-60-46.5-100T564-560H312l76 76q11 11 11 28t-11 28q-11 11-28 11t-28-11L188-572q-6-6-8.5-13t-2.5-15q0-8 2.5-15t8.5-13l144-144q11-11 28-11t28 11q11 11 11 28t-11 28l-76 76h252q97 0 166.5 63T800-420q0 94-69.5 157T564-200H320Z").also { _undo = it }
    private var _undo: ImageVector? = null

    val Wallpaper: ImageVector get() = CoreSymbols.Outlined.Wallpaper
    val BlurOn: ImageVector get() = CoreSymbols.Outlined.BlurOn

    /** Material Symbols Rounded "self_improvement". */
    val SelfImprovement: ImageVector
        get() = _selfImprovement ?: symbol("SelfImprovement", "M272-160q-30 0-51-21t-21-51q0-21 12-39.5t32-26.5l156-62v-90q-48 55-108 87.5T162-322q-17 2-29.5-9.5T120-360q0-17 11-29t28-14q55-8 101-34t84-71l54-64q12-14 28-21t34-7h40q18 0 34 7t28 21l54 64q38 45 84 71t101 34q17 2 28 14t11 29q0 17-12.5 28.5T798-322q-70-8-130-40.5T560-450v90l156 62q20 8 32 26.5t12 39.5q0 30-21 51t-51 21H400v-20q0-26 17-43t43-17h120q9 0 14.5-5.5T600-260q0-9-5.5-14.5T580-280H460q-42 0-71 29t-29 71v20h-88Zm151.5-503.5Q400-687 400-720t23.5-56.5Q447-800 480-800t56.5 23.5Q560-753 560-720t-23.5 56.5Q513-640 480-640t-56.5-23.5Z").also { _selfImprovement = it }
    private var _selfImprovement: ImageVector? = null

    /** Material Symbols Rounded "eco, filled". */
    val EcoFilled: ImageVector
        get() = _ecoFilled ?: symbol("EcoFilled", "M450-80q-33 0-66.5-7.5T315-109q12-121 70-226t149-185q-110 56-190.5 148T231-162q-4-3-7.5-6.5L216-176q-47-47-71.5-105T120-402q0-68 27-130t75-110q70-70 173.5-98T675-760q26 1 48 11.5t39 27.5q17 17 27 39.5t12 48.5q6 180-21 281t-96 170q-49 49-109.5 75.5T450-80Z").also { _ecoFilled = it }
    private var _ecoFilled: ImageVector? = null

    /** Material Symbols Rounded "award_star, filled". */
    val AwardStarFilled: ImageVector
        get() = _awardStarFilled ?: symbol("AwardStarFilled", "m480-381 77 46q11 7 21.5-.5T586-356l-20-87 68-59q10-9 6-21.5T622-537l-89-7-35-83q-5-12-18-12t-18 12l-35 83-89 7q-14 1-18 13.5t6 21.5l68 59-20 87q-3 13 7.5 20.5t21.5.5l77-46ZM346-160H240q-33 0-56.5-23.5T160-240v-106l-77-78q-11-12-17-26.5T60-480q0-15 6-29.5T83-536l77-78v-106q0-33 23.5-56.5T240-800h106l78-77q12-11 26.5-17t29.5-6q15 0 29.5 6t26.5 17l78 77h106q33 0 56.5 23.5T800-720v106l77 78q11 12 17 26.5t6 29.5q0 15-6 29.5T877-424l-77 78v106q0 33-23.5 56.5T720-160H614l-78 77q-12 11-26.5 17T480-60q-15 0-29.5-6T424-83l-78-77Z").also { _awardStarFilled = it }
    private var _awardStarFilled: ImageVector? = null

    val ContentPaste: ImageVector get() = CoreSymbols.Outlined.ContentPaste

    /** Material Symbols Rounded "fullscreen". */
    val Fullscreen: ImageVector
        get() = _fullscreen ?: symbol("Fullscreen", "M200-200h80q17 0 28.5 11.5T320-160q0 17-11.5 28.5T280-120H160q-17 0-28.5-11.5T120-160v-120q0-17 11.5-28.5T160-320q17 0 28.5 11.5T200-280v80Zm560 0v-80q0-17 11.5-28.5T800-320q17 0 28.5 11.5T840-280v120q0 17-11.5 28.5T800-120H680q-17 0-28.5-11.5T640-160q0-17 11.5-28.5T680-200h80ZM200-760v80q0 17-11.5 28.5T160-640q-17 0-28.5-11.5T120-680v-120q0-17 11.5-28.5T160-840h120q17 0 28.5 11.5T320-800q0 17-11.5 28.5T280-760h-80Zm560 0h-80q-17 0-28.5-11.5T640-800q0-17 11.5-28.5T680-840h120q17 0 28.5 11.5T840-800v120q0 17-11.5 28.5T800-640q-17 0-28.5-11.5T760-680v-80Z").also { _fullscreen = it }
    private var _fullscreen: ImageVector? = null

    /** Material Symbols Rounded "touch_app". */
    val TouchApp: ImageVector
        get() = _touchApp ?: symbol("TouchApp", "M419-80q-28 0-52.5-12T325-126L124-381q-8-9-7-21.5t9-20.5q20-21 48-25t52 11l74 45v-328q0-17 11.5-28.5T340-760q17 0 29 11.5t12 28.5v400q0 23-20.5 34.5T320-286l-36-22 104 133q6 7 14 11t17 4h221q33 0 56.5-23.5T720-240v-160q0-17-11.5-28.5T680-440H501q-17 0-28.5-11.5T461-480q0-17 11.5-28.5T501-520h179q50 0 85 35t35 85v160q0 66-47 113T640-80H419Zm83-260Zm-23-260q-17 0-28.5-11.5T439-640q0-2 5-20 8-14 12-28.5t4-31.5q0-50-35-85t-85-35q-50 0-85 35t-35 85q0 17 4 31.5t12 28.5q3 5 4 10t1 10q0 17-11 28.5T202-600q-11 0-20.5-6T167-621q-13-22-20-47t-7-52q0-83 58.5-141.5T340-920q83 0 141.5 58.5T540-720q0 27-7 52t-20 47q-5 9-14 15t-20 6Z").also { _touchApp = it }
    private var _touchApp: ImageVector? = null

    /** Material Symbols Rounded "swipe". */
    val Swipe: ImageVector
        get() = _swipe ?: symbol("Swipe", "M311-829q-81 31-147 89h86q13 0 21.5 8.5T280-710q0 13-8.5 21.5T250-680H120q-17 0-28.5-11.5T80-720v-130q0-13 8.5-21.5T110-880q13 0 21.5 8.5T140-850v51q72-59 159-90t181-31q94 0 181 31t159 90v-51q0-13 8.5-21.5T850-880q13 0 21.5 8.5T880-850v130q0 17-11.5 28.5T840-680H710q-13 0-21.5-8.5T680-710q0-13 8.5-21.5T710-740h86q-66-58-147-89t-169-31q-88 0-169 31ZM473-80q-24 0-46-9t-39-26L212-292q-11-11-11.5-27.5T211-348l3-3q16-16 37.5-21.5t42.5.5l66 19v-327q0-17 11.5-28.5T400-720q17 0 28.5 11.5T440-680v380q0 20-16 32t-35 7l-46-13 102 102q5 5 12.5 8.5T473-160h167q33 0 56.5-23.5T720-240v-160q0-17 11.5-28.5T760-440q17 0 28.5 11.5T800-400v160q0 66-47 113T640-80H473Zm75.5-468.5Q560-537 560-520v120q0 17-11.5 28.5T520-360q-17 0-28.5-11.5T480-400v-120q0-17 11.5-28.5T520-560q17 0 28.5 11.5Zm120 40Q680-497 680-480v80q0 17-11.5 28.5T640-360q-17 0-28.5-11.5T600-400v-80q0-17 11.5-28.5T640-520q17 0 28.5 11.5ZM571-280Z").also { _swipe = it }
    private var _swipe: ImageVector? = null

    /** Material Symbols Rounded "pin, filled". */
    val PinFilled: ImageVector
        get() = _pinFilled ?: symbol("PinFilled", "M160-160q-33 0-56.5-23.5T80-240v-480q0-33 23.5-56.5T160-800h640q33 0 56.5 23.5T880-720v480q0 33-23.5 56.5T800-160H160Zm139.5-206.5Q306-373 306-383v-191q0-11-7.5-18.5T280-600q-5 0-9.5 1.5T262-594l-45 32q-7 5-8.5 13t3.5 16q5 8 13.5 9.5T242-527l18-13v157q0 10 6.5 16.5T283-360q10 0 16.5-6.5ZM404-360h116q8 0 14-6t6-14q0-8-6-14t-14-6h-74l-2-2q21-20 34.5-34t21.5-22q18-18 27-36t9-38q0-29-22-48.5T458-600q-20 0-38 9.5T391-564q-5 7-1 15t12 11q8 3 16 0t14-9q5-5 11.5-8t14.5-3q15 0 24.5 8t9.5 20q0 11-4 20.5T470-486l-13 13-19 19-48 48q-2 2-6 14v12q0 8 6 14t14 6Zm276 0q36 0 58-20t22-52q0-18-10-32t-28-22v-2q14-8 22-20.5t8-29.5q0-27-21-44.5T678-600q-20 0-37 9.5T613-567q-5 7-1 14t12 11q8 3 16 .5t14-8.5q5-5 11-7.5t13-2.5q13 0 21.5 7.5T708-534q0 14-10 22t-26 8q-8 0-14 6t-6 14q0 8 6 14t14 6q20 0 32 8t12 22q0 13-11 22.5t-25 9.5q-12 0-20-4t-14-13q-5-7-12.5-9.5t-15.5.5q-9 4-13 11.5t0 15.5q11 20 30 30.5t45 10.5Z").also { _pinFilled = it }
    private var _pinFilled: ImageVector? = null

    /** Material Symbols Rounded "gesture". */
    val Gesture: ImageVector
        get() = _gesture ?: symbol("Gesture", "M554-120q-54 0-91-37t-37-89q0-76 61.5-137.5T641-460q-3-36-18-54.5T582-533q-30 0-65 25t-83 82q-78 93-114.5 121T241-277q-51 0-86-38t-35-92q0-54 23.5-110.5T223-653q19-26 28-44t9-29q0-7-2.5-10.5T250-740q-5 0-12 3t-15 11q-15 14-34.5 15T155-724q-15-16-15.5-37.5T155-797q24-21 48-32t47-11q46 0 78 32t32 80q0 29-15 64t-50 84q-38 54-56.5 95T220-413q0 17 5.5 26.5T241-377q10 0 17.5-5.5T286-409q13-14 31-34.5t44-50.5q63-75 114-107t107-32q67 0 110 45t49 123h49q21 0 35.5 14.5T840-415q0 21-14.5 35.5T790-365h-49q-8 112-58.5 178.5T554-120Zm2-100q32 0 54-36.5T640-358q-46 11-80 43.5T526-250q0 14 8 22t22 8Z").also { _gesture = it }
    private var _gesture: ImageVector? = null

    /** Material Symbols Rounded "unfold_more". */
    val UnfoldMore: ImageVector
        get() = _unfoldMore ?: symbol("UnfoldMore", "m480-236 93-93q12-12 29-12t29 12q12 12 12 29t-12 29L508-148q-6 6-13 8.5t-15 2.5q-8 0-15-2.5t-13-8.5L329-271q-12-12-12-29t12-29q12-12 29-12t29 12l93 93Zm0-484-93 93q-12 12-29 12t-29-12q-12-12-12-29t12-29l123-123q6-6 13-8.5t15-2.5q8 0 15 2.5t13 8.5l123 123q12 12 12 29t-12 29q-12 12-29 12t-29-12l-93-93Z").also { _unfoldMore = it }
    private var _unfoldMore: ImageVector? = null

    val PaletteFilled: ImageVector get() = CoreSymbols.Filled.Palette

    /** Material Symbols Rounded "light_mode, filled". */
    val LightModeFilled: ImageVector
        get() = _lightModeFilled ?: symbol("LightModeFilled", "M338.5-338.5Q280-397 280-480t58.5-141.5Q397-680 480-680t141.5 58.5Q680-563 680-480t-58.5 141.5Q563-280 480-280t-141.5-58.5ZM80-440q-17 0-28.5-11.5T40-480q0-17 11.5-28.5T80-520h80q17 0 28.5 11.5T200-480q0 17-11.5 28.5T160-440H80Zm720 0q-17 0-28.5-11.5T760-480q0-17 11.5-28.5T800-520h80q17 0 28.5 11.5T920-480q0 17-11.5 28.5T880-440h-80ZM451.5-771.5Q440-783 440-800v-80q0-17 11.5-28.5T480-920q17 0 28.5 11.5T520-880v80q0 17-11.5 28.5T480-760q-17 0-28.5-11.5Zm0 720Q440-63 440-80v-80q0-17 11.5-28.5T480-200q17 0 28.5 11.5T520-160v80q0 17-11.5 28.5T480-40q-17 0-28.5-11.5ZM226-678l-43-42q-12-11-11.5-28t11.5-29q12-12 29-12t28 12l42 43q11 12 11 28t-11 28q-11 12-27.5 11.5T226-678Zm494 495-42-43q-11-12-11-28.5t11-27.5q11-12 27.5-11.5T734-282l43 42q12 11 11.5 28T777-183q-12 12-29 12t-28-12Zm-42-495q-12-11-11.5-27.5T678-734l42-43q11-12 28-11.5t29 11.5q12 12 12 29t-12 28l-43 42q-12 11-28 11t-28-11ZM183-183q-12-12-12-29t12-28l43-42q12-11 28.5-11t27.5 11q12 11 11.5 27.5T282-226l-42 43q-11 12-28 11.5T183-183Z").also { _lightModeFilled = it }
    private var _lightModeFilled: ImageVector? = null

    /** Material Symbols Rounded "dark_mode, filled". */
    val DarkModeFilled: ImageVector
        get() = _darkModeFilled ?: symbol("DarkModeFilled", "M480-120q-151 0-255.5-104.5T120-480q0-138 90-239.5T440-838q13-2 23 3.5t16 14.5q6 9 6.5 21t-7.5 23q-17 26-25.5 55t-8.5 61q0 90 63 153t153 63q31 0 61.5-9t54.5-25q11-7 22.5-6.5T819-479q10 5 15.5 15t3.5 24q-14 138-117.5 229T480-120Z").also { _darkModeFilled = it }
    private var _darkModeFilled: ImageVector? = null

    /** Material Symbols Rounded "bookmark_add, filled". */
    val BookmarkAddFilled: ImageVector
        get() = _bookmarkAddFilled ?: symbol("BookmarkAddFilled", "M680-680h-40q-17 0-28.5-11.5T600-720q0-17 11.5-28.5T640-760h40v-40q0-17 11.5-28.5T720-840q17 0 28.5 11.5T760-800v40h40q17 0 28.5 11.5T840-720q0 17-11.5 28.5T800-680h-40v40q0 17-11.5 28.5T720-600q-17 0-28.5-11.5T680-640v-40ZM480-240l-168 72q-40 17-76-6.5T200-241v-519q0-33 23.5-56.5T280-840h225q18 0 27 16t1 33q-7 17-10 34t-3 37q0 72 45.5 127T680-524q12 2 21.5 2.5t18.5.5q17 0 28.5 10.5T760-484v243q0 43-36 66.5t-76 6.5l-168-72Z").also { _bookmarkAddFilled = it }
    private var _bookmarkAddFilled: ImageVector? = null

    val Add: ImageVector get() = CoreSymbols.Outlined.Add

    /** Material Symbols Rounded "remove". */
    val Remove: ImageVector
        get() = _remove ?: symbol("Remove", "M240-440q-17 0-28.5-11.5T200-480q0-17 11.5-28.5T240-520h480q17 0 28.5 11.5T760-480q0 17-11.5 28.5T720-440H240Z").also { _remove = it }
    private var _remove: ImageVector? = null

    val GridView: ImageVector get() = CoreSymbols.Outlined.Apps
    val ViewCarousel: ImageVector get() = CoreSymbols.Outlined.ViewCarousel
    val Search: ImageVector get() = CoreSymbols.Outlined.Search
    val Today: ImageVector get() = CoreSymbols.Outlined.Today
    val TaskAlt: ImageVector get() = CoreSymbols.Outlined.TaskAlt
    val Visibility: ImageVector get() = CoreSymbols.Outlined.Visibility

    /** Material Symbols Rounded "qr_code_2" style mark. */
    val QrCode: ImageVector
        get() = _qrCode ?: symbol("QrCode", "M120-520v-320h320v320H120Zm80-80h160v-160H200v160Zm-80 480v-320h320v320H120Zm80-80h160v-160H200v160Zm320-320v-320h320v320H520Zm80-80h160v-160H600v160Zm160 480v-80h80v80h-80ZM520-360v-80h80v80h-80Zm80 80v-80h80v80h-80Zm-80 80v-80h80v80h-80Zm80 80v-80h80v80h-80Zm80-80v-80h80v80h-80Zm0-160v-80h80v80h-80Zm80 80v-80h80v80h-80Z").also { _qrCode = it }
    private var _qrCode: ImageVector? = null
}

/** An icon from a Material Symbols path on Google's 960-unit grid (y from -960 to 0, moved down into view). */
internal fun symbol(name: String, path: String, autoMirror: Boolean = false): ImageVector =
    ImageVector.Builder(
        name = "Symbols.$name",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 960f,
        viewportHeight = 960f,
        autoMirror = autoMirror
    )
        .addGroup(translationY = 960f)
        .addPath(pathData = addPathNodes(path), fill = SolidColor(Color.Black))
        .clearGroup()
        .build()
