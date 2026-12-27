'use strict';
const pako = require('pako');
const wrap = (u) => Buffer.from(u.buffer, u.byteOffset, u.byteLength);
module.exports = { inflateRawSync: (b) => wrap(pako.inflateRaw(b)), inflateSync: (b) => wrap(pako.inflate(b)), deflateRawSync: (b) => wrap(pako.deflateRaw(b)) };
