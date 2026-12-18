package com.agmedidor.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

private val BR = Locale("pt", "BR")

/** Formata metros com 2 casas e vírgula: 3,45 */
fun fmt(v: Double): String = String.format(BR, "%.2f", v)

/** Ponto da planta em metros. x = leste, y = norte (vista de cima). */
data class P2(val x: Double, val y: Double)

/**
 * Abertura (porta ou janela) numa parede.
 * offset = distância do início da parede até a abertura; sill = peitoril (altura do piso até a base).
 */
data class Opening(val wall: Int, val offset: Double, val width: Double, val height: Double, val sill: Double) {
    val isDoor: Boolean get() = sill < 0.15

    fun label(): String =
        if (isDoor) "P ${fmt(width)}x${fmt(height)}"
        else "J ${fmt(width)}x${fmt(height)} peit. ${fmt(sill)}"

    fun toJson(): JSONObject = JSONObject()
        .put("wall", wall).put("offset", offset).put("width", width)
        .put("height", height).put("sill", sill)

    companion object {
        fun fromJson(o: JSONObject) = Opening(
            o.getInt("wall"), o.getDouble("offset"), o.getDouble("width"),
            o.getDouble("height"), o.getDouble("sill")
        )
    }
}

data class Room(
    val id: Long,
    val name: String,
    val corners: List<P2>,
    val closed: Boolean,
    val ceilingHeight: Double?,
    val openings: List<Opening>,
    /** Altura do piso no sistema do ARCore (para alinhar a nuvem: Z = 0 no piso). */
    val floorY: Double? = null,
    /** Quantidade de pontos da nuvem gravada (0 = sem nuvem). */
    val cloudPoints: Int = 0,
) {
    /** Origem da planta no DXF de um cômodo só (canto inferior esquerdo do contorno). */
    fun planOrigin(): P2 =
        if (corners.isEmpty()) P2(0.0, 0.0) else P2(corners.minOf { it.x }, corners.minOf { it.y })

    val wallCount: Int get() = if (closed) corners.size else (corners.size - 1).coerceAtLeast(0)

    fun wall(i: Int): Pair<P2, P2> = corners[i] to corners[(i + 1) % corners.size]

    fun wallLength(i: Int): Double {
        val (a, b) = wall(i)
        return hypot(b.x - a.x, b.y - a.y)
    }

    val perimeter: Double get() = (0 until wallCount).sumOf { wallLength(it) }

    /** Área pela fórmula de Gauss (só para contorno fechado). */
    val area: Double
        get() {
            if (!closed || corners.size < 3) return 0.0
            var s = 0.0
            for (i in corners.indices) {
                val a = corners[i]
                val b = corners[(i + 1) % corners.size]
                s += a.x * b.y - b.x * a.y
            }
            return abs(s) / 2
        }

    fun summary(): String {
        val parts = ArrayList<String>()
        if (closed) parts.add("Área ${fmt(area)} m²")
        if (wallCount > 0) parts.add("Perímetro ${fmt(perimeter)} m")
        if (ceilingHeight != null) parts.add("Pé-direito ${fmt(ceilingHeight)} m")
        if (cloudPoints > 0) parts.add("Nuvem ${String.format(BR, "%,d", cloudPoints)} pts")
        return parts.joinToString(" · ")
    }

    fun toJson(): JSONObject {
        val c = JSONArray()
        corners.forEach { c.put(JSONArray().put(it.x).put(it.y)) }
        val o = JSONArray()
        openings.forEach { o.put(it.toJson()) }
        val j = JSONObject()
            .put("id", id).put("name", name).put("closed", closed)
            .put("corners", c).put("openings", o)
        if (ceilingHeight != null) j.put("ceiling", ceilingHeight)
        if (floorY != null) j.put("floorY", floorY)
        if (cloudPoints > 0) j.put("cloud", cloudPoints)
        return j
    }

    companion object {
        fun fromJson(j: JSONObject): Room {
            val c = j.getJSONArray("corners")
            val corners = List(c.length()) {
                val p = c.getJSONArray(it)
                P2(p.getDouble(0), p.getDouble(1))
            }
            val o = j.optJSONArray("openings") ?: JSONArray()
            val openings = List(o.length()) { Opening.fromJson(o.getJSONObject(it)) }
            return Room(
                j.getLong("id"), j.getString("name"), corners, j.getBoolean("closed"),
                if (j.has("ceiling")) j.getDouble("ceiling") else null, openings,
                if (j.has("floorY")) j.getDouble("floorY") else null,
                j.optInt("cloud", 0)
            )
        }
    }
}

/** Cômodos salvos em JSON na memória interna do app. */
object RoomStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "comodos.json")

    fun load(ctx: Context): MutableList<Room> {
        val f = file(ctx)
        if (!f.exists()) return mutableListOf()
        return try {
            val a = JSONArray(f.readText())
            MutableList(a.length()) { Room.fromJson(a.getJSONObject(it)) }
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    private fun saveAll(ctx: Context, rooms: List<Room>) {
        val a = JSONArray()
        rooms.forEach { a.put(it.toJson()) }
        file(ctx).writeText(a.toString())
    }

    fun add(ctx: Context, room: Room) {
        val list = load(ctx)
        list.add(room)
        saveAll(ctx, list)
    }

    fun delete(ctx: Context, id: Long) {
        saveAll(ctx, load(ctx).filter { it.id != id })
        CloudFiles.file(ctx.filesDir, id).delete()
    }

    fun get(ctx: Context, id: Long): Room? = load(ctx).firstOrNull { it.id == id }
}
