package com.pixel.intelligentsearch.core.theme

import androidx.compose.material3.ShapeDefaults
import androidx.compose.material3.Shapes

/**
 * Material 3 1.5 Expressive 8-tier Shape hierarchy.
 * Preserves exact official M3 1.5 token progression so Expressive components
 * (SegmentedListItem, DropdownMenuGroup, ButtonShapes, ToggleButton, ModalBottomSheet)
 * derive consistent outer and inner corner geometry.
 */
val Shapes = Shapes(
    extraSmall = ShapeDefaults.ExtraSmall,
    small = ShapeDefaults.Small,
    medium = ShapeDefaults.Medium,
    large = ShapeDefaults.Large,
    largeIncreased = ShapeDefaults.LargeIncreased,
    extraLarge = ShapeDefaults.ExtraLarge,
    extraLargeIncreased = ShapeDefaults.ExtraLargeIncreased,
    extraExtraLarge = ShapeDefaults.ExtraExtraLarge
)
