import SwiftUI
import UniformTypeIdentifiers

let sortNames = [("RECENT", "Son okunan"), ("ADDED", "Eklenme"), ("TITLE", "Ad"), ("AUTHOR", "Yazar"), ("PROGRESS", "İlerleme")]
private let bookTypes: [UTType] = [.epub, .pdf, .plainText, .rtf, .html] + ["mobi", "azw", "azw3", "prc", "doc", "docx", "txt", "htm"].compactMap { UTType(filenameExtension: $0) }

struct LibraryView: View {
    @EnvironmentObject var store: Store
    @State private var query = ""
    @State private var status = ""
    @State private var shelf = 0
    @State private var picking = false
    @State private var detail: Book?
    @State private var removing: Book?
    @State private var page: Page?
    enum Page: String, Identifiable { case settings, stats, goodreads; var id: String { rawValue } }

    private func fold(_ s: String) -> String { s.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: Locale(identifier: "tr_TR")).replacingOccurrences(of: "ı", with: "i") }

    private var shown: [Book] {
        guard let s = store.snap else { return [] }
        let members = Set(s.bookShelves.filter { $0.collectionId == shelf }.map(\.bookId)), q = fold(query.trimmingCharacters(in: .whitespaces))
        let list = s.books.filter { (status.isEmpty || $0.readingStatus == status) && (shelf == 0 || members.contains($0.id)) && (q.isEmpty || fold($0.title + " " + $0.author).contains(q)) }
        let tr = Locale(identifier: "tr_TR")
        switch s.settings.sort {
        case "ADDED": return list.sorted { $0.addedAt > $1.addedAt }
        case "TITLE": return list.sorted { $0.title.compare($1.title, options: [.caseInsensitive, .numeric], range: nil, locale: tr) == .orderedAscending }
        case "AUTHOR": return list.sorted { $0.author.compare($1.author, options: .caseInsensitive, range: nil, locale: tr) == .orderedAscending }
        case "PROGRESS": return list.sorted { $0.progress > $1.progress }
        default: return list.sorted { max($0.lastOpenedAt, $0.addedAt) > max($1.lastOpenedAt, $1.addedAt) }
        }
    }

    var body: some View {
        let all = store.snap?.books ?? [], grid = store.settings?.grid ?? true, list = shown
        let recent = all.filter { $0.lastOpenedAt > 0 && $0.readingStatus != "FINISHED" }.sorted { $0.lastOpenedAt > $1.lastOpenedAt }.prefix(8)
        ZStack(alignment: .bottomTrailing) {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    header(all)
                    if store.importing { ProgressView("Kitaplar ekleniyor…").frame(maxWidth: .infinity) }
                    if !all.isEmpty {
                        search
                        if !recent.isEmpty && status.isEmpty && shelf == 0 && query.isEmpty { continueCards(Array(recent)) }
                        chips
                        sortRow(grid)
                    }
                    if list.isEmpty { empty(all.isEmpty) }
                    else if grid {
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 96, maximum: 160), spacing: 16, alignment: .top)], spacing: 22) { ForEach(list) { b in cell(b) { GridCell(book: b) } } }
                    } else { LazyVStack(spacing: 14) { ForEach(list) { b in cell(b) { RowCell(book: b) } } } }
                }.padding(.horizontal, 20).padding(.top, 8).padding(.bottom, 110)
            }
            if !all.isEmpty {
                Button { picking = true } label: {
                    Label("Kitap ekle", systemImage: "plus").font(.headline).foregroundColor(Ink.paper).padding(.horizontal, 22).frame(height: 54).background(Capsule().fill(Ink.accent)).shadow(color: .black.opacity(0.18), radius: 8, y: 3)
                }.padding(20).accessibilityIdentifier("addBook")
            }
        }
        .foregroundColor(Ink.text)
        .fileImporter(isPresented: $picking, allowedContentTypes: bookTypes, allowsMultipleSelection: true) { r in if case .success(let u) = r { Task { await store.add(u) } } }
        .sheet(item: $detail) { b in BookDetail(bookId: b.id) { detail = nil; removing = b }.environmentObject(store) }
        .sheet(item: $page) { p in
            Group {
                switch p {
                case .settings: SettingsView()
                case .stats: StatsView()
                case .goodreads: GoodreadsView()
                }
            }.environmentObject(store).tint(Ink.accent)
        }
        .confirmationDialog(removing.map { "“\($0.title)” kaldırılsın mı?" } ?? "", isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }), titleVisibility: .visible) {
            Button("Kitaplıktan kaldır", role: .destructive) { if let b = removing { Core.shared.fire("removeBook", b.id) }; removing = nil }
            Button("Vazgeç", role: .cancel) { removing = nil }
        } message: { Text(store.snap?.sync.signedIn == true ? "Yer imleri ve notlarıyla birlikte, eşitlenen diğer cihazlardan da kaldırılır." : "Yer imleri ve notları da silinir.") }
    }

    private func header(_ all: [Book]) -> some View {
        HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                Text("Kitaplığım").font(Fonts.serif(29, .largeTitle)).lineLimit(1).minimumScaleFactor(0.7).accessibilityAddTraits(.isHeader)
                if !all.isEmpty { Text("\(all.count) kitap · \(all.filter { $0.readingStatus == "READING" }.count) okunuyor").font(.subheadline).foregroundColor(Ink.soft) }
            }
            Spacer(minLength: 0)
            RoundButton(icon: "books.vertical", label: "Goodreads", accent: true) { page = .goodreads }
            RoundButton(icon: "chart.bar", label: "Okuma istatistikleri") { page = .stats }
            RoundButton(icon: "gearshape", label: "Ayarlar") { page = .settings }
        }
    }
    private var search: some View {
        HStack(spacing: 10) {
            Image(systemName: "magnifyingglass").foregroundColor(Ink.soft)
            TextField("Kitap veya yazar ara", text: $query).autocorrectionDisabled().submitLabel(.search)
            if !query.isEmpty { Button { query = "" } label: { Image(systemName: "xmark.circle.fill").foregroundColor(Ink.soft) }.accessibilityLabel("Aramayı temizle") }
        }.padding(.horizontal, 16).frame(height: 46).background(Capsule().fill(Ink.card))
    }
    private var chips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                Pill(label: "Tümü", on: status.isEmpty && shelf == 0) { status = ""; shelf = 0 }
                ForEach(ReadingStatus.allCases, id: \.self) { s in Pill(label: s.label, on: status == s.rawValue) { status = status == s.rawValue ? "" : s.rawValue } }
                ForEach(store.snap?.shelves ?? []) { s in Pill(label: s.name, on: shelf == s.id) { shelf = shelf == s.id ? 0 : s.id } }
            }.padding(.horizontal, 20)
        }.padding(.horizontal, -20)
    }
    private func sortRow(_ grid: Bool) -> some View {
        HStack {
            Text("Kitaplar").font(Fonts.serif(21)).accessibilityAddTraits(.isHeader)
            Spacer()
            Menu {
                ForEach(sortNames, id: \.0) { s in Button { store.set("sort", s.0) } label: { if store.settings?.sort == s.0 { Label(s.1, systemImage: "checkmark") } else { Text(s.1) } } }
            } label: { Label(sortNames.first { $0.0 == store.settings?.sort }?.1 ?? "", systemImage: "arrow.up.arrow.down").font(.subheadline.weight(.medium)).frame(height: 44) }
            Button { store.set("grid", !grid) } label: { Image(systemName: grid ? "list.bullet" : "square.grid.2x2").frame(width: 44, height: 44) }.accessibilityLabel(grid ? "Liste görünümü" : "Izgara görünümü")
        }
    }
    private func empty(_ none: Bool) -> some View {
        VStack(spacing: 14) {
            Image(systemName: "book").font(.system(size: 40)).foregroundColor(Ink.accent).frame(width: 96, height: 96).background(Circle().fill(Ink.accentCard))
            Text(none ? "İlk kitabını ekle" : "Eşleşen kitap yok").font(Fonts.serif(21))
            if none && !store.importing {
                Text("EPUB, MOBI, PDF, DOCX, DOC, RTF, TXT veya HTML").font(.subheadline).foregroundColor(Ink.soft).multilineTextAlignment(.center)
                Button { picking = true } label: { Text("Kitap ekle").font(.headline).foregroundColor(Ink.paper).padding(.horizontal, 26).frame(height: 50).background(Capsule().fill(Ink.accent)) }.accessibilityIdentifier("addBook")
                if store.snap?.sync.signedIn != true { Button("Google Drive’daki kitaplığımı getir") { page = .settings }.font(.subheadline.weight(.medium)).frame(height: 44) }
            }
        }.frame(maxWidth: .infinity).padding(.top, 70)
    }
    private func continueCards(_ books: [Book]) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 12) {
                ForEach(books) { b in
                    Button { store.openBook = b.id } label: {
                        HStack(spacing: 16) {
                            Cover(book: b).frame(width: 76)
                            VStack(alignment: .leading, spacing: 5) {
                                Text("Okumaya devam et").font(.caption.weight(.semibold)).foregroundColor(Ink.accent)
                                Text(b.title).font(Fonts.serif(17, .headline)).lineLimit(2).multilineTextAlignment(.leading)
                                Text(b.writer).font(.footnote).foregroundColor(Ink.soft).lineLimit(1)
                                HStack(spacing: 10) { Bar(value: b.progress); Text("%\(Int(b.progress * 100))").font(.caption.weight(.medium).monospacedDigit()) }.padding(.top, 6)
                            }.frame(maxWidth: .infinity, alignment: .leading)
                        }.padding(16).frame(width: min(UIScreen.main.bounds.width - (books.count == 1 ? 40 : 72), 420)).background(RoundedRectangle(cornerRadius: 24).fill(Ink.accentCard))
                    }.buttonStyle(.plain)
                }
            }.padding(.horizontal, 20)
        }.padding(.horizontal, -20)
    }

    private func cell<V: View>(_ b: Book, @ViewBuilder _ content: () -> V) -> some View {
        Button { store.openBook = b.id } label: { content() }.buttonStyle(.plain).accessibilityElement(children: .ignore).accessibilityAddTraits(.isButton)
            .accessibilityLabel("\(b.title), \(b.writer), \(b.fileType), yüzde \(Int(b.progress * 100))").accessibilityIdentifier("book")
            .contextMenu {
                Button { detail = b } label: { Label("Kitap detayları", systemImage: "info.circle") }
                Menu("Okuma durumu") { ForEach(ReadingStatus.allCases, id: \.self) { s in Button { Core.shared.fire("updateBook", b.id, ["readingStatus": s.rawValue]) } label: { if s.rawValue == b.readingStatus { Label(s.label, systemImage: "checkmark") } else { Text(s.label) } } } }
                if let shelves = store.snap?.shelves, !shelves.isEmpty {
                    Menu("Koleksiyonlar") { ForEach(shelves) { s in
                        let on = store.snap?.bookShelves.contains { $0.bookId == b.id && $0.collectionId == s.id } ?? false
                        Button { Core.shared.fire("setShelf", b.id, s.id, !on) } label: { if on { Label(s.name, systemImage: "checkmark") } else { Text(s.name) } }
                    } }
                }
                Button(role: .destructive) { removing = b } label: { Label("Kitaplıktan kaldır", systemImage: "trash") }
            }
    }
}

