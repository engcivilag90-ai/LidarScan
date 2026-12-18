package com.agmedidor.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.DepthPoint
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Tela de medição: câmera + ARCore. O usuário mira e toca em "Marcar".
 * - Cantos: contorno do cômodo (projetado em planta, x/z do ARCore).
 * - Abertura: dois cantos opostos de uma porta/janela.
 * - Pé-direito: um ponto no teto (altura em relação ao piso detectado).
 */
class MeasureActivity : Activity(), GLSurfaceView.Renderer {

    private lateinit var surface: GLSurfaceView
    private lateinit var overlay: OverlayView
    private lateinit var status: TextView
    private lateinit var modeButtons: Map<Mode, Button>
    private lateinit var closeButton: Button

    private var session: Session? = null
    private var installRequested = false
    private val background = BackgroundRenderer()
    private var textureSet = false
    private var viewW = 0
    private var viewH = 0
    @Volatile private var displayChanged = false

    // ---- Estado compartilhado entre a thread do OpenGL e a da interface (protegido por lock) ----
    private val lock = Any()
    private val corners = ArrayList<FloatArray>()
    private var closed = false
    private val pending = ArrayList<FloatArray>()
    private val openings = ArrayList<Pair<FloatArray, FloatArray>>()
    private var ceilingY: Float? = null
    private var floorY: Float? = null
    private var hit: FloatArray? = null
    private var hitKind = ""
    private var viewProj = FloatArray(16)
    private var trackingMsg = "Iniciando a câmera..."
    private var depthOn = false
    private var mode = Mode.CANTOS
    /** Pilha para desfazer: "C" canto, "F" fechar, "A" ponto de abertura, "O" abertura completa, "H" pé-direito */
    private val undo = ArrayList<String>()
    private var lastStatusUpdate = 0L

