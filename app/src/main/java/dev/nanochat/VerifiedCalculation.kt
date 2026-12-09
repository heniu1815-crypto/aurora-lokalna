package dev.nanochat

import java.math.BigDecimal
import java.util.Locale
import java.text.Normalizer

/** Recognize only inputs with enough explicit information; other requests stay with the agent. */
internal object VerifiedCalculation {
    private val noTools = Regex("""(?iu)\b(?:bez\s+narzędzi|nie\s+używaj\s+(?:(?:żadnych|zewnętrznych)\s+)?narzędzi)\b""")
    private val explicit = Regex("""(?iu)^(?:oblicz|policz|ile to(?: jest)?)\s+([0-9.,()+*/×÷−\-^\s]{3,160}?)\s*[?=]?\s*$""")
    private val operator = Regex("""\d\s*[+*/×÷−\-^]\s*[\d(]""")
    private val shop = Regex("""(?iu)^Sklep\s+([\p{L}\p{N}-]{1,24})\s*:\s*(.+?)[.]?$""")
    private const val MONEY = """\d{1,8}(?:[.,]\d{1,2})?"""
    private val price = Regex("""(?iu)^([\p{L}\p{N} -]{1,48}?)\s+($MONEY)\s*zł$""")
    private val budget = Regex("""(?iu)^(?:Masz|Budżet(?: wynosi)?\s*:?)\s+($MONEY)\s*zł(?:\s+na\s+[\p{L}\p{N} -]{1,80})?$""")
    private val buy = Regex("""(?iu)^Kup\s+dokładnie\s+(.+)$""")
    private val one = Regex("""(?iu)^(?:jeden|jedną|jedno)\s+([\p{L}\p{N} -]{1,45})$""")
    private val find = Regex("""(?iu)^(?:Znajdź|Wybierz|Podaj|Policz)\s+najtańszy(?:\s+i\s+drugi\s+najtańszy)?\s+(?:zestaw|koszyk)(?:\s+(?:mieszczący się w budżecie|w budżecie))?$""")
    private val deliveryRule = Regex("""(?iu)^Dostawę\s+dolicz\s+raz\s+za\s+każdy\s+sklep(?:,\s+w\s+którym\s+coś\s+kupujesz)?$""")
    private val ignoredDiscount = Regex("""(?iu)^Ktoś wspomniał o rabacie\s+\d{1,2}\s*%,\s*ale nie ma potwierdzenia,\s*więc go nie licz$""")
    private val exactWrite = Regex("""(?iu)^Odpowiedz po polsku,\s*dokładnie w czterech liniach,\s*bez wstępu\s*:$""")
    private val formatNames = listOf("Najtaniej", "Druga opcja", "Zostaje", "Dlaczego")

    fun answer(input: String): String? {
        if (input.length > 6500) return null
        val text = clipboardText(input)
        if (noTools.containsMatchIn(text)) return null
        VerifiedClock.answer(text)?.let { return it }
        VerifiedStructured.answer(text)?.let { return it }
        VerifiedContracts.answer(input.trim())?.let { return it }
        ProNativeRoute.answer(text)?.let { return it }
        VerifiedWeekOrder.answer(text)?.let { return it }
        explicit.matchEntire(text)?.groupValues?.get(1)?.trim()?.let { expression ->
            if (operator.containsMatchIn(expression)) {
                if (expression.count(Char::isDigit) > 22 || '^' in expression) return null
                val result = runCatching { GeneralTools.execute("kalkulator", expression) }.getOrNull() ?: return null
                return if (expression.any { it in "/÷" }) "Wynik (do 24 cyfr znaczących): $result" else result
            }
        }
        return try { basket(text) ?: naturalBasket(text) ?: compactBasket(text) } catch (_: IllegalArgumentException) { null } catch (_: ArithmeticException) { null }
    }


