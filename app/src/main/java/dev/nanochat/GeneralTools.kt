package dev.nanochat

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.*
import java.time.temporal.ChronoUnit
import java.text.Collator
import java.text.Normalizer
import java.security.SecureRandom
import java.util.Locale

data class Utility(val id: String, val title: String, val group: String, val hint: String, val example: String)
interface UtilityFiles {
    fun search(query: String): String
    fun fingerprint(name: String): String
}

object GeneralTools {
    val catalog = listOf(
        Utility("kalkulator","Kalkulator wyrażeń","Obliczenia","Działania +, −, ×, ÷, ^ i nawiasy; nie wykonuje kodu.","(125,40 + 42,15) / 3"),
        Utility("procent","Oblicz procent kwoty","Obliczenia","Kwota i procent oddzielone spacją.","250 12,5"),
        Utility("zmiana-procentowa","Zmiana procentowa","Obliczenia","Wartość początkowa i końcowa. Pokazuje zmianę liczbową i procentową.","320 280"),
        Utility("proporcja","Brakujący składnik proporcji","Obliczenia","Trzy liczby a b c, aby znaleźć x w relacji a:b = c:x.","3 120 5"),
        Utility("podziel-rachunek","Podział rachunku z resztą","Obliczenia","Kwota, liczba osób i opcjonalnie procent napiwku. Rozdziela grosze bez strat.","123,45 4 10"),
        Utility("statystyki","Statystyki listy liczb","Obliczenia","Liczby rozdziel średnikiem albo nową linią. Zwraca sumę, średnią, medianę, minimum i maksimum.","7; 12,5; 4; 11; 9"),
        Utility("przelicz","Przelicz jednostki","Obliczenia","Wartość, jednostka źródłowa i docelowa. Długość, masa, powierzchnia, objętość, czas, temperatura, prędkość, dane.","2,5 GiB MiB"),
        Utility("dni-miedzy","Różnica dat","Daty i czas","Dwie daty RRRR-MM-DD. Zwraca różnicę w dniach ze znakiem, nie licząc dnia startu.","2026-12-06 2027-01-03"),
        Utility("data-plus","Dodaj dni do daty","Daty i czas","Data RRRR-MM-DD i całkowita liczba dni, także ujemna.","2026-12-06 45"),
        Utility("dni-robocze","Policz poniedziałki–piątki","Daty i czas","Dwie daty RRRR-MM-DD, włącznie z obiema granicami. Nie odejmuje świąt.","2026-12-07 2026-12-13"),
        Utility("strefa-czasowa","Konwersja stref czasowych","Daty i czas","Data i godzina ISO, strefy IANA źródłowa i docelowa. Przy zmianie czasu możesz dopisać offset do daty.","2026-12-06T15:00 Europe/Warsaw America/New_York"),
        Utility("roznica-czasu","Czas między godzinami","Daty i czas","Dwie godziny HH:mm. Jeśli druga jest wcześniejsza, przechodzi przez północ.","22:30 06:15"),
        Utility("analizuj-tekst","Zlicz tekst","Tekst","Wklej tekst. Dostaniesz liczby słów, znaków, znaków bez białych znaków i wierszy.","Zażółć gęślą jaźń.\nDrugi wiersz."),
        Utility("oczysc-tekst","Uporządkuj odstępy","Tekst","Wklej tekst. Usuwa nadmiar odstępów i pustych linii, zachowuje akapity.","  Pierwszy    akapit.\n\n\n  Drugi akapit.  "),
        Utility("usun-duplikaty","Usuń powtórzone linie","Tekst","Wklej po jednej pozycji w wierszu. Zachowuje pierwsze wystąpienie i kolejność.","jabłko\ngruszka\njabłko"),
        Utility("sortuj-linie","Sortuj linie po polsku","Tekst","Wklej listę, po jednej pozycji na linię. Uwzględnia polski porządek liter.","żuk\nącki\nzebra\narbuz"),
        Utility("zamien-tekst","Zamień dosłowny fragment","Tekst","Pierwszy wiersz: znajdź; drugi: zamień na; od trzeciego: tekst. Pusta druga linia usuwa trafienia.","STARY\nNOWY\nNumer STARY / STARY"),
        Utility("znajdz-w-tekscie","Znajdź wiersze z tekstem","Tekst","Pierwszy wiersz: szukany fragment; dalej: tekst. Wynik zawiera numery wierszy, bez rozróżniania wielkości liter.","beta\nAlfa\nBeta i beta\nGamma"),
        Utility("roznice-tekstu","Porównaj dwie wersje tekstu","Tekst","Dwa teksty rozdziel linią ===. Pokazuje usunięte (-) i dopisane (+) wiersze oraz miejsca zmian.","jeden\ndwa\n===\njeden\ntrzy"),
        Utility("slug","Zamień tytuł na prostą nazwę","Tekst","Tworzy małe litery ASCII z myślnikami, np. do nazwy folderu albo adresu.","Łódź: Święta i kawa!"),
        Utility("wyciagnij-linki","Wyciągnij adresy i e-maile","Tekst","Wyciąga unikalne adresy HTTP(S) i e-maile z wklejonego tekstu. Niczego nie otwiera.","Link: https://example.org/a. Kontakt: kontakt@example.org"),
        Utility("formatuj-json","Uporządkuj JSON","Dane i tabele","Wklej JSON. Zwraca format z wcięciami; błędów nie naprawia po cichu.","{\"imie\":\"Ola\",\"zadania\":[1,2],\"ok\":true}"),
        Utility("pole-json","Pobierz pole z JSON","Dane i tabele","Pierwsza linia: wskaźnik JSON Pointer, np. /items/0/name. Dalej dokument JSON.","/items/0/name\n{\"items\":[{\"name\":\"Ola\"}]}"),
        Utility("sprawdz-csv","Sprawdź strukturę CSV","Dane i tabele","Wklej CSV z nagłówkiem. Sprawdza separator, szerokość wierszy i nagłówki; niczego nie zmienia.","Imię;Wiek\nOla;20\nAdam;25;uwaga"),
        Utility("filtruj-csv","Filtruj wiersze tabeli","Dane i tabele","Pierwszy wiersz: kolumna; drugi: szukany fragment; dalej CSV z nagłówkiem. Zachowuje wszystkie pasujące rekordy.","Miasto\nłódź\nImię;Miasto\nOla;Łódź\nAdam;Kraków"),
        Utility("sortuj-csv","Sortuj tabelę według kolumny","Dane i tabele","Pierwszy wiersz: kolumna | asc albo desc; dalej CSV. Liczby w całości liczbowej kolumnie są sortowane liczbowo.","Punkty | desc\nImię;Punkty\nOla;9\nAdam;20"),
        Utility("csv-do-json","Zamień CSV na JSON","Dane i tabele","Wklej CSV z nagłówkiem. Zachowuje wartości jako tekst, w tym zera na początku. Odrzuca niejednoznaczne nagłówki.","Kod;Nazwa\n0012;Lampka"),
        Utility("szukaj-w-plikach","Szukaj w notatkach","Pliki","Wpisz fragment. Przeszukuje tylko lokalne pliki MD, TXT i CSV w Aurorze.","spotkanie"),
        Utility("odcisk-pliku","Sprawdź odcisk SHA-256 pliku","Pliki","Wpisz nazwę pliku z panelu Pliki. Oblicza odcisk treści, przydatny do wykrycia różnicy między kopiami.","notatka.md"),
        Utility("losuj","Wylosuj pozycje z listy","Przydatne","Pierwszy wiersz: liczba wyborów. Dalej lista po jednej pozycji na wiersz. Losuje bez powtórzeń.","2\nSpacer\nKino\nNauka\nGotowanie")
    )
    private val byId = catalog.associateBy { it.id }
    private val math = MathContext(24, RoundingMode.HALF_UP)
    private val rng by lazy { SecureRandom() }
    fun tool(id: String): Utility? = byId[id.lowercase(Locale.ROOT)]
    fun examples(): String = catalog.joinToString("\n") { "${it.id}: ${it.hint}" }
    fun execute(id: String, input: String, files: UtilityFiles? = null): String {
        val key = tool(id)?.id ?: error("Nieznane narzędzie. Otwórz listę Narzędzia.")
        require(input.length <= 64000) { "Przekroczono limit 64 tys. znaków wejścia." }
        val clean = input.trim()
        val words = clean.split(Regex("\\s+"))
        fun args(n: Int) { require(words.size == n && words.none(String::isBlank)) { tool(key)!!.hint } }
        fun num(i: Int) = number(words[i])
        val result = when (key) {
            "kalkulator" -> fmt(Expression(clean).solve())
            "procent" -> { args(2); fmt(num(0).multiply(num(1), math).movePointLeft(2)) }
            "zmiana-procentowa" -> {
                args(2); val start = num(0); val delta = num(1).subtract(start)
                require(start.signum() != 0) { "Zmiana procentowa od zera nie jest zdefiniowana." }
                "Zmiana: ${fmt(delta)}\nZmiana względem wartości początkowej: ${fmt(delta.divide(start.abs(), math).movePointRight(2))}%"
            }
            "proporcja" -> { args(3); fmt(num(1).multiply(num(2), math).divide(num(0), math)) }
            "podziel-rachunek" -> splitBill(words)
            "statystyki" -> statistics(clean)
            "przelicz" -> { args(3); "${fmt(convert(num(0), words[1], words[2]))} ${words[2]}" }
            "dni-miedzy" -> { args(2); "${ChronoUnit.DAYS.between(LocalDate.parse(words[0]), LocalDate.parse(words[1]))} dni" }
            "data-plus" -> { args(2); val n = words[1].toLong(); require(n in -36600..36600) { "Limit: 36 600 dni." }; LocalDate.parse(words[0]).plusDays(n).toString() }
            "dni-robocze" -> {
                args(2); val first = LocalDate.parse(words[0]); val last = LocalDate.parse(words[1])
                val d = ChronoUnit.DAYS.between(first, last); require(d in 0..36600) { "Użyj rosnącego zakresu do 100 lat." }
                val n = (0..d).count { first.plusDays(it).dayOfWeek.value <= 5 }
                "$n dni poniedziałek–piątek, włącznie z granicami; bez kalendarza świąt."
            }
            "strefa-czasowa" -> { args(3); zone(words[0], words[1], words[2]) }
            "roznica-czasu" -> {
                args(2); require(words.all { it.matches(Regex("[0-9]{2}:[0-9]{2}")) }) { "Użyj HH:mm." }
                val raw = ChronoUnit.MINUTES.between(LocalTime.parse(words[0]), LocalTime.parse(words[1]))
                val n = if (raw < 0) raw + 1440 else raw
                "${n / 60} godz. ${n % 60} min ($n min)${if (raw < 0) " · przez północ" else ""}."
            }
            "analizuj-tekst" -> {
                val n = input.codePointCount(0, input.length)
                val noSpaces = input.filterNot(Char::isWhitespace).let { it.codePointCount(0, it.length) }
                val count = Regex("[\\p{L}\\p{N}]+(?:['’\\-][\\p{L}\\p{N}]+)*").findAll(input).count()
                "Słowa: $count\nZnaki: $n\nBez białych znaków: $noSpaces\nWiersze: ${if(input.isEmpty()) 0 else input.lines().size}"
            }
            "oczysc-tekst" -> input.replace("\r\n","\n").replace("\r","\n").lines().joinToString("\n") { it.trim().replace(Regex("[\\p{Zs}\\t]+"), " ") }.replace(Regex("\n{3,}"),"\n\n").trim()
            "usun-duplikaty" -> input.lines().filter(String::isNotBlank).distinctBy { it.trim() }.joinToString("\n")
            "sortuj-linie" -> input.lines().map(String::trim).filter(String::isNotEmpty).sortedWith(Collator.getInstance(Locale.forLanguageTag("pl-PL"))).joinToString("\n")
            "zamien-tekst" -> {
                val s = input.lines(); require(s.size >= 3 && s[0].isNotEmpty()) { tool(key)!!.hint }
                val source = s.drop(2).joinToString("\n")
                val occurrences = Regex(Regex.escape(s[0])).findAll(source).count()
                require(source.length + occurrences.toLong() * maxOf(0, s[1].length - s[0].length) <= 120000) { "Wynik zamiany byłby za długi." }
                source.replace(s[0],s[1])
            }
            "znajdz-w-tekscie" -> {
                val s = input.lines(); require(s.size >= 2 && s[0].isNotBlank()) { tool(key)!!.hint }
                val hits = s.drop(1).mapIndexedNotNull { i,l -> if(l.contains(s[0], ignoreCase=true)) "${i+1}: $l" else null }
                hits.take(150).joinToString("\n").ifBlank { "Brak pasujących wierszy." } +
                    if(hits.size>150) "\n[Pokazano 150 z ${hits.size}]" else ""
            }
            "roznice-tekstu" -> diff(input)
            "slug" -> {
                val base = Normalizer.normalize(clean.lowercase(Locale.ROOT).replace('ł','l'),Normalizer.Form.NFD)
                base.replace(Regex("\\p{M}+"),"").replace(Regex("[^a-z0-9]+"),"-").trim('-').take(80).trimEnd('-')
                    .ifBlank { "Nie znaleziono liter ani cyfr do utworzenia nazwy." }
            }
            "wyciagnij-linki" -> {
                val urls = Regex("https?://[^\\s<>\"']+",RegexOption.IGNORE_CASE).findAll(input)
                    .map { it.value.trimEnd('.',',',':',';',')',']','!','?') }.distinct().take(100).toList()
                val emails = Regex("[A-Za-z0-9.!#$%&'*+/=?^_{|}~-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+").findAll(input)
                    .map { it.value }.distinctBy { it.lowercase(Locale.ROOT) }.take(100).toList()
                if (urls.isEmpty() && emails.isEmpty()) "Nie znaleziono linków ani e-maili."
                else "Linki (${urls.size}):\n${urls.joinToString("\n").ifBlank { "brak" }}\n\nE-maile (${emails.size}):\n${emails.joinToString("\n").ifBlank { "brak" }}"
            }
            "formatuj-json" -> StrictJson.printed(StrictJson.parse(clean.removePrefix("\uFEFF")))
            "pole-json" -> { val s=input.lines(); require(s.size>=2) { tool(key)!!.hint }; StrictJson.printed(pointer(StrictJson.parse(s.drop(1).joinToString("\n").removePrefix("\uFEFF")),s.first().trim())) }
            "sprawdz-csv" -> checkCsv(input)
            "filtruj-csv" -> {
                val s=input.lines(); require(s.size>=4) { tool(key)!!.hint }
                val rows = table(s.drop(2).joinToString("\n")); val c = column(rows.first(),s[0])
                val out = rows.drop(1).filter { it[c].contains(s[1],ignoreCase=true) }
                if(out.isEmpty()) "Brak rekordów pasujących do warunku." else rawCsv(listOf(rows.first())+out)
            }
            "sortuj-csv" -> {
                val s=input.lines(); require(s.size>=2) { tool(key)!!.hint }
                val sort=s.first().split('|',limit=2).map(String::trim)
                val desc=sort.getOrNull(1)?.lowercase(Locale.ROOT) ?: "asc"
                require(desc=="asc"||desc=="desc") { "Wybierz asc albo desc." }
                val rows=table(s.drop(1).joinToString("\n")); val c=column(rows.first(),sort[0]); val items=rows.drop(1)
                val nums=items.map { runCatching { number(it[c]) }.getOrNull() }
                val locale=Collator.getInstance(Locale.forLanguageTag("pl-PL"))
                val numeric = nums.all { it != null }
                val cmp=Comparator<Int> { a,b ->
                    if(numeric) nums[a]!!.compareTo(nums[b]!!) else locale.compare(items[a][c],items[b][c])
                }
                val indices=items.indices.sortedWith(if(desc=="desc") cmp.reversed() else cmp)
                rawCsv(listOf(rows.first()) + indices.map(items::get))
            }
            "csv-do-json" -> {
                val m=table(input)
                StrictJson.printed(JsonValue.Arr(m.drop(1).map { row -> JsonValue.Obj(m.first().zip(row.map { JsonValue.Str(it) }).toMap()) }))
            }
            "szukaj-w-plikach" -> { require(clean.length in 2..100) { "Wpisz 2–100 znaków." }; (files ?: error("Brak dostępu do plików Aurory.")).search(clean) }
            "odcisk-pliku" -> (files ?: error("Brak dostępu do plików Aurory.")).fingerprint(clean)
            "losuj" -> {
                val ss=input.lines(); val n=ss.firstOrNull()?.trim()?.toIntOrNull() ?: error(tool(key)!!.hint)
                val choices=ss.drop(1).map(String::trim).filter(String::isNotEmpty).distinct()
                require(choices.size<=1000 && n in 1..minOf(50,choices.size)) { "Wybierz od 1 do 50 pozycji; liczba musi mieścić się w długości listy." }
                val shuffled=choices.toMutableList()
                for(i in 0 until n) { val at=i+rng.nextInt(shuffled.size-i); val old=shuffled[i]; shuffled[i]=shuffled[at]; shuffled[at]=old }
                shuffled.take(n).mapIndexed { i,v -> "${i+1}. $v" }.joinToString("\n")
            }
            else -> error("Nieznane narzędzie.")
        }
        return result.ifBlank { "(pusty wynik)" }.let { if(it.length<=64000) it else it.take(63935)+"\n[Wynik skrócono do 64 tys. znaków.]" }
    }

