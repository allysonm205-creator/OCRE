package app.ocre.cine.gl

/**
 * Shaders do pipeline de cor. Mesmas fórmulas de [app.ocre.cine.color.LogCurve], em GLSL (precisão highp,
 * float de 32 bits), para que o sinal de 10 bits da câmera não perca precisão no caminho.
 */
object Shaders {

    const val VERTEX = """#version 300 es
in vec4 aPos;
in vec4 aTex;
uniform mat4 uTexMatrix;
uniform mat2 uPos;
uniform float uCrop;   // zoom digital feito na GPU (câmera lenta): 1 = quadro inteiro
out vec2 vTex;
void main() {
    gl_Position = vec4(uPos * aPos.xy, 0.0, 1.0);
    vTex = (uTexMatrix * vec4(0.5 + (aTex.xy - 0.5) / max(uCrop, 1.0), aTex.zw)).xy;
}
"""

    /** Entrada: 0 = HLG/BT.2020 (RGB do driver), 1 = HLG/BT.2020 (YUV direto, 10 bits), 2 = OCRE Log do ISP (Rec.709). */
    private fun header(yuv: Boolean) = if (yuv) """#version 300 es
#extension GL_EXT_YUV_target : require
precision highp float;
uniform __samplerExternal2DY2YEXT uTex;
""" else """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES uTex;
"""

    private const val COMMON = """
in vec2 vTex;
out vec4 outColor;
uniform int uInput;
uniform int uCurve;
uniform mat3 uToTarget;
uniform mat3 uTo709;
uniform float uGain;

float log10f(float x) { return log2(x) * 0.30102999566; }

vec3 fetchRgb(vec2 tc) {
    vec4 s = texture(uTex, tc);
#ifdef YUV_INPUT
    float y = (s.x * 1023.0 - 64.0) / 876.0;
    float cb = (s.y * 1023.0 - 512.0) / 896.0;
    float cr = (s.z * 1023.0 - 512.0) / 896.0;
    return vec3(y + 1.4746 * cr, y - 0.16455 * cb - 0.57135 * cr, y + 1.8814 * cb);
#else
    return s.rgb;
#endif
}

float hlgInv(float v) {
    v = max(v, 0.0);
    return v <= 0.5 ? v * v / 3.0 : (exp((v - 0.55991073) / 0.17883277) + 0.28466892) / 12.0;
}
float hlgOetf(float e) {
    e = max(e, 0.0);
    return e <= 1.0 / 12.0 ? sqrt(3.0 * e) : 0.17883277 * log(12.0 * e - 0.28466892) + 0.55991073;
}
float ocreDec(float y) { return exp2((y - 0.705) / 0.126) - 0.0285; }
float ocreEnc(float x) { return 0.126 * log2(max(x, -0.0284) + 0.0285) + 0.705; }

/** Linear de cena (reflectância, 0.18 = cinza), nos primários da entrada. */
vec3 toLinear(vec3 c) {
    if (uInput == 2) return vec3(ocreDec(c.r), ocreDec(c.g), ocreDec(c.b)) * uGain;
    if (uInput == 3) return pow(max(c, 0.0), vec3(2.2)) * uGain;   // SDR comum (câmera lenta)
    return vec3(hlgInv(c.r), hlgInv(c.g), hlgInv(c.b)) * (3.74 * uGain);
}

float tonemap(float x0) {
    float x = max(0.0, x0 * 0.8);
    return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
}
float rec709(float l) { return l < 0.018 ? 4.5 * l : 1.099 * pow(l, 0.45) - 0.099; }

float encLog(float x) {
    int c = uCurve;
    if (c == 0) return ocreEnc(x);
    if (c == 1 || c == 2) return x >= 0.01125 ? (420.0 + log10f((x + 0.01) / 0.19) * 261.5) / 1023.0
                                               : (x * (171.2102946929 - 95.0) / 0.01125 + 95.0) / 1023.0;
    if (c == 3) {
        float t = 155.0 * (x / 0.9) / 219.0;
        float ire = t >= 0.0 ? 0.432699 * log10f(t + 0.037584) + 0.616596 + 0.03 : t * 3.53881278538813 + 0.030001222851889303;
        return (64.0 + ire * 876.0) / 1023.0;
    }
    if (c == 4) return x > 0.010591 ? 0.247190 * log10f(5.555556 * x + 0.052272) + 0.385537 : 5.367655 * x + 0.092809;
    if (c == 5) {
        const float a = 2231.8263090676883; const float b = 0.9071358748778103; const float cc = 0.09286412512218964;
        const float s = 0.1135972086105891; const float t = -0.01805699611991131;
        return x >= t ? (log2(a * x + 64.0) - 6.0) / 14.0 * b + cc : (x - t) / s;
    }
    if (c == 6) return x < 0.01 ? 5.6 * x + 0.125 : 0.241514 * log10f(x + 0.00873) + 0.598206;
    if (c == 7) {
        float t = x / 0.9; float ire;
        if (t < -0.014) ire = -0.36726845 * log10f(-14.98325 * t + 1.0) + 0.12783901;
        else if (t <= 0.014) ire = 1.9754798 * t + 0.12512219;
        else ire = 0.36726845 * log10f(14.98325 * t + 1.0) + 0.12240537;
        return (64.0 + ire * 876.0) / 1023.0;
    }
    if (c == 8) return x >= 0.00089 ? 0.344676 * log10f(0.555556 * x + 0.009468) + 0.790453 : 8.735631 * x + 0.092864;
    if (c == 9) return x >= 0.000889 ? 0.245281 * log10f(5.555556 * x + 0.064829) + 0.384316 : 8.799461 * x + 0.092864;
    if (c == 10) { float t = x + 0.01; return t < 0.0 ? t * 15.1927 : 0.224282 * log10f(t * 155.975327 + 1.0); }
    if (c == 11) return x < 0.005 ? 8.283605932402494 * x + 0.09246575342465753
                                  : 0.08692876065491224 * log(x + 0.005494072432257808) + 0.5300133392291939;
    if (c == 12) return x <= 0.00262409 ? x * 10.44426855 : (log2(x + 0.0075) + 7.0) * 0.07329248;
    if (c == 13) return x <= 0.0078 ? 6.025 * x + 0.0929 : 0.256663 * log10f(x * 0.9892 + 0.0108) + 0.584555;
    if (c == 14) return hlgOetf(x / 3.74);
    return rec709(tonemap(x));
}

vec3 encodeTarget(vec3 lin) {
    vec3 t = uToTarget * lin;
    return clamp(vec3(encLog(t.r), encLog(t.g), encLog(t.b)), 0.0, 1.0);
}
"""

