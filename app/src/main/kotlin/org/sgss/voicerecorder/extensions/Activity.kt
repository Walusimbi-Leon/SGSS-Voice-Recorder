package org.sgss.voicerecorder.extensions

import android.app.Activity
import android.content.ContentValues
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.view.WindowManager
import androidx.core.net.toUri
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.dialogs.FilePickerDialog
import org.fossify.commons.extensions.createDocumentUriUsingFirstParentTreeUri
import org.fossify.commons.extensions.createSAFDirectorySdk30
import org.fossify.commons.extensions.deleteFile
import org.fossify.commons.extensions.getDoesFilePathExistSdk30
import org.fossify.commons.extensions.hasProperStoredFirstParentUri
import org.fossify.commons.extensions.toFileDirItem
import org.fossify.commons.helpers.DAY_SECONDS
import org.fossify.commons.helpers.MONTH_SECONDS
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.helpers.isRPlus
import org.fossify.commons.models.FileDirItem
import org.sgss.voicerecorder.dialogs.MoveRecordingsDialog
import org.sgss.voicerecorder.dialogs.StoragePermissionDialog
import org.sgss.voicerecorder.models.Recording
import java.io.File

fun Activity.setKeepScreenAwake(keepScreenOn: Boolean) {
    if (keepScreenOn) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

fun BaseSimpleActivity.ensureStoragePermission(callback: (result: Boolean) -> Unit) {
    if (isRPlus() &&
        !isDefaultMediaStoreFolder(config.saveRecordingsFolder) &&
        !hasProperStoredFirstParentUri(config.saveRecordingsFolder)
    ) {
        StoragePermissionDialog(this) {
            launchFolderPicker(config.saveRecordingsFolder) { newPath ->
                if (!newPath.isNullOrEmpty()) {
                    config.saveRecordingsFolder = newPath
                    callback(true)
                } else {
                    callback(false)
                }
            }
        }
    } else {
        callback(true)
    }
}

fun BaseSimpleActivity.pickRecordingsFolder(onFolderChanged: (() -> Unit)? = null) {
    val currentFolder = config.saveRecordingsFolder
    launchFolderPicker(currentFolder) { newFolder ->
        if (!newFolder.isNullOrEmpty()) {
            ensureBackgroundThread {
                val hasRecordings = hasRecordings()
                runOnUiThread {
                    if (newFolder != currentFolder && hasRecordings) {
                        MoveRecordingsDialog(
                            activity = this,
                            previousFolder = currentFolder,
                            newFolder = newFolder
                        ) {
                            config.saveRecordingsFolder = newFolder
                            onFolderChanged?.invoke()
                        }
                    } else {
                        config.saveRecordingsFolder = newFolder
                        onFolderChanged?.invoke()
                    }
                }
            }
        }
    }
}

fun BaseSimpleActivity.launchFolderPicker(
    currentPath: String,
    callback: (newPath: String?) -> Unit
) {
    FilePickerDialog(
        activity = this,
        currPath = currentPath,
        pickFile = false,
        showFAB = true,
        showRationale = false
    ) { path ->
        handleSAFDialog(path) { grantedSAF ->
            if (!grantedSAF) {
                callback(null)
                return@handleSAFDialog
            }

            handleSAFDialogSdk30(path, showRationale = false) { grantedSAF30 ->
                if (!grantedSAF30) {
                    callback(null)
                    return@handleSAFDialogSdk30
                }
                callback(path)
            }
        }
    }
}

fun BaseSimpleActivity.deleteRecordings(
    recordingsToRemove: Collection<Recording>,
    callback: (success: Boolean) -> Unit
) {
    ensureBackgroundThread {
        if (isRPlus()) {
            val resolver = contentResolver
            recordingsToRemove.forEach {
                val uri = it.path.toUri()
                if (uri.isMediaStoreUri()) {
                    resolver.delete(uri, null, null)
                } else {
                    DocumentsContract.deleteDocument(resolver, uri)
                }
            }
        } else {
            recordingsToRemove.forEach {
                val fileDirItem = File(it.path).toFileDirItem(this)
                deleteFile(fileDirItem)
            }
        }
        callback(true)
    }
}

fun BaseSimpleActivity.trashRecordings(
    recordingsToMove: Collection<Recording>,
    callback: (success: Boolean) -> Unit
) {
    if (isRPlus() && recordingsToMove.any { it.path.toUri().isMediaStoreUri() }) {
        setMediaStoreTrashed(recordingsToMove, trashed = true, callback = callback)
    } else {
        moveRecordings(
            recordingsToMove = recordingsToMove,
            sourceParent = config.saveRecordingsFolder,
            destinationParent = getOrCreateTrashFolder(),
            callback = callback
        )
    }
}

fun BaseSimpleActivity.restoreRecordings(
    recordingsToRestore: Collection<Recording>,
    callback: (success: Boolean) -> Unit
) {
    if (isRPlus() && recordingsToRestore.any { it.path.toUri().isMediaStoreUri() }) {
        setMediaStoreTrashed(recordingsToRestore, trashed = false, callback = callback)
    } else {
        moveRecordings(
            recordingsToMove = recordingsToRestore,
            sourceParent = getOrCreateTrashFolder(),
            destinationParent = config.saveRecordingsFolder,
            callback = callback
        )
    }
}

private fun BaseSimpleActivity.setMediaStoreTrashed(
    recordings: Collection<Recording>,
    trashed: Boolean,
    callback: (success: Boolean) -> Unit
) {
    ensureBackgroundThread {
        if (isRPlus()) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_TRASHED, if (trashed) 1 else 0)
            }
            recordings.forEach { recording ->
                val uri = recording.path.toUri()
                try {
                    contentResolver.update(uri, values, null, null)
                } catch (_: Exception) {
                    if (trashed) {
                        contentResolver.delete(uri, null, null)
                    }
                }
            }
        }
        callback(true)
    }
}

