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
                Picker("", selection: $tab) { Text("İçindekiler").tag(0); Text("Yer imleri").tag(1); Text("Notlar").tag(2) }.pickerStyle(.segmented).padding(.horizontal, 20).padding(.vertical, 10)
                switch tab {
                case 0: contents
                case 1: marks
                default: notes
                }
            }
            .background(Ink.paper.ignoresSafeArea()).navigationTitle(reader.info.title).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Kapat") { dismiss() } } }
        }.navigationViewStyle(.stack)
    }
    private func none(_ t: String) -> some View { Text(t).foregroundColor(Ink.soft).multilineTextAlignment(.center).padding(32).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top) }

    @ViewBuilder private var contents: some View {
        let toc = reader.engine.toc, now = toc.lastIndex { $0.title == reader.position?.title }
        if toc.isEmpty { none("Bu kitapta içindekiler tablosu yok.") } else {
            ScrollViewReader { p in
                List(toc.indices, id: \.self) { i in
                    Button { go(toc[i].location) } label: { Text(toc[i].title).fontWeight(i == now ? .bold : .regular).foregroundColor(i == now ? Ink.accent : Ink.text).padding(.leading, CGFloat(toc[i].depth) * 16).frame(maxWidth: .infinity, alignment: .leading) }.listRowBackground(Color.clear).id(i)
                }.listStyle(.plain).modifier(PaperList()).onAppear { if let n = now { p.scrollTo(max(n - 2, 0), anchor: .top) } }
            }
        }
    }
    @ViewBuilder private var marks: some View {
        if reader.bookmarks.isEmpty { none("Henüz yer imi yok. Okurken sağ üstteki işarete dokun.") } else {
            List {
                ForEach(reader.bookmarks) { b in Button { go(b.location) } label: { VStack(alignment: .leading, spacing: 3) { Text(b.title).lineLimit(2).foregroundColor(Ink.text); Text(dayText(b.createdAt)).font(.caption).foregroundColor(Ink.soft) } }.listRowBackground(Color.clear) }
                    .onDelete { s in let ids = s.map { reader.bookmarks[$0].id }; Task { for i in ids { try? await Core.shared.run("removeBookmark", i) }; await reader.reloadMarks() } }
            }.listStyle(.plain).modifier(PaperList())
        }
    }
    @ViewBuilder private var notes: some View {
        if reader.highlights.isEmpty { none("Metne uzun basıp seçerek vurgu ve not ekleyebilirsin.") } else {
            List {
                ForEach(reader.highlights) { h in
                    HStack(alignment: .top, spacing: 12) {
                        Circle().fill(Color(hex: h.color)).frame(width: 14, height: 14).padding(.top, 4)
                        Button { go(h.location.split(separator: "@").first.map(String.init) ?? h.location) } label: { VStack(alignment: .leading, spacing: 4) { Text(h.selectedText).lineLimit(3).foregroundColor(Ink.text); if h.hasNote { Text(h.note ?? "").font(.subheadline).foregroundColor(Ink.soft) } }.frame(maxWidth: .infinity, alignment: .leading) }.buttonStyle(.plain)
                        Button { dismiss(); DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { reader.editing = h } } label: { Image(systemName: "pencil").frame(width: 40, height: 40) }.buttonStyle(.plain).foregroundColor(Ink.accent).accessibilityLabel("Notu düzenle")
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
                HStack { Image(systemName: "magnifyingglass").foregroundColor(Ink.soft); TextField("Kitap içinde ara", text: $query).focused($focus).submitLabel(.search).autocorrectionDisabled().onSubmit(run).accessibilityIdentifier("searchField"); if running { ProgressView() } }
                if let h = hits {
                    Text(h.isEmpty ? "Sonuç bulunamadı" : "\(h.count)\(h.count >= 500 ? "+" : "") sonuç").font(.footnote).foregroundColor(Ink.soft)
                    ForEach(h) { x in
                        Button { reader.origin = reader.position?.location; reader.engine.show(x); reader.bars = false; dismiss() } label: {
                            VStack(alignment: .leading, spacing: 4) { (Text("…" + x.before) + Text(x.match).bold().foregroundColor(Ink.accent) + Text(x.after + "…")).foregroundColor(Ink.text); Text(x.label).font(.caption).foregroundColor(Ink.soft) }
                        }.listRowBackground(Color.clear).accessibilityIdentifier("hit")
                    }
                }
            }.listStyle(.plain).modifier(PaperList()).navigationTitle("Ara").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("İşareti kaldır") { reader.engine.show(nil); dismiss() } }
                    ToolbarItem(placement: .confirmationAction) { Button("Kapat") { dismiss() } }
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
                    HStack(spacing: 14) { ForEach(highlightColors, id: \.self) { c in Button { color = c } label: { Circle().fill(Color(hex: c)).frame(width: 32, height: 32).overlay(Circle().stroke(Ink.text, lineWidth: color == c ? 3 : 0)).frame(width: 44, height: 44) }.accessibilityLabel("Renk").accessibilityAddTraits(color == c ? .isSelected : []) } }
                    TextEditor(text: $text).focused($focus).frame(minHeight: 120).padding(8).background(RoundedRectangle(cornerRadius: 14).stroke(Ink.line)).accessibilityLabel("Not")
                    Button("Vurguyu sil", role: .destructive) { act("removeHighlight", highlight.id) }.frame(height: 44)
                }.padding(20)
            }
            .background(Ink.paper.ignoresSafeArea()).navigationTitle("Vurgu ve not").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Vazgeç") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { Button("Kaydet") { act("updateHighlight", highlight.id, ["note": text.trimmingCharacters(in: .whitespacesAndNewlines), "color": color]) } }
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
    private var dict: String { store.settings?.iosDict ?? "en-tr" }

    var body: some View {
        NavigationView {
            List {
                if !done { ProgressView().frame(maxWidth: .infinity) }
                else if let e = entry { Section { ForEach(e.lines.indices, id: \.self) { i in Text((e.lines.count > 1 ? "\(i + 1). " : "") + e.lines[i]).textSelection(.enabled) } } header: { if e.headword != text.lowercased() { Text(e.headword) } } }
                else { Text("Bu ifade çevrimdışı sözlükte yok. Google Çeviri’de bakabilirsin.") }
                Section {
                    Picker("Sözlük", selection: Binding(get: { dict }, set: { store.snap?.settings.iosDict = $0; store.set("iosDict", $0) })) { ForEach(store.snap?.dicts ?? []) { Text($0.label).tag($0.id) } }
                    Button("Google Çeviri’de aç") {
                        var c = URLComponents(string: "https://translate.google.com/")!
                        c.queryItems = [URLQueryItem(name: "sl", value: "auto"), URLQueryItem(name: "tl", value: language.lowercased().hasPrefix("tr") ? "en" : "tr"), URLQueryItem(name: "op", value: "translate"), URLQueryItem(name: "text", value: String(text.prefix(1500)))]
                        web = c.url
                    }
                } footer: { if saved { Text("Sözcük defterine eklendi.") } }
            }
            .modifier(PaperList()).navigationTitle(text.count > 40 ? String(text.prefix(40)) + "…" : text).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Tamam") { dismiss() } } }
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
        let voices = Speech.voices(language.isEmpty ? "tr" : String(language.prefix(2)))
        NavigationView {
            Form {
                Section("Hız") {
                    HStack { Slider(value: $rate, in: 0.5...2.5, step: 0.1) { e in if !e { store.snap?.settings.speechRate = rate; store.set("speechRate", rate); speech.restart() } }.accessibilityLabel("Okuma hızı"); Text(String(format: "%.1f×", rate)).font(.body.monospacedDigit()) }
                }
                Section {
                    ForEach(voices, id: \.identifier) { v in
                        Button { store.snap?.settings.iosVoice = v.identifier; store.set("iosVoice", v.identifier); speech.restart() } label: { HStack { Text(v.name).foregroundColor(Ink.text); if v.quality != .default { Text("Gelişmiş").font(.caption).foregroundColor(Ink.soft) }; Spacer(); if store.settings?.iosVoice == v.identifier { Image(systemName: "checkmark") } } }
                    }
                } header: { Text("Ses") } footer: { Text("Daha doğal sesleri iPhone’da Ayarlar ▸ Erişilebilirlik ▸ Sesli İçerik ▸ Sesler bölümünden indirebilirsin.") }
            }.modifier(PaperList()).navigationTitle("Sesli okuma").navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .confirmationAction) { Button("Bitti") { dismiss() } } }
        }.navigationViewStyle(.stack).onAppear { rate = store.settings?.speechRate ?? 1 }
    }
}

