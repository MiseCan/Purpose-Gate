package com.purposegate

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.os.Build
import android.util.Log
import android.widget.Toast
import org.lsposed.hiddenapibypass.HiddenApiBypass

class PurposeGateApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        SystemPredictiveBack.initialize(this)
        AppPickerCache.register(this)
        BedtimeReminder.createChannel(this)
        FocusLiveTimer.createChannel(this)
        FocusLiveTimer.hide(this)
        SleepCapsule.createChannel(this)
        ScreenBreak.createChannel(this)
        DailyActivityReminder.createChannel(this)
        createLedgerNotificationChannel(this)
        PurposeCloudBackup.createChannel(this)
        getSystemService(android.app.NotificationManager::class.java)
            .deleteNotificationChannel("accessibility_running")
        DailyActivityReminder.retirePendingReminder(this)
    }
}

internal object SystemPredictiveBack {
    val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    var enabled: Boolean = true
        private set

    fun initialize(context: Context) {
        if (!isSupported || PurposeGateStore.predictiveBackEnabled(context)) return
        apply(context, false).onFailure { Log.w("PurposeGate", "Could not restore predictive back preference", it) }
    }

    fun setFromSettings(context: Context, value: Boolean) {
        val activity = context.activity() ?: return
        if (!isSupported || value == enabled) return
        apply(activity, value).onSuccess {
            PurposeGateStore.setPredictiveBackEnabled(activity, value)
            activity.recreate()
        }.onFailure {
            Log.w("PurposeGate", "Could not change predictive back", it)
            Toast.makeText(activity, "系统未允许切换预测性返回", Toast.LENGTH_SHORT).show()
        }
    }

    // Window reads the ApplicationInfo flag at creation, so existing windows must be recreated.
    private fun apply(context: Context, value: Boolean): Result<Unit> = runCatching {
        HiddenApiBypass.invoke(
            ApplicationInfo::class.java, context.applicationInfo, "setEnableOnBackInvokedCallback", value
        )
        enabled = value
    }

    private tailrec fun Context.activity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.activity()
        else -> null
    }
}
