package com.agmedidor.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Detalhe de um cômodo: planta, medidas e exportação. */
class RoomActivity : Activity() {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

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

        root.addView(PlanView(this).apply { this.room = room }, LinearLayout.LayoutParams(-1, 0, 1.4f).apply { topMargin = dp(8) })

        val details = StringBuilder()
        for (i in 0 until room.wallCount) details.append("Parede ${i + 1}: ${fmt(room.wallLength(i))} m\n")
        room.openings.forEachIndexed { i, o ->
            details.append("${if (o.isDoor) "Porta" else "Janela"} ${i + 1} (parede ${o.wall + 1}): ")
            details.append("${fmt(o.width)} x ${fmt(o.height)} m")
            if (!o.isDoor) details.append(", peitoril ${fmt(o.sill)} m")
            details.append(", a ${fmt(o.offset)} m do início da parede\n")
        }
        val scroll = ScrollView(this)
        scroll.addView(TextView(this).apply {
            text = details.toString()
            textSize = 14f
            setPadding(0, dp(8), 0, dp(8))
        })
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 0.8f))

        val row = LinearLayout(this)
        fun btn(t: String, onClick: () -> Unit) = Button(this).apply {
            text = t
            isAllCaps = false
            setOnClickListener { onClick() }
        }
        val name = room.name
        row.addView(btn("Exportar DXF") { shareFile(this, "$name.dxf", Dxf.build(listOf(room)), "application/dxf") }
            .apply { setBackgroundColor(Color.rgb(21, 101, 192)); setTextColor(Color.WHITE) },
            LinearLayout.LayoutParams(0, dp(56), 1f).apply { setMargins(0, 0, dp(4), 0) })
        row.addView(btn("Exportar CSV") { shareFile(this, "$name.csv", Csv.build(listOf(room)), "text/csv") },
            LinearLayout.LayoutParams(0, dp(56), 1f).apply { setMargins(0, 0, dp(4), 0) })
        row.addView(btn("Excluir") {
            AlertDialog.Builder(this)
                .setTitle("Excluir \"$name\"?")
                .setMessage("As medidas deste cômodo serão apagadas do celular.")
                .setPositiveButton("Excluir") { _, _ -> RoomStore.delete(this, room.id); finish() }
                .setNegativeButton("Cancelar", null)
                .show()
        }, LinearLayout.LayoutParams(0, dp(56), 0.8f))
        root.addView(row)

        setContentView(root)
    }
}
