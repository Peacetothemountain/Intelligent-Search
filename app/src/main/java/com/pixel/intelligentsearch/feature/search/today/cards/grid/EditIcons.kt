package com.pixel.intelligentsearch.feature.search.today.cards.grid

import androidx.compose.ui.graphics.vector.ImageVector
import com.pixel.intelligentsearch.core.ui.icons.icon

/*
 * The few Material icons Discover's edit mode draws that the app's icon set doesn't have yet, built the same way
 * (see the icon builder in core.ui.icons) from Google's Material Icons path data.
 *
 * NG Designs
 */

/** Edit mode's icons, each built the first time it is drawn. */
internal object EditIcons {
    val Add: ImageVector by lazy { icon("Filled.Add", "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z") }

    val ArrowUpward: ImageVector by lazy { icon("Filled.ArrowUpward", "M4,12l1.41,1.41L11,7.83V20h2V7.83l5.58,5.59L20,12l-8,-8 -8,8z") }

    val ArrowDownward: ImageVector by lazy { icon("Filled.ArrowDownward", "M20,12l-1.41,-1.41L13,16.17V4h-2v12.17l-5.58,-5.59L4,12l8,8 8,-8z") }

    val ZoomOutMap: ImageVector by lazy {
        icon("Filled.ZoomOutMap", "M15,3l2.3,2.3 -2.89,2.87 1.42,1.42L18.7,6.7 21,9V3zM3,9l2.3,-2.3 2.87,2.89 1.42,-1.42L6.7,5.3 9,3H3zM9,21l-2.3,-2.3 2.89,-2.87 -1.42,-1.42L5.3,17.3 3,15v6zM21,15l-2.3,2.3 -2.87,-2.89 -1.42,1.42 2.89,2.87L15,21h6z")
    }

    val CloseFullscreen: ImageVector by lazy {
        icon("Filled.CloseFullscreen", "M22,3.41l-5.29,5.29L20,12h-8V4l3.29,3.29L20.59,2L22,3.41zM3.41,22l5.29,-5.29L12,20v-8H4l3.29,3.29L2,20.59L3.41,22z")
    }

    val CropSquare: ImageVector by lazy {
        icon("Filled.CropSquare", "M18,4H6c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2zM18,18H6V6h12v12z")
    }

    val ArrowBack: ImageVector by lazy { icon("Filled.ArrowBack", "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z") }

    val ArrowForward: ImageVector by lazy { icon("Filled.ArrowForward", "M12,4l-1.41,1.41L16.17,11H4v2h12.17l-5.58,5.59L12,20l8,-8z") }

    val Edit: ImageVector by lazy {
        icon("Outlined.Edit", "M14.06,9.02l0.92,0.92L5.92,19H5v-0.92l9.06,-9.06M17.66,3c-0.25,0 -0.51,0.1 -0.7,0.29l-1.83,1.83 3.75,3.75 1.83,-1.83c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34c-0.2,-0.2 -0.45,-0.29 -0.71,-0.29zM14.06,6.19L3,17.25V21h3.75L17.81,9.94l-3.75,-3.75z")
    }

    val Check: ImageVector by lazy { icon("Filled.Check", "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z") }

    val Expand: ImageVector by lazy { icon("Filled.Expand", "M4,20h16v2H4V20zM4,2h16v2H4V2zM13,9h3l-4,-4l-4,4h3v6H8l4,4l4,-4h-3V9z") }

    val Compress: ImageVector by lazy {
        icon("Filled.Compress", "M8,19h3v3h2v-3h3l-4,-4L8,19zM16,4h-3V1h-2v3H8l4,4L16,4zM4,9v2h16V9H4zM4,12h16v2H4V12z")
    }

    val FitHeight: ImageVector by lazy {
        icon("Filled.UnfoldLess", "M7.41,18.59L8.83,20 12,16.83 15.17,20l1.41,-1.41L12,14l-4.59,4.59zM16.59,5.41L15.17,4 12,7.17 8.83,4 7.41,5.41 12,10l4.59,-4.59z")
    }
}
