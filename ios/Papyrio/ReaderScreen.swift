import SafariServices
import SwiftUI

let highlightColors = ["#FFD54F", "#81C784", "#64B5F6", "#F48FB1"]

/// Opens a book and shows it once the core has read it.
struct ReaderScreen: View {
    @EnvironmentObject var store: Store
    let bookId: Int
    @State private var reader: Reader?
    @State private var error: String?

    var body: some View {
        ZStack {
            Color(hex: store.settings?.reader.reader.palette.background ?? "#FFFFFF").ignoresSafeArea()
            if let r = reader { ReaderBody(reader: r, speech: r.speech) { close() } }
            else if let e = error {
                VStack(spacing: 16) { Text(L("Kitap açılamadı", "The book couldn't be opened", "No se pudo abrir el libro")).font(Fonts.serif(21)); Text(e).multilineTextAlignment(.center); Button(L("Kitaplığa dön", "Back to library", "Volver a la biblioteca")) { close() }.frame(height: 44) }.padding(32)
            } else { ProgressView() }
        }
        .statusBar(hidden: true)
        .task { await open() }
        .onDisappear { reader?.close() }
    }

    private func open() async {
        guard reader == nil, let config = store.settings?.reader else { return }
        do {
            let info = try await Core.shared.get(OpenedBook.self, "openBook", bookId)
            reader = try Reader(info: info, store: store, config: config)
            Task { await store.sync(quiet: true, atMostEvery: 15) }
            // the hidden back end was restarted by the system: open the book again where it was
            Core.shared.onReset = { reader?.save(); reader?.close(); reader = nil; Task { await store.refresh(); await open() } }
        } catch { self.error = error.localizedDescription }
    }
    private func close() {
        Core.shared.onReset = nil
        reader?.close()
        store.openBook = nil
        Task { await store.refresh(); await store.sync(quiet: true) }
    }
}

private struct PageArea: UIViewRepresentable {
    let view: UIView
    func makeUIView(context: Context) -> UIView { view }
    func updateUIView(_ v: UIView, context: Context) {}
}
struct SafariView: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> SFSafariViewController { SFSafariViewController(url: url) }
    func updateUIViewController(_ c: SFSafariViewController, context: Context) {}
}
extension URL: Identifiable { public var id: String { absoluteString } }

private struct ReaderBody: View {
    @EnvironmentObject var store: Store
    @ObservedObject var reader: Reader
    @ObservedObject var speech: Speech
    let close: () -> Void
    @Environment(\.scenePhase) private var phase
    @State private var sheet: Panel?
    @State private var seeking: Double?
    @State private var share: SharedItem?
    @State private var word: Word?
    @State private var brightness: CGFloat?
    @State private var fresh = false
    @State private var map = false
    enum Panel: String, Identifiable { case contents, search, look, speech; var id: String { rawValue } }
    struct Word: Identifiable { let text: String; let bookId: Int; var id: String { text } }

    private var r: ReaderSettings { reader.config.reader }
    private var ink: Color { Color(hex: r.palette.text) }
    private var paper: Color { Color(hex: r.palette.background) }