    /** Shader do arquivo gravado: só a conversão de cor, sem nenhum overlay. */
    fun record(yuv: Boolean) = header(yuv) + (if (yuv) "#define YUV_INPUT\n" else "") + COMMON + """
void main() {
    vec3 lin = toLinear(fetchRgb(vTex));
    outColor = vec4(encodeTarget(lin), 1.0);
}
"""

    /**
     * Shader do monitor. uView: 0 = log puro (o que está sendo gravado), 1 = view assist Rec.709, 2 = falsa cor.
     * Zebra e peaking por cima.
     */
    fun preview(yuv: Boolean) = header(yuv) + (if (yuv) "#define YUV_INPUT\n" else "") + COMMON + """
uniform int uView;
uniform float uZebra;      // 0 = desligado; senão limite em IRE do sinal gravado (0..1)
uniform float uPeaking;    // 0 = desligado
uniform vec2 uTexel;    // passo do peaking (~1 pixel da tela, em texels)
uniform vec2 uPx;       // 1 texel
uniform float uNoise;   // 1 em ISO baixo; cresce com o ISO para o ruído não virar "borda"
uniform float uTime;
uniform vec4 uRect;
uniform float uRadius;

float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }   // Rec.709 (os chamadores passam valores 709)
float pv(vec2 t) { return sqrt(max(dot(uTo709 * toLinear(fetchRgb(t)), vec3(0.2126, 0.7152, 0.0722)), 0.0)); }

vec3 falseColor(float stops) {
    if (stops < -6.0) return vec3(0.35, 0.10, 0.55);
    if (stops < -4.0) return vec3(0.10, 0.25, 0.85);
    if (stops < -2.0) return vec3(0.15, 0.55, 0.75);
    if (stops < -0.5) return vec3(0.35, 0.35, 0.35);
    if (stops < 0.5)  return vec3(0.25, 0.75, 0.35);
    if (stops < 2.0)  return vec3(0.70, 0.70, 0.70);
    if (stops < 3.5)  return vec3(0.95, 0.85, 0.20);
    if (stops < 4.3)  return vec3(0.95, 0.55, 0.10);
    return vec3(0.95, 0.15, 0.15);
}

void main() {
    vec3 lin = toLinear(fetchRgb(vTex));
    vec3 rec = encodeTarget(lin);
    vec3 col;
    if (uView == 0) {
        col = rec;
    } else if (uView == 1) {
        if (uInput == 3) {
            // SDR da câmera já vem com gama e tone map: mostra como está, sem comprimir as altas luzes de novo
            col = clamp(fetchRgb(vTex), 0.0, 1.0);
        } else {
            vec3 l709 = max(uTo709 * lin, 0.0);
            col = vec3(rec709(tonemap(l709.r)), rec709(tonemap(l709.g)), rec709(tonemap(l709.b)));
        }
    } else {
        float y = max(luma(uTo709 * lin), 1e-6);
        col = falseColor(log2(y / 0.18));
    }

    // Peaking: contraste local do brilho percebido (raiz da luminância 709), com amostras a ~1 pixel da tela.
    // Pinta só as bordas nítidas; o ruído de ISO alto fica abaixo do limite.
    if (uPeaking > 0.0) {
        // Sobel 3×3; cada amostra cai entre 4 texels (o filtro bilinear já tira a média), o que corta o ruído do sensor
        vec2 o = vTex + uPx * 0.5;
        vec2 sx = vec2(uTexel.x, 0.0), sy = vec2(0.0, uTexel.y);
        float tl = pv(o - sx - sy), tc = pv(o - sy), tr = pv(o + sx - sy);
        float ml = pv(o - sx),                      mr = pv(o + sx);
        float bl = pv(o - sx + sy), bc = pv(o + sy), br = pv(o + sx + sy);
        float gx = (tr + 2.0 * mr + br - tl - 2.0 * ml - bl) * 0.25;
        float gy = (bl + 2.0 * bc + br - tl - 2.0 * tc - tr) * 0.25;
        float g = length(vec2(gx, gy));
        float t = 0.13 * uNoise / uPeaking;
        float k = smoothstep(t, t * 1.5, g);
        col = mix(col, vec3(1.0, 0.18, 0.12), k);
    }

    // Zebra: nível da imagem normal (Rec.709), como numa câmera de cinema com LUT de monitor; vale com a curva log também.
    if (uZebra > 0.0) {
        vec3 z = max(uTo709 * lin, 0.0);
        float y = uInput == 3 ? luma(clamp(fetchRgb(vTex), 0.0, 1.0))
                              : luma(vec3(rec709(tonemap(z.r)), rec709(tonemap(z.g)), rec709(tonemap(z.b))));
        float stripe = step(0.5, fract((gl_FragCoord.x + gl_FragCoord.y + uTime * 40.0) / 14.0));
        if (y >= uZebra && stripe > 0.5) col = mix(col, vec3(0.0), 0.75) + vec3(0.25);
    }
    // cantos arredondados do quadro da imagem (coordenadas da janela, origem embaixo)
    vec2 c = (uRect.xy + uRect.zw) * 0.5;
    vec2 hs = (uRect.zw - uRect.xy) * 0.5;
    vec2 q = abs(gl_FragCoord.xy - c) - hs + uRadius;
    float dist = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - uRadius;
    outColor = vec4(col, clamp(0.5 - dist, 0.0, 1.0));
}
"""

