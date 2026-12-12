package com.smnexstudio.panelglass.core.ui

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.smnexstudio.panelglass.core.model.WesternDigits
import java.util.Locale

/**
 * A sentence from the resources with its numbers written the way this app writes numbers.
 *
 * `stringResource` formats its arguments with the language's own digits, so in Arabic "تمت مراجعة %1$d/%2$d" comes out
 * as ٦٩/٠ while the badge beside it says "الصفحة 1": two kinds of digit on one card, which reads as a bug to anyone
 * holding the phone. Numbers here are Western in every language, so the wording comes from the resources and the
 * arguments are formatted with [Locale.US]; nothing else about the sentence changes.
 *
 * A string argument is wrapped in Unicode isolates (FSI…PDI) so a Latin run inside an Arabic sentence - a series name,
 * a path like `local/Solo Leveling/Ch 015` - keeps its own direction and stays where the sentence puts it instead of
 * dragging the words around it. The marks are invisible and change no word.
 */
@Composable
fun numberedString(@StringRes id: Int, vararg args: Any): String {
    val format = LocalContext.current.resources.getString(id)
    // A sentence with no arguments is returned as it is. Formatting it anyway read a literal "%" in it (the battery
    // threshold on Settings' wait list) as the start of a conversion and threw.
    if (args.isEmpty()) return format
    return String.format(Locale.US, format, *args.map(::isolated).toTypedArray())
}

/**
 * The plural form of [numberedString]: the count still picks the form the language asks for, and only the digits in the
 * sentence are held to Western.
 */
@Composable
fun numberedPlural(@PluralsRes id: Int, count: Int, vararg args: Any): String {
    val resources = LocalContext.current.resources
    val format = resources.getQuantityString(id, count)
    // The same guard [numberedString] carries, for the same reason: a form written with no arguments is returned as it
    // is, so a literal "%" in it is never read as the start of a conversion.
    if (args.isEmpty()) return format
    return String.format(Locale.US, format, *args.map(::isolated).toTypedArray())
}

/** First strong isolate … pop directional isolate: the bidi algorithm then reads [arg] as one run of its own. */
private fun isolated(arg: Any): Any = if (arg is String) "\u2068$arg\u2069" else arg

/**
 * Where a sentence's direction comes from, for anyone about to add a mark to a string.
 *
 * Compose resolves a paragraph's direction from the layout direction it is given, not from the first strong character
 * of the text. In an Arabic app every paragraph is laid out right to left whatever it starts with, so a sentence that
 * opens with a number - or with a Latin name, as `lang_default` does - is already read from its start and needs no mark
 * to keep it there. Adding one changes the bidi level of the first character and nothing on the screen: frames drawn
 * with and without it were byte-identical, for a digit-first plural and for a name-first label alike.
 *
 * The mark still matters where the direction is not the layout's: a Text given an explicit `TextDirection`, or the
 * framework `TextView`, which does pick its direction from the first strong character. The isolates in [numberedString]
 * are a different job - they keep a Latin run from dragging the words around it inside a sentence whose direction is
 * already decided.
 *
 * [text] marked as a run of its own for the bidi algorithm, for text whose language the screen does not know: a
 * `ComicInfo` summary in English inside an Arabic screen ends with its full stop at the wrong end of the line without
 * this, because the paragraph's direction puts the punctuation where the Arabic sentence would have it.
 */
fun bidiIsolated(text: String): String = "\u2068$text\u2069"

/**
 * Digits in [text] turned Western: the platform's own formatters write the digits of the device's language, so a size
 * read ٣١ م.ب in Arabic while every number the app formats itself read 31. Arabic-Indic and Extended Arabic-Indic both.
 */
fun westernDigits(text: String): String = WesternDigits.of(text)

/** A size for a person to read ([Formatter.formatShortFileSize]), held to Western digits like every other number here. */
fun westernFileSize(context: android.content.Context, bytes: Long): String =
    westernDigits(android.text.format.Formatter.formatShortFileSize(context, bytes))
