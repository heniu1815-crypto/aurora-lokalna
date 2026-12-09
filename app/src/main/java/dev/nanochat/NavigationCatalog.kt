package dev.nanochat

import java.text.Normalizer
import java.util.Locale

internal enum class ToolSection(val label:String,val short:String) {
    WORKBENCHES("Od zadania do wyniku","Zadania i wyniki"),
    WEB("Internet i źródła","Internet"),
    DOCS("Dokumenty i pliki","Dokumenty"),
    MEDIA("Obrazy i głos","Media"),
    ORGANISE("Organizacja","Organizacja"),
    UTILITIES("Polecenia techniczne","Techniczne"),
}
internal enum class ToolAccess { ALWAYS, IDLE, MODEL, REPLY }
internal data class NavigationTool(
    val route:String,val title:String,val description:String,val section:ToolSection,
    val access:ToolAccess = ToolAccess.IDLE,val keywords:String = "",val badge:String = "",
)
internal object NavigationCatalog {
    private val web = ToolSection.WEB
    private val docs = ToolSection.DOCS
    private val media = ToolSection.MEDIA
    private val org = ToolSection.ORGANISE
    private val util = ToolSection.UTILITIES
    val highlights = listOf(
        NavigationTool("mission-center","Centrum zadań","Wznów zadanie, przejrzyj wyniki albo porównaj oferty lub wersje pliku.",ToolSection.WORKBENCHES,ToolAccess.ALWAYS,"plan zadanie archiwum raport porównanie oferty dokumenty pdf /zadanie /plan"),
        NavigationTool("factory","Fabryka narzędzi","Zbuduj i sprawdź regułę danych. Otwórz zapisane narzędzia w Studiu Artefaktów.",ToolSection.WORKBENCHES,ToolAccess.IDLE,keywords="/fabryka studio artefaktow przepisy csv porownywarka ofert",badge="Lokalnie"),
        NavigationTool("data-workbench","Pracownia danych","Sprawdź strukturę CSV, grupuj liczby albo uzgodnij dwa pliki według klucza.",ToolSection.WORKBENCHES,keywords="/analiza-danych tabela arkusz agregacja profil kontrola danych",badge="Bez modelu"),
        NavigationTool("requirements-workbench","Kontrola wymagań","Zestaw wymagania z cytatami z wybranych dokumentów i zobacz, gdzie brakuje dowodu.",ToolSection.WORKBENCHES,keywords="/kontrola-wymagan macierz dowody lista wymagania audyt sprawdz cytaty",badge="Bez modelu"),
        NavigationTool("workflow","Przepływy pracy","Zapisz i wykonuj powtarzalny przepływ od OCR do pliku.",ToolSection.WORKBENCHES,keywords="automatyzacje scenariusze proces"),
        NavigationTool("web-search","Web Search","Szukaj w wybranej wyszukiwarce.",web,keywords="wyszukaj tavily exa brave duckduckgo searxng /web",badge="Internet"),
        NavigationTool("web-reader","Czytaj i porównuj strony","Otwórz do trzech źródeł i zapisz porównanie.",web,keywords="artykuł link cytaty pdf /czytaj-link",badge="Internet"),
        NavigationTool("web-feed","Kanały RSS i Atom","Przeglądaj i odświeżaj zapisane kanały.",web,keywords="kanały wiadomości /rss",badge="Internet"),
        NavigationTool("evidence","Pytania do dokumentów","Pytaj o pliki z indeksu i sprawdzaj odpowiedzi w cytatach.",docs,keywords="akta rag źródła folder /akta"),
        NavigationTool("dev.aurora.local.DOCS","Dokumenty i OCR","Odczytaj skan, wydobądź tabelę lub zindeksuj folder.",docs,keywords="ekstrakcja excel skan różnice"),
        NavigationTool("dev.aurora.local.SCAN","Skaner wielostronicowy","Połącz zdjęcia stron w PDF; opcjonalnie dodaj tekst OCR.",docs,keywords="aparat skan pdf dokument"),
        NavigationTool("forms","Studio formularzy","Własne formularze, szkice, eksport do PDF i Worda.",docs,keywords="protokół wzór dokument szablon druk"),
        NavigationTool("revision-studio","Studio wersji","Porównaj zapisane wersje dokumentu i zachowaj wcześniejszą treść.",docs,keywords="historia wersje zmiany przywróć edycja"),
        NavigationTool("pdf-create","Utwórz PDF","Opisz dokument. Aurora wygeneruje treść i zapisze gotowy plik.",docs,ToolAccess.MODEL,"raport pismo pdf /pdf",badge="Na urządzeniu"),
        NavigationTool("artifact-create","Utwórz artefakt HTML","Przygotuj czytelny dokument z lokalnym podglądem.",docs,keywords="webview raport /artefakt html",badge="Czat"),
        NavigationTool("export-reply","Zapisz odpowiedź jako plik","Wybierz PDF, Word, Excel, HTML lub zwykły tekst.",docs,ToolAccess.REPLY,"eksport zapisz odpowiedź"),
        NavigationTool("image-generate","Wygeneruj obraz","Opisz po polsku, co chcesz zobaczyć. Generowanie jest lokalne.",media,keywords="zdjęcie obraz dreamshaper /obraz",badge="Czat"),
        NavigationTool("image-lab","Generator ręczny","Ustaw ziarno i szybkość; zapisz PNG w wybranym folderze.",media,keywords="test model konfiguracja losowość"),
        NavigationTool("image-edit","Edytuj obraz z projektu","Kadruj, koryguj kolory i dodaj napisy bez zmiany oryginału.",media,keywords="napis grafika png"),
        NavigationTool("image-analysis","Analizuj zdjęcie","Zadaj pytanie o wybrane zdjęcie.",media,ToolAccess.MODEL,"rozpoznanie wzrok analiza"),
        NavigationTool("dev.aurora.local.VOICE","Głos i notatki","Dyktowanie, odsłuch oraz notatki głosowe, gdy telefon je obsługuje.",media,ToolAccess.ALWAYS,"głos tts stt mowa wav"),
        NavigationTool("dev.aurora.local.REMINDERS","Zadania i przypomnienia","Ustaw przypomnienie lub wróć do zapisanych pozycji.",org,ToolAccess.ALWAYS,"alarm kalendarz powiadomienia"),
        NavigationTool("journal","Dziennik działań","Zobacz, co Aurora wykonała w bieżącej rozmowie.",org,ToolAccess.ALWAYS,"historia narzędzi wyniki log"),
    )
    val tools: List<NavigationTool> get() = highlights + GeneralTools.catalog.map {
        NavigationTool("utility:"+it.id,it.title,it.hint,util,keywords=it.id+" "+it.group+" narzędzia ogólne",badge=it.group)
    }
    private val marks=Regex("\\p{M}+")
    private val split=Regex("[^\\p{L}\\p{N}]+")
    fun normalize(s:String)=Normalizer.normalize(s.lowercase(Locale.ROOT),Normalizer.Form.NFD)
        .replace(marks,"").replace('ł','l')
    fun matches(query:String,s:String):Boolean {
        val value=normalize(s)
        val keys=normalize(query).take(100).split(split).filter(String::isNotBlank)
        return keys.all(value::contains)
    }
    private fun searchable(tool: NavigationTool) = tool.title+" "+tool.description+" "+tool.keywords+" "+tool.section.label

