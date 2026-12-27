'use strict';
module.exports = { BrowserWindow: function () { throw new Error('no window'); }, session: { fromPartition: () => { throw new Error('no session'); } }, nativeImage: null };
