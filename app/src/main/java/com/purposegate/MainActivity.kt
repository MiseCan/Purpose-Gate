package com.purposegate

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var activityRecordId by mutableStateOf<Long?>(null)
    private var ledgerReviewId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        activityRecordId = savedInstanceState?.getLong(DailyActivityReminder.RECORD_ID)?.takeIf { it > 0 }
        ledgerReviewId = savedInstanceState?.getString(LedgerReviewId)
        readActivityRequest(intent)
        setContent {
            PurposeGateTheme {
                PurposeGateScreen(
                    page = Page.HOME,
                    navigate = { PageActivity.open(this, it) },
                    onBack = ::finish
                )
                if (ledgerReviewId != null) {
                    ledgerReviewId?.let { id -> LedgerReviewSheet(id) { ledgerReviewId = null } }
                } else {
                    activityRecordId?.let { id ->
                        DailyActivityNotificationSheet(id) { activityRecordId = null }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(Dispatchers.IO) {
            pruneLedgerPlatformPresets(applicationContext)
            ScreenUseHistory.repair(applicationContext)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readActivityRequest(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        activityRecordId?.let { outState.putLong(DailyActivityReminder.RECORD_ID, it) }
        outState.putString(LedgerReviewId, ledgerReviewId)
        super.onSaveInstanceState(outState)
    }

    private fun readActivityRequest(intent: Intent) {
        if (intent.action == LedgerReviewAction) {
            ledgerReviewId = intent.getStringExtra(LedgerReviewId) ?: ledgerReviewId
            activityRecordId = null
            intent.removeExtra(LedgerReviewId)
            return
        }
        if (intent.action != DailyActivityReminder.OPEN) return
        ledgerReviewId = null
        intent.getLongExtra(DailyActivityReminder.RECORD_ID, 0).takeIf { it > 0 }?.let {
            activityRecordId = it
        }
        intent.removeExtra(DailyActivityReminder.RECORD_ID)
    }
}
