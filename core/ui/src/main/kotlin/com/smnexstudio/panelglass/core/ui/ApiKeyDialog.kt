package com.smnexstudio.panelglass.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import com.smnexstudio.panelglass.core.model.ModelChoice
import com.smnexstudio.panelglass.core.model.CustomAuth
import com.smnexstudio.panelglass.core.model.TranslationContract
import com.smnexstudio.panelglass.core.model.CustomProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.ModelSizeHint

/**
 * White card with a 2.5 dp Ink border and 24 dp radius, sitting on an 8 dp-offset Yellow "sticker" shadow.
 * Content is the caller's; [ApiKeyDialog] is the one use today.
 */
@Composable
fun StickerDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        StickerDialogFrame { content() }
    }
}

/**
 * The space a sticker card is laid out in: the whole window less the keyboard, with the card centred in what is left and
 * no wider than a dialog. A dialog window is not resized for the keyboard on every phone, so the card makes room for it
 * itself; the card's own cap then keeps it inside that space, and its buttons stay above the keyboard instead of under it.
 *
 * [modifier] exists for the captures: Robolectric has no keyboard, so a test adds the keyboard's height as padding the
 * same way `imePadding` adds the inset, and the layout is then the layout the phone draws.
 */
@Composable
fun StickerDialogFrame(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().imePadding().then(modifier).padding(horizontal = 16.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.widthIn(max = 560.dp)) { StickerCard(content) }
    }
}

/**
 * The card [StickerDialog] shows, without the window: the offset yellow sticker behind a bordered card.
 *
 * It is drawn on its own so a frame can show it. A dialog is a window of its own, and a capture taken in a test reaches
 * only the activity's window, so a frame of the dialog came out blank; and that window keeps Robolectric's
 * left-to-right direction whatever the locale says, which drew an Arabic card the English way. Drawn inside the screen,
 * the card follows the screen.
 */
@Composable
fun StickerCard(content: @Composable () -> Unit) {
    Box(Modifier.padding(end = 8.dp, bottom = 8.dp)) {
        val shape = RoundedCornerShape(24.dp)
        // Away from the card on the side it ends on, the way TokenCard's shadow does: right in English, left in Arabic.
        val shadowX = if (LocalLayoutDirection.current == LayoutDirection.Rtl) (-8).dp else 8.dp
        Box(Modifier.matchParentSize().offset(x = shadowX, y = 8.dp).clip(shape).background(Tokens.Yellow))
        Column(
            Modifier.fillMaxWidth().clip(shape).background(Tokens.Card).border(2.5.dp, Tokens.Ink, shape).padding(22.dp),
        ) { content() }
    }
}

/**
 * "<Provider> Key": the key (masked), and for providers that take one, the model id (a deliberate addition to
 * the mock — OpenRouter is unusable without it). Save hands back `null` for the key when the saved one is kept.
 *
 * The "Custom AI" engine also needs its server's address, so its sheet carries a third field and the save callback
 * gains a base-URL argument; every other engine passes `null` for it.
 */
/**
 * A model id as it is shown: the server's "models/" addressing is not part of the name, and an id saved before this
 * rule was written still carries it.
 */
fun modelLabel(id: String, prefix: String? = null): String =
    com.smnexstudio.panelglass.core.model.RoutePrefix.shown(id.trim(), prefix)

/**
 * The model list as the sheet shows it: everything the server answered, filtered by what he has typed, and ordered
 * usable first. The models that can translate keep the server's own order at the top, the ones that cannot are grouped
 * under them in the server's order too, and nothing is dropped: a marked model is still selectable.
 */
fun modelsForDisplay(choices: List<ModelChoice>, typed: String): List<ModelChoice> {
    val query = typed.trim().lowercase()
    val matching = if (query.isEmpty() || choices.any { it.id == typed.trim() }) choices
    else choices.filter { query in it.id.lowercase() || query in it.name.lowercase() }
    // sortedBy is stable, so the server's order survives inside each group.
    return matching.sortedBy { if (canChat(it)) 0 else 1 }
}

/** Whether a model can answer a chat request: what the server said when it said anything, else what its id says. */
fun canChat(choice: ModelChoice): Boolean = choice.canChat ?: servesChat(choice.id)

/**
 * Whether a model id can serve /chat/completions, by its own naming. Speech, image, embedding and moderation models are
 * listed all the same, marked as not for translation, and left selectable.
 */
fun servesChat(id: String): Boolean {
    val name = id.lowercase()
    return FAMILIES_THAT_CANNOT_CHAT.none { it in name }
}

/**
 * The families that cannot answer a chat request, by name.
 *
 * Used only when the server said nothing about a model ([canChat] asks the server first and this second), which is what
 * a plain `/v1/models` answer looks like: NVIDIA's carries no modality field, so a guard, a reranker and a calibration
 * model sat in his list as if they could translate. The list is deliberately a table rather than a rule, so a family
 * found later is one word here.
 */
