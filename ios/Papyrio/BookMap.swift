import SwiftUI
import WebKit

struct MapPlace: Decodable, Identifiable, Equatable {
    let id, name, kind: String
    let lat, lon: Double?
    let status: String
    let count: Int
    let location, chapter, sentence: String
    /// "yaklaşık", "yeri bilinmiyor", or nil when the spot is certain.
    var doubt: String? { status == "APPROX" ? L("yaklaşık", "approximate", "aproximado") : status == "UNKNOWN" ? L("yeri bilinmiyor", "location unknown", "ubicación desconocida") : nil }
}
/// What the core says about the map of a book; `part` is below zero when no search is running.
struct MapState: Decodable { let note: Bool; let state: String; let part: Double; let places: [MapPlace] }
struct MapFound: Decodable, Identifiable { let name, about, detail, kind: String; let lat, lon: Double; var id: String { "\(name)\(lat),\(lon)" } }

/// The map page shared by all apps (map/map.html) in a web view of its own. It may load the map's background and nothing else.
@MainActor
final class MapPage: NSObject, ObservableObject, WKNavigationDelegate {
    @Published var touched: String?
    @Published var failed = false
    private(set) var web: WKWebView!
    private var loaded = false
    private var waiting: [String] = []
    var setup = "{}"

    override init() {
        super.init()
        let c = WKWebViewConfiguration()
        c.setURLSchemeHandler(AppScheme.shared, forURLScheme: AppScheme.name)
        c.userContentController.addUserScript(WKUserScript(source: "window.OkurBridge = { onEvent: function (s) { window.webkit.messageHandlers.okur.postMessage(s) } }", injectionTime: .atDocumentStart, forMainFrameOnly: true))
        c.userContentController.add(WeakHandler { [weak self] s in self?.event((try? JSONSerialization.jsonObject(with: Data(s.utf8))) as? [String: Any] ?? [:]) }, name: "okur")
        web = WKWebView(frame: .zero, configuration: c)
        web.navigationDelegate = self
        web.isOpaque = false
        web.scrollView.isScrollEnabled = false
        web.scrollView.contentInsetAdjustmentBehavior = .never
    }
    func open() { if web.url == nil { web.load(URLRequest(url: URL(string: "\(AppScheme.name)://map/map.html")!)) } }

    private func event(_ e: [String: Any]) {
        switch e["type"] as? String ?? "" {
        case "loaded":
            loaded = true
            web.evaluateJavaScript("PM.init(\(setup)); 1")
            waiting.forEach { web.evaluateJavaScript($0 + "; 1") }
            waiting = []
        case "place": touched = e["id"] as? String
        case "failed": NSLog("map failed: %@", "\(e["why"] ?? "")"); failed = true
        case "ready": failed = false
        default: break
        }
    }
    func run(_ script: String) { if loaded { web.evaluateJavaScript(script + "; 1") } else { waiting.append(script) } }
    func center() async -> (Double, Double)? {
        guard let s = try? await web.evaluateJavaScript("PM.center()") as? String, let a = (try? JSONSerialization.jsonObject(with: Data(s.utf8))) as? [Double], a.count == 2 else { return nil }
        return (a[0], a[1])
    }
    func again() { failed = false; run("PM.again()") }

    // the credits under the map are links
    func webView(_ v: WKWebView, decidePolicyFor a: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        let u = a.request.url
        if a.navigationType == .linkActivated, let u = u, u.scheme == "https" { UIApplication.shared.open(u) }
        decisionHandler(u?.scheme == AppScheme.name ? .allow : .cancel)
    }
}

private struct WebArea: UIViewRepresentable {
    let web: WKWebView
    func makeUIView(context: Context) -> WKWebView { web }
    func updateUIView(_ v: WKWebView, context: Context) {}
}

/// The places of the book on a map, as far as it has been read. The search, the counting and the corrections are in the shared core (places.js).
struct BookMapScreen: View {
    @ObservedObject var reader: Reader
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @StateObject private var page = MapPage()
    @State private var state: MapState?
    @State private var all = false
    @State private var chosen: String?
    @State private var listing = false
    @State private var editing: Edit?
    @State private var picking: Edit?
    @State private var removed: MapPlace?
    @State private var later: String?
    @State private var tick = 0
    @State private var fitted = -1
    @State private var drawn = ""

    /// A place that is being moved, or a new one with an empty id.
    struct Edit: Identifiable { var place: String; var name: String; var lat: Double?; var lon: Double?; var id: String { place + "|" + name } }

    private var token: String { reader.info.token ?? "" }
    private var places: [MapPlace] { state?.places ?? [] }
    private var place: MapPlace? { places.first { $0.id == chosen } }

