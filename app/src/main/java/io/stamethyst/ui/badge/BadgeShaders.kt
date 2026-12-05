package io.stamethyst.ui.badge

/**
 * GLSL ES 1.00 shaders for the Direction-C 3D medallion:
 * - Pass 1 (COIN_*): Photographic champagne-gold MatCap + gold-flecked starry amethyst ring
 *   + analytical tapered crescent V-grooves, sculpted front and engraved Roman tier plate.
 *   The last coin indices are depth-tested luminous halos, composited over the opaque relief.
 * - Pass 2 (SHELL_*): 24-shell 3D extruded bevelled metallic SDF lettering on the reverse face.
 */
internal object BadgeShaders {

    private const val FRAG_PRECISION = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
"""

    const val COIN_VERT = """
attribute vec3 aPos;
attribute vec3 aNor;
attribute vec3 aTan;
attribute vec2 aUv;
attribute vec2 aMeta;

uniform mat4 uProj;
uniform mat4 uModel;
uniform mat3 uNormalMat;

varying vec3 vViewPos;
varying vec3 vLocalPos;
varying vec3 vViewNor;
varying vec3 vViewTan;
varying vec2 vUv;
varying vec2 vMeta;

void main() {
  vec4 vp = uModel * vec4(aPos, 1.0);
  vViewPos = vp.xyz;
  vLocalPos = aPos;
  vViewNor = normalize(uNormalMat * aNor);
  vViewTan = normalize(uNormalMat * aTan);
  vUv = aUv;
  vMeta = aMeta;
  gl_Position = uProj * vp;
}
"""

    const val COIN_FRAG = FRAG_PRECISION + """
varying vec3 vViewPos;
varying vec3 vLocalPos;
varying vec3 vViewNor;
varying vec3 vViewTan;
varying vec2 vUv;
varying vec2 vMeta;

uniform sampler2D uMatcap;
uniform sampler2D uStarryTex;
uniform sampler2D uBackSdf;
uniform sampler2D uRomanTex;
uniform sampler2D uFront;
uniform bool uHasFront;
uniform int uFrontDie;
uniform bool uDormant;

uniform int uAlloy;
uniform int uRingTheme;
uniform float uSpecBoost;
uniform float uFlash;

const float PI = 3.14159265359;

float hash21(vec2 p) {
  p = fract(p * vec2(123.34, 456.21));
  p += dot(p, p + 45.32);
  return fract(p.x * p.y);
}

vec3 applyAlloyTint(vec3 goldCol) {
  float lum = dot(goldCol, vec3(0.299, 0.587, 0.114));
  if (uAlloy == 0) return goldCol;
  if (uAlloy == 1) return mix(vec3(lum), goldCol * vec3(1.06, 0.85, 0.84), 0.92);
  if (uAlloy == 2) return vec3(lum * 0.98, lum * 1.01, lum * 1.07);
  return pow(max(vec3(lum * 0.62, lum * 0.65, lum * 0.74), vec3(0.0001)), vec3(1.18)) * 1.15;
}

vec3 sampleRawGoldMatcap(vec3 viewNormal, vec3 viewDir, float xBias, float yBias, float perspStrength) {
  vec3 r = reflect(-viewDir, viewNormal);
  float m = 2.0 * sqrt(r.x * r.x + r.y * r.y + (r.z + 1.0) * (r.z + 1.0));
  vec2 refUv = r.xy / max(m, 0.001);
  vec2 norUv = viewNormal.xy * 0.45;
  vec2 mxy = mix(norUv, refUv * 0.90, perspStrength);
  mxy.x += xBias;
  mxy.y += yBias;
  float ml = length(mxy);
  if (ml > 0.46) mxy *= (0.46 / ml);
  vec2 uv = vec2(0.5 + mxy.x, 0.5 - mxy.y);
  vec3 col = texture2D(uMatcap, uv).rgb;
  if (uFlash > 0.001) {
    float sw = (r.x - (uFlash * 2.6 - 1.3)) * 4.2;
    col += vec3(1.1, 0.98, 0.78) * exp(-(sw * sw)) * sin(uFlash * PI) * 0.85;
  }
  return col;
}

vec3 sampleGoldMatcap(vec3 viewNormal, vec3 viewDir, float xBias, float yBias, float perspStrength) {
  return applyAlloyTint(sampleRawGoldMatcap(viewNormal, viewDir, xBias, yBias, perspStrength));
}

// Contact shadow of the pointed arch and the flared stairs on the satin field.
float gateCastShadow(vec2 p) {
  vec2 q = p + vec2(0.022, 0.030);
  float t = clamp((q.y - 0.10) / 0.70, 0.0, 1.0);
  float arch = abs(q.x) - 0.395 * (1.0 - pow(t, 1.65));
  arch = max(arch, max(q.y - 0.81, -0.36 - q.y));
  float stair = max(abs(q.x) - (0.13 - q.y * 0.54), max(q.y + 0.11, -0.58 - q.y));
  return mix(0.51, 1.0, smoothstep(-0.014, 0.035, min(arch, stair)));
}

float frontCastShadow(vec2 p) {
  if (uFrontDie == 1) return gateCastShadow(p);
  if (uFrontDie == 4) {
    vec2 q = p + vec2(0.02, 0.026);
    float leaf = q.y - abs(q.x) * 0.25;
    float book = max(abs(q.x) - 0.54, max(leaf - 0.16, -0.61 - leaf));
    vec2 pen = q - vec2(0.014, -0.14);
    float along = dot(pen, vec2(0.52, 0.85));
    float across = abs(dot(pen, vec2(0.85, -0.52)));
    float nib = max(across - 0.09, max(-along, along - 0.89));
    return mix(0.59, 1.0, smoothstep(-0.015, 0.046, min(book, nib)));
  }
  if (uFrontDie == 2) {
    vec2 q = p + vec2(0.024, 0.030);
    float width = mix(0.38, 0.52, smoothstep(-0.55, -0.13, q.y));
    width -= 0.11 * smoothstep(-0.09, 0.10, q.y);
    float caseD = max(abs(q.x) - width, max(q.y - 0.15, -0.55 - q.y));
    vec2 stone = q + vec2(0.025, -0.414);
    float stoneD = (abs(stone.x + stone.y * 0.10) / 0.245 + abs(stone.y) / 0.34 - 1.0) * 0.21;
    return mix(0.54, 1.0, smoothstep(-0.018, 0.052, min(caseD, stoneD)));
  }
  if (uFrontDie == 3) {
    vec2 q = p + vec2(0.020, 0.024);
    q.y -= mix(0.043, -0.037, smoothstep(-0.11, 0.11, q.x));
    float width = 0.045 + 0.50 * sin(clamp((q.y + 0.615) / 0.97, 0.0, 1.0) * 1.5708);
    float crown = 0.445 + 0.20 * pow(max(0.0, 1.0 - abs(q.x) / 0.55), 2.0);
    float shield = max(abs(q.x) - width, max(q.y - crown, -0.615 - q.y));
    return mix(0.48, 1.0, smoothstep(-0.018, 0.047, shield));
  }
  if (uFrontDie == 5) {
    vec2 q = p + vec2(0.020, 0.026);
    vec2 t = abs(q - vec2(0.0, -0.105));
    float oct = max(max(t.x - 0.525, t.y - 0.408), (t.x + t.y) * 0.7071 - 0.555);
    float chev = max(abs(q.x) + (q.y - 0.398) * 0.98, max(0.186 - q.y - abs(q.x) * 0.98, -0.082 - q.y));
    vec2 ac = q - vec2(0.0, 0.025);
    float ar = length(ac);
    float ang = abs(atan(ac.x, max(ac.y, 0.001)));
    float arc1 = max(abs(ar - 0.468) - 0.026, (ang - 0.58) * 0.47);
    float arc2 = max(abs(ar - 0.576) - 0.023, (ang - 0.72) * 0.58);
    float d = min(min(oct, chev), min(arc1, arc2));
    return mix(0.52, 1.0, smoothstep(-0.016, 0.048, d));
  }
  if (uFrontDie == 6) {
    vec2 q = p + vec2(0.020, 0.026);
    float ringD = length(q) - 0.555;
    float starV = max(abs(q.x) - 0.125 * (1.0 - abs(q.y) / 0.635), abs(q.y) - 0.625);
    float starH = max(abs(q.y) - 0.125 * (1.0 - abs(q.x) / 0.585), abs(q.x) - 0.575);
    float d = min(ringD, min(starV, starH));
    return mix(0.50, 1.0, smoothstep(-0.016, 0.050, d));
  }
  return 1.0;
}

vec3 portalSky(vec2 p, vec3 N, vec3 V) {
  vec2 uv = p * 0.84 + vec2(0.35, 0.52) - V.xy * 0.026;
  vec3 stars = texture2D(uStarryTex, uv).rgb;
  float dust = max(stars.r, max(stars.g, stars.b));
  float horizon = exp(-8.0 * abs(p.y + 0.045));
  vec3 sky = vec3(0.024, 0.052, 0.128) + dust * vec3(0.21, 0.40, 0.72);
  sky += (horizon + smoothstep(0.31, 0.84, dust)) * vec3(0.065, 0.155, 0.21);
  // Fine concentric graticule around the pole star, fired into the enamel below the gold rays.
  float radius = length(p - vec2(0.0, 0.253));
  float orbit = min(abs(radius - 0.17), abs(radius - 0.193));
  sky += (1.0 - smoothstep(0.001, 0.0045, orbit)) * vec3(0.13, 0.26, 0.30);
  return sky + vec3(0.05, 0.12, 0.19) * pow(1.0 - max(dot(N, V), 0.0), 2.0);
}

void main() {
  // Premultiplied screen blend: a tight luminous core and a soft skirt, with no rectangular edge.
  if (vMeta.x < 0.0) {
    if (uDormant) discard;
    float r2 = dot(vUv, vUv);
    float halo = exp(-2.8 * r2) * (1.0 - smoothstep(0.45, 1.0, r2));
    float facing = max(0.0, dot(normalize(vViewNor), normalize(-vViewPos)));
    float rimMask = smoothstep(0.96, 0.88, length(vLocalPos.xy));
    float alpha = vMeta.y * halo * smoothstep(0.45, 0.85, facing) * rimMask;
    if (alpha < 0.003) discard;
    vec3 hue = vec3(1.0, 0.69, 0.22);
    if (uFrontDie == 1) hue = vec3(0.25, 0.78, 1.0);
    if (uFrontDie == 2) hue = vec3(0.77, 0.31, 1.0);
    if (uFrontDie == 3) hue = vec3(1.0, 0.41, 0.075);
    if (uFrontDie == 4) hue = vec3(0.17, 1.0, 0.77);
    if (uFrontDie == 5) hue = vec3(0.18, 0.96, 0.58);
    if (uFrontDie == 6) hue = vec3(1.00, 0.74, 0.24);
    gl_FragColor = vec4(hue * alpha, alpha);
    return;
  }
  vec3 N = normalize(vViewNor);
  vec3 V = normalize(-vViewPos);
  vec3 T = normalize(vViewTan - N * dot(vViewTan, N));
  vec3 B = normalize(-cross(N, T));

  float matId = vMeta.x;
  float ao = vMeta.y;
  vec3 col = vec3(0.0);

  if (uHasFront && vLocalPos.z >= 0.048 && (matId < 3.5 || matId > 5.5)) {
    vec2 uv = vec2(0.5 + 0.5 * vLocalPos.x, 0.5 - 0.5 * vLocalPos.y);
    vec3 enamel = texture2D(uFront, uv).rgb;
    vec3 light = normalize(vec3(-0.32, 0.52, 0.82));
    float diffuse = 0.80 + 0.24 * max(dot(N, light), 0.0);
    float sheen = pow(max(dot(N, normalize(light + V)), 0.0), 32.0);
    gl_FragColor = vec4(enamel * diffuse + vec3(1.0, 0.94, 0.85) * sheen * 0.12, 1.0);
    return;
  }

  if (matId < 1.5 || (matId > 3.5 && matId < 4.5)) {
    vec2 radialXY = (matId < 1.5) ? vLocalPos.xy : vec2(-vLocalPos.x, vLocalPos.y);
    float radLen = length(radialXY);
    float radAng = atan(radialXY.y, radialXY.x);

    float latheMicro = sin(radLen * 290.0) * 0.0022 * smoothstep(0.04, 0.18, radLen);
    float silkSheen  = sin(radAng * 2.0 - V.x * 2.1) * 0.034 * smoothstep(0.03, 0.28, radLen);
    vec3 Nsatin = normalize(N + T * (vLocalPos.x * 0.10) + B * (vLocalPos.y * 0.08));

    float grooveAO = 1.0;
    float grooveBias = 0.0;
    if (matId < 1.5 && uFrontDie == 0) {
      float absCos = abs(vLocalPos.x) / max(radLen, 0.0001);
      float arcEnv = smoothstep(0.573, 0.72, absCos);
      float gHalfW = 0.0085 * arcEnv;
      float dr = radLen - 0.566;
      if (gHalfW > 0.0004 && abs(dr) < gHalfW * 2.0) {
        float gNorm = dr / max(gHalfW, 0.0005);
        float insideG = 1.0 - smoothstep(0.65, 1.25, abs(gNorm));
        vec2 radDir = vLocalPos.xy / max(radLen, 0.0001);
        float slope = clamp(gNorm, -1.0, 1.0) * insideG * 0.72;
        Nsatin = normalize(Nsatin - (T * radDir.x - B * radDir.y) * slope);
        grooveAO = mix(1.0, 0.50, insideG * (1.0 - abs(gNorm) * 0.55));
        grooveBias = -0.06 * insideG;
      }
    }

    col = sampleGoldMatcap(Nsatin, V, 0.01, 0.155 + silkSheen + latheMicro + grooveBias, 0.38);
    col *= mix(0.88, 1.04, smoothstep(-0.65, 0.75, vLocalPos.y));

    vec3 Lkey = normalize(vec3(0.28, 0.65, 0.70));
    vec3 H = normalize(Lkey + V);
    float spec = pow(max(dot(Nsatin, H), 0.0001), 24.0) * 0.14 * uSpecBoost;
    col += applyAlloyTint(vec3(1.0, 0.95, 0.82)) * spec;

    float sh = 1.0;
    if (matId < 1.5) {
      sh = frontCastShadow(vLocalPos.xy);
      if (uFrontDie == 1) {
        // Radial machine-engraved graduations in the space beside the jambs.
        float ticks = smoothstep(0.93, 0.995, cos(radAng * 96.0));
        float band = smoothstep(0.607, 0.612, radLen) * (1.0 - smoothstep(0.640, 0.645, radLen));
        col *= 1.0 - 0.34 * band * ticks;
      } else if (uFrontDie == 5) {
        // Fine engraved compass-degree graduations framing the mended relic seal.
        float ticks = smoothstep(0.92, 0.992, cos(radAng * 72.0));
        float band = smoothstep(0.612, 0.617, radLen) * (1.0 - smoothstep(0.644, 0.649, radLen));
        col *= 1.0 - 0.28 * band * ticks;
      } else if (uFrontDie == 6) {
        // Fine gilded degree graduations inlaid around the dark obsidian astrolabe field.
        float ticks = smoothstep(0.91, 0.992, cos(radAng * 96.0));
        float band = smoothstep(0.608, 0.613, radLen) * (1.0 - smoothstep(0.646, 0.651, radLen));
        col += vec3(0.18, 0.13, 0.05) * band * ticks;
      }
    } else {
      if (length(vLocalPos.xy) < 0.695) {
        sh = texture2D(uBackSdf, vUv).a;
      }
    }
    col *= ao * sh * grooveAO;

  } else if (matId < 2.5) {
    float r = length(vLocalPos.xy);
    float ringT = clamp((r - 0.718) / (0.940 - 0.718), 0.0, 1.0);
    float edgeDist = abs(ringT * 2.0 - 1.0);

    vec2 vTan = vec2(dot(V, T), dot(V, B));
    vec2 uv1 = fract(vLocalPos.xy * 0.56 + 0.5 - vTan * 0.030);
    vec2 uv2 = fract(vLocalPos.xy * 0.94 + 0.31 - vTan * 0.068);

    vec3 s1 = texture2D(uStarryTex, uv1).rgb;
    vec3 s2 = texture2D(uStarryTex, uv2).rgb;

    vec3 deepBase = vec3(0.075, 0.048, 0.185) + pow(max(s1, vec3(0.0001)), vec3(1.12)) * 0.82;
    float star1 = smoothstep(0.28, 0.68, max(s1.r, max(s1.g, s1.b)));
    float star2 = smoothstep(0.34, 0.74, max(s2.r, max(s2.g, s2.b)));

    vec2 gGrid = (vLocalPos.xy - vTan * 0.025) * 62.0;
    vec2 gId = floor(gGrid);
    vec2 gF = fract(gGrid) - 0.5;
    float rnd = hash21(gId);
    vec2 gOff = vec2(hash21(gId + 13.7) - 0.5, hash21(gId + 29.3) - 0.5) * 0.56;
    float dFleck = length(gF - gOff);
    float goldFleck = step(0.84, rnd) * exp(-dFleck * dFleck * 46.0) * (0.65 + 0.35 * sin(rnd * 60.0 + V.x * 7.0));

    float swirl = 0.5 + 0.5 * sin(atan(vLocalPos.y, vLocalPos.x) * 3.0 + r * 14.0);
    vec3 goldDust = vec3(1.00, 0.85, 0.50) * (star1 * 0.65 + goldFleck * (0.55 + 0.65 * swirl))
                  + vec3(0.96, 0.93, 1.00) * star2 * 0.45;
    vec3 baseStar = deepBase + goldDust;

    vec3 edgeRimCol = vec3(0.58, 0.42, 0.96);
    if (uRingTheme == 1) {
      float lum = dot(baseStar, vec3(0.3, 0.5, 0.2));
      baseStar = vec3(baseStar.r * 0.30, baseStar.g * 0.82 + lum * 0.24, baseStar.b * 1.18 + lum * 0.36)
               + vec3(0.98, 0.88, 0.62) * (star1 * 0.28 + goldFleck * 0.55);
      edgeRimCol = vec3(0.34, 0.68, 1.00);
    } else if (uRingTheme == 2) {
      baseStar = vec3(baseStar.b * 1.12, baseStar.r * 0.34, baseStar.g * 0.40) + goldDust * 0.85;
      edgeRimCol = vec3(0.96, 0.36, 0.48);
    } else if (uRingTheme == 3) {
      float lum = dot(baseStar, vec3(0.28, 0.56, 0.16));
      baseStar = vec3(baseStar.r * 0.18 + lum * 0.05, baseStar.g * 1.10 + lum * 0.52, baseStar.b * 0.44 + lum * 0.24)
               + vec3(1.00, 0.88, 0.54) * (star1 * 0.36 + goldFleck * 0.68);
      edgeRimCol = vec3(0.22, 0.92, 0.56);
    } else if (uRingTheme == 4) {
      float lum = dot(baseStar, vec3(0.32, 0.50, 0.18));
      baseStar = vec3(baseStar.r * 0.62 + lum * 0.94, baseStar.g * 0.40 + lum * 0.46, baseStar.b * 0.10 + lum * 0.06)
               + vec3(1.00, 0.88, 0.48) * (star1 * 0.46 + goldFleck * 0.82);
      edgeRimCol = vec3(1.00, 0.74, 0.24);
    }

    float meniscus = pow(max(edgeDist, 0.0001), 6.8);
    vec3 glassBody = baseStar + edgeRimCol * (0.03 + 0.28 * meniscus);

    float NoV = max(dot(N, V), 0.001);
    float fres = 0.04 + 0.48 * pow(clamp(1.0 - NoV, 0.0001, 1.0), 4.0);
    float glSpec = dot(sampleGoldMatcap(N, V, 0.0, 0.12, 0.82), vec3(0.333));

    vec3 Lkey = normalize(vec3(0.28, 0.68, 0.67));
    vec3 H = normalize(Lkey + V);
    float pinpoint = pow(max(dot(N, H), 0.0001), 96.0) * 0.48 * uSpecBoost;

    float tipShadow = frontCastShadow(vLocalPos.xy);
    col = (glassBody + vec3(0.96, 0.94, 1.0) * (glSpec * fres * 0.42 + pinpoint)) * ao * tipShadow;
    // Only the individual inclusions light up; the enamel between them stays dark.
    if (!uDormant) col += edgeRimCol * (star1 + goldFleck) * 0.20;

  } else if (matId < 3.5) {
    float bezelShadow = (vLocalPos.z > 0.048 && length(vLocalPos.xy) < 0.74)
        ? mix(0.66, 1.0, frontCastShadow(vLocalPos.xy))
        : 1.0;
    col = sampleGoldMatcap(N, V, 0.02, 0.10, 0.74) * ao * bezelShadow;
    vec3 Lkey = normalize(vec3(0.30, 0.72, 0.62));
    vec3 H = normalize(Lkey + V);
    float spec = pow(max(dot(N, H), 0.0001), 64.0) * 0.40 * uSpecBoost * bezelShadow;
    col += applyAlloyTint(vec3(1.0, 0.98, 0.90)) * spec;

  } else if (matId < 5.5) {
    float facetLightBias = 0.145 + N.x * 0.08 + N.y * 0.06;
    col = sampleGoldMatcap(N, V, 0.05, facetLightBias, 0.44) * ao;

    vec3 Lkey = normalize(vec3(0.46, 0.62, 0.63));
    vec3 H = normalize(Lkey + V);
    float facetDiff = 0.82 + 0.24 * clamp(dot(N, Lkey), 0.0, 1.0);
    float facetSpec = pow(max(dot(N, H), 0.0001), 38.0) * 0.36 * uSpecBoost;
    col = col * facetDiff + applyAlloyTint(vec3(1.0, 0.97, 0.88)) * facetSpec;

  } else if (matId < 6.5) {
    vec4 rSdf = texture2D(uRomanTex, vUv);
    float sdPx = (rSdf.b - 0.5) * 14.0;
    float isEngraved = smoothstep(-0.7, 0.9, sdPx);
    float bevelBand  = smoothstep(-1.6, 0.0, sdPx) * (1.0 - smoothstep(0.6, 2.4, sdPx));
    vec2 g2 = rSdf.rg * 2.0 - 1.0;
    vec3 Nplate = normalize(N - (T * g2.x + B * g2.y) * (bevelBand * 0.95));

    col = sampleGoldMatcap(Nplate, V, 0.02, mix(0.16, 0.01, isEngraved), 0.44);
    col *= mix(1.02, 0.48, isEngraved);
    vec3 Lkey = normalize(vec3(0.30, 0.68, 0.66));
    vec3 H = normalize(Lkey + V);
    col += applyAlloyTint(vec3(1.0, 0.96, 0.86)) * pow(max(dot(Nplate, H), 0.0001), 40.0) * 0.28 * uSpecBoost;
  } else if (matId < 7.5) {
    col = portalSky(vLocalPos.xy, N, V);
  } else if (matId < 9.5) {
    // Bezel-set ice sapphires; only the awarded stations have a bright pavilion.
    vec3 reflection = sampleGoldMatcap(N, V, 0.01, 0.05, 0.74);
    float brilliance = dot(reflection, vec3(0.32, 0.52, 0.16));
    vec3 ice = mix(vec3(0.025, 0.19, 0.32), vec3(0.70, 0.96, 1.0), brilliance);
    col = matId < 8.5 ? ice * 0.68 + vec3(0.24, 0.58, 0.72) : ice * 0.19;
  } else if (matId < 10.5) {
    vec3 gold = sampleGoldMatcap(N, V, 0.045, 0.15, 0.58);
    col = mix(gold, vec3(dot(gold, vec3(0.32, 0.52, 0.16))), 0.68) * 1.17;
  } else if (matId < 11.5) {
    // Light returned by the pavilion shifts from plum to lilac as the cut faces turn.
    vec3 r = reflect(-V, N);
    float facet = dot(r, normalize(vec3(-0.63, 0.54, 0.56))) * 0.5 + 0.5;
    float shine = dot(sampleGoldMatcap(N, V, 0.01, 0.02, 0.92), vec3(0.3, 0.5, 0.2));
    col = mix(vec3(0.17, 0.044, 0.31), vec3(0.84, 0.59, 1.0), smoothstep(0.16, 0.93, facet));
    col *= 0.70 + shine * 0.56;
    col += vec3(0.72, 0.85, 1.0) * smoothstep(0.77, 0.98, shine) * 0.42;
    if (!uDormant) col += vec3(0.29, 0.12, 0.44) * (0.60 + 0.40 * facet);
  } else if (matId < 12.5) {
    // Fine engine-turned lozenges beneath the translucent plum enamel.
    vec2 p = vLocalPos.xy;
    vec2 lattice = abs(fract(vec2(p.x + p.y, p.x - p.y) * 16.0) - 0.5);
    float line = 1.0 - smoothstep(0.012, 0.075, min(lattice.x, lattice.y));
    float gloss = dot(sampleGoldMatcap(N, V, 0.0, 0.07, 0.8), vec3(0.3, 0.5, 0.2));
    col = (mix(vec3(0.065, 0.030, 0.095), vec3(0.34, 0.16, 0.37), gloss)
        + line * vec3(0.085, 0.062, 0.068)) * ao;
  } else if (matId < 13.5) {
    col = vec3(0.09, 0.055, 0.12) + 0.14 * sampleGoldMatcap(N, V, 0.0, 0.09, 0.6);
  } else if (matId < 14.5) {
    // Velvet in the well stays darkest at its bottom; grazing light catches the nap of the walls.
    float nap = 1.0 - clamp(dot(N, V), 0.0, 1.0);
    float depth = smoothstep(0.082, 0.138, vLocalPos.z);
    col = mix(vec3(0.072, 0.028, 0.104), vec3(0.40, 0.205, 0.43), 0.14 + 0.55 * nap + 0.28 * depth) * ao;
  } else if (matId < 16.5) {
    vec2 p = vLocalPos.xy;
    float reflection = dot(sampleGoldMatcap(N, V, 0.01, 0.10, 0.76), vec3(0.30, 0.53, 0.17));
    float heat = uDormant ? 0.0 : exp(-length((p - vec2(-0.01, -0.05)) * vec2(6.6, 3.0)));
    if (matId < 15.5) {
      // A fan of engraved rays crosses both leaves and stops at the tear.
      float angle = atan(abs(p.x), p.y + 0.43);
      float ray = 1.0 - smoothstep(0.014, 0.065, abs(fract(angle * 4.2 + 0.35) - 0.5));
      float radius = length(vec2(p.x, p.y + 0.43));
      float arc = 1.0 - smoothstep(0.001, 0.005, min(abs(radius - 0.66), abs(radius - 0.677)));
      vec3 steel = mix(vec3(0.050, 0.063, 0.085), vec3(0.46, 0.49, 0.55), reflection);
      col = (steel * (1.0 - ray * 0.25) + (ray + arc) * vec3(0.105, 0.071, 0.045)) * ao;
      col += heat * vec3(0.64, 0.17, 0.040);
    } else {
      // Oxide on the exposed edges absorbs most reflections but picks up the ember's light.
      col = (vec3(0.084, 0.038, 0.052) + reflection * vec3(0.16, 0.096, 0.092)) * ao
          + heat * vec3(0.52, 0.090, 0.014);
    }
  } else if (matId > 24.5) {
    if (matId < 25.5) {
      // Pure 24K gilded solar gold contrasting cleanly against the dark obsidian-titanium chassis.
      float facetLightBias = 0.145 + N.x * 0.08 + N.y * 0.06;
      col = sampleRawGoldMatcap(N, V, 0.05, facetLightBias, 0.46) * vec3(1.04, 0.95, 0.80) * ao;
      vec3 Lkey = normalize(vec3(0.46, 0.62, 0.63));
      vec3 H = normalize(Lkey + V);
      float facetDiff = 0.82 + 0.24 * clamp(dot(N, Lkey), 0.0, 1.0);
      float facetSpec = pow(max(dot(N, H), 0.0001), 38.0) * 0.40 * uSpecBoost;
      col = col * facetDiff + vec3(1.00, 0.95, 0.78) * facetSpec;
    } else if (matId < 26.5) {
      // Multi-faceted dawn-amber sunstone crystal with cognac-gold to sunlit honey facet fire.
      vec3 r = reflect(-V, N);
      float facet = dot(r, normalize(vec3(-0.60, 0.58, 0.55))) * 0.5 + 0.5;
      float shine = dot(sampleRawGoldMatcap(N, V, 0.01, 0.03, 0.92), vec3(0.35, 0.48, 0.17));
      if (uDormant) {
        col = mix(vec3(0.08, 0.065, 0.055), vec3(0.22, 0.19, 0.15), shine) * ao;
      } else {
        col = mix(vec3(0.32, 0.085, 0.010), vec3(1.00, 0.82, 0.24), smoothstep(0.16, 0.92, facet));
        col *= (0.72 + shine * 0.56) * ao;
        col += vec3(1.00, 0.96, 0.80) * smoothstep(0.74, 0.96, shine) * 0.48;
        col += vec3(0.26, 0.12, 0.015) * (0.45 + 0.55 * facet);
      }
    } else {
      // Midnight-indigo celestial astrolabe enamel with gilded concentric orbits & 16-ray meridians.
      vec2 p = vLocalPos.xy;
      float r = length(p);
      float ang = atan(p.y, p.x);
      float orbits = min(min(abs(r - 0.195), abs(r - 0.325)), abs(r - 0.405));
      float orbitLine = 1.0 - smoothstep(0.0012, 0.0052, orbits);
      float rays = 1.0 - smoothstep(0.010, 0.036, abs(fract(ang * (8.0 / PI) + 0.5) - 0.5) * max(r, 0.12) * 3.2);
      float gloss = dot(sampleRawGoldMatcap(N, V, 0.01, 0.08, 0.78), vec3(0.28, 0.52, 0.20));
      vec3 sky = mix(vec3(0.022, 0.032, 0.072), vec3(0.085, 0.135, 0.245), gloss);
      col = (sky + (orbitLine * 0.85 + rays * 0.38) * vec3(0.34, 0.24, 0.08)) * ao;
      if (!uDormant) {
        float dawn = exp(-r * 4.4);
        col += dawn * vec3(0.32, 0.17, 0.035);
      }
    }
  } else if (matId > 21.5) {
    if (matId < 22.5) {
      // Deep imperial jade-obsidian relic stone with micro-engraved geometric runic lattice.
      vec2 p = vLocalPos.xy - vec2(0.0, -0.105);
      vec2 grid = abs(fract(vec2(p.x + p.y, p.x - p.y) * 14.0) - 0.5);
      float lattice = 1.0 - smoothstep(0.012, 0.068, min(grid.x, grid.y));
      float gloss = dot(sampleGoldMatcap(N, V, 0.01, 0.08, 0.78), vec3(0.28, 0.55, 0.17));
      vec3 stone = mix(vec3(0.022, 0.072, 0.064), vec3(0.115, 0.275, 0.225), gloss);
      col = (stone + lattice * vec3(0.042, 0.105, 0.078)) * ao;
      if (!uDormant) {
        float pulse = exp(-length((vLocalPos.xy - vec2(0.0, -0.015)) * vec2(4.2, 3.6)));
        col += pulse * vec3(0.04, 0.22, 0.13);
      }
    } else if (matId < 23.5) {
      // Multi-faceted royal imperial emerald crystal with rich dark-jade to vivid-emerald facet fire.
      vec3 r = reflect(-V, N);
      float facet = dot(r, normalize(vec3(-0.62, 0.56, 0.55))) * 0.5 + 0.5;
      float shine = dot(sampleGoldMatcap(N, V, 0.01, 0.03, 0.92), vec3(0.28, 0.56, 0.16));
      if (uDormant) {
        col = mix(vec3(0.04, 0.09, 0.08), vec3(0.16, 0.24, 0.22), shine) * ao;
      } else {
        col = mix(vec3(0.008, 0.15, 0.09), vec3(0.32, 0.95, 0.64), smoothstep(0.18, 0.92, facet));
        col *= (0.68 + shine * 0.60) * ao;
        col += vec3(0.72, 1.00, 0.88) * smoothstep(0.74, 0.96, shine) * 0.48;
        col += vec3(0.02, 0.17, 0.10) * (0.45 + 0.55 * facet);
      }
    } else {
      // Unlit smoked dark malachite gem socket.
      float shine = dot(sampleGoldMatcap(N, V, 0.0, 0.08, 0.65), vec3(0.30, 0.52, 0.18));
      col = (vec3(0.030, 0.065, 0.056) + shine * vec3(0.08, 0.14, 0.12)) * ao;
    }
  } else if (matId > 18.5) {
    float silver = sampleGoldMatcap(N, V, 0.03, 0.10, 0.72).g;
    if (matId < 19.5) col = mix(vec3(0.07, 0.61, 0.54), vec3(0.68, 1.0, 0.91), silver);
    else if (matId < 20.5) col = mix(vec3(0.045, 0.09, 0.17), vec3(0.21, 0.34, 0.42), silver) * ao;
    else col = mix(vec3(0.023, 0.034, 0.072), vec3(0.12, 0.17, 0.24), silver) * ao;
  } else if (uDormant) {
    col = vec3(0.11, 0.075, 0.082) + 0.23 * sampleGoldMatcap(N, V, 0.0, 0.06, 0.72);
  } else {
    vec3 warmLight = normalize(vec3(-0.6, 0.48, 0.62));
    float gleam = clamp(dot(N, warmLight), 0.0, 1.0);
    if (matId < 17.5) {
      col = mix(vec3(0.66, 0.095, 0.025), vec3(1.0, 0.68, 0.18), gleam);
      float core = exp(-length((vLocalPos.xy - vec2(-0.025, -0.14)) * vec2(9.0, 5.0)));
      col += core * vec3(0.24, 0.29, 0.085);
    } else {
      col = mix(vec3(1.0, 0.53, 0.13), vec3(1.0, 0.93, 0.66), gleam);
    }
    float glint = pow(max(0.001, dot(N, normalize(warmLight + V))), 23.0);
    col += glint * vec3(0.25, 0.20, 0.13);
    col += matId < 17.5 ? vec3(0.23, 0.10, 0.014) : vec3(0.20, 0.24, 0.16);
  }

  gl_FragColor = vec4(col, 1.0);
}
"""

    const val SHELL_VERT = """
attribute vec3 aPos;
attribute vec3 aNor;
attribute vec3 aTan;
attribute vec2 aUv;
attribute vec2 aMeta;

uniform mat4 uProj;
uniform mat4 uModel;
uniform mat3 uNormalMat;

varying vec3 vViewPos;
varying vec3 vViewNor;
varying vec3 vViewTan;
varying vec2 vUv;
varying vec2 vMeta;

void main() {
  float layerT = aMeta.y;
  vec3 displaced = aPos + vec3(0.0, 0.0, -layerT * 0.015);
  vec4 vp = uModel * vec4(displaced, 1.0);
  vViewPos = vp.xyz;
  vViewNor = normalize(uNormalMat * aNor);
  vViewTan = normalize(uNormalMat * aTan);
  vUv = aUv;
  vMeta = aMeta;
  gl_Position = uProj * vp;
}
"""

    const val SHELL_FRAG = FRAG_PRECISION + """
varying vec3 vViewPos;
varying vec3 vViewNor;
varying vec3 vViewTan;
varying vec2 vUv;
varying vec2 vMeta;

uniform sampler2D uMatcap;
uniform sampler2D uBackSdf;
uniform int uAlloy;
uniform float uSpecBoost;
uniform float uFlash;

const float PI = 3.14159265359;

vec3 applyAlloyTint(vec3 goldCol) {
  float lum = dot(goldCol, vec3(0.299, 0.587, 0.114));
  if (uAlloy == 0) return goldCol;
  if (uAlloy == 1) return mix(vec3(lum), goldCol * vec3(1.06, 0.85, 0.84), 0.92);
  if (uAlloy == 2) return vec3(lum * 0.98, lum * 1.01, lum * 1.07);
  return pow(max(vec3(lum * 0.62, lum * 0.65, lum * 0.74), vec3(0.0001)), vec3(1.18)) * 1.15;
}

vec3 sampleGoldMatcap(vec3 viewNormal, vec3 viewDir, float xBias, float yBias, float perspStrength) {
  vec3 r = reflect(-viewDir, viewNormal);
  float m = 2.0 * sqrt(r.x * r.x + r.y * r.y + (r.z + 1.0) * (r.z + 1.0));
  vec2 refUv = r.xy / max(m, 0.001);
  vec2 norUv = viewNormal.xy * 0.45;
  vec2 mxy = mix(norUv, refUv * 0.90, perspStrength);
  mxy.x += xBias;
  mxy.y += yBias;
  float ml = length(mxy);
  if (ml > 0.46) mxy *= (0.46 / ml);
  vec2 uv = vec2(0.5 + mxy.x, 0.5 - mxy.y);
  vec3 col = applyAlloyTint(texture2D(uMatcap, uv).rgb);
  if (uFlash > 0.001) {
    float sw = (r.x - (uFlash * 2.6 - 1.3)) * 4.2;
    col += applyAlloyTint(vec3(1.1, 0.98, 0.78)) * exp(-(sw * sw)) * sin(uFlash * PI) * 0.85;
  }
  return col;
}

void main() {
  float layerT = vMeta.y;
  vec4 sdfTex = texture2D(uBackSdf, vUv);
  float sdPx = (sdfTex.b - 0.5) * 16.0;

  float bevelStart = 0.74;
  float shrinkPx = 0.0;
  float bevelAngle = 0.0;
  if (layerT > bevelStart) {
    float u = clamp((layerT - bevelStart) / (1.0 - bevelStart), 0.0, 1.0);
    shrinkPx = 0.58 * (1.0 - sqrt(max(0.0, 1.0 - u * u)));
    bevelAngle = asin(u);
  }
  if (sdPx < shrinkPx) discard;

  vec3 N = normalize(vViewNor);
  vec3 V = normalize(-vViewPos);
  vec3 T = normalize(vViewTan - N * dot(vViewTan, N));
  vec3 B = normalize(-cross(N, T));

  vec2 g2 = sdfTex.rg * 2.0 - 1.0;
  vec3 wallDir = normalize(T * g2.x + B * g2.y + N * 0.0001);

  bool isTop = (layerT > 0.975);
  vec3 finalN;
  float yBias;
  float contrast = 1.0;
  if (isTop) {
    float edgeT = clamp((sdPx - shrinkPx) / 1.5, 0.0, 1.0);
    finalN = normalize(mix(N, wallDir, (1.0 - edgeT) * 0.52));
    yBias = 0.02;
    contrast = mix(1.06, 0.80, edgeT);
  } else {
    float nzM = (layerT <= bevelStart) ? 0.14 : sin(bevelAngle);
    float wM  = (layerT <= bevelStart) ? 0.99 : cos(bevelAngle);
    finalN = normalize(wallDir * wM + N * nzM);
    yBias = 0.06;
    contrast = mix(0.62, 1.14, smoothstep(0.0, 0.85, layerT));
  }

  vec3 col = sampleGoldMatcap(finalN, V, 0.02, yBias, isTop ? 0.44 : 0.65) * contrast;
  vec3 Lkey = normalize(vec3(0.28, 0.70, 0.65));
  vec3 H = normalize(Lkey + V);
  col += applyAlloyTint(vec3(1.0, 0.97, 0.88)) * pow(max(dot(finalN, H), 0.0001), 38.0) * 0.36 * uSpecBoost;
  gl_FragColor = vec4(col, 1.0);
}
"""
}