internal val FAMILIES_THAT_CANNOT_CHAT = listOf(
    // Speech and image, which an OpenAI-shaped list often carries.
    "tts", "whisper", "transcribe", "embedding", "embed", "moderation", "dall-e", "image",
    "realtime", "audio", "speech", "sora",
    // Retrieval and safety: a reranker, a guardrail, a topic classifier, a PII filter, a calibration model.
    "rerank", "retriever", "guard", "safety", "calibration", "pii",
    // Code completion: a base model trained to continue code, not to answer.
    "starcoder", "codegemma", "codellama",
)

/** A model smaller than this is warned about: it is unlikely to follow the translation format. */
private const val SMALL_MODEL_BILLIONS = 2.0

/**
 * One model in the list: the id in bold, the provider's own name under it when it says something else, and a note when
 * the model cannot serve chat completions. Its own function so a capture renders exactly what the list renders.
 */
@Composable
fun ModelChoiceText(choice: ModelChoice) {
    Column {
        Text(choice.id, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 13.sp, color = Tokens.Ink)
        if (choice.name != choice.id) Text(
            choice.name, fontFamily = Jakarta, fontSize = 11.sp, color = Tokens.MutedText,
        )
        // Every model the server lists is here, in its own order. One that cannot serve chat completions is marked and
        // still selectable: he may want to try it.
        // Red, from the theme's own error colour rather than a hex: it has to read in both directions and in every
        // theme, and a colour picked by hand reads in one of them and disappears in the next.
        if (!canChat(choice)) Text(
            stringResource(R.string.key_model_not_for_chat), fontFamily = Jakarta,
            fontSize = 10.sp, color = Tokens.ErrorText,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
/**
 * The key sheet's card, without the window around it.
 *
 * Drawn on its own for the same reason [StickerCard] is: a dialog is a window of its own, and a capture taken in a test
 * reaches only the activity's window, so a frame of the dialog itself came out blank. [ApiKeyDialog] is the window.
 */
fun ApiKeyCard(
    engine: EngineId,
    hasKey: Boolean,
    currentModel: String,
    onSave: (key: String?, model: String?, baseUrl: String?, allowThinking: Boolean) -> Unit,
    onRemove: (() -> Unit)?,
    /** Closes the sheet: the card's own buttons call it, and the window around the card is the caller's. */
    onDismiss: () -> Unit,
    /** (id, display name) pairs for the model dropdown; empty leaves the field as plain text. */
    modelChoices: List<ModelChoice> = emptyList(),
    modelsLoading: Boolean = false,
    modelsError: String? = null,
    /**
     * Asks for the provider's model list, with the key typed so far (null = the saved key) and the address typed so far
     * (null = the saved one). Null: no listing.
     */
    onLoadModels: ((typedKey: String?, typedBaseUrl: String?) -> Unit)? = null,
    /** The server's address, for the "Custom AI" engine; null for every other engine. */
    currentBaseUrl: String = "",
    /** Which of the user's Custom AI entries this sheet is for, so one entry's typed values never carry to another. */
    entryKey: String? = null,
    /** Whether the list is asked for as the sheet opens; a Custom AI entry opens on the list it last answered with. */
    autoLoadModels: Boolean = true,
    /** Whether a test call is in flight; the button is not offered while it is, so a second tap cannot double it. */
    testing: Boolean = false,
    /** What the test said: works and how long it took, or why it failed. Null until one has run. */
    testResult: String? = null,
    /** Whether [testResult] is a failure, so it is drawn as one. */
    testFailed: Boolean = false,
    /** The server's own answer, under [testResult]: the status and the sentence it sent, as it came. */
    testDetail: String? = null,
    /** Asks the entry's own server whether the key and model in the fields answer. Null: no test offered. */
    onTest: ((typedKey: String?, model: String?, typedBaseUrl: String?) -> Unit)? = null,
    /** The entry's saved "allow the model to think"; off unless he turned it on for this key. */
    allowThinking: Boolean = false,
    /** What may honestly be said about the switch for this model: dead only where nothing can be done, with the reason. */
    thinkingControl: com.smnexstudio.panelglass.core.model.ThinkingControl =
        com.smnexstudio.panelglass.core.model.ThinkingControl.UNVERIFIED,
    /**
     * How the field that turned thinking off was judged, when one was found: a provider that reported no reasoning
     * confirmed it, and one that said nothing about reasoning left it unconfirmed. Null before anything is decided.
     */
    thinkingEvidence: String? = null,
    /** The shape this entry's model is asked in: picked from its name, and his to change. */
    contract: TranslationContract = TranslationContract.NORMAL,
    /** Called when he picks another shape. Null draws the row as a statement rather than a choice. */
    onContract: ((TranslationContract) -> Unit)? = null,
    /** Whether the shape is locked: the sheet's choice is final, and nothing is detected or tried in its place. */
    contractLocked: Boolean = false,
    /** Called when he locks or unlocks the shape. Null draws no lock at all. */
    onLockContract: ((Boolean) -> Unit)? = null,
    /** The header this entry's key travels in: what its server's answer taught, or what he picked here. */
    auth: CustomAuth = CustomAuth.BEARER,
    /** Called when he picks another header. Null draws the row as a statement rather than a choice. */
    onAuth: ((CustomAuth) -> Unit)? = null,
    /** Whether the header is locked: the key is sent in it and in no other, and nothing is probed. */
    authLocked: Boolean = false,
    /** Called when he locks or unlocks the header. Null draws no lock at all. */
    onLockAuth: ((Boolean) -> Unit)? = null,
    /** The segment this entry's server puts in front of its model ids, once it has taught us one. */
    routePrefix: String? = null,
    /** The last save could not learn this server's shape, so the id is stored exactly as it was typed. */
    shapeUnknown: Boolean = false,
    /**
     * The key saved for this entry, for the copy button beside the field: read only when he presses it, and never held
     * in the sheet's state, because the key is masked on screen and this is the one way it leaves the entry without
     * being shown. Null draws no copy button, which is what every other engine's sheet gets.
     */
    onCopyKey: (suspend () -> String?)? = null,
) {
    var key by remember(engine, entryKey) { mutableStateOf("") }
    var model by remember(engine, entryKey) { mutableStateOf(modelLabel(currentModel, routePrefix)) }
    // Custom AI: the provider is read from the saved address; a sheet with none saved starts on the default preset.
    val startProvider = if (currentBaseUrl.isBlank()) CustomProvider.DEFAULT else CustomProvider.of(currentBaseUrl)
    var provider by remember(engine, entryKey) { mutableStateOf(startProvider) }
    var baseUrl by remember(engine, entryKey) { mutableStateOf(if (startProvider.isPreset) startProvider.baseUrl else currentBaseUrl) }
    var menuOpen by remember(engine, entryKey) { mutableStateOf(false) }
    // Custom AI only: whether this entry's model may think before it answers. Saved with the entry.
    var think by remember(engine, entryKey) { mutableStateOf(allowThinking) }
    // (saved host, new host) while the sheet asks whether the saved key may go to the new server.
    var hostPrompt by remember(engine, entryKey) { mutableStateOf<Pair<String, String>?>(null) }
    val keyFocus = remember { FocusRequester() }
    // The copy button: the key goes to the clipboard and is never drawn, and the line under it says it went.
    val clipboard = LocalClipboardManager.current
    val copyScope = rememberCoroutineScope()
    var copied by remember(engine, entryKey) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }
    LaunchedEffect(engine, entryKey) { if (autoLoadModels && hasKey) onLoadModels?.invoke(null, currentBaseUrl.trim().ifEmpty { null }) }
    val wantsBaseUrl = engine == EngineId.CUSTOM
    val canSave = apiKeyCanSave(engine, hasKey, key, model, baseUrl)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Tokens.Ink, unfocusedBorderColor = Tokens.Border,
        focusedTextColor = Tokens.Ink, unfocusedTextColor = Tokens.Ink, cursorColor = Tokens.Ink,
        focusedPlaceholderColor = Tokens.MutedText, unfocusedPlaceholderColor = Tokens.MutedText,
    )
    StickerCard {
        // Six provider chips, a key, a model, an address and two notes outgrow a phone screen: the card is capped to the
        // window it is drawn in and its body scrolls, so the actions under it are always on the screen and reachable.
        // The cap follows the window rather than the screen, so a keyboard that shrinks the window shrinks the card.
        // Two layouts, chosen by the room the window gives. With room, the body scrolls under a pinned action row, which
        // keeps SAVE on the screen at any height. When the window is too short for both, the card scrolls as one so the
        // fields keep a real height and the actions sit at the end of the same scroll, instead of the body collapsing to
        // nothing while the actions stay alone on a card with no fields in it.
        val body: @Composable () -> Unit = {

        Text(
            numberedString(R.string.key_title, engine.uiName()), fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        if (wantsBaseUrl) {
            ProviderRow(provider) { picked ->
                provider = picked
                hostPrompt = null
                // A preset brings its address; Custom brings back the user's own saved one, or an empty field.
                baseUrl = when {
                    picked.isPreset -> picked.baseUrl
                    !CustomProvider.of(currentBaseUrl).isPreset -> currentBaseUrl
                    else -> ""
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        // The key row, with the room for the copy button kept whether or not it is drawn: the field's width does not
        // change when there is something to copy, so nothing moves under his finger.
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = key, onValueChange = { key = it; hostPrompt = null },
                placeholder = { Text(stringResource(if (hasKey) R.string.key_hint_saved else R.string.key_hint)) },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                shape = RoundedCornerShape(14.dp), colors = fieldColors,
                modifier = Modifier.weight(1f).focusRequester(keyFocus),
            )
            if (onCopyKey != null) {
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    // Something to copy is either what he typed or a key already saved; with neither there is no button.
                    if (key.isNotBlank() || hasKey) {
                        IconButton(
                            onClick = {
                                copyScope.launch {
                                    val text = keyToCopy(key, onCopyKey.invoke()) ?: return@launch
                                    clipboard.setText(AnnotatedString(text))
                                    copied = true
                                }
                            },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Filled.ContentCopy,
                                contentDescription = stringResource(R.string.key_copy),
                                tint = Tokens.InkSoft, modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
        if (onCopyKey != null) {
            // The sentence that says it went, in a slot of a fixed height: the sheet does not grow for a line that
            // lasts a second and a half, and the field above it does not move.
            Box(Modifier.fillMaxWidth().height(18.dp), contentAlignment = Alignment.CenterEnd) {
                if (copied) {
                    Text(
                        stringResource(R.string.key_copied),
                        fontFamily = Jakarta, fontSize = 11.sp, lineHeight = 15.sp, color = Tokens.InkSoft,
                    )
                }
            }
        }
        if (engine.hasModel) {
            Spacer(Modifier.height(10.dp))
            // Editable dropdown: pick from the key's own model list, or type any id. Typing filters the list.
            val shown = remember(modelChoices, model) { modelsForDisplay(modelChoices, model) }
            ExposedDropdownMenuBox(expanded = menuOpen && shown.isNotEmpty(), onExpandedChange = { menuOpen = it }) {
                OutlinedTextField(
                    // Typing is free text and never opens the list (it would cover SAVE); a tap on the field or its arrow does.
                    value = model, onValueChange = { model = it },
                    placeholder = {
                        Text(if (wantsBaseUrl) provider.modelHint else engine.defaultModel.orEmpty().ifEmpty { "provider/model-name" })
                    },
                    label = { Text(stringResource(R.string.key_model)) },
                    singleLine = true,
                    // A model id is a left-to-right token. In a right-to-left layout the field scrolled to its end, so
                    // the id read backwards and its first characters fell outside the field.
                    textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr, textAlign = TextAlign.Start),
                    trailingIcon = if (modelChoices.isNotEmpty()) ({ ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuOpen) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    shape = RoundedCornerShape(14.dp), colors = fieldColors,
                    modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryEditable),
                )
                ExposedDropdownMenu(
                    expanded = menuOpen && shown.isNotEmpty(), onDismissRequest = { menuOpen = false },
                    containerColor = Tokens.Card,
                    // A little narrower than the sheet it drops from, so the list reads as inside it rather than flush
                    // with its edges; it still scrolls inside a bounded height.
                    modifier = Modifier.heightIn(max = 280.dp).fillMaxWidth(0.96f),
                ) {
                    for (choice in shown) DropdownMenuItem(
                        // The names are smaller than the field's own text and sit further apart, so a long list reads
                        // as a list of names rather than a block: a bigger gap between rows and a smaller line inside.
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
                        text = { ModelChoiceText(choice) },
                        onClick = { model = choice.id; menuOpen = false },
                    )
                }
            }
            // The shape of this server's ids is not known yet, so nothing was stripped from what he typed: said here
            // rather than left for him to notice that one server's ids look different from another's.
            if (shapeUnknown && wantsBaseUrl) {
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.key_model_shape_unknown),
                    fontFamily = Jakarta, fontSize = 11.5.sp, lineHeight = 15.sp, color = Tokens.MutedText,
                )
            }
            if (onLoadModels != null) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            modelsLoading -> stringResource(R.string.key_models_loading)
                            modelsError != null -> modelsError
                            modelChoices.isNotEmpty() -> numberedPlural(R.plurals.key_models_count, modelChoices.size, modelChoices.size)
                            else -> stringResource(R.string.key_models_hint)
                        },
                        fontFamily = Jakarta, fontSize = 11.5.sp, lineHeight = 15.sp,
                        color = if (modelsError != null) Tokens.ErrorText else Tokens.MutedText, modifier = Modifier.weight(1f),
                    )
                    TextAction(stringResource(R.string.key_refresh), Tokens.AccentText) {
                        onLoadModels(key.trim().ifEmpty { null }, baseUrl.trim().ifEmpty { null })
                    }
                }
            }
            // The list and the test sit under the model they are about, before the notes that describe how the request
            // is shaped: what he is choosing here is the model, and these two are how he finds out it answers.
            // The test is offered as soon as there is a key, the saved one or one typed and not saved: trying it never
            // waits for a save. The button carries the spinner while the request is out and cannot be tapped again, and
            // the one line beneath it is where the outcome lands: works, or the reason it failed. No waiting words.
            if (onTest != null && (hasKey || key.isNotBlank())) {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                    WaitingAction(stringResource(R.string.key_test), waiting = testing) {
                        onTest(key.trim().ifEmpty { null }, model.trim(), baseUrl.trim().ifEmpty { null })
                    }
                }
                Text(
                    testResult ?: stringResource(R.string.key_test_note),
                    fontFamily = Jakarta, fontSize = 11.5.sp, lineHeight = 15.sp,
                    color = if (testFailed) Tokens.ErrorText else Tokens.MutedText,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                )
                // What the server itself said, under the sheet's own sentence: a refusal is read from the server's
                // words, not from our name for them.
                if (testDetail != null) {
                    Text(
                        testDetail,
                        fontFamily = Jakarta, fontSize = 11.sp, lineHeight = 14.sp, color = Tokens.InkSoft,
                        maxLines = 4, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    )
                }
            }
            // How the key travels: the header this entry's server took, shown so he can see it, and his to change.
            if (wantsBaseUrl) {
                Spacer(Modifier.height(10.dp))
                AuthRow(selected = auth, onPick = onAuth, locked = authLocked, onLock = onLockAuth)
            }
            // How this model is asked, when the model is not a chat model: a translation engine is sent the language pair
            // and the text, and a small model that drops the JSON shape gets numbered lines. Picked from the model's own
            // name, and his to change, so a wrong guess costs one tap.
            if (wantsBaseUrl) {
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, Tokens.Border, RoundedCornerShape(12.dp))
                        .padding(14.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.key_contract),
                            fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 14.sp, color = Tokens.Ink,
                            modifier = Modifier.weight(1f),
                        )
                        if (onLockContract != null) SectionLock(
                            locked = contractLocked, onToggle = onLockContract,
                            lockLabel = R.string.key_contract_lock, unlockLabel = R.string.key_contract_unlock,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(if (contractLocked) R.string.key_contract_locked_note else R.string.key_contract_note),
                        fontFamily = Jakarta, fontSize = 11.5.sp, lineHeight = 15.sp, color = Tokens.MutedText,
                    )
                    Spacer(Modifier.height(8.dp))
                    for (option in TranslationContract.entries) {
                        val chosen = option == contract
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .then(if (onContract != null) Modifier.clickable { onContract(option) } else Modifier)
                                .padding(vertical = 8.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (chosen) "●" else "○",
                                fontFamily = Jakarta, fontSize = 13.sp, color = if (chosen) Tokens.Ink else Tokens.InkFaint,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                stringResource(option.label()),
                                fontFamily = Jakarta, fontWeight = if (chosen) FontWeight.W700 else FontWeight.W500,
                                fontSize = 13.sp, color = if (chosen) Tokens.Ink else Tokens.MutedText,
                            )
                        }
                    }
                    // What the chosen shape costs, when it costs something worth saying: one request per text is the
                    // shape that turns a page into a dozen calls, and the sheet says so rather than leaving it to be
                    // discovered on a slow endpoint.
                    if (contract == TranslationContract.NMT_PAIR) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.key_contract_pair_cost),
                            fontFamily = Jakarta, fontSize = 11.sp, lineHeight = 15.sp, color = Tokens.InkSoft,
                        )
                    }
                }
            }
            // A very small model cannot follow the translation format. The user is told, but never stopped: some
            // small models manage, and the choice is theirs.
            if (engine == EngineId.CUSTOM) {
                val size = remember(model) { ModelSizeHint.parameterBillions(model) }
                if (size != null && size < SMALL_MODEL_BILLIONS) {
                    // Ink on the yellow tint, as the host warning below: yellow text on the white card was unreadable.
                    Text(
                        stringResource(R.string.key_small_model_warning),
                        fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 11.5.sp, lineHeight = 15.sp, color = Tokens.Ink,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(10.dp))
                            .background(Tokens.YellowTint).border(1.dp, Tokens.YellowDeep, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
            // A translation needs no reasoning, and on a model that thinks first the thinking is billed against the same
            // output ceiling as the answer: off unless he asks for it, and the note says what it costs him.
            if (wantsBaseUrl) {
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, Tokens.Border, RoundedCornerShape(12.dp)),
                ) {
                    val dead = thinkingControl == com.smnexstudio.panelglass.core.model.ThinkingControl.REFUSED ||
                        thinkingControl == com.smnexstudio.panelglass.core.model.ThinkingControl.NO_CONTROL
                    if (dead) {
                        // Two different reasons for the same dead switch, said differently: the server refused the
                        // field, or the provider documents no way to turn thinking off at all. A switch that would do
                        // nothing is drawn dead rather than left to look useful.
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            Text(
                                stringResource(R.string.key_allow_thinking),
                                fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 14.sp, color = Tokens.InkFaint,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                stringResource(
                                    if (thinkingControl == com.smnexstudio.panelglass.core.model.ThinkingControl.REFUSED) {
                                        R.string.key_thinking_refused
                                    } else {
                                        R.string.key_thinking_no_control
                                    },
                                ),
                                fontFamily = Jakarta, fontSize = 11.5.sp, lineHeight = 15.sp, color = Tokens.MutedText,
                            )
                        }
                    } else {
                        // A Column, not the Box: the row, the note and the evidence are three lines stacked, and in a
                        // Box they would be drawn on top of one another.
                        Column(Modifier.fillMaxWidth()) {
                        ToggleCardRow(
                            label = stringResource(R.string.key_allow_thinking),
                            secondary = stringResource(R.string.key_allow_thinking_note),
                            checked = think,
                            onChange = { think = it },
                        )
                        // A documented reduction is a different thing from a disable, and the switch is live: the note
                        // says what it will actually do rather than letting the label promise an off it cannot reach.
                        if (thinkingControl == com.smnexstudio.panelglass.core.model.ThinkingControl.REDUCED) {
                            Text(
                                stringResource(R.string.key_thinking_reduces),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                                fontFamily = Jakarta, fontSize = 11.sp, lineHeight = 15.sp, color = Tokens.InkSoft,
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                        // What is known about the off state, under the switch: confirmed by the provider's own reply,
                        // or only asked for. Two different things, said differently, because "no number came back" is
                        // not the same answer as "the number was zero".
                        val evidence = when {
                            think -> null
                            thinkingEvidence == com.smnexstudio.panelglass.core.model.CustomAiEntry.THINKING_CONFIRMED ->
                                R.string.key_thinking_confirmed
                            thinkingEvidence == com.smnexstudio.panelglass.core.model.CustomAiEntry.THINKING_UNVERIFIED ->
                                R.string.key_thinking_unverified
                            else -> null
                        }
                        if (evidence != null) {
                            Text(
                                stringResource(evidence),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 0.dp),
                                fontFamily = Jakarta, fontSize = 11.sp, lineHeight = 15.sp, color = Tokens.InkSoft,
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        }
                    }
                }
            }
        }
        if (wantsBaseUrl) {
            Spacer(Modifier.height(10.dp))
            // A preset's address is shown, locked; only Custom takes a typed one.
            OutlinedTextField(
                value = baseUrl, onValueChange = { baseUrl = it; hostPrompt = null },
                enabled = !provider.isPreset,
                placeholder = { Text(stringResource(R.string.key_base_url_hint)) },
                label = { Text(stringResource(R.string.key_base_url)) },
                leadingIcon = if (provider.isPreset) ({ Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
                singleLine = true,
                // An address is left to right: in a right-to-left layout the field scrolled to its end and showed
                // "tps://api.openai.com/v1", with the leading h outside it.
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr, textAlign = TextAlign.Start),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Tokens.Ink, unfocusedBorderColor = Tokens.Border, disabledBorderColor = Tokens.Border,
                    focusedTextColor = Tokens.Ink, unfocusedTextColor = Tokens.Ink, disabledTextColor = Tokens.Ink, cursorColor = Tokens.Ink,
                    focusedPlaceholderColor = Tokens.MutedText, unfocusedPlaceholderColor = Tokens.MutedText,
                    disabledLabelColor = Tokens.InkSoft, disabledLeadingIconColor = Tokens.InkSoft, disabledContainerColor = Tokens.Bg,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (provider == CustomProvider.GEMINI) stringResource(R.string.key_gemini_compat_note)
                else if (provider.isPreset) stringResource(R.string.key_base_url_set_by, provider.displayName)
                else stringResource(R.string.key_base_url_note),
                fontFamily = Jakarta, fontSize = 11.5.sp, lineHeight = 15.sp, color = Tokens.MutedText,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            stringResource(R.string.key_note, if (wantsBaseUrl && provider.isPreset) provider.displayName else engine.uiName()),
            fontFamily = Jakarta, fontWeight = FontWeight.W500, fontSize = 11.5.sp, lineHeight = 16.sp, color = Tokens.MutedText,
        )
        }
        val actions: @Composable () -> Unit = {
        val save = {
            onSave(key.trim().ifEmpty { null }, if (engine.hasModel) model.trim() else null, if (wantsBaseUrl) baseUrl.trim() else null, think); onDismiss()
        }
        val prompt = hostPrompt
        if (prompt != null) {
            // The saved key was entered for another server. The user may only be fixing a typo in the host, so the key is
            // never dropped by itself: they choose to keep it for the new host or to type a new one.
            val (savedHost, newHost) = prompt
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Tokens.YellowTint)
                    .border(1.dp, Tokens.YellowDeep, RoundedCornerShape(14.dp)).padding(14.dp),
            ) {
                Text(
                    numberedString(R.string.key_host_changed, newHost, savedHost),
                    fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 13.sp, lineHeight = 18.sp, color = Tokens.Ink,
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                    TextAction(stringResource(R.string.key_host_new_key), Tokens.AccentText) { hostPrompt = null; keyFocus.requestFocus() }
                    Spacer(Modifier.width(8.dp))
                    PrimaryPill(stringResource(R.string.key_host_keep).uppercase(), enabled = canSave, letterSpaced = true, onClick = save)
                }
            }
        } else {
            // A FlowRow, not a Row: three actions on one line are wider than a small screen at a large type size, and a
            // Row squeezes the last one until SAVE is drawn as a sliver with its letters stacked. Here each keeps the
            // width it asks for and the one that does not fit moves to the next line.
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasKey && onRemove != null) {
                    TextAction(stringResource(R.string.key_remove), Tokens.Error) { onRemove(); onDismiss() }
                }
                TextAction(stringResource(R.string.action_cancel), Tokens.InkSoft, onDismiss)
                PrimaryPill(stringResource(R.string.action_save).uppercase(), enabled = canSave, letterSpaced = true, onClick = {
                    val change = if (wantsBaseUrl) keyHostChange(engine, hasKey, key, currentBaseUrl, baseUrl) else null
                    if (change != null) hostPrompt = change else save()
                })
            }
        }
        }
        // The room the window gives the card is the constraint itself, so nothing here guesses at a window size or an
        // inset: the frame outside has already taken the keyboard off, and this measures what is left.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // An unbounded parent (a card drawn inside a scrolling column, as a frame in a capture is) already scrolls
            // and has no room to divide: the card is laid out as one column there. A weighted body under an unbounded
            // parent collapses to nothing, which is the defect this layout exists to prevent, and a second scroll inside
            // the parent's would be refused outright.
            if (!constraints.hasBoundedHeight) {
                Column(Modifier.fillMaxWidth()) {
                    body()
                    Spacer(Modifier.height(14.dp))
                    actions()
                }
            } else if (maxHeight < 320.dp) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    body()
                    Spacer(Modifier.height(14.dp))
                    actions()
                }
            } else {
                Column(Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { body() }
                    Spacer(Modifier.height(14.dp))
                    actions()
                }
            }
        }
    }
}