    private fun number(s:String): BigDecimal {
        val t=s.trim().replace(',','.')
        require(t.length<=55 && t.matches(Regex("[-+]?(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)"))) { "Nieprawidłowa liczba: ${s.take(30)}." }
        return t.toBigDecimal()
    }
    private fun fmt(n:BigDecimal): String {
        require(n.precision()-n.scale() <= 120) { "Wynik jest za duży." }
        return n.round(math).stripTrailingZeros().toPlainString().replace('.',',')
    }
    private fun splitBill(a:List<String>):String {
        require(a.size in 2..3) { tool("podziel-rachunek")!!.hint }
        val bill=number(a[0]); val people=a[1].toIntOrNull() ?: error("Liczba osób musi być całkowita.")
        val tip=if(a.size==3) number(a[2]) else BigDecimal.ZERO
        require(bill.signum()>=0 && tip.signum()>=0 && people in 1..10000) { "Użyj nieujemnych kwot i 1–10 000 osób." }
        val cents=bill.multiply(BigDecimal.ONE.add(tip.movePointLeft(2)),math).setScale(2,RoundingMode.HALF_UP).movePointRight(2).toBigInteger()
        val bits=cents.divideAndRemainder(BigDecimal(people).toBigInteger())
        fun money(x:java.math.BigInteger)=BigDecimal(x,2).toPlainString().replace('.',',')
        val extra=bits[1].toInt()
        fun peopleText(n:Int) = "$n " + when {
            n==1 -> "osoba"
            n%100 !in 12..14 && n%10 in 2..4 -> "osoby"
            else -> "osób"
        }
        return "Razem: ${money(cents)}\n"+if(extra==0) "${peopleText(people)} po ${money(bits[0])}."
          else "${peopleText(people-extra)} po ${money(bits[0])}; ${peopleText(extra)} po ${money(bits[0]+java.math.BigInteger.ONE)}."
    }
    private fun statistics(s:String):String {
        val n=s.split(Regex("[;\\n]+")).filter(String::isNotBlank).map(::number).sorted()
        require(n.isNotEmpty() && n.size<=2000) { "Podaj 1–2000 liczb." }
        val sum=n.reduce(BigDecimal::add)
        val median=if(n.size%2==1)n[n.size/2] else (n[n.size/2-1]+n[n.size/2]).divide(BigDecimal(2))
        return "Liczby: ${n.size}\nSuma: ${fmt(sum)}\nŚrednia: ${fmt(sum.divide(BigDecimal(n.size),math))}\nMediana: ${fmt(median)}\nMinimum: ${fmt(n.first())}\nMaksimum: ${fmt(n.last())}"
    }
    private data class UnitDef(val family:String,val scale:BigDecimal)
    private val units=buildMap {
        fun g(type:String,vararg entries:Pair<String,String>) = entries.forEach { (k,v)->put(k,UnitDef(type,v.toBigDecimal())) }
        g("długość","m" to "1","mm" to "0.001","cm" to "0.01","km" to "1000","in" to "0.0254","ft" to "0.3048","mi" to "1609.344")
        g("masa","kg" to "1","g" to ".001","mg" to ".000001","t" to "1000","lb" to ".45359237","oz" to ".028349523125")
        g("powierzchnia","m2" to "1","cm2" to ".0001","km2" to "1000000","ha" to "10000")
        g("objętość","l" to "1","ml" to ".001","m3" to "1000","gal_us" to "3.785411784")
        g("czas","s" to "1","ms" to ".001","min" to "60","h" to "3600","dni" to "86400")
        g("prędkość","km/h" to "1","m/s" to "3.6","mph" to "1.609344")
        g("dane","B" to "1","kB" to "1000","MB" to "1000000","GB" to "1000000000","TB" to "1000000000000","KiB" to "1024","MiB" to "1048576","GiB" to "1073741824","TiB" to "1099511627776")
    }
    private fun convert(n:BigDecimal, a:String,b:String):BigDecimal {
        fun key(x:String)=x.replace("°","").replace("²","2").replace("³","3")
        val x=key(a);val y=key(b)
        if(x in setOf("C","F","K") && y in setOf("C","F","K")) {
            val k=BigDecimal("273.15"); val five=BigDecimal(5); val nine=BigDecimal(9); val t=BigDecimal(32)
            val c=when(x) { "F" -> (n-t).multiply(five).divide(nine,math); "K" -> n-k; else -> n }
            require(c >= -k) { "Temperatura jest poniżej zera bezwzględnego." }
            return when(y) { "F" -> c.multiply(nine).divide(five,math)+t; "K" -> c+k; else -> c }
        }
        val u=units[x] ?: error("Nieznana jednostka $a. Przykłady: km, lb, °C, km/h, GiB.")
        val v=units[y] ?: error("Nieznana jednostka $b.")
        require(u.family==v.family) { "Nie można łączyć kategorii ${u.family} i ${v.family}." }
        return n.multiply(u.scale,math).divide(v.scale,math)
    }
    private fun zone(raw:String, src:String, dst:String):String {
        val from=ZoneId.of(src); val to=ZoneId.of(dst)
        val explicit=runCatching { OffsetDateTime.parse(raw) }.getOrNull()
        val time=explicit?.toLocalDateTime() ?: LocalDateTime.parse(raw)
        val valid=from.rules.getValidOffsets(time)
        val offset=if(explicit!=null) {
            require(explicit.offset in valid) { "Podany offset nie pasuje do strefy źródłowej." }; explicit.offset
        } else {
            require(valid.isNotEmpty()) { "Ta lokalna godzina nie istnieje z powodu zmiany czasu." }
            require(valid.size==1) { "Godzina występuje dwa razy. Użyj daty z offsetem, np. ${time}${valid.first()}." }
            valid.single()
        }
        val z=ZonedDateTime.ofStrict(time,offset,from).withZoneSameInstant(to)
        return "${z.toLocalDateTime()} ${z.offset} (${z.zone.id})"
    }
    private fun diff(text:String):String {
        val lines=text.lines();val split=lines.indexOfFirst { it.trim()=="===" }
        require(split>=0) { "Rozdziel wersje osobnym wierszem ===." }
        val a=lines.take(split);val b=lines.drop(split+1)
        require(a.size<=250 && b.size<=250) { "Limit porównania: 250 wierszy na wersję." }
        if(a==b) return "Teksty są identyczne."
        val dp=Array(a.size+1){IntArray(b.size+1)}
        for(i in a.indices.reversed()) for(j in b.indices.reversed()) dp[i][j]=if(a[i]==b[j])dp[i+1][j+1]+1 else maxOf(dp[i+1][j],dp[i][j+1])
        val out=mutableListOf<String>();var i=0;var j=0
        while(i<a.size||j<b.size) {
            if(i<a.size&&j<b.size&&a[i]==b[j]) {i++;j++}
            else if(i<a.size&&(j==b.size||dp[i+1][j]>=dp[i][j+1])) {out.add("- ${i+1}: ${a[i]}");i++}
            else {out.add("+ ${j+1}: ${b[j]}");j++}
        }
        return out.joinToString("\n")
    }
    private fun pointer(value:JsonValue,path:String):JsonValue {
        if(path.isEmpty()) return value
        require(path.startsWith('/')) { "Ścieżka JSON Pointer zaczyna się od /." }
        return path.drop(1).split('/').fold(value) { x,part ->
            require(!Regex("~(?![01])").containsMatchIn(part)) { "Nieprawidłowy zapis znaku ~." }
            val key=part.replace("~1","/").replace("~0","~")
            when(x) {
                is JsonValue.Obj -> x.fields[key] ?: error("Brak pola: $key.")
                is JsonValue.Arr -> {
                    require(key.matches(Regex("0|[1-9][0-9]*"))) { "Nieprawidłowy indeks tablicy: $key." }
                    val index=key.toIntOrNull() ?: error("Indeks jest za duży.")
                    x.items.getOrNull(index) ?: error("Nie znaleziono indeksu $index.")
                }
                else -> error("Ta wartość nie zawiera dalszych pól.")
            }
        }
    }
    private fun table(raw:String):List<List<String>> {
        val rows=OfficeFiles.rows(raw, normalize = false)
        val header=rows.first().map(String::trim)
        require(header.none(String::isBlank) && header.distinctBy { it.lowercase(Locale.ROOT) }.size==header.size) { "Nagłówki muszą być pełne i niepowtarzalne." }
        require(rows.all { it.size==header.size }) { "Wiersze mają różną liczbę kolumn. Najpierw sprawdź CSV." }
        return listOf(header)+rows.drop(1)
    }
    private fun checkCsv(raw:String):String {
        val rows=OfficeFiles.rows(raw, normalize = false); val h=rows.first().map(String::trim)
        val widths=rows.drop(1).mapIndexedNotNull { i,row -> if(row.size!=h.size) "rekord ${i+1}: ${row.size} zamiast ${h.size}" else null }
        val duplicates=h.groupingBy { it.lowercase(Locale.ROOT) }.eachCount().filterValues { it>1 }.keys
        val issues=listOfNotNull(if(h.any(String::isBlank)) "Puste nazwy kolumn" else null,
            if(duplicates.isNotEmpty()) "Powtórzone nazwy: ${duplicates.joinToString()}" else null,
            if(widths.isNotEmpty()) "Nierówne wiersze (${widths.size}): ${widths.take(12).joinToString()}" else null)
        val sep=if(raw.lineSequence().any { it.trim().startsWith('|') && it.trim().endsWith('|') }) "tabela Markdown" else when(OfficeFiles.detectedCsvDelimiter(raw.trimStart('\r','\n'))) {
            ';' -> "średnik"
            ',' -> "przecinek"
            else -> "tabulator"
        }
        return "Separator: $sep\nKolumny w nagłówku: ${h.size}\nRekordy: ${rows.size-1}\n"+issues.joinToString("\n").ifBlank { "Struktura poprawna." }
    }
    private fun rawCsv(rows:List<List<String>>) = rows.joinToString("\n") { r ->
        r.joinToString(";") { cell ->
            val t = cell.trimStart()
            val guarded = if (t.firstOrNull() in listOf('=','+','-','@') && !(t.startsWith('-') && runCatching { number(t) }.isSuccess)) "'$cell" else cell
            '"' + guarded.replace("\"","\"\"") + '"'
        }
    }
    private fun column(header:List<String>,name:String):Int = header.indexOfFirst { it.equals(name.trim(),true) }
        .also { require(it>=0) { "Brak kolumny ${name.take(60)}. Dostępne: ${header.joinToString().take(250)}." } }

