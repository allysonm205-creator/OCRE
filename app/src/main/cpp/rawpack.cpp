// Empacotamento de quadros RAW do sensor (16 bits LE por pixel) para gravação contínua.
// 12 bits: 2 pixels -> 3 bytes, ordem MSB primeiro (formato DNG não comprimido, BitsPerSample = 12).
#include <jni.h>
#include <cstdint>
#include <cstring>

static inline uint16_t px(const uint8_t* base, int stride, int x, int y) {
    const uint16_t* row = reinterpret_cast<const uint16_t*>(base + (size_t)y * stride);
    return row[x];
}

extern "C" JNIEXPORT jint JNICALL
Java_app_ocre_cine_raw_NativeRaw_pack(JNIEnv* env, jclass, jobject src, jint stride,
                                      jint cropX, jint cropY, jint outW, jint outH,
                                      jint mode, jint shift, jobject dst) {
    auto* s = static_cast<const uint8_t*>(env->GetDirectBufferAddress(src));
    auto* d = static_cast<uint8_t*>(env->GetDirectBufferAddress(dst));
    if (!s || !d) return -1;
    size_t o = 0;
    if (mode == 16) {  // 16 bits sem empacotar (compatibilidade máxima)
        for (int y = 0; y < outH; y++) {
            memcpy(d + o, s + (size_t)(y + cropY) * stride + (size_t)cropX * 2, (size_t)outW * 2);
            o += (size_t)outW * 2;
        }
        return (jint)o;
    }
    const bool bin = (mode == 2);  // binning 2x2 da mesma cor (metade da resolução, menos ruído)
    for (int y = 0; y < outH; y++) {
        for (int x = 0; x < outW; x += 2) {
            uint32_t a, b;
            if (!bin) {
                a = px(s, stride, cropX + x, cropY + y);
                b = px(s, stride, cropX + x + 1, cropY + y);
            } else {
                auto binned = [&](int ox, int oy) -> uint32_t {
                    int ix = cropX + (ox >> 1) * 4 + (ox & 1);
                    int iy = cropY + (oy >> 1) * 4 + (oy & 1);
                    return (px(s, stride, ix, iy) + px(s, stride, ix + 2, iy) +
                            px(s, stride, ix, iy + 2) + px(s, stride, ix + 2, iy + 2) + 2) >> 2;
                };
                a = binned(x, y);
                b = binned(x + 1, y);
            }
            a = (a << shift) & 0xFFF; b = (b << shift) & 0xFFF;
            d[o++] = (uint8_t)(a >> 4);
            d[o++] = (uint8_t)(((a & 0xF) << 4) | (b >> 8));
            d[o++] = (uint8_t)(b & 0xFF);
        }
    }
    return (jint)o;
}

// Memória dos quadros RAW fora do heap Java (limite de 512 MB no S23): malloc + ByteBuffer direto.
#include <cstdlib>
extern "C" JNIEXPORT jobject JNICALL
Java_app_ocre_cine_raw_NativeRaw_alloc(JNIEnv* env, jclass, jlong size) {
    void* p = malloc((size_t)size);
    if (!p) return nullptr;
    return env->NewDirectByteBuffer(p, size);
}

extern "C" JNIEXPORT void JNICALL
Java_app_ocre_cine_raw_NativeRaw_free(JNIEnv* env, jclass, jobject buf) {
    if (buf) free(env->GetDirectBufferAddress(buf));
}

// Contexto EGL sem configuração fixa (EGL_KHR_no_config_context): o mesmo contexto desenha no monitor e no
// H.264 em 8 bits e no HEVC Main10 em 10 bits. A API Java (EGL14) não aceita config nula, por isso é feito aqui.
#include <EGL/egl.h>
#include <EGL/eglext.h>
extern "C" JNIEXPORT jlong JNICALL
Java_app_ocre_cine_raw_NativeRaw_eglNoConfigContext(JNIEnv*, jclass) {
    EGLDisplay d = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    const EGLint attrs[] = { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE };
    EGLContext c = eglCreateContext(d, EGL_NO_CONFIG_KHR, EGL_NO_CONTEXT, attrs);
    if (c == EGL_NO_CONTEXT) return 0;
    // torna atual sem superfície; o Java pega o objeto com EGL14.eglGetCurrentContext() (API pública)
    if (!eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, c)) { eglDestroyContext(d, c); return 0; }
    return (jlong)(intptr_t)c;
}
