'use strict';
// Google sign-in (device flow) and a Drive folder "Papyrio Sync" store with the same layout as the shared folder:
//   devices/<id>.json  →  Drive file "devices__<id>.json"
//   books/<name>       →  Drive file "books__<name>"
const { T } = require('../engine/lang');
const fs = require('fs');
const os = require('os');
const path = require('path');
const CFG = require('./google-config');

const bases = () => ({
  oauth: process.env.OKUR_GOOGLE_OAUTH || 'https://oauth2.googleapis.com',
  api: process.env.OKUR_GOOGLE_API || 'https://www.googleapis.com',
  info: process.env.OKUR_GOOGLE_INFO || 'https://openidconnect.googleapis.com',
});
const form = (o) => new URLSearchParams(o).toString();

class Google {
  constructor(lib) { this.lib = lib; }
  get tokens() { const s = this.lib.state.sync; return (s.google = s.google || { refresh: '', access: '', exp: 0, email: '' }); }
  get signedIn() { return !!this.tokens.refresh; }
  get email() { return this.tokens.email || ''; }
  get ready() { return !/BURAYA/.test(CFG.clientId); }

  /** Step 1: ask Google for a code the person types at google.com/device. */
  async begin() {
    if (!this.ready) throw new Error(T('Google anahtarı bu sürümde tanımlı değil', 'This version has no Google key', 'Esta versión no tiene clave de Google'));
    const r = await fetch(`${bases().oauth}/device/code`, { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' }, body: form({ client_id: CFG.clientId, scope: CFG.scope }) });
    const j = await r.json();
    if (!r.ok) throw new Error(j.error_description || j.error || T('Google kod vermedi', 'Google didn\'t issue a code', 'Google no dio ningún código'));
    return { deviceCode: j.device_code, userCode: j.user_code, url: j.verification_url || j.verification_uri, interval: (j.interval || 5) * 1000, expiresAt: Date.now() + (j.expires_in || 1800) * 1000 };
  }
  /** Step 2: poll until the person has approved. Returns the e-mail address, or null while waiting. */
  async poll(dev) {
    if (Date.now() > dev.expiresAt) throw new Error(T('Kodun süresi doldu, yeniden dene', 'The code expired, try again', 'El código ha caducado, inténtalo de nuevo'));
    let r;
    try { r = await fetch(`${bases().oauth}/token`, { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' }, body: form({ client_id: CFG.clientId, client_secret: CFG.clientSecret, device_code: dev.deviceCode, grant_type: 'urn:ietf:params:oauth:grant-type:device_code' }) }); }
    catch (e) { const n = new Error(T('Ağ hatası: ', 'Network error: ', 'Error de red: ') + e.message); n.network = true; throw n; }   // a dropped connection only means: ask again
    const j = await r.json().catch(() => ({}));
    if (j.error === 'authorization_pending') return null;
    if (j.error === 'slow_down') { dev.interval += 5000; return null; }
    if (j.error === 'expired_token') throw new Error(T('Kodun süresi doldu, yeniden dene', 'The code expired, try again', 'El código ha caducado, inténtalo de nuevo'));
    if (j.error === 'invalid_grant') throw new Error(T('Google bu kodu artık kabul etmiyor; yeniden dene', 'Google no longer accepts this code; try again', 'Google ya no acepta este código; inténtalo de nuevo'));
    if (!r.ok) throw new Error(j.error === 'access_denied' ? T('Giriş reddedildi', 'Sign-in was denied', 'Se rechazó el inicio de sesión') : (j.error_description || j.error || T('Giriş olmadı', 'Sign-in failed', 'No se pudo iniciar sesión')));
    if (!j.access_token || !j.refresh_token) throw new Error(T('Google yenileme anahtarı vermedi (Google hesabı izinlerinden Papyrio\'yu kaldırıp yeniden dene)', 'Google didn\'t issue a refresh token (remove Papyrio from your Google account\'s permissions and try again)', 'Google no dio la clave de renovación (quita Papyrio de los permisos de tu cuenta de Google e inténtalo de nuevo)'));
    const t = this.tokens;
    t.refresh = j.refresh_token || t.refresh; t.access = j.access_token; t.exp = Date.now() + (j.expires_in || 3600) * 1000 - 60000;
    try {
      const u = await (await fetch(`${bases().info}/v1/userinfo`, { headers: { authorization: 'Bearer ' + t.access } })).json();
      t.email = u.email || '';
    } catch (e) { t.email = ''; }
    this.lib.changed('sync'); this.lib.flush();
    return t.email || T('Google hesabı', 'Google account', 'Cuenta de Google');
  }
  signOut() { const s = this.lib.state.sync; s.google = { refresh: '', access: '', exp: 0, email: '' }; this.lib.changed('sync'); this.lib.flush(); }

  async token() {
    const t = this.tokens;
    if (!t.refresh) throw new Error(T('Google hesabıyla giriş yapılmamış', 'Not signed in with Google', 'No has iniciado sesión con Google'));
    if (t.access && Date.now() < t.exp) return t.access;
    const r = await fetch(`${bases().oauth}/token`, { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' }, body: form({ client_id: CFG.clientId, client_secret: CFG.clientSecret, refresh_token: t.refresh, grant_type: 'refresh_token' }) });
    const j = await r.json().catch(() => ({}));
    if (!r.ok) {
      if (j.error === 'invalid_grant') { this.signOut(); throw new Error(T('Google oturumu sona erdi; Ayarlar’dan yeniden giriş yap', 'Your Google session ended; sign in again in Settings', 'Tu sesión de Google ha caducado; vuelve a iniciarla en Ajustes')); }
      throw new Error(j.error_description || j.error || T('Google belirteci yenilenemedi', 'The Google token couldn\'t be renewed', 'No se pudo renovar la clave de Google'));
    }
    t.access = j.access_token; t.exp = Date.now() + (j.expires_in || 3600) * 1000 - 60000;
    this.lib.changed('sync');
    return t.access;
  }
}

class DriveStore {
  constructor(google) { this.g = google; this.files = null; this.folder = null; }
  /** The "Papyrio Sync" folder in My Drive (with the drive.file scope the app only sees files it created itself). */
  async folderId() {
    if (this.folder) return this.folder;
    const q = form({ pageSize: '10', orderBy: 'createdTime', fields: 'files(id,name)', q: "mimeType='application/vnd.google-apps.folder' and (name='Papyrio Sync' or name='Okur Sync') and trashed=false" });
    const j = await (await this.req(`${bases().api}/drive/v3/files?${q}`)).json();
    const found = j.files || [], current = found.find((f) => f.name === 'Papyrio Sync');
    if (current) return (this.folder = current.id);
    if (found.length) {   // the folder of versions before 1.19: renamed, so that everything in it stays
      await this.req(`${bases().api}/drive/v3/files/${found[0].id}?fields=id`, { method: 'PATCH', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ name: 'Papyrio Sync' }) });
      return (this.folder = found[0].id);
    }
    const c = await (await this.req(`${bases().api}/drive/v3/files?fields=id`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ name: 'Papyrio Sync', mimeType: 'application/vnd.google-apps.folder' }) })).json();
    return (this.folder = c.id);
  }
  async req(url, opt = {}) {
    for (let attempt = 0; ; attempt++) {
      const r = await fetch(url, { ...opt, headers: { ...(opt.headers || {}), authorization: 'Bearer ' + (await this.g.token()) } });
      if (r.status === 401 && attempt === 0) { this.g.tokens.exp = 0; continue; }
      if ((r.status === 429 || r.status >= 500) && attempt < 3) { await new Promise((x) => setTimeout(x, 800 * (attempt + 1))); continue; }
      if (!r.ok) { let m = ''; try { m = (await r.json()).error.message; } catch (e) { /* ignore */ } throw new Error(`Drive ${r.status}${m ? ': ' + m : ''}`); }
      return r;
    }
  }
  async list() {
    if (this.files) return this.files;
    const out = new Map();
    const folder = await this.folderId();
    let page = '';
    do {
      const q = form({ pageSize: '1000', fields: 'nextPageToken,files(id,name,size)', q: `'${folder}' in parents and trashed=false`, ...(page ? { pageToken: page } : {}) });
      const j = await (await this.req(`${bases().api}/drive/v3/files?${q}`)).json();
      for (const f of j.files || []) if (!out.has(f.name)) out.set(f.name, f);
      page = j.nextPageToken || '';
    } while (page);
    return (this.files = out);
  }
  async devices(exceptId) {
    const out = [];
    for (const [name, f] of await this.list()) {
      const m = /^devices__(.+)\.json$/.exec(name);
      if (!m || m[1] === exceptId) continue;
      try { const j = JSON.parse(await (await this.req(`${bases().api}/drive/v3/files/${f.id}?alt=media`)).text()); out.push(j); } catch (e) { /* unreadable file: skip */ }
    }
    return out;
  }
  async putDevice(id, text) {
    const name = `devices__${id}.json`, ex = (await this.list()).get(name);
    if (ex) { await this.req(`${bases().api}/upload/drive/v3/files/${ex.id}?uploadType=media`, { method: 'PATCH', headers: { 'content-type': 'application/json' }, body: text }); return; }
    const boundary = 'okur' + Date.now();
    const parent = await this.folderId();
    const body = `--${boundary}\r\ncontent-type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify({ name, parents: [parent] })}\r\n--${boundary}\r\ncontent-type: application/json\r\n\r\n${text}\r\n--${boundary}--`;
    const j = await (await this.req(`${bases().api}/upload/drive/v3/files?uploadType=multipart&fields=id,name`, { method: 'POST', headers: { 'content-type': `multipart/related; boundary=${boundary}` }, body })).json();
    (await this.list()).set(name, j);
  }
  async hasBook(name) { return (await this.list()).has(`books__${name}`); }
  /** Downloads a book into a temporary file and returns its path (the caller deletes it). */
  async getBook(name) {
    const f = (await this.list()).get(`books__${name}`);
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'okur-dl-'));
    const dest = path.join(dir, name);
    fs.writeFileSync(dest, Buffer.from(await (await this.req(`${bases().api}/drive/v3/files/${f.id}?alt=media`)).arrayBuffer()));
    return dest;
  }
  release(p) { try { fs.rmSync(path.dirname(p), { recursive: true, force: true }); } catch (e) { /* ignore */ } }
  async putBook(name, localPath) {
    const parent = await this.folderId();
    const init = await this.req(`${bases().api}/upload/drive/v3/files?uploadType=resumable&fields=id,name`, { method: 'POST', headers: { 'content-type': 'application/json; charset=UTF-8', 'x-upload-content-type': 'application/octet-stream' }, body: JSON.stringify({ name: `books__${name}`, parents: [parent] }) });
    const session = init.headers.get('location');
    const j = await (await this.req(session, { method: 'PUT', headers: { 'content-type': 'application/octet-stream' }, body: fs.readFileSync(localPath) })).json();
    (await this.list()).set(`books__${name}`, j);
  }
}

module.exports = { Google, DriveStore };
