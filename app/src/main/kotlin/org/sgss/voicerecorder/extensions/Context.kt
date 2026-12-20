package org.sgss.voicerecorder.extensions

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.graphics.createBitmap
import androidx.documentfile.provider.DocumentFile
import org.fossify.commons.extensions.createFirstParentTreeUri
import org.fossify.commons.extensions.createSAFDirectorySdk30
import org.fossify.commons.extensions.getDocumentSdk30
import org.fossify.commons.extensions.getDoesFilePathExistSdk30
import org.fossify.commons.extensions.getDuration
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getMimeType
import org.fossify.commons.extensions.getParentPath
import org.fossify.commons.extensions.getSAFDocumentId
import org.fossify.commons.extensions.hasProperStoredFirstParentUri
import org.fossify.commons.extensions.internalStoragePath
import org.fossify.commons.extensions.isAudioFast
import org.fossify.commons.helpers.isQPlus
import org.fossify.commons.helpers.isRPlus
import org.sgss.voicerecorder.R
import org.sgss.voicerecorder.helpers.Config
import org.sgss.voicerecorder.helpers.DEFAULT_RECORDINGS_FOLDER
import org.sgss.voicerecorder.helpers.IS_RECORDING
import org.sgss.voicerecorder.helpers.MyWidgetRecordDisplayProvider
import org.sgss.voicerecorder.helpers.TOGGLE_WIDGET_UI
import org.sgss.voicerecorder.models.Recording
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

val Context.config: Config get() = Config.newInstance(applicationContext)

val Context.trashFolder
    get() = "${config.saveRecordingsFolder}/.trash"

fun Uri.isMediaStoreUri(): Boolean = authority == MediaStore.AUTHORITY

fun Context.isDefaultMediaStoreFolder(folder: String = config.saveRecordingsFolder): Boolean {
    return isRPlus() && (
        folder == getDefaultRecordingsFolder() ||
            folder == "$internalStoragePath/${Environment.DIRECTORY_MUSIC}/$DEFAULT_RECORDINGS_FOLDER"
        )
}

fun Context.drawableToBitmap(drawable: Drawable): Bitmap {
    val size = (60 * resources.displayMetrics.density).toInt()
    val mutableBitmap = createBitmap(size, size)
    val canvas = Canvas(mutableBitmap)
    drawable.setBounds(0, 0, size, size)
    drawable.draw(canvas)
    return mutableBitmap
}

fun Context.updateWidgets(isRecording: Boolean) {
    val widgetIDs = AppWidgetManager.getInstance(applicationContext)
        ?.getAppWidgetIds(
            ComponentName(
                applicationContext,
                MyWidgetRecordDisplayProvider::class.java
            )
        ) ?: return

    if (widgetIDs.isNotEmpty()) {
        Intent(applicationContext, MyWidgetRecordDisplayProvider::class.java).apply {
            action = TOGGLE_WIDGET_UI
            putExtra(IS_RECORDING, isRecording)
            sendBroadcast(this)
        }
    }
}

fun Context.getOrCreateTrashFolder(): String {
    val folder = File(trashFolder)
    if (!folder.exists()) {
        folder.mkdir()
    }

    return trashFolder
}

fun Context.getDefaultRecordingsFolder(): String {
    val defaultPath = getDefaultRecordingsRelativePath()
    return "$internalStoragePath/$defaultPath"
}

fun Context.getDefaultRecordingsRelativePath(): String {
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> Environment.DIRECTORY_RECORDINGS
        isQPlus() -> "${Environment.DIRECTORY_MUSIC}/$DEFAULT_RECORDINGS_FOLDER"
        else -> getString(R.string.app_name)
    }
}

fun Context.getMediaStoreRelativePath(folder: String = config.saveRecordingsFolder): String {
    val prefix = "${internalStoragePath.trimEnd('/')}/"
    val relative = if (folder.startsWith(prefix)) {
        folder.removePrefix(prefix)
    } else {
        getDefaultRecordingsRelativePath()
    }.trim('/')
    return "$relative/"
}

