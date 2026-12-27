# CODEX_STATE

Status: blocked
Goal: 最新Galaxy Alarmの信頼性を検証し、状態を実装/PC検証/実機検証に分けて維持する。

## Done
- 現行main a771b0d / v2.2.14 / versionCode69 / SDK36を確認。古いhandoffを歴史資料として明示し最新状態への導線を追加。
- SDK36・JDK17・Gradle8.11.1でローカルunit/lint/debug APK検証を完了。

## Current
- 最新のタイマー終了音fade-in実装を含む現行Androidソースはビルド・lint・単体テスト正常。今回runtime変更なし。

## Next
- READMEのGalaxy手動テストを実機で実施: 鳴動/停止/スヌーズ、Doze、再起動PIN前、権限失効/復帰、更新後の予約保持、同時刻複数件。
- 実機結果が出るまでblockedを維持する。6月handoffの未実装リストをそのまま現在のタスクとみなさない。

## Blockers
- Galaxy実機/Android emulatorが未接続。PCユニットテストだけで鳴動品質を証明できない。

## Verification
- ./gradlew testDebugUnitTest lintDebug assembleDebug (SDK36/JDK17): passed
- JUnit 39/39 passed、lintDebug successful、debug APK生成
- git diff --check: passed

## 2026-10-04 更新
- v2.2.16 / versionCode 71: 残り時間の毎秒更新・画面復帰時の再計算、予約行とrequestCodeのトランザクション化を実装。
- JUnit 43/43成功（Room DBの同時予約・途中失敗時のロールバックを含む）、lintDebug・release lint・署名済みrelease APKビルド成功。
- 鳴動全体の保証・実機検証は未完了。再生共有、タイマーの音への復帰、OS予約確認の限界等は ALARM_RELIABILITY_REVIEW.md に記載。
- 配布先: https://github.com/masakasakasama/Alarm/releases

## 2026-10-13 更新
- v2.2.17 / versionCode 72: アラーム画面の戻る操作を、全停止から画面を閉じるだけの処理に変更。
- ロック解除だけの停止原因は未確定。Activityの一時停止・再表示・再作成・電源キーで鳴動状態を保持し、音量キーで明示的に停止できることをRobolectricで検証。
- 停止ログに操作種別を追加。実機のイベントログで停止ボタン・音量キー・通知・自動停止を切り分けられる。
- 予備発火でServiceの再配信設定を無効化しないよう、START_REDELIVER_INTENTを維持する修正を追加。OSによる終了後の復旧経路を保持する。
- ActivityとServiceの回帰テストを追加。Galaxyの実際のロック・認証解除と音の継続は未検証。
- PC単体テスト49/49成功。ロック解除だけで止まるという報告は実機ログによる追加確認が必要。

Updated at: 2026-10-13

## v2.2.18: 最新版でも画面ロックで停止するとの追加報告への対応
- 前回の修正で実機症状が解消したとは扱わない。ユーザーは最新版での発生を確認している。
- MediaPlayerのPARTIAL_WAKE_LOCK、予期しない一時停止の検知と再開、停止時の確実な解放、フェード更新のメインスレッド化を追加。
- ServiceのCPU保持を61分に更新・追加発火時に延長する。再開実行を画面ON/OFFとともにイベントログに記録する。
- 回帰テストはPC上での状態注入。実機の停止原因の確定・ロック時の音の継続確認は未完了。
- 最新ソースのPC単体テスト54/54・lintDebug成功。公開APKはGitHub Actionsでテスト・releaseビルドを行ったものを使用する。

## 2026-10-14: v2.2.19 グループの並べ替え
- グループ画面に上へ・下へ移動ボタンを追加。既存sortOrderをDBトランザクションで更新し、アプリ再起動後も表示順を維持する。
- 連続移動は最新DB順を使用。同順位・削除後の欠番を整理し、新規グループを末尾に追加する。名前変更が古い順番を上書きしないよう修正。
- グループなし・アラームのON/OFF・既存予約は維持する。順番はアラーム画面とグループ選択にも反映される。
- SDK36/JDK17でPC単体テスト58/58・lintDebug成功。並べ替えの4件の回帰テストを追加。実機での操作確認は未実施。

