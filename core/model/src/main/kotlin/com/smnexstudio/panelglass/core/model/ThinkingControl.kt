package com.smnexstudio.panelglass.core.model

/**
 * What the key sheet may honestly say about its thinking switch for the model in front of him.
 *
 * The four states are different answers, not shades of one: a provider that refused the field, a provider that documents
 * no way to turn thinking off, a provider that documents only a lower effort, and a model nobody has verified. Only the
 * first two make the switch dead, because only those two mean the switch would do nothing.
 */
enum class ThinkingControl {
    /** The provider documents a way to turn thinking off for this model: the switch works and needs no note. */
    OFF,

    /** The provider documents only a lower effort: the switch works, and the note says it reduces rather than disables. */
    REDUCED,

    /** The provider documents no control at all for this model: the switch is drawn dead, with that reason. */
    NO_CONTROL,

    /** This entry's own server refused the field: the switch is drawn dead, with the refusal as the reason. */
    REFUSED,

    /** Nothing is verified for this model: the switch works, and the sheet claims nothing either way. */
    UNVERIFIED,
}
