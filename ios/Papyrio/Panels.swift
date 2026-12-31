import AVFoundation
import SwiftUI

struct ContentsPanel: View {
    @ObservedObject var reader: Reader
    @Environment(\.dismiss) private var dismiss
    @State private var tab = 0
    private func go(_ l: String) { reader.jump(l); reader.bars = false; dismiss() }

    var body: some View {
        NavigationView {
            VStack(spacing: 0) {
                Picker("", selection: $tab) { Text(L("İçindekiler", "Contents", "Índice")).tag(0); Text(L("Yer imleri", "Bookmarks", "Marcadores")).tag(1); Text(L("Notlar", "Notes", "Notas")).tag(2) }.pickerStyle(.segmented).padding(.horizontal, 20).padding(.vertical, 10)
                switch tab {
                case 0: contents
                case 1: marks
                default: notes
                }
            }
            .background(Ink.paper.ignoresSafeArea()).navigationTitle(reader.info.title).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("Kapat", "Close", "Cerrar")) { dismiss() } } }
        }.navigationViewStyle(.stack)
    }
    private func none(_ t: String) -> some View { Text(t).foregroundColor(Ink.soft).multilineTextAlignment(.center).padding(32).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top) }

    @ViewBuilder private var contents: some View {
        let toc = reader.engine.toc, now = toc.lastIndex { $0.title == reader.position?.title }
        if toc.isEmpty { none(L("Bu kitapta içindekiler tablosu yok.", "This book has no table of contents.", "Este libro no tiene índice.")) } else {
            ScrollViewReader { p in
                List(toc.indices, id: \.self) { i in
                    Button { go(toc[i].location) } label: { Text(toc[i].title).fontWeight(i == now ? .bold : .regular).foregroundColor(i == now ? Ink.accent : Ink.text).padding(.leading, CGFloat(toc[i].depth) * 16).frame(maxWidth: .infinity, alignment: .leading) }.listRowBackground(Color.clear).id(i)
                }.listStyle(.plain).modifier(PaperList()).onAppear { if let n = now { p.scrollTo(max(n - 2, 0), anchor: .top) } }
            }
        }
    }
    @ViewBuilder private var marks: some View {
        if reader.bookmarks.isEmpty { none(L("Henüz yer imi yok. Okurken sağ üstteki işarete dokun.", "No bookmarks yet. While reading, tap the bookmark at the top right.", "Todavía no hay marcadores. Al leer, toca el marcador de arriba a la derecha.")) } else {
            List {
                ForEach(reader.bookmarks) { b in Button { go(b.location) } label: { VStack(alignment: .leading, spacing: 3) { Text(b.title).lineLimit(2).foregroundColor(Ink.text); Text(dayText(b.createdAt)).font(.caption).foregroundColor(Ink.soft) } }.listRowBackground(Color.clear) }
                    .onDelete { s in let ids = s.map { reader.bookmarks[$0].id }; Task { for i in ids { try? await Core.shared.run("removeBookmark", i) }; await reader.reloadMarks() } }
            }.listStyle(.plain).modifier(PaperList())
        }
    }
    @ViewBuilder private var notes: some View {
        if reader.highlights.isEmpty { none(L("Metne uzun basıp seçerek vurgu ve not ekleyebilirsin.", "Press and hold text to select it, then highlight it or add a note.", "Mantén pulsado el texto para seleccionarlo y después resáltalo o añade una nota.")) } else {
            List {
                ForEach(reader.highlights) { h in
                    HStack(alignment: .top, spacing: 12) {
                        Circle().fill(Color(hex: h.color)).frame(width: 14, height: 14).padding(.top, 4)
                        Button { go(h.location.split(separator: "@").first.map(String.init) ?? h.location) } label: { VStack(alignment: .leading, spacing: 4) { Text(h.selectedText).lineLimit(3).foregroundColor(Ink.text); if h.hasNote { Text(h.note ?? "").font(.subheadline).foregroundColor(Ink.soft) } }.frame(maxWidth: .infinity, alignment: .leading) }.buttonStyle(.plain)
                        Button { dismiss(); DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { reader.editing = h } } label: { Image(systemName: "pencil").frame(width: 40, height: 40) }.buttonStyle(.plain).foregroundColor(Ink.accent).accessibilityLabel(L("Notu düzenle", "Edit note", "Editar nota"))
                    }.listRowBackground(Color.clear)
                }.onDelete { s in let ids = s.map { reader.highlights[$0].id }; Task { for i in ids { try? await Core.shared.run("removeHighlight", i) }; await reader.reloadMarks() } }
            }.listStyle(.plain).modifier(PaperList())
        }
    }
}

struct SearchPanel: View {
    @ObservedObject var reader: Reader
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var hits: [SearchHit]?
    @State private var running = false
    @FocusState private var focus: Bool

