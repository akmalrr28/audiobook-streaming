package com.example.audiobookstreamer.ui.library

import android.graphics.BitmapFactory
import android.util.LruCache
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.ui.common.AppIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bounded in-memory LRU cache of decoded thumbnail [ImageBitmap]s (max 32 covers) so scrolling
 * Library rows and switching tabs renders cached cover art immediately with zero disk jank.
 */
private object CoverBitmapMemoryCache {
    private val cache = LruCache<String, ImageBitmap>(32)

    fun get(path: String): ImageBitmap? = synchronized(cache) { cache.get(path) }

    fun put(path: String, bitmap: ImageBitmap) {
        synchronized(cache) { cache.put(path, bitmap) }
    }
}

@Composable
internal fun rememberCoverImageBitmap(coverPath: String?): ImageBitmap? {
    val cached = remember(coverPath) {
        coverPath?.let { CoverBitmapMemoryCache.get(it) }
    }
    var bitmap by remember(coverPath) { mutableStateOf(cached) }

    LaunchedEffect(coverPath) {
        if (coverPath.isNullOrBlank()) {
            bitmap = null
            return@LaunchedEffect
        }
        val hit = CoverBitmapMemoryCache.get(coverPath)
        if (hit != null) {
            bitmap = hit
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                BitmapFactory.decodeFile(coverPath)?.asImageBitmap()
            }.getOrNull()
        }
        if (decoded != null) {
            CoverBitmapMemoryCache.put(coverPath, decoded)
        }
        bitmap = decoded
    }

    return bitmap
}

/**
 * Renders a square audiobook cover art thumbnail with smooth crossfade from a warm tonal
 * fallback badge whenever an embedded `.m4b` cover is unavailable or still loading.
 */
@Composable
internal fun BookCoverThumbnail(
    coverPath: String?,
    contentDescription: String?,
    size: Dp,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    fallbackContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    fallbackIconTint: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    fallbackIconSize: Dp = 24.dp,
    border: BorderStroke? = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
    shadowElevation: Dp = 1.dp
) {
    val imageBitmap = rememberCoverImageBitmap(coverPath)

    Surface(
        color = fallbackContainerColor,
        shape = RoundedCornerShape(cornerRadius),
        border = border,
        shadowElevation = shadowElevation,
        modifier = modifier.size(size)
    ) {
        Crossfade(
            targetState = imageBitmap,
            animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
            label = "bookCoverCrossfade"
        ) { loaded ->
            if (loaded != null) {
                Image(
                    bitmap = loaded,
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
                        imageVector = AppIcons.Headphones,
                        contentDescription = null,
                        tint = fallbackIconTint,
                        modifier = Modifier.size(fallbackIconSize)
                    )
                }
            }
        }
    }
}
