"""Composes the Mac App Store pictures (2560x1600) from the window shots of mas-smoke.js (en-1-library.jpg ... tr-5-contents.jpg).
Usage: python3 tools/make_mac_pictures.py <folder>"""
import os, sys
from PIL import Image, ImageDraw
from make_store_pictures import font, rounded, BACK, ROOT
W, H = 2560, 1600
TEXT = {
 'en': ['All your books, one quiet shelf', 'Pages that feel like paper', 'Footnotes open right where you are', 'Your type, your margins, your night', 'Find your way in a long book'],
 'tr': ['Bütün kitapların tek bir rafta', 'Kâğıt gibi duran sayfalar', 'Dipnotlar olduğun yerde açılır', 'Kendi yazın, kendi boşluğun, kendi gecen', 'Uzun kitapta yolunu bul'],
 'es': ['Todos tus libros en un estante tranquilo', 'Páginas que parecen papel', 'Las notas se abren donde estás', 'Tu letra, tus márgenes, tu noche', 'Oriéntate en un libro largo']}
SHOTS = ['1-library', '2-page', '3-note', '4-night', '5-contents']
def picture(shot, text, colors):
    im = Image.new('RGB', (W, H), colors[0]); d = ImageDraw.Draw(im)
    d.text((W / 2, 150), text, font=font(112), fill=colors[1], anchor='mm')
    s = Image.open(shot).convert('RGB'); h = 1210; w = round(s.width * h / s.height)
    if w > 2240: w = 2240; h = round(s.height * w / s.width)
    s = s.resize((w, h), Image.LANCZOS); x, y = (W - w) // 2, 290 + (1230 - h) // 2
    f = Image.new('RGB', (w + 6, h + 6), '#0C0C0E'); im.paste(f, (x - 3, y - 3), rounded(f, 27)); im.paste(s, (x, y), rounded(s, 24))
    return im
if __name__ == '__main__':
    for lang, d in (('en', 'en-US'), ('tr', 'tr'), ('es', 'es-ES')):
        out = os.path.join(ROOT, 'fastlane/screenshots-mac', d); os.makedirs(out, exist_ok=True)
        for i, n in enumerate(SHOTS): picture(os.path.join(sys.argv[1], f'{lang}-{n}.jpg'), TEXT[lang][i], BACK[i]).save(os.path.join(out, f'{i + 1}.jpg'), quality=90, subsampling=0)