// MARK: - look

private struct ThemeSwatches: View {
    @Binding var r: ReaderSettings
    var body: some View {
        HStack(spacing: 10) {
            ForEach([("DAY", "Gündüz"), ("SEPIA", "Sepya"), ("NIGHT", "Gece")], id: \.0) { t, name in
                let p = r.palette(t)
                Button { r.theme = t } label: {
                    VStack(spacing: 2) { Text("Aa").font(Fonts.serif(18)); Text(name).font(.caption) }.foregroundColor(Color(hex: p.text)).frame(maxWidth: .infinity).frame(height: 62)
                        .background(RoundedRectangle(cornerRadius: 16).fill(Color(hex: p.background))).overlay(RoundedRectangle(cornerRadius: 16).stroke(r.theme == t ? Ink.accent : Ink.line, lineWidth: r.theme == t ? 2.5 : 1))
                }.buttonStyle(.plain).accessibilityLabel("\(name) teması").accessibilityAddTraits(r.theme == t ? .isSelected : [])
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
                        NavigationLink { FontPicker(family: $reader.config.reader.fontFamily) } label: { HStack { Text("Yazı tipi"); Spacer(); Text(reader.config.reader.fontFamily).foregroundColor(Ink.soft) } }
                        Step(label: "Yazı boyutu", value: $reader.config.reader.fontSize, range: 10...48, step: 1)
                        Step(label: "Satır aralığı", value: $reader.config.reader.lineSpacing, range: 1...2.5, step: 0.05) { String(format: "%.2f", $0) }
                        Step(label: "Kenar boşluğu", value: Binding(get: { (reader.config.reader.marginLeft + reader.config.reader.marginRight) / 2 }, set: { v in
                            var r = reader.config.reader; r.marginLeft = v; r.marginRight = v; r.marginTop = (v * 5 / 6).rounded(); r.marginBottom = (v * 2 / 3).rounded(); reader.config.reader = r
                        }), range: 0...72, step: 4)
                    }
                    Section { NavigationLink("Gelişmiş ayarlar") { AdvancedLook(config: $reader.config) } }
                }
                WarmSection()
                Section { Toggle("Ekran açık kalsın", isOn: $reader.config.reader.keepScreenOn) }
            }.modifier(PaperList()).navigationTitle("Görünüm").navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .confirmationAction) { Button("Bitti") { dismiss() } } }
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
            Picker("Sayfa görünümü", selection: $mode) { Text("Tek sayfa").tag("single"); Text("Sürekli kaydırma").tag("cont") }.onChange(of: mode) { m in if m != pdf.mode { pdf.setMode(m); store.snap?.settings.iosPdfMode = m; store.set("iosPdfMode", m) } }
            Toggle("Temayı PDF sayfasına uygula", isOn: Binding(get: { store.settings?.pdfTheme ?? true }, set: { store.snap?.settings.pdfTheme = $0; store.set("pdfTheme", $0); pdf.apply(reader.config) }))
        }.onAppear { mode = pdf.mode }
    }
}

