package com.summerwindow.spatial.content

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import android.util.Log

@Composable
fun HomePage() {
    val scene = remember { CityScene() }
    val context = LocalContext.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    var attachedContent by remember { mutableStateOf<SpatialViewContent?>(null) }
    var fitted by remember { mutableStateOf(false) }
    DisposableEffect(scene) {
        onDispose {
            scene.close()
        }
    }
    // Native render bounds are asynchronous even after Entity.loadSuspend().
    // Retry only during initialization/resize and stop once the measured fit passes.
    // This effect is cancelled with the Composable; it never creates more Entities.
    LaunchedEffect(attachedContent, size) {
        val content = attachedContent ?: return@LaunchedEffect
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        repeat(240) {
            withFrameNanos { }
            if (scene.fit(content, size)) {
                fitted = true
                return@LaunchedEffect
            }
        }
        Log.e(CityScene.TAG, "scene_fit_blocked native visual bounds unavailable after 240 frames")
    }
    LaunchedEffect(fitted) {
        if (fitted) {
            withFrameNanos { }
            scene.preloadEncounters()
        }
    }
    val portal = if (attachedContent != null) scene.portalTapTarget else null
    SpatialView(
        modifier = Modifier.fillMaxSize().onSizeChanged { size = it }
            .pointerInput(portal, context) {
                if (portal != null) {
                    detectSpatialTapGesture(context, targetedToEntity = TargetEntity.hit(portal)) {
                        scene.tapPortal()
                    }
                }
            },
        initial = { content, _ ->
            scene.create(content)
            attachedContent = content
        },
        update = { _, _ -> },
    )
}
