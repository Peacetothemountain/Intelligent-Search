/*
 * Copyright (C) 2022 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.pixel.intelligentsearch.core.theme.mcu;


import androidx.annotation.NonNull;

/**
 * Provides important settings for creating colors dynamically, and 6 color palettes. Requires: 1. A
 * color. (source color) 2. A theme. (Variant) 3. Whether or not its dark mode. 4. Contrast level.
 * (-1 to 1, currently contrast ratio 3.0 and 7.0)
 *
 * @hide
 */
public class DynamicScheme {
  private static final TonalPalette ERROR_PALETTE = TonalPalette.fromHueAndChroma(25.0, 84.0);
  private static final MaterialDynamicColors DYNAMIC_COLORS = new MaterialDynamicColors();

  public final int sourceColorArgb;
  public final Hct sourceColorHct;
  public final Variant variant;
  public final boolean isDark;
  public final double contrastLevel;

  public final TonalPalette primaryPalette;
  public final TonalPalette secondaryPalette;
  public final TonalPalette tertiaryPalette;
  public final TonalPalette neutralPalette;
  public final TonalPalette neutralVariantPalette;
  public final TonalPalette errorPalette;

  public DynamicScheme(
      Hct sourceColorHct,
      Variant variant,
      boolean isDark,
      double contrastLevel,
      TonalPalette primaryPalette,
      TonalPalette secondaryPalette,
      TonalPalette tertiaryPalette,
      TonalPalette neutralPalette,
      TonalPalette neutralVariantPalette) {
    this.sourceColorArgb = sourceColorHct.toInt();
    this.sourceColorHct = sourceColorHct;
    this.variant = variant;
    this.isDark = isDark;
    this.contrastLevel = contrastLevel;

    this.primaryPalette = primaryPalette;
    this.secondaryPalette = secondaryPalette;
    this.tertiaryPalette = tertiaryPalette;
    this.neutralPalette = neutralPalette;
    this.neutralVariantPalette = neutralVariantPalette;
    this.errorPalette = ERROR_PALETTE;
  }

  /**
   * Given a set of hues and set of hue rotations, locate which hues the source color's hue is
   * between, apply the rotation at the same index as the first hue in the range, and return the
   * rotated hue.
   *
   * @param sourceColorHct The color whose hue should be rotated.
   * @param hues A set of hues.
   * @param rotations A set of hue rotations.
   * @return Color's hue with a rotation applied.
   */
  public static double getRotatedHue(Hct sourceColorHct, double[] hues, double[] rotations) {
    final double sourceHue = sourceColorHct.getHue();
    if (rotations.length == 1) {
      return MathUtils.sanitizeDegreesDouble(sourceHue + rotations[0]);
    }
    final int size = hues.length;
    for (int i = 0; i <= (size - 2); i++) {
      final double thisHue = hues[i];
      final double nextHue = hues[i + 1];
      if (thisHue <= sourceHue && sourceHue < nextHue) {
        return MathUtils.sanitizeDegreesDouble(sourceHue + rotations[i]);
      }
    }
    // If this statement executes, something is wrong, there should have been a rotation
    // found using the arrays.
    return sourceHue;
  }

  @NonNull
  public Hct getHct(@NonNull DynamicColor dynamicColor) {
    return dynamicColor.getHct(this);
  }

  public int getArgb(@NonNull DynamicColor dynamicColor) {
    return dynamicColor.getArgb(this);
  }

  public int getPrimaryPaletteKeyColor() {
    return getArgb(DYNAMIC_COLORS.primaryPaletteKeyColor());
  }

  public int getSecondaryPaletteKeyColor() {
    return getArgb(DYNAMIC_COLORS.secondaryPaletteKeyColor());
  }

  public int getTertiaryPaletteKeyColor() {
    return getArgb(DYNAMIC_COLORS.tertiaryPaletteKeyColor());
  }

  public int getNeutralPaletteKeyColor() {
    return getArgb(DYNAMIC_COLORS.neutralPaletteKeyColor());
  }

  public int getNeutralVariantPaletteKeyColor() {
    return getArgb(DYNAMIC_COLORS.neutralVariantPaletteKeyColor());
  }

  public int getBackground() {
    return getArgb(DYNAMIC_COLORS.background());
  }

  public int getOnBackground() {
    return getArgb(DYNAMIC_COLORS.onBackground());
  }

  public int getSurface() {
    return getArgb(DYNAMIC_COLORS.surface());
  }

  public int getSurfaceDim() {
    return getArgb(DYNAMIC_COLORS.surfaceDim());
  }

  public int getSurfaceBright() {
    return getArgb(DYNAMIC_COLORS.surfaceBright());
  }

  public int getSurfaceContainerLowest() {
    return getArgb(DYNAMIC_COLORS.surfaceContainerLowest());
  }

  public int getSurfaceContainerLow() {
    return getArgb(DYNAMIC_COLORS.surfaceContainerLow());
  }

  public int getSurfaceContainer() {
    return getArgb(DYNAMIC_COLORS.surfaceContainer());
  }

  public int getSurfaceContainerHigh() {
    return getArgb(DYNAMIC_COLORS.surfaceContainerHigh());
  }

  public int getSurfaceContainerHighest() {
    return getArgb(DYNAMIC_COLORS.surfaceContainerHighest());
  }

  public int getOnSurface() {
    return getArgb(DYNAMIC_COLORS.onSurface());
  }

