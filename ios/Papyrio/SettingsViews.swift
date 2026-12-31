import SwiftUI
import UniformTypeIdentifiers

struct SettingsView: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    @State private var kindle = false
    @State private var report: String?
    private struct Clippings: Decodable { let entries: Int; let added: Int; let existing: Int; let unplaced: Int; let missing: [String] }

    var body: some View {
        NavigationView {
            Form {
                Section { NavigationLink { SyncView() } label: { VStack(alignment: .leading, spacing: 3) { Text(L("Google Drive eşitlemesi", "Google Drive sync", "Sincronización con Google Drive")); Text(store.snap?.sync.signedIn == true ? store.snap?.sync.email ?? "" : L("Android ve Mac’teki kitaplığını buraya getir", "Bring your library from Android and Mac here", "Trae aquí tu biblioteca de Android y Mac")).font(.footnote).foregroundColor(Ink.soft) } } }
                Section(L("Okuma", "Reading", "Leyendo")) {
                    NavigationLink(L("Okuma görünümü", "Reading appearance", "Aspecto de la lectura")) { DefaultLook() }
                    Toggle(L("Açılışta son kitabı aç", "Open the last book at launch", "Abrir el último libro al iniciar"), isOn: Binding(get: { store.settings?.openLastBook ?? false }, set: { store.snap?.settings.openLastBook = $0; store.set("openLastBook", $0) }))
                    Picker(L("Çevrimdışı sözlük", "Offline dictionary", "Diccionario sin conexión"), selection: Binding(get: { store.settings?.iosDict ?? L("en-tr", "en-en", "en-es") }, set: { store.snap?.settings.iosDict = $0; store.set("iosDict", $0) })) { ForEach(store.snap?.dicts ?? []) { Text($0.label).tag($0.id) } }
                    NavigationLink(L("Sözcük defteri", "Vocabulary notebook", "Cuaderno de vocabulario")) { VocabView() }
                }
                Section(L("Kitaplık", "Library", "Biblioteca")) {
                    NavigationLink(L("Koleksiyonlar", "Collections", "Colecciones")) { ShelvesView() }
                    Button(L("Kindle vurgularını al…", "Import Kindle highlights…", "Importar resaltados del Kindle…")) { kindle = true }
                }
                Section(L("Uygulama", "App", "App")) {
                    Picker(L("Tema", "Theme", "Tema"), selection: Binding(get: { store.settings?.uiTheme ?? "SYSTEM" }, set: { store.snap?.settings.uiTheme = $0; store.set("uiTheme", $0) })) { Text(L("Sistem", "System", "Sistema")).tag("SYSTEM"); Text(L("Açık", "Light", "Claro")).tag("LIGHT"); Text(L("Koyu", "Dark", "Oscuro")).tag("DARK") }
                }
                WarmSection()
                Section { NavigationLink(L("Lisanslar", "Licenses", "Licencias")) { LicensesView() } } footer: { Text(L("Papyrio \(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "") · İnternet yalnızca Google, Goodreads ve çeviri için kullanılır.", "Papyrio \(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "") · The internet is used only for Google, Goodreads and translation.", "Papyrio \(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "") · Internet solo se usa para Google, Goodreads y la traducción.")) }
            }.modifier(PaperList()).navigationTitle(L("Ayarlar", "Settings", "Ajustes")).navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("Bitti", "Done", "Listo")) { dismiss() } } }
                .fileImporter(isPresented: $kindle, allowedContentTypes: [.plainText]) { r in if case .success(let u) = r { Task { await clippings(u) } } }
                .alert(L("Kindle vurguları", "Kindle highlights", "Resaltados del Kindle"), isPresented: Binding(get: { report != nil }, set: { if !$0 { report = nil } })) { Button(L("Tamam", "OK", "Aceptar")) {} } message: { Text(report ?? "") }
        }.navigationViewStyle(.stack)
    }
    private func clippings(_ u: URL) async {
        let ok = u.startAccessingSecurityScopedResource(); defer { if ok { u.stopAccessingSecurityScopedResource() } }
        let t = NativeOps.tempDir.appendingPathComponent("clippings.txt")
        try? FileManager.default.removeItem(at: t)
        do {
            try FileManager.default.copyItem(at: u, to: t)
            let c = try await Core.shared.get(Clippings.self, "kindleImport", t.path)
            var lines = [L("\(c.added) vurgu eklendi, \(c.existing) zaten vardı.", "\(plural(c.added, "highlight")) added, \(c.existing) already there.", "Añadidos: \(plural(c.added, "resaltado", "resaltados")); ya estaban: \(c.existing).")]
            if c.unplaced > 0 { lines.append(L("\(c.unplaced) vurgunun yeri kitapta bulunamadı.", "\(plural(c.unplaced, "highlight")) couldn't be placed in the book.", "No se pudieron situar en el libro: \(plural(c.unplaced, "resaltado", "resaltados")).")) }
            if !c.missing.isEmpty { lines.append(L("Kitaplığında olmayanlar: ", "Not in your library: ", "No están en tu biblioteca: ") + c.missing.prefix(8).joined(separator: ", ")) }
            report = c.entries == 0 ? L("Bu dosyada Kindle vurgusu bulunamadı. Kindle’daki My Clippings.txt dosyasını seç.", "No Kindle highlights in this file. Choose the My Clippings.txt file from your Kindle.", "No hay resaltados del Kindle en este archivo. Elige el archivo My Clippings.txt de tu Kindle.") : lines.joined(separator: "\n")
        } catch { report = error.localizedDescription }
    }
}

