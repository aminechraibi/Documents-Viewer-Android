package com.example.renderers.textcode

import android.content.Context
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.DefaultGrammarDefinition
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import org.eclipse.tm4e.core.registry.IGrammarSource
import org.eclipse.tm4e.core.registry.IThemeSource

object TextMateSupport {
    private var fileProviderAdded = false
    private var themesInitialized = false
    private val loadedGrammars = mutableSetOf<String>()

    @Synchronized
    fun ensureThemesLoaded(context: Context) {
        if (themesInitialized) return
        val appContext = context.applicationContext
        if (!fileProviderAdded) {
            FileProviderRegistry.getInstance().addFileProvider(AssetsFileResolver(appContext.assets))
            fileProviderAdded = true
        }
        val themeRegistry = ThemeRegistry.getInstance()
        for (themeName in listOf("quietlight", "darcula")) {
            val path = "textmate/$themeName.json"
            val stream: java.io.InputStream = FileProviderRegistry.getInstance().tryGetInputStream(path) ?: continue
            try {
                runCatching {
                    themeRegistry.loadTheme(
                        ThemeModel(IThemeSource.fromInputStream(stream, path, null), themeName)
                    )
                }
            } finally {
                runCatching { stream.close() }
            }
        }
        themesInitialized = true
    }

    fun applyTheme(context: Context, dark: Boolean): TextMateColorScheme? {
        ensureThemesLoaded(context)
        val themeName = if (dark) "darcula" else "quietlight"
        val registry = ThemeRegistry.getInstance()
        registry.setTheme(themeName)
        return runCatching { TextMateColorScheme.create(registry) }.getOrNull()
    }

    @Synchronized
    fun createLanguageForScope(context: Context, textMateScope: String?): TextMateLanguage? {
        if (textMateScope.isNullOrBlank() || textMateScope == "text.plain") return null
        ensureThemesLoaded(context)
        val (grammarAsset, mappedScope) = when (textMateScope) {
            "source.cpp", "source.java", "source.kotlin", "source.js" ->
                "textmate/syntaxes/c_family.tmLanguage.json" to "source.c_family"
            "source.python", "source.shell" ->
                "textmate/syntaxes/script_family.tmLanguage.json" to "source.script_family"
            "source.json", "text.xml", "text.html.basic", "text.html.markdown",
            "source.yaml", "source.ini", "source.sql", "source.css", "source.diff" ->
                "textmate/syntaxes/data_markup.tmLanguage.json" to "source.data_markup"
            else -> return null
        }

        val grammarRegistry = GrammarRegistry.getInstance()
        if (mappedScope !in loadedGrammars) {
            val stream: java.io.InputStream = FileProviderRegistry.getInstance().tryGetInputStream(grammarAsset) ?: return null
            val loaded = try {
                val definition = DefaultGrammarDefinition.withGrammarSource(
                    IGrammarSource.fromInputStream(stream, grammarAsset, null),
                    mappedScope,
                    mappedScope
                )
                runCatching {
                    grammarRegistry.loadGrammar(definition)
                    loadedGrammars.add(mappedScope)
                }.isSuccess
            } finally {
                runCatching { stream.close() }
            }
            if (!loaded) return null
        }

        return runCatching {
            TextMateLanguage.create(mappedScope, grammarRegistry, ThemeRegistry.getInstance(), false)
        }.getOrNull()
    }
}
