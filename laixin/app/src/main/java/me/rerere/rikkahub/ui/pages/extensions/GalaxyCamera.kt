/* 来信 · OrangeChat / RikkaHub · AGPL v3 */
package me.rerere.rikkahub.ui.pages.extensions

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 相机与投影。和 WebGL 预览同一套方程：
 * 先绕 y 轴转 yaw，再绕屏幕横轴俯仰 pitch，最后按 dist 做透视。
 */
internal class GalaxyCamera {
    @Volatile var theta = 0.6f
    @Volatile var phi = 0.34f
    @Volatile var dist = 17f
    @Volatile var distGoal = 17f
    @Volatile var intro = 0f
    @Volatile var picked = -1
    @Volatile var autoRotate = true
    @Volatile private var lastTouchAt = 0L

    fun touch() {
        lastTouchAt = System.nanoTime() / 1_000_000L
    }

    fun yaw(dx: Float) { theta -= dx * 0.006f; touch() }

    fun pitch(dy: Float) {
        phi = (phi + dy * 0.0052f).coerceIn(-1.25f, 1.25f)
        touch()
    }

    fun zoom(factor: Float) {
        distGoal = (distGoal / factor).coerceIn(8f, 64f)
        touch()
    }

    fun zoomBy(factor: Float) { distGoal = (distGoal * factor).coerceIn(8f, 64f); touch() }

    /** 只在渲染线程调用。 */
    fun tick(dt: Float) {
        intro = min(1.8f, intro + dt * 1.1f)
        val idle = System.nanoTime() / 1_000_000L - lastTouchAt > 220L
        if (idle && autoRotate) theta += 0.030f * dt
        dist += (distGoal - dist) * min(1f, dt * 7f)
    }

    val lit: Float get() = (intro / 0.9f).coerceIn(0f, 1f)

    /** 屏幕坐标（逻辑像素，和预览一致）。返回 null 表示在相机后方。 */
    fun project(x: Float, y: Float, z: Float, viewW: Float, viewH: Float): FloatArray? {
        val ct = cos(theta); val st = sin(theta)
        val cp = cos(phi); val sp = sin(phi)
        val x1 = x * ct + z * st
        val z1 = -x * st + z * ct
        val y2 = y * cp - z1 * sp
        val z2 = y * sp + z1 * cp
        val vz = dist - z2
        if (vz < 0.6f) return null
        val focal = min(viewW, viewH) * 1.05f
        val s = focal / vz
        return floatArrayOf(viewW * 0.5f + x1 * s, viewH * 0.5f - y2 * s, s, vz)
    }

    /** 命中测试：返回最近的记忆星下标，或 -1。坐标是逻辑像素。 */
    fun pick(model: GalaxyModel, px: Float, py: Float, viewW: Float, viewH: Float, radius: Float): Int {
        var best = radius
        var hit = -1
        model.stars.forEachIndexed { i, s ->
            val q = project(s.x, s.y, s.z, viewW, viewH) ?: return@forEachIndexed
            val dx = q[0] - px
            val dy = q[1] - py
            val d = kotlin.math.sqrt(dx * dx + dy * dy)
            if (d < best) { best = d; hit = i }
        }
        return hit
    }

    fun focal(viewW: Float, viewH: Float) = min(viewW, viewH) * 1.05f
}
