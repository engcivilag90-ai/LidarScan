package com.agmedidor.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Detalhe de um cômodo: planta (com a nuvem vista de cima), medidas e exportação. */
class RoomActivity : Activity() {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val room = RoomStore.get(this, intent.getLongExtra("id", -1))
        if (room == null) {
            finish()
            return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(28), dp(12), dp(12))
        }
        root.addView(TextView(this).apply {
            text = room.name
            textSize = 24f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = room.summary()
            textSize = 14f
            alpha = 0.75f
        })

        val plan = PlanView(this).apply { this.room = room }
        root.addView(plan, LinearLayout.LayoutParams(-1, 0, 1.4f).apply { topMargin = dp(8) })

        val details = StringBuilder()
        for (i in 0 until room.wallCount) details.append("Parede ${i + 1}: ${fmt(room.wallLength(i))} m\n")
        room.openings.forEachIndexed { i, o ->
            details.append("${if (o.isDoor) "Porta" else "Janela"} ${i + 1} (parede ${o.wall + 1}): ")
            details.append("${fmt(o.width)} x ${fmt(o.height)} m")
            if (!o.isDoor) details.append(", peitoril ${fmt(o.sill)} m")
            details.append(", a ${fmt(o.offset)} m do início da parede\n")
        }
        if (room.cloudPoints > 0) {
            details.append("\nNuvem de pontos: ${String.format(java.util.Locale("pt", "BR"), "%,d", room.cloudPoints)} pontos.\n")
            details.append("LAS/PLY/XYZ em metros, Z para cima, Z = 0 no piso. ")
            details.append("X/Y coincidem com o DXF deste cômodo (exportado sozinho).\n")
        }
        val scroll = ScrollView(this)
        scroll.addView(TextView(this).apply {
            text = details.toString()
            textSize = 14f
            setPadding(0, dp(8), 0, dp(8))
        })
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 0.8f))

        fun btn(t: String, onClick: () -> Unit) = Button(this).apply {
            text = t
            isAllCaps = false
            setOnClickListener { onClick() }
        }
        val name = room.name

        if (room.cloudPoints > 0) {
            val cloudRow = LinearLayout(this)
            for (fmtE in CloudExport.Format.values()) {
                cloudRow.addView(btn("Nuvem ${fmtE.ext.uppercase()}") { exportCloud(room, fmtE) }
                    .apply { setBackgroundColor(Color.rgb(46, 125, 50)); setTextColor(Color.WHITE) },
                    LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(0, 0, dp(4), dp(4)) })
            }
            root.addView(cloudRow)
            loadPlanCloud(room, plan)
        }

        val row = LinearLayout(this)
        row.addView(btn("Exportar DXF") { shareFile(this, "$name.dxf", Dxf.build(listOf(room)), "application/dxf") }
            .apply { setBackgroundColor(Color.rgb(21, 101, 192)); setTextColor(Color.WHITE) },
            LinearLayout.LayoutParams(0, dp(56), 1f).apply { setMargins(0, 0, dp(4), 0) })
        row.addView(btn("Exportar CSV") { shareFile(this, "$name.csv", Csv.build(listOf(room)), "text/csv") },
            LinearLayout.LayoutParams(0, dp(56), 1f).apply { setMargins(0, 0, dp(4), 0) })
        row.addView(btn("Excluir") {
            AlertDialog.Builder(this)
                .setTitle("Excluir \"$name\"?")
                .setMessage("As medidas (e a nuvem) deste cômodo serão apagadas do celular.")
                .setPositiveButton("Excluir") { _, _ -> RoomStore.delete(this, room.id); finish() }
                .setNegativeButton("Cancelar", null)
                .show()
        }, LinearLayout.LayoutParams(0, dp(56), 0.8f))
        root.addView(row)

        setContentView(root)
    }

    /** Carrega a nuvem e mostra uma amostra em planta (fatia entre 0,3 m e 2,0 m acima do piso = paredes). */
    private fun loadPlanCloud(room: Room, plan: PlanView) {
        Thread {
            val c = try { CloudFiles.read(CloudFiles.file(filesDir, room.id)) } catch (e: Exception) { null } ?: return@Thread
            val floor = room.floorY ?: run {
                var m = Float.MAX_VALUE
                for (i in 0 until c.count) m = minOf(m, c.pos[i * 3 + 1])
                m.toDouble()
            }
            val maxPts = 60_000
            val step = maxOf(1, c.count / (maxPts * 2))
            val out = FloatArray(maxPts * 2)
            var k = 0
            var i = 0
            while (i < c.count && k + 1 < out.size) {
                val h = c.pos[i * 3 + 1] - floor
                if (h > 0.3 && h < 2.0) {
                    out[k++] = c.pos[i * 3]
                    out[k++] = -c.pos[i * 3 + 2]
                }
                i += step
            }
            val res = out.copyOf(k)
            runOnUiThread { plan.cloudPlan = res }
        }.start()
    }

    private fun exportCloud(room: Room, format: CloudExport.Format) {
        if (busy) return
        busy = true
        val wait = AlertDialog.Builder(this)
            .setMessage("Gerando arquivo ${format.ext.uppercase()}...")
            .setCancelable(false).show()
        Thread {
            val result: Any = try {
                val c = CloudFiles.read(CloudFiles.file(filesDir, room.id))
                    ?: throw IllegalStateException("arquivo da nuvem não encontrado")
                val f = exportFile(this, "${room.name}.${format.ext}")
                CloudExport.write(c, room, format, f)
                f
            } catch (e: Throwable) {
                e.message ?: e.javaClass.simpleName
            }
            runOnUiThread {
                wait.dismiss()
                busy = false
                if (result is java.io.File) shareExisting(this, result, format.mime)
                else Toast.makeText(this, "Erro ao exportar: $result", Toast.LENGTH_LONG).show()
            }
        }.start()
    }
}