    var body: some View {
        NavigationView {
            List {
                HStack { Image(systemName: "magnifyingglass").foregroundColor(Ink.soft); TextField(L("Kitap içinde ara", "Search in book", "Buscar en el libro"), text: $query).focused($focus).submitLabel(.search).autocorrectionDisabled().onSubmit(run).accessibilityIdentifier("searchField"); if running { ProgressView() } }
                if let h = hits {
                    Text(h.isEmpty ? L("Sonuç bulunamadı", "No results", "Sin resultados") : L("\(h.count)\(h.count >= 500 ? "+" : "") sonuç", "\(h.count)\(h.count >= 500 ? "+" : "") \(h.count == 1 ? "result" : "results")", "\(h.count)\(h.count >= 500 ? "+" : "") \(h.count == 1 ? "resultado" : "resultados")")).font(.footnote).foregroundColor(Ink.soft)
                    ForEach(h) { x in
                        Button { reader.origin = reader.position?.location; reader.engine.show(x); reader.bars = false; dismiss() } label: {
                            VStack(alignment: .leading, spacing: 4) { (Text("…" + x.before) + Text(x.match).bold().foregroundColor(Ink.accent) + Text(x.after + "…")).foregroundColor(Ink.text); Text(x.label).font(.caption).foregroundColor(Ink.soft) }
                        }.listRowBackground(Color.clear).accessibilityIdentifier("hit")
                    }
                }
            }.listStyle(.plain).modifier(PaperList()).navigationTitle(L("Ara", "Search", "Buscar")).navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button(L("İşareti kaldır", "Clear mark", "Quitar la marca")) { reader.engine.show(nil); dismiss() } }
                    ToolbarItem(placement: .confirmationAction) { Button(L("Kapat", "Close", "Cerrar")) { dismiss() } }
                }
        }.navigationViewStyle(.stack).onAppear { DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { focus = true } }
    }
    private func run() {
        let q = query.trimmingCharacters(in: .whitespaces)
        guard !q.isEmpty, !running else { return }
        running = true
        Task { hits = await reader.engine.search(q); running = false }
    }
}

struct NotePanel: View {
    @ObservedObject var reader: Reader
    let highlight: Highlight
    @Environment(\.dismiss) private var dismiss
    @State private var text = ""
    @State private var color = ""
    @FocusState private var focus: Bool

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(highlight.selectedText).font(.subheadline).foregroundColor(Ink.soft).lineLimit(5)
                    HStack(spacing: 14) { ForEach(highlightColors, id: \.self) { c in Button { color = c } label: { Circle().fill(Color(hex: c)).frame(width: 32, height: 32).overlay(Circle().stroke(Ink.text, lineWidth: color == c ? 3 : 0)).frame(width: 44, height: 44) }.accessibilityLabel(L("Renk", "Color", "Color")).accessibilityAddTraits(color == c ? .isSelected : []) } }
                    TextEditor(text: $text).focused($focus).frame(minHeight: 120).padding(8).background(RoundedRectangle(cornerRadius: 14).stroke(Ink.line)).accessibilityLabel(L("Not", "Note", "Nota"))
                    Button(L("Vurguyu sil", "Delete highlight", "Eliminar resaltado"), role: .destructive) { act("removeHighlight", highlight.id) }.frame(height: 44)
                }.padding(20)
            }
            .background(Ink.paper.ignoresSafeArea()).navigationTitle(L("Vurgu ve not", "Highlight and note", "Resaltado y nota")).navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("Vazgeç", "Cancel", "Cancelar")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { Button(L("Kaydet", "Save", "Guardar")) { act("updateHighlight", highlight.id, ["note": text.trimmingCharacters(in: .whitespacesAndNewlines), "color": color]) } }
            }
        }.navigationViewStyle(.stack).onAppear { text = highlight.note ?? ""; color = highlight.color }
    }
    private func act(_ name: String, _ id: Int, _ patch: [String: Any]? = nil) {
        Task { if let p = patch { try? await Core.shared.run(name, id, p) } else { try? await Core.shared.run(name, id) }; await reader.reloadMarks(); dismiss() }
    }
}

/// The offline dictionary; looked-up words go into the vocabulary notebook.
struct DictionaryPanel: View {
    @EnvironmentObject var store: Store
    let text: String, bookId: Int, language: String
    @Environment(\.dismiss) private var dismiss
    @State private var entry: DictEntry?
    @State private var done = false
    @State private var saved = false
    @State private var web: URL?
    private var dict: String { store.settings?.iosDict ?? L("en-tr", "en-en", "en-es") }

