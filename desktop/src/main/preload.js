'use strict';
const { contextBridge, ipcRenderer, webUtils, webFrame } = require('electron');
// pinch is handled by the reader (PDF zoom); the browser's own page zoom must stay out of the way
try { webFrame.setVisualZoomLevelLimits(1, 1); } catch (e) { /* ignore */ }
const langArg = process.argv.find((a) => a.startsWith('--papyrio-lang='));
contextBridge.exposeInMainWorld('okur', {
  lang: langArg ? langArg.split('=')[1] : 'tr',
  call: (name, ...args) => ipcRenderer.invoke('api', name, args),
  on: (channel, fn) => { const h = (e, ...a) => fn(...a); ipcRenderer.on(channel, h); return () => ipcRenderer.removeListener(channel, h); },
  pathOf: (file) => { try { return webUtils.getPathForFile(file); } catch (e) { return ''; } },
  log: (m) => ipcRenderer.send('fileLog', String(m)),
  capture: () => ipcRenderer.invoke('captureTest'),
});
