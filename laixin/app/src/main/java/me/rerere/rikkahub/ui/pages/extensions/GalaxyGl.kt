/* 来信 · OrangeChat / RikkaHub · AGPL v3 */
package me.rerere.rikkahub.ui.pages.extensions

import android.opengl.GLES20
import android.opengl.GLES20.GL_BLEND
import android.opengl.GLES20.GL_ONE
import android.opengl.GLES20.GL_ONE_MINUS_SRC_ALPHA
import android.opengl.GLES20.GL_SRC_ALPHA
import android.opengl.GLES20.glBlendFunc
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * 星河渲染。一帧的层序与预览逐层对应：
 * 底色 → 暗尘 → 气与丝（半分辨率离屏）→ 合成 → 尘埃粒子 → 记忆星 → 压暗。
 * 只改着色器里的相机，几何全部是静态 VBO。
 */
internal class GalaxyGl {
    private var quad = 0
    private var point = 0
    private var bg = 0
    private var vig = 0
    private var blit = 0
    private var line = 0

    private val bufGas = IntArray(1)
    private val bufFil = IntArray(1)
    private val bufDust = IntArray(1)
    private val bufStar = IntArray(1)
    private val bufSpike = IntArray(1)
    private val bufPoint = IntArray(1)
    private val bufTw = IntArray(1)
    private val bufDyn = IntArray(1)
    private val bufFull = IntArray(1)
    private val bufLine = IntArray(1)

    private var texCloud = 0
    private var texSoft = 0
    private var texStar = 0
    private var texRay = 0
    private var texRing = 0

    private var fbo = 0
    private var fboTex = 0
    private var fboW = 0
    private var fboH = 0

    private var gasCount = 0
    private var filCount = 0
    private var dustCount = 0
    private var starCount = 0
    private var spikeCount = 0
    private var pointCount = 0
    private var lineCount = 0
    private var lineFor = -2

    private var loaded: GalaxyModel? = null
    private var density = 3f
    private var viewLogicalW = 0f
    private var viewLogicalH = 0f

    private val dynData = FloatArray(6 * 15)

    private val QUAD_VS = """
        uniform float uCosT, uSinT, uCosP, uSinP, uDist, uFocal, uRef, uLit, uCloud;
        uniform vec2 uView;
        attribute vec3 aPos;
        attribute vec2 aCorner;
        attribute vec4 aRad;
        attribute vec4 aCol;
        attribute vec2 aUv;
        varying vec4 vCol;
        varying vec2 vUv;
        void main() {
            float x1 = aPos.x * uCosT + aPos.z * uSinT;
            float z1 = -aPos.x * uSinT + aPos.z * uCosT;
            float y2 = aPos.y * uCosP - z1 * uSinP;
            float z2 = aPos.y * uSinP + z1 * uCosP;
            float vz = max(uDist - z2, 0.6);
            float s = uFocal / vz;
            float k = s / uRef;
            vec2 c = vec2(uView.x * 0.5 + x1 * s, uView.y * 0.5 - y2 * s);
            float m = aRad.w;
            vec2 rr;
            if (m < 0.5) { rr = aRad.xy * k; }
            else if (m < 2.5) {
                float R = max(1.2, aRad.x * k);
                if (m > 1.5) R = R * 2.6;
                rr = vec2(R, R);
            }
            else if (m < 3.5) { rr = vec2(max(1.2, aRad.x * k) * 2.2, aRad.y); }
            else if (m < 4.5) { float R = max(4.0, aRad.x * k); rr = vec2(R * 3.2, R * 0.85); }
            else if (m < 5.5) { float R = max(9.0, aRad.x * k); rr = vec2(R * 4.4, R * 1.9); }
            else { float R = max(1.2, aRad.x * k); rr = vec2(R, R); }
            float ca = cos(aRad.z);
            float sa = sin(aRad.z);
            vec2 off = vec2(aCorner.x * rr.x * ca - aCorner.y * rr.y * sa,
                            aCorner.x * rr.x * sa + aCorner.y * rr.y * ca);
            vec2 p = c + off;
            gl_Position = vec4(p.x / uView.x * 2.0 - 1.0, 1.0 - p.y / uView.y * 2.0, 0.0, 1.0);
            vCol = aCol;
            vCol.a *= uLit;
            if (m > 0.5) vCol.a *= clamp(1.0 - 0.30 * (vz / uDist), 0.0, 1.0);
            vUv = aCorner * 0.5 + 0.5;
            if (uCloud > 0.5) vUv = (vUv + vec2(aUv.x, 0.0)) / vec2(3.0, 1.0);
            else vUv = vUv + aUv;
        }
    """.trimIndent()

