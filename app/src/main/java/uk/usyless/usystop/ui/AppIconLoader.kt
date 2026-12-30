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

    private fun cacheKey(packageName: String, sizePx: Int): String = "$packageName@$sizePx"

    fun peek(packageName: String, sizePx: Int): ImageBitmap? = cache.get(cacheKey(packageName, sizePx))

    suspend fun load(packageName: String, sizePx: Int): ImageBitmap? {
        val key = cacheKey(packageName, sizePx)
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val drawable = appContext.packageManager.getApplicationIcon(packageName)
                val isolated = drawable.constantState?.newDrawable()?.mutate() ?: drawable.mutate()
                val bitmap = isolated.toBitmap(width = sizePx, height = sizePx)
                val image = bitmap.asImageBitmap()
                cache.put(key, image)
                image
            }.getOrNull()
        }
    }

    fun clear() {
        cache.evictAll()
    }
}
