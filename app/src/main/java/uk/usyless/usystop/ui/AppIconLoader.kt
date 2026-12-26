package uk.usyless.usystop.ui

import android.content.Context
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * UI-scoped app icon loader with a small bounded cache that is evicted on ViewModel clear.
 */
class AppIconLoader(private val appContext: Context) {

    private val cache = LruCache<String, ImageBitmap>(96)

    fun peek(packageName: String): ImageBitmap? = cache.get(packageName)

    suspend fun load(packageName: String, sizePx: Int): ImageBitmap? {
        cache.get(packageName)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val drawable = appContext.packageManager.getApplicationIcon(packageName)
                val bitmap = drawable.toBitmap(width = sizePx, height = sizePx)
                val image = bitmap.asImageBitmap()
                cache.put(packageName, image)
                image
            }.getOrNull()
        }
    }

    fun clear() {
        cache.evictAll()
    }
}
