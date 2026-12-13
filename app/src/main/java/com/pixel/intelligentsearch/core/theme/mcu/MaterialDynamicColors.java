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
 * Named colors, otherwise known as tokens, or roles, in the Material Design system.
 *
 * <p>All {@link DynamicColor} role descriptors and {@link ContrastCurve} / {@link ToneDeltaPair}
 * definitions are instantiated once per {@code MaterialDynamicColors} instance so repeated scheme
 * lookups reuse cached descriptors and benefit from {@link DynamicColor}'s internal HCT cache.
 *
 * @hide
 */
@SuppressWarnings("NewApi")
public final class MaterialDynamicColors {
  private static final ContrastCurve SURFACE_DIM_LIGHT_CURVE =
      new ContrastCurve(87.0, 87.0, 80.0, 75.0);
  private static final ContrastCurve SURFACE_BRIGHT_DARK_CURVE =
      new ContrastCurve(24.0, 24.0, 29.0, 34.0);
  private static final ContrastCurve SURFACE_CONTAINER_LOWEST_DARK_CURVE =
      new ContrastCurve(4.0, 4.0, 2.0, 0.0);
  private static final ContrastCurve SURFACE_CONTAINER_LOW_DARK_CURVE =
      new ContrastCurve(10.0, 10.0, 11.0, 12.0);
  private static final ContrastCurve SURFACE_CONTAINER_LOW_LIGHT_CURVE =
      new ContrastCurve(96.0, 96.0, 96.0, 95.0);
  private static final ContrastCurve SURFACE_CONTAINER_DARK_CURVE =
      new ContrastCurve(12.0, 12.0, 16.0, 20.0);
  private static final ContrastCurve SURFACE_CONTAINER_LIGHT_CURVE =
      new ContrastCurve(94.0, 94.0, 92.0, 90.0);
  private static final ContrastCurve SURFACE_CONTAINER_HIGH_DARK_CURVE =
      new ContrastCurve(17.0, 17.0, 21.0, 25.0);
  private static final ContrastCurve SURFACE_CONTAINER_HIGH_LIGHT_CURVE =
      new ContrastCurve(92.0, 92.0, 88.0, 85.0);
  private static final ContrastCurve SURFACE_CONTAINER_HIGHEST_DARK_CURVE =
      new ContrastCurve(22.0, 22.0, 26.0, 30.0);
  private static final ContrastCurve SURFACE_CONTAINER_HIGHEST_LIGHT_CURVE =
      new ContrastCurve(90.0, 90.0, 84.0, 80.0);

  private static final ContrastCurve CURVE_1_1_3_4_5 = new ContrastCurve(1.0, 1.0, 3.0, 4.5);
  private static final ContrastCurve CURVE_1_5_3_4_5_7 = new ContrastCurve(1.5, 3.0, 4.5, 7.0);
  private static final ContrastCurve CURVE_3_3_4_5_7 = new ContrastCurve(3.0, 3.0, 4.5, 7.0);
  private static final ContrastCurve CURVE_3_4_5_7_7 = new ContrastCurve(3.0, 4.5, 7.0, 7.0);
  private static final ContrastCurve CURVE_3_4_5_7_11 = new ContrastCurve(3.0, 4.5, 7.0, 11.0);
  private static final ContrastCurve CURVE_4_5_7_11_21 = new ContrastCurve(4.5, 7.0, 11.0, 21.0);

  /** Optionally use fidelity on most color schemes. */
  private final boolean isExtendedFidelity;

  private final DynamicColor primaryPaletteKeyColor;
  private final DynamicColor secondaryPaletteKeyColor;
  private final DynamicColor tertiaryPaletteKeyColor;
  private final DynamicColor neutralPaletteKeyColor;
  private final DynamicColor neutralVariantPaletteKeyColor;
  private final DynamicColor background;
  private final DynamicColor onBackground;
  private final DynamicColor surface;
  private final DynamicColor surfaceDim;
  private final DynamicColor surfaceBright;
  private final DynamicColor surfaceContainerLowest;
  private final DynamicColor surfaceContainerLow;
  private final DynamicColor surfaceContainer;
  private final DynamicColor surfaceContainerHigh;
  private final DynamicColor surfaceContainerHighest;
  private final DynamicColor onSurface;
  private final DynamicColor surfaceVariant;
  private final DynamicColor onSurfaceVariant;
  private final DynamicColor inverseSurface;
  private final DynamicColor inverseOnSurface;
  private final DynamicColor outline;
  private final DynamicColor outlineVariant;
  private final DynamicColor shadow;
  private final DynamicColor scrim;
  private final DynamicColor surfaceTint;
  private final DynamicColor primary;
  private final DynamicColor onPrimary;
  private final DynamicColor primaryContainer;
  private final DynamicColor onPrimaryContainer;
  private final DynamicColor inversePrimary;
  private final DynamicColor secondary;
  private final DynamicColor onSecondary;
  private final DynamicColor secondaryContainer;
  private final DynamicColor onSecondaryContainer;
  private final DynamicColor tertiary;
  private final DynamicColor onTertiary;
  private final DynamicColor tertiaryContainer;
  private final DynamicColor onTertiaryContainer;
  private final DynamicColor error;
  private final DynamicColor onError;
  private final DynamicColor errorContainer;
  private final DynamicColor onErrorContainer;
  private final DynamicColor primaryFixed;
  private final DynamicColor primaryFixedDim;
  private final DynamicColor onPrimaryFixed;
  private final DynamicColor onPrimaryFixedVariant;
  private final DynamicColor secondaryFixed;
  private final DynamicColor secondaryFixedDim;
  private final DynamicColor onSecondaryFixed;
  private final DynamicColor onSecondaryFixedVariant;
  private final DynamicColor tertiaryFixed;
  private final DynamicColor tertiaryFixedDim;
  private final DynamicColor onTertiaryFixed;
  private final DynamicColor onTertiaryFixedVariant;
  private final DynamicColor controlActivated;
  private final DynamicColor controlNormal;
  private final DynamicColor controlHighlight;
  private final DynamicColor textPrimaryInverse;
  private final DynamicColor textSecondaryAndTertiaryInverse;
  private final DynamicColor textPrimaryInverseDisableOnly;
  private final DynamicColor textSecondaryAndTertiaryInverseDisabled;
  private final DynamicColor textHintInverse;

