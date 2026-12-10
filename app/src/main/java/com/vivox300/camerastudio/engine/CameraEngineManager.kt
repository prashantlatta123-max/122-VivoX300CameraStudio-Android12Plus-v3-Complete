package com.vivox300.camerastudio.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.RggbChannelVector
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.exifinterface.media.ExifInterface
import com.vivox300.camerastudio.model.CameraHardwareCapabilities
import com.vivox300.camerastudio.model.CameraMode
import com.vivox300.camerastudio.model.ProManualSettings
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ln
import kotlin.math.max

/**
 * Hardware-Adaptive Camera2 API Controller for Android 12+ (Moto G31 & all modern devices).
 * - Reuses the exact session `previewSurface` across Pro slider changes (prevents Surface mismatch crashes).
 * - Applies EXIF orientation rotation automatically so portrait shots never save sideways.
 * - Caps decode dimensions safely (`3072px` max edge) to avoid OutOfMemoryError on 6GB RAM phones.
 */
class CameraEngineManager(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurfaceTexture: SurfaceTexture? = null
    private var previewSurface: Surface? = null
    private var activeCapabilities = CameraHardwareCapabilities()
    private var activeFpsRange: Range<Int>? = null

    fun startBackgroundThread() {
        if (backgroundThread != null) return
        val thread = HandlerThread("VivoX300Camera2Thread").apply { start() }
        backgroundThread = thread
        backgroundHandler = Handler(thread.looper)
    }

    fun stopBackgroundThread() {
        closeCamera()
        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join()
        } catch (_: InterruptedException) {
        }
        backgroundThread = null
        backgroundHandler = null
    }

    fun selectCameraId(preferFront: Boolean): String? {
        val targetFacing = if (preferFront) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        return try {
            cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.LENS_FACING) == targetFacing
            } ?: cameraManager.cameraIdList.firstOrNull()
        } catch (_: CameraAccessException) {
            null
        }
    }

    fun readHardwareCapabilities(preferFront: Boolean): CameraHardwareCapabilities {
        val cameraId = selectCameraId(preferFront) ?: return CameraHardwareCapabilities()
        return try {
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val minFocus = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 10f
            val evRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
            val hasManual = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)

            CameraHardwareCapabilities(
                minIso = (isoRange?.lower ?: 100).coerceAtLeast(50),
                maxIso = (isoRange?.upper ?: 3200).coerceIn(400, 12800),
                minExposureMs = ((expRange?.lower ?: 250_000L) / 1_000_000f).coerceAtLeast(0.25f),
                maxExposureMs = ((expRange?.upper ?: 500_000_000L) / 1_000_000f).coerceIn(50f, 4000f),
                minFocusDiopters = minFocus.coerceAtLeast(0.1f),
                minEvStep = evRange?.lower ?: -6,
                maxEvStep = evRange?.upper ?: 6,
                supportsManualSensor = hasManual
            ).also { activeCapabilities = it }
        } catch (_: Exception) {
            CameraHardwareCapabilities()
        }
    }

    @SuppressLint("MissingPermission")
    fun openCameraAndPreview(
        surfaceTexture: SurfaceTexture,
        preferFront: Boolean,
        mode: CameraMode,
        proSettings: ProManualSettings,
        onCapabilitiesReady: (CameraHardwareCapabilities) -> Unit,
        onError: (String) -> Unit
    ) {
        previewSurfaceTexture = surfaceTexture
        val cameraId = selectCameraId(preferFront)
        val caps = readHardwareCapabilities(preferFront)
        onCapabilitiesReady(caps)

        if (cameraId == null) {
            onError("No camera device found; using studio preview")
            return
        }

        val handler = backgroundHandler ?: return
        closeCamera()

        try {
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val previewSize: Size = map?.getOutputSizes(SurfaceTexture::class.java)?.firstOrNull {
                it.width in 640..1920 && it.height in 480..1080
            } ?: Size(1280, 720)

            val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            activeFpsRange = fpsRanges?.firstOrNull { it.upper == 30 && it.lower >= 15 }
                ?: fpsRanges?.lastOrNull()

            val captureSize: Size = map?.getOutputSizes(ImageFormat.JPEG)?.firstOrNull {
                it.width in 1280..3264
            } ?: Size(1920, 1080)

            imageReader = ImageReader.newInstance(
                captureSize.width,
                captureSize.height,
                ImageFormat.JPEG,
                6
            )

            cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    cameraDevice = device
                    createSession(device, previewSize, mode, proSettings, onError)
                }

                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    cameraDevice = null
                }

                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    cameraDevice = null
                    onError("Camera2 error code: $error")
                }
            }, handler)
        } catch (e: Exception) {
            onError(e.message ?: "Unable to open camera")
        }
    }

    private fun createSession(
        device: CameraDevice,
        previewSize: Size,
        mode: CameraMode,
        proSettings: ProManualSettings,
        onError: (String) -> Unit
    ) {
        val tex = previewSurfaceTexture ?: return
        val reader = imageReader ?: return
        val handler = backgroundHandler ?: return

        tex.setDefaultBufferSize(previewSize.width, previewSize.height)
        previewSurface?.release()
        val activeSurface = Surface(tex)
        previewSurface = activeSurface
        val readerSurface = reader.surface

        try {
            device.createCaptureSession(
                listOf(activeSurface, readerSurface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        captureSession = session
                        applyPreviewRequest(mode = mode, proSettings = proSettings, onError = onError)
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        onError("Failed to configure camera session")
                    }
                },
                handler
            )
        } catch (e: Exception) {
            onError(e.message ?: "Session creation failed")
        }
    }

    fun applyPreviewRequest(
        mode: CameraMode,
        proSettings: ProManualSettings,
        onError: (String) -> Unit = {}
    ) {
        val session = captureSession ?: return
        val device = cameraDevice ?: return
        val activeSurface = previewSurface ?: return
        val handler = backgroundHandler ?: return

        try {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(activeSurface)
                applyManualOrAutoSettings(this, mode, proSettings)
                activeFpsRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            }
            session.setRepeatingRequest(builder.build(), null, handler)
        } catch (e: Exception) {
            onError(e.message ?: "Failed to update camera request")
        }
    }

    private fun applyManualOrAutoSettings(
        builder: CaptureRequest.Builder,
        mode: CameraMode,
        proSettings: ProManualSettings
    ) {
        if (mode == CameraMode.PRO && activeCapabilities.supportsManualSensor) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            val clampedIso = proSettings.iso.coerceIn(activeCapabilities.minIso, activeCapabilities.maxIso)
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, clampedIso)

            val clampedExpMs = proSettings.shutterSpeedMs.coerceIn(
                activeCapabilities.minExposureMs,
                activeCapabilities.maxExposureMs
            )
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, (clampedExpMs * 1_000_000f).toLong())

            builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
            builder.set(
                CaptureRequest.COLOR_CORRECTION_MODE,
                CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
            )
            builder.set(
                CaptureRequest.COLOR_CORRECTION_GAINS,
                kelvinToRggbGains(proSettings.whiteBalanceKelvin)
            )

            val mf = proSettings.manualFocusDistance
            if (mf != null) {
                builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                val diopters = (1f - mf.coerceIn(0f, 1f)) * activeCapabilities.minFocusDiopters
                builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
            } else {
                builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
        } else {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            val evSteps = (proSettings.evCompensation * 2).toInt()
                .coerceIn(activeCapabilities.minEvStep, activeCapabilities.maxEvStep)
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, evSteps)
        }
    }

    fun kelvinToRggbGains(kelvin: Int): RggbChannelVector {
        val temp = kelvin.coerceIn(2500, 8000) / 100.0
        val r: Double
        val g: Double
        val b: Double

        if (temp <= 66.0) {
            r = 255.0
            g = (99.4708025861 * ln(temp) - 161.1195681661).coerceIn(0.0, 255.0)
            b = if (temp <= 19.0) 0.0 else (138.5177312231 * ln(temp - 10.0) - 305.0447927307).coerceIn(0.0, 255.0)
        } else {
            r = (329.698727446 * Math.pow(temp - 60.0, -0.1332047592)).coerceIn(0.0, 255.0)
            g = (288.1221695283 * Math.pow(temp - 60.0, -0.0755148492)).coerceIn(0.0, 255.0)
            b = 255.0
        }

        val rGain = (r / 128.0).toFloat().coerceIn(0.6f, 2.6f)
        val gGain = (g / 128.0).toFloat().coerceIn(0.8f, 2.0f)
        val bGain = (b / 128.0).toFloat().coerceIn(0.6f, 2.6f)
        return RggbChannelVector(rGain, gGain, gGain, bGain)
    }

    fun captureBurstBitmaps(
        mode: CameraMode,
        hdrEnabled: Boolean,
        proSettings: ProManualSettings,
        onCaptured: (List<Bitmap>) -> Unit
    ) {
        val reader = imageReader
        val session = captureSession
        val device = cameraDevice
        val handler = backgroundHandler

        val targetCount = when {
            mode == CameraMode.NIGHT -> 5
            mode == CameraMode.PHOTO && hdrEnabled -> 3
            else -> 1
        }

        if (reader == null || session == null || device == null || handler == null) {
            onCaptured(listOf(createSyntheticCaptureBitmap(mode, proSettings)))
            return
        }

        val collected = Collections.synchronizedList(ArrayList<Bitmap>(targetCount))
        val delivered = AtomicBoolean(false)

        fun finishIfReady(force: Boolean = false) {
            if ((collected.size >= targetCount || force) && delivered.compareAndSet(false, true)) {
                reader.setOnImageAvailableListener(null, null)
                val result = if (collected.isEmpty()) {
                    listOf(createSyntheticCaptureBitmap(mode, proSettings))
                } else {
                    ArrayList(collected)
                }
                onCaptured(result)
            }
        }

        try {
            reader.setOnImageAvailableListener({ imgReader ->
                val image = imgReader.acquireNextImage() ?: return@setOnImageAvailableListener
                try {
                    val buffer: ByteBuffer = image.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    decodeAndOrientBitmap(bytes)?.let { bmp ->
                        collected.add(bmp)
                    }
                } finally {
                    image.close()
                }
                finishIfReady(force = false)
            }, handler)

            val requests = ArrayList<CaptureRequest>(targetCount)
            val evBrackets = when (targetCount) {
                3 -> listOf(
                    activeCapabilities.minEvStep / 2,
                    0,
                    activeCapabilities.maxEvStep / 2
                )
                5 -> listOf(0, 0, 1, 1, 2)
                else -> listOf(0)
            }

            for (i in 0 until targetCount) {
                val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(reader.surface)
                    applyManualOrAutoSettings(this, mode, proSettings)
                    if (mode != CameraMode.PRO) {
                        val ev = evBrackets[i].coerceIn(activeCapabilities.minEvStep, activeCapabilities.maxEvStep)
                        set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, ev)
                    }
                }
                requests.add(builder.build())
            }

            if (requests.size == 1) {
                session.capture(requests[0], null, handler)
            } else {
                session.captureBurst(requests, null, handler)
            }

            handler.postDelayed({ finishIfReady(force = true) }, 4500L)
        } catch (_: Exception) {
            finishIfReady(force = true)
        }
    }

    /**
     * Decodes JPEG bytes with OOM-safe downsampling (max 3072px) and applies EXIF rotation/flip.
     */
    private fun decodeAndOrientBitmap(bytes: ByteArray): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        val maxDim = max(boundsOpts.outWidth, boundsOpts.outHeight)
        var sampleSize = 1
        while (maxDim / sampleSize > 3072) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null

        val orientation = try {
            val exif = ExifInterface(ByteArrayInputStream(bytes))
            exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return raw
        }

        val oriented = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (oriented !== raw && !raw.isRecycled) raw.recycle()
        return oriented
    }

    private fun createSyntheticCaptureBitmap(mode: CameraMode, proSettings: ProManualSettings): Bitmap {
        val w = 1080
        val h = 1440
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        for (y in 0 until h) {
            val t = y.toFloat() / h
            val r = (28 + t * 40).toInt().coerceIn(0, 255)
            val g = (38 + t * 55).toInt().coerceIn(0, 255)
            val b = (62 + t * 70).toInt().coerceIn(0, 255)
            canvas.drawLine(0f, y.toFloat(), w.toFloat(), y.toFloat(), Paint().apply {
                color = Color.rgb(r, g, b)
            })
        }

        val bokehPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(145, 255, 214, 130)
        }
        canvas.drawCircle(w * 0.22f, h * 0.28f, 54f, bokehPaint)
        canvas.drawCircle(w * 0.80f, h * 0.24f, 68f, bokehPaint)
        canvas.drawCircle(w * 0.75f, h * 0.62f, 44f, bokehPaint)

        val subjectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(225, 178, 148)
        }
        canvas.drawCircle(w * 0.5f, h * 0.36f, 130f, subjectPaint)
        canvas.drawRect(
            Rect((w * 0.32f).toInt(), (h * 0.48f).toInt(), (w * 0.68f).toInt(), (h * 0.85f).toInt()),
            subjectPaint
        )

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 32f
        }
        canvas.drawText("${mode.label} | ISO ${proSettings.iso} | WB ${proSettings.whiteBalanceKelvin}K", 36f, 68f, textPaint)
        return bmp
    }

    fun closeCamera() {
        try { captureSession?.close() } catch (_: Exception) {}
        captureSession = null
        try { cameraDevice?.close() } catch (_: Exception) {}
        cameraDevice = null
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { previewSurface?.release() } catch (_: Exception) {}
        previewSurface = null
    }
}