struct WarmSection: View {
    @EnvironmentObject var store: Store
    @State private var warmth = 0.45
    var body: some View {
        Section("Gece ışığı") {
            Picker("Sıcak renk", selection: Binding(get: { store.settings?.warmMode ?? "OFF" }, set: { store.snap?.settings.warmMode = $0; store.set("warmMode", $0) })) { Text("Kapalı").tag("OFF"); Text("Açık").tag("ON"); Text("19.00–07.00").tag("EVENING") }
            if store.settings?.warmMode != "OFF" { Slider(value: $warmth, in: 0.1...1) { e in if !e { store.set("warmth", warmth) } }.onChange(of: warmth) { store.snap?.settings.warmth = $0 }.accessibilityLabel("Sıcaklık") }
        }.onAppear { warmth = store.settings?.warmth ?? 0.45 }
    }
}

struct FontPicker: View {
    @EnvironmentObject var store: Store
    @Binding var family: String
    @State private var picking = false
    private let names = ["serif": "Sistem serif", "sans-serif": "Sistem", "monospace": "Eş aralıklı"]
    var body: some View {
        List {
            Section { ForEach(store.snap?.families ?? [], id: \.self) { f in
                Button { family = f } label: { HStack { Text(names[f] ?? f).font(Fonts.sample(f, 18)).foregroundColor(Ink.text); Spacer(); if f == family { Image(systemName: "checkmark").foregroundColor(Ink.accent) } } }
                    .swipeActions { if store.snap?.userFamilies.contains(f) == true { Button("Sil", role: .destructive) { if family == f { family = "Literata" }; Core.shared.fire("removeFamily", f) } } }
            } }
            Section { Button("Yazı tipi ekle…") { picking = true } } footer: { Text("TTF veya OTF dosyası. Eklediklerini sola kaydırarak silebilirsin.") }
        }.modifier(PaperList()).navigationTitle("Yazı tipi").navigationBarTitleDisplayMode(.inline)
            .fileImporter(isPresented: $picking, allowedContentTypes: [.font], allowsMultipleSelection: true) { r in
                guard case .success(let urls) = r else { return }
                var paths: [String] = []
                for u in urls {
                    let ok = u.startAccessingSecurityScopedResource(); defer { if ok { u.stopAccessingSecurityScopedResource() } }
                    let t = NativeOps.tempDir.appendingPathComponent(u.lastPathComponent); try? FileManager.default.removeItem(at: t)
                    if (try? FileManager.default.copyItem(at: u, to: t)) != nil { paths.append(t.path) }
                }
                Task { let n = (try? await Core.shared.get(Int.self, "addFonts", paths)) ?? 0; store.say(n > 0 ? "\(n) yazı tipi eklendi" : "Yazı tipi eklenemedi") }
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
            Section("Yazı") {
                NavigationLink { FontPicker(family: r.fontFamily) } label: { HStack { Text("Yazı tipi"); Spacer(); Text(config.reader.fontFamily).foregroundColor(Ink.soft) } }
                Picker("Biçem", selection: r.fontVariant) { Text("Normal").tag("REGULAR"); Text("Kalın").tag("BOLD"); Text("İtalik").tag("ITALIC"); Text("Kalın italik").tag("BOLD_ITALIC") }
                Step(label: "Boyut", value: r.fontSize, range: 10...48, step: 1)
                Picker("Hizalama", selection: r.align) { Text("İki yana").tag("JUSTIFY"); Text("Sola").tag("LEFT"); Text("Ortala").tag("CENTER"); Text("Sağa").tag("RIGHT") }
                Toggle("Heceleme", isOn: r.hyphenation)
            }
            Section("Aralıklar") {
                Step(label: "Satır aralığı", value: r.lineSpacing, range: 1...2.5, step: 0.05) { String(format: "%.2f", $0) }
                Step(label: "Paragraf aralığı", value: r.paragraphSpacing, range: 0...2, step: 0.05) { String(format: "%.2f", $0) }
                Step(label: "İlk satır girintisi", value: r.firstLineIndent, range: 0...4, step: 0.2) { String(format: "%.1f", $0) }
                Step(label: "Sol kenar", value: r.marginLeft, range: 0...80, step: 2); Step(label: "Sağ kenar", value: r.marginRight, range: 0...80, step: 2)
                Step(label: "Üst kenar", value: r.marginTop, range: 0...80, step: 2); Step(label: "Alt kenar", value: r.marginBottom, range: 0...80, step: 2)
            }
            Section("Sayfa çevirme") {
                Picker("Efekt", selection: r.effect) { Text("Kıvrılma").tag("CURL"); Text("Kaydırma").tag("SLIDE"); Text("Solma").tag("FADE"); Text("Yok").tag("NONE") }
                Picker("Hız", selection: r.speed) { Text("Yavaş").tag("SLOW"); Text("Normal").tag("NORMAL"); Text("Hızlı").tag("FAST") }
                Picker("Hareket", selection: r.scrollType) { Text("Dokunma ve kaydırma").tag("BOTH"); Text("Yalnız dokunma").tag("TAP"); Text("Yalnız kaydırma").tag("SWIPE") }
            }
            Section("Kitabın kendi stili") {
                Toggle("Kitabın stilini kullan", isOn: r.useBookCss)
                Toggle("Benim ayarlarım öncelikli", isOn: r.userOverridesBook)
            }
            Section("Renkler") {
                paletteColor("Kâğıt", \.background); paletteColor("Yazı", \.text); paletteColor("Bağlantı", \.link); paletteColor("Ziyaret edilmiş bağlantı", \.visited); paletteColor("Arama sonucu", \.search); paletteColor("Seçim", \.selection)
                if config.reader.palettes[config.reader.theme] != nil { Button("Bu temanın renklerini sıfırla") { config.reader.palettes[config.reader.theme] = nil } }
            }
            Section("Durum satırı") {
                Toggle("Durum satırı", isOn: r.showNavBar)
                Picker("Gösterge", selection: r.indicator) { Text("Sayfa").tag("PAGES"); Text("Yüzde").tag("PERCENT"); Text("Bölüm").tag("CHAPTERS") }
                Toggle("Sayfa sayısı", isOn: r.showPageNumbers); Toggle("Saat", isOn: r.showTime); Toggle("Pil", isOn: r.showBattery); Toggle("İlerleme çubuğu", isOn: r.showProgress)
                color("Çubuk rengi", { $0.progressColor }, { $0.progressColor = $1 })
            }
            Section { NavigationLink("Metin stilleri") { StyleList(config: $config) } } footer: { Text("Başlık, alıntı, dipnot, şiir gibi metin türlerinin her biri için ayrı görünüm.") }
        }.modifier(PaperList()).navigationTitle("Gelişmiş ayarlar").navigationBarTitleDisplayMode(.inline)
    }
}

