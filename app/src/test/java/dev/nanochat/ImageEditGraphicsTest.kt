package dev.nanochat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageEditGraphicsTest {
    @Test fun exportsPolishMultilineAtEdgeWithoutAlteringOriginal() {
        val blue = Color.rgb(27, 105, 184)
        val source = Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888).apply { eraseColor(blue) }
        val cap = ImageCaption("JACU MIKOŁAJKI\nŁódź • świąteczna vixa",
            x = .97f, y = .02f, color = CaptionColor.YELLOW)
        val rendered = ImageEditRenderer.render(source, ImageEdit(captions = listOf(cap)))
        assertEquals(blue, source.getPixel(180, 22))
        assertEquals(blue, rendered.getPixel(0, 0))
        assertEquals(blue, rendered.getPixel(380, 382))
        assertTrue((16 until 128).any { y -> (16 until 369).any { x -> rendered.getPixel(x, y) != blue } })
        val bytes = ByteArrayOutputStream().apply { assertTrue(rendered.compress(Bitmap.CompressFormat.PNG, 100, this)) }.toByteArray()
        val reopened = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(384, reopened.width)
        assertEquals(384, reopened.height)
        assertTrue(rendered.sameAs(reopened))
    }

    @Test fun rotatesOnCopy() {
        val source = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888)
        val rotated = ImageEditRenderer.render(source, ImageEdit(turns = 1))
        assertEquals(32, rotated.width)
        assertEquals(64, rotated.height)
        assertEquals(64, source.width)
        assertEquals(32, source.height)
    }
}
