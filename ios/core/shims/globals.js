import { Buffer as B } from 'buffer';
// Long UTF-8 texts go through the browser's own decoder.
const slow = B.prototype.toString;
const utf8 = new TextDecoder('utf-8', { ignoreBOM: true });
B.prototype.toString = function (enc, start, end) {
  if ((enc === undefined || enc === 'utf8' || enc === 'utf-8') && this.length > 512) return utf8.decode(this.subarray(start || 0, end === undefined ? this.length : end));
  return slow.call(this, enc, start, end);
};
export const Buffer = B;
export const process = { env: {}, versions: { node: '18.0.0' }, platform: 'ios', pid: 1, nextTick: (f, ...a) => Promise.resolve().then(() => f(...a)), cwd: () => '/' };
export const setImmediate = (f, ...a) => setTimeout(f, 0, ...a);
