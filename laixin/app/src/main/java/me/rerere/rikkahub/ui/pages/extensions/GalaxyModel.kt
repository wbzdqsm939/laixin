/* 来信 · OrangeChat / RikkaHub · AGPL v3 */
package me.rerere.rikkahub.ui.pages.extensions

import me.rerere.rikkahub.data.service.OmbreBrainService.Bucket
import me.rerere.rikkahub.data.service.OmbreBrainService.Network
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** 盘半径（世界单位）与旋臂缠绕系数，和预览完全一致。 */
internal const val GAL_R = 5.8f
internal const val SPIRAL = 1.22f
private const val TAU = 6.2831853f

/** 一颗记忆。位置只由记忆桶的字段决定，不含随机性，重绘不变形。 */
internal class MemStar(
    val id: String, val title: String, val created: String, val domain: String,
    val pinned: Boolean, val valence: Float, val arousal: Float, val content: String,
    val x: Float, val y: Float, val z: Float,
    val size: Float, val alpha: Float,
    val r: Float, val g: Float, val b: Float,
)

/** 两颗记忆之间的关联。权重来自它们共有的概念、标签，或 OB 显式写下的关联。 */
internal class MemLink(val a: Int, val b: Int, val weight: Float)

/**
 * 星河的几何。全部在 CPU 上一次性算好，上传成 VBO；
 * 旋转、俯仰、缩放只在着色器里做，所以拖动不吃 CPU。
 */