    var body: some View {
        NavigationView {
            List {
                if !done { ProgressView().frame(maxWidth: .infinity) }
                else if let e = entry { Section { ForEach(e.lines.indices, id: \.self) { i in Text((e.lines.count > 1 ? "\(i + 1). " : "") + e.lines[i]).textSelection(.enabled) } } header: { if e.headword != text.lowercased() { Text(e.headword) } } }
                else { Text(L("Bu ifade çevrimdışı sözlükte yok. Google Çeviri’de bakabilirsin.", "This isn't in the offline dictionary. You can look it up in Google Translate.", "No está en el diccionario sin conexión. Puedes buscarlo en el Traductor de Google.")) }
                Section {
                    Picker(L("Sözlük", "Dictionary", "Diccionario"), selection: Binding(get: { dict }, set: { store.snap?.settings.iosDict = $0; store.set("iosDict", $0) })) { ForEach(store.snap?.dicts ?? []) { Text($0.label).tag($0.id) } }
                    Button(L("Google Çeviri’de aç", "Open in Google Translate", "Abrir en el Traductor de Google")) {
                        // into the phone's own language; a book already in it goes into English, an English one into Turkish
                        let own = String((Locale.preferredLanguages.first ?? "en").prefix(2)), target = !language.lowercased().hasPrefix(own) ? own : own == "en" ? "tr" : "en"
                        var c = URLComponents(string: "https://translate.google.com/")!
                        c.queryItems = [URLQueryItem(name: "sl", value: "auto"), URLQueryItem(name: "tl", value: target), URLQueryItem(name: "op", value: "translate"), URLQueryItem(name: "text", value: String(text.prefix(1500)))]
                        web = c.url
                    }
                } footer: { if saved { Text(L("Sözcük defterine eklendi.", "Added to your vocabulary notebook.", "Añadida a tu cuaderno de vocabulario.")) } }
            }
            .modifier(PaperList()).navigationTitle(text.count > 40 ? String(text.prefix(40)) + "…" : text).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("Tamam", "OK", "Aceptar")) { dismiss() } } }
            .sheet(item: $web) { SafariView(url: $0).ignoresSafeArea() }
        }.navigationViewStyle(.stack)
            .task(id: dict) {
                done = false
                entry = try? await Core.shared.find(DictEntry.self, "dictLookup", text, dict)
                done = true
                if !saved { saved = (try? await Core.shared.get(Bool.self, "vocabAdd", text, entry?.short ?? "", bookId)) ?? false }
            }
    }
}

struct SpeechPanel: View {
    @EnvironmentObject var store: Store
    let speech: Speech, language: String
    @Environment(\.dismiss) private var dismiss
    @State private var rate = 1.0

    var body: some View {
        let voices = Speech.voices(language.isEmpty ? L("tr", "en", "es") : String(language.prefix(2)))
        NavigationView {
            Form {
                Section(L("Hız", "Speed", "Velocidad")) {
                    HStack { Slider(value: $rate, in: 0.5...2.5, step: 0.1) { e in if !e { store.snap?.settings.speechRate = rate; store.set("speechRate", rate); speech.restart() } }.accessibilityLabel(L("Okuma hızı", "Reading speed", "Velocidad de lectura")); Text(String(format: "%.1f×", rate)).font(.body.monospacedDigit()) }
                }
                Section {
                    ForEach(voices, id: \.identifier) { v in
                        Button { store.snap?.settings.iosVoice = v.identifier; store.set("iosVoice", v.identifier); speech.restart() } label: { HStack { Text(v.name).foregroundColor(Ink.text); if v.quality != .default { Text(L("Gelişmiş", "Enhanced", "Mejorada")).font(.caption).foregroundColor(Ink.soft) }; Spacer(); if store.settings?.iosVoice == v.identifier { Image(systemName: "checkmark") } } }
                    }
                } header: { Text(L("Ses", "Voice", "Voz")) } footer: { Text(L("Daha doğal sesleri iPhone’da Ayarlar ▸ Erişilebilirlik ▸ Sesli İçerik ▸ Sesler bölümünden indirebilirsin.", "You can download more natural voices on your iPhone in Settings ▸ Accessibility ▸ Spoken Content ▸ Voices.", "Puedes descargar voces más naturales en tu iPhone, en Ajustes ▸ Accesibilidad ▸ Contenido leído ▸ Voces.")) }
            }.modifier(PaperList()).navigationTitle(L("Sesli okuma", "Read aloud", "Leer en voz alta")).navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("Bitti", "Done", "Listo")) { dismiss() } } }
        }.navigationViewStyle(.stack).onAppear { rate = store.settings?.speechRate ?? 1 }
    }
}

// MARK: - look