/// The cover picture, or a cloth-bound cover with the title when the book has none.
struct Cover: View {
    let book: Book
    @State private var image: UIImage?
    private static let cache = NSCache<NSString, UIImage>()
    private static let cloth = ["#5B4636", "#3F5360", "#6B4A4A", "#4C5B45", "#574C66", "#7A6136"]
    var body: some View {
        ZStack {
            if let i = image { Image(uiImage: i).resizable().aspectRatio(contentMode: .fill) }
            else {
                Color(hex: Self.cloth[(Int(book.fingerprint.prefix(4), radix: 16) ?? 0) % Self.cloth.count])
                Text(book.title).font(.custom("Literata-Bold", size: 12)).foregroundColor(Color(hex: "#F6EBD6")).multilineTextAlignment(.center).lineLimit(5).padding(8)
            }
        }
        .aspectRatio(2 / 3, contentMode: .fit).clipShape(RoundedRectangle(cornerRadius: 6)).overlay(RoundedRectangle(cornerRadius: 6).stroke(Ink.text.opacity(0.10))).shadow(color: .black.opacity(0.16), radius: 4, y: 2)
        .task(id: book.hasCover) {
            guard let u = book.cover else { return }
            let key = book.fingerprint as NSString
            if let c = Self.cache.object(forKey: key) { image = c; return }
            let loaded = await Task.detached { UIImage(contentsOfFile: u.path)?.preparingForDisplay() }.value
            if let l = loaded { Self.cache.setObject(l, forKey: key); image = l }
        }
    }
}

