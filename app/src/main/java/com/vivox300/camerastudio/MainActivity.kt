package com.vivox300.camerastudio

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.vivox300.camerastudio.engine.CameraEngineManager
import com.vivox300.camerastudio.model.CameraUiState
import com.vivox300.camerastudio.model.CaptureJobConfig
import com.vivox300.camerastudio.service.CameraProcessingService
import com.vivox300.camerastudio.ui.VivoX300CameraScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var cameraEngine: CameraEngineManager
    private var processingService: CameraProcessingService? = null
    private var isServiceBound = false
    private var pendingSurfaceTexture: SurfaceTexture? = null

    private val uiStateFlow = MutableStateFlow(CameraUiState())

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        pendingSurfaceTexture?.let { tex -> openCameraWithState(tex) }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? CameraProcessingService.LocalBinder ?: return
            val svc = binder.getService()
            processingService = svc
            isServiceBound = true

            uiStateFlow.update { it.copy(aiEngineModeLabel = svc.getAiEngineSummary()) }

            lifecycleScope.launch {
                svc.progressPercent.collectLatest { pct ->
                    uiStateFlow.update { it.copy(processingPercent = pct) }
                }
            }
            lifecycleScope.launch {
                svc.stageLabel.collectLatest { label ->
                    uiStateFlow.update { it.copy(processingStageText = label) }
                }
            }
            lifecycleScope.launch {
                svc.isBusy.collectLatest { busy ->
                    uiStateFlow.update { it.copy(isShutterLocked = busy) }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            processingService = null
            isServiceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraEngine = CameraEngineManager(this)
        cameraEngine.startBackgroundThread()

        // Bind silently without starting an idle 0% foreground notification until capture
        val serviceIntent = Intent(this, CameraProcessingService::class.java)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)

        requestNeededPermissions()

        setContent {
            val state by uiStateFlow.collectAsState()
            VivoX300CameraScreen(
                uiState = state,
                onSurfaceReady = { tex ->
                    pendingSurfaceTexture = tex
                    if (hasCameraPermission()) {
                        openCameraWithState(tex)
                    }
                },
                onSelectMode = { newMode ->
                    uiStateFlow.update { it.copy(selectedMode = newMode, statusMessage = "${newMode.label} Mode") }
                    cameraEngine.applyPreviewRequest(
                        mode = newMode,
                        proSettings = uiStateFlow.value.proSettings
                    )
                },
                onSelectZeissStyle = { style ->
                    uiStateFlow.update { it.copy(zeissStyle = style, statusMessage = style.displayName) }
                },
                onSelectLighting = { lighting ->
                    uiStateFlow.update { it.copy(lightingEffect = lighting) }
                },
                onSelectFocalLength = { preset ->
                    uiStateFlow.update { it.copy(focalLength = preset, statusMessage = "${preset.mm}mm") }
                },
                onChangeAperture = { fStop ->
                    uiStateFlow.update { it.copy(apertureFStop = fStop) }
                },
                onChangeSkinSoftness = { soft ->
                    uiStateFlow.update { it.copy(skinSoftness = soft) }
                },
                onToggleCineFlare = {
                    uiStateFlow.update { it.copy(cineFlareEnabled = !it.cineFlareEnabled) }
                },
                onToggleHdr = {
                    uiStateFlow.update { it.copy(hdrEnabled = !it.hdrEnabled) }
                },
                onToggleGrid = {
                    uiStateFlow.update { it.copy(gridEnabled = !it.gridEnabled) }
                },
                onSwitchCamera = {
                    val nextFront = !uiStateFlow.value.useFrontCamera
                    uiStateFlow.update { it.copy(useFrontCamera = nextFront) }
                    pendingSurfaceTexture?.let { tex -> openCameraWithState(tex) }
                },
                onIsoChange = { iso ->
                    uiStateFlow.update { curr ->
                        val updated = curr.proSettings.copy(iso = iso)
                        cameraEngine.applyPreviewRequest(mode = curr.selectedMode, proSettings = updated)
                        curr.copy(proSettings = updated)
                    }
                },
                onShutterMsChange = { ms ->
                    uiStateFlow.update { curr ->
                        val updated = curr.proSettings.copy(shutterSpeedMs = ms)
                        cameraEngine.applyPreviewRequest(mode = curr.selectedMode, proSettings = updated)
                        curr.copy(proSettings = updated)
                    }
                },
                onWbChange = { kelvin ->
                    uiStateFlow.update { curr ->
                        val updated = curr.proSettings.copy(whiteBalanceKelvin = kelvin)
                        cameraEngine.applyPreviewRequest(mode = curr.selectedMode, proSettings = updated)
                        curr.copy(proSettings = updated)
                    }
                },
                onFocusChange = { focus ->
                    uiStateFlow.update { curr ->
                        val updated = curr.proSettings.copy(manualFocusDistance = focus)
                        cameraEngine.applyPreviewRequest(mode = curr.selectedMode, proSettings = updated)
                        curr.copy(proSettings = updated)
                    }
                },
                onShutterClick = {
                    triggerShutterCapture()
                },
                onOpenGallery = {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        type = "image/*"
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    startActivity(Intent.createChooser(intent, "Open Gallery"))
                }
            )
        }
    }

    private fun openCameraWithState(surfaceTexture: SurfaceTexture) {
        val st = uiStateFlow.value
        cameraEngine.openCameraAndPreview(
            surfaceTexture = surfaceTexture,
            preferFront = st.useFrontCamera,
            mode = st.selectedMode,
            proSettings = st.proSettings,
            onCapabilitiesReady = { caps ->
                uiStateFlow.update { curr ->
                    curr.copy(
                        hardwareCaps = caps,
                        proSettings = curr.proSettings.copy(
                            iso = curr.proSettings.iso.coerceIn(caps.minIso, caps.maxIso),
                            shutterSpeedMs = curr.proSettings.shutterSpeedMs.coerceIn(
                                caps.minExposureMs,
                                caps.maxExposureMs
                            )
                        )
                    )
                }
            },
            onError = { err ->
                uiStateFlow.update { it.copy(statusMessage = err) }
            }
        )
    }

    private fun triggerShutterCapture() {
        val current = uiStateFlow.value
        if (current.isShutterLocked) return

        uiStateFlow.update {
            it.copy(
                isShutterLocked = true,
                processingPercent = 2,
                processingStageText = "Capturing burst frames...",
                statusMessage = "Shutter locked while processing..."
            )
        }

        val jobConfig = CaptureJobConfig(
            mode = current.selectedMode,
            zeissStyle = current.zeissStyle,
            lightingEffect = current.lightingEffect,
            focalLength = current.focalLength,
            apertureFStop = current.apertureFStop,
            skinSoftness = current.skinSoftness,
            cineFlareEnabled = current.cineFlareEnabled,
            hdrEnabled = current.hdrEnabled,
            proSettings = current.proSettings
        )

        cameraEngine.captureBurstBitmaps(
            mode = current.selectedMode,
            hdrEnabled = current.hdrEnabled,
            proSettings = current.proSettings
        ) { frames ->
            val svcIntent = Intent(this, CameraProcessingService::class.java)
            ContextCompat.startForegroundService(this, svcIntent)

            processingService?.enqueueBurstCapture(frames, jobConfig) { savedUri ->
                uiStateFlow.update {
                    it.copy(
                        isShutterLocked = false,
                        processingPercent = 0,
                        processingStageText = "",
                        lastSavedUri = savedUri,
                        statusMessage = if (savedUri != null) "Saved to Gallery" else "Processed"
                    )
                }
            } ?: run {
                uiStateFlow.update {
                    it.copy(
                        isShutterLocked = false,
                        processingPercent = 0,
                        statusMessage = "Service binding pending"
                    )
                }
            }
        }
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
            perms.add(Manifest.permission.READ_MEDIA_IMAGES)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    override fun onDestroy() {
        if (isServiceBound) {
            unbindService(serviceConnection)
            isServiceBound = false
        }
        cameraEngine.stopBackgroundThread()
        super.onDestroy()
    }
}
