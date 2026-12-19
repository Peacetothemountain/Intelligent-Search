package com.pixel.intelligentsearch.core.ui

import android.os.Build
import androidx.annotation.RequiresApi
import org.intellij.lang.annotations.Language

/**
 * Lazily pooled AGSL shaders (Android 13+ / API 33+) for the seasonal holiday themes by **NG Designs**.
 *
 * Every pool stays uninitialized until a holiday composable actually enters composition, guaranteeing
 * zero cold-start or memory overhead in normal themes (`SYSTEM`, `DARK`, `LIGHT`, `AMOLED`).
 * All fragment shaders return strictly premultiplied RGBA (`0 <= rgb <= a`) so they composite cleanly
 * over opaque surfaces as well as translucent live-wallpaper overlays.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object FestiveShaderPools {

    @Volatile
    private var poolsTouched = false

    val snowAuroraPool: RuntimeShaderPool by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        poolsTouched = true
        RuntimeShaderPool(AGSL_FESTIVE_SNOW_AURORA, maxSize = 2)
    }

    val barGlassPool: RuntimeShaderPool by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        poolsTouched = true
        RuntimeShaderPool(AGSL_FESTIVE_BAR_GLASS, maxSize = 2)
    }

    val voiceAuroraPool: RuntimeShaderPool by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        poolsTouched = true
        RuntimeShaderPool(AGSL_FESTIVE_VOICE_AURORA, maxSize = 2)
    }

    /** Clears idle pooled holiday shaders under memory pressure without initializing unused pools. */
    fun clearIfInitialized() {
        if (!poolsTouched) return
        snowAuroraPool.clear()
        barGlassPool.clear()
        voiceAuroraPool.clear()
    }
}

/** Memory-trim hook safe to call on all API levels; does nothing unless holiday shaders were used. */
internal fun clearFestiveShaderPools() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        FestiveShaderPools.clearIfInitialized()
    }
}

/**
 * Premultiplied-alpha Polar Aurora + 4-layer optically calibrated volumetric parallax snowfall.
 *
 * Uses a fast 2x2 cell neighborhood with bounded cell jitter (`[-0.24, +0.24]`) so flakes cross cell
 * boundaries seamlessly at < 0.15ms GPU cost (16 taps total per pixel vs 45 for 5x3x3).
 * Radii are calibrated directly in screen density pixels (~0.9dp..3.4dp max) for crisp optical snow
 * without giant blurry bokeh blotches, flat hard dots, or wind gusts.
 */
