package app.ocre.cine.gl

import android.graphics.SurfaceTexture
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import app.ocre.cine.color.Gamut
import app.ocre.cine.color.LogCurve
import app.ocre.cine.color.Mat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch

/** Parâmetros de cor e monitoramento, trocados de forma atômica entre threads. */
enum class InputKind { HLG10, ISP_LOG, SDR }

data class RenderParams(
    val curve: LogCurve = LogCurve.OCRE_LOG,
    val gamut: Gamut = LogCurve.OCRE_LOG.gamut,
    /** Entrada: HLG 10 bits (BT.2020), OCRE Log aplicada no ISP (8 bits, Rec.709) ou SDR comum. */
    val input: InputKind = InputKind.HLG10,
    val gain: Float = 1f,
    val view: Int = 1,
    val zebra: Float = 0f,
    val peaking: Float = 0f,
    val desqueeze: Float = 1f,
    /** Zoom digital na GPU (a alta velocidade da Samsung ignora o zoom da câmera). */
    val crop: Float = 1f,
    /** Histograma e forma de onda visíveis: sem eles, a leitura da GPU (glReadPixels) não roda. */
    val scopes: Boolean = false,
)

/**
 * Pipeline: câmera -> SurfaceTexture (OES) -> shader de cor -> [monitor] + [codificador] + [análise].
 * Roda numa thread própria com contexto EGL de 10 bits.
 */
class GlRenderer(private val onAnalysis: (ByteArray, Int, Int) -> Unit) {
    private val thread = HandlerThread("OcreGL").apply { start() }
    val handler = Handler(thread.looper)

    private lateinit var egl: EglCore
    private lateinit var pbuffer: EGLSurface
    private var oesTex = 0
    private var surfaceTexture: SurfaceTexture? = null
    var cameraSurface: Surface? = null; private set

    private var previewSurface: EGLSurface? = null
    private var previewW = 0; private var previewH = 0
    private var encoderSurface: EGLSurface? = null
    private var encW = 0; private var encH = 0
    private var bufW = 1920; private var bufH = 1080

    private val programs = HashMap<String, Int>()
    private var hasYuvExt = false
    @Volatile var params = RenderParams()
    @Volatile var frameListener: ((Long) -> Unit)? = null

    private var fbo = 0; private var fboTex = 0
    private val anaW = 192; private val anaH = 108
    private val anaBuf = ByteBuffer.allocateDirect(anaW * anaH * 4).order(ByteOrder.nativeOrder())
    private var frameCount = 0L
    private val startMs = SystemClock.uptimeMillis()
    private val texMatrix = FloatArray(16)

    /**
     * Orientação. A câmera do S23 entrega o quadro com a rotação do sensor embutida na matriz da
     * SurfaceTexture (imagem em pé na orientação natural do celular). Antes o app desenhava isso num
     * retângulo deitado e a imagem ficava espremida. Agora o quadro é girado pela rotação da tela.
     */
    @Volatile var displayRotation = 90
    /** Rotação da tela no início da gravação: fica fixa durante o plano. */
    @Volatile var recordRotation = 90
    /** Orientação do sensor da lente atual (graus), para completar a rotação que a câmera não embutiu. */
    @Volatile var sensorOrientation = 90
    /** Quanto falta girar (horário) a saída da matriz da câmera para ficar em pé na orientação natural. */
    @Volatile private var naturalDelta = 0
    /** O conteúdo em pé na orientação natural é mais alto que largo (celular em pé com sensor a 90°/270°). */
    @Volatile var swapNatural = true; private set
    /** A imagem no monitor está em pé (retrato). */
    val imagePortrait get() = swapNatural != (displayRotation % 180 == 90)
    /** Rotação anti-horária aplicada ao quad para a tela atual. */
    private fun screenAngle(d: Int) = ((d - naturalDelta) % 360 + 360) % 360
    @Volatile var onOrientation: (() -> Unit)? = null
    private var lastPrevRect = floatArrayOf(0f, 0f, 1f, 1f)

    /** Rotação (anti-horária, graus) do quadro no codificador: sempre deitado; em pé, o player gira pelo metadado. */
    fun encoderAngle(d: Int): Int {
        val a = screenAngle(d)
        // deitado = conteúdo natural em pé girado de um quarto de volta
        return if (swapNatural == (d % 180 == 90)) a else screenAngle(if (swapNatural) 90 else 0)
    }
    /** Metadado de rotação do MP4 (horário) para o vídeo abrir em pé quando gravado em pé. */
    fun orientationHint(d: Int): Int = ((encoderAngle(d) - screenAngle(d)) % 360 + 360) % 360