fun BaseSimpleActivity.moveRecordings(
    recordingsToMove: Collection<Recording>,
    sourceParent: String,
    destinationParent: String,
    callback: (success: Boolean) -> Unit
) {
    if (isRPlus()) {
        moveRecordingsSAF(
            recordings = recordingsToMove,
            sourceParent = sourceParent,
            destinationParent = destinationParent,
            callback = callback
        )
    } else {
        moveRecordingsLegacy(
            recordings = recordingsToMove,
            sourceParent = sourceParent,
            destinationParent = destinationParent,
            callback = callback
        )
    }
}

private fun BaseSimpleActivity.moveRecordingsSAF(
    recordings: Collection<Recording>,
    sourceParent: String,
    destinationParent: String,
    callback: (success: Boolean) -> Unit
) {
    ensureBackgroundThread {
        val contentResolver = contentResolver
        val destHasSaf = hasProperStoredFirstParentUri(destinationParent)
        val sourceHasSaf = hasProperStoredFirstParentUri(sourceParent)
        if (destHasSaf && !getDoesFilePathExistSdk30(destinationParent)) {
            createSAFDirectorySdk30(destinationParent)
        }

        recordings.forEach { recording ->
            val sourceUri = recording.path.toUri()
            val canFastMove =
                sourceHasSaf && destHasSaf && !sourceUri.isMediaStoreUri()
            if (canFastMove) {
                try {
                    val sourceParentDocumentUri = createDocumentUriUsingFirstParentTreeUri(sourceParent)
                    val destinationParentDocumentUri =
                        createDocumentUriUsingFirstParentTreeUri(destinationParent)
                    DocumentsContract.moveDocument(
                        contentResolver,
                        sourceUri,
                        sourceParentDocumentUri,
                        destinationParentDocumentUri
                    )
                    return@forEach
                } catch (@Suppress("SwallowedException") e: IllegalStateException) {
                    // Fall through to stream copy
                }
            }

            try {
                val targetUri = if (destHasSaf) {
                    val targetPath = File(destinationParent, recording.title).absolutePath
                    createDocumentFile(targetPath)
                } else {
                    insertMediaStoreRecording(recording.title, destinationParent)
                } ?: return@forEach

                contentResolver.openInputStream(sourceUri)?.use { inputStream ->
                    contentResolver.openOutputStream(targetUri)?.use { outputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
                if (targetUri.isMediaStoreUri()) {
                    val values = ContentValues().apply {
                        put(MediaStore.Audio.Media.IS_PENDING, 0)
                    }
                    contentResolver.update(targetUri, values, null, null)
                }
                if (sourceUri.isMediaStoreUri()) {
                    contentResolver.delete(sourceUri, null, null)
                } else {
                    DocumentsContract.deleteDocument(contentResolver, sourceUri)
                }
            } catch (_: Exception) {
            }
        }
        callback(true)
    }
}

private fun BaseSimpleActivity.moveRecordingsLegacy(
    recordings: Collection<Recording>,
    sourceParent: String,
    destinationParent: String,
    callback: (success: Boolean) -> Unit
) {
    copyMoveFilesTo(
        fileDirItems = recordings
            .map { File(it.path).toFileDirItem(this) }
            .toMutableList() as ArrayList<FileDirItem>,
        source = sourceParent,
        destination = destinationParent,
        isCopyOperation = false,
        copyPhotoVideoOnly = false,
        copyHidden = false
    ) {
        callback(true)
    }
}

fun BaseSimpleActivity.deleteTrashedRecordings() {
    deleteRecordings(getAllRecordings(trashed = true)) {}
}

fun BaseSimpleActivity.deleteExpiredTrashedRecordings() {
    if (
        config.useRecycleBin &&
        config.lastRecycleBinCheck < System.currentTimeMillis() - DAY_SECONDS * 1000
    ) {
        config.lastRecycleBinCheck = System.currentTimeMillis()
        ensureBackgroundThread {
            try {
                val recordingsToRemove = getAllRecordings(trashed = true)
                    .filter { it.timestamp < System.currentTimeMillis() - MONTH_SECONDS * 1000L }
                if (recordingsToRemove.isNotEmpty()) {
                    deleteRecordings(recordingsToRemove) {}
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
}
