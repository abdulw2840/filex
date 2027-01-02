package com.filex.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Quick-access folders shown in the drawer until the user edits the list. */
private val DEFAULT_FOLDERS: Set<String> = android.os.Environment.getExternalStorageDirectory().absolutePath.let { base ->
    setOf("$base/Download", "$base/DCIM", "$base/Documents")
}

enum class ThemeMode { SYSTEM, LIGHT, DARK }
/** The tools in the side menu: live tiles in three columns, one board of round tiles, or groups that drop down. */
enum class ToolsLayout(val label: String) { TILES("Live tiles"), BOARD("One board"), GROUPS("Drop-down") }
/** The buttons at the bottom of the file browser, TeleDrive, the vault, the bin and the music page. */
enum class TrayStyle(val label: String, val hint: String) {
    PILL("One pill", "All buttons on one rounded bar"),
    NEW_BUTTON("Pill and New button", "New stands on its own, big and easy to hit"),
    SEPARATE("Separate buttons", "Each button floats alone, files show in between"),
    SMALL("Small pill", "Only as wide as its buttons, shows the most files"),
    GLASS("Glass", "See-through, with the files blurred behind it"),
    FOLDING("Folds while scrolling", "Scroll down and only New stays, scroll up and the rest is back"),
}
/** The bar at the top of every screen. */
enum class TopStyle(val label: String, val hint: String) {
    FLAT("Simple", "From edge to edge, as filex always had it"),
    FLOATING("Floating", "One rounded bar with room around it"),
}
enum class SortBy { NAME, SIZE, DATE, TYPE }

data class SortOptions(val by: SortBy = SortBy.NAME, val ascending: Boolean = true, val foldersFirst: Boolean = true)

data class Settings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Colors from the phone's wallpaper; off until it's switched on. */
    val dynamicColor: Boolean = false,
    /** The app's own colour when neither wallpaper nor picture gives it: "" = filex blue, "mono", or "#RRGGBB". */
    val accent: String = "",
    /** Dark mode with true black backgrounds (AMOLED screens). */
    val pureBlack: Boolean = false,
    /** Screen, folder and app-opening animations; off = everything switches instantly. */
    val animations: Boolean = true,
    /** The folder-opening animation when filex starts (separate from [animations]); off until it's switched on. */
    val openingAnimation: Boolean = false,
    /** A light/dark button beside Settings in the side menu. */
    val themeButton: Boolean = false,
    val toolsLayout: ToolsLayout = ToolsLayout.TILES,
    /** Cards, bars and windows are see-through, over soft colours. */
    val glass: Boolean = false,
    val trayStyle: TrayStyle = TrayStyle.PILL,
    val topStyle: TopStyle = TopStyle.FLAT,
    /** Quick actions that float above the button bar while files are selected, and whether their names stand below the icons. */
    val dock: Boolean = true,
    val dockNames: Boolean = false,
    val dockActions: List<DockAction> = DockAction.STANDARD,
    val dualPane: Boolean = true,
    val showHidden: Boolean = false,
    val thumbnails: Boolean = true,
    val confirmDelete: Boolean = true,
    /** Reopen the folders that were open last time (off = start at internal storage). */
    val rememberFolders: Boolean = false,
    /** Picture behind the file lists (a copy in app storage); empty = none. */
    val wallpaper: String = "",
    val wallpaperAlpha: Float = 0.35f,
    /** App colors from the background picture instead of the phone wallpaper. */
    val colorsFromPicture: Boolean = false,
    val rootEnabled: Boolean = false,
    val sort: SortOptions = SortOptions(),
    val leftPath: String? = null,
    val rightPath: String? = null,
    val bookmarks: List<String> = emptyList(),
    /** Search forgives skipped letters and small typos, best matches first (off = names containing the text). */
    val fuzzySearch: Boolean = false,
    /**
     * The first tap on search asked about [fuzzySearch]. True until the stored settings are read, so the
     * question never shows for a moment on a slow start.
     */
    val fuzzyAsked: Boolean = true,
)

// A damaged settings file (cut off by a crash or a full disk) starts over with the defaults instead of failing
// every read and every change from then on.
private val Context.store by preferencesDataStore(
    "settings",
    corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { androidx.datastore.preferences.core.emptyPreferences() },
)

