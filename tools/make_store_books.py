"""Writes the invented books that the store screenshots show (app/src/androidTest/assets/store/{en,tr,es}); titles, authors and texts were written for this purpose."""
import io, os, zipfile
import cairocffi as cairo
ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
W, H = 600, 900

def rgb(h): return tuple(int(h[i:i + 2], 16) / 255 for i in (1, 3, 5))
def lighthouse(c, p):
    c.set_source_rgb(*rgb(p[1])); c.rectangle(0, 560, W, H); c.fill()
    c.set_source_rgba(*rgb(p[2]), .35)
    for y in (300,): c.move_to(300, y); c.line_to(W, y - 120); c.line_to(W, y + 90); c.close_path(); c.fill()
    c.set_source_rgb(*rgb(p[3])); c.move_to(262, 330); c.line_to(338, 330); c.line_to(360, 640); c.line_to(240, 640); c.close_path(); c.fill()
    c.set_source_rgb(*rgb(p[2])); c.rectangle(268, 268, 64, 62); c.fill()
    c.set_source_rgb(*rgb(p[1])); c.move_to(258, 268); c.line_to(300, 222); c.line_to(342, 268); c.close_path(); c.fill()
def hills(c, p):
    for i, (y, k) in enumerate(((430, 1), (520, 2), (620, 3))):
        c.set_source_rgb(*rgb(p[k])); c.move_to(0, y + 60); c.curve_to(150, y - 90, 260, y + 90, 380, y - 10); c.curve_to(470, y - 80, 540, y + 40, W, y - 20); c.line_to(W, H); c.line_to(0, H); c.close_path(); c.fill()
    c.set_source_rgb(*rgb(p[2])); c.arc(430, 300, 58, 0, 7); c.fill()
def garden(c, p):
    c.set_source_rgb(*rgb(p[1])); c.rectangle(90, 380, 420, 330); c.fill()
    c.set_source_rgb(*rgb(p[0])); c.arc(300, 560, 90, 3.1416, 0); c.line_to(390, 710); c.line_to(210, 710); c.close_path(); c.fill()
    for i in range(7):
        c.set_source_rgb(*rgb(p[2 + i % 2])); c.arc(110 + i * 63, 372 - (i % 3) * 22, 44, 0, 7); c.fill()
def waves(c, p):
    c.set_line_width(16)
    for i in range(9):
        c.set_source_rgb(*rgb(p[1 + i % 3])); y = 330 + i * 46; c.move_to(-20, y)
        for x in range(0, 5): c.rel_curve_to(40, -46, 90, 46, 140, 0)
        c.stroke()
def cover(title, author, art, p):
    s = cairo.ImageSurface(cairo.FORMAT_RGB24, W, H); c = cairo.Context(s)
    c.set_source_rgb(*rgb(p[0])); c.paint(); art(c, p)
    ink = rgb(p[4]); c.set_source_rgb(*ink); c.select_font_face('DejaVu Serif', cairo.FONT_SLANT_NORMAL, cairo.FONT_WEIGHT_BOLD)
    for i, line in enumerate(title.split('\n')):
        size = 62
        while True:
            c.set_font_size(size); w = c.text_extents(line)[2]
            if w < 500: break
            size -= 2
        c.move_to((W - w) / 2, 96 + i * 72); c.show_text(line)
    c.set_font_size(30); w = c.text_extents(author)[2]; c.rectangle((W - w) / 2 - 22, 800, w + 44, 54); c.set_source_rgb(*rgb(p[0])); c.fill()
    c.set_source_rgb(*ink); c.move_to((W - w) / 2, 838); c.show_text(author)
    b = io.BytesIO(); s.write_to_png(b); return b.getvalue()

