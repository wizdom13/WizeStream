package org.schabi.newpipe.player.seekbarpreview

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.widget.ImageView
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SeekbarPreviewPresenterTest {
    @Test
    fun aCropAlreadyAtTheDisplaySizeRemainsUsableByTheView() {
        val context = RuntimeEnvironment.getApplication()
        val view = ImageView(context)
        val source = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        val crop = requireNotNull(source.copy(Bitmap.Config.ARGB_8888, false))
        source.recycle()
        SeekbarPreviewThumbnailHelper.tryResizeAndSetSeekbarPreviewThumbnail(context, crop, view) { 640 }
        assertNotNull(view.drawable)
        val displayed = (view.drawable as BitmapDrawable).bitmap
        assertSame(crop, displayed)
        assertFalse(displayed.isRecycled)
        assertTrue(view.visibility == View.VISIBLE)
    }

    @Test
    fun aResizedCropReleasesOnlyTheSupersededInput() {
        val context = RuntimeEnvironment.getApplication()
        val view = ImageView(context)
        val crop = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        SeekbarPreviewThumbnailHelper.tryResizeAndSetSeekbarPreviewThumbnail(context, crop, view) { 320 }
        assertTrue(crop.isRecycled)
        assertFalse((view.drawable as BitmapDrawable).bitmap.isRecycled)
    }

    @Test
    fun anUnavailablePreviewClearsThePreviousPicture() {
        val context = RuntimeEnvironment.getApplication()
        val view = ImageView(context)
        view.setImageBitmap(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888))
        SeekbarPreviewThumbnailHelper.tryResizeAndSetSeekbarPreviewThumbnail(context, null, view) { 320 }
        assertTrue(view.visibility == View.GONE)
        assertNull(view.drawable)
    }
}
