package dev.nanochat

/** Data-free recipe for a completed local mission. Never reads files or starts execution. */
internal object MissionRecipes {
    enum class SlotKind { ARITHMETIC, PROJECT_FILE }
    data class Slot(val key: String, val label: String, val kind: SlotKind)

    private enum class Op(val wire: String, val title: String, val action: MissionAction) {
        CALC("calc", "Policz wyrażenie", MissionAction.CALC),
        READ("read", "Odczytaj plik projektu", MissionAction.READ),
        DIFF("diff", "Porównaj pliki projektu", MissionAction.DIFF),
        PDF("export.pdf", "Zapisz wynik jako nowy PDF", MissionAction.EXPORT),
        MD("export.md", "Zapisz wynik jako nowy Markdown", MissionAction.EXPORT),
        TXT("export.txt", "Zapisz wynik jako nowy TXT", MissionAction.EXPORT),
        DOCX("export.docx", "Zapisz wynik jako nowy Word", MissionAction.EXPORT),
        HTML("export.html", "Zapisz nowy statyczny HTML", MissionAction.EXPORT);
        val format get() = wire.substringAfter('.')
    }

    private const val VERSION = "aurora-recipe:1"
    private const val WIRE_LIMIT = 128
    private val byWire = Op.entries.associateBy(Op::wire)
    private val fileName = Regex("""[\p{L}\p{N}][\p{L}\p{M}\p{N} _.-]{0,88}\.(?:csv|txt|md)""", RegexOption.IGNORE_CASE)
    private val expression = Regex("""[0-9.,+\-*/^()×÷− ]{1,100}""")

    /** On explicit user save only. Store shape/format, never the original values or metadata. */
    fun capture(mission: Mission): String {
        require(mission.complete && mission.steps.all { it.status == MissionStatus.DONE && it.result.isNotBlank() }) {
            "Przepis można zapisać tylko z w pełni ukończonego zadania."
        }
        val ops = mission.steps.map { step ->
            when (step.action) {
                MissionAction.CALC -> Op.CALC
                MissionAction.READ -> Op.READ
                MissionAction.DIFF -> Op.DIFF
                MissionAction.EXPORT -> {
                    require(!step.file.isNullOrBlank()) { "Eksport nie ma zapisanego pliku." }
                    byWire["export." + step.input] ?: unavailable()
                }
                else -> unavailable()
            }
        }
        validate(ops)
        return (listOf(VERSION) + ops.map(Op::wire)).joinToString("\n")
    }

    fun actions(recipe: String): List<Pair<MissionAction, String>> = decode(recipe)
        .map { it.action to if (it.action == MissionAction.EXPORT) it.format else "" }

    fun acceptsFile(name: String): Boolean = fileName.matches(name)

    /** Empty slots are derived from the recipe; persisted recipes never contain their values. */
    fun slots(recipe: String): List<Slot> = slots(decode(recipe))

    /**
     * Create a fresh inactive mission. Supply [selectedProjectFiles] from the explicit
     * per-run file picker, never from all files visible to a project. The caller must display
     * this plan before starting it on the same project and re-check selected file authorization.
     */
    fun preview(recipe: String, inputs: Map<String, String>, selectedProjectFiles: Set<String>): Mission {
        val ops = decode(recipe)
        val slots = slots(ops)
        require(inputs.keys == slots.map(Slot::key).toSet()) {
            "Uzupełnij dokładnie wymagane pola przepisu."
        }
        val values = slots.associate { slot ->
            val value = inputs.getValue(slot.key).trim()
            when (slot.kind) {
                SlotKind.ARITHMETIC -> require(expression.matches(value) && value.any { it in '0'..'9' }) {
                    "Wpisz wyrażenie arytmetyczne bez tekstu."
                }
                SlotKind.PROJECT_FILE -> require(acceptsFile(value) && value in selectedProjectFiles) {
                    "Wybierz wskazany plik TXT, MD albo CSV w bieżącym projekcie."
                }
            }
            slot.key to value
        }
        val steps = ops.mapIndexed { index, op ->
            val one = "krok" + (index + 1)
            val input = when (op) {
                Op.CALC, Op.READ -> values.getValue(one)
                Op.DIFF -> {
                    val first = values.getValue("$one.a")
                    val second = values.getValue("$one.b")
                    require(first != second) { "Wybierz dwa różne pliki." }
                    "$first\n$second"
                }
                else -> op.format
            }
            MissionStep(op.action, op.title, input)
        }
        val goal = buildString {
            appendLine("Uruchom lokalny przepis. Bez internetu.")
            steps.forEach { step -> appendLine(step.title + ": " + step.input) }
        }.trimEnd()
        require(goal.length <= MissionPlan.GOAL) { "Plan przekracza dozwolony rozmiar." }
        val checked = steps.map { MissionPlan.checked(it, goal) }
        check(MissionPlan.validExportLayout(checked))
        return MissionPlan.new(goal, checked, active = false)
    }

    private fun slots(ops: List<Op>): List<Slot> = ops.flatMapIndexed { index, op ->
        val i = index + 1
        val key = "krok$i"
        when (op) {
            Op.CALC -> listOf(Slot(key, "$i. Wyrażenie", SlotKind.ARITHMETIC))
            Op.READ -> listOf(Slot(key, "$i. Plik", SlotKind.PROJECT_FILE))
            Op.DIFF -> listOf(Slot("$key.a", "$i. Pierwszy plik", SlotKind.PROJECT_FILE),
                Slot("$key.b", "$i. Drugi plik", SlotKind.PROJECT_FILE))
            else -> emptyList()
        }
    }

    private fun decode(recipe: String): List<Op> {
        require(recipe.length <= WIRE_LIMIT) { "Nieprawidłowy rozmiar przepisu." }
        val lines = recipe.split('\n')
        require(lines.firstOrNull() == VERSION) { "Nieznana wersja przepisu." }
        return lines.drop(1).map { byWire[it] ?: unavailable() }.also(::validate)
    }

    private fun validate(ops: List<Op>) {
        require(ops.size in 1..MissionPlan.LIMIT && ops.first().action != MissionAction.EXPORT &&
            ops.dropLast(1).none { it.action == MissionAction.EXPORT }) {
            "Przepis wymaga co najmniej jednego kroku lokalnego i może kończyć się jednym nowym plikiem."
        }
    }

    private fun unavailable(): Nothing =
        throw IllegalArgumentException("Ten krok nie nadaje się do lokalnego przepisu.")
}