    var body: some View {
        VStack(spacing: 0) {
            header
            if let s = state { if s.note { note } else { map(s) } } else { Spacer() }
        }
        .background(Ink.paper.ignoresSafeArea()).foregroundColor(Ink.text).tint(Ink.accent)
        // asked again every second while a search runs
        .task(id: tick) {
            repeat {
                if let s = try? await Core.shared.find(MapState.self, "mapView", token, all) { state = s; draw() }
                if (state?.part ?? -1) < 0 { return }
                try? await Task.sleep(nanoseconds: 1_000_000_000)
            } while !Task.isCancelled
        }
        .onChange(of: page.touched) { t in if picking == nil { select(t) } }
        .sheet(isPresented: $listing) { list.tint(Ink.accent).modifier(HalfSheet()) }
        .sheet(item: $editing) { e in
            PlaceEditor(edit: e, near: places.last { $0.lat != nil }, pick: { name in startPick(Edit(place: e.place, name: name, lat: e.lat, lon: e.lon)) }, save: { save(e.place, $0) }).tint(Ink.accent).modifier(HalfSheet(tall: true))
        }
    }

    private func icon(_ name: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: name).font(.system(size: 19, weight: .medium)).foregroundColor(Ink.text).frame(width: 46, height: 46).contentShape(Rectangle()) }.accessibilityLabel(label)
    }
    private var header: some View {
        HStack(spacing: 0) {
            icon("chevron.left", L("Kitaba dön", "Back to the book", "Volver al libro")) { if picking != nil { stopPick() } else { dismiss() } }
            Text(L("Kitabın haritası", "Map of the book", "Mapa del libro")).font(Fonts.serif(16, .headline)).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
            if state?.note == false {
                icon("plus", L("Yer ekle", "Add a place", "Añadir un lugar")) { editing = Edit(place: "", name: "") }
                icon("list.bullet", L("Yer listesi", "List of places", "Lista de lugares")) { listing = true }
            }
        }.padding(.horizontal, 6).padding(.vertical, 4)
    }

    /// Before the first map: what is sent where. Nothing is asked and no map is loaded until the reader agrees.
    private var note: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text(L("Harita nasıl oluşuyor?", "How the map is made", "Cómo se hace el mapa")).font(Fonts.serif(24))
                Text(L("Papyrio kitapta geçen yer adlarını bu telefonda bulur. Nerede olduklarını öğrenmek için yalnızca bu adları internette Wikidata ve OpenStreetMap’e sorar.",
                       "Papyrio finds the place names in the book on this phone. To learn where they are, it looks up only these names on the internet, at Wikidata and OpenStreetMap.", "Papyrio busca en este teléfono los nombres de lugar del libro. Para saber dónde están, consulta en internet, en Wikidata y OpenStreetMap, solo esos nombres."))
                Text(L("Kitabın metni telefondan çıkmaz.", "The text of the book never leaves the phone.", "El texto del libro nunca sale del teléfono."))
                Text(L("Arama birkaç dakika sürer, bu sırada okumaya devam edebilirsin. Harita görüntüsü OpenFreeMap’ten gelir.", "The search takes a few minutes; you can keep reading meanwhile. The map itself comes from OpenFreeMap.", "La búsqueda tarda unos minutos; mientras tanto puedes seguir leyendo. El mapa procede de OpenFreeMap.")).font(.subheadline).foregroundColor(Ink.soft)
                Button { act("mapAllow") } label: { Text(L("Yerleri ara", "Find the places", "Buscar los lugares")).font(.headline).foregroundColor(Ink.paper).frame(maxWidth: .infinity).frame(height: 50).background(Capsule().fill(Ink.accent)) }.padding(.top, 8)
                Button { dismiss() } label: { Text(L("Vazgeç", "Cancel", "Cancelar")).frame(maxWidth: .infinity).frame(height: 44) }.foregroundColor(Ink.accent)
            }.padding(24)
        }
    }

    private func map(_ s: MapState) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Text(status(s)).font(.footnote).foregroundColor(Ink.soft).frame(maxWidth: .infinity, alignment: .leading).accessibilityIdentifier("mapStatus")
                if s.part < 0 && s.state == "offline" { Button(L("Yeniden dene", "Try again", "Intentar de nuevo")) { act("mapAgain") }.font(.footnote.weight(.semibold)).frame(height: 44) }
                Pill(label: L("Hepsini göster", "Show all", "Mostrar todo"), on: all) { all.toggle(); chosen = nil; fitted = -1; tick += 1 }
            }.padding(.horizontal, 16).padding(.bottom, 8)
            if s.part >= 0 { Bar(value: s.part) }
            ZStack(alignment: .bottom) {
                WebArea(web: page.web).accessibilityIdentifier("map").ignoresSafeArea(edges: .bottom)
                if page.failed {
                    message(L("Harita yüklenemedi. İnternet gelince yeniden dene. Yerler listede duruyor.", "The map couldn’t be loaded. Try again when you’re online. The places are in the list.", "No se pudo cargar el mapa. Inténtalo de nuevo cuando tengas conexión. Los lugares están en la lista.")) { Button(L("Yeniden dene", "Try again", "Intentar de nuevo")) { page.again() }.frame(height: 44) }
                } else if s.state == "done" && s.part < 0 && s.places.isEmpty {
                    message(L("Okuduğun yere kadar bir yer geçmedi. Okudukça burada açılacak.", "No place has been named so far. They will appear here as you read.", "Todavía no se ha nombrado ningún lugar. Se irán mostrando aquí a medida que leas.")) { EmptyView() }
                }
                if let e = picking { pickBar(e) } else if let p = place { card(p) }
                if let r = removed { undo(r) } else if let n = later { hidden(n) }
            }
        }
        .onAppear {
            let dark = scheme == .dark, t = UITraitCollection(userInterfaceStyle: dark ? .dark : .light)
            func hex(_ c: Color) -> String { var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0; UIColor(c).resolvedColor(with: t).getRed(&r, green: &g, blue: &b, alpha: nil); return String(format: "#%02X%02X%02X", Int(r * 255 + 0.5), Int(g * 255 + 0.5), Int(b * 255 + 0.5)) }
            page.setup = "{dark:\(dark),warm:false,colors:{paper:'\(hex(Ink.paper))',ink:'\(hex(Ink.text))',accent:'\(hex(Ink.accent))'}}"
            page.open()
            draw()
        }
    }
    private func status(_ s: MapState) -> String {
        let n = s.places.count
        if s.part >= 0 { return L("Yerler aranıyor… %\(Int(s.part * 100))", "Looking for places… \(Int(s.part * 100))%", "Buscando lugares… \(Int(s.part * 100)) %") }
        if s.state == "offline" { return L("Bazı yerler sorulamadı", "Some places couldn’t be looked up", "Algunos lugares no se pudieron consultar") }
        let e = "\(n) \(n == 1 ? "place" : "places")"
        return all ? L("Kitabın tamamı: \(n) yer", "The whole book: \(e)", "Todo el libro: \(e)") : L("Okuduğun yere kadar: \(n) yer", "As far as you’ve read: \(e)", "Hasta donde has leído: \(e)")
    }
    private func message<B: View>(_ t: String, @ViewBuilder _ more: () -> B) -> some View {
        VStack(spacing: 8) { Text(t).font(.subheadline).multilineTextAlignment(.center); more() }.padding(20).background(RoundedRectangle(cornerRadius: 18).fill(Ink.card)).shadow(color: .black.opacity(0.15), radius: 6).padding(32).frame(maxHeight: .infinity)
    }
    private func panel<C: View>(@ViewBuilder _ content: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 6, content: content).frame(maxWidth: 520, alignment: .leading).padding(.horizontal, 18).padding(.vertical, 12)
            .background(RoundedRectangle(cornerRadius: 20).fill(Ink.paper)).shadow(color: .black.opacity(0.2), radius: 8).padding(.horizontal, 10).padding(.bottom, 26)
    }
    private func card(_ p: MapPlace) -> some View {
        panel {
            HStack { Text(p.name).font(Fonts.serif(20)).lineLimit(2).accessibilityIdentifier("placeName"); Spacer(); icon("xmark", L("Kapat", "Close", "Cerrar")) { select(nil) } }
            Text([p.kind, p.doubt, p.count > 1 ? L("\(p.count) kez geçti", "named \(p.count) times", "nombrado \(p.count) veces") : nil].compactMap { $0 }.joined(separator: " · ")).font(.footnote).foregroundColor(Ink.soft)
            if !p.chapter.isEmpty { Text(p.chapter).font(.subheadline.weight(.semibold)).lineLimit(1).padding(.top, 4) }
            if !p.sentence.isEmpty { Text(p.sentence).font(.subheadline.italic()).lineLimit(5) }
            HStack(spacing: 0) {
                Button { dismiss(); reader.bars = false; reader.jump(p.location) } label: { Text(L("Sayfaya git", "Go to the page", "Ir a la página")).font(.headline).frame(height: 44) }.foregroundColor(Ink.accent)
                Spacer()
                icon("mappin.and.ellipse", L("Yerini düzelt", "Correct the location", "Corregir la ubicación")) { editing = Edit(place: p.id, name: p.name, lat: p.lat, lon: p.lon) }
                icon("trash", L("Yeri sil", "Remove the place", "Quitar el lugar")) { select(nil); act("mapHide", p.id); removed = p }
            }
        }.accessibilityElement(children: .contain).accessibilityIdentifier("placeCard")
    }
    private func pickBar(_ e: Edit) -> some View {
        panel {
            Text(L("Haritayı kaydır, artı işareti \(e.name) için doğru yere gelsin.", "Move the map until the cross is on the right spot for \(e.name).", "Mueve el mapa hasta que la cruz quede en el punto correcto de \(e.name).")).font(.subheadline)
            HStack {
                Button(L("Vazgeç", "Cancel", "Cancelar")) { stopPick() }.frame(height: 44)
                Spacer()
                Button { Task { if let c = await page.center() { stopPick(); save(e.place, ["name": e.name, "lat": c.0, "lon": c.1]) } } } label: { Text(L("Buraya koy", "Put it here", "Ponerlo aquí")).font(.headline).frame(height: 44) }
            }.foregroundColor(Ink.accent)
        }
    }
    private func hidden(_ name: String) -> some View {
        Text(L("\(name) eklendi. Kitapta geçtiği yere gelince haritada görünecek.", "\(name) was added. It will appear on the map when you reach it in the book.", "Se añadió \(name). Aparecerá en el mapa cuando llegues a él en el libro.")).font(.subheadline).frame(maxWidth: .infinity, alignment: .leading).accessibilityIdentifier("placeLater")
            .padding(.horizontal, 18).padding(.vertical, 14).foregroundColor(Ink.paper).background(RoundedRectangle(cornerRadius: 16).fill(Ink.text)).padding(.horizontal, 12).padding(.bottom, 26)
            .task(id: name) { try? await Task.sleep(nanoseconds: 6_000_000_000); if !Task.isCancelled { later = nil } }
    }
    private func undo(_ p: MapPlace) -> some View {
        HStack { Text(L("\(p.name) silindi", "\(p.name) removed", "eliminados: \(p.name)")); Spacer(); Button(L("Geri al", "Undo", "Deshacer")) { act("mapRestore", p.id); removed = nil }.font(.headline).frame(height: 44) }
            .padding(.horizontal, 18).foregroundColor(Ink.paper).background(RoundedRectangle(cornerRadius: 16).fill(Ink.text)).padding(.horizontal, 12).padding(.bottom, 26)
            .task(id: p.id) { try? await Task.sleep(nanoseconds: 6_000_000_000); if !Task.isCancelled { removed = nil } }
    }
    private var list: some View {
        NavigationView {
            List {
                if places.isEmpty { Text(L("Henüz yer yok", "No places yet", "Todavía no hay lugares")).foregroundColor(Ink.soft).listRowBackground(Color.clear) }
                ForEach(places) { p in
                    Button { listing = false; select(p.id) } label: {
                        VStack(alignment: .leading, spacing: 3) { Text(p.name).foregroundColor(Ink.text); Text([p.kind, p.doubt, p.chapter.isEmpty ? nil : p.chapter].compactMap { $0 }.joined(separator: " · ")).font(.caption).foregroundColor(Ink.soft) }
                    }.listRowBackground(Color.clear).accessibilityIdentifier("place-" + p.name)
                }
            }.listStyle(.plain).modifier(PaperList()).navigationTitle(L("Yerler", "Places", "Lugares")).navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("Kapat", "Close", "Cerrar")) { listing = false } } }
        }.navigationViewStyle(.stack)
    }

    // MARK: the page and the core

    private static func json(_ o: Any) -> String { (try? JSONSerialization.data(withJSONObject: o)).flatMap { String(data: $0, encoding: .utf8) } ?? "[]" }

    private func draw() {
        guard state?.note == false else { return }
        let points: [[String: Any]] = places.compactMap { p in guard let a = p.lat, let o = p.lon else { return nil }; return ["id": p.id, "name": p.name, "lat": a, "lon": o, "sure": p.status == "SURE", "count": p.count] }
        let key = "\(all)" + places.map { "\($0.id)\($0.name)\($0.lat ?? 999)\($0.lon ?? 999)\($0.status)\($0.count)" }.joined()
        guard key != drawn else { return }
        drawn = key
        // the view moves only when places come or the choice between read and whole book changes, never because one was corrected
        let refit = !points.isEmpty && (fitted < 0 || abs(points.count - fitted) > 1)
        page.run("PM.places(\(Self.json(points)), \(refit), \(all))")
        if !points.isEmpty { fitted = points.count }
    }
    private func select(_ id: String?) {
        chosen = id
        if id != page.touched { page.touched = id }
        page.run("PM.select(\(id.map { Self.json([$0]) + "[0]" } ?? "0"), \(places.first { $0.id == id }?.lat != nil))")
    }
    private func act(_ name: String, _ args: Any...) {
        Task {
            switch args.count { case 0: try? await Core.shared.run(name, token); default: try? await Core.shared.run(name, token, args[0]) }
            tick += 1
        }
    }
    private func startPick(_ e: Edit) {
        select(nil); picking = e
        if let a = e.lat, let o = e.lon { page.run("PM.pick(true, \(a), \(o))") } else { page.run("PM.pick(true)") }
    }
    private func stopPick() { picking = nil; page.run("PM.pick(false)") }
    private func save(_ id: String, _ o: [String: Any]) {
        Task {
            let new = try? await Core.shared.find(String.self, "mapPut", token, id, o, reader.position?.location ?? "0:0")
            if let s = try? await Core.shared.find(MapState.self, "mapView", token, all) { state = s; draw() }
            // the book names it only further on: it is kept, and shown when the reader gets there
            if let n = new, !places.contains(where: { $0.id == n }) { later = o["name"] as? String; select(nil) } else { select(new) }
        }
    }
}

