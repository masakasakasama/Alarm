/**
 * Self-addressed point alarms for Galaxy Alarm (Apps Script v9). Needs the Galaxy Alarm build 2.2.45+ for
 * delete confirmations; 2.2.42-2.2.44 keep working (they simply do not confirm deletions).
 *
 * PASTE (the deployed project has one file, 「コード」):
 *   Delete everything in 「コード」, then paste integrations/romancecar_direct.gs followed by THIS file.
 *   doPost in romancecar_direct.gs calls pointAlarmHandleRequest_ and pointAlarmFeed_ itself; nothing to edit.
 *   Deploy -> Manage deployments -> edit -> Version: New version (keeps the /exec URL). No new permission.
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
 * FAIL CLOSED: a request that does not declare capability "point-kinds-1" (older app) receives NO audible
 * entries. A silent substitute for a wake-up is never produced.
 *
 * CONFIRMATION: when the app has armed an audible alarm it reports it; this script then mails you
 *   Subject: [ALARM-ACK] 起床 2026/12/05 09:30 (音あり・登録済み)
 * Absence of that mail means the alarm is NOT confirmed. The ack mail never carries the point tag.
 *
 * DELETE (v9): a self mail tagged [ALARM-DELETE] cancels a registration. It never creates an alarm.
 *   Subject: [ALARM-DELETE] HOTEL TOHKAI 12/14 無料キャンセル期限
 *   Body:    the SAME two lines as the registration mail (copy them; the date is the day it rings):
 *            乗車日：2026/12/13
 *            時間および区間：23:33 HOTEL TOHKAI 12/14 → 23:33 予約確認できず
 *   - It removes every registration mail OLDER than it with the same written time, the same purpose and the
 *     same label (departure side; or text in the registration subject). An empty label or "*" removes all
 *     registrations of that purpose at that time. No purpose word (and no HOTEL label) = every purpose.
 *   - A registration mail sent AFTER the delete mail wins again (re-booking works without trashing).
 *   - The app is told to switch the alarm off at once, even if the registration mail was already trashed,
 *     and reports back; this script then mails
 *       [ALARM-ACK] 削除 無料キャンセル期限 2026/12/14 23:30 (解除済み)
 *     or a "(未解除・…)" variant that says why. No such mail = not confirmed.
 *   - If nothing was armed AND no registration mail (trash included) ever had that time and purpose, the
 *     mail says "(要確認・一致する登録メールなし)" instead of a success: usually the delete mail carries the
 *     ring time (23:30) instead of the written time (23:33).
 *   - A delete mail whose body cannot be read is answered with "[ALARM-ACK] 削除メールを読めません".
 *   - Keep the delete mail (do not trash it) until the time has passed.
 *   - The subject must NOT contain [HOTEL-DEADLINE-ALARM] (v8 and older would register it as an alarm).
 */
