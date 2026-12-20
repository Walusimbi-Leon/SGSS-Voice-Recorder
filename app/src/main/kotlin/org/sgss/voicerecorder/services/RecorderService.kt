package org.sgss.voicerecorder.services

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.IBinder
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import org.fossify.commons.extensions.createDocumentUriUsingFirstParentTreeUri
import org.fossify.commons.extensions.createSAFFileSdk30
import org.fossify.commons.extensions.getDocumentFile
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getLaunchIntent
import org.fossify.commons.extensions.getMimeType
import org.fossify.commons.extensions.getParentPath
import org.fossify.commons.extensions.hasProperStoredFirstParentUri
import org.fossify.commons.extensions.isPathOnSD
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.helpers.isRPlus
import org.sgss.voicerecorder.BuildConfig
import org.sgss.voicerecorder.R
import org.sgss.voicerecorder.activities.SplashActivity
import org.sgss.voicerecorder.extensions.config
import org.sgss.voicerecorder.extensions.getFormattedFilename
import org.sgss.voicerecorder.extensions.insertMediaStoreRecording
import org.sgss.voicerecorder.extensions.updateWidgets
import org.sgss.voicerecorder.helpers.CANCEL_RECORDING
import org.sgss.voicerecorder.helpers.EXTENSION_MP3
import org.sgss.voicerecorder.helpers.GET_RECORDER_INFO
import org.sgss.voicerecorder.helpers.RECORDER_RUNNING_NOTIF_ID
import org.sgss.voicerecorder.helpers.RECORDING_PAUSED
import org.sgss.voicerecorder.helpers.RECORDING_RUNNING
import org.sgss.voicerecorder.helpers.RECORDING_STOPPED
import org.sgss.voicerecorder.helpers.STOP_AMPLITUDE_UPDATE
import org.sgss.voicerecorder.helpers.TOGGLE_PAUSE
import org.sgss.voicerecorder.models.Events
import org.sgss.voicerecorder.recorder.MediaRecorderWrapper
import org.sgss.voicerecorder.recorder.Mp3Recorder
import org.sgss.voicerecorder.recorder.Recorder
import org.greenrobot.eventbus.EventBus
import java.io.File
import java.util.Timer
import java.util.TimerTask

class RecorderService : Service() {
    companion object {
        var isRunning = false
        private const val AMPLITUDE_UPDATE_MS = 75L
    }

    private var recordingPath = ""
    private var resultUri: Uri? = null
    private var isMediaStoreRecording = false
    private var duration = 0
    private var status = RECORDING_STOPPED
    private var durationTimer = Timer()
    private var amplitudeTimer = Timer()
    private var recorder: Recorder? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        when (intent.action) {
            GET_RECORDER_INFO -> broadcastRecorderInfo()
            STOP_AMPLITUDE_UPDATE -> amplitudeTimer.cancel()
            TOGGLE_PAUSE -> togglePause()
            CANCEL_RECORDING -> cancelRecording()
            else -> startRecording()
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        stopRecording()
        isRunning = false
        updateWidgets(false)
    }

    // mp4 output format with aac encoding should produce good enough m4a files according to https://stackoverflow.com/a/33054794/1967672
    @SuppressLint("DiscouragedApi")
    private fun startRecording() {
        isRunning = true
        updateWidgets(true)
        if (status == RECORDING_RUNNING) {
            return
        }

        val recordingFolder = config.saveRecordingsFolder
        if (!isRPlus() || hasProperStoredFirstParentUri(recordingFolder)) {
            val defaultFolder = File(recordingFolder)
            if (!defaultFolder.exists()) {
                defaultFolder.mkdir()
            }
        }

        val displayName = "${getFormattedFilename()}.${config.getExtension()}"
        recordingPath = "$recordingFolder/$displayName"
        resultUri = null
        isMediaStoreRecording = false

        try {
            recorder = if (recordMp3()) {
                Mp3Recorder(this)
            } else {
                MediaRecorderWrapper(this)
            }

            if (isRPlus()) {
                if (hasProperStoredFirstParentUri(recordingFolder)) {
                    val fileUri = createDocumentUriUsingFirstParentTreeUri(recordingPath)
                    createSAFFileSdk30(recordingPath)
                    resultUri = fileUri
                    contentResolver.openFileDescriptor(fileUri, "w")!!
                        .use { recorder?.setOutputFile(it) }
                } else {
                    val fileUri = insertMediaStoreRecording(displayName, recordingFolder)
                        ?: throw IllegalStateException("Failed to create recording in MediaStore")
                    resultUri = fileUri
                    isMediaStoreRecording = true
                    contentResolver.openFileDescriptor(fileUri, "w")!!
                        .use { recorder?.setOutputFile(it) }
                }
            } else if (isPathOnSD(recordingPath)) {
                var document = getDocumentFile(recordingPath.getParentPath())
                document = document?.createFile("", recordingPath.getFilenameFromPath())
                check(document != null) { "Failed to create document on SD Card" }
                resultUri = document.uri
                contentResolver.openFileDescriptor(document.uri, "w")!!
                    .use { recorder?.setOutputFile(it) }
            } else {
                recorder?.setOutputFile(recordingPath)
                resultUri = FileProvider.getUriForFile(
                    this, "${BuildConfig.APPLICATION_ID}.provider", File(recordingPath)
                )
            }

            recorder?.prepare()
            recorder?.start()
            duration = 0
            status = RECORDING_RUNNING
            broadcastRecorderInfo()
            startForeground(RECORDER_RUNNING_NOTIF_ID, showNotification())

            durationTimer = Timer()
            durationTimer.scheduleAtFixedRate(getDurationUpdateTask(), 1000, 1000)

            startAmplitudeUpdates()
        } catch (e: Exception) {
            if (isMediaStoreRecording && resultUri != null) {
                try {
                    contentResolver.delete(resultUri!!, null, null)
                } catch (_: Exception) {
                }
                resultUri = null
                isMediaStoreRecording = false
            }
            showErrorToast(e)
            stopRecording(failed = true)
        }
    }

