package com.example.ui.components

import android.graphics.Bitmap
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import coil.compose.AsyncImage
import com.example.R
import com.example.data.scanner.LocalMediaScanner

@DrawableRes
fun posterResForName(name: String): Int {
    return when (name) {
        "img_hero_cosmos" -> R.drawable.img_hero_cosmos_1798349648194
        "img_thumb_nature" -> R.drawable.img_thumb_nature_1798349648444
        "img_thumb_ocean" -> R.drawable.img_thumb_ocean_1798349648405
        "img_thumb_tokyo" -> R.drawable.img_thumb_tokyo_1798349649137
        else -> R.drawable.img_hero_cosmos_1798349648194
    }
}

@Composable
fun PosterImage(
    resName: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val resId = posterResForName(resName)
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(resId)
    } else {
        null
    }

    AsyncImage(
        model = resId,
        contentDescription = contentDescription,
        placeholder = previewPainter,
        error = previewPainter,
        modifier = modifier,
        contentScale = contentScale,
    )
}

@Composable
fun VideoThumbnailImage(
    videoUri: String?,
    fallbackResName: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val context = LocalContext.current
    val isPreview = LocalInspectionMode.current
    var bitmap by remember(videoUri) { mutableStateOf<Bitmap?>(null) }

    if (!isPreview && !videoUri.isNullOrBlank() && videoUri.startsWith("content://")) {
        LaunchedEffect(videoUri) {
            bitmap = LocalMediaScanner.loadThumbnail(context, videoUri)
        }
    }

    val loaded = bitmap
    if (loaded != null) {
        Image(
            bitmap = loaded.asImageBitmap(),
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
        )
    } else {
        PosterImage(
            resName = fallbackResName,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
        )
    }
}