private struct ThemeSwatches: View {
    @Binding var r: ReaderSettings
    var body: some View {
        HStack(spacing: 10) {
            ForEach([("DAY", L("Gündüz", "Day", "Día")), ("SEPIA", L("Sepya", "Sepia", "Sepia")), ("NIGHT", L("Gece", "Night", "Noche"))], id: \.0) { t, name in
                let p = r.palette(t)
                Button { r.theme = t } label: {
                    VStack(spacing: 2) { Text("Aa").font(Fonts.serif(18)); Text(name).font(.caption) }.foregroundColor(Color(hex: p.text)).frame(maxWidth: .infinity).frame(height: 62)
                        .background(RoundedRectangle(cornerRadius: 16).fill(Color(hex: p.background))).overlay(RoundedRectangle(cornerRadius: 16).stroke(r.theme == t ? Ink.accent : Ink.line, lineWidth: r.theme == t ? 2.5 : 1))
                }.buttonStyle(.plain).accessibilityLabel(L("\(name) teması", "\(name) theme", "Tema \(name)")).accessibilityAddTraits(r.theme == t ? .isSelected : [])
            }
        }
    }
}

private struct Step: View {
    let label: String; @Binding var value: Double; let range: ClosedRange<Double>; let step: Double; var text: (Double) -> String = { "\(Int($0))" }
    var body: some View {
        Stepper(value: $value, in: range, step: step) { HStack { Text(label); Spacer(); Text(text(value)).foregroundColor(Ink.soft).monospacedDigit() } }
    }
}

/// The quick panel over the page; every change shows at once.
struct LookPanel: View {
    @EnvironmentObject var store: Store
    @ObservedObject var reader: Reader
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationView {
            Form {
                Section { ThemeSwatches(r: $reader.config.reader).padding(8).listRowInsets(EdgeInsets()).listRowBackground(Color.clear) }
                if let pdf = reader.engine as? PdfEngine { PdfLook(reader: reader, pdf: pdf) } else {
                    Section {
                        NavigationLink { FontPicker(family: $reader.config.reader.fontFamily) } label: { HStack { Text(L("Yazı tipi", "Font", "Tipo de letra")); Spacer(); Text(reader.config.reader.fontFamily).foregroundColor(Ink.soft) } }
                        Step(label: L("Yazı boyutu", "Font size", "Tamaño de letra"), value: $reader.config.reader.fontSize, range: 10...48, step: 1)
                        Step(label: L("Satır aralığı", "Line spacing", "Interlineado"), value: $reader.config.reader.lineSpacing, range: 1...2.5, step: 0.05) { String(format: "%.2f", $0) }
                        Step(label: L("Kenar boşluğu", "Margins", "Márgenes"), value: Binding(get: { (reader.config.reader.marginLeft + reader.config.reader.marginRight) / 2 }, set: { v in
                            var r = reader.config.reader; r.marginLeft = v; r.marginRight = v; r.marginTop = (v * 5 / 6).rounded(); r.marginBottom = (v * 2 / 3).rounded(); reader.config.reader = r
                        }), range: 0...72, step: 4)
                    }
                    Section { NavigationLink(L("Gelişmiş ayarlar", "Advanced settings", "Ajustes avanzados")) { AdvancedLook(config: $reader.config) } }
                }
                WarmSection()
                Section { Toggle(L("Ekran açık kalsın", "Keep the screen on", "Mantener la pantalla encendida"), isOn: $reader.config.reader.keepScreenOn) }
            }.modifier(PaperList()).navigationTitle(L("Görünüm", "Appearance", "Apariencia")).navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("Bitti", "Done", "Listo")) { dismiss() } } }
        }.navigationViewStyle(.stack)
            .onChange(of: reader.config) { store.snap?.settings.reader = $0 }
    }
}

private struct PdfLook: View {
    @EnvironmentObject var store: Store
    let reader: Reader, pdf: PdfEngine
    @State private var mode = "single"
    var body: some View {
        Section {
            Picker(L("Sayfa görünümü", "Page view", "Vista de página"), selection: $mode) { Text(L("Sürekli kaydırma", "Continuous scroll", "Desplazamiento continuo")).tag("cont"); Text(L("Tek sayfa", "One page", "Una página")).tag("single"); Text(L("İki sayfa", "Two pages", "Dos páginas")).tag("two") }.pickerStyle(.inline).onChange(of: mode) { m in if m != pdf.mode { pdf.setMode(m); store.snap?.settings.iosPdfMode = m; store.set("iosPdfMode", m) } }
            if mode != "cont" { Toggle(L("Sayfa değişince aynı zoom korunsun", "Keep the zoom when the page changes", "Conservar el zoom al cambiar de página"), isOn: Binding(get: { store.settings?.pdfKeepZoom ?? true }, set: { store.snap?.settings.pdfKeepZoom = $0; store.set("pdfKeepZoom", $0) })) }
            Toggle(L("Temayı PDF sayfasına uygula", "Apply the theme to PDF pages", "Aplicar el tema a las páginas PDF"), isOn: Binding(get: { store.settings?.pdfTheme ?? true }, set: { store.snap?.settings.pdfTheme = $0; store.set("pdfTheme", $0); pdf.apply(reader.config) }))
        }.onAppear { mode = pdf.mode }
    }
}

