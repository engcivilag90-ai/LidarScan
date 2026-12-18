package com.agmedidor.app

import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar
import java.util.Locale
import kotlin.math.floor
import kotlin.random.Random

/** Conjunto de Long sem "boxing" (endereçamento aberto) — usado na grade de voxels. */
class LongHashSet(initial: Int = 1 shl 16) {
    private var keys = LongArray(initial)
    private var used = BooleanArray(initial)
    var size = 0
        private set

    private fun slot(k: Long, n: Int): Int {
        val h = k * -0x61c8864680b583ebL
        return (h xor (h ushr 29)).toInt() and (n - 1)
    }

    fun add(k: Long): Boolean {
        if (size * 2 >= keys.size) grow()
        val n = keys.size
        var i = slot(k, n)
        while (used[i]) {
            if (keys[i] == k) return false
            i = (i + 1) and (n - 1)
        }
        used[i] = true
        keys[i] = k
        size++
        return true
    }

    private fun grow() {
        val oldK = keys
        val oldU = used
        keys = LongArray(oldK.size * 2)
        used = BooleanArray(oldK.size * 2)
        size = 0
        for (i in oldK.indices) if (oldU[i]) add(oldK[i])
    }

    fun clear() {
        keys = LongArray(1 shl 16)
        used = BooleanArray(1 shl 16)
        size = 0
    }
}

/** Nuvem em memória: coordenadas do mundo ARCore (metros, Y para cima). */
class CloudData(val pos: FloatArray, val col: ByteArray, val count: Int)

/**
 * Acumula pontos 3D coloridos a partir da profundidade "raw" do ARCore (Depth API).
 * Grade de voxels: no máximo 1 ponto por cubo de [voxel] metros.
 */
class CloudAccumulator {
    var voxel = 0.02f
    var maxDepth = 3.0f
    var minConfidence = 128          // 0..255
    val maxPoints = 1_500_000

    private var pos = FloatArray(3 * 65536)
    private var col = ByteArray(3 * 65536)
    var count = 0
        private set
    private val set = LongHashSet()

    // Amostra uniforme para a prévia na tela (reservatório)
    val previewCap = 15_000
    val preview = FloatArray(3 * previewCap)
    var previewCount = 0
        private set

    fun reset() {
        count = 0
        previewCount = 0
        set.clear()
        pos = FloatArray(3 * 65536)
        col = ByteArray(3 * 65536)
    }

    fun snapshot(): CloudData = CloudData(pos.copyOf(count * 3), col.copyOf(count * 3), count)

    private fun add(x: Float, y: Float, z: Float, r: Int, g: Int, b: Int) {
        val inv = 1f / voxel
        val mask = 0x1FFFFFL
        val kx = floor(x * inv).toLong() and mask
        val ky = floor(y * inv).toLong() and mask
        val kz = floor(z * inv).toLong() and mask
        if (!set.add((kx shl 42) or (ky shl 21) or kz)) return
        if ((count + 1) * 3 > pos.size) {
            pos = pos.copyOf(pos.size * 2)
            col = col.copyOf(col.size * 2)
        }
        val i = count * 3
        pos[i] = x; pos[i + 1] = y; pos[i + 2] = z
        col[i] = r.toByte(); col[i + 1] = g.toByte(); col[i + 2] = b.toByte()
        // reservatório
        if (previewCount < previewCap) {
            val j = previewCount * 3
            preview[j] = x; preview[j + 1] = y; preview[j + 2] = z
            previewCount++
        } else {
            val r2 = Random.nextInt(count + 1)
            if (r2 < previewCap) {
                val j = r2 * 3
                preview[j] = x; preview[j + 1] = y; preview[j + 2] = z
            }
        }
        count++
    }