/// A name, what the map services know under it, and the way to a spot chosen by hand.
private struct PlaceEditor: View {
    let edit: BookMapScreen.Edit
    let near: MapPlace?
    let pick: (String) -> Void
    let save: ([String: Any]) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var ask = ""
    @State private var found: [MapFound]?
    @State private var busy = false
    @State private var offline = false
    private var new: Bool { edit.place.isEmpty }
    private var clean: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        NavigationView {
            List {
                Section { TextField(L("Kitaptaki adı", "Name in the book", "Nombre en el libro"), text: $name).submitLabel(.search).autocorrectionDisabled().onSubmit(search).accessibilityIdentifier("placeField") } header: { Text(L("Kitaptaki adı", "Name in the book", "Nombre en el libro")) }
                if !new { Section { TextField(L("Aranacak ad", "Name to search for", "Nombre que se busca"), text: $ask).submitLabel(.search).autocorrectionDisabled().onSubmit(search) } header: { Text(L("Aranacak ad", "Name to search for", "Nombre que se busca")) } }
                Section {
                    Button(busy ? L("Aranıyor…", "Searching…", "Buscando…") : L("Ara", "Search", "Buscar")) { search() }.disabled(busy || clean.count < 2)
                    Button(L("Haritadan seç", "Choose on the map", "Elegir en el mapa")) { let n = clean; dismiss(); pick(n) }.disabled(clean.count < 2)
                }
                if offline { Text(L("İnternet bağlantısı yok", "No internet connection", "Sin conexión a internet")).foregroundColor(Ink.soft) }
                if let f = found {
                    if f.isEmpty { Text(L("Bu adla bir yer bulunamadı", "No place found under this name", "No se encontró ningún lugar con este nombre")).foregroundColor(Ink.soft) }
                    ForEach(f) { o in
                        Button {
                            var v: [String: Any] = ["name": clean.isEmpty ? o.name : clean, "lat": o.lat, "lon": o.lon, "about": o.detail]
                            if o.kind != "PLACE" { v["kind"] = o.kind }
                            dismiss(); save(v)
                        } label: { VStack(alignment: .leading, spacing: 3) { Text(o.name).foregroundColor(Ink.text); Text(o.about).font(.caption).foregroundColor(Ink.soft) } }
                    }
                }
            }.modifier(PaperList()).navigationTitle(new ? L("Yer ekle", "Add a place", "Añadir un lugar") : L("Yerini düzelt", "Correct the location", "Corregir la ubicación")).navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("Vazgeç", "Cancel", "Cancelar")) { dismiss() } } }
        }.navigationViewStyle(.stack).onAppear { name = edit.name; ask = edit.name }
    }
    private func search() {
        let q = new ? clean : ask.trimmingCharacters(in: .whitespacesAndNewlines)
        guard q.count > 1, !busy else { return }
        busy = true; offline = false
        let spot: Any = near.flatMap { p in p.lat.flatMap { a in p.lon.map { [a, $0] as Any } } } ?? NSNull()
        Task {
            do { found = try await Core.shared.get([MapFound].self, "mapLook", q, spot) } catch { found = nil; offline = true }
            busy = false
        }
    }
}