    private val QUAD_FS = """
        precision mediump float;
        uniform sampler2D uTex;
        varying vec4 vCol;
        varying vec2 vUv;
        void main() {
            float a = texture2D(uTex, vUv).a;
            gl_FragColor = vec4(vCol.rgb, a * vCol.a);
        }
    """.trimIndent()

    private val POINT_VS = """
        uniform float uCosT, uSinT, uCosP, uSinP, uDist, uFocal, uRef, uLit, uDev, uTime;
        uniform vec2 uView;
        attribute vec3 aPos;
        attribute float aSize;
        attribute vec4 aCol;
        attribute vec3 aTw;
        varying vec4 vCol;
        varying float vSlow;
        void main() {
            float x1 = aPos.x * uCosT + aPos.z * uSinT;
            float z1 = -aPos.x * uSinT + aPos.z * uCosT;
            float y2 = aPos.y * uCosP - z1 * uSinP;
            float z2 = aPos.y * uSinP + z1 * uCosP;
            float vz = max(uDist - z2, 0.6);
            float s = uFocal / vz;
            float k = s / uRef;
            vec2 c = vec2(uView.x * 0.5 + x1 * s, uView.y * 0.5 - y2 * s);
            gl_Position = vec4(c.x / uView.x * 2.0 - 1.0, 1.0 - c.y / uView.y * 2.0, 0.0, 1.0);
            float sz = aSize * k * 1.15;
            float slow = aTw.z;
            float ps;
            if (slow > 0.5) ps = 2.0 * max(1.5, sz * 1.9);
            else ps = max(0.6, sz);
            ps = max(ps, 1.0);
            gl_PointSize = ps * uDev;
            float tw;
            if (slow > 0.5) tw = 0.90 + 0.10 * sin(uTime * aTw.y * 0.4 + aTw.x);
            else tw = 0.80 + 0.20 * sin(uTime * aTw.y + aTw.x);
            float fade = clamp(1.25 - 0.45 * (vz / uDist), 0.15, 1.2);
            float a = min(1.0, aCol.a * 0.92 * uLit * tw * fade);
            if (slow < 0.5) a *= clamp(sz, 0.0, 1.0);
            vCol = vec4(aCol.rgb, a);
            vSlow = slow;
        }
    """.trimIndent()

    private val POINT_FS = """
        precision mediump float;
        varying vec4 vCol;
        varying float vSlow;
        void main() {
            vec2 d = gl_PointCoord - 0.5;
            float r = length(d) * 2.0;
            float a;
            if (vSlow > 0.5) a = pow(max(0.0, 1.0 - r), 2.2);
            else a = 1.0 - smoothstep(0.55, 1.0, r);
            a *= vCol.a;
            if (a < 0.004) discard;
            gl_FragColor = vec4(vCol.rgb, a);
        }
    """.trimIndent()

    private val FULL_VS = """
        attribute vec2 aCorner;
        uniform vec2 uView;
        varying vec2 vPx;
        varying vec2 vUv;
        void main() {
            vPx = (aCorner * 0.5 + 0.5) * uView;
            vUv = aCorner * 0.5 + 0.5;
            gl_Position = vec4(aCorner.x, aCorner.y, 0.0, 1.0);
        }
    """.trimIndent()

    private val BG_FS = """
        precision mediump float;
        uniform vec2 uView;
        varying vec2 vPx;
        void main() {
            vec2 c = uView * 0.5;
            float d = length(vPx - c) / (max(uView.x, uView.y) * 0.78);
            d = clamp(d, 0.0, 1.0);
            vec3 col;
            if (d < 0.55) col = mix(vec3(11.0, 6.0, 20.0) / 255.0, vec3(6.0, 3.0, 11.0) / 255.0, d / 0.55);
            else col = mix(vec3(6.0, 3.0, 11.0) / 255.0, vec3(2.0, 1.0, 4.0) / 255.0, (d - 0.55) / 0.45);
            gl_FragColor = vec4(col, 1.0);
        }
    """.trimIndent()

