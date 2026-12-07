/**
 * Self-addressed point alarms for Galaxy Alarm (Apps Script v8). Needs the Galaxy Alarm build 2.2.42+.
 *
 * DEPLOY ORDER: install the new app FIRST, paste this script SECOND. Until the app is installed, keep the
 * deployed v6: this script withholds audible entries from an app that cannot ring them.
 *
 * Paste:
 *   1. Replace the whole findHotelDeadlineAlarms_ function with this file's contents.
 *   2. In doPost, directly after the token check and before the return, add ONE line:
 *        pointAlarmHandleRequest_(supplied);
 *      and make the return:
 *        return response_({ok: true, bookings: findRomancecarBookings_().concat(findHotelDeadlineAlarms_())});
 *   3. Re-deploy as a new version (the first run asks to authorize sending mail to yourself).
 *
 * Mail format (sender: Muse, from you to you; the subject only needs the tag):
 *   Subject: [HOTEL-DEADLINE-ALARM] 映画VIVANT 2026/12/05 10:55 上野
 *   Body:    乗車日：2026/12/05
 *            時間および区間：09:33 自宅 → 09:33 起床
 *
 * TIME: for EVERY purpose the app rings 3 minutes before the time written. Write ring time + 3 minutes
 * (ring 09:30 -> write 09:33). This is the convention the deadline mails already use; it is not changed.
 *
 * PURPOSE = the first word on either side of the arrow (see integrations/ALARM_POLICY.md):
 *   起床               asleep, sound allowed        -> audible, snooze
 *   重要               awake, high loss, allowed    -> audible
 *   通知               awake, low loss              -> vibration only
 *   無料キャンセル期限   deadline (unchanged)         -> vibration only
 *   anything else      unknown                      -> audible (fail loud); the app shows a warning
 *   If both sides name a purpose, a sound purpose wins (wake > important > the rest).
 *   Exception: departure side starts with "HOTEL" and no purpose is named = the hotel checker -> deadline.
 * The times on the departure side are ignored.
 *
 * FAIL CLOSED: a request that does not declare capability "point-kinds-1" (older app, or a doPost without
 * the hook line) receives NO audible entries. A silent substitute for a wake-up is never produced.
 *
 * CONFIRMATION: when the app has armed an audible alarm it reports it; this script then mails you
 *   Subject: [ALARM-ACK] 起床 2026/12/05 09:30 (音あり・登録済み)
 * Absence of that mail means the alarm is NOT confirmed. The ack mail never carries the point tag.
 */
var POINT_ALARM_TAG_ = '[HOTEL-DEADLINE-ALARM]';
var POINT_ALARM_ACK_TAG_ = '[ALARM-ACK]';
var POINT_ALARM_CAPABILITY_ = 'point-kinds-1';
var POINT_ALARM_LOOKBACK_ = '46d'; // must cover the 45-day look-ahead below, or old mails would drop silently
var POINT_ALARM_MAX_THREADS_ = 60;
var POINT_ALARM_KINDS_ = {'起床': 'wake', '重要': 'important', '通知': 'notice', '無料キャンセル期限': 'deadline'};
var POINT_ALARM_SOUND_KINDS_ = {wake: true, important: true, unknown: true};
var POINT_ALARM_ACK_LABELS_ = {wake: '起床', important: '重要'};
var POINT_ALARM_MAX_AHEAD_MS_ = 45 * 24 * 60 * 60 * 1000;
var POINT_ALARM_APP_CAN_RING_ = false;

function pointAlarmKindOf_(text) {
  var token = String(text || '').normalize('NFKC').trim().split(/\s+/)[0] || '';
  return POINT_ALARM_KINDS_.hasOwnProperty(token) ? POINT_ALARM_KINDS_[token] : null;
}

function pointAlarmResolve_(arrivalSide, departureSide) {
  var a = pointAlarmKindOf_(arrivalSide), d = pointAlarmKindOf_(departureSide);
  if (a === 'wake' || d === 'wake') return 'wake';
  if (a === 'important' || d === 'important') return 'important';
  if (a) return a;
  if (d) return d;
  if (/^HOTEL(\s|$)/i.test(String(departureSide || '').trim())) return 'deadline';
  return 'unknown';
}

/** Call from doPost right after the token check. Never throws: the feed must not depend on it. */
function pointAlarmHandleRequest_(request) {
  POINT_ALARM_APP_CAN_RING_ = false;
  try {
    var capabilities = request && request.capabilities;
    POINT_ALARM_APP_CAN_RING_ = Array.isArray(capabilities) && capabilities.indexOf(POINT_ALARM_CAPABILITY_) >= 0;
    if (POINT_ALARM_APP_CAN_RING_) pointAlarmSendAcks_(request.ack);
  } catch (error) {
    console.error('point alarm request handling failed:', String(error).slice(0, 100));
  }
}

