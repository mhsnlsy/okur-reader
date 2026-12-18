#!/usr/bin/env python3
"""Creates the test books in samples/. MOBI files need calibre's ebook-convert, the PDF needs reportlab."""
import os, subprocess, zipfile, struct, zlib, random, sys

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "samples")
os.makedirs(OUT, exist_ok=True)

def png(w, h, rgb1, rgb2):
    rows = b"".join(b"\x00" + bytes(c for x in range(w) for c in (rgb1 if (x // 40 + y // 40) % 2 else rgb2)) for y in range(h))
    chunk = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")

WORDS = ("İstanbul'un yedi tepesi üzerinde güneş ağır ağır yükselirken Galata Köprüsü'nde balıkçılar oltalarını hazırlıyordu "
         "şehrin gürültüsü henüz başlamamıştı çınar ağaçlarının gölgesinde oturan yaşlı adam geçmişi düşünüyor ığdır öğüt üşümek "
         "Boğaz'ın serin suları vapurların düdüğüyle uyanıyor martılar gökyüzünde daireler çiziyordu kütüphanede saklanan el yazmaları").split()

def para(seed, n=60):
    r = random.Random(seed)
    s = " ".join(r.choice(WORDS) for _ in range(n))
    return s[0].upper() + s[1:] + "."

def page(title, body, css=True):
    link = '<link rel="stylesheet" type="text/css" href="../css/book.css"/>' if css else ""
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="tr" lang="tr">
<head><title>{title}</title>{link}</head>
<body>
{body}
</body></html>'''

CSS = """p { margin: 0 0 0.6em 0; }
.kirmizi { color: #c00000; }
h1.title { text-align: center; }
.epigraph { margin-left: 30%; font-style: italic; }
.poem { margin: 1em 2em; }
"""

STYLES = """<section epub:type="chapter" id="stiller">
<h1>Metin Türleri</h1>
<h2 id="h2">Header iki</h2><h3>Header üç</h3><h4>Header dört</h4><h5>Header beş</h5><h6>Header altı</h6>
<h1 class="title">Kitap Başlığı</h1>
<p class="subtitle">Alt başlık</p>
<blockquote class="epigraph"><p>Epigraf metni burada durur.</p><p class="text-author">Yahya Kemal</p></blockquote>
<div class="poem"><h3 class="title">Şiir Başlığı</h3><div class="stanza"><p class="verse">Birinci dize</p><p class="verse">İkinci dize</p></div></div>
<p>Bir <cite>alıntı kaynağı</cite> ve <i>italik</i>, <em>vurgu</em>, <b>kalın</b>, <strong>güçlü</strong>, <dfn>tanım</dfn>.</p>
<dl><dt>Terim</dt><dd>Terimin açıklaması.</dd></dl>
<pre>  önceden   biçimlenmiş
      metin</pre>
<p><code>kod()</code> <s>üstü çizili</s> x<sup>2</sup> H<sub>2</sub>O <time datetime="1453-05-29">29 Mayıs 1453</time></p>
<p>Bir <a id="ic" href="c2.xhtml#hedef">iç bağlantı</a>, bir <a id="dis" href="https://example.org/">dış bağlantı</a> ve dipnot<a epub:type="noteref" id="nr" href="#fn1">[1]</a>.</p>
<p id="img"><img src="../img/resim.png" alt="resim"/></p>
<div class="annotation"><p>Bu bir açıklama (annotation) paragrafıdır.</p></div>
<p id="duz">Bu sıradan bir paragraftır: çğıöşü ÇĞİÖŞÜ. """ + para(1) + """</p>
<p class="kirmizi" id="renkli">Kitabın kendi CSS'i ile kırmızı paragraf.</p>
<aside epub:type="footnote" id="fn1"><p>Birinci dipnotun metni.</p></aside>
</section>"""

def epub(path, version=3, encrypted=False):
    chapters = [("cover.xhtml", "Kapak", '<div><img src="../img/kapak.png" alt="Kapak"/></div>'),
                ("c1.xhtml", "Metin Türleri", STYLES),
                ("c2.xhtml", "Birinci Bölüm", '<section><h1>Birinci Bölüm</h1>' + "".join(f"<p>{para(100+i)}</p>" for i in range(20))
                 + '<p id="hedef">Bağlantının hedefi burasıdır: <b>Süleymaniye</b>.</p>' + "".join(f"<p>{para(200+i)}</p>" for i in range(10)) + "</section>"),
                ("c3.xhtml", "İkinci Bölüm", "<section><h1>İkinci Bölüm</h1>" + "".join(f"<p>{para(300+i)}</p>" for i in range(40)) + "</section>"),
                ("c4.xhtml", "Üçüncü Bölüm", "<section><h1>Üçüncü Bölüm</h1>" + "".join(f"<p>{para(400+i)}</p>" for i in range(25)) + "<p>Son söz: Ayasofya.</p></section>")]
    with zipfile.ZipFile(path, "w") as z:
        z.writestr("mimetype", "application/epub+zip", compress_type=zipfile.ZIP_STORED)
        z.writestr("META-INF/container.xml", '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
        if encrypted:
            z.writestr("META-INF/encryption.xml", '<encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><EncryptedData xmlns="http://www.w3.org/2001/04/xmlenc#"><EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/><CipherData><CipherReference URI="OEBPS/text/c1.xhtml"/></CipherData></EncryptedData></encryption>')
        items = "".join(f'<item id="c{i}" href="text/{f}" media-type="application/xhtml+xml"/>' for i, (f, _, _) in enumerate(chapters))
        refs = "".join(f'<itemref idref="c{i}"/>' for i in range(len(chapters)))
        nav = '<item id="nav" href="text/nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>' if version == 3 else ""
        title = "Test Kitabı: Şehir ve Işık" if version == 3 else "Eski Biçim Kitabı"
        z.writestr("OEBPS/content.opf", f'''<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="{version}.0" unique-identifier="uid">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="uid">urn:uuid:12345678-1234-1234-1234-123456789abc</dc:identifier>
<dc:title>{title}</dc:title><dc:creator>Ayşe Yılmaz</dc:creator><dc:language>tr</dc:language><dc:publisher>Deneme Yayınları</dc:publisher>
<dc:description>Okuyucuyu sınamak için hazırlanmış kitap.</dc:description><meta name="cover" content="cover"/></metadata>
<manifest>{items}{nav}<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
<item id="css" href="css/book.css" media-type="text/css"/><item id="cover" href="img/kapak.png" media-type="image/png"/><item id="res" href="img/resim.png" media-type="image/png"/></manifest>
<spine toc="ncx">{refs}</spine></package>''')
        points = "".join(f'<navPoint id="n{i}" playOrder="{i+1}"><navLabel><text>{t}</text></navLabel><content src="text/{f}"/></navPoint>' for i, (f, t, _) in enumerate(chapters))
        z.writestr("OEBPS/toc.ncx", f'<?xml version="1.0"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><navMap>{points}</navMap></ncx>')
        if version == 3:
            lis = "".join(f'<li><a href="{f}">{t}</a></li>' for f, t, _ in chapters)
            lis = lis.replace('<li><a href="c2.xhtml">Birinci Bölüm</a></li>', '<li><a href="c2.xhtml">Birinci Bölüm</a><ol><li><a href="c2.xhtml#hedef">Süleymaniye</a></li></ol></li>')
            z.writestr("OEBPS/text/nav.xhtml", page("İçindekiler", f'<nav epub:type="toc"><ol>{lis}</ol></nav>', False))
        for f, t, b in chapters:
            z.writestr("OEBPS/text/" + f, page(t, b), compress_type=zipfile.ZIP_DEFLATED)
        z.writestr("OEBPS/css/book.css", CSS)
        z.writestr("OEBPS/img/kapak.png", png(480, 720, (40, 60, 110), (200, 150, 80)))
        z.writestr("OEBPS/img/resim.png", png(320, 160, (20, 120, 90), (230, 230, 210)))

def mobi(src, name, kind, extra=()):
    subprocess.run(["ebook-convert", src, os.path.join(OUT, name), "--mobi-file-type", kind, *extra], check=True, stdout=subprocess.DEVNULL)

def pdf(path):
    from reportlab.lib.pagesizes import A5
    from reportlab.pdfgen import canvas
    from reportlab.pdfbase import pdfmetrics
    from reportlab.pdfbase.ttfonts import TTFont
    pdfmetrics.registerFont(TTFont("DejaVu", "/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf"))
    w, h = A5
    c = canvas.Canvas(path, pagesize=A5)
    c.setTitle("PDF Deneme Belgesi"); c.setAuthor("Mehmet Öztürk")
    for p in range(1, 13):
        c.bookmarkPage(f"p{p}")
        if p in (1, 5, 9):
            c.addOutlineEntry(f"Kısım {p // 4 + 1}", f"p{p}", level=0)
        c.setFont("DejaVu", 16); c.drawString(40, h - 50, f"Sayfa {p}: Şehir Notları")
        c.setFont("DejaVu", 10)
        for i in range(28):
            c.drawString(40, h - 80 - i * 15, para(p * 100 + i, 7)[:62])
        if p == 7:
            c.drawString(40, 40, "Gizli anahtar kelime: Yerebatan Sarnıcı")
        c.setFillColorRGB(0.8, 0.2, 0.1); c.circle(w - 60, h - 60, 18, fill=1); c.setFillColorRGB(0, 0, 0)
        c.showPage()
    c.save()

if __name__ == "__main__":
    e3 = os.path.join(OUT, "test-epub3.epub")
    epub(e3, 3)
    epub(os.path.join(OUT, "test-epub2.epub"), 2)
    epub(os.path.join(OUT, "drm.epub"), 3, encrypted=True)
    mobi(e3, "test-mobi6.mobi", "old")
    mobi(e3, "test-kf8.mobi", "new")
    mobi(e3, "test-both.mobi", "both")
    mobi(e3, "test-nocompress.mobi", "old", ("--dont-compress",))
    pdf(os.path.join(OUT, "test.pdf"))
    open(os.path.join(OUT, "broken.epub"), "wb").write(b"this is not a zip file" * 10)
    open(os.path.join(OUT, "broken.mobi"), "wb").write(b"\x00" * 60 + b"BOOKMOBI" + b"\xff" * 200)
    open(os.path.join(OUT, "broken.pdf"), "wb").write(b"%PDF-1.4\ngarbage")
    d = bytearray(open(os.path.join(OUT, "test-mobi6.mobi"), "rb").read())
    r0 = struct.unpack(">I", d[78:82])[0]; d[r0 + 12:r0 + 14] = b"\x00\x02"
    open(os.path.join(OUT, "drm.mobi"), "wb").write(d)
    print("\n".join(f"{f} {os.path.getsize(os.path.join(OUT, f))}" for f in sorted(os.listdir(OUT))))