    private fun stopRecording(failed: Boolean = false) {
        durationTimer.cancel()
        amplitudeTimer.cancel()
        status = RECORDING_STOPPED

        val pendingUri = if (isMediaStoreRecording) resultUri else null
        isMediaStoreRecording = false

        recorder?.apply {
            try {
                stop()
                release()
            } catch (
                @Suppress(
                    "TooGenericExceptionCaught",
                    "SwallowedException"
                ) e: RuntimeException
            ) {
                toast(R.string.recording_too_short)
            } catch (e: Exception) {
                showErrorToast(e)
                e.printStackTrace()
            }

            if (!failed) {
                ensureBackgroundThread {
                    if (pendingUri != null) {
                        finalizeMediaStoreRecording(pendingUri)
                    } else {
                        scanRecording()
                    }
                    EventBus.getDefault().post(Events.RecordingCompleted())
                }
            }
        }
        recorder = null
    }

    private fun finalizeMediaStoreRecording(uri: Uri) {
        try {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
            }
            contentResolver.update(uri, values, null, null)
            recordingSavedSuccessfully(uri)
        } catch (e: Exception) {
            showErrorToast(e)
        }
    }

    private fun cancelRecording() {
        durationTimer.cancel()
        amplitudeTimer.cancel()
        status = RECORDING_STOPPED

        recorder?.apply {
            try {
                stop()
                release()
            } catch (ignored: Exception) {
            }
        }
        recorder = null
        if (isRPlus()) {
            val uri = resultUri
            if (isMediaStoreRecording && uri != null) {
                contentResolver.delete(uri, null, null)
            } else {
                val recordingUri = createDocumentUriUsingFirstParentTreeUri(recordingPath)
                DocumentsContract.deleteDocument(contentResolver, recordingUri)
            }
        } else {
            File(recordingPath).delete()
        }
        isMediaStoreRecording = false
        resultUri = null
        EventBus.getDefault().post(Events.RecordingCompleted())
        stopSelf()
    }

    private fun broadcastRecorderInfo() {
        broadcastDuration()
        broadcastStatus()
        startAmplitudeUpdates()
    }

    @SuppressLint("DiscouragedApi")
    private fun startAmplitudeUpdates() {
        amplitudeTimer.cancel()
        amplitudeTimer = Timer()
        amplitudeTimer.scheduleAtFixedRate(getAmplitudeUpdateTask(), 0, AMPLITUDE_UPDATE_MS)
    }

    @SuppressLint("NewApi")
    private fun togglePause() {
        try {
            if (status == RECORDING_RUNNING) {
                recorder?.pause()
                status = RECORDING_PAUSED
            } else if (status == RECORDING_PAUSED) {
                recorder?.resume()
                status = RECORDING_RUNNING
            }
            broadcastStatus()
            startForeground(RECORDER_RUNNING_NOTIF_ID, showNotification())
        } catch (e: Exception) {
            showErrorToast(e)
        }
    }

    private fun scanRecording() {
        MediaScannerConnection.scanFile(
            this,
            arrayOf(recordingPath),
            arrayOf(recordingPath.getMimeType())
        ) { _, uri ->
            if (uri == null) {
                toast(org.fossify.commons.R.string.unknown_error_occurred)
                return@scanFile
            }
            recordingSavedSuccessfully(resultUri ?: uri)
        }
    }

    private fun recordingSavedSuccessfully(savedUri: Uri) {
        toast(R.string.recording_saved_successfully)
        EventBus.getDefault().post(Events.RecordingSaved(savedUri))
    }

    private fun getDurationUpdateTask() = object : TimerTask() {
        override fun run() {
            if (status == RECORDING_RUNNING) {
                duration++
                broadcastDuration()
            }
        }
    }

    private fun getAmplitudeUpdateTask() = object : TimerTask() {
        override fun run() {
            if (recorder != null) {
                try {
                    EventBus.getDefault()
                        .post(Events.RecordingAmplitude(recorder!!.getMaxAmplitude()))
                } catch (ignored: Exception) {
                }
            }
        }
    }

    private fun showNotification(): Notification {
        val channelId = "simple_recorder"
        val label = getString(R.string.app_name)
        val notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        NotificationChannel(channelId, label, NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null)
            notificationManager.createNotificationChannel(this)
        }

        val icon = R.drawable.ic_graphic_eq_vector
        val title = label
        val visibility = NotificationCompat.VISIBILITY_PUBLIC
        var text = getString(R.string.recording)
        if (status == RECORDING_PAUSED) {
            text += " (${getString(R.string.paused)})"
        }

        val builder = NotificationCompat.Builder(this, channelId)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(icon)
            .setContentIntent(getOpenAppIntent())
            .setPriority(NotificationManager.IMPORTANCE_DEFAULT)
            .setVisibility(visibility)
            .setSound(null)
            .setOngoing(true)
            .setAutoCancel(true)

        return builder.build()
    }

    private fun getOpenAppIntent(): PendingIntent {
        val intent = getLaunchIntent() ?: Intent(this, SplashActivity::class.java)
        return PendingIntent.getActivity(
            this,
            RECORDER_RUNNING_NOTIF_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun broadcastDuration() {
        EventBus.getDefault().post(Events.RecordingDuration(duration))
    }

    private fun broadcastStatus() {
        EventBus.getDefault().post(Events.RecordingStatus(status))
    }

    private fun recordMp3(): Boolean {
        return config.extension == EXTENSION_MP3
    }
}