    private val VIG_FS = """
        precision mediump float;
        uniform vec2 uView;
        varying vec2 vPx;
        void main() {
            vec2 c = vec2(uView.x * 0.5, uView.y * 0.52);
            float r0 = min(uView.x, uView.y) * 0.30;
            float r1 = max(uView.x, uView.y) * 0.80;
            float d = length(vPx - c);
            float a = clamp((d - r0) / max(r1 - r0, 1.0), 0.0, 1.0) * 0.40;
            gl_FragColor = vec4(0.0, 0.0, 0.0, a);
        }
    """.trimIndent()

    private val LINE_VS = """
        uniform float uCosT, uSinT, uCosP, uSinP, uDist, uFocal, uLit, uWidth, uPick;
        uniform vec2 uView;
        attribute vec3 aPos;
        attribute vec3 aOther;
        attribute vec4 aCol;
        attribute float aSide;
        attribute float aEnd;
        attribute vec2 aIdx;
        varying vec4 vCol;

        vec3 project(vec3 p) {
            float x1 = p.x * uCosT + p.z * uSinT;
            float z1 = -p.x * uSinT + p.z * uCosT;
            float y2 = p.y * uCosP - z1 * uSinP;
            float z2 = p.y * uSinP + z1 * uCosP;
            float vz = max(uDist - z2, 0.6);
            float s = uFocal / vz;
            return vec3(uView.x * 0.5 + x1 * s, uView.y * 0.5 - y2 * s, vz);
        }

        void main() {
            vec3 pa = project(aPos);
            vec3 pb = project(aOther);
            vec2 d = pb.xy - pa.xy;
            float len = length(d);
            if (len < 0.01) { d = vec2(1.0, 0.0); } else { d = d / len; }
            vec2 n = vec2(-d.y, d.x);
            vec2 p = mix(pa.xy, pb.xy, aEnd) + n * aSide * uWidth;
            gl_Position = vec4(p.x / uView.x * 2.0 - 1.0, 1.0 - p.y / uView.y * 2.0, 0.0, 1.0);
            float hl = 0.0;
            if (uPick >= 0.0 && (abs(aIdx.x - uPick) < 0.5 || abs(aIdx.y - uPick) < 0.5)) hl = 1.0;
            float span = length(aPos - aOther);
            float a = aCol.a * uLit * (1.0 + 4.5 * hl) * clamp(1.55 - span * 0.11, 0.18, 1.0);
            if (uPick >= 0.0 && hl < 0.5) a *= 0.30;
            if (min(pa.z, pb.z) < 0.65) a = 0.0;
            vCol = vec4(aCol.rgb, a);
        }
    """.trimIndent()

    private val LINE_FS = """
        precision mediump float;
        varying vec4 vCol;
        void main() {
            if (vCol.a < 0.002) discard;
            gl_FragColor = vec4(vCol.rgb, vCol.a);
        }
    """.trimIndent()

    private val BLIT_FS = """
        precision mediump float;
        uniform sampler2D uTex;
        varying vec2 vUv;
        void main() {
            gl_FragColor = vec4(texture2D(uTex, vUv).rgb, 1.0);
        }
    """.trimIndent()

