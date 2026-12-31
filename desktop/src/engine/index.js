'use strict';
const { T } = require('./lang');
const Epub = require('./epub');
const Mobi = require('./mobi');
const TextIndex = require('./textindex');
const Html = require('./html');
const Css = require('./css');
const Settings = require('./settings');
const Paths = require('./paths');
const Hyphenator = require('./hyphenator');
const Txt = require('./txt');
const HtmlFile = require('./htmlfile');
const Rtf = require('./rtf');
const Docx = require('./docx');
const MsDoc = require('./msdoc');
const Notes = require('./notes');
const Places = require('./places');

const OPENERS = { EPUB: Epub.open, MOBI: Mobi.open, TXT: Txt.open, HTML: HtmlFile.open, RTF: Rtf.open, DOCX: Docx.open, DOC: MsDoc.open };
function openReflow(file, type) {
  const open = OPENERS[type];
  if (!open) throw new Paths.BadBookError(T('Bu dosya türü okunamıyor', 'This file type can\'t be read', 'No se puede leer este tipo de archivo'));
  return open(file);
}
module.exports = { Places, MsDoc, Notes, openReflow, TextIndex, Html, Css, Settings, Paths, Hyphenator, Epub, Mobi };