/// The reading look outside of a book, with a preview.
private struct DefaultLook: View {
    @EnvironmentObject var store: Store
    @State private var config: ReadingConfig?
    var body: some View {
        ZStack { Ink.paper.ignoresSafeArea(); if config != nil { AdvancedLook(config: Binding(get: { config! }, set: { config = $0; store.snap?.settings.reader = $0; Core.shared.fire("setReader", "", $0.plain) })) } }.onAppear { if config == nil { config = store.settings?.reader } }
    }
}

struct SyncView: View {
    @EnvironmentObject var store: Store
    @Environment(\.openURL) private var openURL
    private struct Device: Codable { let deviceCode: String; let userCode: String; let url: String; var interval: Double; let expiresAt: Double }
    private struct Poll: Decodable { let email: String?; let interval: Double }
    @State private var device: Device?
    @State private var poll: Task<Void, Never>?
    @State private var busy = false

    var body: some View {
        let s = store.snap?.sync
        Form {
            if s?.signedIn == true {
                Section {
                    HStack { Text(L("Hesap", "Account", "Cuenta")); Spacer(); Text(s?.email ?? "").foregroundColor(Ink.soft).lineLimit(1) }
                    HStack { Text(L("Son eşitleme", "Last sync", "Última sincronización")); Spacer(); Text((s?.last ?? 0) > 0 ? Date(timeIntervalSince1970: (s?.last ?? 0) / 1000).formatted(Date.FormatStyle(date: .abbreviated, time: .shortened).locale(uiLocale)) : L("Henüz yok", "Not yet", "Todavía no")).foregroundColor(Ink.soft) }
                    if let r = s?.lastResult, !r.isEmpty { Text(r).font(.footnote).foregroundColor(Ink.soft) }
                    Button { Task { await store.sync() } } label: { HStack { Text(L("Şimdi eşitle", "Sync now", "Sincronizar ahora")); Spacer(); if store.syncing { ProgressView() } } }.disabled(store.syncing)
                    Toggle(L("Kitap dosyalarını da eşitle", "Sync book files too", "Sincronizar también los archivos de los libros"), isOn: Binding(get: { s?.files ?? true }, set: { store.snap?.sync.files = $0; Core.shared.fire("setSyncFiles", $0) }))
                } footer: { Text(L("Kitaplar, okuma yeri, yer imleri, vurgular, notlar, koleksiyonlar ve görünüm; uygulamayı açınca ve kitabı kapatınca kendiliğinden eşitlenir.", "Books, reading position, bookmarks, highlights, notes, collections and appearance sync by themselves when you open the app and close a book.", "Los libros, la posición de lectura, los marcadores, los resaltados, las notas, las colecciones y la apariencia se sincronizan solos al abrir la app y al cerrar un libro.")) }
                Section { Button(L("Google hesabından çık", "Sign out of Google", "Cerrar sesión en Google"), role: .destructive) { Core.shared.fire("googleSignOut") } }
            } else if s?.ready != true {
                Section { Text(L("Bu sürüme Google anahtarı eklenmemiş, bu yüzden giriş kapalı.", "This version has no Google key, so sign-in is off.", "Esta versión no tiene clave de Google, así que no se puede iniciar sesión.")) }
            } else if let d = device {
                Section {
                    VStack(spacing: 10) { Text(L("Google’ın sayfasına bu kodu yaz", "Enter this code on Google's page", "Escribe este código en la página de Google")).foregroundColor(Ink.soft); Text(d.userCode).font(.system(size: 32, weight: .bold, design: .monospaced)).minimumScaleFactor(0.6).lineLimit(1).textSelection(.enabled) }.frame(maxWidth: .infinity).padding(.vertical, 10)
                    Button(L("Kodu kopyala ve Google’ı aç", "Copy the code and open Google", "Copiar el código y abrir Google")) { UIPasteboard.general.string = d.userCode; if let u = URL(string: d.url) { openURL(u) } }
                    HStack { ProgressView(); Text(L("Onayın bekleniyor…", "Waiting for your approval…", "Esperando tu aprobación…")).foregroundColor(Ink.soft) }
                } footer: { Text(L("Onayladıktan sonra Papyrio’ya dön.", "Come back to Papyrio after approving.", "Vuelve a Papyrio después de aprobarlo.")) }
                Section { Button(L("Vazgeç", "Cancel", "Cancelar")) { poll?.cancel(); device = nil } }
            } else {
                Section { Button { Task { await begin() } } label: { HStack { Text(L("Google ile giriş yap", "Sign in with Google", "Iniciar sesión con Google")); Spacer(); if busy { ProgressView() } } }.disabled(busy) } footer: { Text(L("Papyrio yalnızca Drive’ındaki kendi “Papyrio Sync” klasörünü görür. Android ve Mac’te kullandığın hesapla giriş yap.", "Papyrio only sees its own “Papyrio Sync” folder in your Drive. Sign in with the account you use on Android and Mac.", "Papyrio solo ve su propia carpeta “Papyrio Sync” en tu Drive. Inicia sesión con la cuenta que usas en Android y Mac.")) }
            }
        }.modifier(PaperList()).navigationTitle(L("Eşitleme", "Sync", "Sincronizar")).navigationBarTitleDisplayMode(.inline).onDisappear { if store.snap?.sync.signedIn == true { poll?.cancel() } }
    }
    private func begin() async {
        busy = true; defer { busy = false }
        do { device = try await Core.shared.get(Device.self, "googleBegin") } catch { store.errors = [error.localizedDescription]; return }
        poll?.cancel()
        poll = Task {
            while var d = device, !Task.isCancelled {
                try? await Task.sleep(nanoseconds: UInt64(d.interval * 1_000_000))
                if Task.isCancelled { return }
                do {
                    let p = try await Core.shared.get(Poll.self, "googlePoll", d.plain)
                    if p.email != nil { device = nil; await store.refresh(); await store.sync(); return }
                    d.interval = p.interval; device = d
                } catch { device = nil; store.errors = [error.localizedDescription]; return }
            }
        }
    }
}

