package com.galaxyalarm.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/** OS設定画面への誘導。 */
object SystemSettings {

    /** Android12+ の「アラームとリマインダー」権限設定へ。 */
    fun openExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                        .setData(Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure { openAppDetails(context) }
        } else openAppDetails(context)
    }

    fun openNotificationSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { openAppDetails(context) }
    }

    /**
     * Android 14+ の「フルスクリーン通知」専用設定へ。
     * 一般の通知許可とは別物で、ここをONにしないとロック画面で全画面表示できない。
     */
    fun openFullScreenIntentSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                        .setData(Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                true
            }.getOrElse {
                openNotificationSettings(context)
                false
            }
        } else {
            // 14未満はフルスクリーン通知に個別許可は不要。通知設定へ。
            openNotificationSettings(context)
            return true
        }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { openAppDetails(context) }
    }

    fun isSamsungDevice(): Boolean =
        Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    /** Samsung公式のNever sleeping apps画面へ直接開く。非対応機では一般設定へフォールバック。 */
    fun openSamsungNeverSleepingApps(context: Context): Boolean {
        if (!isSamsungDevice()) return false
        return runCatching {
            context.startActivity(
                Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY")
                    .setPackage("com.samsung.android.lool")
                    .putExtra("activity_type", 2)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrElse {
            openBatteryOptimizationSettings(context)
            false
        }
    }

    /** LockStarの入口になるGood Lockを開く。未導入ならGalaxy Storeの配布ページへ。 */
    fun openGoodLock(context: Context): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(GOOD_LOCK_PACKAGE)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse("samsungapps://ProductDetail/$GOOD_LOCK_PACKAGE"))
        return runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }

    private const val GOOD_LOCK_PACKAGE = "com.samsung.android.goodlock"

    fun openAppDetails(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}