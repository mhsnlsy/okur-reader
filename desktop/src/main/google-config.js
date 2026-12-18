'use strict';
// OAuth client of type "TVs and Limited Input devices" (device flow). Created once in a Google Cloud project;
// the same values are used by the Android app (app/okur/data/GoogleConfig.kt). The secret of such a client is
// not confidential (Google documents this for installed apps); the device flow only allows the drive.file scope (files the app itself created).
// The client secret is not in the repository: set OKUR_GOOGLE_CLIENT_SECRET, or put it in src/main/google-secret.js (ignored by git; see google-secret.example.js).
function localSecret() { try { return require('./google-secret.js'); } catch (e) { return ''; } }
module.exports = {
  clientId: process.env.OKUR_GOOGLE_CLIENT_ID || '956499779387-l4rr2p6us5g75rrs1l92n466c4tjubp9.apps.googleusercontent.com',
  clientSecret: process.env.OKUR_GOOGLE_CLIENT_SECRET || localSecret(),
  scope: 'https://www.googleapis.com/auth/drive.file email',
};
