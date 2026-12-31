import CryptoKit
import PDFKit
import SwiftUI
import WebKit

struct CoreError: LocalizedError { let message: String; var errorDescription: String? { message } }

/// The shared back end (ios/core, the Mac app's own engine, library and sync code) in a hidden web view, which is where iOS runs
/// JavaScript at full speed. Calls travel as JSON. The script reaches files and the network through `NativeOps`.
@MainActor
final class Core: NSObject, WKUIDelegate, WKNavigationDelegate, WKScriptMessageHandlerWithReply {
    static let shared = Core()
    private(set) var web: WKWebView!
    private var ready = false
    private var waiting: [CheckedContinuation<Void, Never>] = []
    var onChange: ((String) -> Void)?
    /// iOS may end the hidden page to free memory; open books then have to be opened again.
    var onReset: (() -> Void)?

    private override init() {
        super.init()
        let c = WKWebViewConfiguration()
        c.setURLSchemeHandler(AppScheme.shared, forURLScheme: AppScheme.name)
        c.userContentController.addUserScript(WKUserScript(source: "window.PAPYRIO_LANG = '\(L("tr", "en", "es"))'", injectionTime: .atDocumentStart, forMainFrameOnly: false))
        c.userContentController.addScriptMessageHandler(self, contentWorld: .page, name: "papyrio")
        web = WKWebView(frame: CGRect(x: 0, y: 0, width: 2, height: 2), configuration: c)
        web.uiDelegate = self
        web.navigationDelegate = self
        web.isUserInteractionEnabled = false
        web.alpha = 0.02
        web.accessibilityElementsHidden = true
        load()
    }

    private func load() { web.load(URLRequest(url: URL(string: "\(AppScheme.name)://core/")!)) }

    /// A web view outside of a window is put to sleep, so it sits invisibly behind the interface.
    func attach(to window: UIWindow) { if web.window !== window { window.insertSubview(web, at: 0) } }

    private func whenReady() async {
        if ready { return }
        await withCheckedContinuation { waiting.append($0) }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        ready = true
        let w = waiting; waiting = []
        w.forEach { $0.resume() }
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        ready = false
        load()
        onReset?()
    }

    @discardableResult
    func raw(_ name: String, _ args: [Any]) async throws -> Data {
        await whenReady()
        let json = String(data: try JSONSerialization.data(withJSONObject: args), encoding: .utf8)!
        let result = try await web.callAsyncJavaScript("return await globalThis.papyrio(name, args)", arguments: ["name": name, "args": json], in: nil, contentWorld: .page)
        guard let text = result as? String else { throw CoreError(message: L("Beklenmeyen yanıt: \(name)", "Unexpected response: \(name)", "Respuesta inesperada: \(name)")) }
        return Data(text.utf8)
    }

    private struct Reply<T: Decodable>: Decodable { let value: T?; let error: String? }

    func get<T: Decodable>(_ type: T.Type, _ name: String, _ args: Any...) async throws -> T {
        let r = try JSONDecoder().decode(Reply<T>.self, from: try await raw(name, args))
        if let e = r.error { throw CoreError(message: e) }
        guard let v = r.value else { throw CoreError(message: L("Boş yanıt: \(name)", "Empty response: \(name)", "Respuesta vacía: \(name)")) }
        return v
    }

    func find<T: Decodable>(_ type: T.Type, _ name: String, _ args: Any...) async throws -> T? {
        let r = try JSONDecoder().decode(Reply<T>.self, from: try await raw(name, args))
        if let e = r.error { throw CoreError(message: e) }
        return r.value
    }

    private struct ErrorOnly: Decodable { let error: String? }

    func run(_ name: String, _ args: Any...) async throws {
        if let e = try JSONDecoder().decode(ErrorOnly.self, from: try await raw(name, args)).error { throw CoreError(message: e) }
    }

    /// For small changes whose failure is not worth interrupting the reader; it is still logged.
    func fire(_ name: String, _ args: Any...) {
        Task { do { _ = try await raw(name, args) } catch { NSLog("core %@ failed: %@", name, error.localizedDescription) } }
    }

    // MARK: script -> Swift

    private static func reply(_ block: () throws -> Any?) -> String {
        do { return encode(["value": try block() ?? NSNull()]) } catch { return encode(["error": error.localizedDescription]) }
    }
    private static func encode(_ o: [String: Any]) -> String {
        (try? JSONSerialization.data(withJSONObject: o)).flatMap { String(data: $0, encoding: .utf8) } ?? "{\"error\":\"JSON\"}"
    }
    private static func decode(_ s: String) -> [String: Any] {
        (try? JSONSerialization.jsonObject(with: Data(s.utf8))) as? [String: Any] ?? [:]
    }