/// Turkish names for the text types the engine knows.
private let styleNames = ["EPIGRAPH": "Epigraf", "AUTHOR": "Yazar", "POEM_TITLE": "Şiir başlığı", "STANZA": "Kıta", "VERSE": "Dize", "CITE": "Alıntı", "LINK_INTERNAL": "İç bağlantı", "LINK_EXTERNAL": "Dış bağlantı", "FOOTNOTE": "Dipnot", "ITALIC": "İtalik", "EMPHASIS": "Vurgu", "BOLD": "Kalın", "STRONG": "Güçlü", "DEFINITION": "Tanım", "DEFINITION_DESC": "Tanım açıklaması", "PRE": "Önceden biçimli metin", "CODE": "Kod", "STRIKE": "Üstü çizili", "SUP": "Üst simge", "SUB": "Alt simge", "IMAGE": "Resim", "DATE": "Tarih", "REGULAR": "Normal paragraf", "XHTML_P": "Tüm paragraflar", "TITLE": "Kitap başlığı", "SECTION_TITLE": "Bölüm başlığı", "SUBTITLE": "Alt başlık", "H1": "Başlık 1", "H2": "Başlık 2", "H3": "Başlık 3", "H4": "Başlık 4", "H5": "Başlık 5", "H6": "Başlık 6", "ANNOTATION": "Özet"]

