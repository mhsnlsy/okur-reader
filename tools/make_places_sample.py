"""Builds app/src/androidTest/assets/places.epub from the invented story samples/places/tr.txt."""
import html, os, re, zipfile
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
text = open(os.path.join(root, 'samples/places/tr.txt'), encoding='utf-8').read()
parts = [p for p in re.split(r'(?=(?:Birinci|İkinci|Üçüncü) Bölüm\n)', text) if p.strip()]
with zipfile.ZipFile(os.path.join(root, 'app/src/androidTest/assets/places.epub'), 'w') as z:
    def put(name, data, how=zipfile.ZIP_DEFLATED):
        i = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0)); i.compress_type = how; z.writestr(i, data)
    put('mimetype', 'application/epub+zip', zipfile.ZIP_STORED)
    put('META-INF/container.xml', '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="c.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
    items = refs = nav = ''
    for n, p in enumerate(parts, 1):
        head, *body = [x.strip() for x in p.split('\n\n') if x.strip()]
        put(f'{n}.xhtml', f'<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>{head}</title></head><body><h1>{head}</h1>' + ''.join(f'<p>{html.escape(x, quote=False)}</p>' for x in body) + '</body></html>')
        items += f'<item id="c{n}" href="{n}.xhtml" media-type="application/xhtml+xml"/>'; refs += f'<itemref idref="c{n}"/>'; nav += f'<li><a href="{n}.xhtml">{head}</a></li>'
    put('nav.xhtml', f'<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>İçindekiler</title></head><body><nav epub:type="toc"><ol>{nav}</ol></nav></body></html>')
    put('c.opf', f'<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="i">papyrio-places-sample</dc:identifier><dc:title>Haritalı Hikâye</dc:title><dc:creator>Papyrio</dc:creator><dc:language>tr</dc:language></metadata><manifest><item id="nav" href="nav.xhtml" properties="nav" media-type="application/xhtml+xml"/>{items}</manifest><spine>{refs}</spine></package>')
