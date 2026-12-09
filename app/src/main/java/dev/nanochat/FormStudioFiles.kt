package dev.nanochat

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.FilterOutputStream
import java.io.OutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal class FormStudioStore(workspace: Workspace) {
    private val dir = File(workspace.root.parentFile, "forms")
    private val storage = AtomicFile(File(dir, "studio.json"))

    fun load(): FormStudioState = synchronized(lock) {
        try {
            storage.openRead().use {
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = it.read(buffer)
                    if (count < 0) break
                    require(out.size() + count <= FORM_STUDIO_BYTES) { "Plik studia przekracza limit rozmiaru." }
                    out.write(buffer, 0, count)
                }
                FormStudioCodec.decode(out.toByteArray())
            }
        } catch (_: FileNotFoundException) {
            require(!storage.baseFile.exists()) { "Nie udało się otworzyć pliku studia." }
            FormStudioState(FormStudioLogic.builtIns(), emptyList())
        }
    }

    private fun save(state: FormStudioState): FormStudioState {
        require(state.templates.size <= FORM_MAX_TEMPLATES) { "Limit to $FORM_MAX_TEMPLATES szablonów w projekcie. Usuń niepotrzebny szablon." }
        require(state.drafts.size <= FORM_MAX_DRAFTS) { "Limit to $FORM_MAX_DRAFTS szkiców w projekcie. Usuń niepotrzebny szkic." }
        require(dir.isDirectory || dir.mkdirs()) { "Nie udało się utworzyć folderu formularzy." }
        val bytes = FormStudioCodec.encode(state)
        val out = storage.startWrite()
        try {
            out.write(bytes); storage.finishWrite(out)
        } catch (e: Exception) { storage.failWrite(out); throw e }
        return state
    }

    fun saveTemplate(template: FormTemplate) = synchronized(lock) {
        FormStudioLogic.templateError(template)?.let { error(it) }
        val state = load()
        val replaced = state.templates.any { it.id == template.id }
        val next = if (replaced) state.templates.map { if (it.id == template.id) template else it } else state.templates + template
        save(state.copy(templates = next))
    }

    fun saveDraft(draft: FormDraft) = synchronized(lock) {
        FormStudioLogic.draftShapeError(draft)?.let { error(it) }
        val state = load()
        save(state.copy(drafts = listOf(draft) + state.drafts.filterNot { it.id == draft.id }))
    }

    fun autosaveDraft(draft: FormDraft, prior: FormDraft?): FormStudioState = synchronized(lock) {
        FormStudioLogic.draftShapeError(draft)?.let { error(it) }
        val state = load()
        val onDisk = state.drafts.firstOrNull { it.id == draft.id }
        if (onDisk == null || onDisk != prior) return@synchronized state
        save(state.copy(drafts = listOf(draft) + state.drafts.filterNot { it.id == draft.id }))
    }

    fun deleteTemplate(id: String) = synchronized(lock) {
        val state = load()
        save(state.copy(templates = state.templates.filterNot { it.id == id }))
    }

    fun deleteDraft(id: String) = synchronized(lock) {
        val state = load()
        save(state.copy(drafts = state.drafts.filterNot { it.id == id }))
    }

    companion object { private val lock = Any() }
}

