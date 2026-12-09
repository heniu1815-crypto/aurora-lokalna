package dev.nanochat

/** Match only the in-memory document the application supplied, never a resource or redirect. */
internal object ArtifactPreviewRoute {
    private const val PREFIX = "data:text/html;charset=UTF-8;base64,"

    fun documentUrl(encodedHtml: String): String = PREFIX + encodedHtml

    fun allows(expected: String, requested: String, mainFrame: Boolean, redirect: Boolean): Boolean =
        mainFrame && !redirect && expected.startsWith(PREFIX) && requested == expected
}
