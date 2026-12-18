import SwiftUI
import SceneKit

struct ScanDetailView: View {
    let scan: ScanItem
    @EnvironmentObject private var store: ScanStore
    @State private var cloud: PointCloud?
    @State private var scene: SCNScene?
    @State private var cameraNode: SCNNode?
    @State private var loadError: String?
    @State private var exporting: ExportFormat?
    @State private var progress: Double = 0
    @State private var shareItem: ShareItem?
    @State private var errorMessage: String?

    var body: some View {
        VStack(spacing: 0) {
            ZStack {
                Color.black
                if let scene {
                    SceneView(scene: scene, pointOfView: cameraNode, options: [.allowsCameraControl])
                } else if let loadError {
                    Text(loadError).foregroundStyle(.white).padding()
                } else {
                    ProgressView("Carregando nuvem...").tint(.white).foregroundStyle(.white)
                }
            }
            exportPanel
        }
        .navigationTitle(scan.name)
        .navigationBarTitleDisplayMode(.inline)
        .task { await load() }
        .sheet(item: $shareItem) { item in ActivityView(items: [item.url]) }
        .alert("Erro", isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button("OK") {}
        } message: {
            Text(errorMessage ?? "")
        }
    }

    private var exportPanel: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("\(scan.pointCount.formatted()) pontos · arraste para girar, pinça para zoom")
                .font(.footnote)
                .foregroundStyle(.secondary)
            if let exporting {
                ProgressView(value: progress) {
                    Text("Exportando \(exporting.title)...").font(.subheadline)
                }
            } else {
                HStack(spacing: 8) {
                    ForEach(ExportFormat.allCases) { format in
                        Button { export(format) } label: {
                            VStack(spacing: 2) {
                                Text(format.title).font(.headline)
                                Text(format.subtitle).font(.caption2)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                        }
                        .buttonStyle(.bordered)
                        .disabled(cloud == nil)
                    }
                }
            }
            Text("Metros, eixo Z para cima. LAS abre direto no Autodesk ReCap → Revit. As exportações também ficam no app Arquivos › LiDAR Scan › Exportacoes.")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .padding()
        .background(.bar)
    }

    private func load() async {
        guard cloud == nil else { return }
        let url = scan.url
        do {
            let (loaded, built, cam) = try await Task.detached(priority: .userInitiated) { () -> (PointCloud, SCNScene, SCNNode) in
                let c = try PLYFile.read(url: url)
                let (s, cam) = PointCloudNodeBuilder.makeScene(for: c)
                return (c, s, cam)
            }.value
            cloud = loaded
            cameraNode = cam
            scene = built
        } catch {
            loadError = "Não foi possível abrir a captura: \(error.localizedDescription)"
        }
    }

    private func export(_ format: ExportFormat) {
        guard let cloud else { return }
        exporting = format
        progress = 0
        let url = store.exportsDir.appendingPathComponent("\(scan.name).\(format.fileExtension)")
        let setProgress: (Double) -> Void = { p in
            Task { @MainActor in progress = p }
        }
        Task { @MainActor in
            do {
                try await Task.detached(priority: .userInitiated) {
                    try PointCloudExporter.export(cloud, format: format, to: url, progress: setProgress)
                }.value
                exporting = nil
                shareItem = ShareItem(url: url)
            } catch {
                exporting = nil
                errorMessage = "Falha ao exportar: \(error.localizedDescription)"
            }
        }
    }
}

struct ShareItem: Identifiable {
    let url: URL
    var id: URL { url }
}

struct ActivityView: UIViewControllerRepresentable {
    let items: [Any]
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }
    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
