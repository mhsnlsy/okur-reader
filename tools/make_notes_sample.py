"""Writes the test book for notes (app/src/androidTest/assets/notes.epub): the ways in which real books mark their notes, and links that are not notes."""
import json, os, zipfile
ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
page = lambda t, b, css='': f'<?xml version="1.0" encoding="UTF-8"?>\n<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="tr"><head><title>{t}</title><link rel="stylesheet" href="s.css"/></head><body>{b}</body></html>'
pad = 'Vapur iskeleye yanaşırken martılar havalandı ve kıyıdaki kahvede oturanlar başlarını kaldırdı. ' * 6
# (id, markup, expected note or None = the book has to move)
CASES = [
    ('a1', '<a id="a1" epub:type="noteref" href="notlar.xhtml#en1">1</a>', 'Evliya Çelebi, Seyahatnâme, c. 1.'),
    ('a2', '<sup><a id="a2" href="notlar.xhtml#n2">2</a></sup>', 'Bu notun iki paragrafı var.\nİkinci paragrafı da görünmeli.'),
    ('a3', '<a id="a3" href="notlar.xhtml#n3"><sup>3</sup></a>', 'Reşad Ekrem Koçu, İstanbul Ansiklopedisi.'),
    ('a4', '<a id="a4" class="kucuk" href="notlar.xhtml#n4">4</a>', 'Sınıfla yükseltilmiş numara.'),
    ('a5', '<a id="a5" href="notlar.xhtml#n5">[5]</a>', 'Köşeli ayraçlı not.'),
    ('a6', '<a id="a6" href="notlar.xhtml#n6">*</a>', 'Yıldızlı not.'),
    ('a7', '<sup><a id="a7" href="notlar.xhtml#n7">7</a></sup>', 'Liste içindeki not.'),
    ('a8', '<sup><a id="a8" href="notlar.xhtml#n8">8</a></sup>', 'Paragraflar arasındaki çapa.'),
    ('a9', '<sup><a id="a9" href="notlar.xhtml#n9">9</a></sup>', 'Numarası ayrı satırda duran not.'),
    ('a10', '<sup><a id="a10" href="notlar.xhtml#n10">10</a></sup>', 'Tablodaki not.'),
    ('a11', '<a id="a11" href="#s1">11</a>', 'Bölüm sonundaki not.'),
    ('a12', '<a id="a12" href="ek.xhtml#e12">¹²</a>', 'Okuma sırasında olmayan dosyadaki not.'),
    ('b1', '<a id="b1" href="notlar.xhtml">Notlar</a>', None),
    ('b2', '<a id="b2" href="iki.xhtml#b">İkinci bölüme bakınız</a>', None),
    ('b3', '<a id="b3" href="iki.xhtml#s45">45</a>', None),
]
body = '<h1>Dipnot denemesi</h1><p>' + ' '.join(f'Cümle {i}{m if e else " " + m}.' for i, (_, m, e) in enumerate(CASES)) + '</p>' + f'<p>{pad}</p>' * 3
body += '<div class="footnotes"><p id="s1"><a id="g1" href="#a11">11.</a> Bölüm sonundaki not.</p></div>'
back = lambda n: f'<a id="g{n}" href="bir.xhtml#a{n}">{n}</a>'
notes = f'''<h1>Notlar</h1><aside epub:type="endnote" id="en1"><p>{back(1)[:3]}id="h1" href="bir.xhtml#a1">1.</a> Evliya Çelebi, Seyahatnâme, c. 1. <a href="bir.xhtml#a1">↩</a></p></aside>
<p id="n2">{back(2)}. Bu notun iki paragrafı var.</p><p>İkinci paragrafı da görünmeli.</p>
<p><a id="n3" href="bir.xhtml#a3">3</a> Reşad Ekrem Koçu, İstanbul Ansiklopedisi.</p>
<p><a id="n4"></a>4. Sınıfla yükseltilmiş numara.</p>
<p id="n5">[5] Köşeli ayraçlı not.</p><p id="n6">* Yıldızlı not.</p>
<ol start="7"><li id="n7">Liste içindeki not. <a id="g7" href="bir.xhtml#a7">↑</a></li></ol>
<div><a id="n8"></a><p>8. Paragraflar arasındaki çapa.</p><p>9. Başka bir satır.</p></div>
<p id="n9">9</p><p>Numarası ayrı satırda duran not.</p>
<table><tr><td><a id="n10"></a>10</td><td>Tablodaki not.</td></tr></table>'''
two = '<h1 id="b">İkinci Bölüm</h1>' + f'<p>{pad}</p><p><a id="s45"></a>{pad}</p>' + ''.join(f'<p>{pad}</p>' for _ in range(6))
FILES = {'bir.xhtml': page('Bir', body), 'iki.xhtml': page('İki', two), 'notlar.xhtml': page('Notlar', notes), 'ek.xhtml': page('Ek', '<p id="e12">12. Okuma sırasında olmayan dosyadaki not.</p>')}
# from the notes back into the text: always a real link
CASES_BACK = [('notlar.xhtml', 'h1'), ('notlar.xhtml', 'g2'), ('notlar.xhtml', 'n3'), ('notlar.xhtml', 'g7'), ('bir.xhtml', 'g1')]
opf = '''<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="i">notlar-deneme</dc:identifier><dc:title>Dipnot Denemesi</dc:title><dc:creator>Papyrio</dc:creator><dc:language>tr</dc:language></metadata>
<manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="c1" href="bir.xhtml" media-type="application/xhtml+xml"/><item id="c2" href="iki.xhtml" media-type="application/xhtml+xml"/><item id="c3" href="notlar.xhtml" media-type="application/xhtml+xml"/><item id="c4" href="ek.xhtml" media-type="application/xhtml+xml"/><item id="s" href="s.css" media-type="text/css"/></manifest><spine><itemref idref="c1"/><itemref idref="c2"/><itemref idref="c3"/></spine></package>'''
nav = page('İçindekiler', '<nav epub:type="toc"><ol><li><a href="bir.xhtml">Dipnot denemesi</a></li><li><a href="iki.xhtml">İkinci Bölüm</a></li><li><a href="notlar.xhtml">Notlar</a></li></ol></nav>')
if __name__ == '__main__':
    with zipfile.ZipFile(os.path.join(ROOT, 'app/src/androidTest/assets/notes.epub'), 'w') as z:
        def put(n, d, c=zipfile.ZIP_DEFLATED): i = zipfile.ZipInfo(n, (2026, 1, 1, 0, 0, 0)); i.compress_type = c; z.writestr(i, d)
        put('mimetype', 'application/epub+zip', zipfile.ZIP_STORED)
        put('META-INF/container.xml', '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="O/p.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
        put('O/p.opf', opf); put('O/nav.xhtml', nav); put('O/s.css', '.kucuk{font-size:.7em;vertical-align:super}')
        for n, d in FILES.items(): put('O/' + n, d)
