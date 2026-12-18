package com.agmedidor.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

/** Tela inicial: lista dos cômodos medidos, nova medição e exportação de todos. */
class MainActivity : Activity() {
    private lateinit var list: ListView
    private lateinit var empty: TextView
    private var rooms: List<Room> = emptyList()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(32), dp(16), dp(16))
        }

        root.addView(TextView(this).apply {
            text = "Medidor AR"
            textSize = 30f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Toque em \"Nova medição\", aponte o celular para o piso até a mira ficar verde e marque os cantos do cômodo."
            textSize = 14f
            alpha = 0.7f
            setPadding(0, dp(4), 0, dp(12))
        })

        empty = TextView(this).apply {
            text = "Nenhum cômodo medido ainda."
            textSize = 16f
            gravity = Gravity.CENTER
            alpha = 0.6f
            setPadding(0, dp(40), 0, dp(40))
        }
        root.addView(empty)

        list = ListView(this)
        list.setOnItemClickListener { _, _, pos, _ ->
            startActivity(Intent(this, RoomActivity::class.java).putExtra("id", rooms[pos].id))
        }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))

        val buttons = LinearLayout(this)
        val newBtn = Button(this).apply {
            text = "＋ Nova medição"
            isAllCaps = false
            textSize = 17f
            setBackgroundColor(Color.rgb(21, 101, 192))
            setTextColor(Color.WHITE)
            setOnClickListener { startActivity(Intent(this@MainActivity, MeasureActivity::class.java)) }
        }
        val allBtn = Button(this).apply {
            text = "Exportar todos (DXF)"
            isAllCaps = false
            setOnClickListener {
                if (rooms.isEmpty()) Toast.makeText(this@MainActivity, "Nenhum cômodo para exportar.", Toast.LENGTH_SHORT).show()
                else shareFile(this@MainActivity, "comodos.dxf", Dxf.build(rooms), "application/dxf")
            }
        }
        buttons.addView(newBtn, LinearLayout.LayoutParams(0, dp(60), 1.3f).apply { setMargins(0, 0, dp(6), 0) })
        buttons.addView(allBtn, LinearLayout.LayoutParams(0, dp(60), 1f))
        root.addView(buttons)

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        rooms = RoomStore.load(this).sortedByDescending { it.id }
        val items = rooms.map { "${it.name}\n${it.summary()}" }
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, items)
        empty.visibility = if (rooms.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
    }
}
