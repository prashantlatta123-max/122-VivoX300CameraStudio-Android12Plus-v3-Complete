package com.vivox300.camerastudio.ui

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Flare
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.HdrOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.vivox300.camerastudio.model.CameraMode
import com.vivox300.camerastudio.model.CameraUiState
import com.vivox300.camerastudio.model.FocalLengthPreset
import com.vivox300.camerastudio.model.PortraitLightingEffect
import com.vivox300.camerastudio.model.ZeissPortraitStyle
import kotlin.math.roundToInt

@Composable
fun VivoX300CameraScreen(
    uiState: CameraUiState,
    onSurfaceReady: (SurfaceTexture) -> Unit,
    onSelectMode: (CameraMode) -> Unit,
    onSelectZeissStyle: (ZeissPortraitStyle) -> Unit,
    onSelectLighting: (PortraitLightingEffect) -> Unit,
    onSelectFocalLength: (FocalLengthPreset) -> Unit,
    onChangeAperture: (Float) -> Unit,
    onChangeSkinSoftness: (Float) -> Unit,
    onToggleCineFlare: () -> Unit,
    onToggleHdr: () -> Unit,
    onToggleGrid: () -> Unit,
    onSwitchCamera: () -> Unit,
    onIsoChange: (Int) -> Unit,
    onShutterMsChange: (Float) -> Unit,
    onWbChange: (Int) -> Unit,
    onFocusChange: (Float?) -> Unit,
    onShutterClick: () -> Unit,
    onOpenGallery: () -> Unit
) {
    val vivoGold = Color(0xFFF5B841)
    val panelBg = Color(0xCC0D1017)
    var showProPanel by remember { mutableStateOf(true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(panelBg)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "ZEISS | X300",
                    color = vivoGold,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Text(
                    text = uiState.aiEngineModeLabel,
                    color = Color.LightGray,
                    fontSize = 10.sp
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (uiState.selectedMode == CameraMode.PORTRAIT) {
                    IconButton(onClick = onToggleCineFlare) {
                        Icon(
                            imageVector = Icons.Default.Flare,
                            contentDescription = "Cine-Flare",
                            tint = if (uiState.cineFlareEnabled) vivoGold else Color.Gray
                        )
                    }
                }
                IconButton(onClick = onToggleHdr) {
                    Icon(
                        imageVector = Icons.Default.HdrOn,
                        contentDescription = "HDR+",
                        tint = if (uiState.hdrEnabled) vivoGold else Color.Gray
                    )
                }
                IconButton(onClick = onToggleGrid) {
                    Icon(
                        imageVector = Icons.Default.GridOn,
                        contentDescription = "Grid",
                        tint = if (uiState.gridEnabled) vivoGold else Color.Gray
                    )
                }
                IconButton(onClick = onSwitchCamera) {
                    Icon(
                        imageVector = Icons.Default.Cameraswitch,
                        contentDescription = "Switch Camera",
                        tint = Color.White
                    )
                }
            }
        }

        // Live processing progress banner
        if (uiState.isShutterLocked) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF161B26))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = uiState.processingStageText.ifBlank { "Processing..." },
                        color = Color.White,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "${uiState.processingPercent}%",
                        color = vivoGold,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { (uiState.processingPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = vivoGold,
                    trackColor = Color.DarkGray
                )
            }
        }

        // Camera Viewfinder
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    TextureView(ctx).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) {
                                onSurfaceReady(surface)
                            }

                            override fun onSurfaceTextureSizeChanged(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) = Unit

                            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true

                            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                        }
                    }
                }
            )

            if (uiState.gridEnabled) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val gridColor = Color.White.copy(alpha = 0.22f)
                    val w = size.width
                    val h = size.height
                    drawLine(gridColor, Offset(w / 3f, 0f), Offset(w / 3f, h), 1.5f)
                    drawLine(gridColor, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), 1.5f)
                    drawLine(gridColor, Offset(0f, h / 3f), Offset(w, h / 3f), 1.5f)
                    drawLine(gridColor, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), 1.5f)
                }
            }

            uiState.statusMessage?.let { msg ->
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp),
                    color = Color(0xCC111318),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Text(
                        text = msg,
                        color = Color.White,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(panelBg)
                    .padding(vertical = 8.dp)
            ) {
                if (uiState.selectedMode == CameraMode.PORTRAIT) {
                    PortraitControlsBar(
                        uiState = uiState,
                        vivoGold = vivoGold,
                        onSelectZeissStyle = onSelectZeissStyle,
                        onSelectLighting = onSelectLighting,
                        onSelectFocalLength = onSelectFocalLength,
                        onChangeAperture = onChangeAperture,
                        onChangeSkinSoftness = onChangeSkinSoftness
                    )
                } else if (uiState.selectedMode == CameraMode.PRO) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "PRO MANUAL (${uiState.hardwareCaps.minIso}-${uiState.hardwareCaps.maxIso} ISO)",
                            color = vivoGold,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (showProPanel) "Hide" else "Show",
                            color = Color.LightGray,
                            fontSize = 12.sp,
                            modifier = Modifier.clickable { showProPanel = !showProPanel }
                        )
                    }
                    if (showProPanel) {
                        ProManualBar(
                            uiState = uiState,
                            vivoGold = vivoGold,
                            onIsoChange = onIsoChange,
                            onShutterMsChange = onShutterMsChange,
                            onWbChange = onWbChange,
                            onFocusChange = onFocusChange
                        )
                    }
                }
            }
        }

        // Bottom Strip: 4 Modes Only + Shutter + Gallery
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black)
                .padding(bottom = 14.dp, top = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                CameraMode.entries.forEach { mode ->
                    val active = uiState.selectedMode == mode
                    Text(
                        text = mode.label.uppercase(),
                        color = if (active) vivoGold else Color.LightGray,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelectMode(mode) }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 36.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onOpenGallery,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1E222B))
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoLibrary,
                        contentDescription = "Gallery",
                        tint = Color.White
                    )
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(74.dp)
                        .clip(CircleShape)
                        .border(
                            width = 3.dp,
                            color = if (uiState.isShutterLocked) Color.Gray else vivoGold,
                            shape = CircleShape
                        )
                        .background(
                            if (uiState.isShutterLocked) Color(0xFF2B2E36) else Color.White
                        )
                        .clickable(enabled = !uiState.isShutterLocked) { onShutterClick() }
                ) {
                    if (uiState.isShutterLocked) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Processing Locked",
                            tint = vivoGold,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.size(46.dp))
            }
        }
    }
}