    var body: some View {
        GeometryReader { g in
            ZStack {
                VStack(spacing: 0) {
                    PageArea(view: reader.engine.view).accessibilityIdentifier("page")
                    footer
                }
                // the strip beside the camera, above the page
                VStack(spacing: 0) { Color.clear.contentShape(Rectangle()).frame(height: g.safeAreaInsets.top).onTapGesture { reader.tap(0.5, 0) }; Spacer(minLength: 0) }.ignoresSafeArea(edges: .top).accessibilityHidden(true)
                if let s = reader.selection { selectionBar(s, g.size) }
                VStack(spacing: 0) {
                    if reader.bars { top(g.safeAreaInsets.top).transition(.move(edge: .top).combined(with: .opacity)) }
                    Spacer()
                    if let o = reader.origin, reader.bars || fresh { back(o) }
                    if let e = reader.elsewhere { elsewhere(e) }
                    if speech.state != .idle { speechBar }
                    if let f = reader.footnote { note(f) }
                    if reader.bars { bottom.transition(.move(edge: .bottom).combined(with: .opacity)) }
                }
            }
        }
        .sheet(item: $sheet, onDismiss: { }) { p in
            Group {
                switch p {
                case .contents: ContentsPanel(reader: reader)
                case .search: SearchPanel(reader: reader)
                case .look: LookPanel(reader: reader)
                case .speech: SpeechPanel(speech: speech, language: reader.info.language)
                }
            }.environmentObject(store).tint(Ink.accent).modifier(HalfSheet(tall: p == .contents || p == .search))
        }
        .sheet(item: $reader.editing) { h in NotePanel(reader: reader, highlight: h).tint(Ink.accent).modifier(HalfSheet()) }
        .sheet(item: $word) { w in DictionaryPanel(text: w.text, bookId: w.bookId, language: reader.info.language).environmentObject(store).tint(Ink.accent).modifier(HalfSheet()) }
        .fullScreenCover(isPresented: $map) { BookMapScreen(reader: reader) }
        .sheet(item: $share) { ShareSheet(items: $0.items) }
        .sheet(item: $reader.link) { u in if ["http", "https"].contains(u.scheme?.lowercased() ?? "") { SafariView(url: u).ignoresSafeArea() } else { Text(u.absoluteString).padding() } }
        .onAppear { UIApplication.shared.isIdleTimerDisabled = r.keepScreenOn }
        .onChange(of: r.keepScreenOn) { UIApplication.shared.isIdleTimerDisabled = $0 }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
        .onChange(of: store.syncing) { running in if !running { Task { await reader.lookElsewhere() } } }
        .onChange(of: phase) { p in if p == .active { reader.resume() } else if p == .background { reader.pause() } }
        // the way back is offered for a moment and afterwards only together with the bars
        .task(id: reader.origin) { fresh = reader.origin != nil; try? await Task.sleep(nanoseconds: 6_000_000_000); if !Task.isCancelled { withAnimation { fresh = false } } }
    }

    // MARK: footer

    private var footer: some View {
        VStack(spacing: 0) {
            if r.showNavBar {
                TimelineView(.periodic(from: .now, by: 20)) { t in
                    ZStack {
                        HStack {
                            if r.showBattery { Text(battery) }
                            Spacer()
                            if r.showTime { Text(t.date, format: .dateTime.hour(.twoDigits(amPM: .omitted)).minute(.twoDigits)) }
                        }
                        Text(indicator).accessibilityIdentifier("indicator")
                    }.font(.system(size: min(max(r.navBarHeight * 0.5, 11), 15)).monospacedDigit()).foregroundColor(r.navTextColor.isEmpty ? ink.opacity(0.75) : Color(hex: r.navTextColor)).lineLimit(1).padding(.horizontal, 20)
                }.frame(height: max(r.navBarHeight, 18))
            }
            if r.showProgress {
                GeometryReader { g in
                    ZStack(alignment: .leading) {
                        ink.opacity(0.14)
                        Color(hex: r.progressColor).frame(width: g.size.width * (reader.position?.progress ?? 0))
                    }
                }.frame(height: r.progressHeight).accessibilityHidden(true)
            }
        }
    }
    private var battery: String {
        UIDevice.current.isBatteryMonitoringEnabled = true
        let l = UIDevice.current.batteryLevel
        return l < 0 ? "" : L("%\(Int((l * 100).rounded())) pil", "\(Int((l * 100).rounded()))% battery", "\(Int((l * 100).rounded())) % de batería")
    }
    private var indicator: String {
        guard let p = reader.position else { return "" }
        let pages = "\(p.page) / \(p.approx ? "~" : "")\(p.total)", percent = L("%\(Int(p.progress * 100))", "\(Int(p.progress * 100))%", "\(Int(p.progress * 100)) %")
        switch r.indicator {
        case "PERCENT": return r.showPageNumbers ? "\(percent) · \(pages)" : percent
        case "CHAPTERS": return L("Bölüm \(p.unit + 1) / \(p.units) · \(percent)", "Chapter \(p.unit + 1) / \(p.units) · \(percent)", "Capítulo \(p.unit + 1) / \(p.units) · \(percent)")
        default: return r.showPageNumbers ? "\(pages) · \(percent)" : percent
        }
    }