## 2026-12-22: v2.2.50 タイマー音の復帰
- タイマー鳴動中に通常アラームが重なり、アラームだけが自動停止・スヌーズされると、タイマーの表示が残ったまま音とバイブが戻らない問題を修正（ALARM_RELIABILITY_REVIEW.md の課題2）。
- AlarmServiceが鳴動ごとに再生設定を保持し、上の鳴動が止まったら残った鳴動をその設定で再開する。設定もDBのアラームも見つからない場合は、無音にせず既定音とバイブで鳴らす。
- 回帰テスト OverlappingRingTest を追加。Galaxy実機での鳴動確認は未実施。

## 2026-12-24: v2.2.51 ロック画面ウィジェット
- Galaxy標準のロック画面ウィジェット選択に出すため、One UI専用カテゴリ(0x2000)とSamsung独自属性を持つ1x1/2x1のウィジェットを追加。従来のkeyguard宣言だけでは標準の選択画面に出ない。
- 属性はSamsung非公開。targetHost=2(lockAndAod)は推定値で、S26 Ultra実機での表示確認は未実施。
- 保険として、次のアラームをロック画面の通知に出す設定を追加（初期値OFF、音・振動なし）。
- 日付の変わり目にも表示を更新し、「明日」の表示が残らないようにした。

## 2026-12-24: v2.2.52 ウィジェット同期の確実化・ドイツ時刻
- ウィジェットはアラーム・グループ・予約のDB変更を監視して更新する。変更側が`refresh()`を呼ばなくても追従する。
- 更新は直列化し、OSの予約が無いものは表示しない（アプリ内の「次のアラーム」と同じ判定）。
- 再起動・更新・時刻変更・3時間ごとの点検でも、完了を待って更新する。
- ホームの時計カード上部にドイツ時刻を1行表示（Europe/Berlin、夏時間対応）。

## 2026-12-25: 手動OFFを自動同期が上書きする不具合の修正（v2.2.53 / versionCode 108）
- 原因: ロマンスカー/起床の同期が、OFFや削除された単発アラームをメールの登録どおりに再ON・再作成していた。
- 手動OFF・削除・グループOFFを「その回の日時」つきで記録し(`ManualOffStore`)、同期は予約せず飛ばす。手動ON・保存・グループONで解除。
- 同期中は利用者の操作を待たせる。同期は`*ByAutomation`を使うこと（利用者向けの操作を呼ぶとデッドロックする）。
- OS予約の取消とDBのOFF/削除を同じスケジューラロック内にした。
- 更新前にOFFにした回は記録がないので、更新後にもう一度OFFにする必要がある。

## 2026-12-26: 編集画面で「音あり/音なし」を切り替えられない不具合の修正（v2.2.54 / versionCode 109）
- 原因: 既存アラームでは「音なし」、音無しグループでは「音あり」のチップが`enabled=false`だった(#51/#52の仕様)。音はグループで決まる。
- 両方タップ可能にした。音なしは確認して「音無し」グループへ、音ありは直前のグループへ戻すかグループを選ぶ。
- 同期が登録したアラームの時刻や音を変えて保存すると、同期の管理から外し、その回を元の時刻・鳴り方で再登録しない。予約取消やメール削除では消えなくなる。
- 未対応: 音を変えずにグループだけ・曜日だけを変えた同期アラームは従来どおり。
- 画面テスト(`SoundModeSelectorTest`)はSDK 34で動かす。他のテストと共有するSDK 28の環境ではComposeがidleにならない。

## 2026-12-27: 挙動を変えないリファクタリング（v2.2.55 / versionCode 110）
- 同期: 約340行の1関数を分割。入口=`RomancecarAlarmImporter`、保存=`RomancecarSyncStore`、規則=`RomancecarSlotRules`、状態=`RomancecarSyncState`、工程=`Romancecar{SilentSlot,SoundPoint}Sync`と`RomancecarWithdrawal`。処理順と保存のタイミングは変更なし。
- 同期Workerは通信(`RomancecarFeedClient`)・解析(`RomancecarFeed`)・設定(`RomancecarDirectSyncSettings`)に分割。
- リポジトリ: `AlarmBackupJson`、`ImagePresets`、`ImportedSlotMaintenance`、`AlarmItemRules`を分離。ロックは`AlarmRepository`が持つ。
- 未使用コードを削除。画面の独立部品を別ファイルへ移動。バックアップとプリセットの固定テストを追加。
- 対象外: `AlarmService`(鳴動の中核。実機なしで触らない)、設定・編集画面の本体の分解。
- 公開時の初回mainビルドは、Maven Centralの429で依存の取得に失敗した(コードは同じ版がブランチCIで成功)。再実行権限がないため、この追記コミットで再ビルドした。