var POINT_ALARM_TAG_ = '[HOTEL-DEADLINE-ALARM]';
var POINT_ALARM_DELETE_TAG_ = '[ALARM-DELETE]';
var POINT_ALARM_ACK_TAG_ = '[ALARM-ACK]';
var POINT_ALARM_CAPABILITY_ = 'point-kinds-1';
var POINT_ALARM_DELETE_CAPABILITY_ = 'alarm-delete-1';
var POINT_ALARM_LOOKBACK_ = '46d'; // must cover the 45-day look-ahead below, or old mails would drop silently
var POINT_ALARM_MAX_THREADS_ = 60;
var POINT_ALARM_KINDS_ = {'起床': 'wake', '重要': 'important', '通知': 'notice', '無料キャンセル期限': 'deadline'};
var POINT_ALARM_SOUND_KINDS_ = {wake: true, important: true, unknown: true};
var POINT_ALARM_ACK_LABELS_ = {wake: '起床', important: '重要'};
var POINT_ALARM_KIND_LABELS_ = {
  wake: '起床', important: '重要', notice: '通知', deadline: '無料キャンセル期限', any: '全種別',
};
var POINT_ALARM_DELETE_RESULTS_ = {
  disabled: ['解除済み', 'Galaxy Alarm が該当アラームをOFFにしました（OSの予約も取り消し済み）。この時刻には鳴りません。'],
  absent: ['解除済み・未登録だった', 'Galaxy Alarm にこの時刻のアラームはありませんでした。フィードからも外したので、今後も登録されません。'],
  kept: ['未解除・同時刻の登録が有効', 'この時刻の登録メールがまだ有効です（ラベルや目的が一致しない、または削除メールより新しい登録メール）。登録メールを確認してください。'],
  shared: ['未解除・別のアラームと共有', '同じ時刻・同じグループの別の予定（ロマンスカー等）が同じアラームを使っているため、OFFにしていません。'],
  manual: ['未解除・手動アラーム', '同じ時刻に名前付きの手動アラームがあるため、アプリは触っていません。不要なら本人がOFFにしてください。'],
  // Not reported by the app: "absent" for a time no registration mail (not even a trashed one) ever had.
  unmatched: ['要確認・一致する登録メールなし', 'この時刻・目的の登録メールが見つかりません（ゴミ箱を含む）。アプリにもこの時刻のアラームはありません。削除メールの時刻が登録メールと違う可能性があります。アプリに表示される時刻は、メールに書いた時刻の3分前です。登録メールの2行をそのままコピーして送り直してください。'],
};
var POINT_ALARM_MAX_AHEAD_MS_ = 45 * 24 * 60 * 60 * 1000;
var POINT_ALARM_APP_CAN_RING_ = false;
var POINT_ALARM_APP_CAN_DELETE_ = false;
var POINT_ALARM_DELETIONS_CACHE_ = null;
var POINT_ALARM_EVER_REGISTERED_CACHE_ = null;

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

function pointAlarmNorm_(text) {
  return String(text || '').normalize('NFKC').replace(/\s+/g, ' ').trim().toUpperCase();
}

/** The two body lines, as v8 read them. null = not readable or not a real date. */
function pointAlarmParseBody_(body) {
  var date = body.match(/乗車日\s*[：:]\s*(\d{4})\/(\d{1,2})\/(\d{1,2})/);
  var route = body.match(/時間および区間\s*[：:]\s*(\d{1,2}):(\d{2})\s+([^\r\n]*?)[→➡]\s*(\d{1,2}):(\d{2})\s+([^\r\n]+)/);
  if (!date || !route) return null;
  var year = Number(date[1]), month = Number(date[2]), day = Number(date[3]);
  var hour = Number(route[4]), minute = Number(route[5]);
  if (month < 1 || month > 12 || day < 1 || day > 31 || hour > 23 || minute > 59) return null;
  var arrivalMs = Date.UTC(year, month - 1, day, hour - 9, minute);
  var jst = new Date(arrivalMs + 9 * 60 * 60 * 1000);
  if (jst.getUTCFullYear() !== year || jst.getUTCMonth() + 1 !== month || jst.getUTCDate() !== day) return null;
  var departureText = String(route[3]).trim().slice(0, 24);
  return {arrivalMs: arrivalMs, departureText: departureText, kind: pointAlarmResolve_(route[6], departureText)};
}

/** Every non-trashed message of the threads a tag search returns, whose own subject has the tag. */
function pointAlarmMessages_(tag) {
  var out = [];
  GmailApp.search('from:me to:me subject:"' + tag + '" newer_than:' + POINT_ALARM_LOOKBACK_ + ' -in:trash',
    0, POINT_ALARM_MAX_THREADS_).forEach(function (thread) {
    thread.getMessages().forEach(function (message) {
      // Same-subject self mails share a thread, and a trashed message stays in getMessages().
      if (message.isInTrash()) return;
      if (message.getSubject().indexOf(tag) < 0) return;
      out.push(message);
    });
  });
  return out;
}

/** {arrivalMs, kind} of every registration mail in the lookback, trashed ones included. Read at most once. */
function pointAlarmEverRegistered_() {
  if (POINT_ALARM_EVER_REGISTERED_CACHE_) return POINT_ALARM_EVER_REGISTERED_CACHE_;
  var out = [];
  GmailApp.search('from:me to:me subject:"' + POINT_ALARM_TAG_ + '" newer_than:' + POINT_ALARM_LOOKBACK_ + ' in:anywhere',
    0, POINT_ALARM_MAX_THREADS_).forEach(function (thread) {
    thread.getMessages().forEach(function (message) {
      var subject = message.getSubject();
      if (subject.indexOf(POINT_ALARM_TAG_) < 0 || subject.indexOf(POINT_ALARM_DELETE_TAG_) >= 0) return;
      var parsed = pointAlarmParseBody_(message.getPlainBody());
      if (parsed) out.push({arrivalMs: parsed.arrivalMs, kind: parsed.kind});
    });
  });
  POINT_ALARM_EVER_REGISTERED_CACHE_ = out;
  return out;
}

