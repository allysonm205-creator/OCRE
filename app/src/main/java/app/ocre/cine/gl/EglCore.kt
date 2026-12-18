package app.ocre.cine.gl

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.util.Log
import android.view.Surface

/** Contexto EGL com configuração RGBA 10:10:10:2 gravável (necessária para HEVC Main10 via superfície). */
class EglCore {
    val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    val config: EGLConfig
    val context: EGLContext
    val tenBit: Boolean
    /** Configuração 8 bits para superfícies que não aceitam 10 bits (H.264 do S23, monitor). */
    private val config8: EGLConfig?
    /** Com EGL_KHR_no_config_context o mesmo contexto desenha em superfícies de 8 e de 10 bits. */
    val mixedConfigs: Boolean

    init {
        val v = IntArray(2)
        check(EGL14.eglInitialize(display, v, 0, v, 1)) { "eglInitialize falhou" }
        val c10 = chooseConfig(10, 2)
        tenBit = c10 != null
        config8 = chooseConfig(8, 8)
        config = c10 ?: config8 ?: error("Nenhuma configuração EGL")
        val ext = EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS) ?: ""
        val attrs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        var ctx = EGL14.EGL_NO_CONTEXT
        if (c10 != null && config8 != null && "EGL_KHR_no_config_context" in ext) ctx = runCatching {
            val h = app.ocre.cine.raw.NativeRaw.eglNoConfigContext()
            if (h == 0L) EGL14.EGL_NO_CONTEXT else EGL14.eglGetCurrentContext()
        }.onFailure { Log.w(TAG, "contexto sem config indisponível", it) }.getOrDefault(EGL14.EGL_NO_CONTEXT)
        mixedConfigs = ctx != EGL14.EGL_NO_CONTEXT
        if (!mixedConfigs) ctx = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, attrs, 0)
        context = ctx
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext falhou" }
        Log.i(TAG, "EGL pronto, 10 bits = $tenBit, 8+10 bits no mesmo contexto = $mixedConfigs")
    }

    private fun chooseConfig(rgb: Int, alpha: Int): EGLConfig? {
        val attrs = intArrayOf(
            EGL14.EGL_RED_SIZE, rgb, EGL14.EGL_GREEN_SIZE, rgb, EGL14.EGL_BLUE_SIZE, rgb,
            EGL14.EGL_ALPHA_SIZE, alpha,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        val out = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        if (!EGL14.eglChooseConfig(display, attrs, 0, out, 0, 1, n, 0) || n[0] == 0) return null
        return out[0]
    }

    /** @param tenBit false para destinos de 8 bits: o H.264 do S23 recusa quadros RGBA 10:10:10:2 (erro 95). */
    fun createWindow(surface: Surface, tenBit: Boolean = true): EGLSurface =
        EGL14.eglCreateWindowSurface(display, if (!tenBit && mixedConfigs) config8 else config, surface, intArrayOf(EGL14.EGL_NONE), 0)
            .also { if (it == EGL14.EGL_NO_SURFACE) error("eglCreateWindowSurface falhou (0x%x)".format(EGL14.eglGetError())) }

    fun createPbuffer(): EGLSurface = EGL14.eglCreatePbufferSurface(
        display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
    )

    fun makeCurrent(s: EGLSurface) { EGL14.eglMakeCurrent(display, s, s, context) }
    fun swap(s: EGLSurface) = EGL14.eglSwapBuffers(display, s)
    /** Troca de buffers sem esperar a tela: o monitor nunca segura o ritmo da gravação. */
    fun noVsync() { EGL14.eglSwapInterval(display, 0) }
    fun setTime(s: EGLSurface, ns: Long) = EGLExt.eglPresentationTimeANDROID(display, s, ns)
    fun destroy(s: EGLSurface) { EGL14.eglDestroySurface(display, s) }

    fun release() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
    }

    companion object {
        const val TAG = "OcreEgl"
        const val EGL_RECORDABLE_ANDROID = 0x3142

        fun compile(vs: String, fs: String): Int {
            fun sh(type: Int, src: String): Int {
                val s = GLES30.glCreateShader(type)
                GLES30.glShaderSource(s, src)
                GLES30.glCompileShader(s)
                val ok = IntArray(1)
                GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
                if (ok[0] == 0) { val log = GLES30.glGetShaderInfoLog(s); GLES30.glDeleteShader(s); error("Shader: $log") }
                return s
            }
            val v = sh(GLES30.GL_VERTEX_SHADER, vs)
            val f = try { sh(GLES30.GL_FRAGMENT_SHADER, fs) } catch (e: Exception) { GLES30.glDeleteShader(v); throw e }
            val p = GLES30.glCreateProgram()
            GLES30.glAttachShader(p, v)
            GLES30.glAttachShader(p, f)
            GLES30.glBindAttribLocation(p, 0, "aPos")
            GLES30.glBindAttribLocation(p, 1, "aTex")
            GLES30.glLinkProgram(p)
            // os shaders já estão no programa: marcá-los para apagar libera a memória quando o programa sair
            GLES30.glDeleteShader(v); GLES30.glDeleteShader(f)
            val ok = IntArray(1)
            GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
            if (ok[0] == 0) { val log = GLES30.glGetProgramInfoLog(p); GLES30.glDeleteProgram(p); error("Link: $log") }
            return p
        }
    }
}
