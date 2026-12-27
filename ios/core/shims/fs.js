'use strict';
// The part of Node's fs that the shared code uses. Book files are loaded ahead of time with preload() (an async request to the
// app's own scheme), so the synchronous readers of the engine find them in memory.
const N = require('./native');
const cache = new Map();
const view = (u8) => Buffer.from(u8.buffer, u8.byteOffset, u8.byteLength);
const enc = (o) => (typeof o === 'string' ? o : o && o.encoding);

async function preload(p) {
  if (cache.has(p)) return;
  const r = await window.fetchFile(p);
  cache.set(p, r);
}
function release(p) { cache.delete(p); }

function readFileSync(p, o) {
  const b = cache.has(p) ? view(cache.get(p)) : null;
  if (enc(o)) return b ? b.toString(enc(o)) : N.sync('readText', { path: p });
  return b || Buffer.from(N.sync('read64', { path: p }), 'base64');
}
function writeFileSync(p, data) {
  cache.delete(p);
  if (typeof data === 'string') N.sync('writeText', { path: p, text: data });
  else N.sync('write64', { path: p, data: Buffer.from(data).toString('base64') });
}
const existsSync = (p) => cache.has(p) || N.sync('exists', { path: p });
function statSync(p) {
  const s = N.sync('stat', { path: p });
  return { size: s.size, mtimeMs: s.mtime, isDirectory: () => s.dir, isFile: () => !s.dir };
}
function renameSync(a, b) { N.sync('rename', { from: a, to: b }); if (cache.has(a)) { cache.set(b, cache.get(a)); cache.delete(a); } else cache.delete(b); }
function copyFileSync(a, b) { N.sync('copy', { from: a, to: b }); if (cache.has(a)) cache.set(b, cache.get(a)); else cache.delete(b); }
function unlinkSync(p) { cache.delete(p); N.sync('unlink', { path: p }); }
const mkdirSync = (p) => { N.sync('mkdir', { path: p }); };
const readdirSync = (p) => N.sync('readdir', { path: p });
const rmSync = (p) => { cache.delete(p); try { N.sync('unlink', { path: p }); } catch (e) { /* force */ } };

// open/read/close: only used to look at the first bytes of a file
const open = new Map(); let fdSeq = 3;
function openSync(p) { open.set(++fdSeq, { p, pos: 0 }); return fdSeq; }
function readSync(fd, buf, off, len, pos) {
  const f = open.get(fd), at = pos === null || pos === undefined ? f.pos : pos;
  const b = cache.has(f.p) ? view(cache.get(f.p)).subarray(at, at + len) : Buffer.from(N.sync('read64', { path: f.p, offset: at, length: len }), 'base64');
  buf.set(b, off); f.pos = at + b.length;
  return b.length;
}
const closeSync = (fd) => { open.delete(fd); };
const constants = { O_RDONLY: 0 };
module.exports = { preload, release, readFileSync, writeFileSync, existsSync, statSync, lstatSync: statSync, renameSync, copyFileSync, unlinkSync, mkdirSync, readdirSync, rmSync, openSync, readSync, closeSync, constants };