    /// The synchronous channel.
    func webView(_ webView: WKWebView, runJavaScriptTextInputPanelWithPrompt prompt: String, defaultText: String?, initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping (String?) -> Void) {
        guard prompt.hasPrefix("papyrio:") else { return completionHandler(nil) }
        let m = Core.decode(String(prompt.dropFirst(8)))
        completionHandler(Core.reply { try NativeOps.sync(m) })
    }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage, replyHandler: @escaping (Any?, String?) -> Void) {
        let m = Core.decode(message.body as? String ?? "")
        if m["op"] as? String == "changed" {
            replyHandler("{\"value\":null}", nil)
            onChange?(m["what"] as? String ?? "")
            return
        }
        Task { @MainActor in
            do { replyHandler(Core.encode(["value": try await NativeOps.async(m) ?? NSNull()]), nil) }
            catch { replyHandler(Core.encode(["error": error.localizedDescription]), nil) }
        }
    }
}

/// Files, hashes and the network for the script.
@MainActor
enum NativeOps {
    static let dataDir: URL = {
        let u = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("Papyrio", isDirectory: true)
        try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true)
        return u
    }()
    static let tempDir: URL = {
        let u = FileManager.default.temporaryDirectory.appendingPathComponent("papyrio", isDirectory: true)
        try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true)
        return u
    }()

    /// Only the app's own folders can be touched.
    static func allowed(_ path: String) -> Bool {
        !path.split(separator: "/").contains("..") && [NSHomeDirectory(), dataDir.path, tempDir.path, Bundle.main.bundlePath].contains { path.hasPrefix($0) }
    }
    private static func file(_ m: [String: Any], _ key: String = "path") throws -> String {
        guard let p = m[key] as? String, allowed(p) else { throw CoreError(message: L("Geçersiz dosya yolu", "Invalid file path", "Ruta de archivo no válida")) }
        return p
    }

    static func sync(_ m: [String: Any]) throws -> Any? {
        let fm = FileManager.default
        switch m["op"] as? String ?? "" {
        case "env":
            return ["data": dataDir.path, "tmp": tempDir.path, "dict": Bundle.main.bundlePath + "/dict", "device": UIDevice.current.name]
        case "exists": return fm.fileExists(atPath: try file(m))
        case "readText": return try String(contentsOfFile: try file(m), encoding: .utf8)
        case "read64":
            let p = try file(m)
            guard let at = m["offset"] as? Int, let n = m["length"] as? Int else { return try Data(contentsOf: URL(fileURLWithPath: p)).base64EncodedString() }
            let h = try FileHandle(forReadingFrom: URL(fileURLWithPath: p))
            defer { try? h.close() }
            try h.seek(toOffset: UInt64(at))
            return (try h.read(upToCount: n) ?? Data()).base64EncodedString()
        case "writeText": try Data((m["text"] as? String ?? "").utf8).write(to: URL(fileURLWithPath: try file(m))); return nil
        case "write64": try (Data(base64Encoded: m["data"] as? String ?? "") ?? Data()).write(to: URL(fileURLWithPath: try file(m))); return nil
        case "stat":
            let a = try fm.attributesOfItem(atPath: try file(m))
            return ["size": a[.size] as? Int ?? 0, "mtime": ((a[.modificationDate] as? Date)?.timeIntervalSince1970 ?? 0) * 1000, "dir": a[.type] as? FileAttributeType == .typeDirectory]
        case "rename":
            let a = try file(m, "from"), b = try file(m, "to")
            if fm.fileExists(atPath: b) { _ = try fm.replaceItemAt(URL(fileURLWithPath: b), withItemAt: URL(fileURLWithPath: a)) } else { try fm.moveItem(atPath: a, toPath: b) }
            return nil
        case "copy":
            let a = try file(m, "from"), b = try file(m, "to")
            if fm.fileExists(atPath: b) { try fm.removeItem(atPath: b) }
            try fm.copyItem(atPath: a, toPath: b); return nil
        case "unlink": try fm.removeItem(atPath: try file(m)); return nil
        case "mkdir": try fm.createDirectory(atPath: try file(m), withIntermediateDirectories: true); return nil
        case "readdir": return try fm.contentsOfDirectory(atPath: try file(m))
        case "sha1": return try sha1(try file(m))
        case "saveCover":
            guard let d = Data(base64Encoded: m["data"] as? String ?? ""), let img = UIImage(data: d) else { return false }
            return saveCover(img, to: try file(m))
        default: throw CoreError(message: L("Bilinmeyen işlem", "Unknown operation", "Operación desconocida"))
        }
    }

    static func async(_ m: [String: Any]) async throws -> Any? {
        switch m["op"] as? String ?? "" {
        case "describePdf":
            guard let doc = PDFDocument(url: URL(fileURLWithPath: try file(m))) else { throw CoreError(message: L("PDF bozuk veya okunamıyor", "The PDF is damaged or can't be read", "El PDF está dañado o no se puede leer")) }
            if doc.isLocked { throw CoreError(message: L("Parola korumalı PDF açılamıyor", "Password-protected PDFs can't be opened", "No se pueden abrir PDF protegidos con contraseña")) }
            let a = doc.documentAttributes ?? [:]
            return ["pages": doc.pageCount, "title": a[PDFDocumentAttribute.titleAttribute] as? String ?? "", "author": a[PDFDocumentAttribute.authorAttribute] as? String ?? ""]
        case "pdfCover":
            guard let page = PDFDocument(url: URL(fileURLWithPath: try file(m)))?.page(at: 0) else { return false }
            return saveCover(page.thumbnail(of: CGSize(width: 480, height: 720), for: .cropBox), to: try file(m, "dest"))
        case "http":
            let (d, r) = try await URLSession.shared.data(for: try request(m))
            return answer(d, r)
        case "download":
            let (tmp, r) = try await URLSession.shared.download(for: try request(m))
            let code = (r as? HTTPURLResponse)?.statusCode ?? 0
            guard (200..<300).contains(code) else { throw CoreError(message: L("İndirme başarısız (\(code))", "Download failed (\(code))", "No se pudo descargar (\(code))")) }
            let dest = try file(m)
            try? FileManager.default.removeItem(atPath: dest)
            try FileManager.default.moveItem(at: tmp, to: URL(fileURLWithPath: dest))
            return nil
        case "upload":
            let (d, r) = try await URLSession.shared.upload(for: try request(m), fromFile: URL(fileURLWithPath: try file(m)))
            return answer(d, r)
        case "grOpen": GoodreadsBrowser.shared.open(); return nil
        case "grTitle": GoodreadsBrowser.shared.title = m["title"] as? String ?? ""; return nil
        case "grLoad": GoodreadsBrowser.shared.load(m["url"] as? String ?? ""); return nil
        case "grEval": return try await GoodreadsBrowser.shared.eval(m["script"] as? String ?? "")
        case "grClose": GoodreadsBrowser.shared.close(); return nil
        case "grClear": await GoodreadsBrowser.shared.clear(); return nil
        default: throw CoreError(message: L("Bilinmeyen işlem", "Unknown operation", "Operación desconocida"))
        }
    }

    private static func request(_ m: [String: Any]) throws -> URLRequest {
        guard let u = URL(string: m["url"] as? String ?? ""), u.scheme == "https" else { throw CoreError(message: L("Geçersiz adres", "Invalid address", "Dirección no válida")) }
        var r = URLRequest(url: u, timeoutInterval: 60)
        r.httpMethod = m["method"] as? String ?? "GET"
        (m["headers"] as? [String: String] ?? [:]).forEach { r.setValue($0.value, forHTTPHeaderField: $0.key) }
        if let b = m["body"] as? String { r.httpBody = Data(b.utf8) }
        return r
    }
    private static func answer(_ d: Data, _ r: URLResponse) -> [String: Any] {
        let h = r as? HTTPURLResponse
        var headers: [String: String] = [:]
        h?.allHeaderFields.forEach { headers["\($0.key)"] = "\($0.value)" }
        return ["status": h?.statusCode ?? 0, "headers": headers, "text": String(decoding: d, as: UTF8.self)]
    }

    static func sha1(_ path: String) throws -> String {
        let h = try FileHandle(forReadingFrom: URL(fileURLWithPath: path))
        defer { try? h.close() }
        var hash = Insecure.SHA1()
        while let d = try autoreleasepool(invoking: { try h.read(upToCount: 1 << 20) }), !d.isEmpty { hash.update(data: d) }
        return hash.finalize().map { String(format: "%02x", $0) }.joined()
    }

    static func saveCover(_ image: UIImage, to path: String) -> Bool {
        guard image.size.width > 0 else { return false }
        let k = min(1, 480 / (image.size.width * image.scale))
        let size = CGSize(width: image.size.width * image.scale * k, height: image.size.height * image.scale * k)
        let f = UIGraphicsImageRendererFormat(); f.scale = 1; f.opaque = true
        let small = UIGraphicsImageRenderer(size: size, format: f).image { c in
            UIColor.white.setFill(); c.fill(CGRect(origin: .zero, size: size))
            image.draw(in: CGRect(origin: .zero, size: size))
        }
        return (try? small.jpegData(compressionQuality: 0.86)?.write(to: URL(fileURLWithPath: path))) != nil
    }
}