struct WarmSection: View {
    @EnvironmentObject var store: Store
    @State private var warmth = 0.45
    var body: some View {
        Section(L("Gece ışığı", "Night light", "Luz nocturna")) {
            Picker(L("Sıcak renk", "Warm colors", "Colores cálidos"), selection: Binding(get: { store.settings?.warmMode ?? "OFF" }, set: { store.snap?.settings.warmMode = $0; store.set("warmMode", $0) })) { Text(L("Kapalı", "Off", "No")).tag("OFF"); Text(L("Açık", "On", "Sí")).tag("ON"); Text(L("19.00–07.00", "7 pm – 7 am", "19:00 – 7:00")).tag("EVENING") }
            if store.settings?.warmMode != "OFF" { Slider(value: $warmth, in: 0.1...1) { e in if !e { store.set("warmth", warmth) } }.onChange(of: warmth) { store.snap?.settings.warmth = $0 }.accessibilityLabel(L("Sıcaklık", "Warmth", "Calidez")) }
        }.onAppear { warmth = store.settings?.warmth ?? 0.45 }
    }
}

struct FontPicker: View {
    @EnvironmentObject var store: Store
    @Binding var family: String
    @State private var picking = false
    private let names = ["serif": L("Sistem serif", "System serif", "Serif del sistema"), "sans-serif": L("Sistem", "System", "Sistema"), "monospace": L("Eş aralıklı", "Monospaced", "Monoespaciada")]
    var body: some View {
        List {
            Section { ForEach(store.snap?.families ?? [], id: \.self) { f in
                Button { family = f } label: { HStack { Text(names[f] ?? f).font(Fonts.sample(f, 18)).foregroundColor(Ink.text); Spacer(); if f == family { Image(systemName: "checkmark").foregroundColor(Ink.accent) } } }
                    .swipeActions { if store.snap?.userFamilies.contains(f) == true { Button(L("Sil", "Delete", "Eliminar"), role: .destructive) { if family == f { family = "Literata" }; Core.shared.fire("removeFamily", f) } } }
            } }
            Section { Button(L("Yazı tipi ekle…", "Add font…", "Añadir tipo de letra…")) { picking = true } } footer: { Text(L("TTF veya OTF dosyası. Eklediklerini sola kaydırarak silebilirsin.", "A TTF or OTF file. Swipe left on a font you added to delete it.", "Un archivo TTF u OTF. Para eliminar un tipo de letra que añadiste, deslízalo hacia la izquierda.")) }
        }.modifier(PaperList()).navigationTitle(L("Yazı tipi", "Font", "Tipo de letra")).navigationBarTitleDisplayMode(.inline)
            .fileImporter(isPresented: $picking, allowedContentTypes: [.font], allowsMultipleSelection: true) { r in
                guard case .success(let urls) = r else { return }
                var paths: [String] = []
                for u in urls {
                    let ok = u.startAccessingSecurityScopedResource(); defer { if ok { u.stopAccessingSecurityScopedResource() } }
                    let t = NativeOps.tempDir.appendingPathComponent(u.lastPathComponent); try? FileManager.default.removeItem(at: t)
                    if (try? FileManager.default.copyItem(at: u, to: t)) != nil { paths.append(t.path) }
                }
                Task { let n = (try? await Core.shared.get(Int.self, "addFonts", paths)) ?? 0; store.say(n > 0 ? L("\(n) yazı tipi eklendi", "\(plural(n, "font")) added", "Añadidos: \(plural(n, "tipo de letra", "tipos de letra"))") : L("Yazı tipi eklenemedi", "The font couldn't be added", "No se pudo añadir el tipo de letra")) }
            }
    }
}

struct AdvancedLook: View {
    @EnvironmentObject var store: Store
    @Binding var config: ReadingConfig
    private var r: Binding<ReaderSettings> { $config.reader }

    private func color(_ label: String, _ get: @escaping (ReaderSettings) -> String, _ set: @escaping (inout ReaderSettings, String) -> Void) -> some View {
        ColorPicker(label, selection: Binding(get: { Color(hex: get(config.reader)) }, set: { var x = config.reader; set(&x, $0.hexString); if x != config.reader { config.reader = x } }), supportsOpacity: false)
    }
    private func paletteColor(_ label: String, _ key: WritableKeyPath<Palette, String>) -> some View {
        color(label, { $0.palette[keyPath: key] }, { r, v in var p = r.palette; p[keyPath: key] = v; r.palettes[r.theme] = p })
    }

