package com.agmedidor.app

import android.app.Activity
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.Normalizer
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot

/** DXF R12 (ASCII), em metros: abre no AutoCAD e pode ser vinculado/importado no Revit. */
object Dxf {
    fun build(rooms: List<Room>): String {
        val sb = StringBuilder()
        fun g(code: Int, v: String) { sb.append(code).append('\n').append(v).append('\n') }
        fun n(v: Double) = String.format(Locale.US, "%.4f", v)

        fun line(layer: String, a: P2, b: P2) {
            g(0, "LINE"); g(8, layer)
            g(10, n(a.x)); g(20, n(a.y)); g(30, "0.0")
            g(11, n(b.x)); g(21, n(b.y)); g(31, "0.0")
        }

        fun text(layer: String, p: P2, h: Double, s: String, rotDeg: Double = 0.0) {
            g(0, "TEXT"); g(8, layer)
            g(10, n(p.x)); g(20, n(p.y)); g(30, "0.0")
            g(40, n(h)); g(1, ascii(s))
            if (rotDeg != 0.0) g(50, n(rotDeg))
        }

        /** Texto centralizado aproximadamente no ponto, girado no ângulo da parede e sempre legível. */
        fun centeredText(layer: String, c: P2, h: Double, s: String, angleRad: Double) {
            var ang = Math.toDegrees(angleRad)
            if (ang > 90) ang -= 180
            if (ang < -90) ang += 180
            val r = Math.toRadians(ang)
            val half = s.length * h * 0.45
            val start = P2(c.x - Math.cos(r) * half, c.y - Math.sin(r) * half)
            text(layer, start, h, s, ang)
        }

        g(0, "SECTION"); g(2, "HEADER")
        g(9, "\$ACADVER"); g(1, "AC1009")
        g(9, "\$INSUNITS"); g(70, "6")
        g(0, "ENDSEC")
        g(0, "SECTION"); g(2, "ENTITIES")

        var offsetX = 0.0
        for (room in rooms) {
            if (room.corners.isEmpty()) continue
            val minX = room.corners.minOf { it.x }
            val maxX = room.corners.maxOf { it.x }
            val minY = room.corners.minOf { it.y }
            val dx = offsetX - minX
            val dy = -minY
            fun t(p: P2) = P2(p.x + dx, p.y + dy)

            // Paredes e cotas
            for (i in 0 until room.wallCount) {
                val (a, b) = room.wall(i)
                line("PAREDES", t(a), t(b))
                val ang = atan2(b.y - a.y, b.x - a.x)
                val mid = P2((a.x + b.x) / 2, (a.y + b.y) / 2)
                val off = 0.12
                val m = P2(mid.x - Math.sin(ang) * off, mid.y + Math.cos(ang) * off)
                centeredText("COTAS", t(m), 0.10, fmt(room.wallLength(i)), ang)
            }

            // Portas e janelas
            for (o in room.openings) {
                if (o.wall >= room.wallCount) continue
                val (a, b) = room.wall(o.wall)
                val len = hypot(b.x - a.x, b.y - a.y)
                if (len < 1e-6) continue
                val ux = (b.x - a.x) / len
                val uy = (b.y - a.y) / len
                val p1 = P2(a.x + ux * o.offset, a.y + uy * o.offset)
                val p2 = P2(a.x + ux * (o.offset + o.width), a.y + uy * (o.offset + o.width))
                val nx = -uy * 0.15
                val ny = ux * 0.15
                line("ABERTURAS", t(p1), t(p2))
                line("ABERTURAS", t(P2(p1.x - nx, p1.y - ny)), t(P2(p1.x + nx, p1.y + ny)))
                line("ABERTURAS", t(P2(p2.x - nx, p2.y - ny)), t(P2(p2.x + nx, p2.y + ny)))
                val mid = P2((p1.x + p2.x) / 2 - nx * 2.2, (p1.y + p2.y) / 2 - ny * 2.2)
                centeredText("ABERTURAS", t(mid), 0.08, o.label(), atan2(uy, ux))
            }

            // Nome, área e pé-direito no centro
            val cx = room.corners.sumOf { it.x } / room.corners.size
            val cy = room.corners.sumOf { it.y } / room.corners.size
            centeredText("TEXTO", t(P2(cx, cy + 0.12)), 0.15, room.name, 0.0)
            if (room.closed) centeredText("TEXTO", t(P2(cx, cy - 0.10)), 0.10, "A = ${fmt(room.area)} m2", 0.0)
            room.ceilingHeight?.let { centeredText("TEXTO", t(P2(cx, cy - 0.28)), 0.10, "PD = ${fmt(it)} m", 0.0) }

            offsetX += (maxX - minX) + 1.5
        }

        g(0, "ENDSEC")
        g(0, "EOF")
        return sb.toString()
    }

    /** DXF R12 não lida bem com acentos: remove-os. */
    private fun ascii(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .replace(Regex("[^\\x20-\\x7E]"), "?")
}

/** CSV para Excel (separador ";" e vírgula decimal). */
object Csv {
    fun build(rooms: List<Room>): String {
        val sb = StringBuilder("\uFEFF")
        for (r in rooms) {
            sb.append("Cômodo;${r.name}\n")
            sb.append("Parede;Comprimento (m)\n")
            for (i in 0 until r.wallCount) sb.append("${i + 1};${fmt(r.wallLength(i))}\n")
            sb.append("Perímetro (m);${fmt(r.perimeter)}\n")
            if (r.closed) sb.append("Área (m²);${fmt(r.area)}\n")
            r.ceilingHeight?.let { sb.append("Pé-direito (m);${fmt(it)}\n") }
            if (r.openings.isNotEmpty()) {
                sb.append("Abertura;Tipo;Parede;Distância do início da parede (m);Largura (m);Altura (m);Peitoril (m)\n")
                r.openings.forEachIndexed { i, o ->
                    sb.append("${i + 1};${if (o.isDoor) "Porta" else "Janela"};${o.wall + 1};${fmt(o.offset)};${fmt(o.width)};${fmt(o.height)};${fmt(o.sill)}\n")
                }
            }
            sb.append("\n")
        }
        return sb.toString()
    }
}

/** Arquivo na pasta de exportação (cache), com nome sem acentos/espaços. */
fun exportFile(activity: Activity, fileName: String): File {
    val dir = File(activity.cacheDir, "exports").apply { mkdirs() }
    val safe = Normalizer.normalize(fileName, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "")
        .replace(Regex("[^A-Za-z0-9._-]"), "_")
    return File(dir, safe)
}

/** Grava o arquivo no cache e abre o "Compartilhar" do Android (WhatsApp, Drive, e-mail...). */
fun shareFile(activity: Activity, fileName: String, content: String, mime: String) {
    val f = exportFile(activity, fileName)
    f.writeText(content, Charsets.UTF_8)
    shareExisting(activity, f, mime)
}

/** Abre o "Compartilhar" para um arquivo já gravado na pasta de exportação. */
fun shareExisting(activity: Activity, f: File, mime: String) {
    val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", f)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, f.name)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    activity.startActivity(Intent.createChooser(send, "Enviar ${f.name}"))
}
