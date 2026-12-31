import SwiftUI

/// Any JSON value, for the parts of the settings this app passes through untouched.
enum JSONValue: Codable, Equatable {
    case null, bool(Bool), number(Double), string(String), array([JSONValue]), object([String: JSONValue])
    init(from d: Decoder) throws {
        let c = try d.singleValueContainer()
        if c.decodeNil() { self = .null } else if let v = try? c.decode(Bool.self) { self = .bool(v) } else if let v = try? c.decode(Double.self) { self = .number(v) }
        else if let v = try? c.decode(String.self) { self = .string(v) } else if let v = try? c.decode([JSONValue].self) { self = .array(v) }
        else { self = .object(try c.decode([String: JSONValue].self)) }
    }
    func encode(to e: Encoder) throws {
        var c = e.singleValueContainer()
        switch self {
        case .null: try c.encodeNil()
        case .bool(let v): try c.encode(v)
        case .number(let v): try c.encode(v)
        case .string(let v): try c.encode(v)
        case .array(let v): try c.encode(v)
        case .object(let v): try c.encode(v)
        }
    }
}

extension Encodable {
    /// The value as JSONSerialization objects, ready to be an argument of a core call.
    var plain: Any { (try? JSONSerialization.jsonObject(with: JSONEncoder().encode(self), options: .fragmentsAllowed)) ?? NSNull() }
}

struct Palette: Codable, Equatable { var background, text, link, visited, search, selection: String }

/// Mirrors ReaderSettings of the Android app; the JSON is shared by all devices.
struct ReaderSettings: Codable, Equatable {
    var effect: String, speed: String, scrollType: String, keepScreenOn: Bool, volumeKeys: Bool
    var marginLeft: Double, marginRight: Double, marginTop: Double, marginBottom: Double
    var fontFamily: String, fontVariant: String, fontSize: Double, lineSpacing: Double, paragraphSpacing: Double, firstLineIndent: Double
    var align: String, hyphenation: Bool, useBookCss: Bool, userOverridesBook: Bool
    var theme: String, palettes: [String: Palette], backgroundImage: String
    var showNavBar: Bool, navBarHeight: Double, showProgress: Bool, progressHeight: Double, progressColor: String, navTextColor: String
    var indicator: String, chapterMarks: Bool, showTime: Bool, showBattery: Bool, showPageNumbers: Bool, orientation: String

    static let day = Palette(background: "#FFFFFF", text: "#1C1B1F", link: "#1A5FB4", visited: "#7B3FA0", search: "#FFE066", selection: "#B3D4FF")
    static let sepia = Palette(background: "#F5ECD9", text: "#4A3B2A", link: "#8A4B12", visited: "#7A4A63", search: "#F2C94C", selection: "#E3C9A0")
    static let night = Palette(background: "#121316", text: "#C9C7C2", link: "#7FB4FF", visited: "#C39BE0", search: "#7A6200", selection: "#2F4F7A")
    func palette(_ t: String) -> Palette { palettes[t] ?? (t == "SEPIA" ? Self.sepia : t == "NIGHT" ? Self.night : Self.day) }
    var palette: Palette { palette(theme) }
}

struct StyleValue: Codable, Equatable {
    var fontFamily: String?, size: Double?, italic: Bool?, bold: Bool?, color: String?, background: String?, align: String?, margin: Double?, padding: Double?, lineSpacing: Double?
    var isEmpty: Bool { self == StyleValue() }
}
struct Styles: Codable, Equatable { var map: [String: StyleValue] }
struct ReadingConfig: Codable, Equatable { var reader: ReaderSettings; var styles: Styles }

struct AppSettings: Decodable, Equatable {
    var uiTheme: String, grid: Bool, sort: String, openLastBook: Bool, speechRate: Double, warmMode: String, warmth: Double, pdfTheme: Bool
    var pdfKeepZoom: Bool?
    var iosPdfMode: String?, iosDict: String?, iosVoice: String?
    var reader: ReadingConfig
}

struct Book: Decodable, Identifiable, Equatable {
    let id: Int
    var title: String, author: String, fileType: String, fingerprint: String, fileName: String, fileSize: Double
    var totalPages: Double, currentPage: Double, progress: Double, addedAt: Double, lastOpenedAt: Double, readingStatus: String
    var description: String, publisher: String, language: String, format: String, publishDate: String, hasCover: Bool
    var cover: URL? { hasCover ? NativeOps.coverURL(fingerprint) : nil }
    var writer: String { author.isEmpty ? L("Bilinmeyen yazar", "Unknown author", "Autor desconocido") : author }
    var statusLabel: String { ReadingStatus(rawValue: readingStatus)?.label ?? "" }
}
enum ReadingStatus: String, CaseIterable { case TO_READ, READING, FINISHED
    var label: String { self == .TO_READ ? L("Okunacak", "To read", "Por leer") : self == .READING ? L("Okunuyor", "Reading", "Leyendo") : L("Tamamlandı", "Finished", "Terminados") }
}
extension NativeOps { nonisolated static func coverURL(_ fp: String) -> URL { FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("Papyrio/covers/\(fp).jpg") } }