    /** Integra um quadro. Retorna quantos pontos novos entraram. */
    fun integrate(frame: Frame): Int {
        if (count >= maxPoints) return 0
        val depth = try { frame.acquireRawDepthImage16Bits() } catch (e: Exception) { return 0 }
        val conf = try { frame.acquireRawDepthConfidenceImage() } catch (e: Exception) { depth.close(); return 0 }
        val cpu = try { frame.acquireCameraImage() } catch (e: Exception) { null }
        val before = count
        try {
            val dw = depth.width
            val dh = depth.height
            val dPlane = depth.planes[0]
            val dBuf = dPlane.buffer.order(ByteOrder.LITTLE_ENDIAN)
            val dRow = dPlane.rowStride
            val dPix = dPlane.pixelStride
            val cPlane = conf.planes[0]
            val cBuf = cPlane.buffer
            val cRow = cPlane.rowStride
            val cPix = cPlane.pixelStride

            // Intrínsecos da textura da câmera, reduzidos para a resolução da imagem de profundidade
            val intr = frame.camera.textureIntrinsics
            val fl = intr.focalLength
            val pp = intr.principalPoint
            val dims = intr.imageDimensions
            val fx = fl[0] * dw / dims[0]
            val fy = fl[1] * dh / dims[1]
            val cx = pp[0] * dw / dims[0]
            val cy = pp[1] * dh / dims[1]

            // Pose física da câmera (orientação do sensor, igual à da imagem de profundidade)
            val m = FloatArray(16)
            frame.camera.pose.toMatrix(m, 0)

            // Textura normalizada -> pixels da imagem da CPU (para a cor)
            var ax = 0f; var ay = 0f; var bx = 0f; var by = 0f
            var iw = 0; var ih = 0
            if (cpu != null) {
                val out = FloatArray(4)
                frame.transformCoordinates2d(
                    Coordinates2d.TEXTURE_NORMALIZED, floatArrayOf(0f, 0f, 1f, 1f),
                    Coordinates2d.IMAGE_PIXELS, out
                )
                ax = out[0]; ay = out[1]; bx = out[2] - out[0]; by = out[3] - out[1]
                iw = cpu.width; ih = cpu.height
            }
            val yP = cpu?.planes?.get(0)
            val uP = cpu?.planes?.get(1)
            val vP = cpu?.planes?.get(2)

            val step = if (dw > 200) 2 else 1
            for (v in 0 until dh step step) {
                for (u in 0 until dw step step) {
                    val c = cBuf.get(v * cRow + u * cPix).toInt() and 0xFF
                    if (c < minConfidence) continue
                    val mm = dBuf.getShort(v * dRow + u * dPix).toInt() and 0xFFFF
                    if (mm == 0) continue
                    val d = mm / 1000f
                    if (d < 0.2f || d > maxDepth) continue

                    val xc = d * (u + 0.5f - cx) / fx
                    val yc = d * (cy - (v + 0.5f)) / fy
                    val zc = -d
                    val wx = m[0] * xc + m[4] * yc + m[8] * zc + m[12]
                    val wy = m[1] * xc + m[5] * yc + m[9] * zc + m[13]
                    val wz = m[2] * xc + m[6] * yc + m[10] * zc + m[14]

                    var r = 200; var g = 200; var b = 200
                    if (yP != null && uP != null && vP != null) {
                        val px = (ax + bx * (u + 0.5f) / dw).toInt().coerceIn(0, iw - 1)
                        val py = (ay + by * (v + 0.5f) / dh).toInt().coerceIn(0, ih - 1)
                        val yy = (yP.buffer.get(py * yP.rowStride + px * yP.pixelStride).toInt() and 0xFF).toFloat()
                        val uu = (uP.buffer.get((py / 2) * uP.rowStride + (px / 2) * uP.pixelStride).toInt() and 0xFF) - 128f
                        val vv = (vP.buffer.get((py / 2) * vP.rowStride + (px / 2) * vP.pixelStride).toInt() and 0xFF) - 128f
                        r = (yy + 1.402f * vv).toInt().coerceIn(0, 255)
                        g = (yy - 0.344136f * uu - 0.714136f * vv).toInt().coerceIn(0, 255)
                        b = (yy + 1.772f * uu).toInt().coerceIn(0, 255)
                    }
                    add(wx, wy, wz, r, g, b)
                    if (count >= maxPoints) return count - before
                }
            }
        } catch (e: Exception) {
            // quadro inválido: ignora
        } finally {
            depth.close()
            conf.close()
            cpu?.close()
        }
        return count - before
    }
}

/** Arquivo interno da nuvem de um cômodo (PLY binário, coordenadas ARCore). */
object CloudFiles {
    private const val BYTES = 15

