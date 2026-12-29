'use strict';
// A stand-in for Google's OAuth device flow, userinfo and Drive endpoints (tests only).
const http = require('http');
let nextId = 1;
function start(port) {
  const files = new Map(); // id -> {id,name,data:Buffer}
  const sessions = new Map();
  let polls = 0;
  const log = [];
  // test controls (GET /__ctl?pending=3&slow=1&drop=2&dropAfter=1&userinfo=fail|drop&norefresh=1&drive=500&reset=1) and counters (GET /__ctl)
  const ctl = { pending: 1, slow: 0, drop: 0, dropAfter: 0, userinfo: 'ok', norefresh: 0, drive: 0, consumed: false, tokenCalls: 0, userinfoCalls: 0, connClose: 0, requests: 0 };
  const fresh = () => ({ pending: 1, slow: 0, drop: 0, dropAfter: 0, userinfo: 'ok', norefresh: 0, drive: 0, consumed: false, tokenCalls: 0, userinfoCalls: 0, connClose: 0, requests: 0 });
  const server = http.createServer((req, res) => {
    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => {
      const body = Buffer.concat(chunks);
      const url = new URL(req.url, 'http://x');
      const json = (code, o, h = {}) => { res.writeHead(code, { 'content-type': 'application/json', ...h }); res.end(JSON.stringify(o)); };
      log.push(`${req.method} ${url.pathname}${url.search.slice(0, 60)}`);
      if (url.pathname === '/__ctl') {
        if (url.searchParams.get('reset')) { Object.assign(ctl, fresh()); polls = 0; files.clear(); }
        for (const [k, v] of url.searchParams) if (k in ctl && k !== 'reset') ctl[k] = /^\d+$/.test(v) ? +v : v;
        return json(200, ctl);
      }
      ctl.requests++; if ((req.headers.connection || '').toLowerCase() === 'close') ctl.connClose++;
      if (ctl.drive && url.pathname.startsWith('/drive') ) return json(ctl.drive, { error: { message: 'simulated' } });
      if (url.pathname === '/device/code') {
        const sc = new URLSearchParams(body.toString()).get('scope') || '';
        // like the real service: device flow allows only email/profile/openid/drive.file/youtube scopes
        if (sc.split(' ').some((x) => !/^(email|profile|openid|https:\/\/www\.googleapis\.com\/auth\/(drive\.file|youtube.*|userinfo\..*))$/.test(x))) return json(400, { error: 'invalid_scope', error_description: 'Invalid device flow scope: ' + sc });
      }
      if (url.pathname === '/device/code') { ctl.consumed = false; polls = 0; }
      if (url.pathname === '/device/code') return json(200, { device_code: 'DEV123', user_code: 'ABCD-EFGH', verification_url: 'https://www.google.com/device', expires_in: 1800, interval: 1 });
      if (url.pathname === '/token') {
        const f = new URLSearchParams(body.toString());
        if (f.get('grant_type') === 'refresh_token') return f.get('refresh_token') === 'REFRESH1' ? json(200, { access_token: 'ACCESS' + Date.now(), expires_in: 3600 }) : json(400, { error: 'invalid_grant' });
        ctl.tokenCalls++;
        if (ctl.drop > 0) { ctl.drop--; return req.socket.destroy(); }
        if (ctl.consumed) return json(400, { error: 'invalid_grant' });
        if (ctl.slow > 0) { ctl.slow--; return json(403, { error: 'slow_down' }); }
        if (++polls <= ctl.pending) return json(428, { error: 'authorization_pending' });
        ctl.consumed = true;
        const ok = { access_token: 'ACCESS0', expires_in: 3600, ...(ctl.norefresh ? {} : { refresh_token: 'REFRESH1' }) };
        if (ctl.dropAfter) return req.socket.destroy();
        return json(200, ok);
      }
      if (url.pathname === '/v1/userinfo') {
        ctl.userinfoCalls++;
        if (ctl.userinfo === 'fail') return json(500, { error: 'boom' });
        if (ctl.userinfo === 'drop') return req.socket.destroy();
        return json(200, { email: 'okur.test@example.com' });
      }
      if (!/^Bearer ACCESS/.test(req.headers.authorization || '') && !url.pathname.startsWith('/session/')) return json(401, { error: { message: 'bad token' } });
      if (req.method === 'GET' && url.pathname === '/drive/v3/files') {
        const q = url.searchParams.get('q') || ''; const pm = /'([^']+)' in parents/.exec(q);
        const list = [...files.values()].filter((f) => (pm ? f.parent === pm[1] : f.folder && /mimeType/.test(q) && q.includes(`name='${f.name}'`)));
        return json(200, { files: list.map((f) => ({ id: f.id, name: f.name, size: String((f.data || '').length) })) });
      }
      if (req.method === 'POST' && url.pathname === '/drive/v3/files') { const meta = JSON.parse(body.toString()); const f = { id: 'd' + nextId++, name: meta.name, folder: meta.mimeType === 'application/vnd.google-apps.folder', data: Buffer.alloc(0) }; files.set(f.id, f); return json(200, { id: f.id }); }
      let m = /^\/drive\/v3\/files\/([^/]+)$/.exec(url.pathname);
      if (m && (req.method === 'PATCH' || req.headers['x-http-method-override'] === 'PATCH')) { const f = files.get(m[1]); f.name = JSON.parse(body.toString()).name; return json(200, { id: f.id }); }
      if (m && req.method === 'GET') { const f = files.get(m[1]); if (!f) return json(404, { error: { message: 'nf' } }); res.writeHead(200, { 'content-type': 'application/octet-stream' }); return res.end(f.data); }
      if (url.pathname === '/upload/drive/v3/files' && req.method === 'POST') {
        if (url.searchParams.get('uploadType') === 'resumable') {
          const meta = JSON.parse(body.toString()); const sid = 's' + nextId++; sessions.set(sid, meta);
          return json(200, {}, { location: `http://127.0.0.1:${port}/session/${sid}` });
        }
        const s = body.toString('latin1'); const bnd = /boundary=(.+)$/.exec(req.headers['content-type'])[1];
        const parts = s.split('--' + bnd).filter((p) => p.trim() && p.trim() !== '--');
        const meta = JSON.parse(Buffer.from(parts[0].split('\r\n\r\n')[1].replace(/\r\n$/, ''), 'latin1').toString('utf8'));
        const idx = body.indexOf(Buffer.from('\r\n\r\n', 'latin1'), body.indexOf(Buffer.from('--' + bnd + '\r\ncontent-type: application/json\r\n', 'latin1'), 10) + 5);
        const start = idx + 4, end = body.lastIndexOf(Buffer.from('\r\n--' + bnd + '--'));
        const f = { id: 'f' + nextId++, name: meta.name, parent: (meta.parents || [])[0], data: body.subarray(start, end) }; files.set(f.id, f);
        return json(200, { id: f.id, name: f.name });
      }
      m = /^\/session\/(.+)$/.exec(url.pathname);
      if (m && req.method === 'PUT') { const meta = sessions.get(m[1]); const f = { id: 'f' + nextId++, name: meta.name, parent: (meta.parents || [])[0], data: body }; files.set(f.id, f); return json(200, { id: f.id, name: f.name }); }
      m = /^\/upload\/drive\/v3\/files\/([^/]+)$/.exec(url.pathname);
      if (m && (req.method === 'PATCH' || req.headers['x-http-method-override'] === 'PATCH')) { const f = files.get(m[1]); if (!f) return json(404, { error: { message: 'nf' } }); f.data = body; return json(200, { id: f.id, name: f.name }); }
      json(404, { error: { message: 'no route ' + url.pathname } });
    });
  });
  return new Promise((r) => server.listen(port, '0.0.0.0', () => r({ server, files, log })));
}
module.exports = { start };
if (require.main === module) start(Number(process.argv[2] || 8765)).then(() => console.log('mock google up'));