    // MARK: bars

    private func icon(_ name: String, _ label: String, _ on: Bool = false, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: name).font(.system(size: 19, weight: .medium)).foregroundColor(on ? Ink.accent : Ink.text).frame(width: 46, height: 46).contentShape(Rectangle()) }.accessibilityLabel(label)
    }
    private func top(_ inset: CGFloat) -> some View {
        HStack(spacing: 0) {
            icon("chevron.left", L("Kitaplığa dön", "Back to library", "Volver a la biblioteca"), false, close)
            Text(reader.info.title).font(Fonts.serif(16, .headline)).foregroundColor(Ink.text).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
            if reader.info.type == "EPUB" { icon("map", L("Harita", "Map", "Mapa")) { speech.stop(); map = true } }
            icon("magnifyingglass", L("Kitapta ara", "Search in book", "Buscar en el libro")) { sheet = .search }
            icon(reader.currentBookmark == nil ? "bookmark" : "bookmark.fill", reader.currentBookmark == nil ? L("Yer imi ekle", "Add bookmark", "Añadir marcador") : L("Yer imini kaldır", "Remove bookmark", "Quitar marcador"), reader.currentBookmark != nil) { Task { await reader.toggleBookmark() } }
        }.padding(.horizontal, 6).padding(.vertical, 4).background(Ink.paper.ignoresSafeArea(edges: .top).shadow(color: .black.opacity(0.14), radius: 6))
    }
    private var bottom: some View {
        VStack(spacing: 6) {
            Text(seeking.map { L("%\(Int($0 * 100))", "\(Int($0 * 100))%", "\(Int($0 * 100)) %") } ?? (reader.position?.title ?? "")).font(.footnote).foregroundColor(Ink.soft).lineLimit(1)
            Slider(value: Binding(get: { seeking ?? reader.position?.progress ?? 0 }, set: { seeking = $0 }), in: 0...1) { editing in
                if !editing, let s = seeking { reader.origin = reader.position?.location; reader.engine.seek(s); seeking = nil }
            }.accessibilityLabel(L("Kitaptaki konum", "Position in the book", "Posición en el libro"))
            HStack {
                icon("list.bullet", L("İçindekiler ve notlar", "Contents and notes", "Índice y notas")) { sheet = .contents }
                Spacer()
                icon("sun.max", L("Parlaklık", "Brightness", "Brillo"), brightness != nil) { withAnimation { brightness = brightness == nil ? UIScreen.main.brightness : nil } }
                Spacer()
                icon("speaker.wave.2", L("Sesli oku", "Read aloud", "Leer en voz alta"), speech.state != .idle) { if speech.state == .idle { withAnimation { reader.bars = false }; speech.start() } else { sheet = .speech } }
                Spacer()
                icon("textformat.size", L("Görünüm", "Appearance", "Apariencia")) { sheet = .look }
            }
            if let b = brightness {
                HStack { Image(systemName: "sun.min"); Slider(value: Binding(get: { b }, set: { brightness = $0; UIScreen.main.brightness = $0 }), in: 0...1).accessibilityLabel(L("Ekran parlaklığı", "Screen brightness", "Brillo de la pantalla")); Image(systemName: "sun.max") }.foregroundColor(Ink.soft)
            }
        }.padding(.horizontal, 20).padding(.top, 12).padding(.bottom, 4).background(Ink.paper.ignoresSafeArea(edges: .bottom).shadow(color: .black.opacity(0.14), radius: 6))
    }
    private func back(_ o: String) -> some View {
        HStack(spacing: 0) {
            Button { reader.origin = nil; reader.engine.go(o) } label: { Label(L("Önceki yere dön", "Back to where I was", "Volver adonde estaba"), systemImage: "arrow.uturn.left").font(.subheadline.weight(.medium)).padding(.leading, 16).frame(height: 44) }
            Button { reader.origin = nil } label: { Image(systemName: "xmark").font(.footnote).frame(width: 44, height: 44) }.accessibilityLabel(L("Kapat", "Close", "Cerrar"))
        }.foregroundColor(Ink.text).background(Capsule().fill(Ink.card)).shadow(color: .black.opacity(0.15), radius: 5).padding(.bottom, 30)
    }
    private func elsewhere(_ e: Elsewhere) -> some View {
        let p = Int(e.progress * 100)
        return HStack(spacing: 0) {
            Button { reader.leaveElsewhere(go: true) } label: { Label(L("Diğer cihazda kaldığın yer: %\(p) · git", "Your place on another device: \(p)% · go", "Tu posición en otro dispositivo: \(p) % · ir"), systemImage: "arrow.triangle.2.circlepath").font(.subheadline.weight(.medium)).padding(.leading, 16).frame(height: 44) }
            Button { reader.leaveElsewhere(go: false) } label: { Image(systemName: "xmark").font(.footnote).frame(width: 44, height: 44) }.accessibilityLabel(L("Burada kal", "Stay here", "Quedarme aquí"))
        }.foregroundColor(Ink.text).background(Capsule().fill(Ink.card)).shadow(color: .black.opacity(0.15), radius: 5).padding(.bottom, 30)
    }
    private var speechBar: some View {
        HStack(spacing: 4) {
            icon("backward.end", L("Önceki cümle", "Previous sentence", "Frase anterior")) { speech.skip(-1) }
            icon(speech.state == .speaking ? "pause.fill" : "play.fill", speech.state == .speaking ? L("Duraklat", "Pause", "Pausar") : L("Sürdür", "Resume", "Reanudar")) { speech.toggle() }
            icon("forward.end", L("Sonraki cümle", "Next sentence", "Frase siguiente")) { speech.skip(1) }
            icon("slider.horizontal.3", L("Ses ayarları", "Voice settings", "Ajustes de voz")) { sheet = .speech }
            icon("xmark", L("Sesli okumayı bitir", "Stop reading aloud", "Detener la lectura en voz alta")) { speech.stop() }
        }.padding(.horizontal, 8).background(Capsule().fill(Ink.card)).shadow(color: .black.opacity(0.18), radius: 6).padding(.bottom, 34)
    }
    private func note(_ f: Footnote) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack { Text(L("Dipnot", "Footnote", "Nota al pie")).font(.headline); Spacer(); icon("xmark", L("Kapat", "Close", "Cerrar")) { reader.footnote = nil } }
            NoteText(text: f.text, size: min(max(r.fontSize - 2, 14), 24))
            if let go = f.go { Button(L("Notun yerine git", "Go to the note", "Ir a la nota"), action: go).font(.subheadline.weight(.medium)).foregroundColor(Ink.accent).frame(height: 44) }
        }.foregroundColor(Ink.text).padding(16).background(RoundedRectangle(cornerRadius: 20).fill(Ink.card)).shadow(color: .black.opacity(0.18), radius: 8).frame(maxWidth: 640).padding(12).padding(.bottom, 20)
            .transition(.move(edge: .bottom).combined(with: .opacity)).accessibilityElement(children: .contain).accessibilityIdentifier("footnote")
    }

    // MARK: selection

    private func selectionBar(_ s: Selected, _ size: CGSize) -> some View {
        let area = size.height - r.navBarHeight, above = s.top * area - 74, y = above > 60 ? above : min(s.bottom * area + 74, size.height - 90)
        return SelectionBar(text: s.text, dict: store.settings?.iosDict ?? L("en-tr", "en-en", "en-es"),
            color: { c in Task { await reader.highlight(c) } },
            note: { Task { await reader.highlight(highlightColors[0]); if let h = reader.highlights.max(by: { $0.createdAt < $1.createdAt }) { reader.editing = h } } },
            copy: { UIPasteboard.general.string = s.text; reader.engine.clearSelection(); reader.selection = nil; store.say(L("Kopyalandı", "Copied", "Copiado")) },
            translate: { word = Word(text: s.text.replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces), bookId: reader.id); reader.engine.clearSelection(); reader.selection = nil },
            share: { share = SharedItem(items: ["“\(s.text.trimmingCharacters(in: .whitespacesAndNewlines))”\n\n— " + [reader.info.title, reader.info.author].filter { !$0.isEmpty }.joined(separator: ", ")]) },
            speak: reader.info.type == "PDF" ? nil : { reader.engine.clearSelection(); reader.selection = nil; speech.start(from: s.start) })
            .position(x: size.width / 2, y: y)
    }
}

