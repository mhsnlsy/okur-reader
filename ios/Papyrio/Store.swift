import SwiftUI

/// The library as the interface sees it; every change goes through the core, which reports back what changed.
@MainActor
final class Store: ObservableObject {
    static let shared = Store()
    @Published var snap: Snapshot?
    @Published var openBook: Int?
    @Published var importing = false
    @Published var toast: String?
    @Published var errors: [String] = []
    @Published var syncing = false
    @Published var fatal: String?
    private var reload: Task<Void, Never>?
    private var toastTask: Task<Void, Never>?

    private init() {
        Core.shared.onChange = { [weak self] what in if what != "position" { self?.refreshSoon() } }
    }

    var settings: AppSettings? { snap?.settings }
    func book(_ id: Int) -> Book? { snap?.books.first { $0.id == id } }

    func refresh() async {
        do { snap = try await Core.shared.get(Snapshot.self, "snapshot"); fatal = nil } catch { fatal = "\(error)" }
    }
    func refreshSoon() {
        reload?.cancel()
        reload = Task { try? await Task.sleep(nanoseconds: 80_000_000); if !Task.isCancelled { await refresh() } }
    }

    func say(_ text: String) {
        withAnimation { toast = text }
        toastTask?.cancel()
        toastTask = Task { try? await Task.sleep(nanoseconds: 2_600_000_000); if !Task.isCancelled { withAnimation { toast = nil } } }
    }

    func set(_ key: String, _ value: Any) { Core.shared.fire("setSettings", [key: value]) }

    /// Copies picked files into the app first: access to the originals ends with the picker.
    func add(_ urls: [URL], open: Bool = false) async {
        importing = true
        defer { importing = false }
        let dir = NativeOps.tempDir.appendingPathComponent("in-\(UUID().uuidString)", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        var paths: [String] = [], failed: [String] = []
        for u in urls {
            let scoped = u.startAccessingSecurityScopedResource()
            defer { if scoped { u.stopAccessingSecurityScopedResource() } }
            var target = dir.appendingPathComponent(u.lastPathComponent)
            if FileManager.default.fileExists(atPath: target.path) {
                let sub = dir.appendingPathComponent(UUID().uuidString, isDirectory: true)
                try? FileManager.default.createDirectory(at: sub, withIntermediateDirectories: true)
                target = sub.appendingPathComponent(u.lastPathComponent)
            }
            do { try FileManager.default.copyItem(at: u, to: target); paths.append(target.path) } catch { failed.append("\(u.lastPathComponent): \(error.localizedDescription)") }
        }
        do {
            let r = try await Core.shared.get(ImportResult.self, "importPaths", paths)
            errors = failed + r.errors
            var parts: [String] = []
            if !r.added.isEmpty { parts.append(L("\(r.added.count) kitap eklendi", "\(plural(r.added.count, "book")) added", "Añadidos: \(plural(r.added.count, "libro", "libros"))")) }
            if !r.duplicates.isEmpty { parts.append(L("\(r.duplicates.count) kitap zaten vardı", "\(plural(r.duplicates.count, "book")) already in the library", "Ya en la biblioteca: \(plural(r.duplicates.count, "libro", "libros"))")) }
            if !parts.isEmpty { say(parts.joined(separator: ", ")) }
            await refresh()
            if open, let id = r.added.first ?? r.duplicates.first { openBook = id }
        } catch { errors = failed + [error.localizedDescription] }
        // files that another app handed over are kept in Documents/Inbox until they are removed
        for u in urls where u.path.contains("/Documents/Inbox/") { try? FileManager.default.removeItem(at: u) }
    }

    private var lastSync = Date.distantPast
    private var again = false
    func sync(quiet: Bool = false, atMostEvery seconds: TimeInterval = 0) async {
        guard snap?.sync.signedIn == true, Date().timeIntervalSince(lastSync) >= seconds else { return }
        if syncing { again = true; return }   // what was read meanwhile goes out in one more round
        syncing = true
        lastSync = Date()
        do { let t = try await Core.shared.get(String.self, "syncRun"); if !quiet { say(t) } } catch { if !quiet { errors = [error.localizedDescription] } }
        await refresh()
        syncing = false
        if again { again = false; await sync(quiet: true) }
    }
}
