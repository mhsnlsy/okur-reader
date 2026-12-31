import SwiftUI
import WebKit

struct Position: Equatable { var location: String; var progress: Double; var page: Int; var total: Int; var approx: Bool; var title: String; var unit: Int; var units: Int; var end = "" }
/// A newer place that a sync brought from another device.
struct Elsewhere: Decodable, Equatable { let location: String; let progress: Double }
/// A note shown over the page; `go` leads to its place in the book.
struct Footnote { let text: String; let go: (() -> Void)? }
/// Selected text; `top` and `bottom` are fractions of the page area.
struct Selected: Equatable { var text: String; var location: String; var start: Int; var top: Double; var bottom: Double }

/// What the reader screen needs from the two kinds of books: flowing text (EPUB, MOBI, documents) and PDF.
@MainActor
protocol PageEngine: AnyObject {
    var view: UIView { get }
    var units: Int { get }
    var unit: Int { get }
    var toc: [TocItem] { get }
    func go(_ location: String)
    func seek(_ fraction: Double)
    func turn(_ forward: Bool)
    func apply(_ config: ReadingConfig)
    func highlightsChanged()
    func clearSelection()
    func search(_ query: String) async -> [SearchHit]
    func show(_ hit: SearchHit?)
    func excerpt() async -> String
    func sentences(_ unit: Int) async -> [Sentence]
    /// First character on screen, for starting to read aloud there.
    var offset: Int { get }
    func speak(_ s: Sentence?, unit: Int)
    func close()
}

/// One open book.
@MainActor
final class Reader: ObservableObject {
    let id: Int
    let info: OpenedBook
    let store: Store
    @Published var position: Position?
    @Published var bookmarks: [Bookmark]
    @Published var highlights: [Highlight] { didSet { engine?.highlightsChanged() } }
    @Published var selection: Selected?
    @Published var footnote: Footnote?
    @Published var editing: Highlight?
    @Published var link: URL?
    @Published var bars = false
    @Published var origin: String?
    @Published var elsewhere: Elsewhere?
    private var passed = ""
    @Published var config: ReadingConfig { didSet { if config != oldValue { engine.apply(config) } } }
    private(set) var engine: PageEngine!
    private(set) lazy var speech = Speech(self)
    private var saving: Task<Void, Never>?
    private var since = Date()
    private var elapsed: TimeInterval = 0
    private var active = true
    private var closed = false

    init(info: OpenedBook, store: Store, config: ReadingConfig) throws {
        id = info.id; self.info = info; self.store = store; self.config = config
        bookmarks = info.bookmarks; highlights = info.highlights
        engine = info.type == "PDF" ? try PdfEngine(self) : ReflowEngine(self)
        engine.apply(config)
        engine.highlightsChanged()
    }

    func moved(_ p: Position) {
        guard p != position else { return }
        position = p
        saving?.cancel()
        saving = Task { try? await Task.sleep(nanoseconds: 700_000_000); if !Task.isCancelled { save() } }
    }
    func save() {
        saving?.cancel(); saving = nil
        guard let p = position else { return }
        Core.shared.fire("savePosition", id, p.location, p.progress, p.page, p.total, p.end)
    }
    /// After a sync: was another device read further on? The reader decides whether to go there.
    func lookElsewhere() async {
        save()
        let e = try? await Core.shared.find(Elsewhere.self, "elsewhere", id)
        elsewhere = e?.location == passed ? nil : e
    }
    func leaveElsewhere(go: Bool) {
        guard let e = elsewhere else { return }
        passed = e.location; elsewhere = nil
        if go { jump(e.location) }
    }

    /// Fractions of the page. The top fifth never turns the page: it belongs to the menu, over its whole width.
    func tap(_ x: Double, _ y: Double) {
        if selection != nil { engine.clearSelection(); selection = nil; return }
        if footnote != nil { footnote = nil; return }
        if bars { withAnimation(.easeOut(duration: 0.2)) { bars = false }; return }
        let taps = config.reader.scrollType != "SWIPE" && y >= 0.2
        if taps && x < 0.25 { engine.turn(false) } else if taps && x > 0.75 { engine.turn(true) } else { withAnimation(.easeOut(duration: 0.2)) { bars = true } }
    }

    /// Jumps from a list or a link and remembers where the reader came from.
    func jump(_ location: String, remember: Bool = true) {
        if remember { origin = position?.location }
        engine.go(location)
    }

    // MARK: marks