class SettingsRepository(private val context: Context) {
    private object K {
        val theme = stringPreferencesKey("theme")
        val dynamic = booleanPreferencesKey("dynamic_color")
        val accent = stringPreferencesKey("accent")
        val pureBlack = booleanPreferencesKey("pure_black")
        val animations = booleanPreferencesKey("animations")
        val opening = booleanPreferencesKey("opening_animation")
        val themeButton = booleanPreferencesKey("theme_button")
        val toolsLayout = stringPreferencesKey("tools_layout")
        val glass = booleanPreferencesKey("glass")
        val trayStyle = stringPreferencesKey("tray_style")
        val topStyle = stringPreferencesKey("top_style")
        val dock = booleanPreferencesKey("dock")
        val dockNames = booleanPreferencesKey("dock_names")
        val dockActions = stringPreferencesKey("dock_actions")
        val dual = booleanPreferencesKey("dual_pane")
        val hidden = booleanPreferencesKey("show_hidden")
        val thumbs = booleanPreferencesKey("thumbnails")
        val confirmDelete = booleanPreferencesKey("confirm_delete")
        val remember = booleanPreferencesKey("remember_folders")
        val wallpaper = stringPreferencesKey("wallpaper")
        val colorsFromPicture = booleanPreferencesKey("colors_from_picture")
        val wallpaperAlpha = androidx.datastore.preferences.core.floatPreferencesKey("wallpaper_alpha")
        val root = booleanPreferencesKey("root_enabled")
        val sortBy = stringPreferencesKey("sort_by")
        val sortAsc = booleanPreferencesKey("sort_asc")
        val foldersFirst = booleanPreferencesKey("folders_first")
        val left = stringPreferencesKey("left_path")
        val right = stringPreferencesKey("right_path")
        val bookmarks = stringSetPreferencesKey("bookmarks")
        val fuzzy = booleanPreferencesKey("fuzzy_search")
        val fuzzyAsked = booleanPreferencesKey("fuzzy_asked")
    }

    val settings: Flow<Settings> = context.store.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map { it.toSettings() }

    private fun Preferences.toSettings() = Settings(
        themeMode = enumOr(this[K.theme], ThemeMode.SYSTEM),
        dynamicColor = this[K.dynamic] ?: false,
        accent = this[K.accent] ?: "",
        pureBlack = this[K.pureBlack] ?: false,
        animations = this[K.animations] ?: true,
        openingAnimation = this[K.opening] ?: false,
        themeButton = this[K.themeButton] ?: false,
        toolsLayout = enumOr(this[K.toolsLayout], ToolsLayout.TILES),
        glass = this[K.glass] ?: false,
        trayStyle = enumOr(this[K.trayStyle], TrayStyle.PILL),
        topStyle = enumOr(this[K.topStyle], TopStyle.FLAT),
        dock = this[K.dock] ?: true,
        dockNames = this[K.dockNames] ?: false,
        dockActions = DockAction.read(this[K.dockActions]),
        dualPane = this[K.dual] ?: true,
        showHidden = this[K.hidden] ?: false,
        thumbnails = this[K.thumbs] ?: true,
        confirmDelete = this[K.confirmDelete] ?: true,
        rememberFolders = this[K.remember] ?: false,
        wallpaper = this[K.wallpaper] ?: "",
        wallpaperAlpha = this[K.wallpaperAlpha] ?: 0.35f,
        colorsFromPicture = this[K.colorsFromPicture] ?: false,
        rootEnabled = this[K.root] ?: false,
        sort = SortOptions(
            by = enumOr(this[K.sortBy], SortBy.NAME),
            ascending = this[K.sortAsc] ?: true,
            foldersFirst = this[K.foldersFirst] ?: true,
        ),
        leftPath = this[K.left],
        rightPath = this[K.right],
        bookmarks = (this[K.bookmarks] ?: DEFAULT_FOLDERS).sortedBy { it.substringAfterLast('/').lowercase() },
        fuzzySearch = this[K.fuzzy] ?: false,
        fuzzyAsked = this[K.fuzzyAsked] ?: false,
    )

    /**
     * Settings → Backup. Only plain choices travel: never the background picture (a private copy), the open
     * folders or the root switch (that depends on the phone).
     */
    internal suspend fun backupValues(): Map<String, Any> {
        val p = context.store.data.first()
        return p.asMap().mapKeys { it.key.name }.filterKeys { it in BACKUP_TYPES }
            .mapValues { (k, v) -> if (k == "bookmarks" && v is Set<*>) onPhone(v) else v }
    }

    /** Bookmarks of folders on this phone. A server's say nothing on another phone, where that server isn't saved. */
    private fun onPhone(v: Set<*>): Set<String> = v.filterIsInstance<String>().filterNot { com.filex.app.core.fs.RemotePaths.isInside(it) }.toSet()

    /** Writes values already checked against [BACKUP_TYPES]; returns how many were written. */
    internal suspend fun restoreValues(values: Map<String, Any>): Int {
        var n = 0
        context.store.edit { p ->
            for ((k, v) in values) {
                when (BACKUP_TYPES[k]) {
                    'b' -> if (v is Boolean) { p[booleanPreferencesKey(k)] = v; n++ }
                    'f' -> if (v is Float) { p[androidx.datastore.preferences.core.floatPreferencesKey(k)] = v; n++ }
                    's' -> if (v is String) { p[stringPreferencesKey(k)] = v; n++ }
                    'S' -> if (v is Set<*>) {
                        // The bookmarks of servers saved on this phone stay.
                        val here: Set<String> = if (k == K.bookmarks.name) p[K.bookmarks].orEmpty().filter { com.filex.app.core.fs.RemotePaths.isInside(it) }.toSet() else emptySet()
                        p[stringSetPreferencesKey(k)] = onPhone(v) + here
                        n++
                    }
                }
            }
            // A restored search choice is a choice made: the first search doesn't ask again.
            if (values["fuzzy_search"] is Boolean) p[K.fuzzyAsked] = true
        }
        return n
    }