fun getAudioMimeType(filename: String): String {
    return when (filename.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "ogg", "opus" -> "audio/ogg"
        else -> "audio/mp4"
    }
}

fun Context.insertMediaStoreRecording(
    displayName: String,
    folder: String = config.saveRecordingsFolder
): Uri? {
    if (!isRPlus()) return null
    val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val values = ContentValues().apply {
        put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
        put(MediaStore.Audio.Media.MIME_TYPE, getAudioMimeType(displayName))
        put(MediaStore.Audio.Media.RELATIVE_PATH, getMediaStoreRelativePath(folder))
        put(MediaStore.Audio.Media.IS_PENDING, 1)
    }
    return contentResolver.insert(collection, values)
}

fun Context.hasRecordings(): Boolean {
    val recordingsFolder = config.saveRecordingsFolder
    return if (isRPlus()) {
        if (hasProperStoredFirstParentUri(recordingsFolder)) {
            getDocumentSdk30(recordingsFolder)
                ?.listFiles()
                ?.any { it.isAudioRecording() }
                ?: false
        } else {
            getMediaStoreRecordings(trashed = false).isNotEmpty()
        }
    } else {
        File(recordingsFolder)
            .listFiles()
            ?.any { it.isAudioFast() }
            ?: false
    }
}

fun Context.getAllRecordings(trashed: Boolean = false): ArrayList<Recording> {
    return if (isRPlus()) {
        if (hasProperStoredFirstParentUri(config.saveRecordingsFolder)) {
            val recordings = arrayListOf<Recording>()
            recordings.addAll(getRecordings(trashed))
            if (trashed) {
                // Return recordings trashed using MediaStore, this won't be needed in the future
                @Suppress("DEPRECATION")
                recordings.addAll(getMediaStoreTrashedRecordings())
            }
            recordings
        } else {
            getMediaStoreRecordings(trashed)
        }
    } else {
        getLegacyRecordings(trashed)
    }
}

private fun Context.getMediaStoreRecordings(trashed: Boolean = false): ArrayList<Recording> {
    val recordings = ArrayList<Recording>()
    if (!isRPlus()) return recordings

    val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val relativeWithSlash = getMediaStoreRelativePath(config.saveRecordingsFolder)
    val relativeWithoutSlash = relativeWithSlash.trimEnd('/')
    val projection = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.DISPLAY_NAME,
        MediaStore.Audio.Media.DATE_MODIFIED,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.SIZE
    )
    val selection =
        "(${MediaStore.Audio.Media.RELATIVE_PATH} = ? OR ${MediaStore.Audio.Media.RELATIVE_PATH} = ?) AND ${MediaStore.Audio.Media.IS_PENDING} = 0"
    val selectionArgs = arrayOf(relativeWithSlash, relativeWithoutSlash)
    val queryArgs = Bundle().apply {
        putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
        putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
        putInt(
            MediaStore.QUERY_ARG_MATCH_TRASHED,
            if (trashed) MediaStore.MATCH_ONLY else MediaStore.MATCH_EXCLUDE
        )
    }

    try {
        contentResolver.query(collection, projection, queryArgs, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val dateIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
            val durationIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIdx)
                val rawName = cursor.getString(nameIdx) ?: continue
                val title = if (trashed) {
                    "^\\.trashed-\\d+-".toRegex().replace(rawName, "")
                } else {
                    rawName
                }
                val contentUri = ContentUris.withAppendedId(collection, id)
                val timestamp = cursor.getLong(dateIdx) * 1000L
                val durationSec = (cursor.getLong(durationIdx) / 1000.0).roundToInt()
                val size = cursor.getLong(sizeIdx).toInt()
                recordings.add(
                    Recording(
                        id = contentUri.toString().hashCode(),
                        title = title,
                        path = contentUri.toString(),
                        timestamp = timestamp,
                        duration = durationSec,
                        size = size
                    )
                )
            }
        }
    } catch (_: Exception) {
    }
    return recordings
}