    func reloadMarks() async {
        guard let d = try? await Core.shared.get(Annotations.self, "bookData", id) else { return }
        bookmarks = d.bookmarks
        if highlights != d.highlights { highlights = d.highlights }
    }
    func highlight(_ color: String, note: String = "") async {
        guard let s = selection else { return }
        selection = nil
        engine.clearSelection()
        do { try await Core.shared.run("addHighlight", ["bookId": id, "selectedText": s.text, "location": s.location, "color": color, "note": note]) } catch { store.errors = [error.localizedDescription] }
        await reloadMarks()
    }
    /// The bookmark on the visible page, if there is one.
    var currentBookmark: Bookmark? {
        guard let p = position else { return nil }
        let here = p.location.split(separator: ":").compactMap { Int($0) }
        return bookmarks.first { b in
            let l = b.location.split(separator: ":").compactMap { Int($0) }
            guard l.count > 1, here.count > 1, l[0] == here[0] else { return false }
            return info.type == "PDF" || (l[1] >= here[1] && l[1] < max((engine as? ReflowEngine)?.visibleEnd ?? 0, here[1] + 1))
        }
    }
    func toggleBookmark() async {
        if let b = currentBookmark { try? await Core.shared.run("removeBookmark", b.id) }
        else if let p = position {
            var title = await engine.excerpt()
            if title.isEmpty { title = p.title.isEmpty ? L("Sayfa \(p.page)", "Page \(p.page)", "Página \(p.page)") : p.title }
            try? await Core.shared.run("addBookmark", id, p.location, title)
        }
        await reloadMarks()
    }

    // MARK: life

    func pause() {
        if active { elapsed += Date().timeIntervalSince(since); active = false }
        save()
    }
    func resume() { if !active { since = Date(); active = true } }

    func close() {
        guard !closed else { return }
        closed = true
        speech.stop()
        pause()
        if elapsed > 10 { Core.shared.fire("addHistory", id, position?.location ?? "", Int(elapsed * 1000)) }
        engine.close()
        if let t = info.token { Core.shared.fire("closeBook", t) }
        Core.shared.fire("flush")
    }
}

// MARK: - flowing text

/// The system's own selection menu is replaced by the reader's.
private final class BookWeb: WKWebView {
    override func canPerformAction(_ action: Selector, withSender sender: Any?) -> Bool { false }
    override func buildMenu(with builder: UIMenuBuilder) {
        super.buildMenu(with: builder)
        for m: UIMenu.Identifier in [.standardEdit, .lookup, .share, .learn, .find, .format, .replace, .speech] { builder.remove(menu: m) }
    }
}

private final class PageHost: UIView {
    var resized: (() -> Void)?
    private var last = CGSize.zero
    override func layoutSubviews() {
        super.layoutSubviews()
        if bounds.size != last { last = bounds.size; resized?() }
    }
}

final class WeakHandler: NSObject, WKScriptMessageHandler {
    let block: (String) -> Void
    init(_ block: @escaping (String) -> Void) { self.block = block }
    func userContentController(_ c: WKUserContentController, didReceive m: WKScriptMessage) { if let s = m.body as? String { block(s) } }
}

/// Chapters are laid out by reader.js in screen-sized columns: the same paginator as on Android and the Mac, so a position means
/// the same sentence on every device. Port of ReflowController.kt.
@MainActor
final class ReflowEngine: NSObject, PageEngine, WKNavigationDelegate {
    private struct Start { var offset = 0; var anchor: String?; var last = false
        var args: [String: Any] { ["offset": offset, "anchor": anchor ?? NSNull(), "last": last] }
    }
    private struct Event: Decodable {
        let type: String
        var page: Int?, pages: Int?, offset: Int?, visibleEnd: Int?, x: Double?, y: Double?, dir: Int?, href: String?, external: Bool?, text: String?, start: Int?, end: Int?, top: Double?, bottom: Double?, id: Int?, hint: Hint?
    }
    /// How a link looks on the page; the core decides with it whether it is a note.
    private struct Hint: Codable { let ref: Bool, sup: Bool, label: String, leading: Bool, inNote: Bool }
    private struct Style: Decodable { let css: String; let fonts: String }
    private struct Target: Decodable { let path: String; let chapter: Int; let offset: Int; let anchor: String?; let note: String? }

