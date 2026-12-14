// Run: node integrations/hotel_deadline_alarm.test.cjs
// Loads romancecar_direct.gs + hotel_deadline_alarm.gs in one context, exactly as they are pasted into 「コード」.
const {readFileSync} = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const source = readFileSync(__dirname + '/romancecar_direct.gs', 'utf8') + '\n' +
  readFileSync(__dirname + '/hotel_deadline_alarm.gs', 'utf8');

const TOKEN = 'x'.repeat(43);
const now = Date.parse('2026-12-13T03:00:00Z'); // 2026/12/13 12:00 JST
const minute = 60 * 1000;
let mails = [];          // self mails: {subject, body, date, trash}
let sentMails = [];
let props = {};
let nextId = 1;

function selfMail(subject, body, date = now - 60 * minute, trash = false) {
  const id = 'm' + nextId++;
  mails.push({id, subject, body, date, trash});
  return id;
}
const message = m => ({
  getSubject: () => m.subject, getPlainBody: () => m.body, getDate: () => new Date(m.date),
  getId: () => m.id, isInTrash: () => m.trash,
});
const context = vm.createContext({
  Date: class extends Date { static now() { return now; } },
  GmailApp: {
    search(query) {
      if (!query.startsWith('from:me to:me')) return [];
      const tag = (query.match(/subject:"([^"]+)"/) || [])[1];
      if (!tag || tag.startsWith('GALAXY-ALARM-TEST')) return [];
      // Gmail tokenises subject searches: "[ALARM-DELETE]" also finds subjects that merely contain the words.
      const words = tag.replace(/[[\]]/g, '').split('-');
      const anywhere = query.includes('in:anywhere');
      return mails.filter(m => (anywhere || !m.trash) && words.every(w => m.subject.toUpperCase().includes(w)))
        .map(m => ({getMessages: () => [message(m)]}));
    },
    sendEmail(to, subject, body) { sentMails.push({to, subject, body}); },
  },
  PropertiesService: {getScriptProperties: () => ({
    getProperty: name => name === 'ROMANCECAR_SYNC_TOKEN' ? TOKEN : (props[name] ?? null),
    setProperty: (name, value) => { props[name] = value; },
  })},
  Session: {getEffectiveUser: () => ({getEmail: () => 'me@example.invalid'})},
  Utilities: {formatDate(date, tz, pattern) {
    const jst = new Date(date.getTime() + 9 * 3600 * 1000);
    const pad = n => String(n).padStart(2, '0');
    const parts = {yyyy: jst.getUTCFullYear(), MM: pad(jst.getUTCMonth() + 1), dd: pad(jst.getUTCDate()),
      HH: pad(jst.getUTCHours()), mm: pad(jst.getUTCMinutes())};
    return pattern.replace(/yyyy|MM|dd|HH|mm/g, k => parts[k]);
  }},
  ContentService: {MimeType: {JSON: 'json'}, createTextOutput: text => ({text, setMimeType() { return this; }})},
  console: {log() {}, warn() {}, error: console.error},
});
vm.runInContext(source, context);

function post(extra = {}) {
  const body = Object.assign({token: TOKEN, capabilities: ['point-kinds-1', 'alarm-delete-1']}, extra);
  return JSON.parse(context.doPost({postData: {contents: JSON.stringify(body)}}).text);
}
const jst = (y, mo, d, h, mi) => Date.UTC(y, mo - 1, d, h - 9, mi);
const body = (date, route) => `乗車日：${date}\n時間および区間：${route}`;
function reset() { mails = []; sentMails = []; props = {}; }

// --- registration is unchanged -------------------------------------------------------------------
reset();
selfMail('[HOTEL-DEADLINE-ALARM] HOTEL TOHKAI 12/14', body('2026/12/14', '23:33 HOTEL TOHKAI → 23:33 無料キャンセル期限'));
selfMail('[HOTEL-DEADLINE-ALARM] 起床', body('2026/12/14', '07:03 自宅 → 07:03 起床'));
let feed = post();
assert.equal(feed.ok, true);
assert.deepEqual(feed.deletions, []);
assert.deepEqual(feed.bookings.map(b => [b.kind, b.arrival_ms]).sort(),
  [['deadline', jst(2026, 12, 14, 23, 33)], ['wake', jst(2026, 12, 14, 7, 3)]].sort());