    private class Expression(raw:String) {
        private val s=raw.replace('×','*').replace('÷','/').replace('−','-')
        private var i=0; private var depth=0
        fun solve():BigDecimal { require(s.length in 1..500) { "Wyrażenie może mieć 1–500 znaków." }; val n=sum(); gap();require(i==s.length){"Nieznany znak na pozycji ${i+1}."};return n }
        private fun gap(){while(s.getOrNull(i)?.isWhitespace()==true)i++}
        private fun accept(c:Char):Boolean { gap();return if(s.getOrNull(i)==c){i++;true}else false }
        private fun sum():BigDecimal {var n=product();while(true){n=when {accept('+')->n.add(product(),math);accept('-')->n.subtract(product(),math);else->return n}}}
        private fun product():BigDecimal {var n=unary();while(true){n=when{accept('*')->n.multiply(unary(),math);accept('/')->n.divide(unary(),math);else->return n}.also{require(it.precision()-it.scale()<=130){"Wynik jest za duży."}}}}
        private fun unary():BigDecimal {
            depth++;require(depth<=50){"Wyrażenie jest zbyt głębokie."}
            try {
                if(accept('+')) return unary()
                if(accept('-')) return unary().negate()
                val n=atom()
                if(!accept('^'))return n
                val exp=unary().intValueExact()
                require(exp in -20..20){"Wykładnik musi być całkowity od -20 do 20."}
                return n.pow(exp,math).also{require(it.precision()-it.scale()<=130){"Wynik jest za duży."}}
            } finally {depth--}
        }
        private fun atom():BigDecimal {
            if(accept('(')){ val n=sum();require(accept(')')){"Brakuje nawiasu zamykającego."};return n }
            gap();val start=i
            while(s.getOrNull(i)?.let{it in '0'..'9'||it=='.'||it==','}==true)i++
            require(i>start){"Oczekiwano liczby na pozycji ${i+1}."}
            return number(s.substring(start,i))
        }
    }
}