/// papyrio://core/… is the back end's page and the app's files; papyrio://book/… is what the pages of a book ask for.
/// Nothing is fetched from the internet here.
final class AppScheme: NSObject, WKURLSchemeHandler {
    static let shared = AppScheme()
    static let name = "papyrio"
    private var active = Set<ObjectIdentifier>()

    private static let mimes = ["html": "text/html", "js": "text/javascript", "css": "text/css", "ttf": "font/ttf", "otf": "font/otf", "png": "image/png", "jpg": "image/jpeg", "jpeg": "image/jpeg", "webp": "image/webp", "gif": "image/gif"]
    private static func mime(_ path: String) -> String { mimes[(path as NSString).pathExtension.lowercased()] ?? "application/octet-stream" }

    private struct Resource: Decodable { let mime: String; let text: String?; let data: String? }

    func webView(_ webView: WKWebView, start task: WKURLSchemeTask) {
        let id = ObjectIdentifier(task)
        active.insert(id)
        guard let url = task.request.url else { return finish(task, nil, "text/plain") }
        let path = url.path
        let bundle = Bundle.main.bundlePath
        if url.host == "core" {
            if path == "/" || path.isEmpty { return local(task, bundle + "/Web/core.html") }
            if path == "/core.js" { return local(task, bundle + "/Web/core.js") }
            if path.hasPrefix("/fs/") { return local(task, String(path.dropFirst(3))) }
        } else if url.host == "map" {
            return local(task, bundle + "/map" + path)
        } else if url.host == "book" {
            if path == "/_reader/bridge.js" { return local(task, bundle + "/Web/bridge.js") }
            if path.hasPrefix("/_reader/") { return local(task, bundle + "/reader/" + path.dropFirst(9)) }
            if path.hasPrefix("/_fonts/") { return local(task, bundle + "/fonts/" + path.dropFirst(8)) }
            if path.hasPrefix("/_userfont/") { return local(task, NativeOps.dataDir.path + "/fonts/" + path.dropFirst(11)) }
            if path.hasPrefix("/_bg/") { return local(task, NativeOps.dataDir.path + "/backgrounds/" + path.dropFirst(5)) }
            if path.hasPrefix("/b/") {
                let rest = path.dropFirst(3)
                guard let slash = rest.firstIndex(of: "/") else { return finish(task, nil, "text/plain") }
                let token = String(rest[..<slash]), item = String(rest[rest.index(after: slash)...])
                Task { @MainActor in
                    let r = try? await Core.shared.find(Resource.self, "resource", token, item)
                    self.finish(task, r.flatMap { x in x.text.map { Data($0.utf8) } ?? x.data.flatMap { Data(base64Encoded: $0) } }, r?.mime ?? "text/plain")
                }
                return
            }
        }
        finish(task, nil, "text/plain")
    }

    private func local(_ task: WKURLSchemeTask, _ path: String) {
        let data = NativeOps.allowed(path) ? try? Data(contentsOf: URL(fileURLWithPath: path), options: .mappedIfSafe) : nil
        finish(task, data, Self.mime(path))
    }

    private func finish(_ task: WKURLSchemeTask, _ data: Data?, _ mime: String) {
        guard active.remove(ObjectIdentifier(task)) != nil else { return }   // stopped in the meantime
        let text = mime.hasPrefix("text/")
        let r = HTTPURLResponse(url: task.request.url!, statusCode: data == nil ? 404 : 200, httpVersion: "HTTP/1.1", headerFields: [
            "Content-Type": text ? "\(mime); charset=utf-8" : mime, "Content-Length": "\(data?.count ?? 0)", "Access-Control-Allow-Origin": "*", "Cache-Control": "no-store",
        ])!
        task.didReceive(r)
        task.didReceive(data ?? Data())
        task.didFinish()
    }

    func webView(_ webView: WKWebView, stop task: WKURLSchemeTask) { active.remove(ObjectIdentifier(task)) }
}
