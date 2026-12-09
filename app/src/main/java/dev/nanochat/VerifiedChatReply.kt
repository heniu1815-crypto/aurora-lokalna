package dev.nanochat

/** Adopt a deterministic answer in the same transcript path regardless of the model selected. */
internal object VerifiedChatReply {
    const val MARKER = "verified_local_calculation"
    const val LABEL = "Policzono lokalnie"

    fun submit(session: Session, request: String): Boolean {
        val answer = VerifiedCalculation.answer(request) ?: return false
        if (session.messages.none { it.role == Role.USER }) session.title = request.trim().take(70)
        session.add(Role.USER, request)
        publish(session, answer)
        return true
    }

    /** Do not overwrite or replay side effects; only let a pure calculation answer on ordinary retry. */
    fun continueTurn(session: Session): Boolean {
        val request = session.messages.lastOrNull { it.role == Role.USER } ?: return false
        val last = session.messages.lastOrNull() ?: return false
        if (last != request && (last.role != Role.ASSISTANT || last.action != null ||
                session.messages.dropWhile { it.id != request.id }.any { it.role == Role.TOOL || it.action != null })) return false
        val answer = VerifiedCalculation.answer(request.text) ?: return false
        if (last.tool != MARKER || last.text != answer) publish(session, answer)
        return true
    }

    private fun publish(session: Session, answer: String) {
        session.add(Role.ASSISTANT, answer, tool = MARKER)
    }
}