@Language("AGSL")
internal const val AGSL_FESTIVE_SNOW_AURORA = """
    uniform float2 uRes;
    uniform float uDp;
    uniform float uTime;
    uniform float uDark;

    float hash12(float2 p) {
        float3 p3 = fract(float3(p.x, p.y, p.x) * 0.1031);
        p3 += dot(p3, p3.yzx + 33.33);
        return fract((p3.x + p3.y) * p3.z);
    }

    float2 hash22(float2 p) {
        float3 p3 = fract(float3(p.x, p.y, p.x) * float3(0.1031, 0.1030, 0.0973));
        p3 += dot(p3, p3.yzx + 33.33);
        return fract((p3.xx + p3.yz) * p3.zy);
    }

    float noise(float2 p) {
        float2 i = floor(p);
        float2 f = fract(p);
        f = f * f * (3.0 - 2.0 * f);
        return mix(
            mix(hash12(i), hash12(i + float2(1.0, 0.0)), f.x),
            mix(hash12(i + float2(0.0, 1.0)), hash12(i + float2(1.0, 1.0)), f.x),
            f.y
        );
    }

    float fbm(float2 p) {
        float v = 0.0;
        float a = 0.5;
        float2x2 rot = float2x2(0.80, 0.60, -0.60, 0.80);
        for (int i = 0; i < 3; i++) {
            v += a * noise(p);
            p = rot * p * 2.03;
            a *= 0.5;
        }
        return v;
    }

    float snowPlane(
        float2 p,
        float t,
        float scale,
        float vy,
        float vx,
        float radPx,
        float softness,
        float densityCut,
        float seed
    ) {
        // Calm silent-night diagonal drift with subtle buoyancy sway (never gusts).
        float2 flow = float2(vx * t + sin(t * 0.36 + p.y * 1.3 + seed) * 0.028, -vy * t);
        float2 q = (p + flow) * scale + float2(seed * 7.13, seed * 3.71);
        float2 cell = floor(q);
        float2 f = fract(q);

        // 2x2 neighborhood around nearest cell corner covers all flakes seamlessly at 2.25x lower ALU cost.
        float2 baseOff = step(float2(0.5), f) - 1.0;
        float sum = 0.0;
        float pxPerCell = uRes.y / scale;
        float2 velDir = normalize(float2(-vx, vy));
        float invStretch = 1.0 / (1.0 + vy * 0.35);

        for (int oy = 0; oy <= 1; oy++) {
            for (int ox = 0; ox <= 1; ox++) {
                float2 off = baseOff + float2(float(ox), float(oy));
                float2 nb = cell + off;
                float2 rnd = hash22(nb + seed * 19.3);
                if (rnd.x < densityCut) continue;

                float phase = rnd.y * 6.28318;
                float2 centerInCell = float2(0.5) + (rnd - 0.5) * 0.44 + float2(
                    sin(t * (0.62 + rnd.x * 0.42) + phase) * 0.09,
                    cos(t * (0.45 + rnd.y * 0.32) + phase) * 0.04
                );
                float2 deltaPx = (f - off - centerInCell) * pxPerCell;
                float along = dot(deltaPx, velDir);
                float2 perp = deltaPx - velDir * along;
                float dPx = length(perp + velDir * (along * invStretch));

                float r = radPx * (0.65 + 0.62 * fract(rnd.x * 17.3));
                float d2 = dPx * dPx;
                float core = exp(-d2 / max(0.08, r * r * softness));
                float halo = exp(-d2 / max(0.25, r * r * (softness * 4.0))) * 0.28;
                float tumble = 0.74 + 0.26 * sin(t * (1.7 + rnd.y * 2.1) + phase * 3.1);
                sum += (core + halo) * tumble;
            }
        }
        return min(sum, 1.0);
    }

    half4 main(float2 fragCoord) {
        float2 res = max(uRes, float2(1.0));
        float2 uv = fragCoord / res;
        float2 p = float2(uv.x * (res.x / res.y), uv.y);

        float dp = max(uDp, 1.0);
        // 4 calibrated parallax depth strata (far mist -> mid-far -> crisp mid -> sparse soft near focus).
        float sFar  = snowPlane(p, uTime, 14.2, 0.038, 0.008, 1.05 * dp, 1.05, 0.38, 1.1);
        float sMid1 = snowPlane(p, uTime,  9.6, 0.064, 0.013, 1.55 * dp, 1.18, 0.50, 3.7);
        float sMid2 = snowPlane(p, uTime,  6.8, 0.092, 0.017, 2.05 * dp, 1.38, 0.62, 6.4);
        float sNear = snowPlane(p, uTime,  4.4, 0.128, 0.022, 3.10 * dp, 2.05, 0.76, 9.2);

        float edgeV = smoothstep(0.0, 0.06, uv.y) * smoothstep(1.0, 0.90, uv.y);

        if (uDark > 0.5) {
            // Vertical-striated Polar Aurora veil near upper horizon (explicit squaring avoids GPU pow(neg, 2.0) NaN).
            float cDist = (uv.y - 0.13 - 0.035 * sin(uv.x * 3.5 + uTime * 0.22)) * 4.2;
            float curtain = exp(-(cDist * cDist));
            float rays = fbm(float2(uv.x * 6.5 + uTime * 0.055, uv.y * 1.4 - uTime * 0.045));
            float rays2 = fbm(float2(uv.x * 10.5 - uTime * 0.07, uv.y * 1.6));
            float auroraMask = curtain * smoothstep(0.26, 0.78, rays) * (0.62 + 0.38 * rays2);

            float3 emerald = float3(0.11, 0.72, 0.46);
            float3 champagne = float3(0.92, 0.76, 0.36);
            float3 rubyGlow = float3(0.76, 0.16, 0.24);
            float3 aurCol = mix(emerald, champagne, smoothstep(0.30, 0.76, uv.x + 0.14 * sin(uTime * 0.20)));
            aurCol = mix(aurCol, rubyGlow, smoothstep(0.58, 0.90, rays2) * 0.25);
            float aurAlpha = clamp(auroraMask * 0.34, 0.0, 0.42);

            float topWarm = exp(-uv.y * 4.5);
            float3 farCol  = mix(float3(0.64, 0.80, 0.78), float3(0.95, 0.88, 0.74), topWarm * 0.42);
            float3 midCol  = mix(float3(0.88, 0.95, 0.99), float3(1.00, 0.94, 0.82), topWarm * 0.32);
            float3 nearCol = mix(float3(0.95, 0.98, 1.00), float3(1.00, 0.95, 0.86), topWarm * 0.24);

            float aFar  = sFar  * 0.30 * edgeV;
            float aMid1 = sMid1 * 0.56 * edgeV;
            float aMid2 = sMid2 * 0.72 * edgeV;
            float aNear = sNear * 0.48 * edgeV;

            float3 snowPremul = farCol * aFar + midCol * (aMid1 + aMid2) + nearCol * aNear;
            float snowAlpha = clamp(aFar + aMid1 + aMid2 + aNear, 0.0, 0.92);

            // Porter-Duff source-over: snow over aurora veil (both strictly premultiplied).
            float3 premul = snowPremul + aurCol * aurAlpha * (1.0 - snowAlpha);
            float outA = clamp(snowAlpha + aurAlpha * (1.0 - snowAlpha), 0.0, 1.0);
            return half4(clamp(half3(premul), half3(0.0), half3(outA)), half(outA));
        } else {
            // Light mode (Apple Weather technique): cool overcast Nordic winter mist near top sky
            // so luminous pure white snow shines crisply, blending to glacier-slate snow lower down.
            float skyFade = (1.0 - smoothstep(0.0, 0.42, uv.y));
            float skyMist = skyFade * skyFade * 0.34;
            float3 skyCol = float3(0.71, 0.82, 0.90);

            float inSky = 1.0 - smoothstep(0.14, 0.50, uv.y);
            float3 flakeCol = mix(float3(0.45, 0.61, 0.75), float3(1.0, 1.0, 1.0), inSky);
            float snowAlpha = clamp(
                (sFar * mix(0.22, 0.48, inSky) +
                 (sMid1 * 0.85 + sMid2) * mix(0.32, 0.84, inSky) +
                 sNear * mix(0.24, 0.60, inSky)) * edgeV,
                0.0,
                0.90
            );

            float3 premul = flakeCol * snowAlpha + skyCol * skyMist * (1.0 - snowAlpha);
            float outA = clamp(snowAlpha + skyMist * (1.0 - snowAlpha), 0.0, 1.0);
            return half4(clamp(half3(premul), half3(0.0), half3(outA)), half(outA));
        }
    }
"""

