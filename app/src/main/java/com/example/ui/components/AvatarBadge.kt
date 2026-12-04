package com.example.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.core.net.toUri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AvatarPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.absoluteValue

private object ContactPhotoCache {
    private val cache = LruCache<String, ImageBitmap>(120)

    fun get(uri: String): ImageBitmap? = cache.get(uri)

    fun put(uri: String, bitmap: ImageBitmap) {
        cache.put(uri, bitmap)
    }
}

@Composable
fun AvatarBadge(
    displayName: String,
    phoneNumber: String,
    photoUri: String?,
    modifier: Modifier = Modifier,
    size: Dp = 50.dp
) {
    val context = LocalContext.current
    var loadedBitmap by remember(photoUri) {
        mutableStateOf(photoUri?.let { ContactPhotoCache.get(it) })
    }

    LaunchedEffect(photoUri) {
        if (!photoUri.isNullOrBlank() && loadedBitmap == null) {
            val decoded = loadContactBitmap(context, photoUri)
            if (decoded != null) {
                ContactPhotoCache.put(photoUri, decoded)
                loadedBitmap = decoded
            }
        }
    }

    val seed = (displayName.ifBlank { phoneNumber }).hashCode().absoluteValue
    val baseColor = AvatarPalette[seed % AvatarPalette.size]
    val initials = remember(displayName) { extractInitials(displayName) }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(
                brush = Brush.linearGradient(
                    colors = listOf(baseColor, baseColor.copy(alpha = 0.82f))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        val bmp = loadedBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = displayName,
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape),
                contentScale = ContentScale.Crop
            )
        } else if (initials != null) {
            Text(
                text = initials,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = (size.value * 0.36f).sp,
                    fontWeight = FontWeight.SemiBold
                )
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = displayName,
                tint = Color.White,
                modifier = Modifier.size(size * 0.54f)
            )
        }
    }
}

private fun extractInitials(displayName: String): String? {
    val cleaned = displayName.trim()
    if (cleaned.isBlank()) return null
    val words = cleaned.split(Regex("\\s+")).filter { word ->
        word.any { it.isLetter() }
    }
    if (words.isEmpty()) return null
    return if (words.size == 1) {
        words[0].first { it.isLetter() }.uppercaseChar().toString()
    } else {
        "${words.first().first { it.isLetter() }.uppercaseChar()}${words.last().first { it.isLetter() }.uppercaseChar()}"
    }
}

private suspend fun loadContactBitmap(context: Context, uriString: String): ImageBitmap? =
    withContext(Dispatchers.IO) {
        runCatching {
            val uri = uriString.toUri()
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        }.getOrNull()
    }
