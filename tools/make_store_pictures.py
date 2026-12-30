"""Composes the pictures of the store page from the screenshots of the tests (en-store-1.jpg ... tr-store-5.jpg).
Usage: python3 tools/make_store_pictures.py android <folder>   |   ios <folder>   |   graphics"""
import os, sys
from PIL import Image, ImageDraw, ImageFont
ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')); META = os.path.join(ROOT, 'fastlane/metadata')
TEXT = {
 'en': ['All your books,\none quiet shelf', 'Pages that feel\nlike paper', 'Footnotes open\nright where you are', 'Your type, your\nmargins, your night', 'Hold a word,\nsee its meaning'],
 'tr': ['Bütün kitapların\ntek bir rafta', 'Kâğıt gibi\nduran sayfalar', 'Dipnotlar olduğun\nyerde açılır', 'Kendi yazın, kendi\nboşluğun, kendi gecen', 'Sözcüğe basılı tut,\nanlamını gör']}
TAG = {'en': 'EPUB, MOBI, PDF and more', 'tr': 'EPUB, MOBI, PDF ve dahası'}
BACK = [('#E9DFCB', '#221C12'), ('#274060', '#F6EFE0'), ('#C9D6C3', '#1D2B20'), ('#17181C', '#E8C98F'), ('#7A3B2E', '#F8E9DC')]
def font(size, bold=True): return ImageFont.truetype(os.path.join(ROOT, 'desktop/assets/fonts', 'Literata-b.ttf' if bold else 'Literata-r.ttf'), size)
def rounded(im, r):
    m = Image.new('L', (im.width * 2, im.height * 2)); ImageDraw.Draw(m).rounded_rectangle((0, 0, m.width - 1, m.height - 1), r * 2, fill=255)
    return m.resize(im.size, Image.LANCZOS)
def picture(shot, text, colors, W, H, whole=False):
    im = Image.new('RGB', (W, H), colors[0]); d = ImageDraw.Draw(im); size = W // 12; f = font(size)
    while max(d.textlength(l, font=f) for l in text.split('\n')) > W * .86: size -= 2; f = font(size)
    d.multiline_text((W / 2, H * .055), text, font=f, fill=colors[1], anchor='ma', align='center', spacing=size * .28)
    top = int(H * .055 + size * 3.35); s = Image.open(shot).convert('RGB'); w = int(W * .80)
    if whole: w = min(w, int((H * .97 - top) * s.width / s.height))   # the card at the bottom has to be seen
    s = s.resize((w, round(s.height * w / s.width)), Image.LANCZOS)
    edge = W // 90; x = (W - w) // 2; r = W // 15 if H / W > 1.6 else W // 40   # an iPad has flatter corners
    frame = Image.new('RGB', (w + 2 * edge, s.height + 2 * edge), '#0C0C0E'); im.paste(frame, (x - edge, top - edge), rounded(frame, r + edge)); im.paste(s, (x, top), rounded(s, r))
    return im
def pictures(kind, folder):
    W, H = (1080, 1920) if kind == 'android' else (1320, 2868)
    for lang in TEXT:
        out = os.path.join(META, 'android', {'en': 'en-US', 'tr': 'tr-TR'}[lang], 'images/phoneScreenshots') if kind == 'android' else os.path.join(ROOT, 'fastlane/screenshots', {'en': 'en-US', 'tr': 'tr'}[lang])
        os.makedirs(out, exist_ok=True)
        for i, t in enumerate(TEXT[lang]):
            shot = os.path.join(folder, f'{lang}-store-{i + 1}.jpg' if kind == 'android' else f'store-{lang}-{i + 1}.jpg')
            picture(shot, t, BACK[i], W, H, whole=i == 2).save(os.path.join(out, f'{i + 1}.jpg'), quality=90, subsampling=0)
def graphics():
    icon = Image.open(os.path.join(ROOT, 'ios/Papyrio/Assets.xcassets/AppIcon.appiconset/icon.png')).convert('RGB')
    for lang, d in (('en', 'en-US'), ('tr', 'tr-TR')):
        out = os.path.join(META, 'android', d, 'images'); os.makedirs(out, exist_ok=True); icon.resize((512, 512), Image.LANCZOS).save(os.path.join(out, 'icon.png'))
        im = Image.new('RGB', (1024, 500), '#E9DFCB'); g = ImageDraw.Draw(im); i = icon.resize((210, 210), Image.LANCZOS); im.paste(i, (90, 145), rounded(i, 46))
        g.text((350, 228), 'Papyrio', font=font(118), fill='#221C12', anchor='lm'); g.text((356, 322), TAG[lang], font=font(38, False), fill='#5B4C33', anchor='lm'); im.save(os.path.join(out, 'featureGraphic.png'))
if __name__ == '__main__': graphics() if sys.argv[1] == 'graphics' else pictures(*sys.argv[1:3])