    private unowned let reader: Reader
    private let token: String
    private let chapters: [String], starts: [Int], lengths: [Int]
    let toc: [TocItem]
    private let host = PageHost()
    private var web: WKWebView!
    private var counter: WKWebView!
    private(set) var unit = 0
    private(set) var offset = 0
    private(set) var visibleEnd = 0
    private var page = 0, pages = 1
    private var pending = Start()
    private var ready = false, turning = false, closed = false
    private var waiting: (() -> Void)?
    /// Pages turned since the last jump, and the last page told to the map.
    private var turns = 0
    private var seen = ""
    private var serial = 0
    private var counts: [Int]
    private var counting = -1
    private var countKey = ""
    private var countTask: Task<Void, Never>?
    private var styleTask: Task<Void, Never>?
    private var applied: ReadingConfig?
    private var hitMark: (chapter: Int, start: Int, end: Int)?
    private var spoken: (chapter: Int, start: Int, end: Int)?

    var view: UIView { host }
    var units: Int { chapters.count }

    init(_ reader: Reader) {
        self.reader = reader
        let i = reader.info
        token = i.token ?? ""; chapters = i.chapters ?? []; starts = i.starts ?? [0]; lengths = i.lengths ?? []; toc = i.toc ?? []
        counts = Array(repeating: -1, count: i.chapters?.count ?? 0)
        super.init()
        let p = parse(i.location)
        unit = p.0; pending = Start(offset: p.1)
        counter = make { [weak self] in self?.counted($0) }
        web = make { [weak self] in self?.event($0) }
        counter.alpha = 0; counter.isUserInteractionEnabled = false; counter.accessibilityElementsHidden = true
        for v in [counter!, web!] {
            v.frame = host.bounds; v.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            host.addSubview(v)
        }
        host.clipsToBounds = true
        host.resized = { [weak self] in self?.recountSoon() }
    }

    /// WebKit reports no click for a touch on the bare body: a clear layer under the page makes the margins answer too.
    private static let margins = "(function(){var b=document.body;if(!b)return;var d=document.createElement('div');d.setAttribute('aria-hidden','true');d.style.cssText='position:fixed;top:0;left:0;right:0;bottom:0';d.onclick=function(){};b.insertBefore(d,b.firstChild)})()"
    /// On the large screen the lines stay about 36 letters-high wide: what is left over is added to the margins the reader chose.
    private static let padPage: String = {
        let more = "max(0px, calc((100vw - 36em) / 2 - 24px))"
        let l = "calc(var(--mr-ml, 24px) + \(more))", r = "calc(var(--mr-mr, 24px) + \(more))"
        let css = "html #mr-view{top:calc(var(--mr-mt, 20px) + 30px);bottom:calc(var(--mr-mb, 16px) + 18px)}"
            + "#mr-view #mr-flow{margin-left:\(l) !important;width:calc(100vw - \(l) - \(r)) !important;column-width:calc(100vw - \(l) - \(r));column-gap:calc(\(l) + \(r))}"
            + "#mr-view #mr-flow img,#mr-view #mr-flow svg{max-height:calc(100vh - var(--mr-mt, 20px) - var(--mr-mb, 16px) - 52px) !important}"
        return "(function(){var s=document.createElement('style');s.textContent='\(css)';document.documentElement.appendChild(s)})()"
    }()

    private func make(_ handler: @escaping (Event) -> Void) -> WKWebView {
        let c = WKWebViewConfiguration()
        c.setURLSchemeHandler(AppScheme.shared, forURLScheme: AppScheme.name)
        c.suppressesIncrementalRendering = true
        c.dataDetectorTypes = []
        c.userContentController.add(WeakHandler { s in if let e = try? JSONDecoder().decode(Event.self, from: Data(s.utf8)) { handler(e) } }, name: "okur")
        c.userContentController.addUserScript(WKUserScript(source: Self.margins, injectionTime: .atDocumentEnd, forMainFrameOnly: true))
        if onPad { c.userContentController.addUserScript(WKUserScript(source: Self.padPage, injectionTime: .atDocumentStart, forMainFrameOnly: true)) }
        let w = BookWeb(frame: .zero, configuration: c)
        w.navigationDelegate = self
        w.isOpaque = false
        w.scrollView.isScrollEnabled = false
        w.scrollView.contentInsetAdjustmentBehavior = .never
        w.scrollView.bounces = false
        w.allowsLinkPreview = false
        return w
    }

    func webView(_ v: WKWebView, decidePolicyFor a: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        decisionHandler(a.request.url?.scheme == AppScheme.name || a.request.url?.absoluteString == "about:blank" ? .allow : .cancel)
    }
    func webViewWebContentProcessDidTerminate(_ v: WKWebView) {
        if v === web { ready = false; load(unit, Start(offset: offset)) } else { counting = -1; countKey = "" }
    }