internal class GalaxyModel(
    val gas: FloatArray, val gasCount: Int,
    val fil: FloatArray, val filCount: Int,
    val dust: FloatArray, val dustCount: Int,
    val star: FloatArray, val starCount: Int,
    val spike: FloatArray, val spikeCount: Int,
    val point: FloatArray, val pointCount: Int,
    val twinkle: FloatArray,
    val stars: List<MemStar>,
    val links: List<MemLink>,
    val cloud: ByteArray,
    val soft: ByteArray,
    val starTex: ByteArray,
    val ray: ByteArray,
    val ring: ByteArray,
) {
    val memoryCount: Int get() = stars.size

    /** 只有被点中的那颗才连出线。没点选时星河道干净，一根线都不画。 */
    fun linksOf(index: Int): List<MemLink> {
        if (index !in stars.indices) return emptyList()
        return links.filter { it.a == index || it.b == index }.sortedByDescending { it.weight }.take(9)
    }

    fun lineFor(index: Int): FloatArray =
        lineVerts(stars, linksOf(index))

    companion object {
        const val CLOUD_W = 384
        const val CLOUD_H = 128
        const val DOT = 128

        fun empty(): GalaxyModel = GalaxyModel(
            FloatArray(0), 0, FloatArray(0), 0, FloatArray(0), 0,
            FloatArray(0), 0, FloatArray(0), 0, FloatArray(0), 0, FloatArray(0),
            emptyList(), emptyList(),
            cloudTexture(), softTexture(), starTexture(), rayTexture(), ringTexture(),
        )

        fun build(buckets: List<Bucket>, network: Network? = null): GalaxyModel {
            val random = Random(20261214)
            fun gauss(): Float = (random.nextFloat() + random.nextFloat() + random.nextFloat()) / 1.5f - 1f

            // ── 气 ──
            val gas = Verts(3640 * 90 + 90)
            fun gasColor(k: Float): IntArray = when {
                k < 0.26f -> intArrayOf(255, 176, 212)
                k < 0.52f -> intArrayOf(198, 168, 255)
                else -> intArrayOf(142, 182, 255)
            }
            repeat(3000) {
                val r = 0.22f + random.nextFloat().pow(0.95f) * GAL_R * 1.06f
                val arm = if (random.nextFloat() < 0.5f) 0f else Math.PI.toFloat()
                val k = r / GAL_R
                val a = arm + SPIRAL * r + gauss() * (0.10f + 0.16f * k)
                val c = gasColor(k)
                gas.quad(
                    cos(a) * r, gauss() * 0.42f * (1f - k * 0.35f), sin(a) * r,
                    (0.55f + random.nextFloat().pow(1.7f) * 1.95f) * 5.06f, 0f, 0f,
                    c[0] / 255f, c[1] / 255f, c[2] / 255f, 0.0026f + random.nextFloat() * 0.0040f,
                    (random.nextFloat() * 3f).toInt().toFloat(), 0f, 0f,
                )
            }
            repeat(320) {
                val r = random.nextFloat().pow(1.5f) * 1.7f
                val a = random.nextFloat() * TAU
                gas.quad(
                    cos(a) * r, gauss() * 0.5f, sin(a) * r,
                    (0.9f + random.nextFloat() * 2.0f) * 5.06f, 0f, 0f,
                    1f, 214f / 255f, 232f / 255f, 0.0030f + random.nextFloat() * 0.0038f,
                    (random.nextFloat() * 3f).toInt().toFloat(), 0f, 0f,
                )
            }

            // ── 丝 ──
            val fil = Verts(620 * 90 + 90)
            repeat(620) {
                val r = 0.55f + random.nextFloat().pow(0.86f) * GAL_R
                val arm = if (random.nextFloat() < 0.5f) 0f else Math.PI.toFloat()
                val k = r / GAL_R
                val a = arm + SPIRAL * r + gauss() * 0.075f
                val c = when {
                    k < 0.3f -> intArrayOf(255, 205, 228)
                    k < 0.6f -> intArrayOf(216, 196, 255)
                    else -> intArrayOf(170, 200, 255)
                }
                val fa = a + Math.PI.toFloat() / 2f - kotlin.math.atan(1f / (SPIRAL * max(r, 0.35f)))
                fil.quad(
                    cos(a) * r, gauss() * 0.12f, sin(a) * r,
                    (0.14f + random.nextFloat() * 0.42f) * 5.06f, 0f, fa,
                    c[0] / 255f, c[1] / 255f, c[2] / 255f, 0.014f + random.nextFloat() * 0.044f,
                    0f, 0f, 4f,
                )
            }

            // ── 暗尘 ──
            val dust = Verts(200 * 90 + 90)
            repeat(200) {
                val r = 0.50f + random.nextFloat().pow(0.75f) * GAL_R * 0.96f
                val arm = if (random.nextFloat() < 0.5f) 0f else Math.PI.toFloat()
                val a = arm + SPIRAL * r + gauss() * 0.06f - 0.16f
                dust.quad(
                    cos(a) * r * 0.985f, gauss() * 0.07f, sin(a) * r * 0.985f,
                    (0.70f + random.nextFloat() * 2.0f) * 5.06f, 0f, 0f,
                    7f / 255f, 5f / 255f, 12f / 255f, 0.10f + random.nextFloat() * 0.20f,
                    (random.nextFloat() * 3f).toInt().toFloat(), 0f, 5f,
                )
            }

            // ── 尘埃粒子（点精灵）──
            val parts = ArrayList<Float>(34000 * 8)
            val twinkle = ArrayList<Float>(34000 * 3)
            fun push(x: Float, y: Float, z: Float, size: Float, alpha: Float, c: IntArray, slow: Boolean) {
                parts.add(x); parts.add(y); parts.add(z); parts.add(size)
                parts.add(c[0] / 255f); parts.add(c[1] / 255f); parts.add(c[2] / 255f); parts.add(alpha)
                // 闪烁参数写在后面三组，保持 8 的步长 → 单独数组
                twinkle.add(random.nextFloat() * TAU)
                twinkle.add(0.4f + random.nextFloat() * 1.2f)
                twinkle.add(if (slow) 1f else 0f)
            }
            val CORE = intArrayOf(255, 244, 252)
            val HALO = intArrayOf(198, 204, 252)
            repeat(26000) {
                val r = 0.04f + random.nextFloat().pow(0.78f) * GAL_R
                val arm = if (random.nextFloat() < 0.5f) 0f else Math.PI.toFloat()
                val k = r / GAL_R
                val spread = 0.28f + 0.85f * k
                val stray = random.nextFloat() < 0.62f
                val a = arm + SPIRAL * r + gauss() * spread * (if (stray) 3.1f else 1f)
                val thin = 1f - k * 0.5f
                val c = when {
                    k < 0.20f -> intArrayOf(255, 232, 244)
                    k < 0.48f -> intArrayOf(252, 196, 230)
                    k < 0.74f -> intArrayOf(212, 180, 252)
                    else -> intArrayOf(186, 206, 255)
                }
                push(cos(a) * r, gauss() * 0.78f * thin, sin(a) * r,
                    0.36f + random.nextFloat() * 0.8f, 0.075f + random.nextFloat() * 0.22f, c, false)
            }
            repeat(1800) {
                val r = random.nextFloat().pow(1.7f) * 1.10f
                val a = random.nextFloat() * TAU
                push(cos(a) * r, gauss() * 0.55f, sin(a) * r,
                    0.42f + random.nextFloat() * 0.85f, 0.14f + random.nextFloat() * 0.40f, CORE, false)
            }
            repeat(2200) {
                val r = 1.1f + random.nextFloat().pow(0.7f) * 5.1f
                val a = random.nextFloat() * TAU
                push(cos(a) * r, gauss() * (0.72f + r * 0.26f), sin(a) * r,
                    0.38f + random.nextFloat() * 0.65f, 0.09f + random.nextFloat() * 0.22f, HALO, true)
            }
            repeat(1300) {
                val r = 6f + random.nextFloat() * 16f
                val u = random.nextFloat() * 2f - 1f
                val a = random.nextFloat() * TAU
                val sq = sqrt(max(0f, 1f - u * u))
                val c = when {
                    random.nextFloat() < 0.10f -> intArrayOf(255, 226, 186)
                    random.nextFloat() < 0.45f -> intArrayOf(226, 206, 255)
                    else -> intArrayOf(198, 216, 255)
                }
                push(r * sq * cos(a), r * u * 0.85f, r * sq * sin(a),
                    0.28f + random.nextFloat() * 0.6f, 0.08f + random.nextFloat() * 0.20f, c, true)
            }
            repeat(110) {
                val r = 0.9f + random.nextFloat().pow(0.7f) * GAL_R * 0.92f
                val arm = if (random.nextFloat() < 0.5f) 0f else Math.PI.toFloat()
                val a = arm + SPIRAL * r + gauss() * 0.6f
                val c = if (random.nextFloat() < 0.2f) intArrayOf(255, 226, 185) else intArrayOf(235, 230, 255)
                push(cos(a) * r, gauss() * 0.5f, sin(a) * r,
                    0.9f + random.nextFloat() * 0.8f, 0.22f + random.nextFloat() * 0.26f, c, false)
            }

            // ── 记忆星与关联 ──
            val valid = buckets.filter { !it.locked }
            val stars = buildStars(valid) { gauss() }
            val links = buildLinks(valid, stars, network)
            val star = Verts(stars.size * 90 + 90)
            val spike = Verts(stars.size * 2 * 90 + 90)
            stars.forEach {
                star.quad(it.x, it.y, it.z, it.size, 0f, 0f,
                    it.r, it.g, it.b, it.alpha * 0.40f, 0f, 0f, 2f)
                if (it.pinned) {
                    spike.quad(it.x, it.y, it.z, it.size, 0.35f, 0f,
                        it.r, it.g, it.b, it.alpha * 0.85f, 0f, 0f, 3f)
                    spike.quad(it.x, it.y, it.z, it.size, 0.35f, (Math.PI / 2).toFloat(),
                        it.r, it.g, it.b, it.alpha * 0.85f, 0f, 0f, 3f)
                }
            }

            return GalaxyModel(
                gas.data, gas.vertices,
                fil.data, fil.vertices,
                dust.data, dust.vertices,
                star.data, star.vertices,
                spike.data, spike.vertices,
                parts.toFloatArray(), parts.size / 8, twinkle.toFloatArray(),
                stars, links,
                cloudTexture(), softTexture(), starTexture(), rayTexture(), ringTexture(),
            )
        }

        private fun buildStars(buckets: List<Bucket>, gauss: () -> Float): List<MemStar> {
            val random = Random(20261214)
            if (buckets.isEmpty()) return emptyList()
            val n = buckets.size
            val days = IntArray(n) { day(buckets[it].created) }
            val newest = days.maxOrNull() ?: 0
            val oldest = days.minOrNull() ?: 0
            val span = max(1, newest - oldest)
            val orderR = buckets.indices.sortedBy { hash(buckets[it].id + 'p') }
            val orderA = buckets.indices.sortedBy { hash(buckets[it].id + 'q') }
            val rankR = IntArray(n)
            val rankA = IntArray(n)
            orderR.forEachIndexed { k, idx -> rankR[idx] = k }
            orderA.forEachIndexed { k, idx -> rankA[idx] = k }
            return buckets.mapIndexed { i, b ->
                val k = ((newest - days[i]).toFloat() / span).coerceIn(0f, 1f)
                val u = (rankR[i] + 0.5f) / n
                var r = sqrt(u) * GAL_R * 0.96f + 0.34f
                if (b.pinned) r = 0.5f + hash(b.id) * 0.55f else r *= 1f - 0.08f * (1f - k)
                val a = ((rankA[i] + 0.5f) / n + (hash(b.id + 'j') - 0.5f) * 0.55f / n) * TAU +
                    SPIRAL * r * 0.55f + (b.valence?.toFloat() ?: 0f) * 0.15f
                val kk = r / GAL_R
                val warm = ((b.valence?.toFloat() ?: 0f) + 1f) / 2f
                val arousal = (b.arousal?.toFloat() ?: 0.5f).coerceIn(0f, 1f)
                val importance = ((b.importance?.toFloat() ?: 5f) / 10f).coerceIn(0f, 1f)
                val c = when {
                    b.pinned -> Triple(255, 214, 150)
                    warm > 0.62f -> Triple(255, 196, 214)
                    warm > 0.34f -> Triple(236, 214, 255)
                    else -> Triple(186, 214, 255)
                }
                val bright = 0.42f + 0.58f * arousal + 0.14f * importance
                MemStar(
                    b.id, b.title, b.created.take(10), b.domain, b.pinned,
                    b.valence?.toFloat() ?: 0f, arousal, b.content,
                    cos(a) * r,
                    (arousal - 0.5f) * 0.85f * (1f - kk * 0.4f) + gauss() * 0.05f,
                    sin(a) * r,
                    (1.25f + 1.65f * bright) * (if (b.pinned) 1.28f else 1f),
                    (bright * (1f - k * 0.35f)).coerceIn(0.12f, 0.92f),
                    c.first / 255f, c.second / 255f, c.third / 255f,
                )
            }
        }

        private fun gap(a: MemStar, b: MemStar): Float {
            val dx = a.x - b.x
            val dy = a.y - b.y
            val dz = a.z - b.z
            return dx * dx + dy * dy + dz * dz
        }

        /**
         * 关联只取「最近的几条」，不把同一标签下的每两颗都连上——
         * 那样一条高频标签就能炸出上千根线，星河会变成一团毛线。
         */
        private fun buildLinks(buckets: List<Bucket>, stars: List<MemStar>, network: Network?): List<MemLink> {
            if (stars.size < 2) return emptyList()
            val index = HashMap<String, Int>(stars.size * 2)
            stars.forEachIndexed { i, s -> index[s.id] = i }
            val best = HashMap<Long, Float>()
            fun add(a: Int, b: Int, w: Float) {
                if (a == b) return
                val lo = min(a, b); val hi = max(a, b)
                val key = lo * 100_000L + hi
                val old = best[key] ?: 0f
                if (w > old) best[key] = w
            }
            fun near(i: Int, pool: List<Int>, take: Int, w: Float) {
                val p = stars[i]
                pool.asSequence().filter { it != i }.map { it to gap(p, stars[it]) }
                    .sortedBy { it.second }.take(take).forEach { add(i, it.first, w) }
            }

            // 一、同一个概念下挂着的记忆：OB 的双链词与标签，服务端算好的
            network?.nodes.orEmpty().take(260).forEach { node ->
                val members = node.ids.mapNotNull { index[it] }.distinct()
                if (members.size < 2) return@forEach
                val pool = if (members.size > 240) members.take(240) else members
                val w = (0.28f + min(0.72f, node.freq / 14f)).coerceIn(0.28f, 1f)
                pool.forEach { i -> near(i, pool, 3, w) }
            }
            // 二、OB 显式写下的关联桶，最硬的一条
            buckets.forEachIndexed { i, b ->
                b.related.forEach { id -> index[id]?.let { add(i, it, 1f) } }
            }
            // 三、关系图取不到时，退回标签共现
            if (best.size < stars.size / 4) {
                val byTag = HashMap<String, MutableList<Int>>()
                buckets.forEachIndexed { i, b ->
                    b.tags.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
                        .forEach { t -> byTag.getOrPut(t) { ArrayList() }.add(i) }
                }
                byTag.values.forEach { m -> if (m.size in 2..60) m.forEach { i -> near(i, m, 2, 0.36f) } }
            }

            val degree = IntArray(stars.size)
            val out = ArrayList<MemLink>()
            best.entries.sortedByDescending { it.value }.forEach { (key, w) ->
                val a = (key / 100_000L).toInt()
                val b = (key % 100_000L).toInt()
                if (degree[a] >= 3 || degree[b] >= 3) return@forEach
                degree[a]++; degree[b]++
                out.add(MemLink(a, b, w))
                if (out.size >= 1_500) return out
            }
            return out
        }

        /** 每根线 6 个顶点，14 个 float：两端位置、颜色、法向侧、端别、星序。 */
        private fun lineVerts(stars: List<MemStar>, links: List<MemLink>): FloatArray {
            if (links.isEmpty()) return FloatArray(0)
            val out = FloatArray(links.size * 6 * 14)
            var o = 0
            links.forEach { e ->
                val a = stars[e.a]
                val b = stars[e.b]
                val w = e.weight.coerceIn(0f, 1f)
                val cr = 0.84f + 0.12f * w
                val cg = 0.72f + 0.10f * w
                val cb = 1f
                val alpha = 0.30f + 0.40f * w
                // 两个三角形拼成一根线：A- B+ B+ / A- B+ A-
                val SIDE = floatArrayOf(-1f, 1f, 1f, -1f, 1f, -1f)
                val END = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f)
                for (i in 0 until 6) {
                    out[o] = a.x; out[o + 1] = a.y; out[o + 2] = a.z
                    out[o + 3] = b.x; out[o + 4] = b.y; out[o + 5] = b.z
                    out[o + 6] = cr; out[o + 7] = cg; out[o + 8] = cb; out[o + 9] = alpha
                    out[o + 10] = SIDE[i]
                    out[o + 11] = END[i]
                    out[o + 12] = e.a.toFloat()
                    out[o + 13] = e.b.toFloat()
                    o += 14
                }
            }
            return out
        }

        private fun day(created: String): Int = try {
            LocalDate.parse(created.take(10)).toEpochDay().toInt()
        } catch (_: Exception) {
            0
        }

        /** FNV-1a，和预览用的同一个散列，保证同一批记忆落在同一个位置。 */
        fun hash(s: String): Float {
            var h = -2128831035 // 2166136261 as int
            for (ch in s) {
                h = h xor ch.code
                h *= 16777619
            }
            return (h.toLong() and 0xFFFFFFFFL).toFloat() / 4294967295f
        }

        // ── 贴图 ──
        fun cloudTexture(): ByteArray {
            val seeds = intArrayOf(12345, 98765, 31337)
            val out = ByteArray(CLOUD_W * CLOUD_H * 4)
            for (f in 0 until 3) {
                val field = noiseField(seeds[f])
                for (y in 0 until CLOUD_H) for (x in 0 until DOT) {
                    val o = (y * CLOUD_W + f * DOT + x) * 4
                    out[o] = 255.toByte(); out[o + 1] = 255.toByte(); out[o + 2] = 255.toByte()
                    out[o + 3] = (field[y * DOT + x].coerceIn(0f, 1f) * 255f).toInt().toByte()
                }
            }
            return out
        }

        private fun noiseField(seed: Int): FloatArray {
            var st = seed.toUInt()
            if (st == 0u) st = 1u
            fun rnd(): Float {
                st = st * 1664525u + 1013904223u
                return (st shr 8).toFloat() / 16777216f
            }
            val grids = IntArray(4) { 4 shl it }
            val cells = Array(4) { o -> FloatArray(grids[o] * grids[o]) { rnd() } }
            val out = FloatArray(DOT * DOT)
            for (y in 0 until DOT) for (x in 0 until DOT) {
                val nx = x.toFloat() / DOT
                val ny = y.toFloat() / DOT
                var sum = 0f
                var amp = 1f
                var norm = 0f
                for (o in 0 until 4) {
                    val gs = grids[o]
                    val g = cells[o]
                    val fx = nx * gs
                    val fy = ny * gs
                    val x0 = kotlin.math.floor(fx).toInt() % gs
                    val y0 = kotlin.math.floor(fy).toInt() % gs
                    val x1 = (x0 + 1) % gs
                    val y1 = (y0 + 1) % gs
                    val tx = fx - kotlin.math.floor(fx)
                    val ty = fy - kotlin.math.floor(fy)
                    val sx = tx * tx * (3f - 2f * tx)
                    val sy = ty * ty * (3f - 2f * ty)
                    val a1 = g[y0 * gs + x0]
                    val b1 = g[y0 * gs + x1]
                    val c1 = g[y1 * gs + x0]
                    val d1 = g[y1 * gs + x1]
                    sum += (a1 * (1f - sx) * (1f - sy) + b1 * sx * (1f - sy) + c1 * (1f - sx) * sy + d1 * sx * sy) * amp
                    norm += amp
                    amp *= 0.5f
                }
                val dx = nx - 0.5f
                val dy = ny - 0.5f
                val dd = sqrt(dx * dx + dy * dy) * 2f
                val fall = max(0f, 1f - dd).pow(2.2f)
                out[y * DOT + x] = ((sum / norm - 0.30f) * 2.6f * fall).coerceIn(0f, 1f)
            }
            return out
        }

        private fun alphaTex(radius: Float = 1f, f: (Float) -> Float): ByteArray {
            val out = ByteArray(DOT * DOT * 4)
            for (y in 0 until DOT) for (x in 0 until DOT) {
                val dx = (x + 0.5f) / DOT - 0.5f
                val dy = (y + 0.5f) / DOT - 0.5f
                val r = sqrt(dx * dx + dy * dy) * 2f / radius
                val o = (y * DOT + x) * 4
                out[o] = 255.toByte(); out[o + 1] = 255.toByte(); out[o + 2] = 255.toByte()
                out[o + 3] = (f(r).coerceIn(0f, 1f) * 255f).toInt().toByte()
            }
            return out
        }

        fun softTexture(): ByteArray = alphaTex { r -> max(0f, 1f - r).pow(2.2f) }

        fun starTexture(): ByteArray = alphaTex { r ->
            val halo = 0.85f * max(0f, 1f - r).pow(2.4f)
            val core = max(0f, 1f - r * 4f).pow(1.5f)
            halo + core
        }

        fun rayTexture(): ByteArray {
            val out = ByteArray(DOT * DOT * 4)
            for (y in 0 until DOT) for (x in 0 until DOT) {
                val dx = kotlin.math.abs((x + 0.5f) / DOT - 0.5f) * 2f
                val dy = (y + 0.5f) / DOT - 0.5f
                val o = (y * DOT + x) * 4
                val a = max(0f, 1f - dx).pow(1.3f) * exp(-(dy * dy) / 0.0018f)
                out[o] = 255.toByte(); out[o + 1] = 255.toByte(); out[o + 2] = 255.toByte()
                out[o + 3] = (a.coerceIn(0f, 1f) * 255f).toInt().toByte()
            }
            return out
        }

        fun ringTexture(): ByteArray = alphaTex { r ->
            val d = (r - 0.88f) / 0.055f
            exp(-(d * d))
        }
    }
}

