package com.smnexstudio.panelglass.core.model

/**
 * The order a batch moves through his own models in when one of them keeps failing, and where it is on that order.
 *
 * The order is his: the Custom AI entries as he arranged them, each entry being a model with its own address and key.
 * What moves is a position on it, and the order itself is never rewritten.
 *
 * The walk is [KeyWalk]'s, which is his rule (Dec 30): the **first** move from the model the batch is on is one step
 * forward, and every move after that looks one step back first - the model the batch has already worked with - and goes
 * two forward from it when that one has failed too. A model that has failed since the last page that translated is not
 * tried again: it is what "may not be tried" means inside a batch. When there is nowhere left to go the batch stops.
 *
 * A page that translates puts the ladder back at the top: that model is the one the batch is on, what failed before it is
 * forgotten, and the next failure is a step back again. One working page is what says the model is answering.
 */
data class ModelLadder(
    /** His order, first model first: the entries' own ids. */
    val order: List<String>,
    /** The model the batch is on. */
    val current: String,
    /** Every model that has been asked and failed since the last page that translated. */
    val tried: Set<String> = setOf(current),
    /** Whether the next move is the walk's first, which is the one step forward. */
    val firstMove: Boolean = true,
) {
    /**
     * The same ladder after a page translated at [model]: that model is the one the batch is on, and nothing is tried.
     *
     * The walk carries on rather than starting over, so the next failure looks back one first, as every move after the
     * first one does - the model behind is the one the batch has just worked through.
     */
    fun succeeded(model: String): ModelLadder = copy(current = model, tried = setOf(model), firstMove = false)

    /**
     * Where the batch goes after the model it is on failed, or null when there is nowhere left to go.
     *
     * A model the order no longer holds - an entry deleted under a running batch - has nowhere to go, and guessing one
     * of his other models for him is not this class's to do.
     */
    fun step(): ModelLadder? {
        val index = order.indexOf(current)
        if (index < 0) return null
        val blocked: (Int) -> Boolean = { i -> order[i] in tried }
        val next = (if (firstMove) KeyWalk.first(order.size, index, blocked) else KeyWalk.after(order.size, index, blocked))
            ?: return null
        val model = order[next]
        return copy(current = model, tried = tried + model, firstMove = false)
    }

    /** Whether there is any model left that this one could hand over to. */
    val hasSomewhereToGo: Boolean get() = step() != null
}
