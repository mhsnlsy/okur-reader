# Papyrio

E-kitap okuyucu: Android (`app/`, `engine/`), Mac (`desktop/`) ve iPhone (`ios/`, bkz. `ios/README.md`) uygulaması. EPUB, MOBI/AZW3, PDF, TXT/RTF/DOC/DOCX/HTML. Android ve Mac, Google Drive üzerinden okuma ilerlemesi, vurgu ve notları eşitler; Goodreads kütüphanesi, çevrimdışı İngilizce–Türkçe sözlük, sözcük defteri ve Önizleme tarzı PDF araç çubuğu vardır.

## Derleme
**Android** (JDK 17, Android SDK): `./gradlew :engine:test :app:assembleRelease`. `local.properties` içine `sdk.dir=...` yazın.
**Mac** (macOS): `tools-mac/build-mac.sh` → `dist/Papyrio-<sürüm>-Mac-AppleSilikon.zip`. Geliştirme: `cd desktop && npm ci && npm start`.

## Gizli bilgiler (repoda yok)
| Ne | Nerede verilir |
|---|---|
| Google OAuth istemci gizli anahtarı | `OKUR_GOOGLE_CLIENT_SECRET` (Gradle özelliği veya ortam değişkeni); Mac'te ayrıca `desktop/src/main/google-secret.js` (örnek: `google-secret.example.js`) |
| Android imza anahtarı | `okur.keystore` (proje köküne, git yok sayar) ya da `OKUR_KEYSTORE_FILE`; şifreler `OKUR_KEYSTORE_PASSWORD`, `OKUR_KEY_ALIAS`, `OKUR_KEY_PASSWORD` |

İmza anahtarı yoksa uygulama debug anahtarıyla imzalanır; telefondaki Papyrio'nun üstüne **kurulmaz** (farklı imza). Google gizli anahtarı yoksa Google girişi kapalı kalır.