/**
 * An action that says what it is doing: a spinner and its own label while the request is out, and no way to tap it a
 * second time. The line beside it carries the wait and then the outcome, so both stay in one place.
 */
@Composable
private fun WaitingAction(label: String, waiting: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(12.dp))
            .then(if (waiting) Modifier else Modifier.clickable(onClick = onClick))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (waiting) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Tokens.AccentText)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            label, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 13.sp, color = Tokens.AccentText,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The key sheet as a dialog: [ApiKeyCard] inside the app's sticker window. Every argument is the card's, and
 * [onDismiss] closes the window.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApiKeyDialog(
    engine: EngineId,
    hasKey: Boolean,
    currentModel: String,
    onSave: (key: String?, model: String?, baseUrl: String?, allowThinking: Boolean) -> Unit,
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit,
    modelChoices: List<ModelChoice> = emptyList(),
    modelsLoading: Boolean = false,
    modelsError: String? = null,
    onLoadModels: ((typedKey: String?, typedBaseUrl: String?) -> Unit)? = null,
    currentBaseUrl: String = "",
    entryKey: String? = null,
    autoLoadModels: Boolean = true,
    testing: Boolean = false,
    testResult: String? = null,
    testFailed: Boolean = false,
    testDetail: String? = null,
    onTest: ((typedKey: String?, model: String?, typedBaseUrl: String?) -> Unit)? = null,
    allowThinking: Boolean = false,
    thinkingControl: com.smnexstudio.panelglass.core.model.ThinkingControl =
        com.smnexstudio.panelglass.core.model.ThinkingControl.UNVERIFIED,
    thinkingEvidence: String? = null,
    contract: TranslationContract = TranslationContract.NORMAL,
    onContract: ((TranslationContract) -> Unit)? = null,
    /** Whether the shape is locked: the sheet's choice is final, and nothing is detected or tried in its place. */
    contractLocked: Boolean = false,
    /** Called when he locks or unlocks the shape. Null draws no lock at all. */
    onLockContract: ((Boolean) -> Unit)? = null,
    auth: CustomAuth = CustomAuth.BEARER,
    onAuth: ((CustomAuth) -> Unit)? = null,
    /** Whether the header is locked: the key is sent in it and in no other, and nothing is probed. */
    authLocked: Boolean = false,
    /** Called when he locks or unlocks the header. Null draws no lock at all. */
    onLockAuth: ((Boolean) -> Unit)? = null,
    routePrefix: String? = null,
    shapeUnknown: Boolean = false,
    /**
     * The key saved for this entry, for the copy button beside the field: read only when he presses it, and never held
     * in the sheet's state, because the key is masked on screen and this is the one way it leaves the entry without
     * being shown. Null draws no copy button, which is what every other engine's sheet gets.
     */
    onCopyKey: (suspend () -> String?)? = null,
) {
    StickerDialog(onDismiss) {
        ApiKeyCard(
            engine = engine, hasKey = hasKey, currentModel = currentModel, onSave = onSave, onRemove = onRemove,
            onDismiss = onDismiss,
            modelChoices = modelChoices, modelsLoading = modelsLoading, modelsError = modelsError,
            onLoadModels = onLoadModels, currentBaseUrl = currentBaseUrl, entryKey = entryKey,
            autoLoadModels = autoLoadModels, testing = testing, testResult = testResult, testFailed = testFailed,
            testDetail = testDetail,
            onTest = onTest, allowThinking = allowThinking, thinkingEvidence = thinkingEvidence, thinkingControl = thinkingControl,
            contract = contract, onContract = onContract, contractLocked = contractLocked, onLockContract = onLockContract,
            auth = auth, onAuth = onAuth, authLocked = authLocked, onLockAuth = onLockAuth,
            routePrefix = routePrefix, shapeUnknown = shapeUnknown, onCopyKey = onCopyKey,
        )
    }
}

