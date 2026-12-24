package com.mekinial.karte

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * The still maps of the meets' routes (see [RoutePreview]), kept on this phone once drawn: the meet
 * list then shows them the moment Karte opens, without drawing every map again each time.
 *
 * They're in the app's private cache, which Android clears when it runs out of space. Only the
 * pictures of meets you can see now are kept (see [keepOnly]).
 */
internal object RoutePictures {
    private val memory = LruCache<String, Bitmap>(24)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val files = Mutex()

    /** Map data changes slowly; a picture older than this is drawn again. */
    private const val MAX_AGE_MS = 30 * 24 * 60 * 60_000L

    fun ready(key: String): Bitmap? = memory.get(key)

    /** The picture saved earlier, or null when there's none. */
    suspend fun saved(context: Context, meetId: String, key: String): Bitmap? = withContext(Dispatchers.IO) {
        files.withLock {
            val file = file(context, meetId, key)
            if (!file.exists()) return@withLock null
            if (isOld(file)) {
                file.delete()
                return@withLock null
            }
            runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
        }?.also { memory.put(key, it) }
    }

    fun keep(context: Context, meetId: String, key: String, picture: Bitmap) {
        memory.put(key, picture)
        val file = file(context, meetId, key)
        scope.launch {
            files.withLock {
                runCatching {
                    file.parentFile?.mkdirs()
                    // Written beside it first, so a picture cut short (the phone switched off) is never shown.
                    val part = File(file.path + ".part")
                    @Suppress("DEPRECATION")
                    val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                    val written = part.outputStream().use { picture.compress(format, 90, it) }
                    if (!written || !part.renameTo(file)) part.delete()
                }
            }
        }
    }

    /**
     * Deletes the pictures of every other meet (ones that are over or cancelled, or from an account
     * that's gone), and old ones, such as those an earlier version of Karte drew.
     */
    suspend fun keepOnly(context: Context, meetIds: Collection<String>) = withContext(Dispatchers.IO) {
        val kept = meetIds.mapTo(HashSet()) { short(it) }
        files.withLock {
            folder(context).listFiles()?.forEach { if (it.name.substringBefore('-') !in kept || isOld(it)) it.delete() }
        }
    }

    private fun isOld(file: File) = System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS

    private fun folder(context: Context) = File(context.cacheDir, "route-pictures")

    /** Named after the meet and what the picture shows; a new version of Karte (its map may look different) draws them again. */
    private fun file(context: Context, meetId: String, key: String): File {
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        return File(folder(context), "${short(meetId)}-${short("$key|$version")}.webp")
    }

    private fun short(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
}
