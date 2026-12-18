import SwiftUI

struct HomeView: View {
    @EnvironmentObject private var store: ScanStore
    @State private var showScanner = false

    var body: some View {
        NavigationStack {
            List {
                if !ScanController.isSupported {
                    Section {
                        Label("Este aparelho não tem sensor LiDAR. É necessário iPhone 12 Pro ou superior (linha Pro) ou iPad Pro.",
                              systemImage: "exclamationmark.triangle")
                            .foregroundStyle(.orange)
                    }
                }
                Section("Capturas") {
                    if store.scans.isEmpty {
                        Text("Nenhuma captura ainda. Toque em \"Nova captura\".")
                            .foregroundStyle(.secondary)
                    }
                    ForEach(store.scans) { scan in
                        NavigationLink(value: scan) { ScanRow(scan: scan) }
                    }
                    .onDelete { offsets in
                        let items = offsets.map { store.scans[$0] }
                        items.forEach(store.delete)
                    }
                }
                Section("Dicas") {
                    Text("• Mova o iPhone devagar, a 1–3 m das superfícies.\n• Interiores: percorra as paredes e aponte também para o teto e o piso.\n• Fachada: caminhe paralelo à fachada a 2–3 m; faça passadas extras inclinando o iPhone para cima.\n• Evite sol forte direto, vidro e espelhos.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("LiDAR Scan")
            .navigationDestination(for: ScanItem.self) { ScanDetailView(scan: $0) }
            .toolbar {
                ToolbarItem(placement: .bottomBar) {
                    Button {
                        showScanner = true
                    } label: {
                        Label("Nova captura", systemImage: "camera.metering.matrix")
                            .font(.headline)
                    }
                    .disabled(!ScanController.isSupported)
                }
            }
            .fullScreenCover(isPresented: $showScanner, onDismiss: { store.reload() }) {
                ScanView()
            }
            .refreshable { store.reload() }
        }
    }
}

private struct ScanRow: View {
    let scan: ScanItem

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(scan.name).font(.body.weight(.medium))
            Text("\(scan.pointCount.formatted()) pontos · \(ByteCountFormatter.string(fromByteCount: scan.fileSize, countStyle: .file))")
                .font(.caption)
                .foregroundStyle(.secondary)
            Text(scan.date.formatted(date: .abbreviated, time: .shortened))
                .font(.caption2)
                .foregroundStyle(.secondary)
        }
    }
}
