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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.core.container.SpatialViewContent
import android.util.Log

@Composable
fun HomePage() {
    val scene = remember { CityScene() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var attachedContent by remember { mutableStateOf<SpatialViewContent?>(null) }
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
            if (scene.fit(content, size)) return@LaunchedEffect
        }
        Log.e(CityScene.TAG, "scene_fit_blocked native visual bounds unavailable after 240 frames")
    }
    SpatialView(
        modifier = Modifier.fillMaxSize().onSizeChanged { size = it },
        initial = { content, _ ->
            scene.create(content)
            attachedContent = content
        },
        update = { _, _ -> },
    )
}
