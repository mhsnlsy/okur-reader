import SwiftUI

@main
struct PapyrioApp: App {
    @StateObject private var store = Store.shared
    @Environment(\.scenePhase) private var phase

    init() {
        Fonts.register()
        _ = Core.shared
        #if DEBUG
        DebugSetup.run()
        #endif
    }

    var body: some Scene {
        WindowGroup {
            RootView().environmentObject(store).tint(Ink.accent)
                .onOpenURL { u in Task { await store.add([u], open: true) } }
                .onChange(of: phase) { p in
                    if p == .background { flush() }
                    if p == .active { Task { await store.sync(quiet: true, atMostEvery: 15) } }
                }
        }
    }

    /// A few seconds in the background to write the library and tell the other devices.
    private func flush() {
        var id = UIBackgroundTaskIdentifier.invalid
        id = UIApplication.shared.beginBackgroundTask { UIApplication.shared.endBackgroundTask(id); id = .invalid }
        Task {
            try? await Core.shared.run("flush")
            await store.sync(quiet: true)
            UIApplication.shared.endBackgroundTask(id); id = .invalid
        }
    }
}

struct RootView: View {
    @EnvironmentObject var store: Store
    @State private var started = false

    var body: some View {
        ZStack(alignment: .bottom) {
            Ink.paper.ignoresSafeArea()
            if store.snap != nil { LibraryView().accessibilityHidden(store.openBook != nil) }   // VoiceOver would read the shelf behind an open book
            else if let f = store.fatal { Text(f).font(.footnote).padding(30).frame(maxHeight: .infinity) }
            else { ProgressView().frame(maxHeight: .infinity) }
            if let id = store.openBook { ReaderScreen(bookId: id).id(id).transition(.move(edge: .trailing)).zIndex(1) }
            WarmFilter().zIndex(2)
            Toast().zIndex(3)
        }
        .background(WindowFinder { Core.shared.attach(to: $0) }.frame(width: 0, height: 0))
        .animation(.easeOut(duration: 0.25), value: store.openBook)
        .preferredColorScheme(store.openBook != nil && store.settings?.reader.reader.theme == "NIGHT" ? .dark : store.settings?.uiTheme == "LIGHT" ? .light : store.settings?.uiTheme == "DARK" ? .dark : nil)
        .alert(L("Tamamlanamadı", "Couldn't complete", "No se pudo completar"), isPresented: Binding(get: { !store.errors.isEmpty }, set: { if !$0 { store.errors = [] } })) { Button(L("Tamam", "OK", "Aceptar")) { store.errors = [] } } message: { Text(store.errors.prefix(8).joined(separator: "\n")) }
        .task {
            guard !started else { return }
            started = true
            await store.refresh()
            if store.settings?.openLastBook == true, store.openBook == nil, let b = store.snap?.books.filter({ $0.lastOpenedAt > 0 }).max(by: { $0.lastOpenedAt < $1.lastOpenedAt }) { store.openBook = b.id }
            await store.sync(quiet: true)
        }
    }
}

private struct WindowFinder: UIViewRepresentable {
    let found: (UIWindow) -> Void
    final class V: UIView { var found: ((UIWindow) -> Void)?; override func didMoveToWindow() { if let w = window { found?(w) } } }
    func makeUIView(context: Context) -> V { let v = V(); v.found = found; return v }
    func updateUIView(_ v: V, context: Context) {}
}

#if DEBUG
/// The interface tests start the app with "-sample <folder>": an empty library and the test books of the repository.
enum DebugSetup {
    static var samples: String? { let a = ProcessInfo.processInfo.arguments; return a.firstIndex(of: "-sample").flatMap { a.indices.contains($0 + 1) ? a[$0 + 1] : nil } }
    static func run() {
        guard let dir = samples else { return }
        for f in (try? FileManager.default.contentsOfDirectory(at: NativeOps.dataDir, includingPropertiesForKeys: nil)) ?? [] { try? FileManager.default.removeItem(at: f) }
        Task { @MainActor in
            let files = ((try? FileManager.default.contentsOfDirectory(at: URL(fileURLWithPath: dir), includingPropertiesForKeys: nil)) ?? []).sorted { $0.path < $1.path }
            await Store.shared.add(files)
        }
    }
}
#endif
