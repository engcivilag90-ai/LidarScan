import Foundation
import simd

/// Nuvem de pontos em memória. Coordenadas em metros.
struct PointCloud {
    var positions: [SIMD3<Float>] = []
    var colors: [SIMD3<UInt8>] = []
    var count: Int { positions.count }
}

/// Buffer binário little-endian (usado por PLY e LAS).
struct ByteBuffer {
    var bytes: [UInt8] = []

    init(capacity: Int = 0) { bytes.reserveCapacity(capacity) }

    mutating func put<T: FixedWidthInteger>(_ value: T) {
        withUnsafeBytes(of: value.littleEndian) { bytes.append(contentsOf: $0) }
    }
    mutating func putFloat(_ value: Float) { put(value.bitPattern) }
    mutating func putDouble(_ value: Double) { put(value.bitPattern) }
    mutating func putASCII(_ text: String, length: Int) {
        var a = Array(text.utf8.prefix(length))
        a.append(contentsOf: repeatElement(UInt8(0), count: length - a.count))
        bytes.append(contentsOf: a)
    }
    mutating func putZeros(_ n: Int) { bytes.append(contentsOf: repeatElement(UInt8(0), count: n)) }
    mutating func clear() { bytes.removeAll(keepingCapacity: true) }
}

enum PLYError: LocalizedError {
    case invalidHeader, unsupportedFormat, truncated
    var errorDescription: String? {
        switch self {
        case .invalidHeader: return "Cabeçalho PLY inválido."
        case .unsupportedFormat: return "Formato PLY não suportado."
        case .truncated: return "Arquivo PLY incompleto."
        }
    }
}

/// PLY binário: x,y,z (float) + red,green,blue (uchar) = 15 bytes/ponto.
enum PLYFile {
    static let bytesPerPoint = 15
    private static let properties = [
        "property float x", "property float y", "property float z",
        "property uchar red", "property uchar green", "property uchar blue",
    ]

    static func write(_ cloud: PointCloud, to url: URL, comment: String = "LidarScan - ARKit, eixo Y para cima, metros",
                      progress: ((Double) -> Void)? = nil) throws {
        var header = "ply\nformat binary_little_endian 1.0\ncomment \(comment)\nelement vertex \(cloud.count)\n"
        header += properties.joined(separator: "\n") + "\nend_header\n"

        FileManager.default.createFile(atPath: url.path, contents: nil)
        let handle = try FileHandle(forWritingTo: url)
        defer { try? handle.close() }
        try handle.write(contentsOf: Data(header.utf8))

        let chunk = 200_000
        var buf = ByteBuffer(capacity: chunk * bytesPerPoint)
        var i = 0
        while i < cloud.count {
            buf.clear()
            let end = min(i + chunk, cloud.count)
            for j in i..<end {
                let p = cloud.positions[j], c = cloud.colors[j]
                buf.putFloat(p.x); buf.putFloat(p.y); buf.putFloat(p.z)
                buf.bytes.append(c.x); buf.bytes.append(c.y); buf.bytes.append(c.z)
            }
            try handle.write(contentsOf: Data(buf.bytes))
            i = end
            progress?(Double(i) / Double(cloud.count))
        }
    }

    /// Lê apenas o número de pontos (para a lista de capturas).
    static func readVertexCount(url: URL) throws -> Int {
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        let data = try handle.read(upToCount: 2048) ?? Data()
        let text = String(decoding: data, as: UTF8.self)
        return try parseCount(text)
    }

    static func read(url: URL) throws -> PointCloud {
        let data = try Data(contentsOf: url, options: .alwaysMapped)
        guard let end = data.range(of: Data("end_header\n".utf8)) else { throw PLYError.invalidHeader }
        let header = String(decoding: data[data.startIndex..<end.lowerBound], as: UTF8.self)
        guard header.hasPrefix("ply"), header.contains("format binary_little_endian 1.0") else { throw PLYError.unsupportedFormat }
        let props = header.split(separator: "\n").map(String.init).filter { $0.hasPrefix("property") }
        guard props == properties else { throw PLYError.unsupportedFormat }
        let n = try parseCount(header)
        let bodyOffset = end.upperBound - data.startIndex
        guard data.count - bodyOffset >= n * bytesPerPoint else { throw PLYError.truncated }

        var cloud = PointCloud()
        cloud.positions.reserveCapacity(n)
        cloud.colors.reserveCapacity(n)
        data.withUnsafeBytes { (raw: UnsafeRawBufferPointer) in
            let base = raw.baseAddress!.advanced(by: bodyOffset)
            for i in 0..<n {
                let o = i * bytesPerPoint
                let x = Float(bitPattern: UInt32(littleEndian: base.loadUnaligned(fromByteOffset: o, as: UInt32.self)))
                let y = Float(bitPattern: UInt32(littleEndian: base.loadUnaligned(fromByteOffset: o + 4, as: UInt32.self)))
                let z = Float(bitPattern: UInt32(littleEndian: base.loadUnaligned(fromByteOffset: o + 8, as: UInt32.self)))
                let r = base.load(fromByteOffset: o + 12, as: UInt8.self)
                let g = base.load(fromByteOffset: o + 13, as: UInt8.self)
                let b = base.load(fromByteOffset: o + 14, as: UInt8.self)
                cloud.positions.append(SIMD3(x, y, z))
                cloud.colors.append(SIMD3(r, g, b))
            }
        }
        return cloud
    }

    private static func parseCount(_ header: String) throws -> Int {
        for line in header.split(separator: "\n") where line.hasPrefix("element vertex ") {
            if let n = Int(line.dropFirst("element vertex ".count).trimmingCharacters(in: .whitespaces)) { return n }
        }
        throw PLYError.invalidHeader
    }
}
