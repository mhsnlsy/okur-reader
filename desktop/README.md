# Papyrio — e-kitap okuyucu (Android + Mac)

EPUB, MOBI (DRM'siz), PDF ile Word (DOCX, DOC), RTF, TXT ve HTML belgelerini okur. Android uygulaması (Kotlin, Jetpack Compose) ve Mac uygulaması (Electron) aynı motoru ve aynı dosya biçimini kullanır; ikisi Google hesabı ya da ortak bir klasör üzerinden eşitlenir.

## Kurulum

### Android (Papyrio-1.6.0.apk)
1. APK'yı telefona aktar, aç, "bilinmeyen kaynaklardan yüklemeye" izin ver.
2. Önceki sürümlerle aynı anahtarla imzalıdır; üstüne kurulur, kitaplık silinmez.

### Mac (Papyrio-1.12.0-Mac-AppleSilikon.zip)
1. Paket yalnızca **Apple Silikon** (M1 ve sonrası) içindir. Mac'in işlemcisine bak: Apple menüsü → Bu Mac Hakkında → "Apple M…" yazmalı. (Intel Mac için artık paket üretilmiyor.)
2. Zip'i aç, `Papyrio` uygulamasını Uygulamalar klasörüne sürükle.
3. İlk açılışta macOS "doğrulanamadı" der (uygulama Apple'a kayıtlı geliştirici imzası taşımaz). Uygulamaya **sağ tıkla → Aç → Aç** de. Yine açılmazsa: Sistem Ayarları → Gizlilik ve Güvenlik → aşağıda "Yine de aç".

## Desteklenen biçimler
Kitaplığa EPUB, MOBI/AZW/AZW3/PRC, PDF, **DOCX, DOC, RTF, TXT, HTML/HTM** eklenebilir (dosya seçici, klasörden ekleme, Mac'te sürükle-bırak). Belge biçimleri aynı okuyucuda açılır: yazı tipi, tema, arama, sesli okuma, yer imi, vurgu, not, istatistik ve eşitleme EPUB ile aynı çalışır.

| Biçim | Neler okunur |
|---|---|
| DOCX | Başlıklar (Başlık 1-6, anahat düzeyi), kalın/eğik/altı çizili/üstü çizili, üst-alt simge, madde ve numaralı listeler, tablolar (birleştirilmiş hücreler dahil), bağlantılar, gömülü PNG/JPEG/GIF/WebP/SVG resimler, hizalama, belge bilgileri (başlık, yazar). Bölümler "Başlık 1"de başlar. |
| DOC (Word 97-2003, Word 6/95) | Metin, "Başlık N" stilleriyle başlıklar, bağlantı alanları, basit tablolar, belge bilgileri. **Biçimlendirme (kalın/eğik), listeler ve resimler yoktur.** Parolalı dosya açılmaz. |
| RTF | Başlıklar, kalın/eğik/altı çizili, tablolar, bağlantılar, gömülü PNG/JPEG, Türkçe dahil kod sayfaları ve `\u` Unicode karakterleri, belge bilgileri. Listeler dosyada yazılı numara/işaretle görünür. |
| TXT | UTF-8, UTF-16 (BOM'lu/BOM'suz) ve Windows-1254 (Türkçe) otomatik algılanır; elle satır kırılmış paragraflar birleştirilir; "BÖLÜM 1", "Chapter 2", Roma rakamı ve BÜYÜK HARFLİ satırlar başlık olur. |
| HTML/HTM | Sayfa olduğu gibi gösterilir (betikler ve formlar temizlenir), kodlama algılanır, h1-h6 içindekiler olur. Tek dosya eklendiği için yanındaki resim/CSS dosyaları yoktur; gömülü (data:) resimler görünür. |

Belgeler "kitap" gibi içe aktarılıp uygulamanın kendi kopyasında saklanır; özgün dosya değişirse kitaplık güncellenmez. Parolalı veya bozuk belgeler anlaşılır bir hata mesajıyla reddedilir.

## Eşitleme (telefon ↔ Mac)
İki yöntem var; ikisi de aynı dosya biçimini kullanır.

### 1) Google hesabı (önerilen)
1. Mac: Papyrio → Ayarlar (⌘,) → Cihazlar arası eşitleme → Yöntem **Google hesabı** → **Google ile giriş**. Ekranda bir kod çıkar; açılan sayfaya (google.com/device) kodu yaz, hesabını seç, izin ver.
2. Telefon: Papyrio → Ayarlar → Cihazlar arası eşitleme → **Google ile giriş**; aynı adımlar.
3. İki cihazda da **aynı Google hesabı** olmalı. "Şimdi eşitle"ye bas; sonrası otomatik (açılışta ve belirli aralıklarla).

Veriler Google Drive'ında **"Papyrio Sync"** adlı tek bir klasörde durur. İstenen izin `drive.file`: uygulama yalnızca kendi oluşturduğu dosyalara erişir, Drive'ındaki diğer dosyaları göremez. (Google, cihaz koduyla girişte gizli klasör iznini kabul etmediği için bu izin seçildi.) Ayrıca e-posta adresi istenir (hangi hesabın bağlı olduğunu göstermek için). Klasörü Drive'dan silersen bir sonraki eşitlemede yeniden oluşturulur.
Not: Google'daki uygulama kaydı "In production" durumunda (ana sayfa: mhsnlsy.github.io/okur, gizlilik politikası: mhsnlsy.github.io/okur/gizlilik). `drive.file` izni hassas sayılmadığı için Google doğrulaması gerekmez ve giriş anahtarı 7 günde sona ermez. Google Cloud projesi: `okur-reader` (Auth Platform).

### 2) Ortak klasör
Syncthing (telefon: Syncthing-Fork, Mac: Syncthing) ya da Google Drive / iCloud Drive klasörü; iki tarafta da aynı klasörü seç.

Her iki yöntemde `devices/<cihaz>.json` (her cihaz yalnızca kendi dosyasını yazar) ve `books/<sha1>.<uzantı>` (kitap dosyaları, isteğe bağlı) tutulur.

Eşitlenenler: okuma konumu (en yeni olan kazanır), okuma durumu, yer imleri, notlar ve vurgular (**PDF vurguları ve notları dahil**), koleksiyonlar, tema renkleri ve metin stilleri, okuma süresi geçmişi (istatistikler), kitap dosyaları, kitap silme.
Eşitlenmeyenler: yazı boyutu, kenar boşlukları ve sayfa efekti (ekran başına farklı), uygulama teması/parlaklık.

Çakışma kuralları: konum ve durumda son değişiklik kazanır; yer imi ve notlar birleştirilir; silme kayıtları kalıcıdır (silinen geri gelmez).

## Kullanım
* Sayfa çevirme — Mac: ←/→, boşluk, trackpad kaydırma, ekranın kenarına tıklama; telefon: dokun/kaydır.
* **Sayfaya veya yüzdeye git** (Mac ⌘G ya da alttaki sayfa yazısına tıkla; telefonda ⋮ menüsü): sayfa ya da yüzde yazılır, hangisine en son dokunduysan o kullanılır. Kindle'da "%42" yazan yere gitmek için yüzdeyi yaz.
* Mac kısayolları: ⌘F ara, ⌘G sayfaya/yüzdeye git, ⌘B yer imi, ⌘T okuma ayarları, ⌘+/⌘− yazı boyutu, Esc geri/kütüphane, ⌘O kitap ekle, ⇧⌘S eşitle.
* Bağlantıya/aramaya gidince alttaki **"Sayfa N · geri dön"** düğmesi eski yere döndürür.
* Göz konforu (sıcak ekran) ve karartma uygulama içindedir; telefonun/Mac'in kendi ayarına dokunmaz.

## Seçim menüsü ve vurgu metni
* Metni seçince seçimin yanında menü çıkar: dört vurgu rengi, not, kopyala, çevir (Google Çeviri), web'de ara, paylaş, sözlük (Mac'te ayrıca "buradan sesli oku").
* **Vurgu ve notlar (metin):** kitabın detay sayfasında (Mac'te ayrıca kitap sağ tık menüsünde ve okuyucudaki Notlar sekmesinde) açılır. Vurgular renge göre gruplanır, notlar vurgunun altında yazılır. Uygulamada okunur, kopyalanır, paylaşılır ya da `.txt` olarak kaydedilir. Metin her açılışta vurgulardan üretilir; kütüphanede ayrı kitap olarak görünmez.

## Kindle vurgularını aktarma (yalnızca Mac)
* Kindle'ı USB ile Mac'e bağla, **Dosya ▸ Kindle vurgularını al…** (ya da Ayarlar ▸ Kindle vurguları) de. Kindle'ın `documents/My Clippings.txt` dosyası otomatik bulunur; bulunamazsa dosyayı sen seçersin.
* Kitaplar başlıkla eşleşir (Kindle'daki başlık Papyrio'dakiyle aynı olmalı). Kindle yalnızca vurgu metnini verdiği için Papyrio bu metni kitabın içinde arar ve oraya işaretler; vurguya bağlı Kindle notu varsa nota eklenir. Aynı vurgu ikinci kez aktarılmaz. Aktarılan vurgular eşitleme ile telefona da gider.
* Aktarılamayanlar: kitapta bulunamayan metinler (Kindle'ın yeniden yazdığı biçimlendirme, farklı basım vb.; liste gösterilir, panoya kopyalanabilir), yer imleri, PDF kitaplar. Okuma konumu aktarılmaz: Amazon konumu yalnızca kendi sunucusunda tutuyor. Onun yerine yüzdeyle git.
* Papyrio'dan Kindle'a hiçbir şey yazılmaz.

## Kullanılan kütüphaneler ve lisanslar
Android: Kotlin / kotlinx (Apache-2.0), Jetpack Compose, Room, DataStore, Core, Activity, Lifecycle, DocumentFile (Apache-2.0), jsoup (MIT), PdfBox-Android (Apache-2.0). Yazı tipleri: Literata, Lora, Merriweather, Source Sans, Atkinson Hyperlegible (SIL OFL 1.1; lisans dosyaları `assets/fonts` içinde).
Mac: Electron (MIT), cheerio (MIT), adm-zip (MIT), pdf.js / pdfjs-dist (Apache-2.0).

## İzinler
Android: **internet izni** yalnızca Google ile eşitleme içindir (Drive'a bağlanır). Kitap içeriğini gösteren WebView her türlü ağ yüklemesine kapalıdır; kitaplar internete hiçbir şey göndermez. Düz HTTP yalnızca yerel test adreslerine (10.0.2.2, localhost) açıktır. Dosyalar sistem dosya seçicisiyle (SAF) açılır; ortak klasör yönteminde yalnızca seçtiğin klasöre kalıcı okuma/yazma izni alınır.

## Derleme
Android: `./gradlew :app:assembleDebug` (APK: `app/build/outputs/apk/debug`), `./gradlew :app:assembleRelease` (aynı `okur.keystore` ile imzalar). Testler: `./gradlew :engine:test`, cihazda `:app:connectedAndroidTest`.
Mac: `cd desktop && npm install && npm start`; testler `npm test` (JS motorunu Kotlin motorunun çıktısıyla karşılaştırır). .app paketi, indirilen Electron macOS sürümüne `desktop/src` + `desktop/assets` + üretim bağımlılıkları eklenerek oluşturulur ve ad-hoc imzalanır.

## Sınırlamalar (dürüst liste)
* Mac uygulaması gerçek bir Mac'te denenmedi; Linux üzerinde aynı Electron sürümüyle (arayüz, okuma, eşitleme) test edildi. Mac paketi ad-hoc imzalıdır; ilk açılışta uyarı çıkar.
* Google ile giriş gerçek Google sunucusuna karşı uçtan uca denenmedi (ortamda Google'a erişim yoktu); Mac ve Android Drive istemcisi sahte bir Google sunucusuna karşı test edildi. Telefonda giriş ve Android'in yeni PDF vurgu / okuma süresi eşitleme yolları gerçek cihazda/emülatörde denenmedi (ortamda emülatör çalışmıyor).
* Mac'te sayfa kıvrılma efekti, sayfanın görüntüsünü alıp katlama animasyonu oynatan bir benzetimdir (telefondaki gibi gerçek sayfa dokusu değil); bölüm geçişlerinde normal çevirmeye döner.
* Google girişinde aşama aşama günlük tutulur (Android logcat etiketi `OkurGoogle`); belirteç, anahtar ve hesap bilgisi günlüğe yazılmaz. Giriş hatası ekranda hangi aşamada (kod alma, onay, token isteği) olduğunu söyler.
* Eski telefon PDF vurguları, taşınabilir konum bilgisini eşitleme anında kazanır.
* Mac'te sesli okuma (TTS) ve sözlük denenmedi.
* DRM'li kitaplar açılmaz.
* Belge biçimleri sayfa düzenini değil akan metni gösterir: sayfa kenarlıkları, üstbilgi/altbilgi, dipnotlar, metin kutuları, şekiller, WMF/EMF resimler, yazı tipleri ve renkler taşınmaz. DOC'ta biçimlendirme ve resim yoktur; boş hücreli DOC tablolarında sütunlar kayabilir. DOCX/DOC dosyalarında Word'ün gerçek çıktısıyla değil LibreOffice, Pandoc ve python-docx ile üretilmiş örneklerle test edildi.
* Eski sürüm uygulamalar yeni biçimlerin eşitlenen kitap dosyalarını tanımaz; iki cihazı da 1.6.0'a güncelle.

## Testler
* `desktop/test/` : Mac motoru (`engine.test.js`), belge biçimleri (`formats.test.js`; Kindle içe aktarma `kindle.test.js`, "yüzde ile git" arayüz denemesi `ui-goto.js`; örnekler `samples/docs`; `ui-docs.js` Electron'da içe aktarıp açma denemesi), klasör eşitleme (`sync-test.js`) ve sahte Google sunucusuna karşı Google eşitleme (`gsync-test.js`, `mock-google.js`).
* `engine/src/test/.../DocumentsTest.kt` : Kotlin motorunda aynı belge örnekleri (Mac testleriyle aynı beklentiler; örneklerde iki motor bire bir aynı çıktıyı üretir).
* `testler/jvmtest/` : Android'in gerçek `Google.kt` dosyasını sahte Google sunucusuna karşı JVM'de koşturan giriş/Drive testleri (bağlantı kopması, slow_down, süresi dolan kod, eksik yenileme anahtarı, oturumun korunması…). Çalıştırmak için `settings.gradle.kts` dosyasına `include(":jvmtest")` ve `jvmtest` klasörünü proje köküne eklemek yeterli; ek olarak `org.json` ve `android.*` için yazılmış küçük taslaklar klasörün içindedir.


## Goodreads (1.9.0)
Ayarlar ▸ Goodreads ▸ "Giriş yap" (ya da kütüphane çubuğundaki **G** düğmesi) Goodreads'in kendi giriş sayfasını ayrı bir pencerede açar. Şifreyi Papyrio görmez; oturum yalnızca bu pencerenin kendi depolamasında kalır. Giriş sonrası hesap numarası sayfadan tanınır ve Okunacak / Okunuyor / Okundu rafları aynı pencerede okunur. Kitaplar Papyrio kitaplığından ayrı tutulur (`goodreads.json`). Okuma sırasında pencere açık kalmalıdır. Çıkış yapınca kitaplar ve oturum silinir.

## PDF yakınlaştırma, çevrimdışı sözlük ve sözcük defteri (1.11.0)
- **PDF zoom (Mac):** trackpad'de iki parmakla aç/kapa (pinch), ⌘+ / ⌘− / ⌘0, çift tık, sağ alttaki −/%/+ çubuğu. Yakınlaşınca iki parmakla kaydırma sayfayı kaydırır; sayfa sonunda bir itme sonraki sayfaya geçer. Zoom sayfa çevirince korunur. En çok %500.
- **PDF zoom (Android):** iki parmakla aç/kapa, çift dokunma, alttaki −/%/+ çubuğu (menü açıkken ya da yakınlaşınca görünür); en çok %800, sayfa çevirince korunur.
- **Çevrimdışı sözlük:** FreeDict İngilizce–Türkçe (GPL, ~34 bin madde, `assets/dict`). Kelime seçince anlamı seçim çubuğunun üstünde çıkar; Çevir sözlük penceresini açar. Sözlükte yoksa ve internet varsa Google Çeviri açılır.
- **Sözcük defteri:** Çevir'e basılan kelime (en çok 4 kelime / 40 karakter) deftere eklenir; üst çubuktaki 📓 ya da Ayarlar'dan açılır; CSV olarak kaydedilir (Kelime, Anlam, Kitap, Tarih, Kaç kez). Android ile defter henüz eşitlenmez.

## PDF araç çubuğu (1.12.0)
Mac'te PDF açıkken, menü çubuğu görününce altında Önizleme tarzı bir araç çubuğu çıkar:
- **Zoom:** −, yüzde (sayfaya sığdır), +.
- **Vurgu:** 🖍 düğmesi vurgu modunu açar (seçilen metin hemen boyanır), ▾ ile renk seçilir. Vurgular telefonla eşitlenir.
- **Döndür:** sayfayı 90° çevirir (Mac'te kitap başına hatırlanır). İşaretler sayfayla birlikte döner.
- **Markup (Ⓐ):** ikinci satırı açar: Metin seç, Metin kutusu (sayfada bir yere tıkla, yaz; sürükleyerek taşı, tıklayarak düzenle; boyut, renk, genişlik), vurgu renkleri.
- **Paylaş (⇪):** "Vurgu ve notlarla PDF olarak kaydet…" vurguları ve metin kutularını yeni bir PDF dosyasına işler (orijinale dokunulmaz). Finder'da göster.
- **Bilgi, Ara.**
- Metin kutuları Papyrio içinde saklanır ve telefonla eşitlenir; Android'de renkli not alanı olarak görünür (metin kutusunun yazısı Android'de sayfa üstünde çizilmez, notlar listesinde okunur).
- **Android:** zoom çubuğuna vurgu modu (renk seçimli) ve arama eklendi. Döndürme ve metin kutusu oluşturma Android'de yok.

## Çevrimdışı sözlükler (1.14.0)
İngilizce→Türkçe/İngilizce/İspanyolca/Çince/Fransızca/Almanca ve İspanyolca→İngilizce sözlükleri uygulamanın içinde. Android: Ayarlar ▸ Çevrimdışı sözlük (ve Çevir penceresinde); Mac: Ayarlar ▸ Çevrimdışı sözlük. Kaynaklar ve lisanslar `assets/dict/LICENSE-*.txt`; dosyalar `tools/make_dicts.py` ile üretilir (Wiktionary verisi CC BY-SA 4.0, WordNet, FreeDict GPL).