    companion object {
        /** Settings that go into a backup, with their type: b = on/off, f = number, s = text, S = list. */
        internal val BACKUP_TYPES: Map<String, Char> = mapOf(
            "theme" to 's', "dynamic_color" to 'b', "dual_pane" to 'b', "show_hidden" to 'b', "thumbnails" to 'b',
            "confirm_delete" to 'b', "remember_folders" to 'b', "colors_from_picture" to 'b', "wallpaper_alpha" to 'f',
            "sort_by" to 's', "sort_asc" to 'b', "folders_first" to 'b', "bookmarks" to 'S', "fuzzy_search" to 'b',
            "pure_black" to 'b', "animations" to 'b', "opening_animation" to 'b', "theme_button" to 'b', "tools_layout" to 's', "accent" to 's',
            "tray_style" to 's', "top_style" to 's', "glass" to 'b', "dock" to 'b', "dock_names" to 'b', "dock_actions" to 's',
        )
    }

    private inline fun <reified E : Enum<E>> enumOr(v: String?, def: E): E =
        v?.let { runCatching { enumValueOf<E>(it) }.getOrNull() } ?: def

    suspend fun setTheme(v: ThemeMode) = context.store.edit { it[K.theme] = v.name }
    /** One source of colours at a time: the phone's wallpaper, the background picture, or else [accent] (null = keep the saved one). */
    suspend fun setColors(accent: String?, fromPhone: Boolean, fromPicture: Boolean) = context.store.edit {
        it[K.dynamic] = fromPhone; it[K.colorsFromPicture] = fromPicture
        if (accent != null) it[K.accent] = accent
    }
    suspend fun setPureBlack(v: Boolean) = context.store.edit { it[K.pureBlack] = v }
    suspend fun setAnimations(v: Boolean) = context.store.edit { it[K.animations] = v }
    suspend fun setOpeningAnimation(v: Boolean) = context.store.edit { it[K.opening] = v }
    suspend fun setToolsLayout(v: ToolsLayout) = context.store.edit { it[K.toolsLayout] = v.name }
    suspend fun setGlass(v: Boolean) = context.store.edit { it[K.glass] = v }
    suspend fun setTrayStyle(v: TrayStyle) = context.store.edit { it[K.trayStyle] = v.name }
    suspend fun setTopStyle(v: TopStyle) = context.store.edit { it[K.topStyle] = v.name }
    suspend fun setDock(v: Boolean) = context.store.edit { it[K.dock] = v }
    suspend fun setDockNames(v: Boolean) = context.store.edit { it[K.dockNames] = v }
    suspend fun setDockActions(v: List<DockAction>) = context.store.edit { it[K.dockActions] = DockAction.write(v) }
    suspend fun setThemeButton(v: Boolean) = context.store.edit { it[K.themeButton] = v }
    suspend fun setDualPane(v: Boolean) = context.store.edit { it[K.dual] = v }
    suspend fun setShowHidden(v: Boolean) = context.store.edit { it[K.hidden] = v }
    suspend fun setThumbnails(v: Boolean) = context.store.edit { it[K.thumbs] = v }
    suspend fun setRootEnabled(v: Boolean) = context.store.edit { it[K.root] = v }
    suspend fun setConfirmDelete(v: Boolean) = context.store.edit { it[K.confirmDelete] = v }
    suspend fun setRememberFolders(v: Boolean) = context.store.edit { it[K.remember] = v }
    suspend fun setWallpaper(v: String) = context.store.edit { it[K.wallpaper] = v }
    suspend fun setWallpaperAlpha(v: Float) = context.store.edit { it[K.wallpaperAlpha] = v }
    /** Any change (prompt, search chip, Settings) answers the first-search question too. */
    suspend fun setFuzzySearch(v: Boolean) = context.store.edit {
        it[K.fuzzy] = v
        it[K.fuzzyAsked] = true
    }
    suspend fun setSort(v: SortOptions) = context.store.edit {
        it[K.sortBy] = v.by.name
        it[K.sortAsc] = v.ascending
        it[K.foldersFirst] = v.foldersFirst
    }
    suspend fun setPanePath(pane: Int, path: String) = context.store.edit {
        it[if (pane == 0) K.left else K.right] = path
    }
    /** A server was removed: so are the bookmarks of its folders. */
    suspend fun forgetServer(id: String) = context.store.edit { p ->
        p[K.bookmarks]?.let { cur -> p[K.bookmarks] = cur.filterNot { com.filex.app.core.fs.RemotePaths.split(it)?.first == id }.toSet() }
    }
    suspend fun toggleBookmark(path: String) = context.store.edit {
        val cur = it[K.bookmarks] ?: DEFAULT_FOLDERS
        it[K.bookmarks] = if (path in cur) cur - path else cur + path
    }
}