private fun Context.getRecordings(trashed: Boolean = false): ArrayList<Recording> {
    val recordings = ArrayList<Recording>()
    val folder = if (trashed) trashFolder else config.saveRecordingsFolder
    val files = getDocumentSdk30(folder)?.listFiles() ?: return recordings
    files.forEach { file ->
        if (file.isAudioRecording()) {
            recordings.add(
                readRecordingFromFile(file)
            )
        }
    }

    return recordings
}

@Deprecated(
    message = "Use getRecordings instead. This method is only here for backward compatibility.",
    replaceWith = ReplaceWith("getRecordings(trashed = true)")
)
private fun Context.getMediaStoreTrashedRecordings(): ArrayList<Recording> {
    val recordings = ArrayList<Recording>()
    val folder = config.saveRecordingsFolder
    val documentFiles = getDocumentSdk30(folder)?.listFiles() ?: return recordings
    documentFiles.forEach { file ->
        if (file.isTrashedMediaStoreRecording()) {
            val recording = readRecordingFromFile(file)
            recordings.add(
                recording.copy(
                    title = "^\\.trashed-\\d+-".toRegex().replace(file.name!!, "")
                )
            )
        }
    }

    return recordings
}

private fun Context.getLegacyRecordings(trashed: Boolean = false): ArrayList<Recording> {
    val recordings = ArrayList<Recording>()
    val folder = if (trashed) {
        trashFolder
    } else {
        config.saveRecordingsFolder
    }

    val files = File(folder).listFiles() ?: return recordings
    files.filter { it.isAudioFast() }.forEach {
        val id = it.hashCode()
        val title = it.name
        val path = it.absolutePath
        val timestamp = it.lastModified()
        val duration = getDuration(it.absolutePath) ?: 0
        val size = it.length().toInt()
        recordings.add(
            Recording(
                id = id,
                title = title,
                path = path,
                timestamp = timestamp,
                duration = duration,
                size = size
            )
        )
    }

    return recordings
}

private fun Context.readRecordingFromFile(file: DocumentFile): Recording {
    val id = file.hashCode()
    val title = file.name!!
    val path = file.uri.toString()
    val timestamp = file.lastModified()
    val duration = getDurationFromUri(file.uri)
    val size = file.length().toInt()
    return Recording(
        id = id,
        title = title,
        path = path,
        timestamp = timestamp,
        duration = duration.toInt(),
        size = size
    )
}

private fun Context.getDurationFromUri(uri: Uri): Long {
    return try {
        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(this, uri)
        val time = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!
        (time.toLong() / 1000.toDouble()).roundToLong()
    } catch (e: Exception) {
        0L
    }
}

// Based on common's `Context.createSAFFileSdk30` extension
fun Context.createDocumentFile(path: String): Uri? {
    return try {
        val treeUri = createFirstParentTreeUri(path)
        val parentPath = path.getParentPath()
        if (!getDoesFilePathExistSdk30(parentPath)) {
            createSAFDirectorySdk30(parentPath)
        }

        val documentId = getSAFDocumentId(parentPath)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
        DocumentsContract.createDocument(
            contentResolver,
            parentUri,
            path.getMimeType(),
            path.getFilenameFromPath()
        )
    } catch (@Suppress("SwallowedException") e: IllegalStateException) {
        null
    }
}

// move to commons in the future
fun Context.getFormattedFilename(): String {
    val pattern = config.filenamePattern
    val calendar = Calendar.getInstance()
    val year = calendar.get(Calendar.YEAR).toString()
    val month = String.format(Locale.ROOT, "%02d", calendar.get(Calendar.MONTH) + 1)
    val day = String.format(Locale.ROOT, "%02d", calendar.get(Calendar.DAY_OF_MONTH))
    val hour = String.format(Locale.ROOT, "%02d", calendar.get(Calendar.HOUR_OF_DAY))
    val minute = String.format(Locale.ROOT, "%02d", calendar.get(Calendar.MINUTE))
    val second = String.format(Locale.ROOT, "%02d", calendar.get(Calendar.SECOND))

    return pattern
        .replace("%Y", year, false)
        .replace("%M", month, false)
        .replace("%D", day, false)
        .replace("%h", hour, false)
        .replace("%m", minute, false)
        .replace("%s", second, false)
}
