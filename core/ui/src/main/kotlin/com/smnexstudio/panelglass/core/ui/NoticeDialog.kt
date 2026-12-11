package com.smnexstudio.panelglass.core.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * One thing the app could not do, said plainly, with the one way out.
 *
 * It exists so the same sentence is drawn the same way on every screen that can fail this way: a delete whose files
 * could not be moved is refused in the Studio's series screen, its chapter screen and Settings › Storage, and the three
 * are three modules that cannot share a screen. What they share is this card and the words it is given.
 */
@Composable
fun NoticeDialog(title: String, body: String, dismissLabel: String, onDismiss: () -> Unit) = StickerDialog(onDismiss) {
    Text(title, fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink)
    Spacer(Modifier.height(8.dp))
    Text(body, fontSize = 13.sp, lineHeight = 18.sp, color = Tokens.InkSoft)
    Spacer(Modifier.height(16.dp))
    TextAction(dismissLabel, Tokens.InkSoft, onDismiss)
}

/** [NoticeDialog] with the words a refused delete uses, so no screen has to write them again. */
@Composable
fun DeleteRefusedDialog(folders: Int, unreadable: Boolean = false, onDismiss: () -> Unit) = NoticeDialog(
    // This file is in core:ui, where the strings are the module's own R: the UiR alias is how the other modules name
    // them, and inside this one it does not exist.
    title = stringResource(R.string.studio_delete_refused_title),
    // A delete refused because the trash could not be read moved nothing and has no folders to name, so it says that
    // instead - in the words the trash screen already uses for the same state.
    body = if (unreadable) stringResource(R.string.studio_trash_unreadable)
    else numberedString(R.string.studio_delete_refused_body, folders),
    dismissLabel = stringResource(R.string.action_close),
    onDismiss = onDismiss,
)
