package com.pennywiseai.tracker.ui.components

import android.animation.ValueAnimator
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.lerp
import kotlin.math.sin

/**
 * A slow liquid sphere in the theme's colours: calm while idle, livelier as [activity] nears 1.
 * Ported from beUI's Voice Orb (https://beui.dev/components/agents/voice-orb, MIT License,
 * Copyright (c) beUI). Below Android 13, which has no runtime shaders, it's a breathing gradient.
 */
@Composable
fun AgentOrb(activity: Float, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val base = colors.primary
    val light = lerp(colors.tertiaryContainer, Color.White, 0.35f)
    val dark = lerp(colors.tertiary, Color.Black, 0.35f)
    val energy by animateFloatAsState(activity.coerceIn(0f, 1f), spring(stiffness = 60f), label = "orbEnergy")

    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        if (!ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect // "remove animations" keeps it still
        var previous = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            time += ((now - previous) / 1e9f).coerceAtMost(0.05f) * (1f + energy * 0.6f)
            previous = now
        }
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ShaderOrb(modifier, base, light, dark, time = { time }, energy = { energy })
    } else {
        Spacer(modifier.drawBehind {
            val r = size.minDimension / 2 * (0.91f + sin(time * 1.4f) * 0.012f + energy * 0.03f)
            val drift = Offset(sin(time * 0.6f) * r * 0.25f, sin(time * 0.45f + 1f) * r * 0.2f)
            drawCircle(
                Brush.radialGradient(listOf(light, base, dark), center = center - Offset(r * 0.35f, r * 0.4f) + drift, radius = r * 1.7f),
                radius = r
            )
        })
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun ShaderOrb(modifier: Modifier, base: Color, light: Color, dark: Color, time: () -> Float, energy: () -> Float) {
    val shader = remember { RuntimeShader(ORB) }
    val brush = remember(shader) { ShaderBrush(shader) }
    Spacer(modifier.drawBehind {
        shader.setFloatUniform("u_resolution", size.width, size.height)
        shader.setFloatUniform("u_time", time())
        shader.setFloatUniform("u_activity", energy())
        shader.setFloatUniform("u_base", base.red, base.green, base.blue)
        shader.setFloatUniform("u_light", light.red, light.green, light.blue)
        shader.setFloatUniform("u_dark", dark.red, dark.green, dark.blue)
        drawRect(brush)
    })
}

private const val ORB = """
uniform float2 u_resolution;
uniform float u_time;
uniform float u_activity;
uniform float3 u_base;
uniform float3 u_light;
uniform float3 u_dark;

float hash(float3 p) {
  p = fract(p * 0.1031);
  p += dot(p, p.yzx + 33.33);
  return fract((p.x + p.y) * p.z);
}
float noise(float3 p) {
  float3 i = floor(p);
  float3 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  return mix(mix(mix(hash(i), hash(i + float3(1,0,0)), f.x),
                 mix(hash(i + float3(0,1,0)), hash(i + float3(1,1,0)), f.x), f.y),
             mix(mix(hash(i + float3(0,0,1)), hash(i + float3(1,0,1)), f.x),
                 mix(hash(i + float3(0,1,1)), hash(i + float3(1,1,1)), f.x), f.y), f.z);
}
float fbm(float3 p) {
  return noise(p) * 0.57 + noise(p * 2.03 + 7.2) * 0.28 + noise(p * 4.07 + 3.1) * 0.15;
}
float sq(float x) { return x * x; }

half4 main(float2 at) {
  float2 p = (at * 2.0 - u_resolution) / min(u_resolution.x, u_resolution.y);
  p.y = -p.y;
  float t = u_time * 0.38;
  float angle = atan(p.y, p.x);
  float breath = sin(u_time * 1.4) * 0.008;
  float ripple = sin(angle * 3.0 + t * 2.1) * 0.55
               + sin(angle * 5.0 - t * 1.7) * 0.30
               + sin(angle * 2.0 + t) * 0.15;
  p /= 0.91 + breath + u_activity * 0.025 + ripple * (0.004 + u_activity * 0.024);
  float r2 = dot(p, p);
  float aa = 3.0 / min(u_resolution.x, u_resolution.y);
  float alpha = 1.0 - smoothstep(1.0 - aa, 1.0, r2);
  if (alpha <= 0.0) { return half4(0.0); }
  float3 normal = float3(p, sqrt(max(0.0, 1.0 - r2)));
  float3 flow = float3(normal.xy * 1.65, normal.z * 1.4);
  flow.xy += float2(sin(normal.y * 2.6 + t), cos(normal.x * 2.3 - t * 0.8)) * (0.25 + u_activity * 0.22);
  float3 warp = float3(noise(flow + float3(0.0, t, t * 0.3)),
                       noise(flow + float3(4.7, -t * 0.7, t)),
                       noise(flow + float3(t * 0.5, 9.2, -t))) - 0.5;
  float pigment = fbm(flow + warp * 1.4 + float3(t * 0.3, -t * 0.2, t * 0.4));
  float fold = normal.x * 0.50 + normal.y * 0.32 + sin(normal.y * 2.6 - t) * 0.30 + (pigment - 0.5) * 0.65;
  float3 color = mix(u_dark, u_base, smoothstep(-0.30, 0.42, fold));
  color = mix(color, u_light, smoothstep(0.40, 0.82, pigment) * 0.34);
  float diffuse = max(0.0, dot(normal, normalize(float3(-0.4, 0.65, 1.0))));
  color *= 0.64 + 0.46 * diffuse;
  float shine = exp(-sq((fold + 0.06) * 8.0)) * pow(max(normal.z, 0.0001), 0.65);
  float innerLight = exp(-sq((fold - 0.28) * 4.0)) * normal.z;
  color = mix(color, u_light, innerLight * (0.18 + u_activity * 0.16));
  color = mix(color, mix(u_light, float3(1.0), 0.55), shine * 0.78);
  float gleam = pow(max(0.0001, dot(normal, normalize(float3(-0.45, 0.55, 1.0)))), 24.0);
  color += gleam * 0.16;
  float rim = pow(max(0.0001, 1.0 - normal.z), 3.0);
  color = mix(color, u_light, rim * (0.36 + 0.25 * max(0.0, -normal.x)));
  color += (hash(float3(at, 1.0)) - 0.5) * 0.032;
  return half4(half3(clamp(color, 0.0, 1.0) * alpha), half(alpha));
}
"""
