import ARKit
import SceneKit
import UIKit

/// Controla a sessão ARKit, integra os quadros do LiDAR em segundo plano e mostra a prévia da nuvem.
final class ScanController: NSObject, ObservableObject, ARSessionDelegate {
    @Published var isCapturing = false
    @Published private(set) var pointCount = 0
    @Published private(set) var trackingMessage = "Inicializando..."
    @Published private(set) var trackingOK = false
    @Published private(set) var isSaving = false
    @Published private(set) var limitReached = false
    @Published var settings = PointCloudAccumulator.Settings() {
        didSet {
            let s = settings
            queue.async { self.accumulator.settings = s }
        }
    }

    static let maxPoints = 8_000_000
    static var isSupported: Bool { ARWorldTrackingConfiguration.supportsFrameSemantics(.sceneDepth) }

    let sceneView = ARSCNView(frame: .zero)
    private let previewRoot = SCNNode()
    private let queue = DispatchQueue(label: "lidarscan.processing", qos: .userInitiated)
    private let accumulator = PointCloudAccumulator()

    // Somente na thread principal
    private var busy = false
    private var lastProcessed: TimeInterval = 0
    // Somente na fila de processamento
    private var previewStart = 0
    private var lastPreviewFlush: TimeInterval = 0

    override init() {
        super.init()
        sceneView.session.delegate = self
        sceneView.automaticallyUpdatesLighting = false
        sceneView.scene.rootNode.addChildNode(previewRoot)
    }

    func startSession() {
        guard Self.isSupported else {
            trackingMessage = "Este aparelho não tem LiDAR"
            return
        }
        let config = ARWorldTrackingConfiguration()
        config.worldAlignment = .gravity
        var semantics: ARConfiguration.FrameSemantics = [.sceneDepth]
        if ARWorldTrackingConfiguration.supportsFrameSemantics(.smoothedSceneDepth) {
            semantics.insert(.smoothedSceneDepth)
        }
        config.frameSemantics = semantics
        sceneView.session.run(config, options: [.resetTracking, .removeExistingAnchors])
        UIApplication.shared.isIdleTimerDisabled = true
    }

    func stopSession() {
        isCapturing = false
        sceneView.session.pause()
        UIApplication.shared.isIdleTimerDisabled = false
    }

    /// Salva a nuvem acumulada como PLY.
    func save(to url: URL, completion: @escaping (Result<Int, Error>) -> Void) {
        isCapturing = false
        isSaving = true
        queue.async {
            let cloud = PointCloud(positions: self.accumulator.positions, colors: self.accumulator.colors)
            let result = Result<Int, Error> {
                try PLYFile.write(cloud, to: url)
                return cloud.count
            }
            DispatchQueue.main.async {
                self.isSaving = false
                completion(result)
            }
        }
    }

    // MARK: ARSessionDelegate

    func session(_ session: ARSession, didUpdate frame: ARFrame) {
        updateTracking(frame.camera.trackingState)
        guard isCapturing, !busy else { return }
        guard case .normal = frame.camera.trackingState else { return }
        let now = frame.timestamp
        guard now - lastProcessed >= 0.15 else { return }
        lastProcessed = now
        busy = true

        queue.async { [weak self] in
            guard let self else { return }
            self.accumulator.integrate(frame: frame)
            let total = self.accumulator.count

            var node: SCNNode?
            let pending = total - self.previewStart
            if pending >= 8_000 || (pending > 0 && now - self.lastPreviewFlush > 0.75) {
                node = PointCloudNodeBuilder.makeNode(
                    positions: Array(self.accumulator.positions[self.previewStart..<total]),
                    colors: Array(self.accumulator.colors[self.previewStart..<total]),
                    pointSize: CGFloat(self.accumulator.settings.voxelSize))
                self.previewStart = total
                self.lastPreviewFlush = now
            }

            DispatchQueue.main.async {
                if let node { self.previewRoot.addChildNode(node) }
                self.pointCount = total
                self.busy = false
                if total >= Self.maxPoints {
                    self.isCapturing = false
                    self.limitReached = true
                }
            }
        }
    }

    func session(_ session: ARSession, didFailWithError error: Error) {
        isCapturing = false
        trackingOK = false
        trackingMessage = "Erro no AR: \(error.localizedDescription)"
    }

    func sessionWasInterrupted(_ session: ARSession) {
        isCapturing = false
        trackingMessage = "Sessão interrompida"
    }

    private func updateTracking(_ state: ARCamera.TrackingState) {
        let ok: Bool
        let message: String
        switch state {
        case .normal:
            ok = true; message = "Rastreamento OK"
        case .notAvailable:
            ok = false; message = "Rastreamento indisponível"
        case .limited(let reason):
            ok = false
            switch reason {
            case .initializing: message = "Inicializando – mova o iPhone devagar"
            case .excessiveMotion: message = "Movimento rápido demais – vá mais devagar"
            case .insufficientFeatures: message = "Pouca textura ou pouca luz na cena"
            case .relocalizing: message = "Relocalizando..."
            @unknown default: message = "Rastreamento limitado"
            }
        }
        if ok != trackingOK { trackingOK = ok }
        if message != trackingMessage { trackingMessage = message }
    }
}
