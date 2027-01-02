import PDFKit
import SwiftUI

private final class PageView: PDFView {
    override func canPerformAction(_ action: Selector, withSender sender: Any?) -> Bool { false }
    override func buildMenu(with builder: UIMenuBuilder) {
        super.buildMenu(with: builder)
        for m: UIMenu.Identifier in [.standardEdit, .lookup, .share, .learn, .find] { builder.remove(menu: m) }
    }
}

/// PDF pages with PDFKit. Highlights are stored as "page:-1:-1@x0,y0,x1,y1;…" with fractions of the page as it is shown, like on
/// the Mac and Android; they are drawn on top and never written into the file.
@MainActor
final class PdfEngine: NSObject, PageEngine, PDFViewDelegate, UIGestureRecognizerDelegate {
    private unowned let reader: Reader
    private let doc: PDFDocument
    private let host = UIView()
    private let pdf = PageView()
    private let tint = UIView()
    private var drawn: [PDFAnnotation] = []
    private var restored = false
    private var swipes: [UISwipeGestureRecognizer] = []
    /// The zoom the reader chose, relative to the fitted page, and the left edge of what is in view, as a fraction of the page.
    private var zoom: CGFloat = 1
    private var side: CGFloat = 0
    private var last = -1
    private var keeps: Bool { reader.store.settings?.pdfKeepZoom ?? true }
    private(set) var toc: [TocItem] = []
    var view: UIView { host }
    var units: Int { doc.pageCount }
    /// The page in view; with two pages side by side the left one.
    var unit: Int { let p = pdf.currentPage.map { doc.index(for: $0) } ?? 0; return mode == "two" ? p - p % 2 : p }
    var offset: Int { 0 }
    private(set) var mode: String

