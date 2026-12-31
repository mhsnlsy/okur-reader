import XCTest

/// Drives the app through a real reading session with the repository's test books. Screenshots go to the folder in SHOTS.
final class PapyrioUITests: XCTestCase {
    private var app: XCUIApplication!
    private let env = ProcessInfo.processInfo.environment

    override func setUp() { continueAfterFailure = true; app = XCUIApplication() }

    private func start(fresh: Bool = true, language: String = "tr", samples: String? = nil) {
        app.launchArguments = (fresh ? ["-sample", samples ?? env["SAMPLES"] ?? ""] : []) + ["-AppleLanguages", "(\(language))", "-AppleLocale", language == "tr" ? "tr_TR" : "en_US"]
        app.launch()
    }
    private func shot(_ name: String) {
        guard let dir = env["SHOTS"] else { return }
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "\(dir)/\(name).png"))
    }
    private func book(_ title: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "identifier == 'book' AND label CONTAINS %@", title)).firstMatch }
    private func touch(_ x: Double, _ y: Double = 0.45) { app.coordinate(withNormalizedOffset: CGVector(dx: x, dy: y)).tap() }
    private var indicator: String { app.staticTexts["indicator"].exists ? app.staticTexts["indicator"].label : "" }
    private func wait(_ s: TimeInterval) { Thread.sleep(forTimeInterval: s) }
    private func waitIndicator(_ not: String = "") { for _ in 0..<40 { if !indicator.isEmpty && indicator != not { return }; wait(0.25) } }
    /// The list itself: on an iPad the sheet covers only the middle of the screen.
    private func scrollList() { let c = app.collectionViews.firstMatch, t = app.tables.firstMatch; (c.exists ? c : t.exists ? t : app).swipeUp() }
    private func press(_ label: String) { let b = app.buttons[label].firstMatch; XCTAssertTrue(b.waitForExistence(timeout: 8), "düğme yok: \(label)"); if b.exists { b.tap() } }

    /// A row of a picker, whichever kind of element this system makes of it.
    private func choose(_ label: String) {
        let p = NSPredicate(format: "label == %@", label)
        for _ in 0..<4 {
            for q in [app.buttons, app.cells, app.staticTexts] { let e = q.matching(p).firstMatch; if e.waitForExistence(timeout: 1), e.isHittable { e.tap(); return } }
            app.swipeUp(); wait(0.8)   // further down on a small screen
        }
        XCTFail("seçenek yok: \(label)")
    }

    func test1Reading() {
        start()
        let b = book("Test Kitabı")
        XCTAssertTrue(b.waitForExistence(timeout: 60), "kitaplar eklenmedi")
        wait(4); shot("01-kitaplik")
        b.tap(); waitIndicator()
        XCTAssertFalse(indicator.isEmpty, "sayfa göstergesi boş: kitap açılmadı")
        wait(3); shot("02-ilk-sayfa")
        let first = indicator
        touch(0.9); waitIndicator(first); XCTAssertNotEqual(first, indicator, "dokununca sayfa çevrilmedi")
        wait(1)
        let second = indicator
        app.swipeLeft(); waitIndicator(second); XCTAssertNotEqual(second, indicator, "kaydırınca sayfa çevrilmedi")
        wait(1)
        for _ in 0..<4 { touch(0.9); wait(1) }
        shot("03-ileride")
        touch(0.5); wait(1); shot("04-menu")
        press("İçindekiler ve notlar"); wait(1.5); shot("05-icindekiler")
        app.cells.element(boundBy: 1).tap(); wait(2.5); shot("06-bolum")
        // a long press selects a word and brings up the reader's own bar
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.45, dy: 0.5)).press(forDuration: 1.1); wait(2); shot("07-secim")
        let yellow = app.buttons["Sarı vurgula"]
        XCTAssertTrue(yellow.waitForExistence(timeout: 5), "seçim çubuğu çıkmadı")
        if yellow.exists { yellow.tap(); wait(1.5); shot("08-vurgu") }
        touch(0.5, 0.9); wait(1)
        if !app.buttons["Görünüm"].exists { touch(0.5, 0.9); wait(1) }
        press("Yer imi ekle"); wait(1)
        XCTAssertTrue(app.buttons["Yer imini kaldır"].waitForExistence(timeout: 5), "yer imi eklenmedi")
        press("Görünüm"); wait(1.5)
        press("Gece teması"); wait(1.5); shot("09-gorunum")
        press("Bitti"); wait(1.5)
        press("Kitapta ara"); wait(1.5)
        let f = app.textFields["searchField"]; f.tap(); f.typeText("istanbul\n"); wait(2); shot("10-arama")
        let hit = app.buttons["hit"].firstMatch
        XCTAssertTrue(hit.waitForExistence(timeout: 5), "aramada sonuç yok")
        if hit.exists { hit.tap() }
        wait(2.5); shot("11-gece-arama")
        touch(0.5); wait(1); press("Kitaplığa dön"); wait(2); shot("12-devam-et")
        // everything is still there after the app was ended
        app.terminate(); start(fresh: false)
        XCTAssertTrue(book("Test Kitabı").waitForExistence(timeout: 30), "yeniden açılınca kitaplık boş")
        book("Test Kitabı").tap(); waitIndicator(); wait(2); touch(0.5); wait(1); press("İçindekiler ve notlar"); wait(1)
        app.buttons["Notlar"].tap(); wait(1); shot("13-notlar")
        XCTAssertFalse(app.staticTexts["Metne uzun basıp seçerek vurgu ve not ekleyebilirsin."].exists, "vurgu saklanmadı")
    }

    func test2Formats() {
        start()
        XCTAssertTrue(book("Test Kitabı").waitForExistence(timeout: 60)); wait(4)
        for (i, name) in (env["TITLES"] ?? "").split(separator: "|").enumerated() {
            let b = book(String(name))
            for _ in 0..<4 where !b.isHittable { scrollList(); wait(0.5) }
            guard b.exists else { XCTFail("kitap yok: \(name)"); continue }
            b.tap(); waitIndicator()
            XCTAssertFalse(indicator.isEmpty, "açılmadı: \(name)")
            wait(2.5)
            let before = indicator
            touch(0.9); waitIndicator(before); wait(1); shot("2\(i)-\(name)")
            if before.contains("/ 1 ") == false { XCTAssertNotEqual(before, indicator, "çevrilmedi: \(name)") }
            touch(0.5); wait(1); press("Kitaplığa dön"); wait(1.5)
            for _ in 0..<3 { app.swipeDown() }
        }
    }

    func test4NightPdfAndSpeech() {
        start()
        XCTAssertTrue(book("PDF Deneme").waitForExistence(timeout: 60)); wait(3)
        book("PDF Deneme").tap(); waitIndicator(); wait(2)
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.4)).press(forDuration: 1.1); wait(2); shot("40-pdf-secim")
        if app.buttons["Yeşil vurgula"].waitForExistence(timeout: 4) { app.buttons["Yeşil vurgula"].tap(); wait(1.5); shot("41-pdf-vurgu") } else { XCTFail("PDF'te seçim çubuğu yok") }
        touch(0.5, 0.85); wait(1); press("Görünüm"); wait(1); press("Gece teması"); wait(1); press("Bitti"); wait(1.5); shot("42-pdf-gece")
        // the three page views: the indicator counts the left page of a pair
        for (name, picture) in [("İki sayfa", "44-pdf-iki"), ("Sürekli kaydırma", "46-pdf-surekli"), ("Tek sayfa", "48-pdf-tek")] {
            if !app.buttons["Görünüm"].exists { touch(0.5, 0.85); wait(1) }
            press("Görünüm"); wait(1); choose(name); wait(0.8); press("Bitti"); wait(1.5)
            if app.buttons["Görünüm"].exists { touch(0.5, 0.5); wait(1) }
            shot(picture); let before = indicator
            if name == "Sürekli kaydırma" { app.swipeUp(); app.swipeUp(); wait(2) } else { touch(0.95, 0.6); wait(2) }
            shot(picture + "-ileri"); XCTAssertNotEqual(before, indicator, "\(name): sayfa ilerlemedi")
        }
        // zoomed in, the next page keeps the zoom
        app.pinch(withScale: 2.2, velocity: 2); wait(1.5); shot("49-pdf-zoom"); let close = indicator
        touch(0.95, 0.6); wait(2.5); shot("49-pdf-zoom-sonraki"); XCTAssertNotEqual(close, indicator, "yakınken sayfa çevrilmedi")
        if !app.buttons["Kitaplığa dön"].exists { touch(0.5, 0.85); wait(1) }
        press("Kitaplığa dön"); wait(1.5)
        book("Test Kitabı").tap(); waitIndicator(); wait(2); touch(0.9); wait(1.5); touch(0.5); wait(1)
        press("Sesli oku"); wait(4); shot("43-sesli")
        XCTAssertTrue(app.buttons["Duraklat"].exists, "sesli okuma başlamadı")
        press("Duraklat"); XCTAssertTrue(app.buttons["Sürdür"].waitForExistence(timeout: 4)); press("Sesli okumayı bitir")
    }

    /// The map: the note first, then the real search, a page further on and back, and a place added by hand.
    func test6Map() {
        start(samples: env["MAP"])
        let b = book("Haritalı Hikâye")
        XCTAssertTrue(b.waitForExistence(timeout: 60)); wait(2)
        b.tap(); waitIndicator(); wait(2)
        let before = indicator
        touch(0.5); wait(1); press("Harita"); wait(1.5); shot("60-harita-not")
        press("Yerleri ara"); wait(5); shot("61-harita-arama")
        let status = app.staticTexts["mapStatus"]
        for _ in 0..<300 where !status.label.hasPrefix("Okuduğun") && !status.label.hasPrefix("Bazı") { wait(1) }
        NSLog("MAP status %@", status.label)
        wait(6); shot("62-harita-okunan")
        XCTAssertTrue(status.label.hasPrefix("Okuduğun") || status.label.hasPrefix("Bazı"), "arama bitmedi: \(status.label)")
        press("Hepsini göster"); wait(4); shot("63-harita-hepsi")
        press("Yer listesi"); wait(1.5); shot("64-harita-liste")
        let kobe = app.buttons["place-Kobe"]
        for _ in 0..<8 where !(kobe.exists && kobe.isHittable) { scrollList(); wait(0.5) }
        XCTAssertTrue(kobe.exists, "Kobe listede yok")
        if kobe.exists { kobe.tap(); wait(3); shot("65-harita-kart"); press("Sayfaya git"); waitIndicator(before); wait(2); shot("66-harita-sayfa"); XCTAssertNotEqual(before, indicator, "sayfaya gidilmedi") }
        touch(0.5); wait(1); press("Önceki yere dön"); wait(2); XCTAssertEqual(before, indicator, "eski yere dönülmedi")
        if !app.buttons["Harita"].exists { touch(0.5); wait(1) }
        press("Harita"); wait(3); press("Yer ekle"); wait(1)
        let f = app.textFields["placeField"]; XCTAssertTrue(f.waitForExistence(timeout: 5)); f.tap(); f.typeText("Kadife Balık"); press("Haritadan seç"); wait(2); shot("67-harita-sec")
        press("Buraya koy"); wait(2); shot("68-harita-eklendi")
        // on a small screen the first page ends before the name: then it says that the place comes later
        if app.staticTexts["placeLater"].exists { press("Hepsini göster"); wait(3); press("Yer listesi"); wait(1.5); 
            let added = app.buttons["place-Kadife Balık"]
            for _ in 0..<25 where !(added.exists && added.isHittable) { let c = app.collectionViews.firstMatch, t = app.tables.firstMatch; (c.exists ? c : t.exists ? t : app).swipeUp(velocity: .slow); wait(0.7) }   // rows below the screen do not exist yet
            XCTAssertTrue(added.exists, "eklenen yer listede yok"); if added.exists && added.frame.minY < 160 { app.swipeDown(velocity: .slow); wait(1) }   // not under the title of the list
            if added.exists { wait(1); added.tap(); wait(2); if added.exists && !app.staticTexts["placeName"].exists { added.tap(); wait(2) } }   // the first touch may only stop the list
            shot("69-harita-sonra")
        }
        XCTAssertTrue(app.staticTexts["placeName"].waitForExistence(timeout: 5))
        XCTAssertEqual(app.staticTexts["placeName"].label, "Kadife Balık")
        press("Yeri sil"); wait(1); XCTAssertTrue(app.buttons["Geri al"].exists); press("Kitaba dön"); wait(1)
    }

    /// A note opens over the page and the book stays where it is.
    func test5Notes() {
        start()
        XCTAssertTrue(book("Dipnot Denemesi").waitForExistence(timeout: 60)); wait(3)
        book("Dipnot Denemesi").tap(); waitIndicator(); wait(3)
        let before = indicator
        let web = app.webViews.firstMatch
        for (label, text) in [("2", "Bu notun iki paragrafı var"), ("3", "Reşad Ekrem Koçu")] {
            let link = web.links[label].firstMatch
            XCTAssertTrue(link.waitForExistence(timeout: 8), "not bağlantısı yok: \(label)")
            link.tap(); wait(1.5)
            XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", text)).firstMatch.exists, "not açılmadı: \(label)")
            shot("50-dipnot-\(label)")
            XCTAssertEqual(before, indicator, "dipnot sayfayı değiştirdi")
            press("Kapat"); wait(0.8)
        }
        web.links["2"].firstMatch.tap(); wait(1.5); press("Notun yerine git"); waitIndicator(before); wait(1.5); shot("51-notun-yeri")
        XCTAssertNotEqual(before, indicator, "notun yerine gidilmedi")
        press("Önceki yere dön"); for _ in 0..<10 where indicator != before { wait(1.5) }   // a busy machine needs longer to load the chapter
        XCTAssertEqual(before, indicator, "önceki yere dönülmedi")
    }

    /// The whole upper part of the page opens the menu, also at its edges.
    func test6TopOpensTheMenu() {
        start()
        XCTAssertTrue(book("Test Kitabı").waitForExistence(timeout: 60)); wait(3)
        for name in ["Test Kitabı", "PDF Deneme"] {
            book(name).tap(); waitIndicator(); wait(3); touch(0.9); wait(2)
            let before = indicator.components(separatedBy: " /")[0]
            for y in [0.035, 0.075, 0.12, 0.17] { for x in [0.06, y < 0.06 ? 0.25 : 0.5, 0.94] {   // the middle of the very top is the camera
                touch(x, y)
                XCTAssertTrue(app.buttons["Görünüm"].waitForExistence(timeout: 3), "\(name): menü açılmadı \(x),\(y)")
                XCTAssertEqual(before, indicator.components(separatedBy: " /")[0], "\(name): sayfa değişti \(x),\(y)")
                if app.buttons["Görünüm"].exists { touch(0.5, 0.45); wait(0.8) }
            } }
            touch(0.5); wait(1); press("Kitaplığa dön"); wait(1.5)
        }
    }

    func test3Screens() {
        start()
        XCTAssertTrue(book("Test Kitabı").waitForExistence(timeout: 60)); wait(3)
        press("Ayarlar"); wait(1.5); shot("30-ayarlar")
        app.staticTexts["Google Drive eşitlemesi"].tap(); wait(1.5); shot("31-esitleme")
        // asks Google for a sign-in code: the network and the key of this build work
        let code = app.buttons["Kodu kopyala ve Google’ı aç"]; var reasons: [String] = []
        for _ in 0..<2 where !code.exists {
            press("Google ile giriş yap"); if code.waitForExistence(timeout: 70) { break }
            let alert = app.alerts.firstMatch; reasons.append(alert.exists ? alert.staticTexts.allElementsBoundByIndex.map { $0.label }.joined(separator: " / ") : "yanıt yok")
            if alert.exists { alert.buttons.firstMatch.tap(); wait(5) }
        }
        print("GOOGLE-REASON \(reasons)")
        XCTAssertTrue(code.exists, "Google kod vermedi: \(reasons)")
        app.navigationBars.buttons.firstMatch.tap(); wait(1)
        app.staticTexts["Okuma görünümü"].firstMatch.tap(); wait(1.5); shot("32-gelismis")
        app.navigationBars.buttons.firstMatch.tap(); wait(1)
        press("Bitti"); wait(1)
        press("Okuma istatistikleri"); wait(1.5); shot("33-istatistik"); press("Bitti"); wait(1)
        press("Goodreads"); wait(1.5); shot("34-goodreads"); press("Bitti"); wait(1)
        press("Liste görünümü"); wait(1); shot("35-liste")
        book("Test Kitabı").press(forDuration: 1.2); wait(1); app.buttons["Kitap detayları"].tap(); wait(1.5); shot("36-detay")
    }

    /// Every visible text and spoken label; a Turkish letter among them means a missed translation.
    private func noTurkish(_ place: String) {
        let said = (app.staticTexts.allElementsBoundByIndex + app.buttons.allElementsBoundByIndex + app.switches.allElementsBoundByIndex).filter { $0.exists }.map { $0.label }
        let wrong = said.filter { $0.range(of: "[çğıöşüÇĞİÖŞÜ]|\\b(Kitap|Yazar|Sayfa|Kapat|Geri|Ara|Renkler|Ses|Sil|Not|Ekle|Durum)\\b", options: .regularExpression) != nil }
        XCTAssertTrue(wrong.isEmpty, "\(place): \(wrong)")
    }

    /// The phone is in English: so is the whole app.
    func test7English() {
        start(language: "en", samples: env["STORE_EN"])
        XCTAssertTrue(book("Harrow Point").waitForExistence(timeout: 60)); wait(3); noTurkish("library")
        press("Settings"); wait(1.5); noTurkish("settings"); shot("70-settings")
        app.staticTexts["Google Drive sync"].tap(); wait(1.5); noTurkish("sync"); app.navigationBars.buttons.firstMatch.tap(); wait(1)
        app.staticTexts["Reading appearance"].firstMatch.tap(); wait(1.5); noTurkish("appearance"); shot("71-appearance")
        app.swipeUp(); wait(1); noTurkish("appearance 2"); app.swipeUp(); wait(1); noTurkish("appearance 3")
        app.navigationBars.buttons.firstMatch.tap(); wait(1); press("Done"); wait(1)
        press("Reading statistics"); wait(1.5); noTurkish("statistics"); press("Done"); wait(1)
        press("Goodreads"); wait(1.5); noTurkish("goodreads"); press("Done"); wait(1)
        book("Harrow Point").press(forDuration: 1.2); wait(1); noTurkish("book menu"); app.buttons["Book details"].tap(); wait(1.5); noTurkish("details")
    }

    /// The pictures of the store page in all languages, with the invented books of tools/make_store_books.py.
    func test8StorePictures() {
        for (lang, folder, title, contents, look, night, done, note, close) in [
            ("en", "STORE_EN", "Harrow Point", "Contents and notes", "Appearance", "Night theme", "Done", "The harbour register", "Close"),
            ("tr", "STORE_TR", "Karataş Feneri", "İçindekiler ve notlar", "Görünüm", "Gece teması", "Bitti", "Liman kayıtlarında", "Kapat"),
            ("es", "STORE_ES", "El faro de Peñalba", "Índice y notas", "Apariencia", "Tema Noche", "Listo", "El registro del puerto", "Cerrar")] {
            start(language: lang, samples: env[folder])
            XCTAssertTrue(book(title).waitForExistence(timeout: 60)); wait(4); shot("store-\(lang)-1")
            book(title).tap(); waitIndicator(); wait(2.5); touch(0.5); wait(1)
            if !app.buttons[contents].exists { shot("menu-\(lang)"); wait(8); touch(0.5); wait(1.5); shot("menu-\(lang)-2") }   // a slow machine: the page was not ready for the first touch
            press(contents); wait(1.5); app.cells.firstMatch.tap(); wait(3)
            if app.buttons[close].firstMatch.exists { press(close); wait(1) }   // the page alone, without the way back
            shot("store-\(lang)-2")
            let link = app.webViews.firstMatch.links["1"].firstMatch
            if link.waitForExistence(timeout: 8) { link.tap(); wait(1.5); shot("store-\(lang)-3"); XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", note)).firstMatch.exists); press(close); wait(1) } else { XCTFail("no note link") }
            touch(0.5, 0.6); wait(1); press(look); wait(1.5); press(night); wait(1.5); shot("store-\(lang)-4"); press(done); wait(1.5)
            if app.buttons[look].exists { touch(0.5, 0.6); wait(1) }
            if lang != "en" {   // a word and its meaning: an English book, read with the dictionary of the phone's language
                app.terminate(); start(language: lang, samples: env["STORE_EN"]); XCTAssertTrue(book("Harrow Point").waitForExistence(timeout: 60)); wait(4)
                book("Harrow Point").tap(); waitIndicator(); wait(2.5); touch(0.5); wait(1); press(contents); wait(1.5); app.cells.firstMatch.tap(); wait(3)
            }
            app.coordinate(withNormalizedOffset: UIDevice.current.userInterfaceIdiom == .pad ? CGVector(dx: 0.5, dy: 0.3) : CGVector(dx: 0.79, dy: 0.778)).press(forDuration: 1.1); wait(2.5); shot("store-\(lang)-5")
            app.terminate()
        }
    }

    /// The iPad held sideways and turned while a book is open: the page is laid out again at the same place, notes and touches still work.
    func test9Sideways() throws {
        try XCTSkipUnless(UIDevice.current.userInterfaceIdiom == .pad)
        defer { XCUIDevice.shared.orientation = .portrait }
        start(language: "tr", samples: env["STORE_TR"])
        XCTAssertTrue(book("Karataş Feneri").waitForExistence(timeout: 60)); wait(3)
        XCUIDevice.shared.orientation = .landscapeLeft; wait(3); shot("90-yan-kitaplik")
        XCTAssertGreaterThan(app.frame.width, app.frame.height)
        book("Karataş Feneri").tap(); waitIndicator(); wait(4); touch(0.5); wait(1.5)
        if !app.buttons["İçindekiler ve notlar"].exists { wait(6); touch(0.5); wait(1.5) }
        press("İçindekiler ve notlar"); wait(1.5); shot("91-yan-icindekiler"); app.cells.firstMatch.tap(); wait(3)
        if app.buttons["Kapat"].firstMatch.exists { press("Kapat"); wait(1) }
        shot("92-yan-sayfa")
        let link = app.webViews.firstMatch.links["1"].firstMatch
        XCTAssertTrue(link.waitForExistence(timeout: 8)); if link.exists { link.tap(); wait(1.5); shot("93-yan-dipnot"); press("Kapat"); wait(1) }
        let title = app.webViews.firstMatch.staticTexts["Son Vapur"].firstMatch; XCTAssertTrue(title.exists && title.isHittable)
        XCUIDevice.shared.orientation = .portrait; wait(3); shot("94-dik-sayfa")
        XCTAssertTrue(title.exists && title.isHittable, "çevirince yer kayboldu")
        let before = indicator; touch(0.95); waitIndicator(before); XCTAssertNotEqual(before, indicator, "dik: sayfa çevrilmedi")
        XCUIDevice.shared.orientation = .landscapeRight; wait(3); let b2 = indicator; touch(0.95); waitIndicator(b2); XCTAssertNotEqual(b2, indicator, "yan: sayfa çevrilmedi"); shot("95-yan-ileri")
    }
}