    private fun compile(type: Int, src: String): Int {
        val id = GLES20.glCreateShader(type)
        GLES20.glShaderSource(id, src)
        GLES20.glCompileShader(id)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(id)
            GLES20.glDeleteShader(id)
            throw IllegalStateException("shader: $log")
        }
        return id
    }

    private fun link(vs: String, fs: String): Int {
        val v = compile(GLES20.GL_VERTEX_SHADER, vs)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("link: " + GLES20.glGetProgramInfoLog(p))
        GLES20.glDeleteShader(v)
        GLES20.glDeleteShader(f)
        return p
    }

    private fun setup() {
        quad = link(QUAD_VS, QUAD_FS)
        point = link(POINT_VS, POINT_FS)
        bg = link(FULL_VS, BG_FS)
        vig = link(FULL_VS, VIG_FS)
        blit = link(FULL_VS, BLIT_FS)
        line = link(LINE_VS, LINE_FS)
        GLES20.glGenBuffers(1, bufGas, 0)
        GLES20.glGenBuffers(1, bufFil, 0)
        GLES20.glGenBuffers(1, bufDust, 0)
        GLES20.glGenBuffers(1, bufStar, 0)
        GLES20.glGenBuffers(1, bufSpike, 0)
        GLES20.glGenBuffers(1, bufPoint, 0)
        GLES20.glGenBuffers(1, bufTw, 0)
        GLES20.glGenBuffers(1, bufDyn, 0)
        GLES20.glGenBuffers(1, bufFull, 0)
        GLES20.glGenBuffers(1, bufLine, 0)
        val full = floatArrayOf(-1f, -1f, 1f, -1f, 1f, 1f, -1f, -1f, 1f, 1f, -1f, 1f)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bufFull[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, full.size * 4, floats(full), GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GL_BLEND)
    }

    private fun floats(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(data).also { it.position(0) }

    private fun texture(data: ByteArray, w: Int, h: Int): Int {
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val buf = ByteBuffer.allocateDirect(data.size).order(ByteOrder.nativeOrder()).put(data)
        buf.position(0)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return t[0]
    }

    private fun upload(target: IntArray, data: FloatArray) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, target[0])
        if (data.isEmpty()) {
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 0, null, GLES20.GL_STATIC_DRAW)
        } else {
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, data.size * 4, floats(data), GLES20.GL_STATIC_DRAW)
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    /** 模型换了才重新上传。 */
    private fun load(model: GalaxyModel) {
        if (loaded === model) return
        loaded = model
        upload(bufGas, model.gas); gasCount = model.gasCount
        upload(bufFil, model.fil); filCount = model.filCount
        upload(bufDust, model.dust); dustCount = model.dustCount
        upload(bufStar, model.star); starCount = model.starCount
        upload(bufSpike, model.spike); spikeCount = model.spikeCount
        upload(bufPoint, model.point); pointCount = model.pointCount
        upload(bufTw, model.twinkle)
        lineCount = 0
        lineFor = -2
        if (texCloud == 0) {
            texCloud = texture(model.cloud, GalaxyModel.CLOUD_W, GalaxyModel.CLOUD_H)
            texSoft = texture(model.soft, GalaxyModel.DOT, GalaxyModel.DOT)
            texStar = texture(model.starTex, GalaxyModel.DOT, GalaxyModel.DOT)
            texRay = texture(model.ray, GalaxyModel.DOT, GalaxyModel.DOT)
            texRing = texture(model.ring, GalaxyModel.DOT, GalaxyModel.DOT)
        }
    }

    private fun ensureFbo(w: Int, h: Int) {
        if (fbo != 0 && fboW == w && fboH == h) return
        if (fbo != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            GLES20.glDeleteTextures(1, intArrayOf(fboTex), 0)
        }
        fboW = w
        fboH = h
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        val f = IntArray(1)
        GLES20.glGenFramebuffers(1, f, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, t[0], 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        fboTex = t[0]
        fbo = f[0]
    }

    /** 全屏四边形。 */
    private fun fullscreen(program: Int, tex: Int = 0) {
        GLES20.glUseProgram(program)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bufFull[0])
        val a = GLES20.glGetAttribLocation(program, "aCorner")
        GLES20.glEnableVertexAttribArray(a)
        GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 8, 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uView"), viewLogicalW, viewLogicalH)
        if (tex != 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTex"), 0)
        }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glDisableVertexAttribArray(a)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun disableAttribs() {
        for (i in 0 until 8) GLES20.glDisableVertexAttribArray(i)
    }

    private fun drawQuads(
        buffer: Int, count: Int, program: Int, tex: Int,
        add: Boolean, cloud: Boolean, camera: GalaxyCamera,
    ) {
        if (count <= 0) return
        disableAttribs()
        GLES20.glUseProgram(program)
        setCamera(program, camera)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uCloud"), if (cloud) 1f else 0f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTex"), 0)
        glBlendFunc(GL_SRC_ALPHA, if (add) GL_ONE else GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer)
        // 缓冲已绑定，属性用绝对偏移，需要非零 buffer 的 pointer
        val stride = 60
        fun attr(name: String, size: Int, offset: Int) {
            val loc = GLES20.glGetAttribLocation(program, name)
            if (loc < 0) return
            GLES20.glEnableVertexAttribArray(loc)
            GLES20.glVertexAttribPointer(loc, size, GLES20.GL_FLOAT, false, stride, offset)
        }
        attr("aPos", 3, 0)
        attr("aCorner", 2, 12)
        attr("aRad", 4, 20)
        attr("aCol", 4, 36)
        attr("aUv", 2, 52)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun setCamera(program: Int, camera: GalaxyCamera) {
        GLES20.glUseProgram(program)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uCosT"), kotlin.math.cos(camera.theta))
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uSinT"), kotlin.math.sin(camera.theta))
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uCosP"), kotlin.math.cos(camera.phi))
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uSinP"), kotlin.math.sin(camera.phi))
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uDist"), camera.dist)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uFocal"), viewLogicalW.let { min(viewLogicalW, viewLogicalH) * 1.05f })
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uRef"), min(viewLogicalW, viewLogicalH) * 1.05f / 9.2f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uLit"), camera.lit)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uView"), viewLogicalW, viewLogicalH)
    }

    fun render(model: GalaxyModel, camera: GalaxyCamera, width: Int, height: Int, densityPx: Float, time: Float) {
        if (width <= 0 || height <= 0) return
        if (quad == 0) setup()
        load(model)
        density = densityPx
        viewLogicalW = width / densityPx
        viewLogicalH = height / densityPx
        ensureFbo(max(2, width / 2), max(2, height / 2))

        // ── 底色 + 暗尘 ──
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glDisable(GL_BLEND)
        fullscreen(bg)
        GLES20.glEnable(GL_BLEND)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        setCamera(quad, camera)
        drawQuads(bufDust[0], dustCount, quad, texCloud, add = false, cloud = true, camera = camera)

        // ── 气与丝：半分辨率离屏 ──
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glViewport(0, 0, fboW, fboH)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        setCamera(quad, camera)
        drawQuads(bufGas[0], gasCount, quad, texCloud, add = true, cloud = true, camera = camera)
        drawQuads(bufFil[0], filCount, quad, texCloud, add = true, cloud = true, camera = camera)

        // ── 合成回主画面 ──
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, width, height)
        glBlendFunc(GL_ONE, GL_ONE)
        fullscreen(blit, fboTex)

        // ── 记忆之间的关联线：只画被点中的那一颗，平时一根都不画 ──
        val pickIdx = camera.picked
        if (pickIdx != lineFor) {
            lineFor = pickIdx
            val verts = if (pickIdx >= 0) model.lineFor(pickIdx) else FloatArray(0)
            lineCount = verts.size / 14
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bufLine[0])
            if (verts.isEmpty()) {
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 0, null, GLES20.GL_STREAM_DRAW)
            } else {
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, verts.size * 4, floats(verts), GLES20.GL_STREAM_DRAW)
            }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }
        if (lineCount > 0) {
            disableAttribs()
            GLES20.glUseProgram(line)
            setCamera(line, camera)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(line, "uWidth"), 0.32f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(line, "uPick"), -1f)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bufLine[0])
            attr(line, "aPos", 3, 0, 56)
            attr(line, "aOther", 3, 12, 56)
            attr(line, "aCol", 4, 24, 56)
            attr(line, "aSide", 1, 40, 56)
            attr(line, "aEnd", 1, 44, 56)
            attr(line, "aIdx", 2, 48, 56)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            glBlendFunc(GL_SRC_ALPHA, GL_ONE)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, lineCount)
        }

        // ── 尘埃粒子 ──
        if (pointCount > 0) {
            disableAttribs()
            GLES20.glUseProgram(point)
            setCamera(point, camera)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(point, "uDev"), density)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(point, "uTime"), time)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bufPoint[0])
            attr(point, "aPos", 3, 0, 32)
            attr(point, "aSize", 1, 12, 32)
            attr(point, "aCol", 4, 16, 32)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bufTw[0])
            attr(point, "aTw", 3, 0, 12)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            glBlendFunc(GL_SRC_ALPHA, GL_ONE)
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, pointCount)
        }

        // ── 记忆星与交叉光 ──
        GLES20.glUseProgram(quad)
        setCamera(quad, camera)
        drawQuads(bufStar[0], starCount, quad, texStar, add = true, cloud = false, camera = camera)
        drawQuads(bufSpike[0], spikeCount, quad, texRay, add = true, cloud = false, camera = camera)

        // ── 选中的那颗：放大、光环、十字 ──
        val pick = camera.picked
        if (pick in model.stars.indices) {
            disableAttribs()
            val s = model.stars[pick]
            GLES20.glUseProgram(quad)
            setCamera(quad, camera)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(quad, "uCloud"), 0f)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texStar)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(quad, "uTex"), 0)
            glBlendFunc(GL_SRC_ALPHA, GL_ONE)
            val phase = (time * 0.55f) % 1f
            val ringR = s.size * (3.0f + phase * 1.6f)
            drawDyn(s.x, s.y, s.z, s.size, 0f, 0f, s.r, s.g, s.b, s.alpha, 2f, texStar)
            drawDyn(s.x, s.y, s.z, s.size, 0.35f, 0f, s.r, s.g, s.b, s.alpha * 0.85f, 3f, texRay)
            drawDyn(s.x, s.y, s.z, s.size, 0.35f, (Math.PI / 2).toFloat(), s.r, s.g, s.b, s.alpha * 0.85f, 3f, texRay)
            drawDyn(s.x, s.y, s.z, ringR, 0f, 0f, 1f, 1f, 1f, (1f - phase) * 0.8f, 6f, texRing)
        }

        // ── 四周压暗 ──
        GLES20.glEnable(GL_BLEND)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        fullscreen(vig)
    }

    private fun attr(program: Int, name: String, size: Int, offset: Int, stride: Int) {
        val loc = GLES20.glGetAttribLocation(program, name)
        if (loc < 0) return
        GLES20.glEnableVertexAttribArray(loc)
        GLES20.glVertexAttribPointer(loc, size, GLES20.GL_FLOAT, false, stride, offset)
    }

    /** 单个动态四边形。顶点很小，直接换缓冲内容。 */
    private fun drawDyn(
        x: Float, y: Float, z: Float, ax: Float, ay: Float, rot: Float,
        r: Float, g: Float, b: Float, a: Float, mode: Float, tex: Int,
    ) {
        val corner = floatArrayOf(-1f, -1f, 1f, -1f, 1f, 1f, -1f, -1f, 1f, 1f, -1f, 1f)
        var o = 0
        for (i in 0 until 6) {
            dynData[o] = x; dynData[o + 1] = y; dynData[o + 2] = z
            dynData[o + 3] = corner[i * 2]; dynData[o + 4] = corner[i * 2 + 1]
            dynData[o + 5] = ax; dynData[o + 6] = ay; dynData[o + 7] = rot; dynData[o + 8] = mode
            dynData[o + 9] = r; dynData[o + 10] = g; dynData[o + 11] = b; dynData[o + 12] = a
            dynData[o + 13] = 0f; dynData[o + 14] = 0f
            o += 15
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bufDyn[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, dynData.size * 4, floats(dynData), GLES20.GL_STREAM_DRAW)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(quad, "uTex"), 0)
        attr(quad, "aPos", 3, 0, 60)
        attr(quad, "aCorner", 2, 12, 60)
        attr(quad, "aRad", 4, 20, 60)
        attr(quad, "aCol", 4, 36, 60)
        attr(quad, "aUv", 2, 52, 60)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    fun release() {
        if (quad != 0) {
            GLES20.glDeleteProgram(quad)
            GLES20.glDeleteProgram(point)
            GLES20.glDeleteProgram(bg)
            GLES20.glDeleteProgram(vig)
            GLES20.glDeleteProgram(blit)
            GLES20.glDeleteProgram(line)
            quad = 0
        }
        val texs = intArrayOf(texCloud, texSoft, texStar, texRay, texRing, fboTex)
        GLES20.glDeleteTextures(texs.size, texs, 0)
        GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        fbo = 0
        loaded = null
    }
}