MAIN = {
 'en': ('The Lamp at Harrow Point', 'Nora Whitlock', [
  ('The Last Boat', '''The boat that brought me to Harrow Point did not wait to see me climb the steps. It turned in its own length, coughed once, and went back towards the mainland with the mail sack I had just been told to look after.
I was twenty-six and had been hired to keep a light. Nobody at the harbour office could say why the last keeper had left<sup><a id="r1" href="notes.xhtml#n1" epub:type="noteref">1</a></sup>, only that he had folded his blankets, wound the clock, and written the word “calm” in the weather book for a day on which three roofs had blown off in town.
The tower smelled of oil and apples. On the kitchen table stood a lantern, a tin of matches and a notebook with a green cover. The first page was blank. The second said: “Begin with what you can hear.”
So I sat down and listened. There was the sea, of course, but the sea was not one sound. There was the long pull over the stones, the slap against the landing, and under both of them a low hum that seemed to come up through the floor.
By the time the kettle boiled I had counted eleven different sounds and written down every one. When I climbed the stairs to light the lamp, I had the odd feeling that the tower had been introduced to me, and not the other way round.'''),
  ('Eleven Sounds', '''In the morning the hum was gone. I went through my list with a pencil and crossed out nothing, because a thing that has been heard once has a right to stay on paper.
The gulls had opinions about breakfast. I gave them the crusts and they gave me a feather, which I put between the pages to mark the place.
A keeper's day is short work and long attention. You trim, you polish, you carry. Then you look at the horizon until it becomes a sentence you can read.'''),
  ('The Green Notebook', '''The notebook had been kept by four different hands. The oldest wrote in brown ink and never used a capital letter. The youngest drew small fish in the margins whenever the weather was good.
None of them had signed a name. I thought about that for a week, and then I began a new page of my own.'''),
  ('A Visitor in Fog', '''Fog makes an island of everything, even of an island. On the ninth day of it somebody knocked at the door.''')],
  'The harbour register gives the reason as “requested quiet”. The office took this for a joke.', 'Notes'),
 'tr': ('Karataş Feneri', 'Nermin Alaca', [
  ('Son Vapur', '''Beni Karataş Burnu’na getiren tekne, basamakları çıkmamı beklemedi. Olduğu yerde döndü, bir kez öksürdü ve az önce bana emanet edilen posta çuvalıyla birlikte karşı kıyıya doğru uzaklaştı.
Yirmi altı yaşındaydım ve bir ışığı beklemek için işe alınmıştım. Liman dairesinde kimse önceki bekçinin neden ayrıldığını<sup><a id="r1" href="notes.xhtml#n1" epub:type="noteref">1</a></sup> söyleyemedi; yalnızca battaniyelerini katladığını, saati kurduğunu ve kasabada üç çatının uçtuğu gün için hava defterine “sakin” yazdığını biliyorlardı.
Kule gaz yağı ve elma kokuyordu. Mutfak masasının üstünde bir fener, bir kutu kibrit ve yeşil kapaklı bir defter duruyordu. İlk sayfa boştu. İkincisinde şu yazıyordu: “Duyduğun şeyle başla.”
Ben de oturup dinledim. Deniz vardı elbette, ama deniz tek bir ses değildi. Taşların üzerinden uzun uzun çekilişi, iskeleye çarpışı ve ikisinin altında, sanki döşemeden yükselen kısık bir uğultu vardı.
Çaydanlık kaynayana kadar on bir ayrı ses saymış, hepsini yazmıştım. Lambayı yakmak için merdivenleri çıkarken tuhaf bir duyguya kapıldım: Sanki ben kuleyle değil, kule benimle tanışmıştı.'''),
  ('On Bir Ses', '''Sabah uğultu kesilmişti. Listemi elimde kalemle gözden geçirdim ve hiçbir şeyin üstünü çizmedim; çünkü bir kez duyulmuş olan şeyin kâğıtta kalmaya hakkı vardır.
Martıların kahvaltı hakkında fikirleri vardı. Onlara ekmek kabuklarını verdim, onlar da bana bir tüy verdiler; yerimi belli etsin diye sayfaların arasına koydum.
Bekçinin günü az iş, çok dikkattir. Fitili düzeltir, camı parlatır, su taşırsın. Sonra ufka, okunabilir bir cümleye dönüşene kadar bakarsın.'''),
  ('Yeşil Defter', '''Defteri dört ayrı el tutmuştu. En eskisi kahverengi mürekkeple yazıyor, hiç büyük harf kullanmıyordu. En genci hava güzel olduğunda kenarlara küçük balıklar çiziyordu.
Hiçbiri adını yazmamıştı. Bir hafta bunu düşündüm, sonra kendi sayfamı açtım.'''),
  ('Siste Bir Konuk', '''Sis her şeyi ada yapar, bir adayı bile. Dokuzuncu gününde biri kapıyı çaldı.''')],
  'Liman kayıtlarında gerekçe olarak “sessizlik talebi” yazılıdır. Daire bunu şaka sanmıştır.', 'Notlar'),
 'es': ('El faro de Peñalba', 'Nuria Robledo', [
  ('El último barco', '''El barco que me llevó a Peñalba no esperó a verme subir los escalones. Giró sobre sí mismo, tosió una vez y volvió hacia tierra firme con la saca de correos que me acababan de confiar.
Yo tenía veintiséis años y me habían contratado para cuidar una luz. En la oficina del puerto nadie supo decirme por qué se había ido el último farero<sup><a id="r1" href="notes.xhtml#n1" epub:type="noteref">1</a></sup>; solo que había doblado las mantas, dado cuerda al reloj y escrito la palabra «calma» en el libro del tiempo un día en que el viento se llevó tres tejados del pueblo.
La torre olía a aceite y a manzanas. En la mesa de la cocina había un farol, una caja de cerillas y un cuaderno de tapas verdes. La primera página estaba en blanco. La segunda decía: «Empieza por lo que oyes».
Así que me senté a escuchar. Estaba el mar, claro, pero el mar no era un solo sonido. Estaba el largo arrastre sobre las piedras, el golpe contra el embarcadero y, debajo de los dos, un zumbido grave que parecía subir por el suelo.
Cuando hirvió el agua ya había contado once sonidos distintos y los había apuntado todos. Al subir la escalera para encender la lámpara tuve una sensación extraña: era la torre la que me había conocido a mí, y no al revés.'''),
  ('Once sonidos', '''Por la mañana el zumbido había desaparecido. Repasé la lista con un lápiz y no taché nada, porque lo que se ha oído una vez tiene derecho a quedarse en el papel.
Las gaviotas tenían opiniones sobre el desayuno. Les di las cortezas y ellas me dieron una pluma, que puse entre las páginas para señalar el lugar.
El día de un farero es poco trabajo y mucha atención. Recortas la mecha, limpias el cristal, acarreas agua. Después miras el horizonte hasta que se convierte en una frase que puedes leer.'''),
  ('El cuaderno verde', '''Cuatro manos distintas habían llevado el cuaderno. La más antigua escribía con tinta marrón y nunca usaba mayúsculas. La más joven dibujaba pececillos en los márgenes cuando hacía buen tiempo.
Ninguna había firmado con su nombre. Lo pensé durante una semana y después empecé mi propia página.'''),
  ('Una visita en la niebla', '''La niebla hace una isla de todo, incluso de una isla. Al noveno día alguien llamó a la puerta.''')],
  'El registro del puerto da como motivo «petición de silencio». La oficina lo tomó por una broma.', 'Notas')}
