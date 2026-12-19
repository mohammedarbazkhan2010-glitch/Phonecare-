package com.phonecare.media

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner

object MediaSessionManager {
    private var audioRecord: AudioRecord? = null
    private var recordingThread: Thread? = null
    @Volatile private var recording = false
    private var cameraProvider: ProcessCameraProvider? = null

    @SuppressLint("MissingPermission")
    fun startMic(): Boolean {
        return try {
            val sampleRate = 44100
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            audioRecord = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )
            audioRecord?.startRecording()
            recording = true
            recordingThread = Thread {
                val buffer = ByteArray(minBuf)
                while (recording) {
                    val read = audioRecord?.read(buffer, 0, buffer.size) ?: -1
                    if (read <= 0) break
                }
            }.also { it.start() }
            true
        } catch (e: Exception) {
            false
        }
    }

    fun stopMic() {
        recording = false
        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null
        recordingThread?.interrupt()
        recordingThread = null
    }

    @SuppressLint("MissingPermission")
    fun startCamera(context: Context, lifecycleOwner: LifecycleOwner): Boolean {
        return try {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                try {
                    val provider = future.get()
                    cameraProvider = provider
                    val preview = Preview.Builder().build()
                    val selector = CameraSelector.DEFAULT_BACK_CAMERA
                    provider.unbindAll()
                    provider.bindToLifecycle(lifecycleOwner, selector, preview)
                } catch (_: Exception) {}
            }, ContextCompat.getMainExecutor(context))
            true
        } catch (e: Exception) {
            false
        }
    }

    fun stopCamera() {
        try {
            cameraProvider?.unbindAll()
        } catch (_: Exception) {}
        cameraProvider = null
    }
}