    init(_ reader: Reader) throws {
        self.reader = reader
        guard let d = PDFDocument(url: URL(fileURLWithPath: reader.info.file)), d.pageCount > 0 else { throw CoreError(message: L("PDF açılamadı", "The PDF couldn't be opened", "No se pudo abrir el PDF")) }
        doc = d
        mode = reader.store.settings?.iosPdfMode ?? "single"
        super.init()
        for v in [pdf, tint] { v.frame = host.bounds; v.autoresizingMask = [.flexibleWidth, .flexibleHeight]; host.addSubview(v) }
        tint.isUserInteractionEnabled = false
        host.clipsToBounds = true
        pdf.document = doc
        pdf.delegate = self
        pdf.pageShadowsEnabled = false
        // the system turns single pages by itself; for two pages the swipe is ours
        for d: UISwipeGestureRecognizer.Direction in [.left, .right] { let s = UISwipeGestureRecognizer(target: self, action: #selector(swiped)); s.direction = d; s.delegate = self; pdf.addGestureRecognizer(s); swipes.append(s) }
        // the view gives every page a fresh zoom; what the fingers chose is remembered here
        let pinch = UIPinchGestureRecognizer(target: self, action: #selector(zoomedBy)), pan = UIPanGestureRecognizer(target: self, action: #selector(zoomedBy)), twice = UITapGestureRecognizer(target: self, action: #selector(zoomedBy))
        twice.numberOfTapsRequired = 2
        for g in [pinch, pan, twice] as [UIGestureRecognizer] { g.delegate = self; g.cancelsTouchesInView = false; pdf.addGestureRecognizer(g) }
        setMode(mode)
        let tap = UITapGestureRecognizer(target: self, action: #selector(tapped))
        tap.delegate = self
        pdf.addGestureRecognizer(tap)
        let c = NotificationCenter.default
        c.addObserver(self, selector: #selector(pageChanged), name: .PDFViewPageChanged, object: pdf)
        c.addObserver(self, selector: #selector(selectionChanged), name: .PDFViewSelectionChanged, object: pdf)
        if let root = doc.outlineRoot { outline(root, 0) }
        go(reader.info.location)
        // the view knows its size only after it is on screen; the page is set once more then
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { [weak self] in guard let self = self else { return }; self.go(reader.info.location); self.restored = true; self.pageChanged() }
    }

    func setMode(_ m: String) {
        let here = pdf.currentPage
        mode = m
        zoom = 1; side = 0
        pdf.usePageViewController(m == "single", withViewOptions: nil)
        pdf.displayMode = m == "single" ? .singlePage : m == "two" ? .twoUp : .singlePageContinuous
        pdf.displaysAsBook = false
        pdf.displayDirection = m == "single" ? .horizontal : .vertical
        swipes.forEach { $0.isEnabled = m == "two" }
        pdf.autoScales = true
        // the view takes its own grey back with every change of the mode; under the tint white becomes the paper of the theme
        pdf.backgroundColor = .white
        DispatchQueue.main.async { self.pdf.backgroundColor = .white }
        if let p = here { DispatchQueue.main.async { self.pdf.go(to: p); self.pageChanged() } }
    }

    private func outline(_ o: PDFOutline, _ depth: Int) {
        for i in 0..<o.numberOfChildren {
            guard let c = o.child(at: i), toc.count < 3000 else { continue }
            let page = c.destination?.page ?? (c.action as? PDFActionGoTo)?.destination.page
            if let p = page, let l = c.label { toc.append(TocItem(title: l, depth: depth, location: "\(doc.index(for: p)):0")) }
            outline(c, depth + 1)
        }
    }

    // MARK: position

    @objc private func pageChanged() {
        guard restored else { return }
        let p = unit
        if p != last { last = p; if mode != "cont" { fitZoom() } }
        let title = toc.last { Int($0.location.split(separator: ":")[0]) ?? 0 <= p }?.title ?? ""
        let end = min(mode == "two" ? p + 2 : p + 1, doc.pageCount)
        reader.moved(Position(location: "\(p):0", progress: Double(end) / Double(doc.pageCount), page: p + 1, total: doc.pageCount, approx: false, title: title, unit: p, units: doc.pageCount, end: "\(end):0"))
    }
    @objc private func zoomedBy(_ g: UIGestureRecognizer) {
        guard g.state == .ended else { return }
        let at = last
        // the page settles first; a pan that turned the page says nothing about the zoom
        DispatchQueue.main.asyncAfter(deadline: .now() + (g is UITapGestureRecognizer ? 0.5 : 0.25)) { [weak self] in
            guard let self = self, self.last == at, self.unit == at else { return }
            self.remember()
        }
    }
    private func remember() {
        guard let page = pdf.currentPage, pdf.scaleFactorForSizeToFit > 0 else { return }
        zoom = max(1, pdf.scaleFactor / pdf.scaleFactorForSizeToFit)
        let b = page.bounds(for: .cropBox)
        side = zoom > 1.05 ? min(max((pdf.convert(CGPoint.zero, to: page).x - b.minX) / max(b.width, 1), 0), 1) : 0
    }
    /// A new page: the zoom of the one before, from its top, or the whole page.
    private func fitZoom() {
        guard zoom > 1.05 else { return }
        if !keeps { zoom = 1; side = 0; pdf.autoScales = true; pdf.scaleFactor = pdf.scaleFactorForSizeToFit; return }
        let at = last
        let set = { [weak self] in
            guard let self = self, self.last == at, let page = self.pdf.currentPage else { return }
            self.pdf.scaleFactor = self.zoom * self.pdf.scaleFactorForSizeToFit
            let b = page.bounds(for: .cropBox)
            self.pdf.go(to: PDFDestination(page: page, at: CGPoint(x: b.minX + self.side * b.width, y: b.maxY)))
        }
        // once at once, once more after the turn has come to rest
        DispatchQueue.main.async(execute: set)
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35, execute: set)
    }
    func go(_ location: String) {
        let p = Int(location.split(separator: ":").first ?? "0") ?? 0
        if let page = doc.page(at: min(max(p, 0), doc.pageCount - 1)) { pdf.go(to: page) }
    }
    func seek(_ f: Double) { go("\(min(Int(f * Double(doc.pageCount)), doc.pageCount - 1))") }
    func turn(_ forward: Bool) {
        if mode == "two" { let p = unit + (forward ? 2 : -2); if p >= 0, p < doc.pageCount { go("\(p)") }; return }
        if forward { if pdf.canGoToNextPage { pdf.goToNextPage(nil) } } else if pdf.canGoToPreviousPage { pdf.goToPreviousPage(nil) }
    }

    // MARK: look

    func apply(_ config: ReadingConfig) {
        let on = reader.store.settings?.pdfTheme ?? true, t = config.reader.theme
        pdf.backgroundColor = .white
        tint.isHidden = !on || t == "DAY"
        if t == "NIGHT" { tint.backgroundColor = .white; tint.layer.compositingFilter = "differenceBlendMode" }
        else { tint.backgroundColor = UIColor(Color(hex: config.reader.palette.background)); tint.layer.compositingFilter = "multiplyBlendMode" }
        Core.shared.fire("setReader", "", config.plain)
    }

    // MARK: highlights

    /// Page space -> fractions of the shown page (origin top left), through the page's own rotation.
    private func shown(_ page: PDFPage) -> (CGAffineTransform, CGSize) {
        let b = page.bounds(for: .cropBox), turned = page.rotation % 180 != 0
        return (page.transform(for: .cropBox), turned ? CGSize(width: b.height, height: b.width) : b.size)
    }
    private func fractions(_ r: CGRect, _ page: PDFPage) -> [Double] {
        let (t, s) = shown(page), q = r.applying(t)
        return [q.minX / s.width, 1 - q.maxY / s.height, q.maxX / s.width, 1 - q.minY / s.height].map { min(max(Double($0), 0), 1) }
    }
    private func rect(_ f: [Double], _ page: PDFPage) -> CGRect {
        let (t, s) = shown(page)
        return CGRect(x: f[0] * s.width, y: (1 - f[3]) * s.height, width: (f[2] - f[0]) * s.width, height: (f[3] - f[1]) * s.height).applying(t.inverted())
    }

    func highlightsChanged() {
        for a in drawn { a.page?.removeAnnotation(a) }
        drawn = []
        for h in reader.highlights {
            let parts = h.location.split(separator: "@")
            guard parts.count == 2, let n = Int(parts[0].split(separator: ":")[0]), let page = doc.page(at: n) else { continue }
            let items = parts[1].split(separator: ";")
            let box = items.first { $0.hasPrefix("t,") }.flatMap { Double($0.dropFirst(2)) }
            for i in items where !i.hasPrefix("t,") {
                let f = i.split(separator: ",").compactMap { Double($0) }
                guard f.count == 4 else { continue }
                let a = PDFAnnotation(bounds: rect(f, page), forType: box == nil ? .highlight : .freeText, withProperties: nil)
                if let size = box {   // a text box made on the Mac
                    a.contents = (h.note ?? "").isEmpty ? h.selectedText : h.note
                    a.font = .systemFont(ofSize: max(4, size * shown(page).1.height)); a.fontColor = .black
                    a.color = UIColor(Color(hex: h.color)).withAlphaComponent(0.85)
                } else { a.color = UIColor(Color(hex: h.color)).withAlphaComponent(0.55) }
                a.userName = "papyrio:\(h.id)"
                a.isReadOnly = true
                page.addAnnotation(a); drawn.append(a)
            }
        }
    }

    @objc private func selectionChanged() {
        guard let s = pdf.currentSelection, let page = s.pages.first, let raw = s.string else { reader.selection = nil; return }
        let text = raw.replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces)
        guard !text.isEmpty else { reader.selection = nil; return }
        let lines = s.selectionsByLine().filter { $0.pages.first === page }.map { $0.bounds(for: page) }.filter { $0.width > 1 && $0.height > 1 }
        guard !lines.isEmpty else { return }
        let num = { (d: Double) in String(format: "%.5f", locale: Locale(identifier: "en_US_POSIX"), d) }
        let rects = lines.map { fractions($0, page).map(num).joined(separator: ",") }.joined(separator: ";")
        let on = pdf.convert(s.bounds(for: page), from: page), h = max(pdf.bounds.height, 1)
        reader.bars = false
        reader.selection = Selected(text: text, location: "\(doc.index(for: page)):-1:-1@\(rects)", start: 0, top: on.minY / h, bottom: on.maxY / h)
    }
    func clearSelection() { pdf.clearSelection() }

    // MARK: touch

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith o: UIGestureRecognizer) -> Bool { true }
    private var zoomed: Bool { pdf.scaleFactor > pdf.scaleFactorForSizeToFit * 1.05 }
    @objc private func swiped(_ g: UISwipeGestureRecognizer) { if !zoomed, pdf.currentSelection == nil { turn(g.direction == .left) } }
    @objc private func tapped(_ g: UITapGestureRecognizer) {
        let at = g.location(in: pdf)
        if let page = pdf.page(for: at, nearest: false) {
            let p = pdf.convert(at, to: page)
            if let name = drawn.first(where: { $0.page === page && $0.bounds.contains(p) })?.userName, let id = Int(name.dropFirst(8)) { reader.editing = reader.highlights.first { $0.id == id }; return }
            if page.annotation(at: p)?.type == "Link" { return }
        }
        reader.tap(mode == "cont" || (zoomed && !keeps) ? 0.5 : Double(at.x / max(pdf.bounds.width, 1)), Double(at.y / max(pdf.bounds.height, 1)))
    }
    nonisolated func pdfViewWillClick(onLink sender: PDFView, with url: URL) { Task { @MainActor in self.reader.link = url } }

    // MARK: search, speech

    func search(_ q: String) async -> [SearchHit] {
        var out: [SearchHit] = []
        for i in 0..<doc.pageCount {
            guard let t = doc.page(at: i)?.string as NSString? else { continue }
            var from = 0
            while from < t.length, out.count < 500 {
                let r = t.range(of: q, options: [.caseInsensitive, .diacriticInsensitive], range: NSRange(location: from, length: t.length - from), locale: uiLocale)
                if r.location == NSNotFound { break }
                let a = max(0, r.location - 40), e = r.location + r.length
                let clean = { (s: String) in s.replacingOccurrences(of: "\n", with: " ") }
                out.append(SearchHit(location: "\(i):\(r.location):\(e)", before: clean(t.substring(with: NSRange(location: a, length: r.location - a))), match: clean(t.substring(with: r)),
                                     after: clean(t.substring(with: NSRange(location: e, length: min(60, t.length - e)))), label: L("Sayfa \(i + 1)", "Page \(i + 1)", "Página \(i + 1)")))
                from = e
            }
            await Task.yield()
        }
        return out
    }
    func show(_ hit: SearchHit?) {
        guard let h = hit else { pdf.highlightedSelections = nil; return }
        let p = h.location.split(separator: ":").compactMap { Int($0) }
        guard let page = doc.page(at: p[0]), let s = page.selection(for: NSRange(location: p[1], length: p[2] - p[1])) else { return }
        s.color = UIColor(Color(hex: "#FFC400"))
        pdf.highlightedSelections = [s]
        pdf.go(to: page)
        if mode == "cont" { pdf.go(to: s) }
    }
    func excerpt() async -> String { String((pdf.currentPage?.string ?? "").replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces).prefix(90)) }

    func sentences(_ u: Int) async -> [Sentence] {
        guard let text = doc.page(at: u)?.string else { return [] }
        let t = text as NSString
        var ranges = ((try? await Core.shared.get([[Int]].self, "speechCuts", text)) ?? []).filter { $0.count == 2 && $0[0] < $0[1] && $0[1] <= t.length }.map { NSRange(location: $0[0], length: $0[1] - $0[0]) }
        if ranges.isEmpty { t.enumerateSubstrings(in: NSRange(location: 0, length: t.length), options: .bySentences) { _, r, _, _ in ranges.append(r) } }
        var out: [Sentence] = []
        for r in ranges {
            // a word divided at the end of a line is said as one word
            let c = t.substring(with: r).replacingOccurrences(of: "(\\p{L})[-\u{AD}][ \\t]*\\R\\s*(\\p{Ll})", with: "$1$2", options: .regularExpression)
                .replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces)
            if !c.isEmpty { out.append(Sentence(s: r.location, e: r.location + r.length, t: c)) }
        }
        return out
    }
    func speak(_ s: Sentence?, unit u: Int) {
        guard let s = s, let page = doc.page(at: u), let sel = page.selection(for: NSRange(location: s.s, length: s.e - s.s)) else { pdf.highlightedSelections = nil; return }
        sel.color = UIColor(Color(hex: "#DDBB80"))
        if u != unit && !(mode == "two" && u == unit + 1) { pdf.go(to: page) }
        pdf.highlightedSelections = [sel]
    }

    func close() { NotificationCenter.default.removeObserver(self); pdf.document = nil }
}