    fun file(dir: File, roomId: Long) = File(File(dir, "nuvens").apply { mkdirs() }, "$roomId.ply")

    fun write(cloud: CloudData, f: File) {
        BufferedOutputStream(FileOutputStream(f), 1 shl 16).use { out ->
            val header = "ply\nformat binary_little_endian 1.0\ncomment Medidor AR - ARCore, Y para cima, metros\n" +
                "element vertex ${cloud.count}\nproperty float x\nproperty float y\nproperty float z\n" +
                "property uchar red\nproperty uchar green\nproperty uchar blue\nend_header\n"
            out.write(header.toByteArray(Charsets.US_ASCII))
            val bb = ByteBuffer.allocate(BYTES * 4096).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until cloud.count) {
                if (bb.remaining() < BYTES) { out.write(bb.array(), 0, bb.position()); bb.clear() }
                bb.putFloat(cloud.pos[i * 3]); bb.putFloat(cloud.pos[i * 3 + 1]); bb.putFloat(cloud.pos[i * 3 + 2])
                bb.put(cloud.col[i * 3]); bb.put(cloud.col[i * 3 + 1]); bb.put(cloud.col[i * 3 + 2])
            }
            out.write(bb.array(), 0, bb.position())
        }
    }

    fun read(f: File): CloudData? {
        if (!f.exists()) return null
        val all = f.readBytes()
        val marker = "end_header\n".toByteArray(Charsets.US_ASCII)
        var start = -1
        for (i in 0..minOf(all.size - marker.size, 2048)) {
            var ok = true
            for (j in marker.indices) if (all[i + j] != marker[j]) { ok = false; break }
            if (ok) { start = i + marker.size; break }
        }
        if (start < 0) return null
        val header = String(all, 0, start, Charsets.US_ASCII)
        val n = Regex("element vertex (\\d+)").find(header)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        if (all.size - start < n * BYTES) return null
        val bb = ByteBuffer.wrap(all, start, n * BYTES).order(ByteOrder.LITTLE_ENDIAN)
        val pos = FloatArray(n * 3)
        val col = ByteArray(n * 3)
        for (i in 0 until n) {
            pos[i * 3] = bb.float; pos[i * 3 + 1] = bb.float; pos[i * 3 + 2] = bb.float
            col[i * 3] = bb.get(); col[i * 3 + 1] = bb.get(); col[i * 3 + 2] = bb.get()
        }
        return CloudData(pos, col, n)
    }
}

/**
 * Exportação para o PC, em metros com Z para cima, no MESMO sistema da planta DXF do cômodo:
 *   X = x - origem.x,  Y = -z - origem.y,  Z = y - piso
 */
object CloudExport {
    enum class Format(val ext: String, val mime: String) {
        LAS("las", "application/octet-stream"),
        PLY("ply", "application/octet-stream"),
        XYZ("xyz", "text/plain")
    }

    fun write(cloud: CloudData, room: Room, format: Format, f: File) {
        val n = cloud.count
        val o = if (room.corners.isNotEmpty() || n == 0) room.planOrigin() else {
            // Sem contorno: origem no canto inferior esquerdo da própria nuvem
            var mx = Double.MAX_VALUE; var my = Double.MAX_VALUE
            for (i in 0 until n) {
                val x = cloud.pos[i * 3].toDouble(); val y = -cloud.pos[i * 3 + 2].toDouble()
                if (x < mx) mx = x; if (y < my) my = y
            }
            P2(mx, my)
        }
        val fy = room.floorY ?: run {
            var mz = Double.MAX_VALUE
            for (i in 0 until n) mz = minOf(mz, cloud.pos[i * 3 + 1].toDouble())
            if (n == 0) 0.0 else mz
        }
        fun X(i: Int) = cloud.pos[i * 3].toDouble() - o.x
        fun Y(i: Int) = -cloud.pos[i * 3 + 2].toDouble() - o.y
        fun Z(i: Int) = cloud.pos[i * 3 + 1].toDouble() - fy
        fun c(i: Int, k: Int) = cloud.col[i * 3 + k].toInt() and 0xFF

        when (format) {
            Format.XYZ -> OutputStreamWriter(BufferedOutputStream(FileOutputStream(f), 1 shl 16), Charsets.US_ASCII).use { w ->
                for (i in 0 until n) {
                    w.write(String.format(Locale.US, "%.4f %.4f %.4f %d %d %d\n", X(i), Y(i), Z(i), c(i, 0), c(i, 1), c(i, 2)))
                }
            }
            Format.PLY -> {
                val zUp = FloatArray(n * 3)
                for (i in 0 until n) {
                    zUp[i * 3] = X(i).toFloat(); zUp[i * 3 + 1] = Y(i).toFloat(); zUp[i * 3 + 2] = Z(i).toFloat()
                }
                CloudFiles.write(CloudData(zUp, cloud.col, n), f)
            }
            Format.LAS -> writeLas(n, ::X, ::Y, ::Z, ::c, f)
        }
    }