  public int getSurfaceVariant() {
    return getArgb(DYNAMIC_COLORS.surfaceVariant());
  }

  public int getOnSurfaceVariant() {
    return getArgb(DYNAMIC_COLORS.onSurfaceVariant());
  }

  public int getInverseSurface() {
    return getArgb(DYNAMIC_COLORS.inverseSurface());
  }

  public int getInverseOnSurface() {
    return getArgb(DYNAMIC_COLORS.inverseOnSurface());
  }

  public int getOutline() {
    return getArgb(DYNAMIC_COLORS.outline());
  }

  public int getOutlineVariant() {
    return getArgb(DYNAMIC_COLORS.outlineVariant());
  }

  public int getShadow() {
    return getArgb(DYNAMIC_COLORS.shadow());
  }

  public int getScrim() {
    return getArgb(DYNAMIC_COLORS.scrim());
  }

  public int getSurfaceTint() {
    return getArgb(DYNAMIC_COLORS.surfaceTint());
  }

  public int getPrimary() {
    return getArgb(DYNAMIC_COLORS.primary());
  }

  public int getOnPrimary() {
    return getArgb(DYNAMIC_COLORS.onPrimary());
  }

  public int getPrimaryContainer() {
    return getArgb(DYNAMIC_COLORS.primaryContainer());
  }

  public int getOnPrimaryContainer() {
    return getArgb(DYNAMIC_COLORS.onPrimaryContainer());
  }

  public int getInversePrimary() {
    return getArgb(DYNAMIC_COLORS.inversePrimary());
  }

  public int getSecondary() {
    return getArgb(DYNAMIC_COLORS.secondary());
  }

  public int getOnSecondary() {
    return getArgb(DYNAMIC_COLORS.onSecondary());
  }

  public int getSecondaryContainer() {
    return getArgb(DYNAMIC_COLORS.secondaryContainer());
  }

  public int getOnSecondaryContainer() {
    return getArgb(DYNAMIC_COLORS.onSecondaryContainer());
  }

  public int getTertiary() {
    return getArgb(DYNAMIC_COLORS.tertiary());
  }

  public int getOnTertiary() {
    return getArgb(DYNAMIC_COLORS.onTertiary());
  }

  public int getTertiaryContainer() {
    return getArgb(DYNAMIC_COLORS.tertiaryContainer());
  }

  public int getOnTertiaryContainer() {
    return getArgb(DYNAMIC_COLORS.onTertiaryContainer());
  }

  public int getError() {
    return getArgb(DYNAMIC_COLORS.error());
  }

  public int getOnError() {
    return getArgb(DYNAMIC_COLORS.onError());
  }

  public int getErrorContainer() {
    return getArgb(DYNAMIC_COLORS.errorContainer());
  }

  public int getOnErrorContainer() {
    return getArgb(DYNAMIC_COLORS.onErrorContainer());
  }

  public int getPrimaryFixed() {
    return getArgb(DYNAMIC_COLORS.primaryFixed());
  }

  public int getPrimaryFixedDim() {
    return getArgb(DYNAMIC_COLORS.primaryFixedDim());
  }

  public int getOnPrimaryFixed() {
    return getArgb(DYNAMIC_COLORS.onPrimaryFixed());
  }

  public int getOnPrimaryFixedVariant() {
    return getArgb(DYNAMIC_COLORS.onPrimaryFixedVariant());
  }

  public int getSecondaryFixed() {
    return getArgb(DYNAMIC_COLORS.secondaryFixed());
  }

  public int getSecondaryFixedDim() {
    return getArgb(DYNAMIC_COLORS.secondaryFixedDim());
  }

  public int getOnSecondaryFixed() {
    return getArgb(DYNAMIC_COLORS.onSecondaryFixed());
  }

  public int getOnSecondaryFixedVariant() {
    return getArgb(DYNAMIC_COLORS.onSecondaryFixedVariant());
  }

  public int getTertiaryFixed() {
    return getArgb(DYNAMIC_COLORS.tertiaryFixed());
  }

  public int getTertiaryFixedDim() {
    return getArgb(DYNAMIC_COLORS.tertiaryFixedDim());
  }

  public int getOnTertiaryFixed() {
    return getArgb(DYNAMIC_COLORS.onTertiaryFixed());
  }

  public int getOnTertiaryFixedVariant() {
    return getArgb(DYNAMIC_COLORS.onTertiaryFixedVariant());
  }

  public int getControlActivated() {
    return getArgb(DYNAMIC_COLORS.controlActivated());
  }

  public int getControlNormal() {
    return getArgb(DYNAMIC_COLORS.controlNormal());
  }

  public int getControlHighlight() {
    return getArgb(DYNAMIC_COLORS.controlHighlight());
  }

  public int getTextPrimaryInverse() {
    return getArgb(DYNAMIC_COLORS.textPrimaryInverse());
  }

  public int getTextSecondaryAndTertiaryInverse() {
    return getArgb(DYNAMIC_COLORS.textSecondaryAndTertiaryInverse());
  }

  public int getTextPrimaryInverseDisableOnly() {
    return getArgb(DYNAMIC_COLORS.textPrimaryInverseDisableOnly());
  }

  public int getTextSecondaryAndTertiaryInverseDisabled() {
    return getArgb(DYNAMIC_COLORS.textSecondaryAndTertiaryInverseDisabled());
  }

  public int getTextHintInverse() {
    return getArgb(DYNAMIC_COLORS.textHintInverse());
  }
}
