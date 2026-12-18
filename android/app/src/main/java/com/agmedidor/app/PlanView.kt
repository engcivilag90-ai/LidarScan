package com.agmedidor.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max

/** Desenho da planta do cômodo, ajustado à tela, com as cotas das paredes e (se houver) a nuvem vista de cima. */
class PlanView(ctx: Context) : View(ctx) {
    var room: Room? = null
        set(value) { field = value; invalidate() }

    /** Pontos da nuvem em planta: x0, y0, x1, y1... (mesmas coordenadas dos cantos). */
    var cloudPlan: FloatArray? = null
        set(value) { field = value; invalidate() }

    private val d = resources.displayMetrics.density
    private val wall = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(21, 101, 192); strokeWidth = 4 * d; style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 21, 101, 192); style = Paint.Style.FILL }
    private val open = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 140, 0); strokeWidth = 7 * d; style = Paint.Style.STROKE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.DKGRAY; textSize = 13 * d; textAlign = Paint.Align.CENTER }
    private val openTxt = Paint(txt).apply { color = Color.rgb(200, 100, 0); textSize = 11 * d }
    private val pts = Paint().apply { color = Color.argb(90, 60, 60, 60); strokeWidth = 1.5f * d }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.WHITE)
        val r = room ?: return
        val cloud = cloudPlan
        if (r.corners.size < 2 && (cloud == null || cloud.size < 4)) return

        var minX = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        for (p in r.corners) {
            minX = minOf(minX, p.x); maxX = maxOf(maxX, p.x); minY = minOf(minY, p.y); maxY = maxOf(maxY, p.y)
        }
        if (cloud != null) {
            var i = 0
            while (i + 1 < cloud.size) {
                val x = cloud[i].toDouble(); val y = cloud[i + 1].toDouble()
                minX = minOf(minX, x); maxX = maxOf(maxX, x); minY = minOf(minY, y); maxY = maxOf(maxY, y)
                i += 2
            }
        }
        val pad = 48 * d
        val scale = minOf((width - 2 * pad) / max(maxX - minX, 0.1), (height - 2 * pad) / max(maxY - minY, 0.1)).toFloat()
        val ox = (width - (maxX - minX).toFloat() * scale) / 2
        val oy = (height - (maxY - minY).toFloat() * scale) / 2
        fun sxd(x: Double) = ox + (x - minX).toFloat() * scale
        fun syd(y: Double) = height - (oy + (y - minY).toFloat() * scale)   // y da planta para cima
        fun sx(p: P2) = sxd(p.x)
        fun sy(p: P2) = syd(p.y)

        if (cloud != null) {
            val screen = FloatArray(cloud.size)
            var i = 0
            while (i + 1 < cloud.size) {
                screen[i] = sxd(cloud[i].toDouble())
                screen[i + 1] = syd(cloud[i + 1].toDouble())
                i += 2
            }
            canvas.drawPoints(screen, pts)
        }

        if (r.closed) {
            val path = Path()
            r.corners.forEachIndexed { i, p -> if (i == 0) path.moveTo(sx(p), sy(p)) else path.lineTo(sx(p), sy(p)) }
            path.close()
            canvas.drawPath(path, fill)
        }

        for (i in 0 until r.wallCount) {
            val (a, b) = r.wall(i)
            canvas.drawLine(sx(a), sy(a), sx(b), sy(b), wall)
            val ang = atan2(sy(b) - sy(a), sx(b) - sx(a))
            val mx = (sx(a) + sx(b)) / 2
            val my = (sy(a) + sy(b)) / 2
            var deg = Math.toDegrees(ang.toDouble()).toFloat()
            if (deg > 90) deg -= 180
            if (deg < -90) deg += 180
            canvas.save()
            canvas.rotate(deg, mx, my)
            canvas.drawText(fmt(r.wallLength(i)), mx, my - 8 * d, txt)
            canvas.restore()
        }

        for (o in r.openings) {
            if (o.wall >= r.wallCount) continue
            val (a, b) = r.wall(o.wall)
            val len = hypot(b.x - a.x, b.y - a.y)
            if (len < 1e-6) continue
            val ux = (b.x - a.x) / len
            val uy = (b.y - a.y) / len
            val p1 = P2(a.x + ux * o.offset, a.y + uy * o.offset)
            val p2 = P2(a.x + ux * (o.offset + o.width), a.y + uy * (o.offset + o.width))
            canvas.drawLine(sx(p1), sy(p1), sx(p2), sy(p2), open)
            canvas.drawText(o.label(), (sx(p1) + sx(p2)) / 2, (sy(p1) + sy(p2)) / 2 + 18 * d, openTxt)
        }
    }
}
