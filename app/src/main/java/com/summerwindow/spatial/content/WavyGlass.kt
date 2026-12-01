package com.summerwindow.spatial.content

import android.graphics.Bitmap
import android.graphics.Color
import com.pico.spatial.core.ecs.resource.TextureColorSpace
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureEncoding
import com.pico.spatial.core.ecs.resource.TextureResource
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Surface normals for the broad, uneven ripples of rolled glass. */
internal fun rolledGlassNormals(): TextureResource {
    val size = 128
    fun height(x: Float, y: Float): Float =
        .030f * sin(20f * y + 2.3f * sin(6f * x + 3f * y)) +
            .018f * sin(13f * x - 8f * y + 1.4f * sin(11f * y)) +
            .008f * sin(39f * y + 9f * x)

    fun channel(value: Float) = ((.5f + .5f * value) * 255f).roundToInt().coerceIn(0, 255)

    val pixels = IntArray(size * size) { index ->
        val u = (index % size + .5f) / size
        val v = 1f - (index / size + .5f) / size
        val step = 1f / size
        val nx = (height(u - step, v) - height(u + step, v)) * size * .5f
        val ny = (height(u, v - step) - height(u, v + step)) * size * .5f
        val length = sqrt(1f + nx * nx + ny * ny)
        Color.rgb(channel(nx / length), channel(ny / length), channel(1f / length))
    }
    val bitmap = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    return TextureResource.create(bitmap, TextureCreateOption().apply {
        name = "RolledGlassNormals"
        colorSpace = TextureColorSpace.RAW
        textureEncoding = TextureEncoding.LINEAR
    })
}