### GitHub Actions
Depo → Settings → Secrets and variables → Actions içine: `OKUR_KEYSTORE_BASE64` (keystore dosyasının base64'ü), `OKUR_KEYSTORE_PASSWORD`, `OKUR_KEY_ALIAS`, `OKUR_KEY_PASSWORD`, `OKUR_GOOGLE_CLIENT_SECRET`. `v*` etiketi (ör. `v1.12.0`) APK ve Mac zip'ini Release'e ekler.

## Lisans notu
Çevrimdışı sözlük verisi **FreeDict İngilizce–Türkçe** (GPL; gtksozluk2'den) olup `app/src/main/assets/dict` ve `desktop/assets/dict` altındadır; lisans metni `LICENSE.txt`. Uygulama kodu için henüz lisans seçilmedi.

## Çevrimdışı sözlükler (1.14.0)
İngilizce→Türkçe/İngilizce/İspanyolca/Çince/Fransızca/Almanca ve İspanyolca→İngilizce sözlükleri uygulamanın içinde. Android: Ayarlar ▸ Çevrimdışı sözlük (ve Çevir penceresinde); Mac: Ayarlar ▸ Çevrimdışı sözlük. Kaynaklar ve lisanslar `assets/dict/LICENSE-*.txt`; dosyalar `tools/make_dicts.py` ile üretilir (Wiktionary verisi CC BY-SA 4.0, WordNet, FreeDict GPL).

## Dil karışımı (Android, 1.26.0)
Türkçe ya da İngilizce bir kitabın kelimeleri okudukça İspanyolcaya (Türkçe kitapta İngilizceye de) döner. Kitap açıkken alt paneldeki ⋮ ▸ "Kitaba başka dil karıştır". PDF'te yoktur. Her şey telefonda olur, internete bir şey sorulmaz.
- Motor `engine/.../weave`: `Lexicon` 1.600 kelimelik listeyi ve çekimleri, `Weaver` hangi kelimenin nerede değişeceğini, `WovenBook` değişmiş kitabı verir. Aynı `WeavePlan` hep aynı metni üretir; plan `books.weave` sütunundadır.
- **Veritabanına ve eşitlemeye her zaman kitabın asıl konumu yazılır.** Ekrandaki konum `ReaderController.toPage` / `toBook` ile çevrilir. Karışımı açmak, değiştirmek ya da kapatmak bu yüzden yer imlerini, notları, haritayı ve öbür cihazları etkilemez. Yeni bir konum kaydeden kod da `toBook` kullanmalıdır.
- Karışım açıldığı sayfadan başlar (`WeavePlan.start`). Sesli okuma, karışık cümleyi yazarın yazdığı gibi okur.
- Kelime listesi `tools/make_words.py` ile `tools/words/` dosyalarından üretilir (`pip install wordfreq`; sıklık verisi CC BY-SA 4.0).
- Mac ve iPhone'da henüz yok; o cihazlar kitabı karışımsız gösterir.

## Kitabın haritası (Android, Mac, iPhone; EPUB)
Kitapta geçen yerler `engine/.../places` içinde bulunur ve ekrana bağlı değildir. `PlaceFinder` adları metinden telefonda ayıklar, `PlaceResolver` konumları seçer, `PlaceSources` yalnızca yer adını Wikidata'ya, orada yoksa OpenStreetMap'e (Photon, yanıt vermezse Nominatim) sorar. Harita sayfası `app/src/main/assets/map` (MapLibre, OpenFreeMap) `reader.js` gibi ortaktır.
- Harita şehir, semt, mahalle, sokak, istasyon, park ve doğal yerleri gösterir. Kafe, otel, mağaza, okul, hastane, müze ve ibadet yeri aranmaz (`PlaceKind.isVenue`).
- Mac ve iPhone aynı kuralları `desktop/src/engine/places.js` ile çalıştırır. Sözcük listeleri Kotlin dosyalarından `tools/make_places_words.py` ile üretilir. Kotlin tarafında bir liste değişirse bu betik yeniden çalıştırılır. `desktop/test/places.test.js` iki motorun örnek öykülerde aynı sonucu verdiğini denetler (kayıtlı yanıtlar `samples/places/answers.json`, yenilemek için `PLACES_RECORD=1`).
- Harita sayfası tektir: `app/src/main/assets/map`. `desktop/assets/map` ona bağdır, iPhone aynı klasörü pakete alır. Saklama ve eşitleme Android'de `BookPlaces.kt`, Mac ve iPhone'da `desktop/src/main/places.js` içindedir.
- İlk açılışta neyin internete sorulduğu anlatılır, kullanıcı onaylamadan ne arama ne harita yüklenir.
- Okuma konumu: cihazlar arasında `movedAt` karar verir (dosyada `posAt`). Yalnızca okumak ya da atlamak onu yeniler; kitabı açmak, kapatmak veya sayfaların yeniden dizilmesi yenilemez. Kural `library.js` ve `ReaderScreen.kt` içinde, denetimi `desktop/test/position.test.js`. Açık kitaba daha yeni bir yer gelirse sayfa kendiliğinden değişmez, okura sorulur.
- Eşitleme: cihaz dosyasındaki `reach` ve `places` alanları. Bir cihazda biten arama ötekinde yeniden yapılmaz. Kullanıcının düzeltmelerinden en yenisi geçerlidir. Cümleler eşitlenmez, her cihaz kitaptan kendisi çıkarır.
- Arama, onaydan sonra kitabın haritası ilk açıldığında başlar. `Reach` okunan yeri izler: ileri atlamak yer göstermez, oradan 5 sayfa okumak gösterir.
- Kullanıcının düzelttiği, eklediği veya sildiği yere yeniden arama dokunmaz.
- Gerçek servislerle ölçüm: `.github/workflows/places.yml`. Nominatim saniyede en çok 1 istek kabul eder ve bu sınır bütün kullanıcıların toplamı içindir; uygulama yaygınlaşırsa kendi arama sunucusu gerekir.