assert.equal(feed.bookings.find(b => b.kind === 'deadline').station, '無料キャンセル期限');
// fail closed for an app without point-kinds-1 is kept
assert.deepEqual(post({capabilities: []}).bookings.map(b => b.kind), ['deadline']);
console.log('PASS: registrations and fail-closed audible withholding unchanged');

// --- the incident: delete mail removes the deadline and orders the app to clear it ----------------
selfMail('[ALARM-DELETE] HOTEL TOHKAI 2026/12/14 23:33 無料キャンセル期限',
  body('2026/12/14', '23:33 HOTEL TOHKAI → 23:33 無料キャンセル期限'));
feed = post();
assert.deepEqual(feed.bookings.map(b => b.kind), ['wake']);
assert.deepEqual(feed.deletions, [{kind: 'deadline', at_ms: jst(2026, 12, 14, 23, 33)}]);
// an app without the delete capability still loses the registration (old drop-out behaviour)
assert.deepEqual(post({capabilities: ['point-kinds-1']}).bookings.map(b => b.kind), ['wake']);
console.log('PASS: delete mail removes the matching registration and is sent to the app');

// --- the delete mail never registers, even if its subject also carries the registration tag -------
reset();
selfMail('[ALARM-DELETE] [HOTEL-DEADLINE-ALARM] 誤記', body('2026/12/14', '09:33 自宅 → 09:33 起床'));
feed = post();
assert.deepEqual(feed.bookings, []);
assert.deepEqual(feed.deletions, [{kind: 'wake', at_ms: jst(2026, 12, 14, 9, 33)}]);
console.log('PASS: a delete mail never creates an alarm');

// --- label, purpose and order decide what is removed ----------------------------------------------
reset();
selfMail('[HOTEL-DEADLINE-ALARM] HOTEL A', body('2026/12/20', '23:59 HOTEL A → 23:59 無料キャンセル期限'));
selfMail('[HOTEL-DEADLINE-ALARM] HOTEL B', body('2026/12/20', '23:59 HOTEL B → 23:59 無料キャンセル期限'));
selfMail('[ALARM-DELETE] HOTEL A', body('2026/12/20', '23:59 HOTEL A → 23:59 無料キャンセル期限'));
feed = post();
assert.equal(feed.bookings.length, 1, 'HOTEL B at the same time must survive');
assert.equal(feed.bookings[0].departure_station, 'HOTEL B');
// wildcard label removes both
selfMail('[ALARM-DELETE] 12/20 全部', body('2026/12/20', '23:59 * → 23:59 無料キャンセル期限'));
assert.deepEqual(post().bookings, []);
// a label found only in the registration subject matches too
reset();
selfMail('[HOTEL-DEADLINE-ALARM] 映画VIVANT 上野', body('2026/12/18', '10:58 自宅 → 10:58 重要'));
selfMail('[ALARM-DELETE] 映画VIVANT', body('2026/12/18', '10:58 映画VIVANT → 10:58 重要'));
assert.deepEqual(post().bookings, []);
// a different purpose at the same time is not touched
reset();
selfMail('[HOTEL-DEADLINE-ALARM] 起床', body('2026/12/18', '07:03 自宅 → 07:03 起床'));
selfMail('[ALARM-DELETE] 通知', body('2026/12/18', '07:03 自宅 → 07:03 通知'));
assert.deepEqual(post().bookings.map(b => b.kind), ['wake']);
// no purpose word: every purpose at that time
selfMail('[ALARM-DELETE] 7:03 全部', body('2026/12/18', '07:03 自宅 → 07:03 取消'));
feed = post();
assert.deepEqual(feed.bookings, []);
assert.ok(feed.deletions.some(d => d.kind === 'any' && d.at_ms === jst(2026, 12, 18, 7, 3)));
// a registration newer than the delete mail wins (re-booking)
reset();
selfMail('[ALARM-DELETE] 起床', body('2026/12/18', '07:03 自宅 → 07:03 起床'), now - 120 * minute);
selfMail('[HOTEL-DEADLINE-ALARM] 起床 再登録', body('2026/12/18', '07:03 自宅 → 07:03 起床'), now - 60 * minute);
assert.deepEqual(post().bookings.map(b => b.kind), ['wake']);
// a trashed delete mail no longer applies
reset();
selfMail('[HOTEL-DEADLINE-ALARM] HOTEL C', body('2026/12/20', '23:33 HOTEL C → 23:33 無料キャンセル期限'));
selfMail('[ALARM-DELETE] HOTEL C', body('2026/12/20', '23:33 HOTEL C → 23:33 無料キャンセル期限'), now - 30 * minute, true);
feed = post();
assert.equal(feed.bookings.length, 1);
assert.deepEqual(feed.deletions, []);
// past targets are not sent
reset();
selfMail('[ALARM-DELETE] old', body('2026/12/12', '23:33 HOTEL D → 23:33 無料キャンセル期限'));
assert.deepEqual(post().deletions, []);
console.log('PASS: label, purpose, wildcard, newer-registration, trash and past rules');

