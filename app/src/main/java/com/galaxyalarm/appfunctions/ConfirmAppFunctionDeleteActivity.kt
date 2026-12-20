package com.galaxyalarm.appfunctions

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.galaxyalarm.AlarmApplication
import com.galaxyalarm.R
import com.galaxyalarm.data.entity.AlarmItem
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Can be opened only through our explicit immutable PendingIntent, not an exported Activity. */
class ConfirmAppFunctionDeleteActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        val id = intent.getLongExtra(ALARM_ID, 0L)
        val time = intent.getLongExtra(ISSUED_AT, 0L)
        val expectedUpdatedAt = intent.getLongExtra(UPDATED_AT, -1L)
        val app = application as? AlarmApplication
        val repo = app?.containerOrNull()?.repository
        if (app == null || repo == null || intent.action != ACTION_CONFIRM || intent.data?.scheme != SCHEME ||
            !AlarmFunctionInput.isIdValid(id) || !isAllowed(time)
        ) {
            finish()
            return
        }

        lifecycleScope.launch {
            val alarm = repo.getAlarm(id)
            if (alarm == null || alarm.updatedAt != expectedUpdatedAt || !isAllowed(time) || isFinishing) {
                finish()
                return@launch
            }
            val label = alarm.label.ifBlank { getString(R.string.appfunctions_unnamed_alarm) }
            val title = getString(R.string.appfunctions_delete_title)
            val timeLabel = java.time.LocalTime.of(alarm.hour, alarm.minute).toString()
            AlertDialog.Builder(this@ConfirmAppFunctionDeleteActivity)
                .setTitle(title)
                .setMessage(getString(R.string.appfunctions_delete_message, timeLabel, label))
                .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
                .setOnCancelListener { finish() }
                .setPositiveButton(R.string.appfunctions_delete_button) { _, _ ->
                    if (!isAllowed(time)) {
                        finish()
                        return@setPositiveButton
                    }
                    lifecycleScope.launch {
                        val deleted = withContext(NonCancellable) {
                            // Read back the same snapshot under the repo mutex, then use normal cancellation/deletion.
                            if (!isAllowed(time)) return@withContext false
                            repo.deleteAlarmIfUnchanged(alarm).also { if (it) app.refreshAfterAppFunctionMutation() }
                        }
                        if (deleted) setResult(Activity.RESULT_OK)
                        finish()
                    }
                }
                .show()
        }
    }

    private fun isAllowed(issuedAt: Long) = canAccessAlarmFunctions() &&
        AlarmFunctionInput.isConfirmationFresh(issuedAt, SystemClock.elapsedRealtime())

    companion object {
        private const val ACTION_CONFIRM = "com.galaxyalarm.appfunctions.CONFIRM_DELETE"
        private const val SCHEME = "galaxyalarm-confirm"
        private const val ALARM_ID = "alarm_id"
        private const val ISSUED_AT = "issued_at"
        private const val UPDATED_AT = "updated_at"

        internal fun confirmation(context: Context, alarm: AlarmItem): PendingIntent {
            val intent = Intent(context, ConfirmAppFunctionDeleteActivity::class.java).apply {
                action = ACTION_CONFIRM
                data = Uri.Builder().scheme(SCHEME).authority("delete").appendPath(UUID.randomUUID().toString()).build()
                putExtra(ALARM_ID, alarm.id)
                putExtra(UPDATED_AT, alarm.updatedAt)
                putExtra(ISSUED_AT, SystemClock.elapsedRealtime())
            }
            return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