struct ShelvesView: View {
    @EnvironmentObject var store: Store
    @State private var name = ""
    var body: some View {
        List {
            Section { HStack { TextField(L("Yeni koleksiyon", "New collection", "Nueva colección"), text: $name).onSubmit(add); Button(L("Ekle", "Add", "Añadir"), action: add).disabled(name.trimmingCharacters(in: .whitespaces).isEmpty) } } footer: { Text(L("Kitaba uzun basarak koleksiyona ekleyebilirsin.", "Press and hold a book to add it to a collection.", "Mantén pulsado un libro para añadirlo a una colección.")) }
            Section { ForEach(store.snap?.shelves ?? []) { s in HStack { Text(s.name); Spacer(); Text("\(store.snap?.bookShelves.filter { $0.collectionId == s.id }.count ?? 0)").foregroundColor(Ink.soft) } }.onDelete { i in i.compactMap { store.snap?.shelves[$0].id }.forEach { Core.shared.fire("removeShelf", $0) } } }
        }.modifier(PaperList()).navigationTitle(L("Koleksiyonlar", "Collections", "Colecciones")).navigationBarTitleDisplayMode(.inline)
    }
    private func add() { let n = name.trimmingCharacters(in: .whitespaces); if !n.isEmpty { Core.shared.fire("addShelf", n); name = "" } }
}

