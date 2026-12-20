# Galaxy Alarm: weekend battery protection (option B)

The charging night starts at 18:00 on the phone's local clock and continues past midnight. Only Friday and Saturday can request Basic, and only when the next day has an outing already present in the phone's calendar (a visible calendar, a nonempty event location, not a declined invitation, and not a holiday or birthday feed). A Friday outing exception does not carry into Saturday night unless Sunday also qualifies. Missing calendar permission/data never authorizes Basic. Sunday at 18:00 requests Maximum regardless of calendar permission or the previous notification. The last accepted post is remembered to avoid duplicate signals; this is not proof that Samsung executed a routine.

## Set up on the Galaxy once

1. In Samsung **設定 → バッテリー → バッテリーを保護**, select **最大** and set the limit to **90%**. This setting belongs to the phone. Samsung lists adjustable Maximum limits on One UI 7 and newer: [Samsung support](https://www.samsung.com/jp/support/galaxy-battery/battery-protection-tips/).
2. Allow Galaxy Alarm notifications, including its silent **充電モードの合図（サイレント）** category. Allow Calendar if you want the Friday/Saturday outing exception.
3. In **モードとルーチン**, if your One UI exposes notification reception and battery-protection actions, create two routines: Galaxy Alarm notification containing `#FULL100` → **基本**; Galaxy Alarm notification containing `#PROTECT` → **最大**. Turn off automatic action reversal for both if offered. Otherwise dismissal of the short-lived notification can undo the setting.
4. If the notification condition is absent, this app cannot turn the setting on or off. An optional Galaxy-native Sunday time condition can provide the **最大** reset on devices that offer the battery-protection action. It does not implement the calendar-based exception.

The app uses no Samsung-private settings API and performs no network request to make this decision. The boundary alarm is inexact, so device power limits can delay the notification. After reboot, background recovery resumes at first unlock; reopening the app also checks immediately. A force-stopped app cannot receive alarms until the user opens it again. Samsung's routine and the actual 90% limit must be checked on the Galaxy.