internal object FormStudioExport {
    private val lock = Any()
    fun export(workspace: Workspace, draft: FormDraft, format: ExportFormat): String = synchronized(lock) {
        require(format == ExportFormat.PDF || format == ExportFormat.DOCX)
        FormStudioLogic.draftShapeError(draft)?.let { error(it) }
        require(FormStudioLogic.incomplete(draft).isEmpty()) { "Uzupełnij wymagane pola i popraw nieprawidłowe wartości." }
        val label = draft.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "-").trim().take(57).ifBlank { "formularz" }
        val base = "$label-${LocalDate.now()}"
        var name = "$base.${format.ext}"
        var suffix = 2
        while (workspace.file(name).exists()) {
            require(suffix < 1000) { "Zmień nazwę szkicu przed eksportem." }
            name = "$base-${suffix++}.${format.ext}"
        }
        val file = AtomicFile(workspace.file(name))
        val out = file.startWrite()
        try {
            if (format == ExportFormat.PDF) pdf(out, draft) else docx(out, draft)
            file.finishWrite(out)
        } catch (e: Exception) { file.failWrite(out); throw e }
        name
    }

    internal fun pdf(out: OutputStream, draft: FormDraft) {
        val pdf = PdfDocument()
        try {
            var n = 0
            var y = 0f
            var page: PdfDocument.Page? = null
            val ink = Color.rgb(25, 36, 57)
            val accent = Color.rgb(35, 83, 153)
            val neutral = Color.rgb(78, 91, 112)
            val paper = Color.rgb(224, 232, 245)
            fun paint(color: Int, size: Float, bold: Boolean = false) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                textSize = size
                typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
            }
            fun endPage() {
                page?.let {
                    val canvas = it.canvas
                    canvas.drawRect(48f, 784f, 547f, 785f, paint(paper, 1f))
                    val footer = "Strona $n"
                    val p = paint(neutral, 9.5f)
                    canvas.drawText(footer, 547f - p.measureText(footer), 806f, p)
                    pdf.finishPage(it)
                }
                page = null
            }
            fun beginPage() {
                endPage()
                n++
                page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, n).create())
                val canvas = checkNotNull(page).canvas
                canvas.drawRect(48f, 48f, 547f, 53f, paint(accent, 1f))
                y = 72f
            }
            fun layout(s: String, p: TextPaint) = StaticLayout.Builder.obtain(s, 0, s.length, p, 499)
                .setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(3f, 1f).setIncludePad(false).build()
            fun block(value: String, p: TextPaint, gap: Float) {
                val l = layout(value, p)
                var start = 0
                while (start < l.lineCount) {
                    var end = start
                    val top = l.getLineTop(start)
                    while (end < l.lineCount && y + l.getLineBottom(end) - top <= 764f) end++
                    if (end == start) { beginPage(); continue }
                    val h = l.getLineBottom(end - 1) - top
                    val canvas: Canvas = checkNotNull(page).canvas
                    canvas.save()
                    canvas.translate(48f, y)
                    canvas.clipRect(0f, 0f, 499f, h.toFloat())
                    canvas.translate(0f, -top.toFloat())
                    l.draw(canvas)
                    canvas.restore()
                    y += h + if (end == l.lineCount) gap else 0f
                    start = end
                    if (start < l.lineCount) beginPage()
                }
            }
            beginPage()
            block(draft.form.title, paint(ink, 29f, true), 10f)
            if (draft.form.subtitle.isNotBlank()) block(draft.form.subtitle.trim(), paint(neutral, 12f), 18f)
            val labelPaint = paint(accent, 11f, true)
            val valuePaint = paint(ink, 13f)
            FormStudioLogic.displayFields(draft).forEach { (label, value) ->
                val headingHeight = layout(label, labelPaint).height
                val firstLine = layout(value, valuePaint).getLineBottom(0)
                if (y + headingHeight + 4f + firstLine > 764f) beginPage()
                block(label, labelPaint, 4f)
                block(value, valuePaint, 15f)
            }
            endPage()
            pdf.writeTo(out)
        } finally { pdf.close() }
    }

    internal fun docx(out: OutputStream, draft: FormDraft) {
        val ns = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        fun xml(s: String) = buildString {
            s.codePoints().forEach { code ->
                when (code) {
                    38 -> append("&amp;")
                    60 -> append("&lt;")
                    62 -> append("&gt;")
                    9, 10, 13, in 32..0xD7FF, in 0xE000..0xFFFD, in 0x10000..0x10FFFF -> appendCodePoint(code)
                }
            }
        }
        fun paragraph(text: String, type: Int) = buildString {
            val (after, size, color) = when (type) {
                1 -> Triple(130, 56, "192439")
                2 -> Triple(260, 24, "4E5B70")
                3 -> Triple(60, 22, "235399")
                else -> Triple(180, 26, "192439")
            }
            append("<w:p><w:pPr>")
            if (type == 1 || type == 3) append("<w:keepNext/>")
            append("<w:spacing w:after=\"").append(after).append("\"/>")
            append("</w:pPr><w:r><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/>")
            if (type == 1 || type == 3) append("<w:b/>")
            append("<w:color w:val=\"").append(color).append("\"/><w:sz w:val=\"").append(size).append("\"/></w:rPr>")
            text.lineSequence().forEachIndexed { index, line ->
                if (index != 0) append("<w:br/>")
                line.split('\t').forEachIndexed { position, piece ->
                    if (position != 0) append("<w:tab/>")
                    append("<w:t xml:space=\"preserve\">").append(xml(piece)).append("</w:t>")
                }
            }
            append("</w:r></w:p>")
        }
        val document = buildString {
            append("<w:document xmlns:w=\"").append(ns).append("\"><w:body>")
            append(paragraph(draft.form.title, 1))
            if (draft.form.subtitle.isNotBlank()) append(paragraph(draft.form.subtitle.trim(), 2))
            FormStudioLogic.displayFields(draft).forEach { (label, value) ->
                append(paragraph(label, 3)).append(paragraph(value, 4))
            }
            append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\"/></w:sectPr>")
            append("</w:body></w:document>")
        }
        val header = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        val bundle = linkedMapOf(
            "[Content_Types].xml" to """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""",
            "_rels/.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""",
            "word/document.xml" to document
        )
        ZipOutputStream(object : FilterOutputStream(out) { override fun close() { flush() } }).use { zip ->
            bundle.forEach { (name, value) ->
                zip.putNextEntry(ZipEntry(name)); zip.write((header + value).encodeToByteArray()); zip.closeEntry()
            }
        }
    }
}