/**
 * The Custom AI sheet's provider choice: the named presets, then Custom. The picked one is yellow with an Ink border,
 * as the Save pill; each is a radio button for TalkBack.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderRow(selected: CustomProvider, onPick: (CustomProvider) -> Unit) {
    Text(stringResource(R.string.key_provider), fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 12.sp, color = Tokens.InkSoft)
    Spacer(Modifier.height(6.dp))
    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (p in CustomProvider.presets + CustomProvider.CUSTOM) {
            val on = p == selected
            val shape = RoundedCornerShape(50)
            Box(
                Modifier.heightIn(min = 40.dp).clip(shape)
                    .background(if (on) Tokens.Yellow else Tokens.Card)
                    .border(if (on) 2.dp else 1.dp, if (on) Tokens.Ink else Tokens.Border, shape)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onPick(p) })
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (p.isPreset) p.displayName else stringResource(R.string.key_provider_custom),
                    fontFamily = Jakarta, fontWeight = if (on) FontWeight.W800 else FontWeight.W600, fontSize = 13.sp, color = Tokens.Ink,
                )
            }
        }
    }
}

/**
 * The Custom AI sheet's key header: the three shapes an OpenAI-compatible gateway takes a key in, in the order the app
 * tries them. What the server taught is what is picked; a pick here is his own and is used as it stands until the key or
 * the address changes. The names are the wire names, so they are drawn as they are in every language.
 */