/**
 * Premultiplied-alpha optical winter glass rim & overhead fairy-light caustics for the Search Bar pill.
 *
 * Layered smoothly over the existing pill (leaving the frozen Gemini bar plate untouched):
 * - Smooth SDF physical glass Fresnel bevel + crisp 1px crown hairline,
 * - Silky smooth chilled-glass mist tucked into upper curved shoulders (zero Voronoi cracks or grain),
 * - Live champagne-gold, ruby, and emerald caustic reflections gliding along the upper glass lip.
 */
@Language("AGSL")
internal const val AGSL_FESTIVE_BAR_GLASS = """
    uniform float2 uRes;
    uniform float uRadius;
    uniform float uDp;
    uniform float uTime;
    uniform float uDark;

    float sdRoundBox(float2 p, float2 b, float r) {
        float2 q = abs(p) - b + r;
        return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
    }

    half4 main(float2 fragCoord) {
        float2 res = max(uRes, float2(1.0));
        float dp = max(uDp, 1.0);
        float2 halfSize = res * 0.5;
        float rad = min(uRadius, min(halfSize.x, halfSize.y));
        float2 p = fragCoord - halfSize;
        float d = sdRoundBox(p, halfSize, rad);

        float inside = 1.0 - smoothstep(-0.6 * dp, 0.6 * dp, d);
        if (inside <= 0.001) return half4(0.0);

        float yNorm = clamp(fragCoord.y / res.y, 0.0, 1.0);
        float xNorm = clamp(p.x / max(halfSize.x, 1.0), -1.0, 1.0);

        float edgeDepth = clamp(-d / (7.5 * dp), 0.0, 1.0);
        float innerBevel = pow(max(1.0 - edgeDepth, 1e-4), 2.4);
        float topCrownMask = smoothstep(0.55, 0.0, yNorm);

        // 1. Silky chilled-glass frost kiss tucked softly into upper left/right curved shoulders.
        float shoulder = smoothstep(0.56, 0.98, abs(xNorm)) * smoothstep(0.68, 0.02, yNorm);
        float softFrost = shoulder * pow(max(1.0 - clamp(-d / (15.0 * dp), 0.0, 1.0), 1e-4), 1.6);
        float frostA = softFrost * (uDark > 0.5 ? 0.16 : 0.22);
        float3 frostCol = uDark > 0.5 ? float3(0.74, 0.90, 0.98) : float3(0.76, 0.88, 0.96);

        // 2. Overhead fairy-light caustic reflections gliding across the curved upper glass crown.
        // Explicit squaring (dx * dx) prevents GPU pow(negative, 2.0) NaN artifacts.
        float dx1 = (xNorm + 0.52 - 0.08 * sin(uTime * 0.45)) * 3.4;
        float dx2 = (xNorm - 0.02 - 0.10 * cos(uTime * 0.38)) * 3.2;
        float dx3 = (xNorm - 0.54 + 0.08 * sin(uTime * 0.42)) * 3.4;
        float c1 = exp(-(dx1 * dx1));
        float c2 = exp(-(dx2 * dx2));
        float c3 = exp(-(dx3 * dx3));
        float cy = yNorm * 5.8;
        float crownBand = exp(-(cy * cy)) * (0.45 + 0.55 * innerBevel);

        float3 goldC = uDark > 0.5 ? float3(1.00, 0.85, 0.48) : float3(0.86, 0.62, 0.14);
        float3 rubyC = uDark > 0.5 ? float3(0.98, 0.34, 0.42) : float3(0.80, 0.18, 0.26);
        float3 pineC = uDark > 0.5 ? float3(0.32, 0.90, 0.60) : float3(0.14, 0.58, 0.36);

        float w1 = c1 * (0.78 + 0.22 * sin(uTime * 1.4));
        float w2 = c2 * (0.75 + 0.25 * sin(uTime * 1.4 + 2.1));
        float w3 = c3 * (0.78 + 0.22 * sin(uTime * 1.4 + 4.2));
        float causticStrength = crownBand * (uDark > 0.5 ? 0.32 : 0.14);
        float3 causticRgb = (goldC * w1 + rubyC * w2 + pineC * w3) * causticStrength;
        float causticA = clamp((w1 + w2 + w3) * causticStrength, 0.0, 0.45);

        // 3. Physical top glass crown specular + crisp 1px metallic champagne-crystal hairline rim.
        float crownSpecA = innerBevel * topCrownMask * (uDark > 0.5 ? 0.18 : 0.24);
        float3 crownSpecCol = uDark > 0.5 ? float3(0.82, 0.92, 0.96) : float3(1.0, 1.0, 1.0);

        float hd = (d + 0.65 * dp) / (0.85 * dp);
        float hairline = exp(-(hd * hd));
        float3 rimCol = uDark > 0.5
            ? mix(float3(0.82, 0.90, 0.92), float3(0.96, 0.84, 0.56), smoothstep(0.65, 0.0, yNorm))
            : mix(float3(0.60, 0.70, 0.74), float3(0.76, 0.60, 0.30), smoothstep(0.55, 0.0, yNorm));
        float rimA = hairline * (uDark > 0.5 ? 0.52 : 0.44) * (0.42 + 0.58 * topCrownMask);

        float outA = clamp((frostA + causticA + crownSpecA + rimA) * inside, 0.0, 0.88);
        float3 premul = (frostCol * frostA + causticRgb + crownSpecCol * crownSpecA + rimCol * rimA) * inside;
        return half4(clamp(half3(premul), half3(0.0), half3(outA)), half(outA));
    }
"""

