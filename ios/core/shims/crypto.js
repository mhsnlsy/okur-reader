'use strict';
// SHA-1 (all the shared code needs) and random bytes.
function sha1(bytes) {
  const n = bytes.length, words = new Uint32Array((((n + 8) >> 6) + 1) * 16);
  for (let i = 0; i < n; i++) words[i >> 2] |= bytes[i] << (24 - (i & 3) * 8);
  words[n >> 2] |= 0x80 << (24 - (n & 3) * 8);
  words[words.length - 2] = Math.floor(n / 0x20000000); words[words.length - 1] = (n << 3) >>> 0;
  let a0 = 0x67452301, b0 = 0xEFCDAB89, c0 = 0x98BADCFE, d0 = 0x10325476, e0 = 0xC3D2E1F0;
  const w = new Uint32Array(80);
  for (let o = 0; o < words.length; o += 16) {
    let a = a0, b = b0, c = c0, d = d0, e = e0;
    for (let i = 0; i < 80; i++) {
      if (i < 16) w[i] = words[o + i]; else { const x = w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]; w[i] = (x << 1) | (x >>> 31); }
      const f = i < 20 ? (b & c) | (~b & d) : i < 40 ? b ^ c ^ d : i < 60 ? (b & c) | (b & d) | (c & d) : b ^ c ^ d;
      const k = i < 20 ? 0x5A827999 : i < 40 ? 0x6ED9EBA1 : i < 60 ? 0x8F1BBCDC : 0xCA62C1D6;
      const t = (((a << 5) | (a >>> 27)) + f + e + k + w[i]) | 0;
      e = d; d = c; c = (b << 30) | (b >>> 2); b = a; a = t;
    }
    a0 = (a0 + a) | 0; b0 = (b0 + b) | 0; c0 = (c0 + c) | 0; d0 = (d0 + d) | 0; e0 = (e0 + e) | 0;
  }
  const out = Buffer.alloc(20);
  [a0, b0, c0, d0, e0].forEach((v, i) => out.writeUInt32BE(v >>> 0, i * 4));
  return out;
}
function createHash(alg) {
  if (alg !== 'sha1') throw new Error('unsupported hash ' + alg);
  const parts = [];
  return {
    update(d) { parts.push(typeof d === 'string' ? Buffer.from(d, 'utf8') : Buffer.from(d)); return this; },
    digest(e) { const h = sha1(Buffer.concat(parts)); return e ? h.toString(e) : h; },
  };
}
const randomBytes = (n) => { const b = Buffer.alloc(n); globalThis.crypto.getRandomValues(b); return b; };
const randomFillSync = (b) => { globalThis.crypto.getRandomValues(b); return b; };
module.exports = { createHash, randomBytes, randomFillSync };