// --- confirmations --------------------------------------------------------------------------------
reset();
const at = jst(2026, 12, 14, 23, 33);
post({delete_ack: [{kind: 'deadline', at_ms: at, result: 'disabled'}]});
assert.equal(sentMails.length, 1);
assert.equal(sentMails[0].subject, '[ALARM-ACK] 削除 無料キャンセル期限 2026/12/14 23:30 (解除済み)');
assert.ok(!sentMails[0].subject.includes('[ALARM-DELETE]') && !sentMails[0].subject.includes('[HOTEL-DEADLINE-ALARM]'));
// same report again, or the later "absent" for the same deletion: no second mail
post({delete_ack: [{kind: 'deadline', at_ms: at, result: 'disabled'}]});
post({delete_ack: [{kind: 'deadline', at_ms: at, result: 'absent'}]});
assert.equal(sentMails.length, 1);
// a not-cleared state is reported, and its later clearing is still reported for a fresh deletion
const at2 = jst(2026, 12, 15, 23, 33);
selfMail('[HOTEL-DEADLINE-ALARM] HOTEL E', body('2026/12/15', '23:33 HOTEL E → 23:33 無料キャンセル期限'), now - 90 * minute, true);
post({delete_ack: [{kind: 'deadline', at_ms: at2, result: 'kept'}]});
post({delete_ack: [{kind: 'deadline', at_ms: at2, result: 'absent'}]});
assert.deepEqual(sentMails.slice(1).map(m => m.subject), [
  '[ALARM-ACK] 削除 無料キャンセル期限 2026/12/15 23:30 (未解除・同時刻の登録が有効)',
  '[ALARM-ACK] 削除 無料キャンセル期限 2026/12/15 23:30 (解除済み・未登録だった)',
]);
// an app that does not declare alarm-delete-1 gets no delete confirmation; junk is ignored
sentMails = [];
post({capabilities: ['point-kinds-1'], delete_ack: [{kind: 'deadline', at_ms: jst(2026, 12, 16, 23, 33), result: 'disabled'}]});
post({delete_ack: [{kind: 'deadline', at_ms: 'x', result: 'disabled'}, {kind: 'evil', at_ms: at, result: 'disabled'},
  {kind: 'deadline', at_ms: at, result: 'evil'}]});
assert.equal(sentMails.length, 0);
// the existing audible-registration ack still works alongside
post({ack: [{kind: 'wake', ring_ms: jst(2026, 12, 14, 7, 0)}]});
assert.deepEqual(sentMails.map(m => m.subject), ['[ALARM-ACK] 起床 2026/12/14 07:00 (音あり・登録済み)']);
console.log('PASS: delete confirmations, deduplication, capability gating, registration acks');

