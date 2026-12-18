import Foundation
import simd

enum ExportFormat: String, CaseIterable, Identifiable {
    case las, pts, xyz, ply
    var id: String { rawValue }
    var fileExtension: String { rawValue }
    var title: String { rawValue.uppercased() }
    var subtitle: String {
        switch self {
        case .las: return "ReCap / Revit"
        case .pts: return "ReCap / Leica"
        case .xyz: return "Texto"
        case .ply: return "CloudCompare"
        }
    }
}

/// Exporta em metros com eixo Z para cima (padrão de Revit, ReCap, CloudCompare e AutoCAD).
enum PointCloudExporter {
    /// ARKit (Y para cima, destro) -> Z para cima (destro): (x, y, z) -> (x, -z, y)
    @inline(__always)
    static func zUp(_ p: SIMD3<Float>) -> SIMD3<Double> {
        SIMD3(Double(p.x), Double(-p.z), Double(p.y))
    }

    static func export(_ cloud: PointCloud, format: ExportFormat, to url: URL,
                       progress: @escaping (Double) -> Void) throws {
        try? FileManager.default.removeItem(at: url)
        switch format {
        case .las: try writeLAS(cloud, to: url, progress: progress)
        case .pts, .xyz: try writeText(cloud, pts: format == .pts, to: url, progress: progress)
        case .ply:
            var converted = cloud
            converted.positions = cloud.positions.map { p in SIMD3<Float>(p.x, -p.z, p.y) }
            try PLYFile.write(converted, to: url, comment: "LidarScan - eixo Z para cima, metros", progress: progress)
        }
    }

    // MARK: LAS 1.2, formato de ponto 2 (XYZ + RGB)

    static func writeLAS(_ cloud: PointCloud, to url: URL, progress: (Double) -> Void) throws {
        let n = cloud.count
        var minP = SIMD3<Double>(repeating: .greatestFiniteMagnitude)
        var maxP = SIMD3<Double>(repeating: -.greatestFiniteMagnitude)
        for p in cloud.positions {
            let q = zUp(p)
            minP = simd_min(minP, q)
            maxP = simd_max(maxP, q)
        }
        if n == 0 { minP = .zero; maxP = .zero }

        let scale = 0.0001 // 0,1 mm
        let offset = SIMD3<Double>(floor(minP.x), floor(minP.y), floor(minP.z))

        var h = ByteBuffer(capacity: 227)
        h.putASCII("LASF", length: 4)
        h.put(UInt16(0))                 // File Source ID
        h.put(UInt16(0))                 // Global Encoding
        h.putZeros(16)                   // GUID
        h.put(UInt8(1)); h.put(UInt8(2)) // versão 1.2
        h.putASCII("iPhone LiDAR", length: 32)
        h.putASCII("LidarScan", length: 32)
        let cal = Calendar(identifier: .gregorian)
        let now = Date()
        h.put(UInt16(cal.ordinality(of: .day, in: .year, for: now) ?? 1))
        h.put(UInt16(cal.component(.year, from: now)))
        h.put(UInt16(227))               // tamanho do cabeçalho
        h.put(UInt32(227))               // offset dos pontos
        h.put(UInt32(0))                 // no de VLRs
        h.put(UInt8(2))                  // formato de ponto 2
        h.put(UInt16(26))                // bytes por ponto
        h.put(UInt32(n))
        h.put(UInt32(n)); for _ in 0..<4 { h.put(UInt32(0)) } // pontos por retorno
        h.putDouble(scale); h.putDouble(scale); h.putDouble(scale)
        h.putDouble(offset.x); h.putDouble(offset.y); h.putDouble(offset.z)
        h.putDouble(maxP.x); h.putDouble(minP.x)
        h.putDouble(maxP.y); h.putDouble(minP.y)
        h.putDouble(maxP.z); h.putDouble(minP.z)
        precondition(h.bytes.count == 227, "Cabeçalho LAS com tamanho errado")

        FileManager.default.createFile(atPath: url.path, contents: nil)
        let handle = try FileHandle(forWritingTo: url)
        defer { try? handle.close() }
        try handle.write(contentsOf: Data(h.bytes))

        let chunk = 200_000
        var buf = ByteBuffer(capacity: chunk * 26)
        var i = 0
        while i < n {
            buf.clear()
            let end = min(i + chunk, n)
            for j in i..<end {
                let q = zUp(cloud.positions[j])
                let c = cloud.colors[j]
                buf.put(Int32(((q.x - offset.x) / scale).rounded()))
                buf.put(Int32(((q.y - offset.y) / scale).rounded()))
                buf.put(Int32(((q.z - offset.z) / scale).rounded()))
                buf.put(UInt16(0))           // intensidade
                buf.put(UInt8(0b0000_1001))  // retorno 1 de 1
                buf.put(UInt8(1))            // classificação: não classificado
                buf.put(Int8(0))             // ângulo
                buf.put(UInt8(0))            // user data
                buf.put(UInt16(0))           // point source ID
                buf.put(UInt16(c.x) * 257); buf.put(UInt16(c.y) * 257); buf.put(UInt16(c.z) * 257)
            }
            try handle.write(contentsOf: Data(buf.bytes))
            i = end
            progress(Double(i) / Double(n))
        }
    }

    // MARK: PTS / XYZ (texto)

    static func writeText(_ cloud: PointCloud, pts: Bool, to url: URL, progress: (Double) -> Void) throws {
        let n = cloud.count
        FileManager.default.createFile(atPath: url.path, contents: nil)
        let handle = try FileHandle(forWritingTo: url)
        defer { try? handle.close() }
        if pts { try handle.write(contentsOf: Data("\(n)\n".utf8)) }

        let chunk = 50_000
        var i = 0
        while i < n {
            let end = min(i + chunk, n)
            var s = ""
            s.reserveCapacity((end - i) * 48)
            for j in i..<end {
                let q = zUp(cloud.positions[j])
                let c = cloud.colors[j]
                if pts {
                    s += String(format: "%.4f %.4f %.4f 0 %ld %ld %ld\n", q.x, q.y, q.z, Int(c.x), Int(c.y), Int(c.z))
                } else {
                    s += String(format: "%.4f %.4f %.4f %ld %ld %ld\n", q.x, q.y, q.z, Int(c.x), Int(c.y), Int(c.z))
                }
            }
            try handle.write(contentsOf: Data(s.utf8))
            i = end
            progress(Double(i) / Double(n))
        }
    }
}