private struct StyleList: View {
    @EnvironmentObject var store: Store
    @Binding var config: ReadingConfig
    var body: some View {
        List(store.snap?.styleTypes ?? []) { t in
            NavigationLink { StyleEditor(name: styleNames[t.name] ?? t.label, style: Binding(get: { config.styles.map[t.name] ?? StyleValue() }, set: { config.styles.map[t.name] = $0.isEmpty ? nil : $0 })) } label: { HStack { Text(styleNames[t.name] ?? t.label); Spacer(); if config.styles.map[t.name] != nil { Text("Özel").font(.caption).foregroundColor(Ink.accent) } } }
        }.modifier(PaperList()).navigationTitle("Metin stilleri").navigationBarTitleDisplayMode(.inline)
    }
}
private struct StyleEditor: View {
    @EnvironmentObject var store: Store
    let name: String
    @Binding var style: StyleValue

    private func flag(_ label: String, _ key: WritableKeyPath<StyleValue, Bool?>) -> some View {
        Picker(label, selection: Binding(get: { style[keyPath: key] }, set: { style[keyPath: key] = $0 })) { Text("Değiştirme").tag(Bool?.none); Text("Evet").tag(Bool?.some(true)); Text("Hayır").tag(Bool?.some(false)) }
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
            if style[keyPath: key] != nil { ColorPicker("Renk", selection: Binding(get: { Color(hex: style[keyPath: key] ?? start) }, set: { let h = $0.hexString; if h != style[keyPath: key] { style[keyPath: key] = h } }), supportsOpacity: false) }
        }
    }
    var body: some View {
        Form {
            Section {
                Picker("Yazı tipi", selection: $style.fontFamily) { Text("Değiştirme").tag(String?.none); ForEach(store.snap?.families ?? [], id: \.self) { Text($0).tag(String?.some($0)) } }
                number("Boyut", \.size, 100, 40...300, 5) { "%\(Int($0))" }
                flag("Kalın", \.bold); flag("İtalik", \.italic)
                Picker("Hizalama", selection: $style.align) { Text("Değiştirme").tag(String?.none); Text("Sola").tag(String?.some("LEFT")); Text("Ortala").tag(String?.some("CENTER")); Text("Sağa").tag(String?.some("RIGHT")); Text("İki yana").tag(String?.some("JUSTIFY")) }
            }
            Section { tint("Yazı rengi", \.color, "#85652F"); tint("Zemin rengi", \.background, "#F1ECE2") }
            Section { number("Satır aralığı", \.lineSpacing, 1.4, 1...3, 0.1) { String(format: "%.1f", $0) }; number("Dış boşluk", \.margin, 0.5, 0...4, 0.1) { String(format: "%.1f", $0) }; number("İç boşluk", \.padding, 0.2, 0...4, 0.1) { String(format: "%.1f", $0) } }
            if !style.isEmpty { Section { Button("Bu stili sıfırla", role: .destructive) { style = StyleValue() } } }
        }.modifier(PaperList()).navigationTitle(name).navigationBarTitleDisplayMode(.inline)
    }
}