    /** Matriz 2×2 (coluna) que gira o quad por [deg] e o encaixa em W×H sem deformar. */
    private fun posMatrix(deg: Int, w: Int, h: Int, contentAspectAfterRot: Float, fill: Boolean): FloatArray {
        val va = w.toFloat() / h
        // tamanho final em pixels (metade)
        var fw: Float; var fh: Float
        if (fill || contentAspectAfterRot > va) { fw = w / 2f; fh = fw / contentAspectAfterRot } else { fh = h / 2f; fw = fh * contentAspectAfterRot }
        if (fill) { fw = w / 2f; fh = h / 2f }
        val odd = deg % 180 != 0
        val px = if (odd) fh else fw; val py = if (odd) fw else fh
        val r = Math.toRadians(deg.toDouble()); val c = Math.cos(r).toFloat(); val s = Math.sin(r).toFloat()
        lastFit = floatArrayOf(fw * 2 / w, fh * 2 / h)
        // M = diag(2/w, 2/h) * R(deg) * diag(px, py), em ordem de coluna para o GLSL
        return floatArrayOf(c * px * 2 / w, s * px * 2 / h, -s * py * 2 / w, c * py * 2 / h)
    }
    private var lastFit = floatArrayOf(1f, 1f)

    /**
     * Onde a imagem fica no monitor, em pixels da janela (origem em cima à esquerda), o raio dos cantos e o
     * fundo em volta. Sem retângulo (r <= l), a imagem se encaixa na tela inteira como antes.
     */
    data class PreviewFrame(val l: Float = 0f, val t: Float = 0f, val r: Float = 0f, val b: Float = 0f,
                            val radius: Float = 0f, val bg: Int = 0xFF111213.toInt(), val blur: Boolean = false)
    @Volatile var frame = PreviewFrame()
    private var maskRect = floatArrayOf(-1e5f, -1e5f, 1e5f, 1e5f)
    /** Distância (em texels) entre as amostras do peaking: um pixel da tela cobre vários texels em 4K. */
    private var peakStep = 1f
    private var lastPreviewTs = 0L
    /** Fator de ruído para o peaking, a partir do ISO real da câmera (atualizado pelas leituras). */
    @Volatile var noise = 1f
    private var lastAnalysisTs = 0L
    private var maskRadius = 0f
    private var blitProg = 0
    private var blurA = IntArray(3); private var blurB = IntArray(3)   // fbo, textura, largura(0 = não criado)
    private var blurAH = 0; private var blurBH = 0