    /** LAS 1.2, formato de ponto 2 (XYZ + RGB), escala 0,1 mm. */
    private fun writeLas(
        n: Int, X: (Int) -> Double, Y: (Int) -> Double, Z: (Int) -> Double,
        c: (Int, Int) -> Int, f: File
    ) {
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var minZ = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE; var maxZ = -Double.MAX_VALUE
        for (i in 0 until n) {
            val x = X(i); val y = Y(i); val z = Z(i)
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        if (n == 0) { minX = 0.0; minY = 0.0; minZ = 0.0; maxX = 0.0; maxY = 0.0; maxZ = 0.0 }
        val scale = 0.0001
        val offX = floor(minX); val offY = floor(minY); val offZ = floor(minZ)

        val h = ByteBuffer.allocate(227).order(ByteOrder.LITTLE_ENDIAN)
        fun ascii(s: String, len: Int) { val b = s.toByteArray(Charsets.US_ASCII); for (k in 0 until len) h.put(if (k < b.size) b[k] else 0.toByte()) }
        ascii("LASF", 4)
        h.putShort(0.toShort()); h.putShort(0.toShort())              // file source id, global encoding
        repeat(16) { h.put(0.toByte()) }                    // GUID
        h.put(1.toByte()); h.put(2.toByte())                         // versão 1.2
        ascii("Android ARCore Depth", 32)
        ascii("Medidor AR", 32)
        val cal = Calendar.getInstance()
        h.putShort(cal.get(Calendar.DAY_OF_YEAR).toShort())
        h.putShort(cal.get(Calendar.YEAR).toShort())
        h.putShort(227.toShort())                            // tamanho do cabeçalho
        h.putInt(227)                              // offset dos pontos
        h.putInt(0)                                // VLRs
        h.put(2.toByte())                                   // formato de ponto 2
        h.putShort(26.toShort())                             // bytes por ponto
        h.putInt(n)
        h.putInt(n); repeat(4) { h.putInt(0) }     // pontos por retorno
        h.putDouble(scale); h.putDouble(scale); h.putDouble(scale)
        h.putDouble(offX); h.putDouble(offY); h.putDouble(offZ)
        h.putDouble(maxX); h.putDouble(minX)
        h.putDouble(maxY); h.putDouble(minY)
        h.putDouble(maxZ); h.putDouble(minZ)

        BufferedOutputStream(FileOutputStream(f), 1 shl 16).use { out ->
            out.write(h.array(), 0, 227)
            val bb = ByteBuffer.allocate(26 * 4096).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until n) {
                if (bb.remaining() < 26) { out.write(bb.array(), 0, bb.position()); bb.clear() }
                bb.putInt(Math.round((X(i) - offX) / scale).toInt())
                bb.putInt(Math.round((Y(i) - offY) / scale).toInt())
                bb.putInt(Math.round((Z(i) - offZ) / scale).toInt())
                bb.putShort(0.toShort())                     // intensidade
                bb.put(9.toByte())                 // retorno 1 de 1
                bb.put(1.toByte())                 // não classificado
                bb.put(0.toByte())                 // ângulo
                bb.put(0.toByte())                 // user data
                bb.putShort(0.toShort())           // point source id
                bb.putShort((c(i, 0) * 257).toShort())
                bb.putShort((c(i, 1) * 257).toShort())
                bb.putShort((c(i, 2) * 257).toShort())
            }
            out.write(bb.array(), 0, bb.position())
        }
    }
}
