package dev.nanochat

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class RevisionWorkspaceDeviceTest {
    @Test fun toolCommandsCreateSeparateFilesAndDoNotTouchOriginal() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "revision-test-").toFile()
        try {
            val workspace = Workspace(root)
            val source = "\uFEFFWersja Łódź\r\nKoszt: 10\r\n"
            workspace.write("źródło.md", source)
            val original = workspace.file("źródło.md")
            val append = workspace.execute(JSONObject().put("name", "append_file")
                .put("path", original.name).put("content", "Dopisano: Żółć\r\n"))
            val edit = workspace.execute(JSONObject().put("name", "edit_file")
                .put("path", original.name).put("old_text", "Koszt: 10").put("new_text", "Koszt: 20"))
            val repeatedAppend = workspace.execute(JSONObject().put("name", "append_file")
                .put("path", original.name).put("content", "Dopisano: Żółć\r\n"))
            val appended = workspace.file(requireNotNull(append.artifact))
            val edited = workspace.file(requireNotNull(edit.artifact))
            assertEquals(4, workspace.list().size)
            assertNotEquals(appended.name, repeatedAppend.artifact)
            assertArrayEquals(source.toByteArray(), original.readBytes())
            assertEquals(source + "Dopisano: Żółć\r\n", appended.readText())
            assertEquals(source.replace("Koszt: 10", "Koszt: 20"), edited.readText())
            assertTrue(append.text.contains(workspace.fingerprint(original.name).substringAfter("SHA-256: ")))
            assertTrue(append.text.contains(workspace.fingerprint(appended.name).substringAfter("SHA-256: ")))
        } finally {
            root.deleteRecursively()
        }
    }
}