P = [('#F3E9D8', '#274060', '#E8A33D', '#C4472F', '#1B2B40'), ('#F6D9C4', '#D98C6A', '#A8503F', '#5B2A3C', '#4A2030'), ('#EAF0E2', '#B9704F', '#4E7B5A', '#86A66F', '#24402F'), ('#10324A', '#2F7C8F', '#7FC4B8', '#E9D8A6', '#F4EBD0')]
OTHER = {
 'en': [('Tea on the Night Train', 'Idris Vale', hills, P[1], 'The samovar at the end of the carriage was older than the railway, or so the attendant liked to say. We drank from glasses in metal holders and watched the dark fields go by.'),
        ('Small Gardens, Tall Walls', 'Marta Ellery', garden, P[2], 'A garden behind a wall is a secret that everybody can smell. Start with one pot, one plant and a chair.'),
        ('Maps of a Quiet Sea', 'Tomas Reyl', waves, P[3], 'The first map had no names on it at all. The sailors said that this was because the sea had not been asked.')],
 'tr': [('Gece Treninde Çay', 'İdris Valcı', hills, P[1], 'Vagonun sonundaki semaver demiryolundan yaşlıydı, ya da görevli böyle anlatmayı severdi. Çayı metal zarflı bardaklardan içtik, karanlık tarlaların geçişini seyrettik.'),
        ('Küçük Bahçe, Yüksek Duvar', 'Meral Eğin', garden, P[2], 'Duvarın arkasındaki bahçe, herkesin kokusunu aldığı bir sırdır. Bir saksı, bir bitki ve bir sandalyeyle başla.'),
        ('Sessiz Denizin Haritaları', 'Tuna Reyhan', waves, P[3], 'İlk haritada hiç ad yoktu. Denizciler bunun, denize sorulmadığı için olduğunu söylerdi.')],
 'es': [('Té en el tren nocturno', 'Idris Valle', hills, P[1], 'El samovar del fondo del vagón era más viejo que el ferrocarril, o eso le gustaba decir al encargado. Bebíamos en vasos con soporte de metal y mirábamos pasar los campos oscuros.'),
        ('Jardín pequeño, muro alto', 'Marta Olmedo', garden, P[2], 'Un jardín detrás de un muro es un secreto que todos pueden oler. Empieza con una maceta, una planta y una silla.'),
        ('Mapas de un mar en calma', 'Tomás Reyes', waves, P[3], 'El primer mapa no tenía ningún nombre. Los marineros decían que era porque nadie había preguntado al mar.')]}
