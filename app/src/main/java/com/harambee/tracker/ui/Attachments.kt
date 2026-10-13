package com.harambee.tracker.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

/** Receipt photos and voice notes, stored inside the app (files/attachments) and referenced by file name. */
object AttachmentFiles {
    fun dir(context: Context) = File(context.filesDir, "attachments").apply { mkdirs() }
    fun file(context: Context, name: String) = File(dir(context), name)

    /** Copies and shrinks a picked or taken photo (long side 1600 px, JPEG) so receipts stay small. */
    fun savePhoto(context: Context, uri: Uri): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 3200) sample *= 2
        val bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val scale = 1600f / maxOf(bitmap.width, bitmap.height)
        val sized = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true) else bitmap
        val name = "photo-${UUID.randomUUID()}.jpg"
        file(context, name).outputStream().use { sized.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        name
    }.getOrNull()

    fun thumbnail(context: Context, name: String, size: Int = 360): Bitmap? = runCatching {
        val f = file(context, name)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > size * 2) sample *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    fun delete(context: Context, name: String?) {
        if (name != null) file(context, name).delete()
    }
}

/** Photo (camera or gallery) and voice note controls for an expense or a contribution. */
@Composable
fun AttachmentsEditor(photo: String?, voice: String?, onPhoto: (String?) -> Unit, onVoice: (String?) -> Unit) {
    val context = LocalContext.current
    var showPhoto by remember { mutableStateOf(false) }
    val cameraUri = remember {
        val f = File(File(context.cacheDir, "camera").apply { mkdirs() }, "capture.jpg")
        FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) AttachmentFiles.savePhoto(context, cameraUri)?.let { AttachmentFiles.delete(context, photo); onPhoto(it) }
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) AttachmentFiles.savePhoto(context, uri)?.let { AttachmentFiles.delete(context, photo); onPhoto(it) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Receipt / slip", style = MaterialTheme.typography.titleSmall)
        if (photo != null) {
            val thumb = remember(photo) { AttachmentFiles.thumbnail(context, photo) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                thumb?.let {
                    Image(
                        it.asImageBitmap(), contentDescription = "Receipt photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(88.dp).clip(RoundedCornerShape(8.dp)).clickable { showPhoto = true },
                    )
                }
                TextButton(onClick = { AttachmentFiles.delete(context, photo); onPhoto(null) }) { Text("Remove photo") }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { takePicture.launch(cameraUri) }) { Text("📷 Take photo") }
                OutlinedButton(onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Choose photo") }
            }
        }
        VoiceNote(voice, onVoice)
    }

    if (showPhoto && photo != null) {
        val full = remember(photo) { AttachmentFiles.thumbnail(context, photo, 1600) }
        AlertDialog(
            onDismissRequest = { showPhoto = false },
            text = { full?.let { Image(it.asImageBitmap(), "Receipt photo", modifier = Modifier.fillMaxWidth()) } },
            confirmButton = { TextButton(onClick = { showPhoto = false }) { Text("Close") } },
        )
    }
}

/** Record / play / remove a short voice note (e.g. "paid the fundi for the tent, receipt to follow"). */
@Composable
private fun VoiceNote(voice: String?, onVoice: (String?) -> Unit) {
    val context = LocalContext.current
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingName by remember { mutableStateOf<String?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }

    fun startRecording() {
        val name = "voice-${UUID.randomUUID()}.m4a"
        val r = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder())
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64_000)
            r.setOutputFile(AttachmentFiles.file(context, name).path)
            r.prepare()
            r.start()
            recorder = r
            recordingName = name
        } catch (e: Exception) {
            r.release()
            Toast.makeText(context, "Couldn't start recording", Toast.LENGTH_SHORT).show()
        }
    }

    fun stopRecording() {
        val r = recorder ?: return
        val name = recordingName
        runCatching { r.stop() }.onFailure { AttachmentFiles.delete(context, name) }
        r.release()
        recorder = null
        recordingName = null
        if (name != null && AttachmentFiles.file(context, name).length() > 0) {
            AttachmentFiles.delete(context, voice)
            onVoice(name)
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) startRecording() }

    DisposableEffect(Unit) {
        onDispose {
            recorder?.let { runCatching { it.stop() }; it.release() }
            player?.release()
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            recorder != null -> OutlinedButton(onClick = { stopRecording() }) { Text("⏹ Stop recording") }
            voice != null -> {
                OutlinedButton(onClick = {
                    player?.release()
                    player = MediaPlayer().apply {
                        runCatching {
                            setDataSource(AttachmentFiles.file(context, voice).path)
                            prepare()
                            start()
                        }
                    }
                }) { Text("▶ Play voice note") }
                TextButton(onClick = { player?.release(); player = null; AttachmentFiles.delete(context, voice); onVoice(null) }) { Text("Remove") }
            }
            else -> OutlinedButton(onClick = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                else micPermission.launch(Manifest.permission.RECORD_AUDIO)
            }) { Text("🎙 Record voice note") }
        }
    }
}