    private func parse(_ l: String) -> (Int, Int) {
        let p = l.split(separator: ":").compactMap { Int($0) }
        return (min(max(p.first ?? 0, 0), max(chapters.count - 1, 0)), p.count > 1 ? p[1] : 0)
    }

    private func address(_ c: Int) -> URLRequest {
        serial += 1
        var ok = CharacterSet.alphanumerics; ok.insert(charactersIn: "-._~")
        let path = chapters[c].split(separator: "/", omittingEmptySubsequences: false).map { $0.addingPercentEncoding(withAllowedCharacters: ok) ?? "" }.joined(separator: "/")
        return URLRequest(url: URL(string: "\(AppScheme.name)://book/b/\(token)/\(path)?v=\(serial)")!, cachePolicy: .reloadIgnoringLocalCacheData)
    }

    private func load(_ c: Int, _ start: Start) {
        guard !chapters.isEmpty else { return }
        unit = min(max(c, 0), chapters.count - 1)
        pending = start; ready = false
        reader.selection = nil
        web.load(address(unit))
    }

    private func run(_ code: String, _ args: [String: Any] = [:], _ done: ((Any?) -> Void)? = nil) {
        web.callAsyncJavaScript(code.hasPrefix("return") ? code : code + "; return 1", arguments: args, in: nil, in: .page) { r in
            if case .success(let v) = r { done?(v) } else { done?(nil) }
        }
    }

    // MARK: events of the page

    private func event(_ e: Event) {
        guard !closed else { return }
        switch e.type {
        case "loaded": run("MR.start(p)", ["p": pending.args])
        case "ready":
            ready = true
            update(e); pushMarks()
            if countKey.isEmpty { recountSoon(300) }
            if let w = waiting { waiting = nil; w() }
        case "page": if ready { update(e) }
        case "tap": reader.tap(e.x ?? 0.5, e.y ?? 0.5)
        case "swipe": if reader.config.reader.scrollType != "TAP" { turn((e.dir ?? 1) > 0) }
        case "link": follow(e.href ?? "", external: e.external ?? false, hint: e.hint)
        case "selection":
            reader.bars = false
            reader.selection = Selected(text: e.text ?? "", location: "\(unit):\(e.start ?? 0):\(e.end ?? 0)", start: e.start ?? 0, top: e.top ?? 0, bottom: e.bottom ?? 0)
        case "selectionClear": reader.selection = nil
        case "highlight": reader.editing = reader.highlights.first { $0.id == e.id }
        default: break
        }
    }

    private func update(_ e: Event) {
        page = e.page ?? 0; pages = max(e.pages ?? 1, 1); offset = e.offset ?? 0; visibleEnd = e.visibleEnd ?? offset
        if !countKey.isEmpty { counts[unit] = pages }
        publish()
    }

    private func progress(_ c: Int, _ o: Int) -> Double { min(max(Double(starts[c] + o) / Double(max(starts.last ?? 1, 1)), 0), 1) }

    private func publish() {
        guard ready else { return }
        let perPage = max(150, Double(lengths[unit]) / Double(pages))
        func estimate(_ i: Int) -> Int { counts[i] > 0 ? counts[i] : max(1, Int((Double(lengths[i]) / perPage).rounded(.up))) }
        let before = (0..<unit).reduce(0) { $0 + estimate($1) }
        let after = ((unit + 1)..<max(chapters.count, unit + 1)).reduce(0) { $0 + estimate($1) }
        let end = unit == chapters.count - 1 && page == pages - 1
        // the map shows the places of the pages that were really read
        if reader.info.type == "EPUB", seen != "\(unit):\(visibleEnd)" { seen = "\(unit):\(visibleEnd)"; Core.shared.fire("pageRead", token, "\(unit):\(offset)", seen, turns) }
        let title = toc.last { let (c, o) = parse($0.location); return c < unit || (c == unit && o < max(visibleEnd, offset + 1)) }?.title ?? ""
        reader.moved(Position(location: "\(unit):\(offset)", progress: end ? 1 : progress(unit, offset), page: before + page + 1, total: before + pages + after,
                              approx: counts.contains { $0 <= 0 }, title: title, unit: unit, units: chapters.count, end: "\(unit):\(max(visibleEnd, offset))"))
    }

    // MARK: page numbers, counted in a hidden second page

