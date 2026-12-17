package com.example.audiobookstreamer.desktop.ui.common

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.io.File

private object DesktopCoverBitmapCache {
    private const val MAX_ENTRIES = 64
    private val map = object : LinkedHashMap<String, ImageBitmap>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean {
            return size > MAX_ENTRIES
        }
    }

    @Synchronized
    fun get(path: String): ImageBitmap? = map[path]

    @Synchronized
    fun put(path: String, bitmap: ImageBitmap) {
        map[path] = bitmap
    }
}

@Composable
fun DesktopBookCoverArtwork(
    coverPath: String?,
    contentDescription: String?,
    size: Dp,
    cornerRadius: Dp = 10.dp,
    placeholderIconSize: Dp = (size * 0.42f).coerceIn(18.dp, 56.dp),
    placeholderContainerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    placeholderIconTint: Color = MaterialTheme.colorScheme.primary,
    border: BorderStroke? = null,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(coverPath) {
        mutableStateOf(coverPath?.let { DesktopCoverBitmapCache.get(it) })
    }

    LaunchedEffect(coverPath) {
        if (coverPath.isNullOrBlank()) {
            bitmap = null
            return@LaunchedEffect
        }
        DesktopCoverBitmapCache.get(coverPath)?.let { cached ->
            bitmap = cached
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(coverPath)
                if (!file.isFile) return@runCatching null
                val bytes = file.readBytes()
                if (bytes.isEmpty()) return@runCatching null
                SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
            }.getOrNull()
        }
        if (decoded != null) {
            DesktopCoverBitmapCache.put(coverPath, decoded)
        }
        bitmap = decoded
    }

    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(cornerRadius),
        color = placeholderContainerColor,
        border = border
    ) {
        Crossfade(
            targetState = bitmap,
            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
            label = "desktop_cover_crossfade"
        ) { currentBitmap ->
            if (currentBitmap != null) {
                Image(
                    bitmap = currentBitmap,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = DesktopIcons.Headphones,
                        contentDescription = contentDescription,
                        tint = placeholderIconTint,
                        modifier = Modifier.size(placeholderIconSize)
                    )
                }
            }
        }
    }
}