    // ---- Nuvem de pontos (Depth API) ----
    private val cloud = CloudAccumulator()
    @Volatile private var recording = false
    private var lastIntegrate = 0L
    private var preset = 1
    private val presets = listOf(
        Triple("Detalhado (1 cm, até 2 m)", 0.01f, 2.0f) to 180,
        Triple("Normal (2 cm, até 3 m)", 0.02f, 3.0f) to 128,
        Triple("Ambiente grande (3 cm, até 4 m)", 0.03f, 4.0f) to 90,
    )
    private lateinit var markButton: Button
    private lateinit var undoButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
    }

    // ------------------------------------------------------------------ Interface

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun button(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 14f
        setOnClickListener { onClick() }
    }

    private fun buildUi() {
        val root = FrameLayout(this)

        surface = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(this@MeasureActivity)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))

        overlay = OverlayView(this).apply { source = { snapshot() } }
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))

        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setBackgroundColor(Color.argb(160, 0, 0, 0))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        root.addView(status, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = dp(24) })

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(170, 0, 0, 0))
            setPadding(dp(8), dp(6), dp(8), dp(16))
        }

        val modes = LinearLayout(this)
        val mb = linkedMapOf(
            Mode.CANTOS to button("Cantos") { setMode(Mode.CANTOS) },
            Mode.ABERTURA to button("Porta/Janela") { setMode(Mode.ABERTURA) },
            Mode.PE_DIREITO to button("Pé-direito") { setMode(Mode.PE_DIREITO) },
            Mode.NUVEM to button("Nuvem") { setMode(Mode.NUVEM) },
        )
        mb.values.forEach { modes.addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
        modeButtons = mb
        bottom.addView(modes)

        val actions = LinearLayout(this)
        val mark = button("＋ MARCAR") { mark() }.apply {
            textSize = 18f
            setBackgroundColor(Color.rgb(21, 101, 192))
            setTextColor(Color.WHITE)
        }
        markButton = mark
        closeButton = button("Fechar") { closeContour() }
        undoButton = button("Desfazer") { undoLast() }
        actions.addView(undoButton, LinearLayout.LayoutParams(0, dp(56), 1f))
        actions.addView(mark, LinearLayout.LayoutParams(0, dp(56), 1.6f).apply { setMargins(dp(4), 0, dp(4), 0) })
        actions.addView(closeButton, LinearLayout.LayoutParams(0, dp(56), 1f))
        actions.addView(button("Salvar") { askSave() }, LinearLayout.LayoutParams(0, dp(56), 1f))
        bottom.addView(actions)

        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
        setMode(Mode.CANTOS)
    }

    private fun setMode(m: Mode) {
        synchronized(lock) {
            mode = m
            if (m != Mode.ABERTURA && pending.isNotEmpty()) {
                pending.clear()
                undo.remove("A")
            }
        }
        if (m != Mode.NUVEM) recording = false
        modeButtons.forEach { (k, b) -> b.alpha = if (k == m) 1f else 0.5f }
        refreshButtons()
        updateStatus()
    }

    private fun refreshButtons() {
        val m = synchronized(lock) { mode }
        if (m == Mode.NUVEM) {
            markButton.text = if (recording) "■ PAUSAR" else "● GRAVAR"
            markButton.setBackgroundColor(if (recording) Color.rgb(198, 40, 40) else Color.rgb(21, 101, 192))
            closeButton.text = "Ajustes"
            undoButton.text = "Apagar"
        } else {
            markButton.text = "＋ MARCAR"
            markButton.setBackgroundColor(Color.rgb(21, 101, 192))
            closeButton.text = "Fechar"
            undoButton.text = "Desfazer"
        }
    }

    private fun cloudCount(): Int = synchronized(cloud) { cloud.count }

    private fun toggleRecording() {
        if (!depthOn) {
            toast("Este aparelho não oferece a Depth API do ARCore: a nuvem de pontos não está disponível.")
            return
        }
        recording = !recording
        refreshButtons()
        updateStatus()
    }

    private fun clearCloud() {
        if (cloudCount() == 0) return
        recording = false
        AlertDialog.Builder(this)
            .setTitle("Apagar a nuvem gravada?")
            .setMessage("Os cantos, portas e janelas marcados continuam.")
            .setPositiveButton("Apagar") { _, _ ->
                synchronized(cloud) { cloud.reset() }
                refreshButtons(); updateStatus()
            }
            .setNegativeButton("Cancelar") { _, _ -> refreshButtons() }
            .show()
    }

    private fun cloudSettings() {
        if (cloudCount() > 0) {
            toast("Apague a nuvem atual para trocar o ajuste.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Ajuste da nuvem")
            .setSingleChoiceItems(presets.map { it.first.first }.toTypedArray(), preset) { dlg, which ->
                preset = which
                val (p, conf) = presets[which]
                synchronized(cloud) {
                    cloud.voxel = p.second
                    cloud.maxDepth = p.third
                    cloud.minConfidence = conf
                }
                dlg.dismiss()
                updateStatus()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    // ------------------------------------------------------------------ Ações

    private fun mark() {
        if (synchronized(lock) { mode } == Mode.NUVEM) {
            toggleRecording()
            return
        }
        val msg: String? = synchronized(lock) {
            val h = hit ?: return@synchronized "Mire numa superfície (mira verde) antes de marcar."
            when (mode) {
                Mode.CANTOS -> {
                    if (closed) "O contorno já está fechado. Use Desfazer para editar."
                    else { corners.add(h.copyOf()); undo.add("C"); null }
                }
                Mode.ABERTURA -> {
                    pending.add(h.copyOf())
                    if (pending.size == 2) {
                        openings.add(pending[0] to pending[1])
                        pending.clear()
                        undo.remove("A")
                        undo.add("O")
                    } else undo.add("A")
                    null
                }
                Mode.PE_DIREITO -> {
                    val f = floorY
                    if (f == null) "Aponte para o piso primeiro, até ele ser detectado."
                    else if (h[1] - f < 1.5f) "Esse ponto está baixo demais para ser o teto. Mire no teto."
                    else { ceilingY = h[1]; undo.add("H"); null }
                }
                Mode.NUVEM -> null
            }
        }
        if (msg != null) toast(msg)
        updateStatus()
    }

    private fun closeContour() {
        if (synchronized(lock) { mode } == Mode.NUVEM) {
            cloudSettings()
            return
        }
        val msg: String? = synchronized(lock) {
            when {
                closed -> "O contorno já está fechado."
                corners.size < 3 -> "Marque pelo menos 3 cantos para fechar."
                else -> { closed = true; undo.add("F"); null }
            }
        }
        if (msg != null) toast(msg)
        updateStatus()
    }

    private fun undoLast() {
        if (synchronized(lock) { mode } == Mode.NUVEM) {
            clearCloud()
            return
        }
        synchronized(lock) {
            when (undo.removeLastOrNull()) {
                "C" -> corners.removeLastOrNull()
                "F" -> closed = false
                "A" -> pending.clear()
                "O" -> openings.removeLastOrNull()
                "H" -> ceilingY = null
                else -> {}
            }
        }
        updateStatus()
    }

    private fun askSave() {
        val n = synchronized(lock) { corners.size }
        val nc = cloudCount()
        if (n < 2 && nc == 0) {
            toast("Marque pelo menos 2 cantos ou grave uma nuvem antes de salvar.")
            return
        }
        recording = false
        refreshButtons()
        val input = EditText(this).apply {
            setText("Cômodo ${RoomStore.load(this@MeasureActivity).size + 1}")
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle("Nome do cômodo")
            .setView(input)
            .setPositiveButton("Salvar") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "Cômodo" }
                val id = System.currentTimeMillis()
                val data = synchronized(cloud) { if (cloud.count > 0) cloud.snapshot() else null }
                val room = buildRoom(name, id, data?.count ?: 0)
                if (data == null) {
                    RoomStore.add(this, room)
                    toast("Cômodo salvo.")
                    finish()
                } else {
                    val wait = AlertDialog.Builder(this)
                        .setMessage("Salvando a nuvem (${String.format(java.util.Locale("pt", "BR"), "%,d", data.count)} pontos)...")
                        .setCancelable(false).show()
                    Thread {
                        val err = try {
                            CloudFiles.write(data, CloudFiles.file(filesDir, id)); null
                        } catch (e: Exception) { e.message ?: e.javaClass.simpleName }
                        runOnUiThread {
                            wait.dismiss()
                            if (err == null) {
                                RoomStore.add(this, room)
                                toast("Cômodo e nuvem salvos.")
                                finish()
                            } else toast("Erro ao salvar a nuvem: $err")
                        }
                    }.start()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Converte o que foi marcado em 3D (ARCore: Y para cima) para a planta 2D (x, -z). */
    private fun buildRoom(name: String, id: Long, cloudN: Int): Room = synchronized(lock) {
        val plan = corners.map { P2(it[0].toDouble(), -it[2].toDouble()) }
        val isClosed = closed && plan.size >= 3
        val wallCount = if (isClosed) plan.size else plan.size - 1
        val floor = floorY
        val ops = ArrayList<Opening>()
        for ((a, b) in openings) {
            if (wallCount < 1) break
            val pa = P2(a[0].toDouble(), -a[2].toDouble())
            val pb = P2(b[0].toDouble(), -b[2].toDouble())
            val mid = P2((pa.x + pb.x) / 2, (pa.y + pb.y) / 2)
            // Parede mais próxima do meio da abertura
            var best = 0
            var bestD = Double.MAX_VALUE
            for (i in 0 until wallCount) {
                val d = distToSegment(mid, plan[i], plan[(i + 1) % plan.size])
                if (d < bestD) { bestD = d; best = i }
            }
            val s = plan[best]
            val e = plan[(best + 1) % plan.size]
            val len = hypot(e.x - s.x, e.y - s.y)
            if (len < 1e-6) continue
            val ta = along(pa, s, e)
            val tb = along(pb, s, e)
            val start = minOf(ta, tb).coerceIn(0.0, len)
            val end = maxOf(ta, tb).coerceIn(0.0, len)
            val lowY = minOf(a[1], b[1])
            val sill = if (floor != null) (lowY - floor).toDouble().coerceAtLeast(0.0) else 0.0
            ops.add(Opening(best, start, end - start, abs(a[1] - b[1]).toDouble(), sill))
        }
        val c = ceilingY
        val h = if (c != null && floor != null) (c - floor).toDouble() else null
        Room(id, name, plan, isClosed, h, ops, floor?.toDouble(), cloudN)
    }

    private fun along(p: P2, a: P2, b: P2): Double {
        val len = hypot(b.x - a.x, b.y - a.y)
        return ((p.x - a.x) * (b.x - a.x) + (p.y - a.y) * (b.y - a.y)) / len
    }

    private fun distToSegment(p: P2, a: P2, b: P2): Double {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val l2 = dx * dx + dy * dy
        val t = if (l2 == 0.0) 0.0 else (((p.x - a.x) * dx + (p.y - a.y) * dy) / l2).coerceIn(0.0, 1.0)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    // ------------------------------------------------------------------ Status

    private fun updateStatus() {
        val text = synchronized(lock) {
            val sb = StringBuilder()
            sb.append(trackingMsg)
            sb.append(if (floorY != null) "  ·  Piso: OK" else "  ·  Piso: aponte para o chão")
            if (depthOn) sb.append("  ·  Profundidade: ativa")
            sb.append('\n')
            val h = hit
            when (mode) {
                Mode.CANTOS -> {
                    sb.append("CANTOS: ${corners.size} marcado(s)")
                    if (closed) sb.append(" · contorno fechado")
                    if (!closed && h != null && corners.isNotEmpty()) {
                        val l = corners.last()
                        sb.append(" · próxima parede: ${fmt(hypot((h[0] - l[0]).toDouble(), (h[2] - l[2]).toDouble()))} m")
                    }
                    sb.append("\nMire no encontro da parede com o piso (ou em qualquer ponto da aresta do canto).")
                }
                Mode.ABERTURA -> {
                    sb.append("PORTA/JANELA: ${openings.size} marcada(s)")
                    sb.append(if (pending.isEmpty()) "\nMarque um canto da abertura (ex.: inferior esquerdo)."
                    else "\nAgora marque o canto oposto (ex.: superior direito).")
                }
                Mode.PE_DIREITO -> {
                    val c = ceilingY
                    val f = floorY
                    if (c != null && f != null) sb.append("PÉ-DIREITO: ${fmt((c - f).toDouble())} m")
                    else sb.append("PÉ-DIREITO: mire no teto e marque.")
                    if (h != null && f != null) sb.append(" · altura na mira: ${fmt((h[1] - f).toDouble())} m")
                }
                Mode.NUVEM -> {
                    val n = cloudCount()
                    sb.append("NUVEM: ${String.format(java.util.Locale("pt", "BR"), "%,d", n)} pontos")
                    sb.append(if (recording) " · GRAVANDO" else " · pausado")
                    sb.append("\nAjuste: ${presets[preset].first.first}")
                    sb.append(if (!depthOn) "\nEste aparelho não oferece profundidade (Depth API)."
                    else "\nAnde devagar, varrendo paredes, piso e teto a 1–2 m de distância.")
                }
            }
            sb.toString()
        }
        status.text = text
        closeButton.isEnabled = synchronized(lock) { mode == Mode.NUVEM || !closed }
    }

    private fun snapshot(): Snapshot? {
        val (pc, pn) = synchronized(cloud) {
            if (cloud.previewCount == 0) null to 0
            else cloud.preview.copyOf(cloud.previewCount * 3) to cloud.previewCount
        }
        return synchronized(lock) {
            Snapshot(
                viewProj.copyOf(), corners.map { it.copyOf() }, closed, hit?.copyOf(),
                pending.map { it.copyOf() }, openings.map { it.first.copyOf() to it.second.copyOf() },
                floorY, mode, pc, pn
            )
        }
    }

    // ------------------------------------------------------------------ Ciclo de vida / ARCore

    override fun onResume() {
        super.onResume()
        if (session == null) {
            try {
                when (ArCoreApk.getInstance().requestInstall(this, !installRequested)) {
                    ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                        installRequested = true
                        return
                    }
                    else -> {}
                }
                if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
                    return
                }
                val s = Session(this)
                val config = Config(s)
                config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                config.focusMode = Config.FocusMode.AUTO
                config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                if (s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
                    config.depthMode = Config.DepthMode.AUTOMATIC
                    depthOn = true
                }
                s.configure(config)
                session = s
                textureSet = false
            } catch (e: Exception) {
                AlertDialog.Builder(this)
                    .setTitle("Não foi possível iniciar a realidade aumentada")
                    .setMessage("${e.javaClass.simpleName}: ${e.message}\n\nVerifique se o app \"Google Play Services para RA\" está instalado e atualizado na Play Store.")
                    .setPositiveButton("OK") { _, _ -> finish() }
                    .setCancelable(false)
                    .show()
                return
            }
        }
        try {
            session?.resume()
        } catch (e: CameraNotAvailableException) {
            toast("Câmera indisponível. Feche outros apps que usam a câmera.")
            session = null
            return
        }
        surface.onResume()
        displayChanged = true
    }

    override fun onPause() {
        super.onPause()
        surface.onPause()
        session?.pause()
    }

    override fun onDestroy() {
        session?.close()
        session = null
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isEmpty() || grantResults[0] != PackageManager.PERMISSION_GRANTED) {
            toast("Sem permissão da câmera não é possível medir.")
            finish()
        }
    }

    // ------------------------------------------------------------------ OpenGL (thread própria)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        background.createOnGlThread()
        textureSet = false
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        viewW = width
        viewH = height
        displayChanged = true
    }

    @Suppress("DEPRECATION")
    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val s = session ?: return
        if (viewW == 0 || viewH == 0) return
        if (!textureSet) {
            s.setCameraTextureName(background.textureId)
            textureSet = true
        }
        if (displayChanged) {
            s.setDisplayGeometry(windowManager.defaultDisplay.rotation, viewW, viewH)
            displayChanged = false
        }
        val frame = try { s.update() } catch (e: Exception) { return }
        background.draw(frame)

        val cam = frame.camera
        val proj = FloatArray(16)
        val view = FloatArray(16)
        cam.getProjectionMatrix(proj, 0, 0.05f, 100f)
        cam.getViewMatrix(view, 0)
        val vp = FloatArray(16)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)

        var newHit: FloatArray? = null
        var kind = ""
        var floorCandidate: Float? = null
        val msg: String
        if (cam.trackingState == TrackingState.TRACKING) {
            msg = "Rastreamento OK"
            // Piso = plano horizontal (virado para cima) mais baixo encontrado
            for (p in s.getAllTrackables(Plane::class.java)) {
                if (p.trackingState == TrackingState.TRACKING && p.subsumedBy == null &&
                    p.type == Plane.Type.HORIZONTAL_UPWARD_FACING
                ) {
                    val y = p.centerPose.ty()
                    if (floorCandidate == null || y < floorCandidate) floorCandidate = y
                }
            }
            val hits = frame.hitTest(viewW / 2f, viewH / 2f)
            val best = hits.firstOrNull { h ->
                when (val t = h.trackable) {
                    is Plane -> t.isPoseInPolygon(h.hitPose)
                    is DepthPoint -> true
                    is Point -> t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL
                    else -> false
                }
            }
            if (best != null) {
                val p = best.hitPose
                newHit = floatArrayOf(p.tx(), p.ty(), p.tz())
                kind = when (best.trackable) { is Plane -> "plano"; is DepthPoint -> "profundidade"; else -> "ponto" }
            }
        } else {
            msg = when (cam.trackingFailureReason) {
                TrackingFailureReason.INSUFFICIENT_LIGHT -> "Pouca luz no ambiente"
                TrackingFailureReason.EXCESSIVE_MOTION -> "Movimento rápido demais – vá mais devagar"
                TrackingFailureReason.INSUFFICIENT_FEATURES -> "Pouca textura – aponte para áreas com detalhes"
                TrackingFailureReason.CAMERA_UNAVAILABLE -> "Câmera indisponível"
                else -> "Mova o celular devagar para começar"
            }
        }

        // Nuvem: integra a profundidade no máximo ~8 vezes por segundo
        if (recording && cam.trackingState == TrackingState.TRACKING) {
            val now = System.currentTimeMillis()
            if (now - lastIntegrate > 120) {
                lastIntegrate = now
                synchronized(cloud) { cloud.integrate(frame) }
                if (cloud.count >= cloud.maxPoints) {
                    recording = false
                    runOnUiThread { toast("Limite de pontos atingido. Salve o cômodo."); refreshButtons() }
                }
            }
        }

        synchronized(lock) {
            viewProj = vp
            hit = newHit
            hitKind = kind
            trackingMsg = msg
            val fc = floorCandidate
            if (fc != null && (floorY == null || fc < floorY!!)) floorY = fc
        }

        overlay.postInvalidate()
        val now = System.currentTimeMillis()
        if (now - lastStatusUpdate > 250) {
            lastStatusUpdate = now
            runOnUiThread { updateStatus() }
        }
    }
}