    private func recountSoon(_ ms: UInt64 = 900) {
        countTask?.cancel()
        countTask = Task { try? await Task.sleep(nanoseconds: ms * 1_000_000); if !Task.isCancelled { recount() } }
    }
    private func recount() {
        guard !closed, ready, host.bounds.width > 0 else { return }
        var r = reader.config.reader
        r.theme = ""; r.palettes = [:]; r.effect = ""; r.speed = ""; r.scrollType = ""; r.keepScreenOn = false; r.progressColor = ""; r.navTextColor = ""; r.indicator = ""
        r.showTime = false; r.showBattery = false; r.showPageNumbers = false; r.chapterMarks = false
        let key = "\(host.bounds.size)\(r)\(reader.config.styles)"
        guard key != countKey else { return }
        countKey = key
        counts = Array(repeating: -1, count: chapters.count)
        counts[unit] = pages
        countNext(0)
    }
    private func countNext(_ from: Int) {
        counting = counts.indices.first { $0 >= from && counts[$0] < 0 } ?? -1
        if counting < 0 { counter.load(URLRequest(url: URL(string: "about:blank")!)); publish() } else { counter.load(address(counting)) }
    }
    private func counted(_ e: Event) {
        guard counting >= 0, !closed else { return }
        if e.type == "loaded" { counter.evaluateJavaScript("MR.start({}); 1") }
        else if e.type == "ready" {
            counts[counting] = max(e.pages ?? 1, 1)
            if counting % 8 == 7 { publish() }
            countNext(counting + 1)
        }
    }

    // MARK: look

    func apply(_ config: ReadingConfig) {
        let old = applied
        applied = config
        host.backgroundColor = UIColor(Color(hex: config.reader.palette.background))
        styleTask?.cancel()
        styleTask = Task {
            if old != nil { try? await Task.sleep(nanoseconds: 60_000_000) }
            if Task.isCancelled { return }
            guard let s = try? await Core.shared.get(Style.self, "setReader", token, config.plain), !Task.isCancelled, !closed else { return }
            guard let o = old?.reader else { load(unit, pending); return }
            let r = config.reader
            // these change the document itself, so it is built again at the same place
            if !ready || o.useBookCss != r.useBookCss || o.userOverridesBook != r.userOverridesBook || o.hyphenation != r.hyphenation { load(unit, ready ? Start(offset: offset) : pending) }
            else { run("MR.setStyle(css, fonts)", ["css": s.css, "fonts": s.fonts]) }
            recountSoon()
        }
    }

    // MARK: turning

    func turn(_ forward: Bool) {
        guard ready, !turning, !closed else { return }
        turning = true
        turns += 1
        reader.selection = nil
        reader.footnote = nil
        let effect = reader.config.reader.effect
        let shot = effect == "NONE" || UIAccessibility.isReduceMotionEnabled ? nil : host.snapshotView(afterScreenUpdates: false)
        if let s = shot { s.frame = host.bounds; host.addSubview(s) }
        run(forward ? "return MR.next()" : "return MR.prev()") { [weak self] moved in
            guard let self = self else { return }
            if moved as? Bool == true { self.reveal(shot, forward, effect); return }
            let next = self.unit + (forward ? 1 : -1)
            guard moved != nil, self.chapters.indices.contains(next) else {
                shot?.removeFromSuperview(); self.turning = false
                if forward && moved != nil { self.reader.store.say(L("Kitabın sonuna geldin", "You've reached the end of the book", "Has llegado al final del libro")) }
                return
            }
            self.waiting = { [weak self] in self?.reveal(shot, forward, effect) }
            self.load(next, Start(last: !forward))
            // a chapter that never reports back must not leave the old page standing
            DispatchQueue.main.asyncAfter(deadline: .now() + 10) { [weak self] in if shot?.superview != nil { shot?.removeFromSuperview(); self?.turning = false } }
        }
    }

