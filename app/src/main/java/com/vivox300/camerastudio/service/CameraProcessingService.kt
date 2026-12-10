package com.vivox300.camerastudio.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Binder
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import com.vivox300.camerastudio.CameraStudioApp
import com.vivox300.camerastudio.MainActivity
import com.vivox300.camerastudio.engine.HdrNightFusionEngine
import com.vivox300.camerastudio.engine.OpenSourceDepthMattingEngine
import com.vivox300.camerastudio.engine.PhotoFinishingEngine
import com.vivox300.camerastudio.engine.ZeissPortraitRenderer
import com.vivox300.camerastudio.model.CameraMode
import com.vivox300.camerastudio.model.CaptureJobConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue

class CameraProcessingService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): CameraProcessingService = this@CameraProcessingService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private lateinit var depthMattingEngine: OpenSourceDepthMattingEngine
    private val hdrNightEngine = HdrNightFusionEngine()
    private val portraitRenderer = ZeissPortraitRenderer()
    private val photoFinishingEngine = PhotoFinishingEngine()

    private data class QueuedJob(
        val frames: List<Bitmap>,
        val config: CaptureJobConfig,
        val onDone: (savedUri: String?) -> Unit
    )

    private val jobQueue = ConcurrentLinkedQueue<QueuedJob>()
    private var isWorkerRunning = false

    private val _progressPercent = MutableStateFlow(0)
    val progressPercent: StateFlow<Int> = _progressPercent.asStateFlow()

    private val _stageLabel = MutableStateFlow("")
    val stageLabel: StateFlow<String> = _stageLabel.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        depthMattingEngine = OpenSourceDepthMattingEngine(this)
    }

    fun getAiEngineSummary(): String {
        val hair = depthMattingEngine.hasHairOnnxModel()
        val depth = depthMattingEngine.hasDepthOnnxModel()
        return when {
            hair && depth -> "ONNX Neural Hair + Depth V2 Active"
            hair -> "ONNX Neural Hair + Built-in Depth"
            depth -> "Built-in Hair + ONNX Depth V2"
            else -> "Built-in Guided Matting Engine"
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Only enter foreground when actively processing a capture job
        if (_isBusy.value || jobQueue.isNotEmpty()) {
            startForeground(
                CameraStudioApp.NOTIFICATION_ID,
                buildProgressNotification(_progressPercent.value.coerceAtLeast(2), "Processing photo...")
            )
        }
        return START_NOT_STICKY
    }

    fun enqueueBurstCapture(
        frames: List<Bitmap>,
        config: CaptureJobConfig,
        onDone: (savedUri: String?) -> Unit
    ) {
        jobQueue.add(QueuedJob(frames, config, onDone))
        _isBusy.value = true
        startForeground(
            CameraStudioApp.NOTIFICATION_ID,
            buildProgressNotification(3, "Queued ${frames.size} frame(s)...")
        )

        if (!isWorkerRunning) {
            isWorkerRunning = true
            serviceScope.launch { drainQueue() }
        }
    }

    private suspend fun drainQueue() {
        while (true) {
            val next = jobQueue.poll()
            if (next == null) {
                isWorkerRunning = false
                _isBusy.value = false
                _progressPercent.value = 100
                _stageLabel.value = "Completed"
                updateNotification(100, "Photo saved (100%)", ongoing = false)
                stopForeground(STOP_FOREGROUND_DETACH)
                break
            }

            _isBusy.value = true
            _progressPercent.value = 5
            _stageLabel.value = "Starting ${next.config.mode.label} pipeline..."
            updateNotification(5, _stageLabel.value, ongoing = true)

            val savedUri = runPipelineForJob(next)
            next.onDone(savedUri)
        }
    }

    private fun runPipelineForJob(job: QueuedJob): String? {
        val cfg = job.config
        var workingBitmap = job.frames.first()

        fun reportProgress(label: String, pct: Int) {
            val bounded = pct.coerceIn(0, 100)
            _stageLabel.value = label
            _progressPercent.value = bounded
            updateNotification(bounded, "$label ($bounded%)", ongoing = true)
        }

        reportProgress("Preparing ${job.frames.size} captured frame(s)...", 10)

        // Stage 1: Multi-Frame HDR+ / Night Fusion
        if (job.frames.size > 1 || cfg.mode == CameraMode.NIGHT || cfg.hdrEnabled || cfg.mode == CameraMode.PRO) {
            val fused = hdrNightEngine.fuseFrames(
                frames = job.frames,
                mode = cfg.mode,
                hdrEnabled = cfg.hdrEnabled,
                proSettings = cfg.proSettings,
                onProgress = { label, pct -> reportProgress(label, pct) }
            )
            workingBitmap = fused
        }

        // Stage 2: Portrait Depth + Hair Cutout + ZEISS Bokeh OR Optical/Color Finishing
        if (cfg.mode == CameraMode.PORTRAIT) {
            val matting = depthMattingEngine.computeMattingAndDepth(
                bitmap = workingBitmap,
                onProgress = { label, pct -> reportProgress(label, pct) }
            )
            workingBitmap = portraitRenderer.renderPortrait(
                source = workingBitmap,
                matting = matting,
                style = cfg.zeissStyle,
                lighting = cfg.lightingEffect,
                focalLength = cfg.focalLength,
                apertureFStop = cfg.apertureFStop,
                skinSoftness = cfg.skinSoftness,
                cineFlareEnabled = cfg.cineFlareEnabled,
                onProgress = { label, pct -> reportProgress(label, pct) }
            )
        }

        // Stage 3: Chromatic Aberration Cleanup & Edge-Aware Sharpening
        workingBitmap = photoFinishingEngine.finishImage(
            source = workingBitmap,
            mode = cfg.mode,
            proSettings = cfg.proSettings,
            onProgress = { label, pct -> reportProgress(label, pct) }
        )

        reportProgress("Saving photo to gallery...", 95)
        val uri = saveBitmapToMediaStore(this, workingBitmap, cfg.mode.label)
        reportProgress("Done", 100)
        return uri
    }

    private fun saveBitmapToMediaStore(context: Context, bitmap: Bitmap, modeTag: String): String? {
        val resolver = context.contentResolver
        val filename = "VivoX300_${modeTag}_${System.currentTimeMillis()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/VivoX300CameraStudio")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(itemUri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(itemUri, values, null, null)
            itemUri.toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun buildProgressNotification(percent: Int, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CameraStudioApp.CHANNEL_PROCESSING_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Vivo X300 Camera Processing — $percent%")
            .setContentText(text)
            .setContentIntent(pendingIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(percent < 100)
            .setProgress(100, percent.coerceIn(0, 100), false)
            .build()
    }

    private fun updateNotification(percent: Int, text: String, ongoing: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(this, CameraStudioApp.CHANNEL_PROCESSING_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Camera Processing — $percent%")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setProgress(100, percent.coerceIn(0, 100), false)
            .build()
        nm.notify(CameraStudioApp.NOTIFICATION_ID, notif)
    }

    override fun onDestroy() {
        depthMattingEngine.close()
        serviceScope.cancel()
        super.onDestroy()
    }
}
