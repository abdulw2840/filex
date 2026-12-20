package com.filex.app.ui.editor

import android.content.Context
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import org.eclipse.tm4e.core.registry.IThemeSource

/**
 * One-time TextMate setup for sora-editor. Grammars/themes come from the sora-editor
 * sample assets (assets/textmate, LGPL-2.1 / per-grammar licenses inside each folder).
 */
object SoraSetup {
    @Volatile private var ready = false
    private var providerAdded = false

    fun init(context: Context) {
        if (ready) return
        synchronized(this) {
            if (ready) return
            if (!providerAdded) {
                FileProviderRegistry.getInstance().addFileProvider(AssetsFileResolver(context.applicationContext.assets))
                providerAdded = true
            }
            GrammarRegistry.getInstance().loadGrammars("textmate/languages.json")
            for ((name, dark) in listOf("darcula" to true, "quietlight" to false)) {
                val path = "textmate/$name.json"
                val input: java.io.InputStream = FileProviderRegistry.getInstance().tryGetInputStream(path) ?: continue
                input.use {
                    ThemeRegistry.getInstance().loadTheme(
                        ThemeModel(IThemeSource.fromInputStream(it, path, null), name).apply { isDark = dark },
                    )
                }
            }
            ready = true
        }
    }

    fun setTheme(dark: Boolean) = runCatching { ThemeRegistry.getInstance().setTheme(if (dark) "darcula" else "quietlight") }

    private val scopes = mapOf(
        "kt" to "source.kotlin", "kts" to "source.kotlin", "gradle" to "source.kotlin",
        "java" to "source.java",
        "py" to "source.python",
        "xml" to "text.xml", "svg" to "text.xml", "plist" to "text.xml",
        "html" to "text.html.basic", "htm" to "text.html.basic",
        "js" to "source.js", "mjs" to "source.js", "ts" to "source.js", "json" to "source.js",
        "md" to "text.html.markdown", "markdown" to "text.html.markdown",
        "lua" to "source.lua",
    )

    fun languageFor(fileName: String): Language {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val scope = scopes[ext] ?: return EmptyLanguage()
        return runCatching { TextMateLanguage.create(scope, true) as Language }.getOrElse { EmptyLanguage() }
    }
}