@Composable
private fun AuthRow(
    selected: CustomAuth,
    onPick: ((CustomAuth) -> Unit)?,
    locked: Boolean = false,
    onLock: ((Boolean) -> Unit)? = null,
) {
    // Three rows rather than three chips: on a small screen at a large type size the chips wrapped, and the third one
    // fell below the sheet's fold where it looked missing. A row per header is the same shape as the choice under it,
    // and a header name is never clipped.
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, Tokens.Border, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.key_auth), fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 13.sp,
                color = Tokens.Ink, modifier = Modifier.weight(1f),
            )
            if (onLock != null) SectionLock(
                locked = locked, onToggle = onLock,
                lockLabel = R.string.key_auth_lock, unlockLabel = R.string.key_auth_unlock,
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            stringResource(if (locked) R.string.key_auth_locked_note else R.string.key_auth_note),
            fontFamily = Jakarta, fontSize = 11.sp, lineHeight = 14.sp, color = Tokens.MutedText,
        )
        Spacer(Modifier.height(6.dp))
        for (a in CustomAuth.entries) {
            val on = a == selected
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .then(if (onPick != null) Modifier.selectable(selected = on, role = Role.RadioButton, onClick = { onPick(a) }) else Modifier)
                    .padding(vertical = 7.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (on) "●" else "○",
                    fontFamily = Jakarta, fontSize = 13.sp, color = if (on) Tokens.Ink else Tokens.InkFaint,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    a.headerLabel(), fontFamily = Jakarta, fontWeight = if (on) FontWeight.W700 else FontWeight.W500,
                    fontSize = 13.sp, color = if (on) Tokens.Ink else Tokens.MutedText,
                )
            }
        }
    }
}