    var body: some View {
        Form {
            Section { ThemeSwatches(r: r).padding(8).listRowInsets(EdgeInsets()).listRowBackground(Color.clear) }
            Section(L("Yazı", "Text", "Texto")) {
                NavigationLink { FontPicker(family: r.fontFamily) } label: { HStack { Text(L("Yazı tipi", "Font", "Tipo de letra")); Spacer(); Text(config.reader.fontFamily).foregroundColor(Ink.soft) } }
                Picker(L("Biçem", "Style", "Estilo"), selection: r.fontVariant) { Text("Normal").tag("REGULAR"); Text(L("Kalın", "Bold", "Negrita")).tag("BOLD"); Text(L("İtalik", "Italic", "Cursiva")).tag("ITALIC"); Text(L("Kalın italik", "Bold italic", "Negrita cursiva")).tag("BOLD_ITALIC") }
                Step(label: L("Boyut", "Size", "Tamaño"), value: r.fontSize, range: 10...48, step: 1)
                Picker(L("Hizalama", "Alignment", "Alineación"), selection: r.align) { Text(L("İki yana", "Justify", "Justificar")).tag("JUSTIFY"); Text(L("Sola", "Left", "Izquierda")).tag("LEFT"); Text(L("Ortala", "Center", "Centro")).tag("CENTER"); Text(L("Sağa", "Right", "Derecha")).tag("RIGHT") }
                Toggle(L("Heceleme", "Hyphenation", "División de palabras"), isOn: r.hyphenation)
            }
            Section(L("Aralıklar", "Spacing", "Espaciado")) {
                Step(label: L("Satır aralığı", "Line spacing", "Interlineado"), value: r.lineSpacing, range: 1...2.5, step: 0.05) { String(format: "%.2f", $0) }
                Step(label: L("Paragraf aralığı", "Paragraph spacing", "Espacio entre párrafos"), value: r.paragraphSpacing, range: 0...2, step: 0.05) { String(format: "%.2f", $0) }
                Step(label: L("İlk satır girintisi", "First line indent", "Sangría de primera línea"), value: r.firstLineIndent, range: 0...4, step: 0.2) { String(format: "%.1f", $0) }
                Step(label: L("Sol kenar", "Left margin", "Margen izquierdo"), value: r.marginLeft, range: 0...80, step: 2); Step(label: L("Sağ kenar", "Right margin", "Margen derecho"), value: r.marginRight, range: 0...80, step: 2)
                Step(label: L("Üst kenar", "Top margin", "Margen superior"), value: r.marginTop, range: 0...80, step: 2); Step(label: L("Alt kenar", "Bottom margin", "Margen inferior"), value: r.marginBottom, range: 0...80, step: 2)
            }
            Section(L("Sayfa çevirme", "Page turning", "Paso de página")) {
                Picker(L("Efekt", "Effect", "Efecto"), selection: r.effect) { Text(L("Kıvrılma", "Curl", "Curvar")).tag("CURL"); Text(L("Kaydırma", "Slide", "Deslizar")).tag("SLIDE"); Text(L("Solma", "Fade", "Fundido")).tag("FADE"); Text(L("Yok", "None", "Ninguno")).tag("NONE") }
                Picker(L("Hız", "Speed", "Velocidad"), selection: r.speed) { Text(L("Yavaş", "Slow", "Lenta")).tag("SLOW"); Text("Normal").tag("NORMAL"); Text(L("Hızlı", "Fast", "Rápida")).tag("FAST") }
                Picker(L("Hareket", "Gesture", "Gesto"), selection: r.scrollType) { Text(L("Dokunma ve kaydırma", "Tap and swipe", "Tocar y deslizar")).tag("BOTH"); Text(L("Yalnız dokunma", "Tap only", "Solo tocar")).tag("TAP"); Text(L("Yalnız kaydırma", "Swipe only", "Solo deslizar")).tag("SWIPE") }
            }
            Section(L("Kitabın kendi stili", "The book's own style", "El estilo propio del libro")) {
                Toggle(L("Kitabın stilini kullan", "Use the book's style", "Usar el estilo del libro"), isOn: r.useBookCss)
                Toggle(L("Benim ayarlarım öncelikli", "My settings come first", "Mis ajustes tienen prioridad"), isOn: r.userOverridesBook)
            }
            Section(L("Renkler", "Colors", "Colores")) {
                paletteColor(L("Kâğıt", "Paper", "Papel"), \.background); paletteColor(L("Yazı", "Text", "Texto"), \.text); paletteColor(L("Bağlantı", "Link", "Enlace"), \.link); paletteColor(L("Ziyaret edilmiş bağlantı", "Visited link", "Enlace visitado"), \.visited); paletteColor(L("Arama sonucu", "Search result", "Resultado de búsqueda"), \.search); paletteColor(L("Seçim", "Selection", "Selección"), \.selection)
                if config.reader.palettes[config.reader.theme] != nil { Button(L("Bu temanın renklerini sıfırla", "Reset this theme's colors", "Restablecer los colores de este tema")) { config.reader.palettes[config.reader.theme] = nil } }
            }
            Section(L("Durum satırı", "Status line", "Línea de estado")) {
                Toggle(L("Durum satırı", "Status line", "Línea de estado"), isOn: r.showNavBar)
                Picker(L("Gösterge", "Indicator", "Indicador"), selection: r.indicator) { Text(L("Sayfa", "Page", "Página")).tag("PAGES"); Text(L("Yüzde", "Percent", "Porcentaje")).tag("PERCENT"); Text(L("Bölüm", "Chapter", "Capítulo")).tag("CHAPTERS") }
                Toggle(L("Sayfa sayısı", "Page count", "Número de páginas"), isOn: r.showPageNumbers); Toggle(L("Saat", "Clock", "Reloj"), isOn: r.showTime); Toggle(L("Pil", "Battery", "Batería"), isOn: r.showBattery); Toggle(L("İlerleme çubuğu", "Progress bar", "Barra de progreso"), isOn: r.showProgress)
                color(L("Çubuk rengi", "Bar color", "Color de la barra"), { $0.progressColor }, { $0.progressColor = $1 })
            }
            Section { NavigationLink(L("Metin stilleri", "Text styles", "Estilos de texto")) { StyleList(config: $config) } } footer: { Text(L("Başlık, alıntı, dipnot, şiir gibi metin türlerinin her biri için ayrı görünüm.", "A separate look for each kind of text: headings, quotes, footnotes, poems and more.", "Un aspecto propio para cada tipo de texto: títulos, citas, notas al pie, poemas y más.")) }
        }.modifier(PaperList()).navigationTitle(L("Gelişmiş ayarlar", "Advanced settings", "Ajustes avanzados")).navigationBarTitleDisplayMode(.inline)
    }
}