  private final ToneDeltaPair primaryToneDeltaPair;
  private final ToneDeltaPair secondaryToneDeltaPair;
  private final ToneDeltaPair tertiaryToneDeltaPair;
  private final ToneDeltaPair errorToneDeltaPair;
  private final ToneDeltaPair primaryFixedToneDeltaPair;
  private final ToneDeltaPair secondaryFixedToneDeltaPair;
  private final ToneDeltaPair tertiaryFixedToneDeltaPair;

  public MaterialDynamicColors() {
    this(false);
  }

  public MaterialDynamicColors(boolean isExtendedFidelity) {
    this.isExtendedFidelity = isExtendedFidelity;

    this.primaryPaletteKeyColor =
        DynamicColor.fromPalette(
            /* name= */ "primary_palette_key_color",
            /* palette= */ (s) -> s.primaryPalette,
            /* tone= */ (s) -> s.primaryPalette.getKeyColor().getTone());

    this.secondaryPaletteKeyColor =
        DynamicColor.fromPalette(
            /* name= */ "secondary_palette_key_color",
            /* palette= */ (s) -> s.secondaryPalette,
            /* tone= */ (s) -> s.secondaryPalette.getKeyColor().getTone());

    this.tertiaryPaletteKeyColor =
        DynamicColor.fromPalette(
            /* name= */ "tertiary_palette_key_color",
            /* palette= */ (s) -> s.tertiaryPalette,
            /* tone= */ (s) -> s.tertiaryPalette.getKeyColor().getTone());

    this.neutralPaletteKeyColor =
        DynamicColor.fromPalette(
            /* name= */ "neutral_palette_key_color",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) -> s.neutralPalette.getKeyColor().getTone());

    this.neutralVariantPaletteKeyColor =
        DynamicColor.fromPalette(
            /* name= */ "neutral_variant_palette_key_color",
            /* palette= */ (s) -> s.neutralVariantPalette,
            /* tone= */ (s) -> s.neutralVariantPalette.getKeyColor().getTone());

