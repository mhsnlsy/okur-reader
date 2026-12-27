'use strict';
module.exports = { tmpdir: () => globalThis.PAPYRIO_ENV.tmp, hostname: () => globalThis.PAPYRIO_ENV.device, homedir: () => globalThis.PAPYRIO_ENV.data, EOL: '\n' };
