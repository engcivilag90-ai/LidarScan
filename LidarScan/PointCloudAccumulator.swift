import ARKit
import simd

/// Converte os mapas de profundidade do LiDAR em pontos 3D coloridos (coordenadas do mundo ARKit)
/// e elimina duplicatas com uma grade de voxels: no máximo 1 ponto por cubo de `voxelSize`.
/// Não é thread-safe: use sempre na mesma fila.
final class PointCloudAccumulator {
    struct Settings: Equatable {
        /// Espaçamento mínimo entre pontos (m).
        var voxelSize: Float = 0.015
        var minDepth: Float = 0.25
        /// Distância máxima ao sensor (m). O LiDAR do iPhone perde precisão acima de ~4–5 m.
        var maxDepth: Float = 4.0
        /// 0 = baixa, 1 = média, 2 = alta (ARConfidenceLevel).
        var minConfidence: Int = 2
        /// Amostragem do mapa de profundidade (1 = todos os pixels, 2 = um a cada dois).
        var pixelStride: Int = 2
    }

    var settings = Settings()
    private(set) var positions: [SIMD3<Float>] = []
    private(set) var colors: [SIMD3<UInt8>] = []
    private var occupied = Set<Int64>()

    var count: Int { positions.count }

    func reset() {
        positions.removeAll()
        colors.removeAll()
        occupied.removeAll()
    }

    @inline(__always)
    private func voxelKey(_ p: SIMD3<Float>, _ inv: Float) -> Int64 {
        let mask: Int64 = 0x1F_FFFF // 21 bits por eixo
        let x = Int64(floor(p.x * inv)) & mask
        let y = Int64(floor(p.y * inv)) & mask
        let z = Int64(floor(p.z * inv)) & mask
        return (x << 42) | (y << 21) | z
    }

    /// Integra um quadro. Retorna quantos pontos novos foram adicionados.
    @discardableResult
    func integrate(frame: ARFrame) -> Int {
        guard let depthData = frame.smoothedSceneDepth ?? frame.sceneDepth,
              let confMap = depthData.confidenceMap else { return 0 }
        let depthMap = depthData.depthMap
        let image = frame.capturedImage
        guard CVPixelBufferGetPlaneCount(image) >= 2 else { return 0 }

        CVPixelBufferLockBaseAddress(depthMap, .readOnly)
        CVPixelBufferLockBaseAddress(confMap, .readOnly)
        CVPixelBufferLockBaseAddress(image, .readOnly)
        defer {
            CVPixelBufferUnlockBaseAddress(depthMap, .readOnly)
            CVPixelBufferUnlockBaseAddress(confMap, .readOnly)
            CVPixelBufferUnlockBaseAddress(image, .readOnly)
        }

        guard let depthBase = CVPixelBufferGetBaseAddress(depthMap),
              let confBase = CVPixelBufferGetBaseAddress(confMap),
              let yBase = CVPixelBufferGetBaseAddressOfPlane(image, 0),
              let cbcrBase = CVPixelBufferGetBaseAddressOfPlane(image, 1) else { return 0 }

        let dw = CVPixelBufferGetWidth(depthMap), dh = CVPixelBufferGetHeight(depthMap)
        let depthRow = CVPixelBufferGetBytesPerRow(depthMap)
        let confRow = CVPixelBufferGetBytesPerRow(confMap)
        let iw = CVPixelBufferGetWidthOfPlane(image, 0), ih = CVPixelBufferGetHeightOfPlane(image, 0)
        let yRow = CVPixelBufferGetBytesPerRowOfPlane(image, 0)
        let cRow = CVPixelBufferGetBytesPerRowOfPlane(image, 1)
        let yPtr = yBase.assumingMemoryBound(to: UInt8.self)
        let cPtr = cbcrBase.assumingMemoryBound(to: UInt8.self)

        // Intrínsecos referem-se à resolução da imagem capturada (orientação do sensor, paisagem).
        let K = frame.camera.intrinsics
        let fx = K[0][0], fy = K[1][1], cx = K[2][0], cy = K[2][1]
        let res = frame.camera.imageResolution
        let sx = Float(res.width) / Float(dw), sy = Float(res.height) / Float(dh)
        let toWorld = frame.camera.transform

        let s = settings
        let inv = 1 / s.voxelSize
        let step = max(1, s.pixelStride)
        let before = positions.count

        for v in stride(from: 0, to: dh, by: step) {
            let dRowPtr = depthBase.advanced(by: v * depthRow).assumingMemoryBound(to: Float32.self)
            let cfRowPtr = confBase.advanced(by: v * confRow).assumingMemoryBound(to: UInt8.self)
            let iv = (Float(v) + 0.5) * sy - 0.5
            for u in stride(from: 0, to: dw, by: step) {
                if Int(cfRowPtr[u]) < s.minConfidence { continue }
                let d = dRowPtr[u]
                if !(d >= s.minDepth && d <= s.maxDepth) { continue }

                let iu = (Float(u) + 0.5) * sx - 0.5
                // Câmera ARKit: x à direita, y para cima, olhando para -z. Imagem: v para baixo.
                let local = SIMD4<Float>((iu - cx) * d / fx, -(iv - cy) * d / fy, -d, 1)
                let w = toWorld * local
                let p = SIMD3<Float>(w.x, w.y, w.z)

                if !occupied.insert(voxelKey(p, inv)).inserted { continue }

                // Cor: YCbCr 4:2:0 full range -> RGB
                let px = min(max(Int(iu), 0), iw - 1), py = min(max(Int(iv), 0), ih - 1)
                let Y = Float(yPtr[py * yRow + px])
                let ci = (py / 2) * cRow + (px / 2) * 2
                let cb = Float(cPtr[ci]) - 128, cr = Float(cPtr[ci + 1]) - 128
                let r = Y + 1.402 * cr
                let g = Y - 0.344136 * cb - 0.714136 * cr
                let b = Y + 1.772 * cb

                positions.append(p)
                colors.append(SIMD3(UInt8(clamping: Int(r)), UInt8(clamping: Int(g)), UInt8(clamping: Int(b))))
            }
        }
        return positions.count - before
    }
}