/// The words of a note; long ones scroll.
private struct NoteText: View {
    let text: String, size: Double
    @State private var height: CGFloat = 60
    var body: some View {
        ScrollView {
            Text(text).font(Fonts.sample("Literata", size)).lineSpacing(4).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading).fixedSize(horizontal: false, vertical: true)
                .background(GeometryReader { g in Color.clear.onAppear { height = g.size.height }.onChange(of: g.size.height) { height = $0 } }).accessibilityIdentifier("footnoteText")
        }.frame(height: min(height, 260))
    }
}

/// Colours, note, copy, dictionary, share and read aloud for the selected words; a short meaning appears by itself.
private struct SelectionBar: View {
    let text: String, dict: String
    let color: (String) -> Void
    let note: () -> Void, copy: () -> Void, translate: () -> Void, share: () -> Void
    let speak: (() -> Void)?
    @State private var meaning: String?

    private func b(_ i: String, _ l: String, _ a: @escaping () -> Void) -> some View { Button(action: a) { Image(systemName: i).font(.system(size: 17, weight: .medium)).frame(width: 42, height: 44).contentShape(Rectangle()) }.accessibilityLabel(l) }
    var body: some View {
        VStack(spacing: 0) {
            if let m = meaning { Button(action: translate) { Text(m).font(.subheadline.weight(.medium)).lineLimit(2).multilineTextAlignment(.center).frame(idealWidth: 290, maxWidth: 290).padding(.horizontal, 14).padding(.top, 10) } }
            HStack(spacing: 2) {
                ForEach(Array(zip(highlightColors, [L("Sarı", "Yellow", "Amarillo"), L("Yeşil", "Green", "Verde"), L("Mavi", "Blue", "Azul"), L("Pembe", "Pink", "Rosa")])), id: \.0) { c, n in
                    Button { color(c) } label: { Circle().fill(Color(hex: c)).frame(width: 26, height: 26).frame(width: 38, height: 44) }.accessibilityLabel(L("\(n) vurgula", "Highlight in \(n.lowercased())", "Resaltar en \(n.lowercased())"))
                }
                b("square.and.pencil", L("Not ekle", "Add note", "Añadir nota"), note)
                b("character.book.closed", L("Çevir", "Translate", "Traducir"), translate)
                Menu {
                    Button(action: copy) { Label(L("Kopyala", "Copy", "Copiar"), systemImage: "doc.on.doc") }
                    Button(action: share) { Label(L("Alıntıyı paylaş", "Share quote", "Compartir cita"), systemImage: "square.and.arrow.up") }
                    if let s = speak { Button(action: s) { Label(L("Buradan sesli oku", "Read aloud from here", "Leer en voz alta desde aquí"), systemImage: "speaker.wave.2") } }
                } label: { Image(systemName: "ellipsis").font(.system(size: 17, weight: .medium)).frame(width: 42, height: 44) }.accessibilityLabel(L("Diğer", "More", "Más"))
            }.padding(.horizontal, 8)
        }
        .foregroundColor(Ink.text).background(RoundedRectangle(cornerRadius: 22).fill(Ink.card)).shadow(color: .black.opacity(0.22), radius: 8).fixedSize(horizontal: true, vertical: true).frame(maxWidth: 350)
        .task(id: text) {
            meaning = nil
            guard text.count <= 60 else { return }
            try? await Task.sleep(nanoseconds: 250_000_000)
            if !Task.isCancelled, let e = try? await Core.shared.find(DictEntry.self, "dictLookup", text, dict) { meaning = e.short }
        }
    }
}
