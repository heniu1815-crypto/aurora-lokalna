package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class ArtifactPreviewRouteTest {
    private val page = ArtifactPreviewRoute.documentUrl("PHA+QXVyb3JhPC9wPg==")

    @Test fun onlyTheExactInitialDocumentReachesTheMainFrame() {
        assertTrue(ArtifactPreviewRoute.allows(page, page, mainFrame = true, redirect = false))
        assertFalse(ArtifactPreviewRoute.allows(page, page + "#other", mainFrame = true, redirect = false))
        assertFalse(ArtifactPreviewRoute.allows(page, ArtifactPreviewRoute.documentUrl("PHA+QjwvcD4="), mainFrame = true, redirect = false))
    }

    @Test fun bothSubresourcesAndRedirectsStayBlocked() {
        assertFalse(ArtifactPreviewRoute.allows(page, page, mainFrame = false, redirect = false))
        assertFalse(ArtifactPreviewRoute.allows(page, page, mainFrame = true, redirect = true))
        for (different in listOf("https://example.invalid/", "content://example.invalid/", "file:///test.html")) {
            assertFalse(ArtifactPreviewRoute.allows(page, different, mainFrame = true, redirect = false))
            assertFalse(ArtifactPreviewRoute.allows(different, different, mainFrame = true, redirect = false))
        }
    }
}
