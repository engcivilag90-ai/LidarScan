import SceneKit
import UIKit
import simd

enum PointCloudNodeBuilder {
    /// Cria um nó SceneKit que desenha os pontos com suas cores.
    static func makeNode(positions: [SIMD3<Float>], colors: [SIMD3<UInt8>], pointSize: CGFloat) -> SCNNode {
        let n = positions.count
        let vertexData = positions.withUnsafeBufferPointer { Data(buffer: $0) }
        let vertexSource = SCNGeometrySource(
            data: vertexData, semantic: .vertex, vectorCount: n,
            usesFloatComponents: true, componentsPerVector: 3, bytesPerComponent: 4,
            dataOffset: 0, dataStride: MemoryLayout<SIMD3<Float>>.stride)

        var rgb = [Float]()
        rgb.reserveCapacity(n * 3)
        for c in colors {
            rgb.append(Float(c.x) / 255); rgb.append(Float(c.y) / 255); rgb.append(Float(c.z) / 255)
        }
        let colorData = rgb.withUnsafeBufferPointer { Data(buffer: $0) }
        let colorSource = SCNGeometrySource(
            data: colorData, semantic: .color, vectorCount: n,
            usesFloatComponents: true, componentsPerVector: 3, bytesPerComponent: 4,
            dataOffset: 0, dataStride: 12)

        let indices = [UInt32](0..<UInt32(n))
        let element = SCNGeometryElement(indices: indices, primitiveType: .point)
        element.pointSize = pointSize
        element.minimumPointScreenSpaceRadius = 1
        element.maximumPointScreenSpaceRadius = 5

        let geometry = SCNGeometry(sources: [vertexSource, colorSource], elements: [element])
        let material = SCNMaterial()
        material.lightingModel = .constant
        material.isDoubleSided = true
        geometry.materials = [material]
        return SCNNode(geometry: geometry)
    }

    /// Cena completa para visualização: divide em blocos e reduz a densidade de nuvens muito grandes.
    static func makeScene(for cloud: PointCloud, maxDisplayPoints: Int = 4_000_000) -> (SCNScene, SCNNode) {
        let scene = SCNScene()
        scene.background.contents = UIColor.black
        let step = max(1, Int((Double(cloud.count) / Double(maxDisplayPoints)).rounded(.up)))
        let chunk = 1_000_000

        var pos = [SIMD3<Float>](), col = [SIMD3<UInt8>]()
        pos.reserveCapacity(chunk); col.reserveCapacity(chunk)
        var minP = SIMD3<Float>(repeating: .greatestFiniteMagnitude)
        var maxP = SIMD3<Float>(repeating: -.greatestFiniteMagnitude)

        func flush() {
            guard !pos.isEmpty else { return }
            scene.rootNode.addChildNode(makeNode(positions: pos, colors: col, pointSize: 0.012))
            pos.removeAll(keepingCapacity: true); col.removeAll(keepingCapacity: true)
        }
        for i in stride(from: 0, to: cloud.count, by: step) {
            let p = cloud.positions[i]
            minP = simd_min(minP, p); maxP = simd_max(maxP, p)
            pos.append(p); col.append(cloud.colors[i])
            if pos.count >= chunk { flush() }
        }
        flush()

        if cloud.count == 0 { minP = .zero; maxP = .zero }
        let center = (minP + maxP) / 2
        let radius = max(simd_length(maxP - minP) / 2, 0.5)

        let camera = SCNCamera()
        camera.zNear = 0.01
        camera.zFar = Double(radius * 20)
        let cameraNode = SCNNode()
        cameraNode.camera = camera
        cameraNode.position = SCNVector3(center.x, center.y + radius * 0.9, center.z + radius * 1.6)
        cameraNode.look(at: SCNVector3(center.x, center.y, center.z))
        scene.rootNode.addChildNode(cameraNode)
        return (scene, cameraNode)
    }
}
