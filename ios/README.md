# Papyrio – iPhone

SwiftUI uygulaması (iOS 15+). Motor, kitaplık, eşitleme, Goodreads, sözlük ve sözcük defteri Mac sürümünün kodudur (`desktop/src`): `ios/core` bunları tek dosyada toplar, uygulama gizli bir web görünümünde çalıştırır. Sayfaları her üç platformda aynı `reader.js` dizer. PDF'ler PDFKit ile açılır.

- `core/src/main.js` çekirdeğin Swift'e açtığı çağrılar; `core/shims` Node modüllerinin iOS karşılıkları. Test: `cd core && npm ci && node build.mjs /tmp/core.js && python3 test/core_test.py /tmp/core.js`
- `Papyrio/Core.swift` köprü, `Reader.swift` akışkan kitaplar, `PdfReader.swift` PDF, `Speech.swift` sesli okuma.
- Xcode projesi `project.yml` dosyasından XcodeGen ile üretilir. Derleme ve arayüz testleri: `.github/workflows/ios.yml` (`papyrio-iphone` çıktısı imzasız IPA'dır).
- Dipnotlar: `desktop/src/engine/notes.js` (Android'de `Footnotes.kt`). Bağlantı bir notsa metni sayfanın üstünde açılır, kitap yerinden oynamaz. Test kitabı `tools/make_notes_sample.py` ile üretilir; `core/test/notes_test.py` her bağlantıyı tarayıcıda tıklar ve Kotlin testinin verisini yazar.
