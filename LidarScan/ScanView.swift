import SwiftUI
import ARKit

struct ScanView: View {
    @EnvironmentObject private var store: ScanStore
    @Environment(\.dismiss) private var dismiss
    @StateObject private var scanner = ScanController()
    @State private var showSettings = false
    @State private var confirmDiscard = false
    @State private var errorMessage: String?

    var body: some View {
        ZStack {
            ARViewContainer(sceneView: scanner.sceneView)
                .ignoresSafeArea()

            VStack {
                topBar
                Spacer()
                if scanner.limitReached {
                    banner("Limite de \(ScanController.maxPoints.formatted()) pontos atingido. Salve a captura.")
                } else if scanner.pointCount == 0 && !scanner.isCapturing {
                    banner("Aponte para o ambiente e toque no botão vermelho para começar.")
                }
                controls
            }

            if scanner.isSaving {
                ProgressView("Salvando...")
                    .padding(24)
                    .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16))
            }
        }
        .onAppear { scanner.startSession() }
        .onDisappear { scanner.stopSession() }
        .sheet(isPresented: $showSettings) {
            ScanSettingsView(settings: $scanner.settings, canChangeResolution: scanner.pointCount == 0)
        }
        .confirmationDialog("Descartar esta captura?", isPresented: $confirmDiscard, titleVisibility: .visible) {
            Button("Descartar", role: .destructive) { dismiss() }
        }
        .alert("Erro", isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button("OK") {}
        } message: {
            Text(errorMessage ?? "")
        }
    }

    private var topBar: some View {
        HStack(alignment: .top) {
            Button {
                if scanner.pointCount > 0 { confirmDiscard = true } else { dismiss() }
            } label: {
                Image(systemName: "xmark")
                    .font(.headline)
                    .padding(14)
                    .background(.ultraThinMaterial, in: Circle())
            }
            .tint(.primary)
            Spacer()
            VStack(alignment: .trailing, spacing: 2) {
                Text("\(scanner.pointCount.formatted()) pontos")
                    .font(.headline.monospacedDigit())
                Text(scanner.trackingMessage)
                    .font(.caption)
                    .foregroundStyle(scanner.trackingOK ? .green : .orange)
            }
            .padding(10)
            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 12))
        }
        .padding()
    }

    private var controls: some View {
        HStack(spacing: 40) {
            Button { showSettings = true } label: {
                Image(systemName: "slider.horizontal.3")
                    .font(.title2)
                    .frame(width: 56, height: 56)
                    .background(.ultraThinMaterial, in: Circle())
            }
            .tint(.primary)
            .disabled(scanner.isCapturing)

            Button {
                scanner.isCapturing.toggle()
            } label: {
                ZStack {
                    Circle().stroke(.white, lineWidth: 4).frame(width: 78, height: 78)
                    if scanner.isCapturing {
                        RoundedRectangle(cornerRadius: 6).fill(.red).frame(width: 30, height: 30)
                    } else {
                        Circle().fill(.red).frame(width: 64, height: 64)
                    }
                }
            }
            .disabled(scanner.limitReached || scanner.isSaving)

            Button { save() } label: {
                Image(systemName: "checkmark")
                    .font(.title2.weight(.bold))
                    .frame(width: 56, height: 56)
                    .background(.ultraThinMaterial, in: Circle())
            }
            .tint(.primary)
            .disabled(scanner.pointCount == 0 || scanner.isSaving)
        }
        .padding(.bottom, 30)
    }

    private func banner(_ text: String) -> some View {
        Text(text)
            .font(.callout)
            .multilineTextAlignment(.center)
            .padding(12)
            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 12))
            .padding(.horizontal)
            .padding(.bottom, 12)
    }

    private func save() {
        scanner.save(to: store.newScanURL()) { result in
            switch result {
            case .success:
                store.reload()
                dismiss()
            case .failure(let error):
                errorMessage = error.localizedDescription
            }
        }
    }
}

struct ARViewContainer: UIViewRepresentable {
    let sceneView: ARSCNView
    func makeUIView(context: Context) -> ARSCNView { sceneView }
    func updateUIView(_ uiView: ARSCNView, context: Context) {}
}

struct ScanSettingsView: View {
    @Binding var settings: PointCloudAccumulator.Settings
    let canChangeResolution: Bool
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("Espaçamento dos pontos", selection: $settings.voxelSize) {
                        Text("1 cm").tag(Float(0.01))
                        Text("1,5 cm").tag(Float(0.015))
                        Text("2 cm").tag(Float(0.02))
                        Text("3 cm").tag(Float(0.03))
                    }
                    .disabled(!canChangeResolution)
                } footer: {
                    Text(canChangeResolution
                         ? "Menor espaçamento = mais detalhe e arquivos maiores. 1,5 cm é um bom equilíbrio para residências."
                         : "O espaçamento só pode ser alterado antes de iniciar a captura.")
                }

                Section {
                    VStack(alignment: .leading) {
                        Text("Distância máxima: \(settings.maxDepth, specifier: "%.1f") m")
                        Slider(value: $settings.maxDepth, in: 1.5...5.0, step: 0.5)
                    }
                } footer: {
                    Text("Pontos mais distantes são menos precisos. Use 4 m em interiores; 5 m ajuda na parte alta de fachadas.")
                }

                Section {
                    Toggle("Somente pontos de alta confiança", isOn: Binding(
                        get: { settings.minConfidence >= 2 },
                        set: { settings.minConfidence = $0 ? 2 : 1 }))
                } footer: {
                    Text("Desligar aumenta a cobertura, mas inclui mais ruído (bordas, superfícies escuras).")
                }
            }
            .navigationTitle("Ajustes da captura")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("OK") { dismiss() } }
            }
        }
    }
}