    fun find(section:ToolSection?,query:String):List<NavigationTool> {
        val candidates = tools.filter { section == null || it.section == section }
        val direct = candidates.filter { matches(query,searchable(it)) }
        if (direct.isNotEmpty() || query.isBlank()) return direct
        val keys = normalize(query).take(100).split(split).filter(String::isNotBlank)
        if (keys.isEmpty() || keys.none { it.length >= 5 }) return emptyList()
        return candidates.filter { tool ->
            val phrase = normalize(searchable(tool))
            val words by lazy { phrase.split(split).filter(String::isNotBlank) }
            keys.all { key -> phrase.contains(key) || key.length in 5..40 && words.any { near(key,it) } }
        }
    }

    /** Keep the inventory discoverable without showing dozens of commands on first open. */
    fun visible(section: ToolSection?, query: String, technicalExpanded: Boolean): List<NavigationTool> =
        find(section,query).filter {
            technicalExpanded || section == ToolSection.UTILITIES || query.isNotBlank() || it.section != ToolSection.UTILITIES
        }

    // At most one edit or adjacent transposition for whole terms; no fuzzy widening of short keys.
    private fun near(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        val first = (0 until minOf(a.length,b.length)).firstOrNull { a[it] != b[it] }
            ?: return a.length != b.length
        if (a.length == b.length) {
            return a.regionMatches(first+1,b,first+1,a.length-first-1) ||
                first+1 < a.length && a[first] == b[first+1] && a[first+1] == b[first] &&
                a.regionMatches(first+2,b,first+2,a.length-first-2)
        }
        val short = if (a.length < b.length) a else b
        val long = if (a.length < b.length) b else a
        return short.regionMatches(first,long,first+1,short.length-first)
    }
}
