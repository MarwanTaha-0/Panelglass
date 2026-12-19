package com.smnexstudio.panelglass.core.engine.llm

import com.smnexstudio.panelglass.core.model.CustomProvider
import com.smnexstudio.panelglass.core.model.ThinkingControl

/**
 * What the key sheet says about its thinking switch, from the same answer the request itself uses.
 *
 * The catalogue is the source: the switch is dead only where the provider documents no control, or where this entry's
 * own server refused the field. A documented reduction keeps the switch live and says what it does. A model nobody has
 * verified keeps the switch live and says nothing, because nothing is known - silence is not success.
 */
object ThinkingControls {
    fun of(provider: CustomProvider, anthropic: Boolean, model: String, cap: String?, refused: Boolean): ThinkingControl {
        if (refused) return ThinkingControl.REFUSED
        return when (ThinkingPolicy.ask(provider, anthropic, model, cap).state) {
            ThinkingState.DISABLE -> ThinkingControl.OFF
            ThinkingState.REDUCE -> ThinkingControl.REDUCED
            ThinkingState.DEFAULT -> ThinkingControl.NO_CONTROL
            ThinkingState.UNKNOWN -> ThinkingControl.UNVERIFIED
        }
    }
}