    private fun makeTarget(w: Int, h: Int): IntArray {
        val t = IntArray(1); GLES30.glGenTextures(1, t, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t[0])
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        val f = IntArray(1); GLES30.glGenFramebuffers(1, f, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, f[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, t[0], 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        return intArrayOf(f[0], t[0], w)
    }
    private fun freeTarget(a: IntArray) {
        if (a[2] == 0) return
        GLES30.glDeleteFramebuffers(1, intArrayOf(a[0]), 0); GLES30.glDeleteTextures(1, intArrayOf(a[1]), 0); a[2] = 0
    }

    private fun blit(tex: Int, tw: Int, th: Int, dim: Float, sat: Float) {
        if (blitProg == 0) blitProg = EglCore.compile(Shaders.BLIT_VS, Shaders.BLIT_FS)
        GLES30.glUseProgram(blitProg)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(blitProg, "uImg"), 0)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(blitProg, "uTexel"), 1f / tw, 1f / th)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(blitProg, "uDim"), dim)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(blitProg, "uSat"), sat)
        quad.position(0); GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quad); GLES30.glEnableVertexAttribArray(0)
        quad.position(2); GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quad); GLES30.glEnableVertexAttribArray(1)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    /** Fundo de vidro: a cena reduzida duas vezes, desfocada e escurecida, esticada na tela inteira. */
    private fun drawBlurBackground(p: RenderParams, yuv: Boolean, d: Int) {
        val aw = 320; val ah = (320f * previewH / previewW).toInt().coerceIn(48, 960)
        val bw = 40; val bh = (40f * previewH / previewW).toInt().coerceIn(6, 120)
        if (blurA[2] != aw || blurAH != ah) { freeTarget(blurA); blurA = makeTarget(aw, ah); blurAH = ah }
        if (blurB[2] != bw || blurBH != bh) { freeTarget(blurB); blurB = makeTarget(bw, bh); blurBH = bh }
        maskRect = floatArrayOf(-1e5f, -1e5f, 1e5f, 1e5f); maskRadius = 0f
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, blurA[0])
        GLES30.glViewport(0, 0, aw, ah)
        // fundo desfocado sempre com a imagem natural: sem zebra, peaking ou falsa cor
        draw(program("prev", yuv), p.copy(view = 1, zebra = 0f, peaking = 0f), posMatrix(screenAngle(d), aw, ah, 1f, fill = true))
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, blurB[0])
        GLES30.glViewport(0, 0, bw, bh)
        blit(blurA[1], aw, ah, 1f, 1f)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, previewW, previewH)
        blit(blurB[1], bw, bh, 0.5f, 1.4f)
    }

    private val quad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f)); position(0)
    }

    init {
        runSync {
            egl = EglCore()
            pbuffer = egl.createPbuffer()
            egl.makeCurrent(pbuffer)
            val ext = GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: ""
            hasYuvExt = ext.contains("GL_EXT_YUV_target")
            Log.i(TAG, "GL_EXT_YUV_target = $hasYuvExt")
            val t = IntArray(1)
            GLES30.glGenTextures(1, t, 0)
            oesTex = t[0]
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            setupFbo()
            val st = SurfaceTexture(oesTex)
            st.setOnFrameAvailableListener({ drawFrame() }, handler)
            surfaceTexture = st
            cameraSurface = Surface(st)
        }
    }

    val tenBitEgl get() = egl.tenBit
    /** A GPU consegue ler HLG10 com precisão (YUV direto) e gravar 10 bits na superfície do codificador. */
    val can10Bit get() = hasYuvExt && egl.tenBit

    /** Ajusta o tamanho do buffer que a câmera entrega (= resolução de gravação). */
    fun setBufferSize(w: Int, h: Int) = runSync {
        bufW = w; bufH = h
        surfaceTexture?.setDefaultBufferSize(w, h)
    }

    fun setPreview(surface: Surface?, w: Int, h: Int) = runSync {
        // como no codificador: tira a superfície de "atual" antes de destruí-la
        previewSurface?.let { egl.makeCurrent(pbuffer); egl.destroy(it) }
        // falha aqui só deixa o monitor apagado até a próxima superfície (não derruba o app)
        previewSurface = surface?.let { runCatching { egl.createWindow(it, tenBit = false) }.onFailure { e -> android.util.Log.e("OcreGL", "monitor", e) }.getOrNull() }
        previewW = w; previewH = h
    }

    fun setEncoder(surface: Surface?, w: Int, h: Int, tenBit: Boolean = true) = runSync {
        encoderSurface?.let { egl.makeCurrent(pbuffer); egl.destroy(it) }
        encoderSurface = surface?.let { egl.createWindow(it, tenBit) }
        encW = w; encH = h
    }

    private fun setupFbo() {
        val t = IntArray(1); GLES30.glGenTextures(1, t, 0); fboTex = t[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, anaW, anaH, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        val f = IntArray(1); GLES30.glGenFramebuffers(1, f, 0); fbo = f[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, fboTex, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun program(kind: String, yuv: Boolean): Int {
        val key = "$kind-$yuv"
        return programs.getOrPut(key) {
            val fs = when (kind) {
                "rec" -> Shaders.record(yuv)
                "prev" -> Shaders.preview(yuv)
                else -> Shaders.analysis(yuv)
            }
            EglCore.compile(Shaders.VERTEX, fs)
        }
    }

    private fun drawFrame() {
        val st = surfaceTexture ?: return
        egl.makeCurrent(previewSurface ?: encoderSurface ?: pbuffer)
        st.updateTexImage()
        st.getTransformMatrix(texMatrix)
        // rotação já embutida pela câmera: compara a matriz com a padrão (só espelho vertical)
        val embedded = when {
            texMatrix[0] > 0.5f && texMatrix[5] < -0.5f -> 0
            texMatrix[1] < -0.5f && texMatrix[4] < -0.5f -> 90
            texMatrix[0] < -0.5f && texMatrix[5] > 0.5f -> 180
            texMatrix[1] > 0.5f && texMatrix[4] > 0.5f -> 270
            else -> sensorOrientation   // espelhada (frontal): assume compensação completa
        }
        val delta = ((sensorOrientation - embedded) % 360 + 360) % 360
        val axesSwapped = kotlin.math.abs(texMatrix[0]) < 0.5f
        val sw = axesSwapped != (delta % 180 == 90)
        if (sw != swapNatural || delta != naturalDelta || frameCount == 0L) { naturalDelta = delta; swapNatural = sw; onOrientation?.invoke() }
        val ts = st.timestamp
        val p = params
        val yuv = hasYuvExt && p.input == InputKind.HLG10

        // tamanho do conteúdo já em pé na orientação natural
        val natW = if (swapNatural) minOf(bufW, bufH) else maxOf(bufW, bufH); val natH = if (swapNatural) maxOf(bufW, bufH) else minOf(bufW, bufH)
        encoderSurface?.let { es ->
            egl.makeCurrent(es)
            GLES30.glViewport(0, 0, encW, encH)
            draw(program("rec", yuv), p, posMatrix(encoderAngle(recordRotation), encW, encH, 1f, fill = true))
            egl.setTime(es, ts)
            egl.swap(es)
        }
        // Monitor no máximo a ~60 quadros/s. Na câmera lenta (240 fps) desenhar e trocar o monitor a cada quadro
        // prendia o laço no ritmo da tela e o arquivo ficava com ~60 quadros/s em vez de 240.
        val drawPreview = ts - lastPreviewTs >= 15_500_000L || ts < lastPreviewTs
        if (drawPreview) lastPreviewTs = ts
        if (drawPreview) previewSurface?.let { ps ->
            egl.makeCurrent(ps)
            egl.noVsync()
            val f = frame
            GLES30.glViewport(0, 0, previewW, previewH)
            GLES30.glClearColor(((f.bg shr 16) and 255) / 255f, ((f.bg shr 8) and 255) / 255f, (f.bg and 255) / 255f, 1f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            // gira pela tela e encaixa mantendo a proporção (dessqueeze anamórfico no eixo longo do quadro)
            val d = displayRotation
            val odd = d % 180 == 90
            val aw = (if (odd) natH else natW).toFloat(); val ah = (if (odd) natW else natH).toFloat()
            val aspect = if (aw >= ah) aw / ah * p.desqueeze else aw / ah / p.desqueeze
            if (f.blur) drawBlurBackground(p, yuv, d)
            if (f.r > f.l + 8 && f.b > f.t + 8) {
                // quadro definido pela interface do tema: a imagem preenche o retângulo, com cantos arredondados
                val vx = f.l.toInt(); val vy = (previewH - f.b).toInt(); val vw = (f.r - f.l).toInt(); val vh = (f.b - f.t).toInt()
                maskRect = floatArrayOf(vx.toFloat(), vy.toFloat(), (vx + vw).toFloat(), (vy + vh).toFloat()); maskRadius = f.radius
                GLES30.glViewport(vx, vy, vw, vh)
                peakStep = maxOf(1f, maxOf(bufW, bufH).toFloat() / maxOf(vw, vh))
                GLES30.glEnable(GLES30.GL_BLEND)
                GLES30.glBlendFuncSeparate(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA, GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
                draw(program("prev", yuv), p, posMatrix(screenAngle(d), vw, vh, aspect, fill = true))
                GLES30.glDisable(GLES30.GL_BLEND)
                lastPrevRect = floatArrayOf(1f, 1f)
            } else {
                maskRect = floatArrayOf(-1e5f, -1e5f, 1e5f, 1e5f); maskRadius = 0f
                peakStep = maxOf(1f, maxOf(bufW, bufH).toFloat() / maxOf(previewW, previewH))
                draw(program("prev", yuv), p, posMatrix(screenAngle(d), previewW, previewH, aspect, fill = false))
                lastPrevRect = floatArrayOf(lastFit[0], lastFit[1])
            }
            egl.swap(ps)
        }
        if (p.scopes && (ts - lastAnalysisTs >= 200_000_000L || ts < lastAnalysisTs)) {
            lastAnalysisTs = ts
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
            GLES30.glViewport(0, 0, anaW, anaH)
            draw(program("ana", yuv), p, posMatrix(encoderAngle(displayRotation), anaW, anaH, 1f, fill = true))
            anaBuf.position(0)
            GLES30.glReadPixels(0, 0, anaW, anaH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, anaBuf)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            val arr = ByteArray(anaW * anaH * 4); anaBuf.position(0); anaBuf.get(arr)
            onAnalysis(arr, anaW, anaH)
        }
        frameCount++
        frameListener?.invoke(ts)
    }

    /**
     * Ponto tocado (0..1, y para baixo; dentro do quadro da imagem quando há [frame]) → ponto no sensor (0..1 da área ativa), para medir luz e foco.
     * Desfaz o encaixe, a rotação da tela e a matriz da câmera.
     */
    fun screenToSensor(nx: Float, ny: Float): Pair<Float, Float>? {
        val m = texMatrix.copyOf()
        val fx = lastPrevRect[0]; val fy = lastPrevRect[1]
        // ndc do toque, relativo ao retângulo da imagem
        val x = (nx * 2 - 1) / fx; val y = (1 - ny * 2) / fy
        if (kotlin.math.abs(x) > 1.05f || kotlin.math.abs(y) > 1.05f) return null
        val r = Math.toRadians(-screenAngle(displayRotation).toDouble()); val c = Math.cos(r).toFloat(); val s = Math.sin(r).toFloat()
        val qx = c * x - s * y; val qy = s * x + c * y
        val cr = maxOf(1f, params.crop)
        val ax = 0.5f + ((qx + 1) / 2 - 0.5f) / cr; val ay = 0.5f + ((qy + 1) / 2 - 0.5f) / cr
        val u = m[0] * ax + m[4] * ay + m[12]; val v = m[1] * ax + m[5] * ay + m[13]
        return u.coerceIn(0f, 1f) to (1 - v).coerceIn(0f, 1f)
    }

    private fun draw(prog: Int, p: RenderParams, pos: FloatArray) {
        GLES30.glUseProgram(prog)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        fun u(n: String) = GLES30.glGetUniformLocation(prog, n)
        GLES30.glUniform1i(u("uTex"), 0)
        GLES30.glUniformMatrix4fv(u("uTexMatrix"), 1, false, texMatrix, 0)
        GLES30.glUniformMatrix2fv(u("uPos"), 1, false, pos, 0)
        GLES30.glUniform1f(u("uCrop"), p.crop)
        GLES30.glUniform4f(u("uRect"), maskRect[0], maskRect[1], maskRect[2], maskRect[3])
        GLES30.glUniform1f(u("uRadius"), maskRadius)
        GLES30.glUniform1i(u("uInput"), when (p.input) { InputKind.HLG10 -> if (hasYuvExt) 1 else 0; InputKind.ISP_LOG -> 2; InputKind.SDR -> 3 })
        GLES30.glUniform1i(u("uCurve"), p.curve.glId)
        val src = if (p.input == InputKind.HLG10) Gamut.REC2020 else Gamut.REC709
        GLES30.glUniformMatrix3fv(u("uToTarget"), 1, false, Mat.toGl(Mat.convert(src, p.gamut)), 0)
        GLES30.glUniformMatrix3fv(u("uTo709"), 1, false, Mat.toGl(Mat.convert(src, Gamut.REC709)), 0)
        GLES30.glUniform1f(u("uGain"), p.gain)
        GLES30.glUniform1i(u("uView"), p.view)
        GLES30.glUniform1f(u("uZebra"), p.zebra)
        GLES30.glUniform1f(u("uPeaking"), p.peaking)
        GLES30.glUniform2f(u("uTexel"), peakStep / bufW, peakStep / bufH)
        GLES30.glUniform2f(u("uPx"), 1f / bufW, 1f / bufH)
        GLES30.glUniform1f(u("uNoise"), noise)
        GLES30.glUniform1f(u("uTime"), (SystemClock.uptimeMillis() - startMs) / 1000f)
        quad.position(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quad)
        GLES30.glEnableVertexAttribArray(0)
        quad.position(2)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quad)
        GLES30.glEnableVertexAttribArray(1)
        // atributos aTex precisam de 4 componentes para a matriz da SurfaceTexture: z=0, w=1 por padrão
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    fun runSync(block: () -> Unit) {
        if (Thread.currentThread() == thread) { block(); return }
        val latch = CountDownLatch(1)
        var err: Throwable? = null
        handler.post { try { block() } catch (t: Throwable) { err = t } finally { latch.countDown() } }
        latch.await()
        err?.let { throw it }
    }

    fun release() {
        runSync {
            previewSurface?.let { egl.destroy(it) }
            encoderSurface?.let { egl.destroy(it) }
            cameraSurface?.release()
            surfaceTexture?.release()
            egl.destroy(pbuffer)
            egl.release()
        }
        thread.quitSafely()
    }

    companion object { const val TAG = "OcreGL" }
}
