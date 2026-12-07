// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Aman Kumar. All rights reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package io.locian.feature.models.download

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import io.locian.core.model.DownloadProgress
import io.locian.core.model.DownloadStatus
import io.locian.core.model.ModelInfo
import io.locian.domain.inference.usecases.DownloadModelUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

@AndroidEntryPoint
class ModelDownloadService : Service() {

    companion object {
        const val CHANNEL_ID = "locian_model_downloads"
        const val CHANNEL_NAME = "Model Downloads"
        const val ALERT_CHANNEL_ID = "locian_model_download_alerts"
        const val ALERT_CHANNEL_NAME = "Download Alerts"

        private const val PROGRESS_NOTIF_BASE_ID = 9000
        private const val COMPLETION_NOTIF_BASE_ID = 50000
        private const val NOTIF_UPDATE_THROTTLE_MS = 1000L

        const val ACTION_START_DOWNLOAD = "io.locian.ACTION_START_DOWNLOAD"
        const val ACTION_CANCEL_DOWNLOAD = "io.locian.ACTION_CANCEL_DOWNLOAD"

        const val EXTRA_MODEL_ID = "extra_model_id"
        const val EXTRA_MODEL_NAME = "extra_model_name"
        const val EXTRA_DOWNLOAD_URL = "extra_download_url"
        const val EXTRA_FILENAME = "extra_filename"
        const val EXTRA_SIZE_BYTES = "extra_size_bytes"
        const val EXTRA_SHA256 = "extra_sha256"
    }

    @Inject
    lateinit var downloadModelUseCase: DownloadModelUseCase

    @Inject
    lateinit var downloadManager: ModelDownloadManager

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeDownloadJobs = ConcurrentHashMap<String, Job>()
    private val latestProgressNotifications = ConcurrentHashMap<String, Notification>()
    private val cancelledModelIds = ConcurrentHashMap.newKeySet<String>()
    private val foregroundLock = Any()

