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

/** Desenho da planta do cômodo, ajustado à tela, com as cotas das paredes. */
class PlanView(ctx: Context) : View(ctx) {
    var room: Room? = null
        set(value) { field = value; invalidate() }

    private val d = resources.displayMetrics.density
    private val wall = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(21, 101, 192); strokeWidth = 4 * d; style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 21, 101, 192); style = Paint.Style.FILL }
    private val open = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 140, 0); strokeWidth = 7 * d; style = Paint.Style.STROKE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.DKGRAY; textSize = 13 * d; textAlign = Paint.Align.CENTER }
    private val openTxt = Paint(txt).apply { color = Color.rgb(200, 100, 0); textSize = 11 * d }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.WHITE)
        val r = room ?: return
        if (r.corners.size < 2) return
        val minX = r.corners.minOf { it.x }
        val maxX = r.corners.maxOf { it.x }
        val minY = r.corners.minOf { it.y }
        val maxY = r.corners.maxOf { it.y }
        val pad = 48 * d
        val scale = minOf((width - 2 * pad) / max(maxX - minX, 0.1), (height - 2 * pad) / max(maxY - minY, 0.1)).toFloat()
        val ox = (width - (maxX - minX).toFloat() * scale) / 2
        val oy = (height - (maxY - minY).toFloat() * scale) / 2
        fun sx(p: P2) = ox + (p.x - minX).toFloat() * scale
        fun sy(p: P2) = height - (oy + (p.y - minY).toFloat() * scale)   // y da planta para cima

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
