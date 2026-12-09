package dev.nanochat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageEditRendererTest {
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

    @Test fun reopensProjectAndRendersWithoutBakingInMovedCaption() {
        val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val root = java.io.File(ctx.cacheDir, "image-project-test-" + java.util.UUID.randomUUID())
        val workspace = Workspace(java.io.File(root, "workspace"))
        val blue = Color.rgb(27, 105, 184)
        try {
            Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888).let { source ->
                try {
                    source.eraseColor(blue)
                    workspace.storeImagePng("original.png", source)
                } finally { source.recycle() }
            }
            val directory = java.io.File(root, "projects")
            val layer = ImageCaption("Łódź • żółć", y = .86f)
            val state = ImageProject.start("original.png").edit(ImageEdit(captions = listOf(layer), format = ImageFormat.YOUTUBE))
            ImageProjectStore(workspace, directory).export("first.png", state)
            val reopener = ImageProjectStore(workspace, directory)
            val reopened = reopener.load("first.png")
            assertEquals(state, reopened)
            assertTrue(reopened.canUndo)
            assertEquals("original.png", reopened.source)
            reopener.export("moved.png", reopened.edit(reopened.spec.copy(captions = listOf(layer.copy(y = .22f)))))
            val moved = BitmapFactory.decodeFile(workspace.file("moved.png").absolutePath)
            try {
                assertEquals(1280, moved.width)
                assertEquals(720, moved.height)
                assertEquals(blue, moved.getPixel(640, 620))
                assertTrue((110..200).any { y -> (565..715).any { x -> moved.getPixel(x, y) != blue } })
            } finally { moved.recycle() }
        } finally { root.deleteRecursively() }
    }
}