/** Delete mails, read once per request. {valid: [...], invalid: [{id, subject}]} */
function pointAlarmDeletions_() {
  if (POINT_ALARM_DELETIONS_CACHE_) return POINT_ALARM_DELETIONS_CACHE_;
  var now = Date.now();
  var result = {valid: [], invalid: []};
  pointAlarmMessages_(POINT_ALARM_DELETE_TAG_).forEach(function (message) {
    var parsed = pointAlarmParseBody_(message.getPlainBody());
    if (!parsed) { result.invalid.push({id: message.getId(), subject: message.getSubject()}); return; }
    if (parsed.arrivalMs <= now || parsed.arrivalMs > now + POINT_ALARM_MAX_AHEAD_MS_) return;
    var label = parsed.departureText;
    // A bare purpose word or "*" on the label side names no particular registration.
    var labelKey = (label === '*' || pointAlarmKindOf_(label)) ? '' : pointAlarmNorm_(label);
    result.valid.push({
      arrivalMs: parsed.arrivalMs,
      kind: parsed.kind === 'unknown' ? 'any' : parsed.kind,
      labelKey: labelKey,
      dateMs: message.getDate().getTime(),
    });
  });
  POINT_ALARM_DELETIONS_CACHE_ = result;
  return result;
}

function pointAlarmDeletes_(deletion, registration) {
  if (deletion.arrivalMs !== registration.arrivalMs) return false;
  if (deletion.kind !== 'any' && deletion.kind !== registration.kind) return false;
  if (registration.dateMs > deletion.dateMs) return false; // a newer registration wins
  return !deletion.labelKey || deletion.labelKey === registration.labelKey ||
    registration.subjectKey.indexOf(deletion.labelKey) >= 0;
}

/** Called by doPost right after the token check. Never throws: the feed must not depend on it. */
function pointAlarmHandleRequest_(request) {
  POINT_ALARM_APP_CAN_RING_ = false;
  POINT_ALARM_APP_CAN_DELETE_ = false;
  POINT_ALARM_DELETIONS_CACHE_ = null;
  POINT_ALARM_EVER_REGISTERED_CACHE_ = null;
  try {
    var capabilities = request && request.capabilities;
    var declared = function (name) { return Array.isArray(capabilities) && capabilities.indexOf(name) >= 0; };
    POINT_ALARM_APP_CAN_RING_ = declared(POINT_ALARM_CAPABILITY_);
    POINT_ALARM_APP_CAN_DELETE_ = declared(POINT_ALARM_DELETE_CAPABILITY_);
    if (POINT_ALARM_APP_CAN_RING_) pointAlarmSendAcks_(request.ack);
    if (POINT_ALARM_APP_CAN_DELETE_) pointAlarmSendDeleteAcks_(request.delete_ack);
    pointAlarmSendUnreadableNotices_();
  } catch (error) {
    console.error('point alarm request handling failed:', String(error).slice(0, 100));
  }
}

function pointAlarmSentLog_() {
  var props = PropertiesService.getScriptProperties();
  var sent = {};
  try { sent = JSON.parse(props.getProperty('POINT_ALARM_ACKS') || '{}') || {}; } catch (error) { sent = {}; }
  var now = Date.now();
  Object.keys(sent).forEach(function (key) { if (!(sent[key] > now - 7 * 24 * 60 * 60 * 1000)) delete sent[key]; });
  return {sent: sent, save: function () { props.setProperty('POINT_ALARM_ACKS', JSON.stringify(sent)); }};
}