struct VocabView: View {
    @EnvironmentObject var store: Store
    @State private var items: [VocabItem] = []
    @State private var query = ""
    @State private var share: SharedItem?
    @State private var editing: VocabItem?
    @State private var meaning = ""
    var body: some View {
        let list = query.isEmpty ? items : items.filter { ($0.word + " " + $0.meaning).localizedCaseInsensitiveContains(query) }
        List {
            if items.isEmpty { Text(L("Okurken bir sözcüğü seçip çevirdiğinde burada birikir.", "Words you select and look up while reading are collected here.", "Aquí se reúnen las palabras que seleccionas y consultas al leer.")).foregroundColor(Ink.soft) }
            ForEach(list) { v in
                Button { meaning = v.meaning; editing = v } label: { VStack(alignment: .leading, spacing: 3) { HStack { Text(v.word).font(.headline).foregroundColor(Ink.text); Spacer(); if v.count > 1 { Text(L("\(v.count) kez", "\(plural(v.count, "time"))", "\(plural(v.count, "vez", "veces"))")).font(.caption).foregroundColor(Ink.soft) } }; if !v.meaning.isEmpty { Text(v.meaning).foregroundColor(Ink.text) }; if !v.bookTitle.isEmpty { Text(v.bookTitle).font(.caption).foregroundColor(Ink.soft) } } }
            }.onDelete { s in let ids = s.map { list[$0].id }; Task { for i in ids { try? await Core.shared.run("vocabRemove", i) }; await load() } }
        }.searchable(text: $query, prompt: L("Sözcük ara", "Search words", "Buscar palabras")).modifier(PaperList()).navigationTitle(L("Sözcük defteri", "Vocabulary notebook", "Cuaderno de vocabulario")).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .primaryAction) { Button { Task { await export() } } label: { Image(systemName: "square.and.arrow.up") }.disabled(items.isEmpty).accessibilityLabel(L("CSV olarak paylaş", "Share as CSV", "Compartir como CSV")) } }
            .sheet(item: $share) { ShareSheet(items: $0.items) }
            .sheet(item: $editing) { v in
                NavigationView { Form { Section(v.word) { TextField(L("Anlam", "Meaning", "Significado"), text: $meaning) } }.modifier(PaperList()).navigationTitle(L("Anlamı düzenle", "Edit meaning", "Editar significado")).navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("Vazgeç", "Cancel", "Cancelar")) { editing = nil } }; ToolbarItem(placement: .confirmationAction) { Button(L("Kaydet", "Save", "Guardar")) { Task { try? await Core.shared.run("vocabEdit", v.id, meaning); await load(); editing = nil } } } }
                }.navigationViewStyle(.stack).modifier(HalfSheet())
            }
            .task { await load() }
    }
    private func load() async { items = (try? await Core.shared.get([VocabItem].self, "vocabList")) ?? [] }
    private func export() async {
        guard let c = try? await Core.shared.get(String.self, "vocabCsv") else { return }
        let u = NativeOps.tempDir.appendingPathComponent(L("Sozcuk defteri.csv", "Vocabulary.csv", "Vocabulario.csv"))
        if (try? c.write(to: u, atomically: true, encoding: .utf8)) != nil { share = SharedItem(items: [u]) }
    }
}