    this.background =
        new DynamicColor(
            /* name= */ "background",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) -> s.isDark ? 6.0 : 98.0,
            /* isBackground= */ true,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.onBackground =
        new DynamicColor(
            /* name= */ "on_background",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) -> s.isDark ? 90.0 : 10.0,
            /* isBackground= */ false,
            /* background= */ (s) -> background(),
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_3_3_4_5_7,
            /* toneDeltaPair= */ null);

    this.surface =
        new DynamicColor(
            /* name= */ "surface",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) -> s.isDark ? 6.0 : 98.0,
            /* isBackground= */ true,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.surfaceDim =
        new DynamicColor(
            /* name= */ "surface_dim",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) -> s.isDark ? 6.0 : SURFACE_DIM_LIGHT_CURVE.get(s.contrastLevel),
            /* isBackground= */ true,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.surfaceBright =
        new DynamicColor(
            /* name= */ "surface_bright",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) -> s.isDark ? SURFACE_BRIGHT_DARK_CURVE.get(s.contrastLevel) : 98.0,
            /* isBackground= */ true,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.surfaceContainerLowest =
        new DynamicColor(
            /* name= */ "surface_container_lowest",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) ->
                s.isDark ? SURFACE_CONTAINER_LOWEST_DARK_CURVE.get(s.contrastLevel) : 100.0,
            /* isBackground= */ true,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.surfaceContainerLow =
        new DynamicColor(
            /* name= */ "surface_container_low",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) ->
                s.isDark
                    ? SURFACE_CONTAINER_LOW_DARK_CURVE.get(s.contrastLevel)
                    : SURFACE_CONTAINER_LOW_LIGHT_CURVE.get(s.contrastLevel),
            /* isBackground= */ true,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.surfaceContainer =
        new DynamicColor(
            /* name= */ "surface_container",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) ->
                s.isDark
                    ? SURFACE_CONTAINER_DARK_CURVE.get(s.contrastLevel)
                    : SURFACE_CONTAINER_LIGHT_CURVE.get(s.contrastLevel),
            /* isBackground= */ true,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.surfaceContainerHigh =
        new DynamicColor(
            /* name= */ "surface_container_high",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) ->
                s.isDark
                    ? SURFACE_CONTAINER_HIGH_DARK_CURVE.get(s.contrastLevel)
                    : SURFACE_CONTAINER_HIGH_LIGHT_CURVE.get(s.contrastLevel),
            /* isBackground= */ true,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.surfaceContainerHighest =
        new DynamicColor(
            /* name= */ "surface_container_highest",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) ->
                s.isDark
                    ? SURFACE_CONTAINER_HIGHEST_DARK_CURVE.get(s.contrastLevel)
                    : SURFACE_CONTAINER_HIGHEST_LIGHT_CURVE.get(s.contrastLevel),
            /* isBackground= */ true,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.onSurface =
        new DynamicColor(
            /* name= */ "on_surface",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) -> s.isDark ? 90.0 : 10.0,
            /* isBackground= */ false,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_4_5_7_11_21,
            /* toneDeltaPair= */ null);

    this.surfaceVariant =
        new DynamicColor(
            /* name= */ "surface_variant",
            /* palette= */ (s) -> s.neutralVariantPalette,
            /* tone= */ (s) -> s.isDark ? 30.0 : 90.0,
            /* isBackground= */ true,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.onSurfaceVariant =
        new DynamicColor(
            /* name= */ "on_surface_variant",
            /* palette= */ (s) -> s.neutralVariantPalette,
            /* tone= */ (s) -> s.isDark ? 80.0 : 30.0,
            /* isBackground= */ false,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_3_4_5_7_11,
            /* toneDeltaPair= */ null);

    this.inverseSurface =
        new DynamicColor(
            /* name= */ "inverse_surface",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) -> s.isDark ? 90.0 : 20.0,
            /* isBackground= */ false,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.inverseOnSurface =
        new DynamicColor(
            /* name= */ "inverse_on_surface",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) -> s.isDark ? 20.0 : 95.0,
            /* isBackground= */ false,
            /* background= */ (s) -> inverseSurface(),
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_4_5_7_11_21,
            /* toneDeltaPair= */ null);

    this.outline =
        new DynamicColor(
            /* name= */ "outline",
            /* palette= */ (s) -> s.neutralVariantPalette,
            /* tone= */ (s) -> s.isDark ? 60.0 : 50.0,
            /* isBackground= */ false,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_1_5_3_4_5_7,
            /* toneDeltaPair= */ null);

    this.outlineVariant =
        new DynamicColor(
            /* name= */ "outline_variant",
            /* palette= */ (s) -> s.neutralVariantPalette,
            /* tone= */ (s) -> s.isDark ? 30.0 : 80.0,
            /* isBackground= */ false,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_1_1_3_4_5,
            /* toneDeltaPair= */ null);

    this.shadow =
        new DynamicColor(
            /* name= */ "shadow",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) -> 0.0,
            /* isBackground= */ false,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.scrim =
        new DynamicColor(
            /* name= */ "scrim",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) -> 0.0,
            /* isBackground= */ false,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.surfaceTint =
        new DynamicColor(
            /* name= */ "surface_tint",
            /* palette= */ (s) -> s.primaryPalette,
            /* tone= */ (s) -> s.isDark ? 80.0 : 40.0,
            /* isBackground= */ true,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null);

    this.primary =
        new DynamicColor(
            /* name= */ "primary",
            /* palette= */ (s) -> s.primaryPalette,
            /* tone= */ (s) -> {
              if (isMonochrome(s)) {
                return s.isDark ? 100.0 : 0.0;
              }
              return s.isDark ? 80.0 : 40.0;
            },
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_3_4_5_7_7,
            /* toneDeltaPair= */ this::primaryPair);

    this.onPrimary =
        new DynamicColor(
            /* name= */ "on_primary",
            /* palette= */ (s) -> s.primaryPalette,
            /* tone= */ (s) -> {
              if (isMonochrome(s)) {
                return s.isDark ? 10.0 : 90.0;
              }
              return s.isDark ? 20.0 : 100.0;
            },
            /* isBackground= */ false,
            /* background= */ (s) -> primary(),
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_4_5_7_11_21,
            /* toneDeltaPair= */ null);

    this.primaryContainer =
        new DynamicColor(
            /* name= */ "primary_container",
            /* palette= */ (s) -> s.primaryPalette,
            /* tone= */ (s) -> {
              if (isFidelity(s)) {
                return s.sourceColorHct.getTone();
              }
              if (isMonochrome(s)) {
                return s.isDark ? 85.0 : 25.0;
              }
              return s.isDark ? 30.0 : 90.0;
            },
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_1_1_3_4_5,
            /* toneDeltaPair= */ this::primaryPair);

    this.onPrimaryContainer =
        new DynamicColor(
            /* name= */ "on_primary_container",
            /* palette= */ (s) -> s.primaryPalette,
            /* tone= */ (s) -> {
              if (isFidelity(s)) {
                return DynamicColor.foregroundTone(primaryContainer().tone.apply(s), 4.5);
              }
              if (isMonochrome(s)) {
                return s.isDark ? 0.0 : 100.0;
              }
              return s.isDark ? 90.0 : 30.0;
            },
            /* isBackground= */ false,
            /* background= */ (s) -> primaryContainer(),
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_3_4_5_7_11,
            /* toneDeltaPair= */ null);

    this.inversePrimary =
        new DynamicColor(
            /* name= */ "inverse_primary",
            /* palette= */ (s) -> s.primaryPalette,
            /* tone= */ (s) -> s.isDark ? 40.0 : 80.0,
            /* isBackground= */ false,
            /* background= */ (s) -> inverseSurface(),
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_3_4_5_7_7,
            /* toneDeltaPair= */ null);

    this.secondary =
        new DynamicColor(
            /* name= */ "secondary",
            /* palette= */ (s) -> s.secondaryPalette,
            /* tone= */ (s) -> s.isDark ? 80.0 : 40.0,
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_3_4_5_7_7,
            /* toneDeltaPair= */ this::secondaryPair);

    this.onSecondary =
        new DynamicColor(
            /* name= */ "on_secondary",
            /* palette= */ (s) -> s.secondaryPalette,
            /* tone= */ (s) -> {
              if (isMonochrome(s)) {
                return s.isDark ? 10.0 : 100.0;
              } else {
                return s.isDark ? 20.0 : 100.0;
              }
            },
            /* isBackground= */ false,
            /* background= */ (s) -> secondary(),
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_4_5_7_11_21,
            /* toneDeltaPair= */ null);

    this.secondaryContainer =
        new DynamicColor(
            /* name= */ "secondary_container",
            /* palette= */ (s) -> s.secondaryPalette,
            /* tone= */ (s) -> {
              final double initialTone = s.isDark ? 30.0 : 90.0;
              if (isMonochrome(s)) {
                return s.isDark ? 30.0 : 85.0;
              }
              if (!isFidelity(s)) {
                return initialTone;
              }
              return findDesiredChromaByTone(
                  s.secondaryPalette.getHue(),
                  s.secondaryPalette.getChroma(),
                  initialTone,
                  !s.isDark);
            },
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_1_1_3_4_5,
            /* toneDeltaPair= */ this::secondaryPair);

    this.onSecondaryContainer =
        new DynamicColor(
            /* name= */ "on_secondary_container",
            /* palette= */ (s) -> s.secondaryPalette,
            /* tone= */ (s) -> {
              if (isMonochrome(s)) {
                return s.isDark ? 90.0 : 10.0;
              }
              if (!isFidelity(s)) {
                return s.isDark ? 90.0 : 30.0;
              }
              return DynamicColor.foregroundTone(secondaryContainer().tone.apply(s), 4.5);
            },
            /* isBackground= */ false,
            /* background= */ (s) -> secondaryContainer(),
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_3_4_5_7_11,
            /* toneDeltaPair= */ null);

    this.tertiary =
        new DynamicColor(
            /* name= */ "tertiary",
            /* palette= */ (s) -> s.tertiaryPalette,
            /* tone= */ (s) -> {
              if (isMonochrome(s)) {
                return s.isDark ? 90.0 : 25.0;
              }
              return s.isDark ? 80.0 : 40.0;
            },
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_3_4_5_7_7,
            /* toneDeltaPair= */ this::tertiaryPair);

    this.onTertiary =
        new DynamicColor(
            /* name= */ "on_tertiary",
            /* palette= */ (s) -> s.tertiaryPalette,
            /* tone= */ (s) -> {
              if (isMonochrome(s)) {
                return s.isDark ? 10.0 : 90.0;
              }
              return s.isDark ? 20.0 : 100.0;
            },
            /* isBackground= */ false,
            /* background= */ (s) -> tertiary(),
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_4_5_7_11_21,
            /* toneDeltaPair= */ null);

    this.tertiaryContainer =
        new DynamicColor(
            /* name= */ "tertiary_container",
            /* palette= */ (s) -> s.tertiaryPalette,
            /* tone= */ (s) -> {
              if (isMonochrome(s)) {
                return s.isDark ? 60.0 : 49.0;
              }
              if (!isFidelity(s)) {
                return s.isDark ? 30.0 : 90.0;
              }
              final Hct proposedHct = s.tertiaryPalette.getHct(s.sourceColorHct.getTone());
              return DislikeAnalyzer.fixIfDisliked(proposedHct).getTone();
            },
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_1_1_3_4_5,
            /* toneDeltaPair= */ this::tertiaryPair);

    this.onTertiaryContainer =
        new DynamicColor(
            /* name= */ "on_tertiary_container",
            /* palette= */ (s) -> s.tertiaryPalette,
            /* tone= */ (s) -> {
              if (isMonochrome(s)) {
                return s.isDark ? 0.0 : 100.0;
              }
              if (!isFidelity(s)) {
                return s.isDark ? 90.0 : 30.0;
              }
              return DynamicColor.foregroundTone(tertiaryContainer().tone.apply(s), 4.5);
            },
            /* isBackground= */ false,
            /* background= */ (s) -> tertiaryContainer(),
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_3_4_5_7_11,
            /* toneDeltaPair= */ null);

    this.error =
        new DynamicColor(
            /* name= */ "error",
            /* palette= */ (s) -> s.errorPalette,
            /* tone= */ (s) -> s.isDark ? 80.0 : 40.0,
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_3_4_5_7_7,
            /* toneDeltaPair= */ this::errorPair);

    this.onError =
        new DynamicColor(
            /* name= */ "on_error",
            /* palette= */ (s) -> s.errorPalette,
            /* tone= */ (s) -> s.isDark ? 20.0 : 100.0,
            /* isBackground= */ false,
            /* background= */ (s) -> error(),
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_4_5_7_11_21,
            /* toneDeltaPair= */ null);

    this.errorContainer =
        new DynamicColor(
            /* name= */ "error_container",
            /* palette= */ (s) -> s.errorPalette,
            /* tone= */ (s) -> s.isDark ? 30.0 : 90.0,
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_1_1_3_4_5,
            /* toneDeltaPair= */ this::errorPair);

    this.onErrorContainer =
        new DynamicColor(
            /* name= */ "on_error_container",
            /* palette= */ (s) -> s.errorPalette,
            /* tone= */ (s) -> {
              if (isMonochrome(s)) {
                return s.isDark ? 90.0 : 10.0;
              }
              return s.isDark ? 90.0 : 30.0;
            },
            /* isBackground= */ false,
            /* background= */ (s) -> errorContainer(),
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_3_4_5_7_11,
            /* toneDeltaPair= */ null);

    this.primaryFixed =
        new DynamicColor(
            /* name= */ "primary_fixed",
            /* palette= */ (s) -> s.primaryPalette,
            /* tone= */ (s) -> isMonochrome(s) ? 40.0 : 90.0,
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_1_1_3_4_5,
            /* toneDeltaPair= */ this::primaryFixedPair);

    this.primaryFixedDim =
        new DynamicColor(
            /* name= */ "primary_fixed_dim",
            /* palette= */ (s) -> s.primaryPalette,
            /* tone= */ (s) -> isMonochrome(s) ? 30.0 : 80.0,
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_1_1_3_4_5,
            /* toneDeltaPair= */ this::primaryFixedPair);

    this.onPrimaryFixed =
        new DynamicColor(
            /* name= */ "on_primary_fixed",
            /* palette= */ (s) -> s.primaryPalette,
            /* tone= */ (s) -> isMonochrome(s) ? 100.0 : 10.0,
            /* isBackground= */ false,
            /* background= */ (s) -> primaryFixedDim(),
            /* secondBackground= */ (s) -> primaryFixed(),
            /* contrastCurve= */ CURVE_4_5_7_11_21,
            /* toneDeltaPair= */ null);

    this.onPrimaryFixedVariant =
        new DynamicColor(
            /* name= */ "on_primary_fixed_variant",
            /* palette= */ (s) -> s.primaryPalette,
            /* tone= */ (s) -> isMonochrome(s) ? 90.0 : 30.0,
            /* isBackground= */ false,
            /* background= */ (s) -> primaryFixedDim(),
            /* secondBackground= */ (s) -> primaryFixed(),
            /* contrastCurve= */ CURVE_3_4_5_7_11,
            /* toneDeltaPair= */ null);

    this.secondaryFixed =
        new DynamicColor(
            /* name= */ "secondary_fixed",
            /* palette= */ (s) -> s.secondaryPalette,
            /* tone= */ (s) -> isMonochrome(s) ? 80.0 : 90.0,
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_1_1_3_4_5,
            /* toneDeltaPair= */ this::secondaryFixedPair);

    this.secondaryFixedDim =
        new DynamicColor(
            /* name= */ "secondary_fixed_dim",
            /* palette= */ (s) -> s.secondaryPalette,
            /* tone= */ (s) -> isMonochrome(s) ? 70.0 : 80.0,
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_1_1_3_4_5,
            /* toneDeltaPair= */ this::secondaryFixedPair);

    this.onSecondaryFixed =
        new DynamicColor(
            /* name= */ "on_secondary_fixed",
            /* palette= */ (s) -> s.secondaryPalette,
            /* tone= */ (s) -> 10.0,
            /* isBackground= */ false,
            /* background= */ (s) -> secondaryFixedDim(),
            /* secondBackground= */ (s) -> secondaryFixed(),
            /* contrastCurve= */ CURVE_4_5_7_11_21,
            /* toneDeltaPair= */ null);

    this.onSecondaryFixedVariant =
        new DynamicColor(
            /* name= */ "on_secondary_fixed_variant",
            /* palette= */ (s) -> s.secondaryPalette,
            /* tone= */ (s) -> isMonochrome(s) ? 25.0 : 30.0,
            /* isBackground= */ false,
            /* background= */ (s) -> secondaryFixedDim(),
            /* secondBackground= */ (s) -> secondaryFixed(),
            /* contrastCurve= */ CURVE_3_4_5_7_11,
            /* toneDeltaPair= */ null);

    this.tertiaryFixed =
        new DynamicColor(
            /* name= */ "tertiary_fixed",
            /* palette= */ (s) -> s.tertiaryPalette,
            /* tone= */ (s) -> isMonochrome(s) ? 40.0 : 90.0,
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_1_1_3_4_5,
            /* toneDeltaPair= */ this::tertiaryFixedPair);

    this.tertiaryFixedDim =
        new DynamicColor(
            /* name= */ "tertiary_fixed_dim",
            /* palette= */ (s) -> s.tertiaryPalette,
            /* tone= */ (s) -> isMonochrome(s) ? 30.0 : 80.0,
            /* isBackground= */ true,
            /* background= */ this::highestSurface,
            /* secondBackground= */ null,
            /* contrastCurve= */ CURVE_1_1_3_4_5,
            /* toneDeltaPair= */ this::tertiaryFixedPair);

    this.onTertiaryFixed =
        new DynamicColor(
            /* name= */ "on_tertiary_fixed",
            /* palette= */ (s) -> s.tertiaryPalette,
            /* tone= */ (s) -> isMonochrome(s) ? 100.0 : 10.0,
            /* isBackground= */ false,
            /* background= */ (s) -> tertiaryFixedDim(),
            /* secondBackground= */ (s) -> tertiaryFixed(),
            /* contrastCurve= */ CURVE_4_5_7_11_21,
            /* toneDeltaPair= */ null);

    this.onTertiaryFixedVariant =
        new DynamicColor(
            /* name= */ "on_tertiary_fixed_variant",
            /* palette= */ (s) -> s.tertiaryPalette,
            /* tone= */ (s) -> isMonochrome(s) ? 90.0 : 30.0,
            /* isBackground= */ false,
            /* background= */ (s) -> tertiaryFixedDim(),
            /* secondBackground= */ (s) -> tertiaryFixed(),
            /* contrastCurve= */ CURVE_3_4_5_7_11,
            /* toneDeltaPair= */ null);

    this.controlActivated =
        DynamicColor.fromPalette(
            "control_activated", (s) -> s.primaryPalette, (s) -> s.isDark ? 30.0 : 90.0);

    this.controlNormal =
        DynamicColor.fromPalette(
            "control_normal", (s) -> s.neutralVariantPalette, (s) -> s.isDark ? 80.0 : 30.0);

    this.controlHighlight =
        new DynamicColor(
            /* name= */ "control_highlight",
            /* palette= */ (s) -> s.neutralPalette,
            /* tone= */ (s) -> s.isDark ? 100.0 : 0.0,
            /* isBackground= */ false,
            /* background= */ null,
            /* secondBackground= */ null,
            /* contrastCurve= */ null,
            /* toneDeltaPair= */ null,
            /* opacity= */ (s) -> s.isDark ? 0.20 : 0.12);

    this.textPrimaryInverse =
        DynamicColor.fromPalette(
            "text_primary_inverse", (s) -> s.neutralPalette, (s) -> s.isDark ? 10.0 : 90.0);

    this.textSecondaryAndTertiaryInverse =
        DynamicColor.fromPalette(
            "text_secondary_and_tertiary_inverse",
            (s) -> s.neutralVariantPalette,
            (s) -> s.isDark ? 30.0 : 80.0);

    this.textPrimaryInverseDisableOnly =
        DynamicColor.fromPalette(
            "text_primary_inverse_disable_only",
            (s) -> s.neutralPalette,
            (s) -> s.isDark ? 10.0 : 90.0);

    this.textSecondaryAndTertiaryInverseDisabled =
        DynamicColor.fromPalette(
            "text_secondary_and_tertiary_inverse_disabled",
            (s) -> s.neutralPalette,
            (s) -> s.isDark ? 10.0 : 90.0);

    this.textHintInverse =
        DynamicColor.fromPalette(
            "text_hint_inverse", (s) -> s.neutralPalette, (s) -> s.isDark ? 10.0 : 90.0);

    this.primaryToneDeltaPair =
        new ToneDeltaPair(
            this.primaryContainer, this.primary, 10.0, TonePolarity.NEARER, false);
    this.secondaryToneDeltaPair =
        new ToneDeltaPair(
            this.secondaryContainer, this.secondary, 10.0, TonePolarity.NEARER, false);
    this.tertiaryToneDeltaPair =
        new ToneDeltaPair(
            this.tertiaryContainer, this.tertiary, 10.0, TonePolarity.NEARER, false);
    this.errorToneDeltaPair =
        new ToneDeltaPair(this.errorContainer, this.error, 10.0, TonePolarity.NEARER, false);
    this.primaryFixedToneDeltaPair =
        new ToneDeltaPair(
            this.primaryFixed, this.primaryFixedDim, 10.0, TonePolarity.LIGHTER, true);
    this.secondaryFixedToneDeltaPair =
        new ToneDeltaPair(
            this.secondaryFixed, this.secondaryFixedDim, 10.0, TonePolarity.LIGHTER, true);
    this.tertiaryFixedToneDeltaPair =
        new ToneDeltaPair(
            this.tertiaryFixed, this.tertiaryFixedDim, 10.0, TonePolarity.LIGHTER, true);
  }

  private ToneDeltaPair primaryPair(DynamicScheme ignored) {
    return primaryToneDeltaPair;
  }

  private ToneDeltaPair secondaryPair(DynamicScheme ignored) {
    return secondaryToneDeltaPair;
  }

  private ToneDeltaPair tertiaryPair(DynamicScheme ignored) {
    return tertiaryToneDeltaPair;
  }

  private ToneDeltaPair errorPair(DynamicScheme ignored) {
    return errorToneDeltaPair;
  }

  private ToneDeltaPair primaryFixedPair(DynamicScheme ignored) {
    return primaryFixedToneDeltaPair;
  }

  private ToneDeltaPair secondaryFixedPair(DynamicScheme ignored) {
    return secondaryFixedToneDeltaPair;
  }

  private ToneDeltaPair tertiaryFixedPair(DynamicScheme ignored) {
    return tertiaryFixedToneDeltaPair;
  }

  @NonNull
  public DynamicColor highestSurface(@NonNull DynamicScheme s) {
    return s.isDark ? surfaceBright : surfaceDim;
  }

  // Compatibility Key Colors for Android
  @NonNull
  public DynamicColor primaryPaletteKeyColor() {
    return primaryPaletteKeyColor;
  }

  @NonNull
  public DynamicColor secondaryPaletteKeyColor() {
    return secondaryPaletteKeyColor;
  }

  @NonNull
  public DynamicColor tertiaryPaletteKeyColor() {
    return tertiaryPaletteKeyColor;
  }

  @NonNull
  public DynamicColor neutralPaletteKeyColor() {
    return neutralPaletteKeyColor;
  }

  @NonNull
  public DynamicColor neutralVariantPaletteKeyColor() {
    return neutralVariantPaletteKeyColor;
  }

  @NonNull
  public DynamicColor background() {
    return background;
  }

  @NonNull
  public DynamicColor onBackground() {
    return onBackground;
  }

  @NonNull
  public DynamicColor surface() {
    return surface;
  }

  @NonNull
  public DynamicColor surfaceDim() {
    return surfaceDim;
  }

  @NonNull
  public DynamicColor surfaceBright() {
    return surfaceBright;
  }

  @NonNull
  public DynamicColor surfaceContainerLowest() {
    return surfaceContainerLowest;
  }

  @NonNull
  public DynamicColor surfaceContainerLow() {
    return surfaceContainerLow;
  }

  @NonNull
  public DynamicColor surfaceContainer() {
    return surfaceContainer;
  }

  @NonNull
  public DynamicColor surfaceContainerHigh() {
    return surfaceContainerHigh;
  }

  @NonNull
  public DynamicColor surfaceContainerHighest() {
    return surfaceContainerHighest;
  }

  @NonNull
  public DynamicColor onSurface() {
    return onSurface;
  }

  @NonNull
  public DynamicColor surfaceVariant() {
    return surfaceVariant;
  }

  @NonNull
  public DynamicColor onSurfaceVariant() {
    return onSurfaceVariant;
  }

  @NonNull
  public DynamicColor inverseSurface() {
    return inverseSurface;
  }

  @NonNull
  public DynamicColor inverseOnSurface() {
    return inverseOnSurface;
  }

  @NonNull
  public DynamicColor outline() {
    return outline;
  }

  @NonNull
  public DynamicColor outlineVariant() {
    return outlineVariant;
  }

  @NonNull
  public DynamicColor shadow() {
    return shadow;
  }

  @NonNull
  public DynamicColor scrim() {
    return scrim;
  }

  @NonNull
  public DynamicColor surfaceTint() {
    return surfaceTint;
  }

  @NonNull
  public DynamicColor primary() {
    return primary;
  }

  @NonNull
  public DynamicColor onPrimary() {
    return onPrimary;
  }

  @NonNull
  public DynamicColor primaryContainer() {
    return primaryContainer;
  }

  @NonNull
  public DynamicColor onPrimaryContainer() {
    return onPrimaryContainer;
  }

  @NonNull
  public DynamicColor inversePrimary() {
    return inversePrimary;
  }

  @NonNull
  public DynamicColor secondary() {
    return secondary;
  }

  @NonNull
  public DynamicColor onSecondary() {
    return onSecondary;
  }

  @NonNull
  public DynamicColor secondaryContainer() {
    return secondaryContainer;
  }

  @NonNull
  public DynamicColor onSecondaryContainer() {
    return onSecondaryContainer;
  }

  @NonNull
  public DynamicColor tertiary() {
    return tertiary;
  }

  @NonNull
  public DynamicColor onTertiary() {
    return onTertiary;
  }

  @NonNull
  public DynamicColor tertiaryContainer() {
    return tertiaryContainer;
  }

  @NonNull
  public DynamicColor onTertiaryContainer() {
    return onTertiaryContainer;
  }

  @NonNull
  public DynamicColor error() {
    return error;
  }

  @NonNull
  public DynamicColor onError() {
    return onError;
  }

  @NonNull
  public DynamicColor errorContainer() {
    return errorContainer;
  }

  @NonNull
  public DynamicColor onErrorContainer() {
    return onErrorContainer;
  }

  @NonNull
  public DynamicColor primaryFixed() {
    return primaryFixed;
  }

  @NonNull
  public DynamicColor primaryFixedDim() {
    return primaryFixedDim;
  }

  @NonNull
  public DynamicColor onPrimaryFixed() {
    return onPrimaryFixed;
  }

  @NonNull
  public DynamicColor onPrimaryFixedVariant() {
    return onPrimaryFixedVariant;
  }

  @NonNull
  public DynamicColor secondaryFixed() {
    return secondaryFixed;
  }

  @NonNull
  public DynamicColor secondaryFixedDim() {
    return secondaryFixedDim;
  }

  @NonNull
  public DynamicColor onSecondaryFixed() {
    return onSecondaryFixed;
  }

  @NonNull
  public DynamicColor onSecondaryFixedVariant() {
    return onSecondaryFixedVariant;
  }

  @NonNull
  public DynamicColor tertiaryFixed() {
    return tertiaryFixed;
  }

  @NonNull
  public DynamicColor tertiaryFixedDim() {
    return tertiaryFixedDim;
  }

  @NonNull
  public DynamicColor onTertiaryFixed() {
    return onTertiaryFixed;
  }

  @NonNull
  public DynamicColor onTertiaryFixedVariant() {
    return onTertiaryFixedVariant;
  }

  @NonNull
  public DynamicColor controlActivated() {
    return controlActivated;
  }

  @NonNull
  public DynamicColor controlNormal() {
    return controlNormal;
  }

  @NonNull
  public DynamicColor controlHighlight() {
    return controlHighlight;
  }

  @NonNull
  public DynamicColor textPrimaryInverse() {
    return textPrimaryInverse;
  }

  @NonNull
  public DynamicColor textSecondaryAndTertiaryInverse() {
    return textSecondaryAndTertiaryInverse;
  }

  @NonNull
  public DynamicColor textPrimaryInverseDisableOnly() {
    return textPrimaryInverseDisableOnly;
  }

  @NonNull
  public DynamicColor textSecondaryAndTertiaryInverseDisabled() {
    return textSecondaryAndTertiaryInverseDisabled;
  }

  @NonNull
  public DynamicColor textHintInverse() {
    return textHintInverse;
  }

  private boolean isFidelity(DynamicScheme scheme) {
    if (this.isExtendedFidelity
        && scheme.variant != Variant.MONOCHROME
        && scheme.variant != Variant.NEUTRAL) {
      return true;
    }
    return scheme.variant == Variant.FIDELITY || scheme.variant == Variant.CONTENT;
  }

  private static boolean isMonochrome(DynamicScheme scheme) {
    return scheme.variant == Variant.MONOCHROME;
  }

  static double findDesiredChromaByTone(
      double hue, double chroma, double tone, boolean byDecreasingTone) {
    double answer = tone;

    Hct closestToChroma = Hct.from(hue, chroma, tone);
    if (closestToChroma.getChroma() < chroma) {
      double chromaPeak = closestToChroma.getChroma();
      while (closestToChroma.getChroma() < chroma) {
        answer += byDecreasingTone ? -1.0 : 1.0;
        Hct potentialSolution = Hct.from(hue, chroma, answer);
        if (chromaPeak > potentialSolution.getChroma()) {
          break;
        }
        if (Math.abs(potentialSolution.getChroma() - chroma) < 0.4) {
          break;
        }

        double potentialDelta = Math.abs(potentialSolution.getChroma() - chroma);
        double currentDelta = Math.abs(closestToChroma.getChroma() - chroma);
        if (potentialDelta < currentDelta) {
          closestToChroma = potentialSolution;
        }
        chromaPeak = Math.max(chromaPeak, potentialSolution.getChroma());
      }
    }

    return answer;
  }
}
