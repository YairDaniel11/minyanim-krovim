/**
 * קליטת דיווחי משתמשים של "מניינים קרובים" (Google Apps Script שמחובר לגיליון).
 *
 * אין אישור ידני: כל דיווח נבדק כאן, נרשם כשורה בגיליון, ופעם בשעה הפעולה community-data.yml במאגר
 * קוראת את הדיווחים ובונה מהם את data/community.json (הכללים שם: tools/merge_reports.py).
 * לביטול דיווח: כותבים משהו בעמודה "לביטול" בשורה שלו. בעדכון הבא הוא ייעלם.
 *
 * אין כאן סודות ואין פרטים אישיים: "מדווח" הוא מספר אקראי שהמכשיר ממציא, והוא לא יוצא מהגיליון.
 * הוראות ההתקנה: README.md בתיקייה הזו.
 *
 * @OnlyCurrentDoc
 */
var LIMIT_DEVICE = 15;   // דיווחים ביום ממכשיר אחד
var LIMIT_SHUL = 8;      // דיווחים ביום על בית כנסת אחד
var LIMIT_ALL = 400;     // דיווחים ביום בסך הכול
var KEEP_DAYS = 400;     // דיווח ישן מזה כבר לא נשלח למאגר
var HEAD = ['מספר', 'זמן', 'סוג', 'בית כנסת', 'כתובת', 'שעות', 'לביטול', 'מאיפה', 'מדווח', 'נתונים'];
var KINDS = { update: 'עדכון שעות', add: 'בית כנסת חדש', close: 'נסגר', revert: 'להחזיר למקור' };
var DAYS = { weekday: 'חול', friday: 'שישי', shabbat: 'שבת' };
var PRAYERS = { shacharit: 'שחרית', mincha: 'מנחה', arvit: 'ערבית' };

function doPost(e) {
  try {
    var body = e && e.postData ? e.postData.contents : '';
    if (!body || body.length > 6000) return out({ ok: false, error: 'הדיווח ריק או ארוך מדי' });
    var raw = JSON.parse(body);
    var dev = String(raw.dev || '').replace(/[^a-zA-Z0-9]/g, '').slice(0, 24) || 'none';
    var d = check(raw);
    var lock = LockService.getScriptLock();
    lock.waitLock(20000);
    try {
      return out(store(d, dev, raw.src === 'app' ? 'אפליקציה' : 'אתר'));
    } finally {
      lock.releaseLock();
    }
  } catch (err) {
    return out({ ok: false, error: err && err.userText ? err.userText : 'לא הצלחנו לקרוא את הדיווח' });
  }
}

function doGet(e) {
  if (!e || !e.parameter || e.parameter.a !== 'export') return out({ ok: true });
  var sh = sheet(), n = sh.getLastRow() - 1, rows = [];
  var from = new Date().getTime() - KEEP_DAYS * 86400000, salt = getSalt();
  var v = n > 0 ? sh.getRange(2, 1, n, HEAD.length).getValues() : [];
  for (var i = 0; i < v.length; i++) {
    var t = new Date(v[i][1]).getTime();
    if (!(t >= from) || String(v[i][6]).trim() !== '') continue;
    try {
      var d = JSON.parse(v[i][9]);
      // w = טביעה שמאפשרת רק לספור כמה אנשים שונים דיווחו על אותו בית כנסת, ולא לקשר בין בתי כנסת
      rows.push({ r: Number(v[i][0]), t: new Date(t).toISOString(), w: hash(salt + v[i][8] + '|' + (d.shul || v[i][3])), d: d });
    } catch (ignored) { }
  }
  return out({ ok: true, rows: rows });
}

/** בודק את הדיווח ומחזיר רק את השדות המוכרים. */
function check(raw) {
  if (!KINDS.hasOwnProperty(raw.kind)) fail('סוג דיווח לא מוכר');
  var d = { kind: raw.kind }, k;
  if (raw.kind === 'add') {
    d.name = text(raw.name, 60, true, 'שם בית הכנסת');
    d.address = text(raw.address, 80, true, 'הכתובת');
    d.nusach = text(raw.nusach, 20, false, 'הנוסח');
    d.lat = Math.round(Number(raw.lat) * 1e5) / 1e5;
    d.lon = Math.round(Number(raw.lon) * 1e5) / 1e5;
    if (!(d.lat >= 29.4 && d.lat <= 33.4 && d.lon >= 34.2 && d.lon <= 35.95)) fail('חסר מיקום בארץ');
  } else {
    d.shul = String(raw.shul || '');
    if (!/^u?\d{1,12}$/.test(d.shul)) fail('בית הכנסת לא מוכר');
    d.name = text(raw.name, 90, false, 'שם בית הכנסת');
    d.address = text(raw.address, 120, false, 'הכתובת');
  }
  if (raw.kind === 'add' || raw.kind === 'update') {
    d.slots = {};
    var any = 0, times = 0;
    for (k in raw.slots || {}) {
      var p = k.split('.');
      if (p.length !== 2 || !DAYS.hasOwnProperty(p[0]) || !PRAYERS.hasOwnProperty(p[1])) fail('תפילה לא מוכרת');
      var list = raw.slots[k];
      if (!(list instanceof Array) || list.length > 15) fail('יותר מדי שעות לתפילה אחת');
      d.slots[k] = [];
      for (var i = 0; i < list.length; i++) {
        var o = { t: time(list[i].t) }, n = note(list[i].n);
        if (n) o.n = n;
        d.slots[k].push(o);
        times++;
      }
      any++;
    }
    if (!any || (raw.kind === 'add' && !times)) fail('לא נכתבו שעות');
  }
  return d;
}

