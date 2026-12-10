package com.vivox300.camerastudio.model

enum class CameraMode(val label: String) {
    PHOTO("Photo"),
    PORTRAIT("Portrait"),
    NIGHT("Night"),
    PRO("Pro")
}

enum class ZeissPortraitStyle(val displayName: String, val subtitle: String) {
    BIOTAR("ZEISS Biotar", "Swirly vintage bokeh"),
    SONNAR("ZEISS Sonnar", "Creamy soft bokeh"),
    PLANAR("ZEISS Planar", "Classic natural bokeh"),
    DISTAGON("ZEISS Distagon", "Wide dramatic perspective"),
    CINEMATIC("ZEISS Cinematic", "Anamorphic wide & flare"),
    B_SPEED("ZEISS B-Speed", "Triangular aperture bokeh")
}

enum class PortraitLightingEffect(val label: String) {
    NATURAL("Natural"),
    STUDIO("Studio Light"),
    CONTOUR("Contour"),
    STAGE("Stage Mono"),
    COLOR_POP("Color Pop")
}

enum class FocalLengthPreset(val mm: Int, val cropFactor: Float) {
    MM_24(24, 1.0f),
    MM_35(35, 1.25f),
    MM_50(50, 1.55f),
    MM_85(85, 2.0f)
}

data class CameraHardwareCapabilities(
    val minIso: Int = 100,
    val maxIso: Int = 3200,
    val minExposureMs: Float = 0.5f,
    val maxExposureMs: Float = 500f,
    val minFocusDiopters: Float = 10f,
    val minEvStep: Int = -6,
    val maxEvStep: Int = 6,
    val supportsManualSensor: Boolean = true
)

data class ProManualSettings(
    val iso: Int = 200,
    val shutterSpeedMs: Float = 12.0f,
    val whiteBalanceKelvin: Int = 5200,
    val manualFocusDistance: Float? = null,
    val evCompensation: Float = 0.0f
)

data class CameraUiState(
    val selectedMode: CameraMode = CameraMode.PHOTO,
    val zeissStyle: ZeissPortraitStyle = ZeissPortraitStyle.SONNAR,
    val lightingEffect: PortraitLightingEffect = PortraitLightingEffect.NATURAL,
    val focalLength: FocalLengthPreset = FocalLengthPreset.MM_35,
    val apertureFStop: Float = 1.4f,
    val skinSoftness: Float = 0.25f,
    val cineFlareEnabled: Boolean = true,
    val hdrEnabled: Boolean = true,
    val gridEnabled: Boolean = true,
    val useFrontCamera: Boolean = false,
    val hardwareCaps: CameraHardwareCapabilities = CameraHardwareCapabilities(),
    val proSettings: ProManualSettings = ProManualSettings(),
    val isShutterLocked: Boolean = false,
    val processingPercent: Int = 0,
    val processingStageText: String = "",
    val aiEngineModeLabel: String = "Built-in Guided Matting Engine",
    val lastSavedUri: String? = null,
    val statusMessage: String? = null
)

data class CaptureJobConfig(
    val mode: CameraMode,
    val zeissStyle: ZeissPortraitStyle,
    val lightingEffect: PortraitLightingEffect,
    val focalLength: FocalLengthPreset,
    val apertureFStop: Float,
    val skinSoftness: Float,
    val cineFlareEnabled: Boolean,
    val hdrEnabled: Boolean,
    val proSettings: ProManualSettings
)