    /** Clipboard formatting does not change arithmetic, but never drop mixed surrounding prose. */
    private fun clipboardText(input: String): String {
        var text = Normalizer.normalize(input, Normalizer.Form.NFC)
            .replace("\r\n", "\n").replace('\r', '\n')
            .replace(Regex("""\p{Zs}"""), " ")
            .replace("\u200B", "").replace("\u2060", "")
            .trim().removePrefix("\uFEFF").trim()
        val quoted = text.lines()
        if (quoted.any(String::isNotBlank) && quoted.all { it.isBlank() || it.trimStart().startsWith(">") }) {
            text = quoted.joinToString("\n") { it.trimStart().removePrefix(">").removePrefix(" ") }.trim()
        }
        val lines = text.lines()
        if (lines.size >= 3) {
            val head = lines.first().trim()
            val fence = head.takeWhile { it == '\u0060' || it == '~' }
            if (fence.length in 3..8 && fence.all { it == fence[0] } &&
                head.drop(fence.length).trim().lowercase(Locale.ROOT) in setOf("", "text", "plain", "plaintext", "md", "markdown") &&
                lines.last().trim() == fence &&
                lines.drop(1).dropLast(1).none { it.trimStart().startsWith(fence) }) {
                text = lines.drop(1).dropLast(1).joinToString("\n").trim()
            }
        }
        return text
    }

    private data class Store(val label: String, val items: Map<String, Long>, val shipping: Long)
    private data class Basket(val indices: List<Int>, val total: Long, val shipping: Long)
    private fun cents(s: String) = BigDecimal(s.replace(',', '.')).movePointRight(2).longValueExact()
    private fun pln(cents: Long) = BigDecimal.valueOf(cents, 2).stripTrailingZeros().toPlainString().replace('.', ',') + " zł"
    private fun key(name: String) = name.lowercase(Locale.ROOT).trim().replace(Regex("""\s+"""), " ")

    // Distinguish spelling inflection from fuzzy item matching. Never guess a different product.
    private fun matches(requested: String, listed: String): Boolean {
        if (requested == listed) return true
        // Explicit common category alias; no fuzzy first-word matching across distinct products.
        return requested == "kartę pamięci" && listed == "karta" ||
            requested == "kartę" && listed == "karta" ||
            requested == "lampę" && listed == "lampa" ||
            requested == "klawiaturę" && listed == "klawiatura" ||
            requested == "mysz" && listed == "myszka"
    }

    private fun basket(text: String): String? {
        if (text.length !in 35..3500) return null
        val rows = text.lines().map(String::trim).filter(String::isNotBlank)
        val storeRows = rows.mapNotNull { shop.matchEntire(it) }
        if (storeRows.size !in 2..6) return null
        val stores = storeRows.map { line ->
            val tokens = line.groupValues[2].trimEnd('.').split(Regex("""(?:;|,\s+|\s+i\s+(?=dostawa\b))""",
                RegexOption.IGNORE_CASE))
            val prices = tokens.map { part ->
                val m = price.matchEntire(part.trim()) ?: return null
                key(m.groupValues[1]) to cents(m.groupValues[2])
            }
            if (prices.size !in 2..9 || prices.map { it.first }.toSet().size != prices.size) return null
            val map = prices.toMap()
            Store(line.groupValues[1], map - "dostawa", map["dostawa"] ?: return null)
        }
        if (stores.map { key(it.label) }.toSet().size != stores.size) return null
        // Parse only known constraints. An unfamiliar clause (tax, discount, stock, priorities,
        // restricted stores etc.) opts out rather than producing a misleading exact answer.
        val statements = rows.filter { shop.matchEntire(it) == null }.flatMap { row ->
            if (formatNames.any { row.startsWith("$it:", true) }) listOf(row)
            else row.split(Regex("""[.!?](?=\s+|$)""")).map(String::trim).filter(String::isNotBlank)
        }
        var cap: Long? = null
        var requested: List<String>? = null
        var deliverOnce = false
        var canMix = false
        var ranking = false
        var second = false
        var exact = false
        val seenFormat = mutableListOf<String>()
        for (s in statements) {
            val b = budget.matchEntire(s)
            val buyMatch = buy.matchEntire(s)
            val shape = formatNames.firstOrNull { s.matches(Regex("(?iu)^" + Regex.escape(it) + """\s*:\s*\[[^\]]{1,150}\]\s*$""")) }
            when {
                b != null && cap == null -> cap = cents(b.groupValues[1])
                buyMatch != null && requested == null -> requested = buyMatch.groupValues[1]
                    .split(Regex("""\s*,\s*|\s+i\s+(?=(?:jeden|jedną|jedno)\s)""", RegexOption.IGNORE_CASE))
                    .map { p -> key(one.matchEntire(p)?.groupValues?.get(1) ?: return null) }
                deliveryRule.matches(s) && !deliverOnce -> deliverOnce = true
                s.equals("Możesz mieszać sklepy", true) && !canMix -> canMix = true
                find.matches(s) && !ranking -> { ranking = true; second = s.contains("drugi", true) }
                ignoredDiscount.matches(s) || s.equals("Nie używaj internetu", true) -> Unit
                exactWrite.matches(s) && !exact -> exact = true
                shape != null -> seenFormat += shape
                else -> return null
            }
        }
        if (!deliverOnce || !canMix || !ranking || (exact && seenFormat != formatNames) ||
            (!exact && seenFormat.isNotEmpty())) return null
        val limit = cap ?: return null
        val items = requested?.takeIf { it.size in 2..7 && it.toSet().size == it.size } ?: return null
        val byStore = stores.map { store ->
            if (store.items.size != items.size) return null
            val keys = items.map { item -> store.items.keys.singleOrNull { matches(item, it) } ?: return null }
            if (keys.toSet().size != keys.size) return null
            keys
        }
        return solve(stores, byStore, limit, exact, second, breakdown = false)
    }