struct Shelf: Decodable, Identifiable, Equatable { let id: Int; let name: String }
struct BookShelf: Decodable, Equatable { let bookId: Int; let collectionId: Int }
struct HistoryItem: Decodable, Equatable { let bookId: Int; let readingTime: Double; let lastReadAt: Double }
struct SyncState: Decodable, Equatable { var files: Bool; var deviceName: String; var last: Double; var lastResult: String; var signedIn: Bool; var email: String; var ready: Bool }
struct StyleType: Decodable, Identifiable, Equatable { let name: String; let label: String; var id: String { name } }
struct DictInfo: Decodable, Identifiable, Equatable { let id: String; let label: String; let credit: String }

struct Snapshot: Decodable {
    var books: [Book], shelves: [Shelf], bookShelves: [BookShelf], settings: AppSettings, history: [HistoryItem], sync: SyncState
    var families: [String], userFamilies: [String], styleTypes: [StyleType], dicts: [DictInfo]
}

struct TocItem: Decodable, Equatable { let title: String; let depth: Int; let location: String }
struct Bookmark: Decodable, Identifiable, Equatable { let id: Int; let location: String; let title: String; let createdAt: Double }
struct Highlight: Decodable, Identifiable, Equatable {
    let id: Int; let selectedText: String; let location: String; let color: String; var note: String?; let createdAt: Double
    var hasNote: Bool { !(note ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
}
struct Annotations: Decodable { let bookmarks: [Bookmark]; let highlights: [Highlight] }
struct OpenedBook: Decodable {
    let id: Int, type: String, title: String, author: String, location: String, language: String, file: String
    let bookmarks: [Bookmark], highlights: [Highlight]
    let token: String?, chapters: [String]?, toc: [TocItem]?, starts: [Int]?, lengths: [Int]?
}
struct SearchHit: Decodable, Identifiable, Equatable { let location, before, match, after, label: String; var id: String { location } }
struct ImportResult: Decodable { let added: [Int]; let duplicates: [Int]; let errors: [String] }
struct DictEntry: Decodable, Equatable { let headword: String; let short: String; let lines: [String] }
struct VocabItem: Decodable, Identifiable, Equatable { let id: Int; let word: String; var meaning: String; let bookTitle: String; let createdAt: Double; let count: Int }
struct Sentence: Decodable, Equatable { let s: Int; let e: Int; let t: String }
struct GoodreadsBook: Decodable, Identifiable, Equatable {
    let bookId: Int; let title: String; let author: String; let shelf: String; let cover: String; let avg: Double; let my: Int; let pages: Int; let published: String; let link: String; let readAt: Double
    var id: Int { bookId }
}
struct GoodreadsState: Decodable { let userId: String; let lastAt: Double; let message: String; let books: [GoodreadsBook]; let error: String? }

extension Color {
    init(hex: String) {
        var v: UInt64 = 0
        let s = hex.hasPrefix("#") ? String(hex.dropFirst()) : hex
        Scanner(string: String(s.prefix(6))).scanHexInt64(&v)
        self.init(.sRGB, red: Double(v >> 16 & 255) / 255, green: Double(v >> 8 & 255) / 255, blue: Double(v & 255) / 255)
    }
    var hexString: String {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        UIColor(self).getRed(&r, green: &g, blue: &b, alpha: &a)
        let c = { (x: CGFloat) in Int((min(max(x, 0), 1) * 255).rounded()) }
        return String(format: "#%02X%02X%02X", c(r), c(g), c(b))
    }
}
func dayText(_ ms: Double) -> String { let f = DateFormatter(); f.locale = uiLocale; f.dateStyle = .long; return f.string(from: Date(timeIntervalSince1970: ms / 1000)) }
func timeText(_ ms: Double) -> String { let m = Int(ms / 60000); return m >= 60 ? L("\(m / 60) sa \(m % 60) dk", "\(m / 60) h \(m % 60) min", "\(m / 60) h \(m % 60) min") : L("\(m) dk", "\(m) min", "\(m) min") }
