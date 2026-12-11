package com.purposegate

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableLongStateOf

/** Lets the shared bottom sheet appear above the currently visible app. */
class DailyActivitySheetActivity : ComponentActivity() {
    private val recordId = mutableLongStateOf(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openRecord(intent)
        if (isFinishing) return
        setContent {
            PurposeGateTheme {
                DailyActivityNotificationSheet(recordId.longValue, ::finish)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openRecord(intent)
    }

    private fun openRecord(intent: Intent) {
        val id = intent.getLongExtra(DailyActivityReminder.RECORD_ID, 0L)
        if (intent.action != DailyActivityReminder.OPEN || id <= 0L) {
            finish()
            return
        }
        recordId.longValue = id
    }
}
