package com.smnexstudio.panelglass.core.model

/**
 * The order a batch moves through his own models in when one of them keeps failing, and where it is on that order.
 *
 * The order is his: the Custom AI entries as he arranged them, each entry being a model with its own address and key.
 * What moves is a position on it, and the order itself is never rewritten.
 *
 * The rule, which is his: three pages in a row that did not translate at the model it is on send it **one step back**,
 * to the model before the one that failed. If that one works the batch carries on with it. If it fails too, the batch
 * goes to the **first model in his order that has not been tried at all**. A step back is allowed to land on a model
 * that was tried before - going back is the point of it - while a step forward only ever lands on one that was not.
 * The first model has nothing behind it, so its failure is a step forward. When every model has been tried and every
 * one of them failed, there is nowhere left to go and the batch stops.
 *
 * A page that translates puts the ladder back at the top: that model is the one the batch is on, and what was tried
 * before it is forgotten. One working page is what says the model is answering again.
 *
 * The alternation is what makes the two halves meet: a step back is followed by a step forward and the other way
 * round, so a model that was just left behind is not asked again until the ones in front of it have had their turn.
 */
data class ModelLadder(
    /** His order, first model first: the entries' own ids. */
    val order: List<String>,
    /** The model the batch is on. */
    val current: String,
    /** Every model that has been asked and failed since the last page that translated. */
    val tried: Set<String> = setOf(current),
    /** Whether the next step is the one back, which is where a failure at a fresh model goes first. */
    val steppingBack: Boolean = true,
) {
    /** The same ladder after a page translated at [model]: that model is the one the batch is on, and nothing is tried. */
    fun succeeded(model: String): ModelLadder = copy(current = model, tried = setOf(model), steppingBack = true)

    /**
     * Where the batch goes after three pages in a row failed at [current], or null when every model has been tried.
     *
     * The step back comes first and is allowed onto a model that was tried before; the step forward is the first model
     * in the order that was not tried at all. At the first model there is nothing behind it, so it steps forward.
     */
    fun step(): ModelLadder? {
        // A model the order no longer holds - an entry deleted under a running batch - has nowhere to go, and guessing
        // one of his other models for him is not this class's to do.
        val index = order.indexOf(current)
        if (index < 0) return null
        if (steppingBack && index > 0) {
            val back = order[index - 1]
            return copy(current = back, tried = tried + back, steppingBack = false)
        }
        val forward = order.firstOrNull { it !in tried } ?: return null
        return copy(current = forward, tried = tried + forward, steppingBack = true)
    }

    /** Whether there is any model left that this one could hand over to. */
    val hasSomewhereToGo: Boolean get() = step() != null
}