/** The header as the sheet names it: the wire name, which reads the same in every language. */
fun CustomAuth.headerLabel(): String = when (this) {
    CustomAuth.BEARER -> "Bearer"
    CustomAuth.X_API_KEY -> "x-api-key"
    CustomAuth.API_KEY -> "api-key"
}

/**
 * The lock beside a section's title, used by the shape and by the header.
 *
 * One small button, and its state is read twice: the padlock itself, and the word beside it. Locked, the app sends what
 * the sheet shows and nothing else - no answer picked from the model's name, no header tried in its place. Unlocked, the
 * question is the app's again, and the note under each title says which of the two that section is in.
 */
@Composable
private fun SectionLock(locked: Boolean, onToggle: (Boolean) -> Unit, lockLabel: Int, unlockLabel: Int) {
    val tint = if (locked) Tokens.Ink else Tokens.MutedText
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).clickable { onToggle(!locked) }.padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (locked) Icons.Filled.Lock else Icons.Filled.LockOpen,
            contentDescription = stringResource(if (locked) unlockLabel else lockLabel),
            tint = tint, modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            stringResource(if (locked) R.string.key_contract_locked else R.string.key_contract_auto),
            fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 11.5.sp, color = tint,
        )
    }
}

/** The name of a contract as the sheet offers it. */
internal fun TranslationContract.label(): Int = when (this) {
    TranslationContract.NORMAL -> R.string.key_contract_normal
    TranslationContract.NMT_PAIR -> R.string.key_contract_pair
    TranslationContract.NUMBERED_LINES -> R.string.key_contract_lines
    TranslationContract.PLAIN_INSTRUCTION -> R.string.key_contract_plain
    // A product's own name, so it reads the same in every language.
    TranslationContract.PLAMO_TRANSLATE -> R.string.key_contract_plamo
}

/**
 * What the copy button copies: what he typed, and the saved key only when the field is empty.
 *
 * A key that is typed is the one he is about to save, so handing him the stored one instead would give him a key he no
 * longer means. Null is nothing to copy, and then the button is not drawn at all.
 */
internal fun keyToCopy(typed: String, saved: String?): String? =
    typed.takeIf { it.isNotBlank() } ?: saved?.takeIf { it.isNotBlank() }