struct StatsView: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    private func number(_ v: String, _ l: String) -> some View { VStack(alignment: .leading, spacing: 4) { Text(v).font(Fonts.serif(24)).lineLimit(1).minimumScaleFactor(0.6); Text(l).font(.footnote).foregroundColor(Ink.soft) }.frame(maxWidth: .infinity, alignment: .leading).padding(16).background(RoundedRectangle(cornerRadius: 18).fill(Ink.card)) }

    var body: some View {
        let h = store.snap?.history ?? [], books = store.snap?.books ?? []
        let cal = Calendar.current, today = cal.startOfDay(for: Date())
        let perDay = Dictionary(grouping: h) { cal.startOfDay(for: Date(timeIntervalSince1970: $0.lastReadAt / 1000)) }.mapValues { $0.reduce(0) { $0 + $1.readingTime } }
        let days = (0..<7).reversed().map { cal.date(byAdding: .day, value: -$0, to: today)! }
        let top = max(days.map { perDay[$0] ?? 0 }.max() ?? 0, 1)
        let byBook = Dictionary(grouping: h, by: \.bookId).mapValues { $0.reduce(0) { $0 + $1.readingTime } }.sorted { $0.value > $1.value }
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible())], spacing: 12) {
                        number(timeText(h.reduce(0) { $0 + $1.readingTime }), L("Toplam okuma", "Total reading", "Lectura total"))
                        number(timeText(perDay[today] ?? 0), L("Bugün", "Today", "Hoy"))
                        number("\(books.filter { $0.readingStatus == "FINISHED" }.count)", L("Tamamlanan kitap", "Books finished", "Libros terminados"))
                        number(L("\(streak(perDay, today)) gün", "\(plural(streak(perDay, today), "day"))", "\(plural(streak(perDay, today), "día", "días"))"), L("Aralıksız okuma", "Reading streak", "Racha de lectura"))
                    }
                    Text(L("Son 7 gün", "Last 7 days", "Últimos 7 días")).font(Fonts.serif(19))
                    HStack(alignment: .bottom, spacing: 10) {
                        ForEach(days, id: \.self) { d in
                            let v = perDay[d] ?? 0
                            VStack(spacing: 6) {
                                Text(v > 0 ? "\(Int(v / 60000))" : "").font(.caption2.monospacedDigit()).foregroundColor(Ink.soft)
                                RoundedRectangle(cornerRadius: 5).fill(v > 0 ? Ink.accent : Ink.line).frame(height: max(4, 110 * v / top))
                                Text(weekday(d)).font(.caption).foregroundColor(Ink.soft)
                            }.frame(maxWidth: .infinity).accessibilityElement(children: .ignore).accessibilityLabel("\(weekday(d)): \(timeText(v))")
                        }
                    }.frame(height: 160, alignment: .bottom)
                    Text(L("Dakika", "Minutes", "Minutos")).font(.caption).foregroundColor(Ink.soft)
                    if !byBook.isEmpty {
                        Text(L("Kitaplara göre", "By book", "Por libro")).font(Fonts.serif(19))
                        ForEach(byBook.prefix(20), id: \.key) { id, ms in if let b = store.book(id) { HStack { Text(b.title).lineLimit(1); Spacer(); Text(timeText(ms)).foregroundColor(Ink.soft) } } }
                    }
                }.padding(20)
            }.foregroundColor(Ink.text).background(Ink.paper.ignoresSafeArea()).navigationTitle(L("Okuma istatistikleri", "Reading statistics", "Estadísticas de lectura")).navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("Bitti", "Done", "Listo")) { dismiss() } } }
        }.navigationViewStyle(.stack)
    }
    private func weekday(_ d: Date) -> String { let f = DateFormatter(); f.locale = uiLocale; f.dateFormat = "EEE"; return f.string(from: d) }
    private func streak(_ days: [Date: Double], _ today: Date) -> Int {
        let cal = Calendar.current
        var n = 0, d = (days[today] ?? 0) > 0 ? today : cal.date(byAdding: .day, value: -1, to: today)!
        while (days[d] ?? 0) > 0 { n += 1; d = cal.date(byAdding: .day, value: -1, to: d)! }
        return n
    }
}

private struct LicensesView: View {
    private let files = ["fonts/Literata-OFL.txt", "fonts/Lora-OFL.txt", "fonts/Merriweather-OFL.txt", "fonts/SourceSans-OFL.txt", "fonts/Atkinson-OFL.txt", "dict/LICENSE.txt", "dict/LICENSE-freedict-spa.txt", "dict/LICENSE-wiktionary.txt", "dict/LICENSE-wordnet.txt"]
    var body: some View {
        List(files, id: \.self) { f in
            let name = (f as NSString).lastPathComponent.replacingOccurrences(of: ".txt", with: "")
            NavigationLink(name) { ScrollView { Text((try? String(contentsOfFile: Bundle.main.bundlePath + "/" + f, encoding: .utf8)) ?? "").font(.footnote).padding() }.navigationTitle(name) }
        }.modifier(PaperList()).navigationTitle(L("Lisanslar", "Licenses", "Licencias")).navigationBarTitleDisplayMode(.inline)
    }
}
