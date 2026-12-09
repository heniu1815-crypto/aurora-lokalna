package dev.nanochat

/** Leave at least 3/4 of a small context available for the agent instructions and input. */
internal fun chooseLocalOutputTokens(limit: Int, requested: Int): Int {
    require(limit >= 512) { "Kontekst wybranego modelu jest za mały. Wybierz inny model albo zwiększ kontekst." }
    return minOf(requested, (limit / 4).coerceAtLeast(128))
}