function time(x) {
  var s = String(x || '').replace(/\s+/g, ''), m = /^(\d{1,2}):(\d{2})$/.exec(s);
  if (m && +m[1] < 24 && +m[2] < 60) return ('0' + m[1]).slice(-2) + ':' + m[2];
  m = /^(שקיעה|נץ)(?:([+-])(\d{1,3}))?$/.exec(s);
  if (m && (!m[3] || +m[3] <= 180)) return m[1] + (m[3] && +m[3] ? m[2] + (+m[3]) : '');
  fail('שעה לא תקינה: ' + s.slice(0, 12));
}

/** טקסט חופשי: בלי קישורים, כתובות מייל, מספרי טלפון וסימנים שגיליון מפרש כנוסחה. */
function text(x, max, must, what) {
  var s = String(x == null ? '' : x).replace(/[\u0000-\u001f\u007f\u200b-\u200f\u202a-\u202e\u2066-\u2069<>{}\\]/g, ' ')
    .replace(/\s+/g, ' ').replace(/^[\s=+\-@']+|\s+$/g, '');
  if (s.length > max) fail(what + ': ארוך מדי');
  if (must && (s.match(/[\u05d0-\u05ea]/g) || []).length < 2) fail(what + ': צריך לכתוב בעברית');
  if (/https?:|www\.|@|\.(com|net|org|co|il)\b/i.test(s) || /\d[\d\s\-]{5,}\d/.test(s)) fail(what + ': בלי קישורים ומספרי טלפון');
  return s;
}

/** הערה למניין. לעיתים היא מגיעה מנדרים ולא מהמדווח, ולכן מנקים ומקצרים במקום לדחות את הדיווח. */
function note(x) {
  var s = String(x == null ? '' : x).replace(/\S*(https?:|www\.|@|\.(com|net|org|co|il)\b)\S*/gi, ' ').replace(/\d[\d\s\-]{5,}\d/g, ' ');
  return text(s.replace(/\s+/g, ' ').slice(0, 80), 80, false, 'ההערה');
}

function store(d, dev, src) {
  var sh = sheet(), n = sh.getLastRow() - 1, now = new Date(), day = now.getTime() - 86400000;
  var json = JSON.stringify(d), all = 0, mine = 0, same = 0, last = 0;
  var from = Math.max(2, n + 2 - LIMIT_ALL), v = n > 0 ? sh.getRange(from, 1, n + 2 - from, HEAD.length).getValues() : [];
  for (var i = 0; i < v.length; i++) {
    last = Math.max(last, Number(v[i][0]) || 0);
    if (new Date(v[i][1]).getTime() < day) continue;
    all++;
    if (v[i][8] === dev && v[i][9] === json) return { ok: true, id: Number(v[i][0]), again: true };
    if (v[i][8] === dev && dev !== 'none') mine++;
    if (d.shul && String(v[i][9]).indexOf('"shul":"' + d.shul + '"') >= 0) same++;
  }
  if (all >= LIMIT_ALL || mine >= LIMIT_DEVICE || same >= LIMIT_SHUL) {
    return { ok: false, retry: true, error: 'התקבלו היום הרבה דיווחים. נסו שוב מחר' };
  }
  // המונה נשמר בנפרד, כדי שמספר של שורה שנמחקה לא יחזור על עצמו
  var props = PropertiesService.getScriptProperties(), id = Math.max(last, Number(props.getProperty('last')) || 0) + 1;
  props.setProperty('last', String(id));
  sh.getRange(n + 2, 1, 1, HEAD.length).setNumberFormats([['0', 'yyyy-mm-dd hh:mm', '@', '@', '@', '@', '@', '@', '@', '@']])
    .setValues([[id, now, KINDS[d.kind], d.name || d.shul, d.address || '', readable(d.slots), '', src, dev, json]]);
  return { ok: true, id: id };
}

function readable(slots) {
  var a = [];
  for (var k in slots || {}) {
    var p = k.split('.'), t = slots[k].map(function (o) { return o.t + (o.n ? ' (' + o.n + ')' : ''); });
    a.push(PRAYERS[p[1]] + ' ' + DAYS[p[0]] + ': ' + (t.join(', ') || 'אין'));
  }
  return a.join('\n');
}

function sheet() {
  var ss = SpreadsheetApp.getActiveSpreadsheet(), sh = ss.getSheetByName('דיווחים');
  if (!sh) {
    sh = ss.insertSheet('דיווחים', 0);
    sh.setRightToLeft(true);
    sh.getRange(1, 1, 1, HEAD.length).setValues([HEAD]).setFontWeight('bold');
    sh.setFrozenRows(1);
  }
  return sh;
}

function getSalt() {
  var p = PropertiesService.getScriptProperties(), s = p.getProperty('salt');
  if (!s) p.setProperty('salt', s = Utilities.getUuid());
  return s;
}

function hash(s) {
  return Utilities.base64EncodeWebSafe(Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, s, Utilities.Charset.UTF_8)).slice(0, 10);
}

function fail(msg) { var e = new Error(msg); e.userText = msg; throw e; }

function out(o) {
  return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON);
}