    // Treat "odpowiednio" price lists as ordered data, not a series of arithmetic claims.
    // The full brief must be understood; additional constraints keep the request with the agent.
    private val naturalItems = Regex("""(?iu)^(?:Chcę kupić|Chcę zamówić|Kup)\s+po jednej rzeczy:\s*(.+)$""")
    private val naturalItem = Regex("""[\p{L}][\p{L}\p{N} -]{0,40}""")
    private val naturalPriceList = Regex(
        """(?iu)^W\s+([\p{L}\p{N}-]{1,24})(?:\s+kosztują odpowiednio|\s*:)[ ]*(.+?)\s*zł\s*,\s*(?:a\s+)?(?:przesyłka ze sklepu to|przesyłka to|przesyłka|dostawa to|dostawa)\s+($MONEY)\s*zł$""",
    )
    private val naturalBudget = Regex("""(?iu)^Mam\s+($MONEY)\s*zł$""")
    private val naturalRank = Regex(
        """(?iu)^Podaj\s+dwa\s+najtańsze\s+(?:zestawy|koszyki),\s*(?:o ile mieszczą się|jeśli mieszczą się)\s+w budżecie(?:,\s*z rozbiciem na ceny i wysyłkę)?$""",
    )
    private val listSeparator = Regex("""\s*,\s+|\s+i\s+""", RegexOption.IGNORE_CASE)

    private fun naturalBasket(text: String): String? {
        if (text.length !in 35..3500) return null
        val statements = text.split(Regex("""[!?](?=\s+|$)|[.](?=\s+|$)|\n"""))
            .map(String::trim).filter(String::isNotEmpty)
        var items: List<String>? = null
        var limit: Long? = null
        var mix = false
        var shipping = false
        var rank = false
        var breakdown = false
        val priced = mutableListOf<MatchResult>()
        for (statement in statements) {
            val names = naturalItems.matchEntire(statement)
            val cap = naturalBudget.matchEntire(statement) ?: budget.matchEntire(statement)
            val store = naturalPriceList.matchEntire(statement)
            when {
                names != null && items == null -> {
                    items = names.groupValues[1].split(listSeparator).map(::key)
                        .takeIf { it.size in 2..7 && it.toSet().size == it.size && it.all(naturalItem::matches) }
                        ?: return null
                }
                cap != null && limit == null -> limit = cents(cap.groupValues[1])
                store != null -> priced += store
                !mix && (statement.equals("Wolno łączyć sklepy", true) ||
                    statement.equals("Możesz mieszać sklepy", true)) -> mix = true
                !shipping && (deliveryRule.matches(statement) ||
                    statement.equals("Każdy sklep dolicza wysyłkę tylko raz", true)) -> shipping = true
                !rank && naturalRank.matches(statement) -> {
                    rank = true
                    breakdown = statement.contains("z rozbiciem", true)
                }
                statement.equals("Bez internetu", true) || statement.equals("Nie używaj internetu", true) -> Unit
                else -> return null
            }
        }
        if (!mix || !shipping || !rank || priced.size !in 2..6) return null
        val orderedNames = items ?: return null
        val stores = priced.map { match ->
            val raw = match.groupValues[2].split(listSeparator)
            if (raw.size != orderedNames.size || raw.any { !it.matches(Regex(MONEY)) }) return null
            Store(match.groupValues[1], orderedNames.zip(raw.map(::cents)).toMap(), cents(match.groupValues[3]))
        }
        if (stores.map { key(it.label) }.toSet().size != stores.size) return null
        return solve(stores, List(stores.size) { orderedNames }, limit ?: return null,
            exact = false, second = true, breakdown = breakdown)
    }