// --- the 23:30 mistake: the delete mail carries the ring time, not the written time -----------------
reset();
selfMail('[HOTEL-DEADLINE-ALARM] HOTEL TOHKAI', body('2026/12/14', '23:33 HOTEL TOHKAI → 23:33 無料キャンセル期限'));
selfMail('[ALARM-DELETE] HOTEL TOHKAI', body('2026/12/14', '23:30 HOTEL TOHKAI → 23:30 無料キャンセル期限'));
feed = post();
assert.equal(feed.bookings.length, 1, 'a wrong-time delete must not remove the 23:33 registration');
assert.deepEqual(feed.deletions, [{kind: 'deadline', at_ms: jst(2026, 12, 14, 23, 30)}]);
// the app finds nothing armed at 23:27 and says "absent"; that must not read as a success
post({delete_ack: [{kind: 'deadline', at_ms: jst(2026, 12, 14, 23, 30), result: 'absent'}]});
assert.equal(sentMails.length, 1);
assert.equal(sentMails[0].subject, '[ALARM-ACK] 削除 無料キャンセル期限 2026/12/14 23:27 (要確認・一致する登録メールなし)');
assert.ok(sentMails[0].body.includes('2026/12/14 23:33'), 'the mail names the registration time that was meant');
// the corrected delete mail clears the real one
selfMail('[ALARM-DELETE] HOTEL TOHKAI 訂正', body('2026/12/14', '23:33 HOTEL TOHKAI → 23:33 無料キャンセル期限'));
assert.deepEqual(post().bookings, []);
post({delete_ack: [{kind: 'deadline', at_ms: jst(2026, 12, 14, 23, 33), result: 'disabled'}]});
assert.equal(sentMails[1].subject, '[ALARM-ACK] 削除 無料キャンセル期限 2026/12/14 23:30 (解除済み)');
// the incident order: registration already trashed, then a correct delete -> nothing armed is a real success
reset();
selfMail('[HOTEL-DEADLINE-ALARM] HOTEL TOHKAI', body('2026/12/14', '23:33 HOTEL TOHKAI → 23:33 無料キャンセル期限'), now - 90 * minute, true);
selfMail('[ALARM-DELETE] HOTEL TOHKAI', body('2026/12/14', '23:33 HOTEL TOHKAI → 23:33 無料キャンセル期限'));
post({delete_ack: [{kind: 'deadline', at_ms: jst(2026, 12, 14, 23, 33), result: 'absent'}]});
assert.equal(sentMails[0].subject, '[ALARM-ACK] 削除 無料キャンセル期限 2026/12/14 23:30 (解除済み・未登録だった)');
// the deadline check rings the evening BEFORE the night it names: a delete written with the stay date
// (12/14 instead of 12/13) is flagged and the hint names the real 12/13 registration
reset();
selfMail('[HOTEL-DEADLINE-ALARM] HOTEL X 12/14', body('2026/12/13', '23:33 HOTEL X 12/14 → 23:33 予約確認できず'), now - 90 * minute, true);
selfMail('[ALARM-DELETE] HOTEL X 12/14', body('2026/12/14', '23:33 HOTEL X → 23:33 無料キャンセル期限'));
post({delete_ack: [{kind: 'deadline', at_ms: jst(2026, 12, 14, 23, 33), result: 'absent'}]});
assert.match(sentMails[0].subject, /2026\/12\/14 23:30 \(要確認・一致する登録メールなし\)/);
assert.ok(sentMails[0].body.includes('2026/12/13 23:33'));
// the app can never claim "unmatched" itself
reset();
post({delete_ack: [{kind: 'deadline', at_ms: jst(2026, 12, 14, 23, 33), result: 'unmatched'}]});
assert.equal(sentMails.length, 0);
console.log('PASS: a delete mail with the wrong time is flagged, never reported as cleared');

// --- an unreadable delete mail is answered once, and the answer is not a delete mail ---------------
reset();
selfMail('[ALARM-DELETE] HOTEL TOHKAI 12/14', 'HOTEL TOHKAIのアラーム消して');
post(); post();
assert.equal(sentMails.length, 1);
assert.equal(sentMails[0].subject, '[ALARM-ACK] 削除メールを読めません (未処理)');
assert.ok(!sentMails[0].body.includes('[ALARM-DELETE]'));
assert.deepEqual(post().deletions, []);
console.log('PASS: unreadable delete mail is reported once and changes nothing');

// --- unauthorized requests see nothing and trigger nothing ------------------------------------------
reset();
selfMail('[ALARM-DELETE] x', 'bad');
const denied = JSON.parse(context.doPost({postData: {contents: JSON.stringify({token: 'wrong'})}}).text);
assert.deepEqual(denied, {ok: false, error: 'unauthorized'});
assert.equal(sentMails.length, 0);
console.log('PASS: authentication still guards the feed and the mails');
