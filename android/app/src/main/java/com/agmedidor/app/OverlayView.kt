package com.agmedidor.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.opengl.Matrix
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot

enum class Mode { CANTOS, ABERTURA, PE_DIREITO, NUVEM }

/** Fotografia do estado da medição, copiada da thread do OpenGL para desenhar por cima da câmera. */
class Snapshot(
    val viewProj: FloatArray,
    val corners: List<FloatArray>,
    val closed: Boolean,
    val hit: FloatArray?,
    val pending: List<FloatArray>,
    val openings: List<Pair<FloatArray, FloatArray>>,
    val floorY: Float?,
    val mode: Mode,
    /** Amostra da nuvem (x, y, z, ...) para a prévia, e quantos pontos ela tem. */
    val cloud: FloatArray? = null,
    val cloudN: Int = 0,
)

/** Desenha mira, cantos, paredes, cotas e aberturas projetando os pontos 3D na tela. */
class OverlayView(ctx: Context) : View(ctx) {
    var source: (() -> Snapshot?)? = null

    private val density = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0, 200, 255); strokeWidth = 4 * density; style = Paint.Style.STROKE
    }
    private val live = Paint(line).apply { color = Color.YELLOW; pathEffect = android.graphics.DashPathEffect(floatArrayOf(20f, 14f), 0f) }
    private val openingPaint = Paint(line).apply { color = Color.rgb(255, 140, 0) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3 * density; style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 15 * density; textAlign = Paint.Align.CENTER; isFakeBoldText = true
    }
    private val textBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 0, 0, 0) }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = source?.invoke()
        val cx = width / 2f
        val cy = height / 2f

        if (s != null && s.cloud != null && s.cloudN > 0) drawCloud(canvas, s.cloud, s.cloudN, s.viewProj)

        if (s != null) {
            val floor = s.floorY
            fun atFloor(p: FloatArray) = if (floor != null) floatArrayOf(p[0], floor, p[2]) else p

            // Paredes já marcadas
            val pts = s.corners.map { project(atFloor(it), s.viewProj) }
            for (i in 0 until pts.size - 1) segment(canvas, pts[i], pts[i + 1], line, s.corners[i], s.corners[i + 1])
            if (s.closed && pts.size >= 3) segment(canvas, pts.last(), pts.first(), line, s.corners.last(), s.corners.first())
            pts.forEach { p -> if (p != null) canvas.drawCircle(p.x, p.y, 6 * density, dot) }

            // Linha "ao vivo" do último canto até a mira
            val hit = s.hit
            if (s.mode == Mode.CANTOS && !s.closed && hit != null && s.corners.isNotEmpty()) {
                val last = s.corners.last()
                segment(canvas, project(atFloor(last), s.viewProj), project(atFloor(hit), s.viewProj), live, last, hit)
            }

            // Aberturas prontas (retângulo vertical entre os dois pontos)
            s.openings.forEach { (a, b) -> drawOpening(canvas, a, b, s.viewProj, openingPaint) }

            // Abertura em andamento
            if (s.pending.isNotEmpty()) {
                val a = s.pending[0]
                project(a, s.viewProj)?.let { canvas.drawCircle(it.x, it.y, 6 * density, dot) }
                if (hit != null) drawOpening(canvas, a, hit, s.viewProj, live)
            }
        }

        // Mira no centro: verde quando há superfície, vermelha quando não há
        cross.color = if (s?.hit != null) Color.GREEN else Color.RED
        val r = 18 * density
        canvas.drawCircle(cx, cy, r, cross)
        canvas.drawLine(cx - r * 1.6f, cy, cx - r * 0.5f, cy, cross)
        canvas.drawLine(cx + r * 0.5f, cy, cx + r * 1.6f, cy, cross)
        canvas.drawLine(cx, cy - r * 1.6f, cx, cy - r * 0.5f, cross)
        canvas.drawLine(cx, cy + r * 0.5f, cx, cy + r * 1.6f, cross)
        canvas.drawCircle(cx, cy, 2.5f * density, cross)
    }

    private val cloudPaint = Paint().apply { color = Color.argb(200, 0, 255, 140); strokeWidth = 3 * density }
    private var screenBuf = FloatArray(0)

    /** Prévia da nuvem: projeta a amostra de pontos (sem alocar por ponto). */
    private fun drawCloud(canvas: Canvas, c: FloatArray, n: Int, m: FloatArray) {
        if (screenBuf.size < n * 2) screenBuf = FloatArray(n * 2)
        var k = 0
        val w = width.toFloat()
        val h = height.toFloat()
        for (i in 0 until n) {
            val x = c[i * 3]; val y = c[i * 3 + 1]; val z = c[i * 3 + 2]
            val cw = m[3] * x + m[7] * y + m[11] * z + m[15]
            if (cw <= 0.05f) continue
            val sx = (m[0] * x + m[4] * y + m[8] * z + m[12]) / cw
            val sy = (m[1] * x + m[5] * y + m[9] * z + m[13]) / cw
            if (sx < -1f || sx > 1f || sy < -1f || sy > 1f) continue
            screenBuf[k++] = (sx + 1f) / 2f * w
            screenBuf[k++] = (1f - sy) / 2f * h
        }
        if (k > 0) canvas.drawPoints(screenBuf, 0, k, cloudPaint)
    }

    private fun drawOpening(canvas: Canvas, a: FloatArray, b: FloatArray, vp: FloatArray, paint: Paint) {
        val c = listOf(
            floatArrayOf(a[0], a[1], a[2]), floatArrayOf(b[0], a[1], b[2]),
            floatArrayOf(b[0], b[1], b[2]), floatArrayOf(a[0], b[1], a[2]),
        ).map { project(it, vp) }
        for (i in 0 until 4) {
            val p = c[i]
            val q = c[(i + 1) % 4]
            if (p != null && q != null) canvas.drawLine(p.x, p.y, q.x, q.y, paint)
        }
        val w = hypot((b[0] - a[0]).toDouble(), (b[2] - a[2]).toDouble())
        val h = abs(b[1] - a[1]).toDouble()
        val mid = project(floatArrayOf((a[0] + b[0]) / 2, (a[1] + b[1]) / 2, (a[2] + b[2]) / 2), vp)
        if (mid != null) label(canvas, mid.x, mid.y, "${fmt(w)} x ${fmt(h)}")
    }

    /** Segmento com a cota (distância horizontal, em planta) no meio. */
    private fun segment(canvas: Canvas, p: PointF?, q: PointF?, paint: Paint, a: FloatArray, b: FloatArray) {
        if (p == null || q == null) return
        canvas.drawLine(p.x, p.y, q.x, q.y, paint)
        val d = hypot((b[0] - a[0]).toDouble(), (b[2] - a[2]).toDouble())
        label(canvas, (p.x + q.x) / 2, (p.y + q.y) / 2, "${fmt(d)} m")
    }

    private fun label(canvas: Canvas, x: Float, y: Float, s: String) {
        val w = text.measureText(s) / 2 + 6 * density
        val h = text.textSize
        canvas.drawRoundRect(RectF(x - w, y - h, x + w, y + h * 0.45f), 6 * density, 6 * density, textBg)
        canvas.drawText(s, x, y, text)
    }

    /** Mundo (metros) -> pixels da tela. Retorna null se o ponto estiver atrás da câmera. */
    private fun project(p: FloatArray, vp: FloatArray): PointF? {
        val out = FloatArray(4)
        Matrix.multiplyMV(out, 0, vp, 0, floatArrayOf(p[0], p[1], p[2], 1f), 0)
        if (out[3] <= 0.01f) return null
        val nx = out[0] / out[3]
        val ny = out[1] / out[3]
        return PointF((nx + 1f) / 2f * width, (1f - ny) / 2f * height)
    }
}