/// Turkish names for the text types the engine knows.
private let styleNames = ["EPIGRAPH": L("Epigraf", "Epigraph", "Epígrafe"), "AUTHOR": L("Yazar", "Author", "Autor"), "POEM_TITLE": L("Şiir başlığı", "Poem title", "Título de poema"), "STANZA": L("Kıta", "Stanza", "Estrofa"), "VERSE": L("Dize", "Verse", "Verso"), "CITE": L("Alıntı", "Quote", "Cita"), "LINK_INTERNAL": L("İç bağlantı", "Internal link", "Enlace interno"), "LINK_EXTERNAL": L("Dış bağlantı", "External link", "Enlace externo"), "FOOTNOTE": L("Dipnot", "Footnote", "Nota al pie"), "ITALIC": L("İtalik", "Italic", "Cursiva"), "EMPHASIS": L("Vurgu", "Emphasis", "Énfasis"), "BOLD": L("Kalın", "Bold", "Negrita"), "STRONG": L("Güçlü", "Strong", "Fuerte"), "DEFINITION": L("Tanım", "Definition", "Definición"), "DEFINITION_DESC": L("Tanım açıklaması", "Definition description", "Descripción de la definición"), "PRE": L("Önceden biçimli metin", "Preformatted text", "Texto preformateado"), "CODE": L("Kod", "Code", "Código"), "STRIKE": L("Üstü çizili", "Strikethrough", "Tachado"), "SUP": L("Üst simge", "Superscript", "Superíndice"), "SUB": L("Alt simge", "Subscript", "Subíndice"), "IMAGE": L("Resim", "Image", "Imagen"), "DATE": L("Tarih", "Date", "Fecha"), "REGULAR": L("Normal paragraf", "Regular paragraph", "Párrafo normal"), "XHTML_P": L("Tüm paragraflar", "All paragraphs", "Todos los párrafos"), "TITLE": L("Kitap başlığı", "Book title", "Título del libro"), "SECTION_TITLE": L("Bölüm başlığı", "Chapter title", "Título de capítulo"), "SUBTITLE": L("Alt başlık", "Subtitle", "Subtítulo"), "H1": L("Başlık 1", "Heading 1", "Título 1"), "H2": L("Başlık 2", "Heading 2", "Título 2"), "H3": L("Başlık 3", "Heading 3", "Título 3"), "H4": L("Başlık 4", "Heading 4", "Título 4"), "H5": L("Başlık 5", "Heading 5", "Título 5"), "H6": L("Başlık 6", "Heading 6", "Título 6"), "ANNOTATION": L("Özet", "Annotation", "Resumen")]

