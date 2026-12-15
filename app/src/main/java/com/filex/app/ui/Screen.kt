package com.filex.app.ui

/** Full-screen destinations stacked on top of the browser. */
sealed interface Screen {
    data object Settings : Screen
    /** [path] null = new, unsaved file that will be saved into [dir]. */
    data class Editor(val path: String?, val dir: String) : Screen
    data class Images(val paths: List<String>, val index: Int) : Screen
    data object AppManager : Screen
    data class Installer(val path: String) : Screen
    data class Media(val paths: List<String>, val index: Int, val video: Boolean) : Screen
}
