'use strict';
// "PDF olarak kaydet": the original PDF with the reader's highlights and text boxes written into the pages.
// Rectangles are stored as fractions of the displayed page (top-left origin); see "PDF highlights" in the renderer.
const fs = require('fs');
const path = require('path');
const { PDFDocument, rgb, degrees, BlendMode } = require('pdf-lib');
const fontkit = require('@pdf-lib/fontkit');

const TEXTBOX = /;t,([\d.]+)$/;
const parseRects = (str) => String(str || '').split(';').map((r) => r.split(',').map(Number)).filter((r) => r.length === 4 && r.every(Number.isFinite));
const isTextBox = (h) => TEXTBOX.test(String(h.location));
const pageOf = (h) => parseInt(String(h.location).split(':')[0], 10);
const rectsOf = (h) => { const at = String(h.location).indexOf('@'); return at < 0 ? [] : parseRects(h.location.slice(at + 1)); };
const color = (c) => { const m = /^#?([0-9a-f]{6})/i.exec(c || ''); const n = m ? parseInt(m[1], 16) : 0xffd54f; return rgb((n >> 16) / 255, ((n >> 8) & 255) / 255, (n & 255) / 255); };
/** fraction point -> rotated by r degrees clockwise */
const rot = (x, y, r) => (r === 90 ? [1 - y, x] : r === 180 ? [1 - x, 1 - y] : r === 270 ? [y, 1 - x] : [x, y]);

async function exportPdf(file, highlights, userRotation, fontFile) {
  const doc = await PDFDocument.load(fs.readFileSync(file), { ignoreEncryption: true });
  doc.registerFontkit(fontkit);
  const font = await doc.embedFont(fs.readFileSync(fontFile), { subset: true });
  const pages = doc.getPages();
  let marks = 0, boxes = 0;
  for (const h of highlights) {
    const page = pages[pageOf(h)];
    if (!page) continue;
    const rects = rectsOf(h);
    if (!rects.length) continue;
    const box = page.getCropBox();
    const theta = ((page.getRotation().angle % 360) + 360) % 360;
    // displayed fraction -> PDF user space
    const toPdf = (fx, fy) => { const [ux, uy] = rot(fx, fy, (360 - theta) % 360); return [box.x + ux * box.width, box.y + (1 - uy) * box.height]; };
    const dispW = theta % 180 ? box.height : box.width, dispH = theta % 180 ? box.width : box.height;
    if (!isTextBox(h)) {
      for (const [x0, y0, x1, y1] of rects) {
        const p = [toPdf(x0, y0), toPdf(x1, y0), toPdf(x1, y1), toPdf(x0, y1)];
        const xs = p.map((q) => q[0]), ys = p.map((q) => q[1]);
        page.drawRectangle({ x: Math.min(...xs), y: Math.min(...ys), width: Math.max(...xs) - Math.min(...xs), height: Math.max(...ys) - Math.min(...ys), color: color(h.color), blendMode: BlendMode.Multiply, opacity: 1 });
      }
      marks++;
      continue;
    }
    const [x0, y0, x1, y1] = rects[0];
    const size = parseFloat(TEXTBOX.exec(h.location)[1]) * dispH;   // font size as a fraction of the page height
    const w = (x1 - x0) * dispW, hgt = (y1 - y0) * dispH;
    const p = [toPdf(x0, y0), toPdf(x1, y0), toPdf(x1, y1), toPdf(x0, y1)];
    const xs = p.map((q) => q[0]), ys = p.map((q) => q[1]);
    if (theta === 0) page.drawRectangle({ x: Math.min(...xs), y: Math.min(...ys), width: w, height: hgt, color: color(h.color), opacity: 0.85 });
    else page.drawRectangle({ x: p[0][0], y: p[0][1], width: w, height: -hgt, rotate: degrees(theta), color: color(h.color), opacity: 0.85 });
    const pad = size * 0.35, rad = (theta * Math.PI) / 180;
    // first baseline: inside the top-left corner of the displayed box
    const dx = pad, dy = -(pad + size * 0.9);
    const ox = p[0][0] + dx * Math.cos(rad) - dy * Math.sin(rad), oy = p[0][1] + dx * Math.sin(rad) + dy * Math.cos(rad);
    page.drawText(String(h.note || h.selectedText || ''), { x: ox, y: oy, size, font, color: rgb(0.1, 0.1, 0.1), maxWidth: Math.max(10, w - pad * 2), lineHeight: size * 1.25, rotate: degrees(theta) });
    boxes++;
  }
  const r = (((userRotation || 0) % 360) + 360) % 360;
  if (r) for (const page of pages) page.setRotation(degrees((page.getRotation().angle + r) % 360));
  return { bytes: await doc.save(), marks, boxes };
}
module.exports = { exportPdf, isTextBox, fontFile: path.join(__dirname, '..', '..', 'assets', 'fonts', 'Atkinson-r.ttf') };