private struct GridCell: View {
    let book: Book
    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Cover(book: book).padding(.bottom, 6)
            Text(book.title).font(.subheadline.weight(.semibold)).lineLimit(2).multilineTextAlignment(.leading)
            Text(book.writer).font(.caption).foregroundColor(Ink.soft).lineLimit(1)
            if book.progress > 0 { Bar(value: book.progress).padding(.top, 4) }
        }
    }
}
private struct RowCell: View {
    let book: Book
    var body: some View {
        HStack(spacing: 16) {
            Cover(book: book).frame(width: 54)
            VStack(alignment: .leading, spacing: 3) {
                Text(book.title).font(Fonts.serif(16, .headline)).lineLimit(2).multilineTextAlignment(.leading)
                Text(book.writer).font(.footnote).foregroundColor(Ink.soft).lineLimit(1)
                Text("\(book.fileType) · \(book.statusLabel) · %\(Int(book.progress * 100))").font(.caption).foregroundColor(Ink.soft)
                Bar(value: book.progress).padding(.top, 3)
            }.frame(maxWidth: .infinity, alignment: .leading)
        }.contentShape(Rectangle())
    }
}

struct BookDetail: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    let bookId: Int
    let remove: () -> Void
    @State private var share: SharedItem?
    @State private var title = ""
    @State private var author = ""

    var body: some View {
        NavigationView {
            if let b = store.book(bookId) {
                List {
                    HStack(alignment: .top, spacing: 18) {
                        Cover(book: b).frame(width: 96)
                        VStack(alignment: .leading, spacing: 6) {
                            Text(b.title).font(Fonts.serif(20)); Text(b.writer).foregroundColor(Ink.soft)
                            Button { dismiss(); store.openBook = b.id } label: { Text(b.lastOpenedAt > 0 ? "Devam et" : "Oku").font(.headline).foregroundColor(Ink.paper).padding(.horizontal, 22).frame(height: 44).background(Capsule().fill(Ink.accent)) }.buttonStyle(.plain).padding(.top, 6)
                        }
                    }.padding(8).listRowBackground(Color.clear).listRowInsets(EdgeInsets())
                    Section("Bilgiler") {
                        TextField("Ad", text: $title).onSubmit { save(b) }
                        TextField("Yazar", text: $author).onSubmit { save(b) }
                        Picker("Durum", selection: Binding(get: { b.readingStatus }, set: { Core.shared.fire("updateBook", b.id, ["readingStatus": $0]) })) { ForEach(ReadingStatus.allCases, id: \.rawValue) { Text($0.label).tag($0.rawValue) } }
                        row("İlerleme", "%\(Int(b.progress * 100))")
                        row("Okuma süresi", timeText(store.snap?.history.filter { $0.bookId == b.id }.reduce(0) { $0 + $1.readingTime } ?? 0))
                        row("Biçim", b.format.isEmpty ? b.fileType : b.format)
                        row("Boyut", ByteCountFormatter.string(fromByteCount: Int64(b.fileSize), countStyle: .file))
                        if !b.publisher.isEmpty { row("Yayınevi", b.publisher) }
                        if !b.language.isEmpty { row("Dil", b.language) }
                        row("Eklenme", dayText(b.addedAt))
                    }
                    if let shelves = store.snap?.shelves, !shelves.isEmpty {
                        Section("Koleksiyonlar") { ForEach(shelves) { s in
                            Toggle(s.name, isOn: Binding(get: { store.snap?.bookShelves.contains { $0.bookId == b.id && $0.collectionId == s.id } ?? false }, set: { Core.shared.fire("setShelf", b.id, s.id, $0) }))
                        } }
                    }
                    if !b.description.isEmpty { Section("Açıklama") { Text(b.description).font(.subheadline) } }
                    Section {
                        Button("Vurguları ve notları paylaş") { Task { await shareNotes(b) } }
                        Button("Kitap dosyasını paylaş") { Task { if let p = try? await Core.shared.get(String.self, "bookFile", b.id) { shareFile(p, b) } } }
                        Button("Kitaplıktan kaldır", role: .destructive, action: remove)
                    }
                }
                .modifier(PaperList()).navigationTitle("Kitap detayları").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Bitti") { save(b); dismiss() } } }
                .onAppear { title = b.title; author = b.author }
                .sheet(item: $share) { ShareSheet(items: $0.items) }
            }
        }.navigationViewStyle(.stack).tint(Ink.accent)
    }
    private func row(_ k: String, _ v: String) -> some View { HStack { Text(k); Spacer(); Text(v).foregroundColor(Ink.soft) } }
    private func save(_ b: Book) {
        let t = title.trimmingCharacters(in: .whitespaces), a = author.trimmingCharacters(in: .whitespaces)
        if !t.isEmpty, t != b.title || a != b.author { Core.shared.fire("updateBook", b.id, ["title": t, "author": a]) }
    }
    private struct Notes: Decodable { let name: String; let text: String }
    private func shareNotes(_ b: Book) async {
        guard let n = try? await Core.shared.get(Notes.self, "highlightsText", b.id) else { return }
        let u = NativeOps.tempDir.appendingPathComponent(n.name)
        if (try? n.text.write(to: u, atomically: true, encoding: .utf8)) != nil { share = SharedItem(items: [u]) }
    }
    /// Shares a copy with a readable name; the library names files after their hash.
    private func shareFile(_ path: String, _ b: Book) {
        let ext = (path as NSString).pathExtension
        let name = b.title.components(separatedBy: CharacterSet(charactersIn: "/\\:?*\"<>|")).joined(separator: " ")
        let u = NativeOps.tempDir.appendingPathComponent(String(name.prefix(80)) + "." + ext)
        try? FileManager.default.removeItem(at: u)
        if (try? FileManager.default.copyItem(atPath: path, toPath: u.path)) != nil { share = SharedItem(items: [u]) }
    }
}
