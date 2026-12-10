# Vivo X300 Camera Studio v3 (Complete, Bug-Fixed & GitHub CI Ready)

Complete Android Studio project targeting **Android 12 (API 31) and above**, optimized for devices like **Moto G31 (6GB/128GB, MediaTek Helio G85)** and any modern Android 12+ smartphone.

## What Was Fixed & Added in v3 (Post-Reaudit)
1. **All 4 v2 Bugs Fixed:**
   - **Pro Mode Surface Reuse Fix (`CameraEngineManager.kt`):** Reuses the active `CaptureSession` preview `Surface` when dragging ISO, Shutter Speed, White Balance, or Manual Focus sliders—eliminating `IllegalArgumentException: Target surface is not part of capture session`.
   - **EXIF Auto-Orientation (`CameraEngineManager.kt`):** Uses `androidx.exifinterface` to automatically rotate/orient captured JPEGs (`90°/180°/270°`) so portrait photos never save sideways.
   - **OOM-Safe Memory Pipeline (`OpenSourceDepthMattingEngine.kt`, `CameraEngineManager.kt`):** Caps working capture buffer cleanly (`3072px` max edge) and runs multi-stage matting/depth at `768px` before upsampling, keeping peak memory safe on 6GB RAM phones.
   - **Clean Notification Lifecycle (`MainActivity.kt`, `CameraProcessingService.kt`):** Foreground service notification (`0% -> 100%`) starts only when you capture a photo—no stuck `0%` notification on app launch.
2. **Upgraded Multi-Engine & Algorithm Suite:**
   - **`HdrNightFusionEngine` (Tile-Based Anti-Ghosting Alignment + Mertens Exposure Fusion):** Divides burst frames (`3` frames for HDR+ Photo, `5` frames for Night) into blocks to align handheld shake, rejects ghosting on moving objects, and merges dynamic range + temporal denoising.
   - **`OpenSourceDepthMattingEngine` (Dual ONNX Neural + Guided Hair Matting + Color Decontamination):** Supports `modnet_hair.onnx` and `depth_anything_v2_small.onnx` via ONNX Runtime, plus an upgraded built-in salience + depth + edge-guided hair strand matting engine with foreground color decontamination (removes background halo on hair edges).
   - **`ZeissPortraitRenderer` (24-Sample Optical Bokeh + Cine-Flare):** 2-ring 24-sample optical bokeh discs for `ZEISS Biotar` (swirly), `ZEISS Sonnar` (creamy), `ZEISS Planar` (natural), `ZEISS Distagon` (hexagonal), `ZEISS Cinematic` (anamorphic), and `ZEISS B-Speed` (triangular), plus **Cine-Flare** backlight simulation, `f/0.95`–`f/16` aperture, `24mm`/`35mm`/`50mm`/`85mm` focal crops, and 5 studio lighting/Color Pop modes.
   - **`PhotoFinishingEngine` (New):** Chromatic aberration (purple/green fringe) suppression, adaptive local micro-contrast, Pro White-Balance tinting, and edge-aware unsharp mask sharpening.
3. **GitHub Actions CI & Repo Files Included:**
   - `.github/workflows/build-apk.yml` (builds Debug APK automatically on GitHub push/dispatch using JDK 17 + `gradle/actions/setup-gradle@v4`).
   - `.gitignore`, `gradle.properties`, `gradle/wrapper/gradle-wrapper.properties`, and adaptive launcher icons.

## How to Build APK
- **Option A (Android Studio):** Open the `VivoX300CameraStudio-v3` folder in Android Studio, let Gradle sync, and click **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
- **Option B (GitHub Actions without PC):** Push this folder to a GitHub repository -> open the **Actions** tab -> run **Build Android Debug APK** -> download the generated `VivoX300CameraStudio-debug-apk` artifact.
