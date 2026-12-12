package com.smnexstudio.panelglass

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.data.db.DatabaseGate
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.themeBackground

/**
 * What the app shows instead of the library when this build cannot open it.
 *
 * It is the only screen in that state, so it has one job: say that nothing was lost, name the way out, and make it
 * impossible to mistake it for an empty library the user might then fill or delete. The newer case gets the one action
 * that helps (install the build that wrote the file); every other case gets the honest version, which is that this
 * build cannot read the file and the app's data must be left alone until one that can is installed.
 */
@Composable
fun DatabaseBlockedScreen(state: DatabaseGate.State, onCheckForUpdates: () -> Unit) {
    val theme = LocalAppTheme.current
    Column(
        Modifier
            .fillMaxSize()
            .themeBackground(theme)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 18.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            text = stringResource(R.string.db_blocked_title),
            fontFamily = headingFont(),
            fontWeight = FontWeight.W800,
            fontSize = 24.sp,
            color = Tokens.Ink,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(
                if (state == DatabaseGate.State.NEWER) R.string.db_blocked_newer else R.string.db_blocked_unreadable,
            ),
            fontFamily = Jakarta,
            fontSize = 14.sp,
            color = Tokens.InkSoft,
        )
        Spacer(Modifier.height(16.dp))
        PrimaryPill(stringResource(com.smnexstudio.panelglass.core.ui.R.string.update_check), onClick = onCheckForUpdates)
    }
}
