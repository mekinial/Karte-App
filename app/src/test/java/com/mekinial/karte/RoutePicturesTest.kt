package com.mekinial.karte

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RoutePicturesTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val folder = File(context.cacheDir, "route-pictures")

    private fun picture() = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }

    /** Saving happens in the background. */
    private suspend fun waitForFiles(count: Int) {
        repeat(200) {
            if (folder.listFiles().orEmpty().count { it.extension == "webp" } == count) return
            delay(20)
        }
        throw AssertionError("never saw $count pictures: ${folder.list()?.toList()}")
    }

    @Test
    fun aPictureIsStillThereNextTime() = runBlocking {
        assertNull(RoutePictures.saved(context, "meet-1", "meet-1|day"))
        RoutePictures.keep(context, "meet-1", "meet-1|day", picture())
        assertNotNull(RoutePictures.ready("meet-1|day"))
        waitForFiles(1)
        val again = assertNotNullAnd(RoutePictures.saved(context, "meet-1", "meet-1|day"))
        assertEquals(40, again.width)
        assertEquals(20, again.height)
        assertNull("the night map is another picture", RoutePictures.saved(context, "meet-1", "meet-1|night"))
    }

    @Test
    fun picturesOfMeetsThatAreGoneAreDeleted() = runBlocking {
        RoutePictures.keep(context, "a", "a|day", picture())
        RoutePictures.keep(context, "a", "a|night", picture())
        RoutePictures.keep(context, "b", "b|day", picture())
        waitForFiles(3)
        RoutePictures.keepOnly(context, listOf("b", "c"))
        assertEquals(1, folder.listFiles().orEmpty().size)
        assertNotNull(RoutePictures.saved(context, "b", "b|day"))
        RoutePictures.keepOnly(context, emptyList())
        assertEquals(0, folder.listFiles().orEmpty().size)
    }

    @Test
    fun anOldPictureIsDrawnAgain() = runBlocking {
        RoutePictures.keep(context, "a", "a|old", picture())
        waitForFiles(1)
        folder.listFiles()!!.single().setLastModified(System.currentTimeMillis() - 31L * 24 * 60 * 60_000)
        assertNull(RoutePictures.saved(context, "a", "a|old"))
        assertEquals(0, folder.listFiles().orEmpty().size)

        RoutePictures.keep(context, "a", "a|earlier version", picture())
        waitForFiles(1)
        folder.listFiles()!!.single().setLastModified(System.currentTimeMillis() - 31L * 24 * 60 * 60_000)
        RoutePictures.keepOnly(context, listOf("a"))
        assertEquals("old pictures of a meet you still see go too", 0, folder.listFiles().orEmpty().size)
    }

    private fun assertNotNullAnd(picture: Bitmap?): Bitmap {
        assertNotNull(picture)
        return picture!!
    }
}
