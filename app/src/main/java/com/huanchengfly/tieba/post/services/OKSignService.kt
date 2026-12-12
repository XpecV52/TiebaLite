package com.huanchengfly.tieba.post.services

import android.Manifest
import android.app.IntentService
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.huanchengfly.tieba.post.R
import com.huanchengfly.tieba.post.api.models.SignResultBean
import com.huanchengfly.tieba.post.models.SignDataBean
import com.huanchengfly.tieba.post.pendingIntentFlagImmutable
import com.huanchengfly.tieba.post.ui.common.theme.utils.ThemeUtils
import com.huanchengfly.tieba.post.utils.AccountUtil
import com.huanchengfly.tieba.post.utils.ProgressListener
import com.huanchengfly.tieba.post.utils.SingleAccountSigner
import com.huanchengfly.tieba.post.utils.extension.addFlag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.CoroutineContext

class OKSignService : IntentService(TAG), CoroutineScope, ProgressListener {
    private var job: Job = Job()
    override val coroutineContext: CoroutineContext
        get() = Dispatchers.Main + job

    private var lastError: String? = null

    private val notificationManager: NotificationManagerCompat by lazy {
        NotificationManagerCompat.from(this)
    }

    // 签到进度通知节流：并发签到会在短时间内触发大量进度回调，
    // 合并为最多每 NOTIFY_MIN_INTERVAL_MS 毫秒刷新一次，且始终展示最新状态
    private val notifyHandler = Handler(Looper.getMainLooper())
    private var pendingNotify: Pair<String, String?>? = null
    private var notifyScheduled = false
    private var lastNotifyTime = 0L
    private val notifyFlushRunnable = Runnable { flushPendingNotification() }

    private fun flushPendingNotification() {
        notifyScheduled = false
        val (title, text) = pendingNotify ?: return
        lastNotifyTime = SystemClock.elapsedRealtime()
        updateNotification(title, text)
    }

    private fun cancelPendingNotification() {
        notifyHandler.removeCallbacks(notifyFlushRunnable)
        notifyScheduled = false
        pendingNotify = null
    }