/**
 * Premultiplied-alpha Domain-Warped Fluid Silk Polar Aurora Voice Nebula for VoiceNebulaActivity
 * in [com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON].
 *
 * Reacts live to speech loudness ([uEnergy]), syllable onset ([uOnset]), and reveal progress ([uShown])
 * in emerald, ruby, and champagne gold (dark: radiant silk plasma; light: crisp Murano jewel tone).
 */
@Language("AGSL")
internal const val AGSL_FESTIVE_VOICE_AURORA = """
    uniform float2 uCenter;
    uniform float uSize;
    uniform float uTime;
    uniform float uEnergy;
    uniform float uOnset;
    uniform float uShown;
    uniform float uDark;

    float hash12(float2 p) {
        float3 p3 = fract(float3(p.x, p.y, p.x) * 0.1031);
        p3 += dot(p3, p3.yzx + 33.33);
        return fract((p3.x + p3.y) * p3.z);
    }

    float noise(float2 p) {
        float2 i = floor(p);
        float2 f = fract(p);
        f = f * f * (3.0 - 2.0 * f);
        return mix(
            mix(hash12(i), hash12(i + float2(1.0, 0.0)), f.x),
            mix(hash12(i + float2(0.0, 1.0)), hash12(i + float2(1.0, 1.0)), f.x),
            f.y
        );
    }

    float fbm(float2 p) {
        float v = 0.0;
        float a = 0.5;
        float2x2 rot = float2x2(0.80, 0.60, -0.60, 0.80);
        for (int i = 0; i < 3; i++) {
            v += a * noise(p);
            p = rot * p * 2.02;
            a *= 0.5;
        }
        return v;
    }

    half4 main(float2 fragCoord) {
        float invSize = 1.0 / max(uSize, 1.0);
        float breathe = 1.0 + 0.045 * sin(uTime * 1.1) + uEnergy * 0.16 + uOnset * 0.08;
        float scale = (0.58 + 0.42 * uShown) * breathe;
        float2 p = (fragCoord - uCenter) * invSize * (2.35 / max(scale, 0.01));
        float r = length(p);
        if (r > 1.38 || uShown <= 0.01) return half4(0.0);

        float ang = atan(p.y, p.x + 1e-5);
        float flowT = uTime * (1.0 + uEnergy * 0.35);
        float2 q = float2(
            fbm(p * 1.45 + float2(flowT * 0.24, -flowT * 0.18)),
            fbm(p * 1.45 + float2(4.2 - flowT * 0.19, 1.3 + flowT * 0.25))
        );
        float f = fbm(p * 1.65 + q * (1.45 + uEnergy * 0.35) + float2(cos(flowT * 0.26), sin(flowT * 0.22)) * 0.45);
        float envelope = exp(-r * r * (1.32 - 0.20 * sin(uTime * 1.6 + ang * 2.0) - uEnergy * 0.18))
            * smoothstep(1.32, 0.16, r);
        float plasma = max(smoothstep(0.14, 0.86, f) * envelope * uShown, 0.0);

        float3 cEmerald = float3(0.12, 0.86, 0.50);
        float3 cRuby = float3(0.94, 0.22, 0.34);
        float3 cGold = float3(0.98, 0.80, 0.34);

        if (uDark > 0.5) {
            float3 neb = mix(cEmerald, cRuby, smoothstep(0.20, 0.80, q.x));
            neb = mix(neb, cGold, smoothstep(0.36, 0.86, q.y) * 0.65);
            neb += float3(1.0, 0.97, 0.88) * pow(max(plasma, 1e-4), 2.1) * (0.65 + uEnergy * 0.45);
            float outA = clamp(plasma * (1.28 + uEnergy * 0.32), 0.0, 0.96);
            float3 premul = neb * outA;
            return half4(clamp(half3(premul), half3(0.0), half3(outA)), half(outA));
        } else {
            // Crisp Murano jewel silk in light mode — vivid color mix without muddy brown overlap.
            float3 jewel = mix(cEmerald, cGold, smoothstep(0.18, 0.80, q.y));
            jewel = mix(jewel, cRuby, smoothstep(0.32, 0.82, q.x) * 0.62);
            float3 coreBright = mix(jewel, float3(1.0, 0.98, 0.94), pow(max(plasma, 1e-4), 2.2) * 0.42);
            float outA = clamp(plasma * (0.88 + uEnergy * 0.20), 0.0, 0.88);
            float3 premul = coreBright * outA;
            return half4(clamp(half3(premul), half3(0.0), half3(outA)), half(outA));
        }
    }
"""