function pointAlarmSendAcks_(list) {
  var acks = Array.isArray(list) ? list.slice(0, 10) : [];
  if (!acks.length) return;
  var now = Date.now();
  var log = pointAlarmSentLog_();
  var me = Session.getEffectiveUser().getEmail();
  acks.forEach(function (ack) {
    var kind = ack && String(ack.kind);
    var ringMs = Number(ack && ack.ring_ms);
    if (!POINT_ALARM_ACK_LABELS_.hasOwnProperty(kind) || !isFinite(ringMs)) return;
    if (ringMs < now - 60 * 60 * 1000 || ringMs > now + POINT_ALARM_MAX_AHEAD_MS_) return;
    var key = kind + '|' + ringMs;
    if (log.sent[key]) return;
    var when = Utilities.formatDate(new Date(ringMs), 'Asia/Tokyo', 'yyyy/MM/dd HH:mm');
    GmailApp.sendEmail(me, POINT_ALARM_ACK_TAG_ + ' ' + POINT_ALARM_ACK_LABELS_[kind] + ' ' + when + ' (音あり・登録済み)',
      'Galaxy Alarm が次のアラームを音ありで登録済みです（OSに予約済み）。\n' +
      '種別: ' + POINT_ALARM_ACK_LABELS_[kind] + '\n鳴る時刻: ' + when + ' JST');
    log.sent[key] = ringMs;
  });
  log.save();
}

/** One mail per deletion once it is cleared; one per other state, so a change of state is reported. */
function pointAlarmSendDeleteAcks_(list) {
  var acks = Array.isArray(list) ? list.slice(0, 30) : [];
  if (!acks.length) return;
  var now = Date.now();
  var log = pointAlarmSentLog_();
  var me = Session.getEffectiveUser().getEmail();
  acks.forEach(function (ack) {
    var kind = ack && String(ack.kind);
    var result = ack && String(ack.result);
    var atMs = Number(ack && ack.at_ms);
    if (!POINT_ALARM_KIND_LABELS_.hasOwnProperty(kind) || !POINT_ALARM_DELETE_RESULTS_.hasOwnProperty(result)) return;
    if (!isFinite(atMs) || atMs < now - 60 * 60 * 1000 || atMs > now + POINT_ALARM_MAX_AHEAD_MS_) return;
    if (result === 'unmatched') return; // only this script decides that
    var cleared = result === 'disabled' || result === 'absent';
    var key = 'del|' + kind + '|' + atMs + '|' + (cleared ? 'cleared' : result);
    if (log.sent[key]) return;
    var sameKind = function (registration) { return kind === 'any' || registration.kind === kind; };
    var hint = '';
    // "Nothing was armed" is only a success if this time was ever registered; a wrong time (23:30 written for
    // a 23:33 registration) would otherwise read as cleared while the real alarm stays.
    if (result === 'absent' && !pointAlarmEverRegistered_().some(function (registration) {
      return registration.arrivalMs === atMs && sameKind(registration);
    })) {
      result = 'unmatched';
      var near = pointAlarmEverRegistered_().filter(function (registration) {
        // ±36 h also catches a wrong date (the deadline check runs the evening BEFORE the night it names).
        return sameKind(registration) && registration.arrivalMs !== atMs && Math.abs(registration.arrivalMs - atMs) <= 36 * 60 * 60 * 1000;
      }).map(function (registration) {
        return Utilities.formatDate(new Date(registration.arrivalMs), 'Asia/Tokyo', 'yyyy/MM/dd HH:mm');
      });
      if (near.length) hint = '\n近い時刻の登録メール（書いた時刻）: ' + near.filter(function (v, i, a) { return a.indexOf(v) === i; }).join(', ');
    }
    var ringAt = Utilities.formatDate(new Date(atMs - 3 * 60 * 1000), 'Asia/Tokyo', 'yyyy/MM/dd HH:mm');
    var written = Utilities.formatDate(new Date(atMs), 'Asia/Tokyo', 'HH:mm');
    var text = POINT_ALARM_DELETE_RESULTS_[result];
    GmailApp.sendEmail(me, POINT_ALARM_ACK_TAG_ + ' 削除 ' + POINT_ALARM_KIND_LABELS_[kind] + ' ' + ringAt + ' (' + text[0] + ')',
      text[1] + '\n種別: ' + POINT_ALARM_KIND_LABELS_[kind] + '\n鳴る予定だった時刻: ' + ringAt +
      ' JST（メールに書いた時刻 ' + written + '）' + hint);
    log.sent[key] = atMs;
  });
  log.save();
}

