import SwiftUI
import WebKit

/// The page in which the member signs in on Goodreads' own site and from which the shared code reads the shelves.
@MainActor
final class GoodreadsBrowser: NSObject, ObservableObject {
    static let shared = GoodreadsBrowser()
    @Published var visible = false
    @Published var title = ""
    private(set) var web: WKWebView?

    func open() {
        let c = WKWebViewConfiguration()
        c.defaultWebpagePreferences.preferredContentMode = .desktop   // the shelf table exists only in the desktop layout
        let w = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 700), configuration: c)
        w.customUserAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15"
        web = w; title = "Goodreads"; visible = true
    }
    func load(_ s: String) { if let u = URL(string: s) { web?.load(URLRequest(url: u)) } }
    func close() { web?.stopLoading(); web = nil; visible = false }
    func dismissed() { guard web != nil else { return }; close(); Core.shared.fire("goodreadsClosed") }
    func eval(_ script: String) async throws -> String? {
        guard let w = web else { throw CoreError(message: L("Goodreads penceresi kapandı", "The Goodreads window was closed", "Se cerró la ventana de Goodreads")) }
        return await withCheckedContinuation { c in
            w.evaluateJavaScript("JSON.stringify({v: (\(script)) })") { r, _ in c.resume(returning: r as? String) }
        }
    }
    func clear() async {
        let s = WKWebsiteDataStore.default()
        let r = await s.dataRecords(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes()).filter { $0.displayName.contains("goodreads") || $0.displayName.contains("amazon") }
        await s.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), for: r)
    }
}

struct GoodreadsSheet: View {
    @ObservedObject private var browser = GoodreadsBrowser.shared
    private struct Web: UIViewRepresentable { let view: WKWebView; func makeUIView(context: Context) -> WKWebView { view }; func updateUIView(_ v: WKWebView, context: Context) {} }
    var body: some View {
        VStack(spacing: 0) {
            HStack { Text(browser.title).font(.subheadline.weight(.medium)).lineLimit(2); Spacer(); Button(L("Kapat", "Close", "Cerrar")) { browser.dismissed() }.frame(height: 44) }.padding(.horizontal, 20).padding(.vertical, 6)
            if let w = browser.web { Web(view: w).ignoresSafeArea(edges: .bottom) }
        }.foregroundColor(Ink.text).tint(Ink.accent)
    }
}

struct GoodreadsView: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    @State private var state: GoodreadsState?
    @State private var shelf = "currently-reading"
    @State private var busy = false
    @State private var out = false
    @State private var link: URL?
    private let shelves = [("currently-reading", L("Okunuyor", "Reading", "Leyendo")), ("to-read", L("Okunacak", "To read", "Por leer")), ("read", L("Okundu", "Read", "Leídos"))]

    var body: some View {
        let books = (state?.books ?? []).filter { $0.shelf == shelf }
        NavigationView {
            List {
                if let s = state, s.userId.isEmpty || s.books.isEmpty {
                    VStack(alignment: .leading, spacing: 12) {
                        Text(L("Goodreads rafların", "Your Goodreads shelves", "Tus estanterías de Goodreads")).font(Fonts.serif(20))
                        Text(L("Goodreads’in kendi sayfasında giriş yaparsın; Papyrio parolanı görmez. Rafların burada görünür, kitaplığına karışmaz.", "You sign in on Goodreads' own page, so Papyrio never sees your password. Your shelves appear here and stay separate from your library.", "Inicias sesión en la propia página de Goodreads, así que Papyrio nunca ve tu contraseña. Tus estanterías aparecen aquí, separadas de tu biblioteca.")).foregroundColor(Ink.soft)
                        Button { sync() } label: { Text(s.userId.isEmpty ? L("Goodreads’e giriş yap", "Sign in to Goodreads", "Iniciar sesión en Goodreads") : L("Rafları getir", "Get my shelves", "Traer mis estanterías")).font(.headline).foregroundColor(Ink.paper).padding(.horizontal, 22).frame(height: 48).background(Capsule().fill(Ink.accent)) }.buttonStyle(.plain).disabled(busy)
                    }.padding(.vertical, 12).listRowSeparator(.hidden).listRowBackground(Color.clear)
                } else if state != nil {
                    Picker("", selection: $shelf) { ForEach(shelves, id: \.0) { k, n in Text("\(n) (\(state?.books.filter { $0.shelf == k }.count ?? 0))").tag(k) } }.pickerStyle(.segmented).listRowSeparator(.hidden)
                    ForEach(books) { b in
                        Button { link = URL(string: b.link) } label: {
                            HStack(alignment: .top, spacing: 14) {
                                AsyncImage(url: URL(string: b.cover)) { $0.resizable().aspectRatio(contentMode: .fill) } placeholder: { Ink.card }.frame(width: 52, height: 78).clipShape(RoundedRectangle(cornerRadius: 5))
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(b.title).font(.headline).foregroundColor(Ink.text).lineLimit(2); Text(b.author).font(.subheadline).foregroundColor(Ink.soft)
                                    Text([b.my > 0 ? String(repeating: "★", count: b.my) : nil, b.avg > 0 ? String(format: L("Ort. %.2f", "Avg. %.2f", "Media %.2f"), b.avg) : nil, b.pages > 0 ? L("\(b.pages) sayfa", "\(b.pages) pages", "\(b.pages) páginas") : nil, b.published.isEmpty ? nil : b.published].compactMap { $0 }.joined(separator: " · ")).font(.caption).foregroundColor(Ink.soft)
                                }
                            }
                        }
                    }
                    Section { Button(L("Goodreads’ten çık", "Sign out of Goodreads", "Cerrar sesión en Goodreads"), role: .destructive) { out = true } } footer: { Text(state?.message ?? "") }
                } else { ProgressView().frame(maxWidth: .infinity).listRowSeparator(.hidden) }
            }.listStyle(.plain).modifier(PaperList()).navigationTitle("Goodreads").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { if busy { ProgressView() } else if state?.userId.isEmpty == false { Button { sync() } label: { Image(systemName: "arrow.clockwise") }.accessibilityLabel(L("Rafları yenile", "Refresh shelves", "Actualizar estanterías")) } }
                    ToolbarItem(placement: .confirmationAction) { Button(L("Bitti", "Done", "Listo")) { dismiss() } }
                }
                .sheet(item: $link) { SafariView(url: $0).ignoresSafeArea() }
                .confirmationDialog(L("Raflar bu telefondan silinsin mi?", "Remove the shelves from this phone?", "¿Quitar las estanterías de este teléfono?"), isPresented: $out, titleVisibility: .visible) { Button(L("Çık", "Sign out", "Cerrar sesión"), role: .destructive) { Task { state = try? await Core.shared.get(GoodreadsState.self, "goodreadsSignOut") } }; Button(L("Vazgeç", "Cancel", "Cancelar"), role: .cancel) {} }
        }.navigationViewStyle(.stack).task { state = try? await Core.shared.get(GoodreadsState.self, "goodreadsState") }
            .sheet(isPresented: Binding(get: { browserOpen }, set: { if !$0 { GoodreadsBrowser.shared.dismissed() } })) { GoodreadsSheet() }
            .onReceive(GoodreadsBrowser.shared.$visible) { browserOpen = $0 }
    }
    @State private var browserOpen = false
    private func sync() {
        busy = true
        Task {
            defer { busy = false }
            do { let s = try await Core.shared.get(GoodreadsState.self, "goodreadsSync"); state = s; if let e = s.error { store.say(e) } } catch { store.errors = [error.localizedDescription] }
        }
    }
}