    // Each recognizable clause is consumed exactly once, including conditions and output
    // instructions. Anonymous prices are bound only by explicit item order in the brief.
    private val briefStart = Regex("""(?iu)^Masz(?: budżet)? ($MONEY) zł$""")
    private val briefItems = Regex("""(?iu)^(?:Wybierz po jednej rzeczy:\s*|W każdym zestawie wybierz jeden )(.+)$""")
    private val briefMix = Regex("""(?iu)^Możesz łączyć sklepy$""")
    private val briefShip = Regex("""(?iu)^Dolicz jedną dostawę za każdy wykorzystany sklep$""")
    private val briefShipNamed = Regex("""(?iu)^Dolicz dostawę raz za każdy użyty sklep$""")
    private val briefRank = Regex("""(?iu)^Porównaj koszyki i policz lokalnie dwa najtańsze zestawy, mieszając sklepy$""")
    private val briefRest = Regex("""(?iu)^Ile zostanie z budżetu przy najtańszym zestawie$""")
    private val briefNumbers = Regex("""(?iu)^Zwróć (?:dokładnie )?trzy liczby całkowite oddzielone średnikami, bez spacji i jednostek:\s*koszt najtańszego i drugiego najtańszego zestawu oraz resztę z budżetu przy najtańszym$""")
    private val moneyOnly = Regex("""(?iu)^($MONEY)\s*zł$""")

    private fun compactBasket(text: String): String? {
        if (text.length !in 90..3500) return null
        val clauses = text.split(Regex("""[.!?](?=\s+|$)|\n""")).map(String::trim).filter(String::isNotEmpty)
        var limit: Long? = null
        var items: List<String>? = null
        var mix = false
        var shipping = false
        var numbers = false
        var rank = false
        var remainder = false
        val rows = mutableListOf<MatchResult>()
        for (c in clauses) {
            val cap = briefStart.matchEntire(c)
            val named = briefItems.matchEntire(c)
            val row = shop.matchEntire(c)
            when {
                cap != null && limit == null -> limit = cents(cap.groupValues[1])
                named != null && items == null -> {
                    items = named.groupValues[1].split(listSeparator)
                        .map { key(it).replace(Regex("""^(?:jeden|jedną|jedno)\s+"""), "") }
                        .takeIf { it.size in 2..7 && it.toSet().size == it.size && it.all(naturalItem::matches) }
                        ?: return null
                }
                row != null -> rows += row
                !mix && briefMix.matches(c) -> mix = true
                !shipping && (briefShip.matches(c) || briefShipNamed.matches(c) || deliveryRule.matches(c)) -> shipping = true
                !numbers && briefNumbers.matches(c) -> numbers = true
                !rank && !mix && briefRank.matches(c) -> { rank = true; mix = true }
                !remainder && briefRest.matches(c) -> remainder = true
                c.equals("Bez internetu", true) || c.equals("Nie używaj internetu", true) -> Unit
                else -> return null
            }
        }
        if (!mix || !shipping || rows.size !in 2..6 || !(numbers && !rank && !remainder || !numbers && rank && remainder)) return null
        val names = items ?: return null
        val stores = rows.map { row ->
            val tokens = row.groupValues[2].split(Regex(""";\s*|,\s+""")).map(String::trim)
            if (tokens.size != names.size + 1) return null
            val fee = price.matchEntire(tokens.last())?.takeIf { key(it.groupValues[1]) == "dostawa" } ?: return null
            val body = tokens.dropLast(1)
            val values = body.map(moneyOnly::matchEntire)
            val itemPrices = if (values.all { it != null }) {
                // In the compact form names are declared up front and each list has exact arity.
                names.zip(values.map { cents(checkNotNull(it).groupValues[1]) }).toMap()
            } else {
                val labeled = body.map { price.matchEntire(it) ?: return null }
                if (labeled.map { key(it.groupValues[1]) }.toSet().size != names.size) return null
                names.associateWith { name ->
                    val found = labeled.singleOrNull { matches(name, key(it.groupValues[1])) } ?: return null
                    cents(found.groupValues[2])
                }
            }
            Store(row.groupValues[1], itemPrices, cents(fee.groupValues[2]))
        }
        if (stores.map { key(it.label) }.toSet().size != stores.size) return null
        return solve(stores, List(stores.size) { names }, limit ?: return null, exact = false,
            second = true, breakdown = !numbers, numbers = numbers)
    }