private struct StyleList: View {
    @EnvironmentObject var store: Store
    @Binding var config: ReadingConfig
    var body: some View {
        List(store.snap?.styleTypes ?? []) { t in
            NavigationLink { StyleEditor(name: styleNames[t.name] ?? t.label, style: Binding(get: { config.styles.map[t.name] ?? StyleValue() }, set: { config.styles.map[t.name] = $0.isEmpty ? nil : $0 })) } label: { HStack { Text(styleNames[t.name] ?? t.label); Spacer(); if config.styles.map[t.name] != nil { Text(L("Özel", "Custom", "Personalizado")).font(.caption).foregroundColor(Ink.accent) } } }
        }.modifier(PaperList()).navigationTitle(L("Metin stilleri", "Text styles", "Estilos de texto")).navigationBarTitleDisplayMode(.inline)
    }
}
private struct StyleEditor: View {
    @EnvironmentObject var store: Store
    let name: String
    @Binding var style: StyleValue

    private func flag(_ label: String, _ key: WritableKeyPath<StyleValue, Bool?>) -> some View {
        Picker(label, selection: Binding(get: { style[keyPath: key] }, set: { style[keyPath: key] = $0 })) { Text(L("Değiştirme", "Don't change", "No cambiar")).tag(Bool?.none); Text(L("Evet", "Yes", "Sí")).tag(Bool?.some(true)); Text(L("Hayır", "No", "No")).tag(Bool?.some(false)) }
    }
    private func number(_ label: String, _ key: WritableKeyPath<StyleValue, Double?>, _ start: Double, _ range: ClosedRange<Double>, _ step: Double, _ text: @escaping (Double) -> String) -> some View {
        Group {
            Toggle(label, isOn: Binding(get: { style[keyPath: key] != nil }, set: { style[keyPath: key] = $0 ? start : nil }))
            if style[keyPath: key] != nil { Step(label: "", value: Binding(get: { style[keyPath: key] ?? start }, set: { style[keyPath: key] = ($0 * 100).rounded() / 100 }), range: range, step: step, text: text) }
        }
    }
    private func tint(_ label: String, _ key: WritableKeyPath<StyleValue, String?>, _ start: String) -> some View {
        Group {
            Toggle(label, isOn: Binding(get: { style[keyPath: key] != nil }, set: { style[keyPath: key] = $0 ? start : nil }))
            if style[keyPath: key] != nil { ColorPicker(L("Renk", "Color", "Color"), selection: Binding(get: { Color(hex: style[keyPath: key] ?? start) }, set: { let h = $0.hexString; if h != style[keyPath: key] { style[keyPath: key] = h } }), supportsOpacity: false) }
        }
    }
    var body: some View {
        Form {
            Section {
                Picker(L("Yazı tipi", "Font", "Tipo de letra"), selection: $style.fontFamily) { Text(L("Değiştirme", "Don't change", "No cambiar")).tag(String?.none); ForEach(store.snap?.families ?? [], id: \.self) { Text($0).tag(String?.some($0)) } }
                number(L("Boyut", "Size", "Tamaño"), \.size, 100, 40...300, 5) { L("%\(Int($0))", "\(Int($0))%", "\(Int($0)) %") }
                flag(L("Kalın", "Bold", "Negrita"), \.bold); flag(L("İtalik", "Italic", "Cursiva"), \.italic)
                Picker(L("Hizalama", "Alignment", "Alineación"), selection: $style.align) { Text(L("Değiştirme", "Don't change", "No cambiar")).tag(String?.none); Text(L("Sola", "Left", "Izquierda")).tag(String?.some("LEFT")); Text(L("Ortala", "Center", "Centro")).tag(String?.some("CENTER")); Text(L("Sağa", "Right", "Derecha")).tag(String?.some("RIGHT")); Text(L("İki yana", "Justify", "Justificar")).tag(String?.some("JUSTIFY")) }
            }
            Section { tint(L("Yazı rengi", "Text color", "Color del texto"), \.color, "#85652F"); tint(L("Zemin rengi", "Background color", "Color de fondo"), \.background, "#F1ECE2") }
            Section { number(L("Satır aralığı", "Line spacing", "Interlineado"), \.lineSpacing, 1.4, 1...3, 0.1) { String(format: "%.1f", $0) }; number(L("Dış boşluk", "Margin", "Margen"), \.margin, 0.5, 0...4, 0.1) { String(format: "%.1f", $0) }; number(L("İç boşluk", "Padding", "Relleno"), \.padding, 0.2, 0...4, 0.1) { String(format: "%.1f", $0) } }
            if !style.isEmpty { Section { Button(L("Bu stili sıfırla", "Reset this style", "Restablecer este estilo"), role: .destructive) { style = StyleValue() } } }
        }.modifier(PaperList()).navigationTitle(name).navigationBarTitleDisplayMode(.inline)
    }
}