function pointAlarmSendAcks_(list) {
  var acks = Array.isArray(list) ? list.slice(0, 10) : [];
  if (!acks.length) return;
  var now = Date.now();
  var props = PropertiesService.getScriptProperties();
  var sent = {};
  try { sent = JSON.parse(props.getProperty('POINT_ALARM_ACKS') || '{}') || {}; } catch (error) { sent = {}; }
  Object.keys(sent).forEach(function (key) { if (!(sent[key] > now - 7 * 24 * 60 * 60 * 1000)) delete sent[key]; });
  var me = Session.getEffectiveUser().getEmail();
  acks.forEach(function (ack) {
    var kind = ack && String(ack.kind);
    var ringMs = Number(ack && ack.ring_ms);
    if (!POINT_ALARM_ACK_LABELS_.hasOwnProperty(kind) || !isFinite(ringMs)) return;
    if (ringMs < now - 60 * 60 * 1000 || ringMs > now + POINT_ALARM_MAX_AHEAD_MS_) return;
    var key = kind + '|' + ringMs;
    if (sent[key]) return;
    var when = Utilities.formatDate(new Date(ringMs), 'Asia/Tokyo', 'yyyy/MM/dd HH:mm');
    GmailApp.sendEmail(me, POINT_ALARM_ACK_TAG_ + ' ' + POINT_ALARM_ACK_LABELS_[kind] + ' ' + when + ' (音あり・登録済み)',
      'Galaxy Alarm が次のアラームを音ありで登録済みです（OSに予約済み）。\n' +
      '種別: ' + POINT_ALARM_ACK_LABELS_[kind] + '\n鳴る時刻: ' + when + ' JST');
    sent[key] = ringMs;
  });
  props.setProperty('POINT_ALARM_ACKS', JSON.stringify(sent));
}

function findHotelDeadlineAlarms_() {
  var now = Date.now();
  var found = {};
  var withheld = 0;
  var threads = GmailApp.search(
    'from:me to:me subject:"' + POINT_ALARM_TAG_ + '" newer_than:' + POINT_ALARM_LOOKBACK_ + ' -in:trash',
    0, POINT_ALARM_MAX_THREADS_
  );
  threads.forEach(function (thread) {
    thread.getMessages().forEach(function (message) {
      // Same-subject self mails share a thread, and a trashed message stays in getMessages().
      if (message.isInTrash()) return;
      var subject = message.getSubject();
      // Legacy exclusion kept from v5: one retired test mail.
      if (subject.indexOf(POINT_ALARM_TAG_) < 0 || subject.indexOf('2026/11/12') >= 0) return;
      var body = message.getPlainBody();
      var date = body.match(/乗車日\s*[：:]\s*(\d{4})\/(\d{1,2})\/(\d{1,2})/);
      var route = body.match(/時間および区間\s*[：:]\s*(\d{1,2}):(\d{2})\s+([^\r\n]*?)[→➡]\s*(\d{1,2}):(\d{2})\s+([^\r\n]+)/);
      if (!date || !route) return;

      var year = Number(date[1]), month = Number(date[2]), day = Number(date[3]);
      var hour = Number(route[4]), minute = Number(route[5]);
      if (month < 1 || month > 12 || day < 1 || day > 31 || hour > 23 || minute > 59) return;
      var arrivalMs = Date.UTC(year, month - 1, day, hour - 9, minute);
      var jst = new Date(arrivalMs + 9 * 60 * 60 * 1000);
      if (jst.getUTCFullYear() !== year || jst.getUTCMonth() + 1 !== month || jst.getUTCDate() !== day) return;
      if (arrivalMs <= now || arrivalMs > now + POINT_ALARM_MAX_AHEAD_MS_) return;

      var departureText = String(route[3]).trim().slice(0, 24);
      var kind = pointAlarmResolve_(route[6], departureText);
      // Fail closed: an app that cannot ring must never receive a wake-up it would register silently.
      if (POINT_ALARM_SOUND_KINDS_[kind] && !POINT_ALARM_APP_CAN_RING_) { withheld++; return; }

      found[kind + '|' + arrivalMs] = {
        arrival_ms: arrivalMs,
        departure_ms: arrivalMs,
        departure_station: departureText || 'ALARM',
        // Fixed text keeps apps without `kind` support on the old, silent deadline behaviour.
        station: '無料キャンセル期限',
        kind: kind,
      };
    });
  });
  if (withheld) console.warn('point alarm: withheld ' + withheld + ' audible entr' + (withheld === 1 ? 'y' : 'ies') + ' (app lacks ' + POINT_ALARM_CAPABILITY_ + ')');
  return Object.keys(found).map(function (key) { return found[key]; })
    .sort(function (a, b) { return a.arrival_ms - b.arrival_ms; })
    .slice(0, 30);
}