    /** Cópia com desfoque em tenda (9 amostras) e escurecimento: o fundo de vidro do tema Aurora. */
    const val BLIT_VS = """#version 300 es
layout(location = 0) in vec4 aPos;
layout(location = 1) in vec4 aTex;
out vec2 vTex;
void main() { gl_Position = vec4(aPos.xy, 0.0, 1.0); vTex = aTex.xy; }
"""
    const val BLIT_FS = """#version 300 es
precision mediump float;
in vec2 vTex;
out vec4 outColor;
uniform sampler2D uImg;
uniform vec2 uTexel;
uniform float uDim;
uniform float uSat;
void main() {
    vec2 o = uTexel * 1.5;
    vec3 c = texture(uImg, vTex).rgb * 0.25;
    c += (texture(uImg, vTex + vec2(o.x, 0.0)).rgb + texture(uImg, vTex - vec2(o.x, 0.0)).rgb
        + texture(uImg, vTex + vec2(0.0, o.y)).rgb + texture(uImg, vTex - vec2(0.0, o.y)).rgb) * 0.125;
    c += (texture(uImg, vTex + o).rgb + texture(uImg, vTex - o).rgb
        + texture(uImg, vTex + vec2(o.x, -o.y)).rgb + texture(uImg, vTex + vec2(-o.x, o.y)).rgb) * 0.0625;
    float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
    c = mix(vec3(l), c, uSat) * uDim;
    outColor = vec4(c, 1.0);
}
"""

    /** Miniatura do sinal gravado (luma) para histograma e forma de onda. */
    fun analysis(yuv: Boolean) = header(yuv) + (if (yuv) "#define YUV_INPUT\n" else "") + COMMON + """
void main() {
    vec3 rec = encodeTarget(toLinear(fetchRgb(vTex)));
    outColor = vec4(rec, 1.0);
}
"""
}
