package com.filex.app.ui.common

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** For what's in a dialog: with the phone on its side, large letters or the keyboard open, all of it can still be reached. */
@Composable
fun Modifier.scrolls(): Modifier = verticalScroll(rememberScrollState())
