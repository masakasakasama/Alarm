package com.galaxyalarm.ui.settings

import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.galaxyalarm.BuildConfig
import com.galaxyalarm.R
import com.galaxyalarm.automation.RomancecarAutomation
import com.galaxyalarm.automation.RomancecarDirectSyncSettings
import com.galaxyalarm.automation.RomancecarDirectSyncWorker
import com.galaxyalarm.backup.GitHubBackupClient
import com.galaxyalarm.backup.GitHubBackupSettings
import com.galaxyalarm.backup.GitHubBackupStore
import com.galaxyalarm.prefs.GlobalAlarmPrefs
import com.galaxyalarm.ui.MainViewModel
import com.galaxyalarm.ui.SystemSettings
import com.galaxyalarm.ui.components.SectionCard
import com.galaxyalarm.ui.theme.ToolHeading
import com.galaxyalarm.ui.theme.alarmSwitchColors
import com.galaxyalarm.update.UpdateChecker
import com.galaxyalarm.widget.NextAlarmWidgetProvider
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(vm: MainViewModel, onOpenLog: () -> Unit, onOpenReliability: () -> Unit = {}, onOpenWorldClock: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backupStore = remember { GitHubBackupStore(context.applicationContext) }
    val savedBackupSettings = remember { backupStore.load() }
    val globalPrefs = remember { GlobalAlarmPrefs(context.applicationContext) }

    var romanceToken by remember { mutableStateOf(RomancecarAutomation.token(context.applicationContext)) }
    var romanceStatus by remember { mutableStateOf("") }
    var romanceWebAppUrl by remember { mutableStateOf(RomancecarDirectSyncSettings.readUrl(context.applicationContext)) }
    var romanceInstantSyncEnabled by remember { mutableStateOf(RomancecarDirectSyncSettings.isInstantSyncEnabled(context.applicationContext)) }
    var updateText by remember { mutableStateOf("未確認") }
    var releaseUrl by remember { mutableStateOf<String?>(null) }
    var token by remember { mutableStateOf(savedBackupSettings.token) }
    var gistId by remember { mutableStateOf(savedBackupSettings.gistId) }
    var backupText by remember { mutableStateOf("未実行") }
    var fadeInSeconds by remember { mutableIntStateOf(globalPrefs.fadeInSeconds) }
    var fadeInStartVolume by remember { mutableIntStateOf(globalPrefs.fadeInStartVolume) }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ToolHeading("設定", R.drawable.lumen_gear)

        OutlinedButton(onClick = onOpenWorldClock, modifier = Modifier.fillMaxWidth()) {
            Text("世界時計")
        }

        SectionCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("アラーム・タイマー音", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("フェードイン (アラーム・タイマー共通)", modifier = Modifier.weight(1f))
                    Switch(
                        colors = alarmSwitchColors(),
                        checked = fadeInSeconds > 0,
                        onCheckedChange = {
                            fadeInSeconds = if (it) 30 else 0
                            globalPrefs.fadeInSeconds = fadeInSeconds
                        }
                    )
                }
                if (fadeInSeconds > 0) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("フェードイン時間", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = {
                            if (fadeInSeconds > 5) { fadeInSeconds -= 5; globalPrefs.fadeInSeconds = fadeInSeconds }
                        }) { Text("-") }
                        Text("${fadeInSeconds}秒", modifier = Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        OutlinedButton(onClick = {
                            if (fadeInSeconds < 120) { fadeInSeconds += 5; globalPrefs.fadeInSeconds = fadeInSeconds }
                        }) { Text("+") }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("開始音量", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = {
                            val next = (fadeInStartVolume - GlobalAlarmPrefs.FADE_IN_START_VOLUME_STEP)
                                .coerceAtLeast(GlobalAlarmPrefs.MIN_FADE_IN_START_VOLUME)
                            if (next != fadeInStartVolume) {
                                fadeInStartVolume = next
                                globalPrefs.fadeInStartVolume = next
                            }
                        }) { Text("-") }
                        Text("${fadeInStartVolume}%", modifier = Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        OutlinedButton(onClick = {
                            val next = (fadeInStartVolume + GlobalAlarmPrefs.FADE_IN_START_VOLUME_STEP)
                                .coerceAtMost(GlobalAlarmPrefs.MAX_FADE_IN_START_VOLUME)
                            if (next != fadeInStartVolume) {
                                fadeInStartVolume = next
                                globalPrefs.fadeInStartVolume = next
                            }
                        }) { Text("+") }
                    }
                }
            }
        }

        LockScreenCard(globalPrefs)

        // 信頼性チェックは下タブから外したため、設定の最上部から開けるようにする。
        SectionCard(Modifier.fillMaxWidth()) {
            Column {
                Text("信頼性チェック", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "アラームが鳴らない原因(権限・予約欠落など)を点検します。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = onOpenReliability, modifier = Modifier.fillMaxWidth()) {
                    Text("信頼性チェックを開く")
                }
            }
        }

        SectionCard(Modifier.fillMaxWidth()) {
            Column {
                Text("権限とOS設定", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { SystemSettings.openExactAlarmSettings(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("アラームとリマインダー権限")
                }
                OutlinedButton(onClick = { SystemSettings.openNotificationSettings(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("通知設定")
                }
                OutlinedButton(onClick = { SystemSettings.openBatteryOptimizationSettings(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("バッテリー最適化の除外")
                }
                if (SystemSettings.isSamsungDevice()) {
                    Text(
                        "GalaxyではSamsung独自のスリープ制御も確認してください。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Text(
                        "「Galaxy 時計」が一覧に出ない場合は、アプリ情報 > バッテリーが「制限なし」になっていないか確認してください。制限なしの場合、Samsungの追加候補に表示されないことがあり、そのままでOKです。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
                    )
                    OutlinedButton(
                        onClick = { SystemSettings.openAppDetails(context) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Galaxy 時計のアプリ情報を開く")
                    }
                    OutlinedButton(
                        onClick = { SystemSettings.openSamsungNeverSleepingApps(context) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Samsung: スリープ対象外設定")
                    }
                }
            }
        }

        SectionCard(Modifier.fillMaxWidth()) {
            Column {
                Text("スケジュール", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { vm.rescheduleAll() }, modifier = Modifier.fillMaxWidth()) {
                    Text("全アラームを再設定")
                }
                OutlinedButton(onClick = onOpenLog, modifier = Modifier.fillMaxWidth()) {
                    Text("イベントログ")
                }
            }
        }

        SectionCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ロマンスカー乗降アラーム", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "Gmail通知をきっかけに同期し、予約の3分前に音なし・振動ありで登録します。通知が届かない場合も、15分間隔を目安に確認します。省電力中などは同期が遅れる場合があります。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Apps Scriptのスクリプトプロパティ ROMANCECAR_SYNC_TOKEN に設定する秘密キーです。第三者に公開しないでください。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Galaxy Alarm automation key", romanceToken))
                            romanceStatus = "トークンをコピーしました"
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("トークンをコピー") }
                    OutlinedButton(
                        onClick = {
                            romanceToken = RomancecarAutomation.rotateToken(context.applicationContext)
                            romanceStatus = "再生成しました。Apps Script側の秘密キーも更新してください"
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("再生成") }
                }
                OutlinedTextField(
                    value = romanceWebAppUrl,
                    onValueChange = { romanceWebAppUrl = it.trim() },
                    label = { Text("Apps Script WebアプリのURL（/exec）") },
                    placeholder = { Text("https://script.google.com/macros/s/.../exec") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        if (RomancecarDirectSyncSettings.saveUrl(context, romanceWebAppUrl)) {
                            RomancecarDirectSyncWorker.schedule(context)
                            RomancecarDirectSyncWorker.syncNow(context)
                            romanceStatus = if (romanceWebAppUrl.isBlank()) "自動連携を無効化しました" else "保存して同期を要求しました"
                        } else romanceStatus = "URLが不正です。Apps Script /exec のURLを入力してください"
                    }, modifier = Modifier.weight(1f)) { Text("保存・同期") }
                    OutlinedButton(onClick = {
                        romanceStatus = RomancecarDirectSyncSettings.status(context)
                    }, modifier = Modifier.weight(1f)) { Text("同期状態") }
                }
                if (romanceStatus.isNotBlank()) Text(romanceStatus, style = MaterialTheme.typography.bodySmall)

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Gmail通知を受けたら即同期", modifier = Modifier.weight(1f))
                    Switch(
                        colors = alarmSwitchColors(),
                        checked = romanceInstantSyncEnabled,
                        onCheckedChange = { enabled ->
                            romanceInstantSyncEnabled = enabled
                            RomancecarDirectSyncSettings.setInstantSyncEnabled(context, enabled)
                            if (enabled) {
                                romanceStatus = "端末側で「ロマンスカー自動同期」の通知アクセスを許可してください"
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }.onFailure {
                                    romanceStatus = "通知へのアクセス画面を開けませんでした。Androidの設定から手動で許可してください"
                                }
                            } else {
                                romanceStatus = "Gmail通知連動をOFFにしました。15分ごとの確認は維持します"
                            }
                        },
                    )
                }
                Text(
                    "プライバシー：通知アクセス権限はシステム上すべてのアプリの通知を参照可能にしますが、この機能のコードはGmailアプリの通知発生だけを検知し、件名・本文・他アプリの通知内容を読み取りません。任意でOFFにできます。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }.onFailure {
                            romanceStatus = "設定画面を開けませんでした。Androidの通知へのアクセスから許可してください"
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("通知アクセス権限を設定") }

                Text(
                    "MacroDroid不要の初期設定はGitHubの integrations/ROMANCECAR_DIRECT.md を参照。各アラームは発火12時間前から登録します。乗車用にはApps Scriptの最新版が必要です。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SectionCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("GitHubバックアップ", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "アラーム設定を private Gist に保存します。復元は削除せず、足りない設定だけ追加します。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("GitHub token") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = gistId,
                    onValueChange = { gistId = it },
                    label = { Text("Gist ID（空なら新規作成）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(backupText, style = MaterialTheme.typography.bodyMedium)
                Button(
                    onClick = {
                        backupText = "バックアップ中..."
                        scope.launch {
                            runCatching {
                                backupStore.save(GitHubBackupSettings(token, gistId))
                                val json = vm.exportBackupJson()
                                val result = GitHubBackupClient.upload(token.trim(), gistId.trim(), json)
                                gistId = result.gistId
                                backupStore.saveGistId(result.gistId)
                                backupText = "バックアップ完了: ${result.gistId}"
                            }.onFailure {
                                backupText = "バックアップ失敗: ${it.message}"
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("GitHubにバックアップ") }
                OutlinedButton(
                    onClick = {
                        backupText = "復元中..."
                        scope.launch {
                            runCatching {
                                backupStore.save(GitHubBackupSettings(token, gistId))
                                val json = GitHubBackupClient.download(token.trim(), gistId.trim())
                                val (groups, alarms) = vm.mergeBackupJson(json)
                                backupText = "復元完了: グループ+$groups / アラーム+$alarms"
                            }.onFailure {
                                backupText = "復元失敗: ${it.message}"
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("GitHubから復元") }
            }
        }

        SectionCard(Modifier.fillMaxWidth()) {
            Column {
                Text("アプリ更新", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "バージョン ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(updateText, style = MaterialTheme.typography.bodyMedium)
                Button(onClick = {
                    updateText = "確認中..."
                    scope.launch {
                        val info = UpdateChecker.check(BuildConfig.VERSION_NAME)
                        if (info == null) {
                            updateText = "確認できませんでした"
                        } else {
                            releaseUrl = info.apkUrl ?: info.releaseUrl
                            updateText = if (info.isNewer) {
                                "新しいバージョン ${info.latestTag} があります"
                            } else {
                                "最新版です (${info.latestTag})"
                            }
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("更新を確認") }
                releaseUrl?.let { url ->
                    OutlinedButton(onClick = {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }, modifier = Modifier.fillMaxWidth()) { Text("ダウンロードページを開く") }
                }
            }
        }

        Text(
            "GitHub token は端末内に保存されます。不要になったら GitHub 側で token を失効してください。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun LockScreenCard(prefs: GlobalAlarmPrefs) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(prefs.showNextAlarmOnLockScreen) }
    var status by remember { mutableStateOf("") }

    SectionCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ロック画面に次のアラームを表示", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("通知で表示（音・振動なし）", modifier = Modifier.weight(1f))
                Switch(
                    colors = alarmSwitchColors(),
                    checked = enabled,
                    onCheckedChange = {
                        enabled = it
                        prefs.showNextAlarmOnLockScreen = it
                        NextAlarmWidgetProvider.refresh(context.applicationContext)
                        val allowed = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
                        status = if (it && !allowed) "通知が許可されていません。通知を許可してください" else ""
                        if (it && !allowed) SystemSettings.openNotificationSettings(context)
                    }
                )
            }
            if (SystemSettings.isSamsungDevice()) {
                Text(
                    "ウィジェットで表示: ロック画面を長押し > ウィジェットを追加 > Galaxy 時計。" +
                        "一覧に出ない場合は、Good LockのLockStarでアプリウィジェットとして追加できます。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = {
                        status = if (SystemSettings.openGoodLock(context)) "" else "Good Lockを開けませんでした。Galaxy Storeで「Good Lock」を検索してください"
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Good Lockを開く") }
            }
            if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }
}