/** A delete mail that cannot be read must not fail silently: say so once per mail. */
function pointAlarmSendUnreadableNotices_() {
  var invalid = pointAlarmDeletions_().invalid;
  if (!invalid.length) return;
  var log = pointAlarmSentLog_();
  var me = null;
  invalid.slice(0, 5).forEach(function (mail) {
    var key = 'badDel|' + mail.id;
    if (log.sent[key]) return;
    me = me || Session.getEffectiveUser().getEmail();
    // The original subject is quoted without its tag so this notice is never read as a delete mail.
    var quoted = String(mail.subject).split(POINT_ALARM_DELETE_TAG_).join('').split(POINT_ALARM_TAG_).join('').trim();
    GmailApp.sendEmail(me, POINT_ALARM_ACK_TAG_ + ' 削除メールを読めません (未処理)',
      '次の削除メールは本文を読めなかったため、何も削除していません。\n件名: ' + quoted.slice(0, 120) + '\n\n' +
      '本文には登録メールと同じ2行をそのままコピーしてください:\n乗車日：2026/12/13\n時間および区間：23:33 HOTEL TOHKAI 12/14 → 23:33 予約確認できず');
    log.sent[key] = Date.now() + 40 * 24 * 60 * 60 * 1000;
  });
  log.save();
}

/** Point alarms and deletions for the feed: {bookings: [...], deletions: [{kind, at_ms}]}. */
function pointAlarmFeed_() {
  var now = Date.now();
  var found = {};
  var withheld = 0, removed = 0;
  var deletions = pointAlarmDeletions_().valid;
  pointAlarmMessages_(POINT_ALARM_TAG_).forEach(function (message) {
    var subject = message.getSubject();
    // A delete or ack mail is never a registration, whatever else its subject says.
    if (subject.indexOf(POINT_ALARM_DELETE_TAG_) >= 0 || subject.indexOf(POINT_ALARM_ACK_TAG_) >= 0) return;
    // Legacy exclusion kept from v5: one retired test mail.
    if (subject.indexOf('2026/11/12') >= 0) return;
    var parsed = pointAlarmParseBody_(message.getPlainBody());
    if (!parsed) return;
    if (parsed.arrivalMs <= now || parsed.arrivalMs > now + POINT_ALARM_MAX_AHEAD_MS_) return;
    var registration = {
      arrivalMs: parsed.arrivalMs, kind: parsed.kind, dateMs: message.getDate().getTime(),
      labelKey: pointAlarmNorm_(parsed.departureText), subjectKey: pointAlarmNorm_(subject),
    };
    if (deletions.some(function (deletion) { return pointAlarmDeletes_(deletion, registration); })) { removed++; return; }
    // Fail closed: an app that cannot ring must never receive a wake-up it would register silently.
    if (POINT_ALARM_SOUND_KINDS_[parsed.kind] && !POINT_ALARM_APP_CAN_RING_) { withheld++; return; }

    found[parsed.kind + '|' + parsed.arrivalMs] = {
      arrival_ms: parsed.arrivalMs,
      departure_ms: parsed.arrivalMs,
      departure_station: parsed.departureText || 'ALARM',
      // Fixed text keeps apps without `kind` support on the old, silent deadline behaviour.
      station: '無料キャンセル期限',
      kind: parsed.kind,
    };
  });
  if (withheld) console.warn('point alarm: withheld ' + withheld + ' audible entr' + (withheld === 1 ? 'y' : 'ies') + ' (app lacks ' + POINT_ALARM_CAPABILITY_ + ')');
  if (removed) console.log('point alarm: ' + removed + ' registration(s) removed by delete mails');
  var orders = {};
  deletions.forEach(function (deletion) { orders[deletion.kind + '|' + deletion.arrivalMs] = {kind: deletion.kind, at_ms: deletion.arrivalMs}; });
  return {
    bookings: Object.keys(found).map(function (key) { return found[key]; })
      .sort(function (a, b) { return a.arrival_ms - b.arrival_ms; })
      .slice(0, 30),
    deletions: Object.keys(orders).map(function (key) { return orders[key]; })
      .sort(function (a, b) { return a.at_ms - b.at_ms; })
      .slice(0, 30),
  };
}

/** Kept for v8-style doPost bodies: registrations only. */
function findHotelDeadlineAlarms_() {
  return pointAlarmFeed_().bookings;
}
