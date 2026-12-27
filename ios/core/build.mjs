// Bundles ../../desktop/src (engine, library, sync ...) with the iOS bridge into one script for the hidden web view.
import { build } from 'esbuild';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
const here = path.dirname(fileURLToPath(import.meta.url));
const shim = (n) => path.join(here, 'shims', n + '.js');
const out = process.argv[2] || path.join(here, '..', 'Papyrio', 'Web', 'core.js');
await build({
  entryPoints: [path.join(here, 'src', 'main.js')],
  outfile: out, bundle: true, format: 'iife', platform: 'browser', target: ['safari15'], minify: true, legalComments: 'none', charset: 'utf8',
  nodePaths: [path.join(here, 'node_modules')],
  alias: { fs: shim('fs'), path: shim('path'), os: shim('os'), crypto: shim('crypto'), zlib: shim('zlib'), electron: shim('electron'), 'original-fs': shim('fs') },
  external: ['pdfjs-dist/*', './google-secret.js'],
  inject: [shim('globals')],
  define: {
    'process.env.OKUR_GOOGLE_CLIENT_SECRET': JSON.stringify(process.env.OKUR_GOOGLE_CLIENT_SECRET || ''),
    global: 'globalThis',
  },
  logOverride: { 'require-resolve-not-external': 'silent' },
});
console.log('built', out);