@Composable
private fun PortraitControlsBar(
    uiState: CameraUiState,
    vivoGold: Color,
    onSelectZeissStyle: (ZeissPortraitStyle) -> Unit,
    onSelectLighting: (PortraitLightingEffect) -> Unit,
    onSelectFocalLength: (FocalLengthPreset) -> Unit,
    onChangeAperture: (Float) -> Unit,
    onChangeSkinSoftness: (Float) -> Unit
) {
    Column(modifier = Modifier.padding(horizontal = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            FocalLengthPreset.entries.forEach { preset ->
                val selected = uiState.focalLength == preset
                Surface(
                    color = if (selected) vivoGold else Color(0xFF1E2430),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.clickable { onSelectFocalLength(preset) }
                ) {
                    Text(
                        text = "${preset.mm}mm",
                        color = if (selected) Color.Black else Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ZeissPortraitStyle.entries.forEach { style ->
                val selected = uiState.zeissStyle == style
                Surface(
                    color = if (selected) vivoGold.copy(alpha = 0.25f) else Color(0xFF191D26),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .border(
                            width = 1.dp,
                            color = if (selected) vivoGold else Color.DarkGray,
                            shape = RoundedCornerShape(10.dp)
                        )
                        .clickable { onSelectZeissStyle(style) }
                ) {
                    Text(
                        text = style.displayName,
                        color = if (selected) vivoGold else Color.White,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PortraitLightingEffect.entries.forEach { effect ->
                val active = uiState.lightingEffect == effect
                Text(
                    text = effect.label,
                    color = if (active) Color.Black else Color.LightGray,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) vivoGold else Color(0xFF1D212B))
                        .clickable { onSelectLighting(effect) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "f/${String.format("%.2f", uiState.apertureFStop)}",
                color = vivoGold,
                fontSize = 12.sp,
                modifier = Modifier.width(64.dp)
            )
            Slider(
                value = uiState.apertureFStop,
                onValueChange = onChangeAperture,
                valueRange = 0.95f..16.0f,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Soft ${(uiState.skinSoftness * 100).roundToInt()}%",
                color = Color.LightGray,
                fontSize = 12.sp,
                modifier = Modifier.width(64.dp)
            )
            Slider(
                value = uiState.skinSoftness,
                onValueChange = onChangeSkinSoftness,
                valueRange = 0f..1f,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ProManualBar(
    uiState: CameraUiState,
    vivoGold: Color,
    onIsoChange: (Int) -> Unit,
    onShutterMsChange: (Float) -> Unit,
    onWbChange: (Int) -> Unit,
    onFocusChange: (Float?) -> Unit
) {
    val pro = uiState.proSettings
    val caps = uiState.hardwareCaps
    val minIsoF = caps.minIso.toFloat()
    val maxIsoF = caps.maxIso.toFloat().coerceAtLeast(minIsoF + 100f)
    val minExpF = caps.minExposureMs.coerceAtLeast(0.5f)
    val maxExpF = caps.maxExposureMs.coerceAtLeast(minExpF + 50f)

    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("ISO ${pro.iso}", color = vivoGold, fontSize = 11.sp, modifier = Modifier.width(76.dp))
            Slider(
                value = pro.iso.toFloat().coerceIn(minIsoF, maxIsoF),
                onValueChange = { onIsoChange(it.roundToInt()) },
                valueRange = minIsoF..maxIsoF,
                modifier = Modifier.weight(1f)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("S ${pro.shutterSpeedMs.roundToInt()}ms", color = vivoGold, fontSize = 11.sp, modifier = Modifier.width(76.dp))
            Slider(
                value = pro.shutterSpeedMs.coerceIn(minExpF, maxExpF),
                onValueChange = onShutterMsChange,
                valueRange = minExpF..maxExpF,
                modifier = Modifier.weight(1f)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("WB ${pro.whiteBalanceKelvin}K", color = vivoGold, fontSize = 11.sp, modifier = Modifier.width(76.dp))
            Slider(
                value = pro.whiteBalanceKelvin.toFloat().coerceIn(2500f, 8000f),
                onValueChange = { onWbChange(it.roundToInt()) },
                valueRange = 2500f..8000f,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            val focusVal = pro.manualFocusDistance ?: 0.5f
            Text(
                text = if (pro.manualFocusDistance == null) "AF" else "MF ${(focusVal * 100).roundToInt()}%",
                color = vivoGold,
                fontSize = 11.sp,
                modifier = Modifier.width(76.dp)
            )
            Slider(
                value = focusVal,
                onValueChange = { onFocusChange(it) },
                valueRange = 0f..1f,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { onFocusChange(if (pro.manualFocusDistance == null) 0.5f else null) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242A36)),
                modifier = Modifier.height(30.dp)
            ) {
                Text(
                    text = if (pro.manualFocusDistance == null) "Set MF" else "Auto AF",
                    color = Color.White,
                    fontSize = 10.sp
                )
            }
        }
    }
}