/** 可增长的顶点缓冲。每个精灵 6 个顶点，15 个 float：pos3 + corner2 + rad4 + color4 + uv2。 */
internal class Verts(capacity: Int = 900) {
    var data = FloatArray(max(90, capacity))
        private set
    var vertices = 0
        private set

    private fun ensure(n: Int) {
        if (vertices * 15 + n > data.size) data = data.copyOf(max(data.size * 2, vertices * 15 + n))
    }

    fun quad(
        x: Float, y: Float, z: Float,
        ax: Float, ay: Float, rot: Float,
        r: Float, g: Float, b: Float, a: Float,
        u: Float, v: Float, mode: Float,
    ) {
        ensure(90)
        var o = vertices * 15
        for (i in 0 until 6) {
            data[o] = x; data[o + 1] = y; data[o + 2] = z
            data[o + 3] = CORNER[i * 2]; data[o + 4] = CORNER[i * 2 + 1]
            data[o + 5] = ax; data[o + 6] = ay; data[o + 7] = rot; data[o + 8] = mode
            data[o + 9] = r; data[o + 10] = g; data[o + 11] = b; data[o + 12] = a
            data[o + 13] = u; data[o + 14] = v
            o += 15
        }
        vertices += 6
    }

    private companion object {
        val CORNER = floatArrayOf(-1f, -1f, 1f, -1f, 1f, 1f, -1f, -1f, 1f, 1f, -1f, 1f)
    }
}