CSS = 'h1{margin:1.6em 0 1.2em;text-align:center} p{margin:0;text-indent:1.4em} h1+p{text-indent:0} img{max-width:100%} .c{text-align:center;margin:0}'

def write(path, lang, title, author, chapters, png, note=None):
    page = lambda t, b: f'<?xml version="1.0" encoding="UTF-8"?>\n<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="{lang}"><head><title>{t}</title><link rel="stylesheet" href="s.css"/></head><body>{b}</body></html>'
    files, toc = {'cover.xhtml': page(title, '<p class="c"><img src="cover.png" alt=""/></p>')}, []
    for i, (t, body) in enumerate(chapters):
        files[f'c{i}.xhtml'] = page(t, f'<h1>{t}</h1>' + ''.join(f'<p>{p}</p>' for p in body.split('\n'))); toc.append((f'c{i}.xhtml', t))
    if note: files['notes.xhtml'] = page(note[1], f'<h1>{note[1]}</h1><p id="n1"><a href="c0.xhtml#r1">1</a>. {note[0]}</p>'); toc.append(('notes.xhtml', note[1]))
    nav = page(title, '<nav epub:type="toc"><ol>' + ''.join(f'<li><a href="{f}">{t}</a></li>' for f, t in toc) + '</ol></nav>')
    man = ''.join(f'<item id="i{n}" href="{f}" media-type="application/xhtml+xml"/>' for n, f in enumerate(files))
    spine = ''.join(f'<itemref idref="i{n}"/>' for n, _ in enumerate(files))
    opf = f'''<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="i">store-{lang}-{title}</dc:identifier><dc:title>{title}</dc:title><dc:creator>{author}</dc:creator><dc:language>{lang}</dc:language><meta name="cover" content="cv"/></metadata>
<manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="cv" href="cover.png" media-type="image/png" properties="cover-image"/><item id="s" href="s.css" media-type="text/css"/>{man}</manifest><spine>{spine}</spine></package>'''
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with zipfile.ZipFile(path, 'w') as z:
        def put(n, d, c=zipfile.ZIP_DEFLATED): i = zipfile.ZipInfo(n, (2026, 1, 1, 0, 0, 0)); i.compress_type = c; z.writestr(i, d)
        put('mimetype', 'application/epub+zip', zipfile.ZIP_STORED)
        put('META-INF/container.xml', '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="O/p.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
        put('O/p.opf', opf); put('O/nav.xhtml', nav); put('O/s.css', CSS); put('O/cover.png', png)
        for n, d in files.items(): put('O/' + n, d)

if __name__ == '__main__':
    split = {'The Lamp at Harrow Point': 'The Lamp at\nHarrow Point', 'Karataş Feneri': 'Karataş\nFeneri', 'Tea on the Night Train': 'Tea on the\nNight Train', 'Small Gardens, Tall Walls': 'Small Gardens,\nTall Walls', 'Maps of a Quiet Sea': 'Maps of a\nQuiet Sea', 'Gece Treninde Çay': 'Gece Treninde\nÇay', 'Küçük Bahçe, Yüksek Duvar': 'Küçük Bahçe,\nYüksek Duvar', 'Sessiz Denizin Haritaları': 'Sessiz Denizin\nHaritaları', 'El faro de Peñalba': 'El faro de\nPeñalba', 'Té en el tren nocturno': 'Té en el tren\nnocturno', 'Jardín pequeño, muro alto': 'Jardín pequeño,\nmuro alto', 'Mapas de un mar en calma': 'Mapas de un\nmar en calma'}
    for lang in ('en', 'tr', 'es'):
        d = os.path.join(ROOT, 'app/src/androidTest/assets/store', lang); t, a, ch, note, notes = MAIN[lang]
        write(f'{d}/1.epub', lang, t, a, ch, cover(split[t], a, lighthouse, P[0]), (note, notes))
        for i, (t, a, art, p, text) in enumerate(OTHER[lang]): write(f'{d}/{i + 2}.epub', lang, t, a, [('1', text + '\n' + text)], cover(split[t], a, art, p))