    private fun solve(
        stores: List<Store>, byStore: List<List<String>>, limit: Long,
        exact: Boolean, second: Boolean, breakdown: Boolean, numbers: Boolean = false,
    ): String? {
        val size = byStore.first().size
        var combinations = 1
        repeat(size) { combinations *= stores.size; if (combinations > 45_000) return null }
        val choices = IntArray(size)
        val ordered = mutableListOf<Basket>()
        fun walk(i: Int, total: Long, shipping: Long, used: Int) {
            if (total > limit) return
            if (i == size) {
                val at = ordered.indexOfFirst { total < it.total }.let { if (it < 0) ordered.size else it }
                if (at < 2) {
                    ordered.add(at, Basket(choices.toList(), total, shipping))
                    if (ordered.size > 2) ordered.removeAt(2)
                }
                return
            }
            stores.forEachIndexed { k, store ->
                val bit = 1 shl k
                val fee = if (used and bit == 0) store.shipping else 0
                choices[i] = k
                walk(i + 1, total + store.items.getValue(byStore[k][i]) + fee, shipping + fee, used or bit)
            }
        }
        walk(0, 0, 0, 0)
        fun show(b: Basket): String {
            val items = b.indices.mapIndexed { i, k ->
                val item = byStore[k][i]
                "$item (${stores[k].label})" + if (breakdown) " ${pln(stores[k].items.getValue(item))}" else ""
            }.joinToString(", ")
            val fees = if (breakdown) b.indices.distinct().sorted().joinToString(" + ") {
                "${stores[it].label}: ${pln(stores[it].shipping)}"
            } else pln(b.shipping)
            return "$items, ${pln(b.total)} z dostawą ($fees)"
        }
        val best = ordered.firstOrNull()
        val alternate = ordered.getOrNull(1)
        if (numbers) {
            if (best == null || alternate == null) return "Nie ma dwóch zestawów mieszczących się w budżecie."
            val amounts = listOf(best.total, alternate.total, limit - best.total)
            if (amounts.any { it % 100 != 0L }) return "Nie da się podać dokładnego wyniku w pełnych złotych bez zaokrąglania."
            return amounts.joinToString(";") { (it / 100).toString() }
        }
        if (!exact && best == null) return "Żaden zestaw nie mieści się w budżecie ${pln(limit)} po doliczeniu dostaw."
        val primary = "Najtaniej: " + (best?.let(::show) ?: "brak zestawu w budżecie.")
        val remainder = "Zostaje: " + (best?.let { pln(limit - it.total) } ?: "nie dotyczy.")
        val other = "Druga opcja: " + (alternate?.let(::show) ?: "brak drugiego zestawu w budżecie.")
        val reason = if (best != null && alternate != null)
            "Dlaczego: po uwzględnieniu każdej dostawy raz drugi zestaw kosztuje o ${pln(alternate.total - best.total)} więcej."
        else "Dlaczego: uwzględniono ceny wszystkich produktów i jedną dostawę z każdego użytego sklepu."
        return if (exact || second) listOf(primary, other, remainder, reason).joinToString("\n")
        else listOf(primary, remainder, reason).joinToString("\n")
    }
}
