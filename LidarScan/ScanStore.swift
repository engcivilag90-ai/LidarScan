import Foundation

struct ScanItem: Identifiable, Hashable {
    let url: URL
    let date: Date
    let pointCount: Int
    let fileSize: Int64
    var id: URL { url }
    var name: String { url.deletingPathExtension().lastPathComponent }
}

/// Capturas ficam em Documentos/Capturas (PLY interno) e exportações em Documentos/Exportacoes.
/// As duas pastas aparecem no app Arquivos do iPhone em "No meu iPhone > LiDAR Scan".
final class ScanStore: ObservableObject {
    @Published private(set) var scans: [ScanItem] = []
    let scansDir: URL
    let exportsDir: URL

    init() {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        scansDir = docs.appendingPathComponent("Capturas", isDirectory: true)
        exportsDir = docs.appendingPathComponent("Exportacoes", isDirectory: true)
        try? FileManager.default.createDirectory(at: scansDir, withIntermediateDirectories: true)
        try? FileManager.default.createDirectory(at: exportsDir, withIntermediateDirectories: true)
        reload()
    }

    func reload() {
        let keys: [URLResourceKey] = [.contentModificationDateKey, .fileSizeKey]
        let urls = (try? FileManager.default.contentsOfDirectory(at: scansDir, includingPropertiesForKeys: keys)) ?? []
        scans = urls
            .filter { $0.pathExtension.lowercased() == "ply" }
            .map { url in
                let values = try? url.resourceValues(forKeys: Set(keys))
                return ScanItem(url: url,
                                date: values?.contentModificationDate ?? .distantPast,
                                pointCount: (try? PLYFile.readVertexCount(url: url)) ?? 0,
                                fileSize: Int64(values?.fileSize ?? 0))
            }
            .sorted { $0.date > $1.date }
    }

    func newScanURL() -> URL {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd_HH-mm-ss"
        return scansDir.appendingPathComponent("Captura_\(f.string(from: Date())).ply")
    }

    func delete(_ item: ScanItem) {
        try? FileManager.default.removeItem(at: item.url)
        reload()
    }
}