    private func reveal(_ shot: UIView?, _ forward: Bool, _ effect: String) {
        guard let s = shot else { turning = false; return }
        let time = ["SLOW": 0.6, "FAST": 0.16][reader.config.reader.speed] ?? 0.32
        // two frames for the new page to reach the screen under the old one
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) { [weak self] in
            guard let self = self else { return }
            let done: (Bool) -> Void = { _ in s.removeFromSuperview(); self.turning = false }
            switch effect {
            case "CURL": UIView.transition(with: self.host, duration: time * 1.6, options: [forward ? .transitionCurlUp : .transitionCurlDown], animations: { s.isHidden = true }, completion: done)
            case "FADE": UIView.animate(withDuration: time, animations: { s.alpha = 0 }, completion: done)
            default:
                s.layer.shadowOpacity = 0.25; s.layer.shadowRadius = 8
                UIView.animate(withDuration: time, delay: 0, options: .curveEaseOut, animations: { s.transform = CGAffineTransform(translationX: (forward ? -1 : 1) * (s.bounds.width + 16), y: 0) }, completion: done)
            }
        }
    }

    private func jump(_ c: Int, _ s: Start) {
        turns = 0
        guard c == unit && ready else { return load(c, s) }
        if let a = s.anchor { run("if (!MR.goAnchor(a)) MR.goOffset(o)", ["a": a, "o": s.offset]) } else { run("MR.goOffset(o)", ["o": s.offset]) }
    }
    func go(_ location: String) { let (c, o) = parse(location); jump(c, Start(offset: o)) }
    func seek(_ f: Double) {
        let total = max(starts.last ?? 1, 1), at = min(Int(min(max(f, 0), 1) * Double(total)), total - 1)
        let c = chapters.indices.last { starts[$0] <= at } ?? 0
        jump(c, Start(offset: at - starts[c]))
    }

    private func follow(_ href: String, external: Bool, hint: Hint?) {
        if external { Core.shared.fire("visit", reader.id, token, href); reader.link = URL(string: href); return }
        Task {
            guard let t = try? await Core.shared.find(Target.self, "resolveLink", token, unit, href, hint?.plain ?? NSNull()), !closed else { return }
            Core.shared.fire("visit", reader.id, token, t.path)
            let go = { [weak self] in
                guard let self = self else { return }
                self.reader.footnote = nil
                self.reader.origin = "\(self.unit):\(self.offset)"
                self.jump(t.chapter, Start(offset: t.offset, anchor: t.anchor))
            }
            // a note opens over the page; the book moves only for real links
            if let n = t.note { withAnimation(.easeOut(duration: 0.2)) { reader.footnote = Footnote(text: n, go: t.chapter < 0 ? nil : go) } } else { go() }
        }
    }

    // MARK: marks, search, speech

    func highlightsChanged() { pushMarks() }
    private func pushMarks() {
        guard ready else { return }
        var list: [[String: Any]] = []
        for h in reader.highlights {
            let p = h.location.split(separator: ":").compactMap { Int($0) }
            if p.count == 3, p[0] == unit { list.append(["id": h.id, "start": p[1], "end": p[2], "color": h.color, "note": h.hasNote]) }
        }
        var m: [String: Any] = ["highlights": list]
        if let s = hitMark, s.chapter == unit { m["search"] = [s.start, s.end] }
        if let s = spoken, s.chapter == unit { m["tts"] = [s.start, s.end] }
        run("MR.setMarks(m)", ["m": m])
    }
    func clearSelection() { run("MR.clearSelection()") }
    func search(_ q: String) async -> [SearchHit] { (try? await Core.shared.get([SearchHit].self, "search", token, q)) ?? [] }
    func show(_ hit: SearchHit?) {
        guard let h = hit else { if hitMark != nil { hitMark = nil; pushMarks() }; return }
        let p = h.location.split(separator: ":").compactMap { Int($0) }
        hitMark = (p[0], p[1], p[2])
        if p[0] == unit && ready { pushMarks() }
        jump(p[0], Start(offset: p[1]))
    }
    func excerpt() async -> String { (try? await Core.shared.get(String.self, "excerpt", token, unit, offset)) ?? "" }
    func sentences(_ u: Int) async -> [Sentence] { (try? await Core.shared.get([Sentence].self, "sentences", token, u)) ?? [] }
    func speak(_ s: Sentence?, unit u: Int) {
        guard let s = s else { spoken = nil; pushMarks(); return }
        spoken = (u, s.s, s.e)
        if u != unit { if ready || UIApplication.shared.applicationState == .active { load(u, Start(offset: s.s)) }; return }
        pushMarks()
        if s.s >= visibleEnd || s.s < offset { run("MR.goOffset(o)", ["o": s.s]) }
    }

    func close() {
        closed = true
        countTask?.cancel(); styleTask?.cancel()
        for w in [web!, counter!] {
            w.stopLoading(); w.navigationDelegate = nil
            w.configuration.userContentController.removeAllScriptMessageHandlers()
            w.removeFromSuperview()
        }
    }
}
