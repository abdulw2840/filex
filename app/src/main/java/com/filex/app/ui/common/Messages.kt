package com.filex.app.ui.common

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The message bar at the bottom of every screen, in the theme's own colours (left alone, it's white in dark mode). */
@Composable
fun FxSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) = SnackbarHost(state, modifier) { data ->
    val cs = MaterialTheme.colorScheme
    Snackbar(
        data, shape = RoundedCornerShape(20.dp),
        containerColor = com.filex.app.ui.theme.LocalSolid.current.surfaceContainerHighest, contentColor = cs.onSurface,
        actionColor = cs.primary, actionContentColor = cs.primary, dismissActionContentColor = cs.onSurfaceVariant,
    )
}

/**
 * Opens the progress window of a task that was just started, over whatever page is open; "Background" there sends it to
 * the tasks. Null where there is none (the page for sharing to TeleDrive, which closes at once): say it another way then.
 */
val LocalShowTask = staticCompositionLocalOf<((Long) -> Unit)?> { null }