    private fun updateNotificationThrottled(title: String, text: String?) {
        pendingNotify = title to text
        if (!notifyScheduled) {
            val waited = SystemClock.elapsedRealtime() - lastNotifyTime
            if (waited >= NOTIFY_MIN_INTERVAL_MS) {
                flushPendingNotification()
            } else {
                notifyHandler.postDelayed(
                    notifyFlushRunnable,
                    NOTIFY_MIN_INTERVAL_MS - waited
                )
                notifyScheduled = true
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "onStartCommand")
        if (intent?.action == ACTION_START_SIGN) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(
                    getString(R.string.title_loading_data),
                    getString(R.string.text_please_wait)
                ).build()
            )
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onHandleIntent(intent: Intent?) {
        Log.i(TAG, "onHandleWork")
        if (intent?.action == ACTION_START_SIGN) {
            val loginInfo = AccountUtil.getLoginInfo()
            if (loginInfo != null) {
                runBlocking {
                    SingleAccountSigner(
                        this@OKSignService,
                        loginInfo
                    )
                        .apply {
                            setProgressListener(this@OKSignService)
                        }
                        .start()
                }
            } else {
                updateNotification(
                    getString(R.string.title_oksign_fail),
                    getString(R.string.text_login_first),
                    null
                )
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
            }
        } else {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    private fun createNotificationChannel() {
        notificationManager.createNotificationChannel(
            NotificationChannelCompat.Builder(
                NOTIFICATION_CHANNEL_ID,
                NotificationManagerCompat.IMPORTANCE_LOW
            )
                .setName(getString(R.string.title_oksign))
                .setLightsEnabled(false)
                .setShowBadge(false)
                .build()
        )
    }

    private fun buildNotification(title: String, text: String?): NotificationCompat.Builder {
        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setForegroundServiceBehavior(FOREGROUND_SERVICE_IMMEDIATE)
            .setContentText(text)
            .setContentTitle(title)
            .setSubText(getString(R.string.title_oksign))
            .setSmallIcon(R.drawable.ic_oksign)
            .setAutoCancel(true)
            .setStyle(NotificationCompat.BigTextStyle())
            .setColor(ThemeUtils.getColorByAttr(this, R.attr.colorPrimary))
    }

    private fun updateNotification(title: String, text: String, intent: Intent?) {
        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        notificationManager.notify(
            NOTIFICATION_ID,
            buildNotification(title, text)
                .apply {
                    if (intent != null) {
                        setContentIntent(
                            PendingIntent.getActivity(
                                this@OKSignService,
                                0,
                                intent,
                                pendingIntentFlagImmutable()
                            )
                        )

                    }
                }
                .build()
        )
    }

    private fun updateNotification(title: String, text: String?) {
        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val notification = buildNotification(title, text)
            .build()
        notification.flags = notification.flags.addFlag(NotificationCompat.FLAG_ONGOING_EVENT)
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    private fun clearNotification() {
        notificationManager.cancel(NOTIFICATION_ID)
    }


    override fun onStart(total: Int) {
        updateNotification(getString(R.string.title_start_sign), null)
        if (total > 0) Toast.makeText(
            this,
            R.string.toast_oksign_start,
            Toast.LENGTH_SHORT
        ).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        cancelPendingNotification()
        coroutineContext.cancel()
    }

    override fun onProgressStart(signDataBean: SignDataBean, current: Int, total: Int) {
        updateNotificationThrottled(
            getString(
                R.string.title_signing_progress,
                signDataBean.userName,
                current,
                total
            ),
            getString(
                R.string.title_forum_name,
                signDataBean.forumName
            )
        )
    }

    override fun onProgressFinish(
        signDataBean: SignDataBean,
        signResultBean: SignResultBean,
        current: Int,
        total: Int
    ) {
        updateNotificationThrottled(
            getString(
                R.string.title_signing_progress,
                signDataBean.userName,
                current,
                total
            ),
            if (signResultBean.userInfo?.signBonusPoint != null)
                getString(
                    R.string.text_singing_progress_exp,
                    signDataBean.forumName,
                    signResultBean.userInfo.signBonusPoint
                )
            else
                getString(R.string.text_singing_progress, signDataBean.forumName)
        )
    }

    override fun onFinish(success: Boolean, signedCount: Int, total: Int) {
        cancelPendingNotification()
        val text = when {
            !success && total == 0 -> lastError ?: getString(R.string.text_login_first)
            total == 0 -> getString(R.string.text_oksign_no_signable)
            else -> listOfNotNull(
                getString(R.string.text_oksign_done, signedCount),
                lastError
            ).joinToString("\n")
        }
        lastError = null
        updateNotification(
            getString(if (success) R.string.title_oksign_finish else R.string.title_oksign_fail),
            text,
            packageManager.getLaunchIntentForPackage(packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        )
        if (success) sendBroadcast(Intent(ACTION_SIGN_SUCCESS_ALL))
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
    }

    override fun onFailure(
        signDataBean: SignDataBean?,
        current: Int,
        total: Int,
        errorCode: Int,
        errorMsg: String
    ) {
        if (signDataBean == null) {
            lastError = errorMsg
            return
        }
        lastError = getString(R.string.text_singing_progress_fail, signDataBean.forumName, errorMsg)
        updateNotificationThrottled(
            getString(R.string.title_signing_progress, signDataBean.userName, current, total),
            lastError
        )
    }

    companion object {
//        fun enqueueWork(context: Context, work: Intent) {
//            enqueueWork(context, OKSignService::class.java, JOB_ID, work)
//        }
//
//        private const val JOB_ID = 233

        const val TAG = "OKSignService"
        const val NOTIFICATION_CHANNEL_ID = "1"
        const val NOTIFICATION_ID = 1
        private const val NOTIFY_MIN_INTERVAL_MS = 250L
        const val ACTION_SIGN_SUCCESS_ALL =
            "com.huanchengfly.tieba.post.service.action.SIGN_SUCCESS_ALL"
        const val ACTION_START_SIGN = "com.huanchengfly.tieba.post.service.action.ACTION_SIGN_START"
    }
}