    @Volatile
    private var foregroundModelId: String? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannels()
        acquireLocks()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_DOWNLOAD -> {
                val modelId = intent.getStringExtra(EXTRA_MODEL_ID)
                val modelName = intent.getStringExtra(EXTRA_MODEL_NAME) ?: "Model"
                val downloadUrl = intent.getStringExtra(EXTRA_DOWNLOAD_URL)
                val filename = intent.getStringExtra(EXTRA_FILENAME)
                if (modelId.isNullOrBlank() || downloadUrl.isNullOrBlank() || filename.isNullOrBlank()) {
                    if (activeDownloadJobs.isEmpty()) {
                        stopSelf()
                    }
                    return START_NOT_STICKY
                }
                val sizeBytes = intent.getLongExtra(EXTRA_SIZE_BYTES, 0L)
                val sha256 = intent.getStringExtra(EXTRA_SHA256)

                val model = ModelInfo(
                    id = modelId,
                    name = modelName,
                    description = "",
                    repoId = "",
                    filename = filename,
                    downloadUrl = downloadUrl,
                    sizeBytes = sizeBytes,
                    sha256 = sha256
                )
                startModelDownload(model)
            }
            ACTION_CANCEL_DOWNLOAD -> {
                val modelId = intent.getStringExtra(EXTRA_MODEL_ID)
                if (modelId != null) {
                    cancelModelDownload(modelId)
                } else if (activeDownloadJobs.isEmpty()) {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            else -> {
                if (activeDownloadJobs.isEmpty()) {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startModelDownload(model: ModelInfo) {
        if (activeDownloadJobs.containsKey(model.id)) return
        cancelledModelIds.remove(model.id)

        val progressNotifId = progressNotificationId(model.id)
        val initialNotification = createProgressNotification(
            title = "Downloading ${model.name}",
            content = "Connecting to server...",
            progress = 0,
            indeterminate = true,
            modelId = model.id
        )
        latestProgressNotifications[model.id] = initialNotification

        synchronized(foregroundLock) {
            if (foregroundModelId == null) {
                foregroundModelId = model.id
                promoteToForeground(progressNotifId, initialNotification)
            } else {
                notifySafely(progressNotifId, initialNotification)
            }
        }

        val modelsDir = File(filesDir, "models")
        if (!modelsDir.exists()) modelsDir.mkdirs()

        val job = serviceScope.launch {
            var lastNotifyMs = 0L
            var lastNotifyPercent = -1

            try {
                downloadModelUseCase(model, modelsDir)
                    .catch { error ->
                        if (error is CancellationException) throw error
                        val failedProgress = DownloadProgress(
                            modelId = model.id,
                            status = DownloadStatus.FAILED,
                            errorMessage = error.localizedMessage ?: "Download failed"
                        )
                        downloadManager.updateProgress(model.id, failedProgress)
                        if (!cancelledModelIds.remove(model.id)) {
                            showCompletionNotification(
                                modelId = model.id,
                                title = "${model.name} download failed",
                                content = error.localizedMessage ?: "Unknown network error",
                                isSuccess = false
                            )
                        }
                        finishDownload(model.id)
                    }
                    .collect { progress ->
                        downloadManager.updateProgress(model.id, progress)

                        when (progress.status) {
                            DownloadStatus.DOWNLOADING -> {
                                val now = System.currentTimeMillis()
                                val shouldUpdateNotif = now - lastNotifyMs >= NOTIF_UPDATE_THROTTLE_MS ||
                                    (progress.progressPercentage == 100 && lastNotifyPercent != 100) ||
                                    lastNotifyMs == 0L

                                if (shouldUpdateNotif) {
                                    lastNotifyMs = now
                                    lastNotifyPercent = progress.progressPercentage

                                    val downloadedMb = progress.downloadedBytes / (1024 * 1024)
                                    val totalMb = progress.totalBytes / (1024 * 1024)
                                    val speedMb = progress.speedBytesPerSec / (1024f * 1024f)
                                    val speedStr = String.format(Locale.US, "%.1f MB/s", speedMb)

                                    val contentText = if (totalMb > 0) {
                                        "$downloadedMb MB / $totalMb MB ($speedStr)"
                                    } else {
                                        "$downloadedMb MB downloaded ($speedStr)"
                                    }

                                    val updatedNotif = createProgressNotification(
                                        title = "Downloading ${model.name}",
                                        content = contentText,
                                        progress = progress.progressPercentage,
                                        indeterminate = progress.totalBytes <= 0,
                                        modelId = model.id
                                    )
                                    latestProgressNotifications[model.id] = updatedNotif
                                    notifySafely(progressNotifId, updatedNotif)
                                }
                            }
                            DownloadStatus.VERIFYING -> {
                                val verifyingNotif = createProgressNotification(
                                    title = "Verifying ${model.name}",
                                    content = "Checking SHA-256 integrity...",
                                    progress = 100,
                                    indeterminate = true,
                                    modelId = model.id
                                )
                                latestProgressNotifications[model.id] = verifyingNotif
                                notifySafely(progressNotifId, verifyingNotif)
                            }
                            DownloadStatus.COMPLETED -> {
                                cancelledModelIds.remove(model.id)
                                showCompletionNotification(
                                    modelId = model.id,
                                    title = "${model.name} downloaded",
                                    content = "Ready to load and chat offline.",
                                    isSuccess = true
                                )
                                finishDownload(model.id)
                            }
                            DownloadStatus.FAILED -> {
                                if (!cancelledModelIds.remove(model.id)) {
                                    showCompletionNotification(
                                        modelId = model.id,
                                        title = "${model.name} download failed",
                                        content = progress.errorMessage ?: "Download failed",
                                        isSuccess = false
                                    )
                                }
                                finishDownload(model.id)
                            }
                            DownloadStatus.PAUSED -> {
                                finishDownload(model.id)
                            }
                            else -> {}
                        }
                    }
            } finally {
                // Ensure progress notification and active tracking are always cleaned up on cancellation
                finishDownload(model.id)
            }
        }

        activeDownloadJobs[model.id] = job
    }

    private fun cancelModelDownload(modelId: String) {
        cancelledModelIds.add(modelId)
        val job = activeDownloadJobs.remove(modelId)
        job?.cancel()
        downloadManager.updateProgress(
            modelId,
            DownloadProgress(modelId = modelId, status = DownloadStatus.PAUSED)
        )
        finishDownload(modelId)
    }

    private fun finishDownload(completedModelId: String) {
        synchronized(foregroundLock) {
            activeDownloadJobs.remove(completedModelId)
            latestProgressNotifications.remove(completedModelId)
            val completedProgressId = progressNotificationId(completedModelId)

            if (activeDownloadJobs.isEmpty()) {
                foregroundModelId = null
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                notificationManager.cancel(completedProgressId)
                stopSelf()
            } else {
                if (foregroundModelId == completedModelId) {
                    val nextModelId = activeDownloadJobs.keys.firstOrNull()
                    val nextNotification = nextModelId?.let { latestProgressNotifications[it] }
                    if (nextModelId != null && nextNotification != null) {
                        foregroundModelId = nextModelId
                        promoteToForeground(progressNotificationId(nextModelId), nextNotification)
                    } else {
                        foregroundModelId = null
                        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    }
                }
                notificationManager.cancel(completedProgressId)
            }
        }
    }

    private fun promoteToForeground(notificationId: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(notificationId, notification)
        }
    }

    private fun createProgressNotification(
        title: String,
        content: String,
        progress: Int,
        indeterminate: Boolean,
        modelId: String
    ): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(100, progress, indeterminate)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                createCancelPendingIntent(modelId)
            )
        createOpenAppPendingIntent()?.let { builder.setContentIntent(it) }
        return builder.build()
    }

    private fun showCompletionNotification(
        modelId: String,
        title: String,
        content: String,
        isSuccess: Boolean
    ) {
        val icon = if (isSuccess) {
            android.R.drawable.stat_sys_download_done
        } else {
            android.R.drawable.stat_notify_error
        }
        val builder = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(icon)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setLocalOnly(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
        createOpenAppPendingIntent()?.let { builder.setContentIntent(it) }
        notifySafely(completionNotificationId(modelId), builder.build())
    }

    @SuppressLint("MissingPermission")
    private fun notifySafely(notificationId: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching {
            notificationManager.notify(notificationId, notification)
        }
    }

    private fun createOpenAppPendingIntent(): PendingIntent? {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        } ?: return null
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(this, 0, launchIntent, flags)
    }

    private fun createCancelPendingIntent(modelId: String): PendingIntent {
        val intent = Intent(this, ModelDownloadService::class.java).apply {
            action = ACTION_CANCEL_DOWNLOAD
            putExtra(EXTRA_MODEL_ID, modelId)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getService(this, (modelId.hashCode() and 0x7FFFFFFF), intent, flags)
    }

    private fun progressNotificationId(modelId: String): Int =
        PROGRESS_NOTIF_BASE_ID + (modelId.hashCode() and 0x3FFF)

    private fun completionNotificationId(modelId: String): Int =
        COMPLETION_NOTIF_BASE_ID + (modelId.hashCode() and 0x3FFF)

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val progressChannel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress of local LLM model downloads"
                setShowBadge(false)
            }
            val alertChannel = NotificationChannel(
                ALERT_CHANNEL_ID,
                ALERT_CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifies when model downloads succeed or fail"
                setShowBadge(true)
            }
            notificationManager.createNotificationChannel(progressChannel)
            notificationManager.createNotificationChannel(alertChannel)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        try {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "Locian::ModelDownloadWakeLock"
            ).apply {
                setReferenceCounted(false)
                acquire(2 * 60 * 60 * 1000L) // 2 hours timeout
            }

            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifiLock = wifiManager.createWifiLock(
                WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                "Locian::ModelDownloadWifiLock"
            ).apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            android.util.Log.w("ModelDownloadService", "Could not acquire wake/wifi locks", e)
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        serviceScope.cancel()
        releaseLocks()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
