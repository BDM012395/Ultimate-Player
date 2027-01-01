package com.manutech.universalstreamplayer

import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.content.Intent
import org.json.JSONObject
import org.json.JSONArray
import com.manutech.universalstreamplayer.extensions.ExtensionRepositoryClient
import com.manutech.universalstreamplayer.extensions.ExtensionRuntime
import java.util.concurrent.Executors
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

class ExtensionsActivity : AppCompatActivity() {
    private val worker = Executors.newFixedThreadPool(6)
    // Isolate repository I/O and installed-provider startup from UI actions.
    private val repositoryWorker = Executors.newFixedThreadPool(3)
    private val providerLoader = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var content: LinearLayout
    private lateinit var repositorySection: LinearLayout
    private lateinit var extensionSection: LinearLayout
    private lateinit var providerSection: LinearLayout
    private lateinit var searchSection: LinearLayout
    private lateinit var searchInput: EditText
    private val repositoryUrls = linkedSetOf<String>()
    private val extensions = mutableListOf<ExtensionRepositoryClient.Extension>()
    private var selectedProvider: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF101B2B.toInt()
        window.navigationBarColor = 0xFF101B2B.toInt()

        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(28))
            setBackgroundColor(0xFF101B2B.toInt())
        }
        scroll.addView(content)
        setContentView(scroll)

        content.addView(label("EXTENSIONS & PROVIDERS", 22, 0xFF21D18B.toInt(), true))
        content.addView(label("Add repositories, install verified providers, search sources and play streams in the built-in Ultimate Player.", 14, 0xFFB8C0CC.toInt()))
        content.addView(actionButton("＋  Add repository") { showAddRepositoryDialog() })
        content.addView(actionButton("Refresh repositories") { refreshRepositories() })
        content.addView(actionButton("CloudStream GPL-3.0 license & source") { showLicenseDialog() })

        repositorySection = section("REPOSITORIES")
        extensionSection = section("AVAILABLE EXTENSIONS")
        providerSection = section("LOADED PROVIDERS")
        searchSection = section("PROVIDER SEARCH")
        searchInput = EditText(this).apply {
            hint = "Search movies, shows or live channels"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9EADBF.toInt())
        }
        searchSection.addView(searchInput)
        searchSection.addView(actionButton("Search selected provider") { searchProvider() })
        searchSection.addView(actionButton("Browse all · Load provider catalog") { browseSelectedProvider(reset = true) })
        searchSection.addView(actionButton("SAVE ALL · Entire provider catalog", "Save every available Browse category to Online Catalog") {
            val provider = selectedProvider
            if (provider.isNullOrBlank()) {
                message("Select a provider", "Choose a loaded provider first.")
            } else {
                startActivity(Intent(this, MainActivity::class.java).apply {
                    action = "com.manutech.universalstreamplayer.BULK_SAVE_PROVIDER"
                    putExtra("bulk_provider", provider)
                })
            }
        })

        repositoryUrls.addAll(getSharedPreferences("extension_repositories", MODE_PRIVATE)
            .getStringSet("urls", emptySet()).orEmpty())
        // Keep user-added repositories, but migrate the bundled defaults to
        // CSX / Megix, CNC and Repo. Mega is intentionally not a default.
        repositoryUrls.remove("https://raw.githubusercontent.com/self-similarity/MegaRepo/builds/repo.json")
        repositoryUrls.addAll(
            listOf(
                "https://raw.githubusercontent.com/SaurabhKaperwan/CSX/builds/CS.json",
                "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/refs/heads/builds/CNC.json",
                "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/repo.json"
            )
        )
        saveRepositories()
        handleRepositoryDeepLink(intent?.data)

        setBusy("Loading installed providers…")
        providerLoader.execute {
            val loadResult = runCatching { ExtensionRuntime.loadInstalled(this@ExtensionsActivity) }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                val loaded = loadResult.getOrElse { error ->
                    android.util.Log.e("UltimateExtensions", "Installed provider loading failed", error)
                    providerSection.removeViews(1, (providerSection.childCount - 1).coerceAtLeast(0))
                    providerSection.addView(label(
                        "Some installed providers could not be loaded. The Extensions screen is still available; check the provider files or install status.",
                        13, 0xFFFFB6B6.toInt()
                    ))
                    emptyList()
                }
                if (loadResult.isSuccess) {
                    showLoadedProviders(loaded.map { it.displayName })
                }
                runCatching { refreshRepositories() }.onFailure { error ->
                    android.util.Log.e("UltimateExtensions", "Repository screen refresh failed", error)
                    extensionSection.removeAllViews()
                    extensionSection.addView(label("Repository list could not be refreshed. Tap Refresh repositories to try again.", 13, 0xFFFFB6B6.toInt()))
                }
            }
        }
    }

    private fun handleRepositoryDeepLink(uri: android.net.Uri?) {
        if (uri == null || !uri.scheme.equals("cloudstreamrepo", ignoreCase = true)) return
        val host = uri.host.orEmpty()
        val path = uri.encodedPath.orEmpty()
        val httpsUrl = when {
            host.startsWith("http", ignoreCase = true) -> host + path
            host.isNotBlank() -> "https://$host$path"
            else -> path.removePrefix("/")
        }
        if (httpsUrl.startsWith("https://", ignoreCase = true)) {
            repositoryUrls.add(httpsUrl)
            saveRepositories()
            mainHandler.post { refreshRepositories() }
        }
    }
    private fun section(title: String): LinearLayout {
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(18), 0, dp(8))
        }
        block.addView(label(title, 16, 0xFF21D18B.toInt(), true))
        content.addView(block)
        return block
    }

    private fun label(value: String, size: Int, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, dp(5), 0, dp(5))
        }

    private fun actionButton(value: String, action: () -> Unit) =
        Button(this).apply {
            text = value
            isAllCaps = false
            setOnClickListener { action() }
        }

    private fun actionButton(value: String, detail: String?, action: () -> Unit) =
        Button(this).apply {
            text = if (detail.isNullOrBlank()) value else "$value\\n$detail"
            isAllCaps = false
            textSize = 13f
            setOnClickListener { action() }
        }

    private fun sectionButton(value: String, detail: String? = null, action: () -> Unit) {
        val button = Button(this).apply {
            text = if (detail.isNullOrBlank()) value else "$value\n$detail"
            isAllCaps = false
            textSize = 13f
            setOnClickListener { action() }
        }
        content.addView(button)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun setBusy(message: String) {
        mainHandler.post {
            providerSection.removeAllViews()
            providerSection.addView(label(message, 13, 0xFFB8C0CC.toInt()))
        }
    }

    private fun saveRepositories() {
        getSharedPreferences("extension_repositories", MODE_PRIVATE)
            .edit().putStringSet("urls", repositoryUrls.toSet()).apply()
    }

    private fun showAddRepositoryDialog() {
        val input = EditText(this).apply {
            hint = "https://example.com/repo.json"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9EADBF.toInt())
        }
        AlertDialog.Builder(this)
            .setTitle("Add extension repository")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Add") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isBlank()) return@setPositiveButton
                setBusy("Checking repository…")
                worker.execute {
                    try {
                        ExtensionRepositoryClient.loadRepository(url)
                        repositoryUrls.add(url)
                        saveRepositories()
                        mainHandler.post { refreshRepositories() }
                    } catch (error: Throwable) {
                        mainHandler.post { message("Repository not added", error.message ?: "Invalid repository.") }
                    }
                }
            }
            .show()
    }

    private fun refreshRepositories() {
        repositorySection.removeViews(1, (repositorySection.childCount - 1).coerceAtLeast(0))
        extensionSection.removeViews(1, (extensionSection.childCount - 1).coerceAtLeast(0))
        extensions.clear()
        repositoryUrls.toList().forEach { url ->
            repositorySection.addView(label(url, 11, 0xFF9EADBF.toInt()))
            repositorySection.addView(actionButton("Remove repository") {
                AlertDialog.Builder(this)
                    .setTitle("Remove repository?")
                    .setMessage("This removes $url from the repository list. Already installed providers are kept.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove") { _, _ ->
                        repositoryUrls.remove(url)
                        saveRepositories()
                        refreshRepositories()
                    }
                    .show()
            })
        }
        repositorySection.addView(actionButton("＋  Add another repository") { showAddRepositoryDialog() })
        extensionSection.addView(label("Fetching extension lists…", 13, 0xFFB8C0CC.toInt()))

        worker.execute {
            val found = mutableListOf<Pair<ExtensionRepositoryClient.Repository, List<ExtensionRepositoryClient.Extension>>>()
            val errors = mutableListOf<String>()
            // Fetch repositories concurrently. A slow provider startup must not block
            // repository discovery, and one unreachable repo must not delay the others.
            val requests = repositoryUrls.toList().map { url ->
                java.util.concurrent.CompletableFuture.supplyAsync({
                    runCatching {
                        val repository = ExtensionRepositoryClient.loadRepository(url)
                        repository to ExtensionRepositoryClient.loadExtensions(repository)
                    }
                }, repositoryWorker).thenApply { result -> url to result }
            }
            requests.forEach { request ->
                val (url, result) = runCatching { request.get(90, java.util.concurrent.TimeUnit.SECONDS) }.getOrElse {
                    errors.add("Repository request failed: ${it.message ?: "Unknown error"}")
                    return@forEach
                }
                result.onSuccess { found.add(it) }
                    .onFailure { errors.add("$url: ${it.message ?: "Could not load"}") }
            }
            mainHandler.post {
                extensionSection.removeViews(1, (extensionSection.childCount - 1).coerceAtLeast(0))
                if (found.isEmpty()) {
                    extensionSection.addView(label("No extension lists could be loaded.", 13, 0xFFFFB6B6.toInt()))
                }
                found.forEach { (repository, entries) ->
                    extensionSection.addView(label("${repository.name} · ${entries.size} extensions", 14, 0xFFFFFFFF.toInt(), true))
                    extensionSection.addView(actionButton("Download All · ${entries.size} providers") {
                        installAllFromRepository(repository.name, entries)
                    })
                    entries.sortedBy { it.name }.forEach { extension ->
                        extensions.add(extension)
                        val installed = ExtensionRuntime.loadedExtensions().any { it.internalName == extension.internalName }
                        val status = if (installed) "Loaded" else "v${extension.version} · API ${extension.apiVersion}"
                        extensionSection.addView(actionButton(
                            "${if (installed) "✓ " else ""}${extension.name} — $status"
                        ) { installAndLoad(extension) })
                    }
                }
                if (errors.isNotEmpty()) {
                    extensionSection.addView(label(errors.joinToString("\n"), 11, 0xFFFFB6B6.toInt()))
                }
                showLoadedProviders(ExtensionRuntime.loadedExtensions().map { it.displayName })
            }
        }
    }

    /**
     * Installs or updates every compatible extension in one repository.
     * A provider failure is isolated so the remaining providers are still processed.
     */
    private fun installAllFromRepository(
        repositoryName: String,
        entries: List<ExtensionRepositoryClient.Extension>
    ) {
        val compatible = entries.filter { it.apiVersion == 1 && it.status != 0 }
        if (compatible.isEmpty()) {
            message("Nothing to install", "No enabled API v1 providers were found in $repositoryName.")
            return
        }
        setBusy("Preparing $repositoryName…")
        worker.execute {
            val failures = mutableListOf<String>()
            var installedCount = 0
            var updatedCount = 0
            var skippedCount = 0
            var restartRequired = false
            val directory = java.io.File(filesDir, "extensions")

            compatible.forEachIndexed { index, extension ->
                mainHandler.post { setBusy("[${index + 1}/${compatible.size}] Processing ${extension.name}…") }
                try {
                    val current = ExtensionRuntime.loadedExtensions()
                        .firstOrNull { it.internalName == extension.internalName }
                    if (current != null && extension.version <= current.version) {
                        skippedCount++
                    } else {
                        val packageFile = ExtensionRepositoryClient.downloadVerified(extension, directory)
                        if (current != null) {
                            updatedCount++
                            restartRequired = true
                        } else {
                            ExtensionRuntime.load(this, packageFile, extension.fileHash ?: "")
                            installedCount++
                        }
                    }
                } catch (error: Throwable) {
                    failures.add("${extension.name}: ${error.message ?: error.javaClass.simpleName}")
                }
            }

            mainHandler.post {
                showLoadedProviders(ExtensionRuntime.loadedExtensions().map { it.displayName })
                val summary = buildString {
                    append("Installed: $installedCount")
                    append("\nUpdated: $updatedCount")
                    append("\nAlready current: $skippedCount")
                    append("\nFailed: ${failures.size}")
                    if (restartRequired) append("\n\nRestart Ultimate Player to activate updated providers.")
                    if (failures.isNotEmpty()) {
                        append("\n\nFailures:")
                        failures.take(12).forEach { append("\n• $it") }
                        if (failures.size > 12) append("\n…and ${failures.size - 12} more.")
                    }
                }
                message("Download All finished · $repositoryName", summary)
            }
        }
    }
    private fun installAndLoad(extension: ExtensionRepositoryClient.Extension) {
        if (extension.apiVersion != 1) {
            message("Incompatible extension", "This extension declares API version ${extension.apiVersion}. This build supports API version 1.")
            return
        }
        val installed = ExtensionRuntime.loadedExtensions().firstOrNull { it.internalName == extension.internalName }
        if (installed != null && extension.version <= installed.version) {
            message("Already up to date", "${extension.name} v${installed.version} is already loaded.")
            return
        }
        setBusy(if (installed == null) "Downloading and verifying ${extension.name}…" else "Updating ${extension.name}…")
        worker.execute {
            try {
                val directory = java.io.File(filesDir, "extensions")
                val packageFile = ExtensionRepositoryClient.downloadVerified(extension, directory)
                if (installed != null) {
                    mainHandler.post {
                        message("Extension update ready", "${extension.name} v${extension.version} was verified and installed. Restart Ultimate Player to activate the new version.")
                        showLoadedProviders(ExtensionRuntime.loadedExtensions().map { it.displayName })
                    }
                } else {
                    val loaded = ExtensionRuntime.load(this, packageFile, extension.fileHash ?: "")
                    mainHandler.post {
                        message("Extension loaded", "${loaded.displayName} is ready. Select its provider below to search.")
                        showLoadedProviders(ExtensionRuntime.loadedExtensions().map { it.displayName })
                    }
                }
            } catch (error: Throwable) {
                mainHandler.post {
                    message("Could not install extension", error.message ?: error.javaClass.simpleName)
                    showLoadedProviders(ExtensionRuntime.loadedExtensions().map { it.displayName })
                }
            }
        }
    }

    private fun showLoadedProviders(names: List<String>) {
        providerSection.removeViews(1, (providerSection.childCount - 1).coerceAtLeast(0))
        val providers = runCatching { ExtensionRuntime.providerNames() }.getOrDefault(emptyList())
        if (providers.isEmpty()) {
            providerSection.addView(label("No providers loaded yet. Install a compatible extension above.", 13, 0xFFB8C0CC.toInt()))
        } else {
            providers.forEach { name ->
                providerSection.addView(actionButton(
                    if (selectedProvider == name) "●  $name" else name
                ) {
                    selectedProvider = name
                    showLoadedProviders(names)
                    searchInput.clearFocus()
                    searchInput.text?.clear()
                    browseSelectedProvider(reset = true)
                })
            }
        }
    }


    private var browsePage = 1
    private var browseLoading = false
    private var browseHasNext = false
    private val browseSeen = linkedSetOf<String>()

    private fun browseSelectedProvider(reset: Boolean) {
        val provider = selectedProvider
        if (provider.isNullOrBlank()) {
            message("Select a provider", "Choose a loaded provider first.")
            return
        }
        if (browseLoading) return
        if (reset) {
            browsePage = 1
            browseHasNext = false
            browseSeen.clear()
            clearSearchResults()
        } else if (!browseHasNext) return
        browseLoading = true
        val page = browsePage
        searchSection.addView(label("Loading " + provider + " catalog…", 12, 0xFFB8C0CC.toInt()))
        worker.execute {
            runSuspend({ ExtensionRuntime.getMainPage(provider, page) }) { result ->
                browseLoading = false
                while (searchSection.childCount > 4 &&
                    (searchSection.getChildAt(searchSection.childCount - 1) as? TextView)
                        ?.text?.toString()?.startsWith("Loading ") == true
                ) searchSection.removeViewAt(searchSection.childCount - 1)
                result.onSuccess { sections ->
                    var added = 0
                    sections.forEach { section ->
                        val fresh = section.items.filter { browseSeen.add(provider + "|" + it.url) }
                        if (fresh.isEmpty()) return@forEach
                        added += fresh.size
                        searchSection.addView(label(section.name, 15, 0xFFD6A84B.toInt(), true))
                        fresh.forEach { item ->
                            searchSection.addView(actionButton(item.title, item.mediaType) {
                                inspectSeriesOrResolve(item.providerName, item.url, item.title, item.mediaType)
                            })
                        }
                    }
                    browseHasNext = sections.any { it.hasNext }
                    if (browseHasNext) {
                        browsePage = page + 1
                        searchSection.addView(actionButton("Load more · Page " + browsePage) {
                            browseSelectedProvider(reset = false)
                        })
                    } else if (added == 0 && browseSeen.isEmpty()) {
                        searchSection.addView(label(
                            "Browse catalog उपलब्ध नहीं है। Provider के Search API से कंटेंट अपने-आप खोजा जा रहा है…",
                            13, 0xFFB8C0CC.toInt()
                        ))
                        autoDiscoverProviderContent(provider)
                    } else if (added == 0) {
                        searchSection.addView(label("इस Provider की उपलब्ध लिस्ट पूरी हो गई।", 12, 0xFFB8C0CC.toInt()))
                    }
                }.onFailure { error ->
                    searchSection.addView(label(
                        "Browse catalog failed: " + (error.message ?: error.javaClass.simpleName) + ". Keyword Search अभी भी उपलब्ध है.",
                        13, 0xFFFFB6B6.toInt()
                    ))
                }
            }
        }
    }

    /**
     * Best-effort discovery for providers with keyword search but no homepage catalog.
     * Results from common one-character queries are deduplicated by URL.
     */
    private fun autoDiscoverProviderContent(provider: String) {
        val discoveryQueries = listOf("a", "e", "i", "o", "s", "m", "t", "r", "n", "c")
        worker.execute {
            val discovered = linkedMapOf<String, ExtensionRuntime.ProviderSearchResult>()
            val failures = mutableListOf<String>()
            discoveryQueries.forEach { query ->
                runCatching { runSuspendBlocking { ExtensionRuntime.search(provider, query) } }
                    .onSuccess { items -> items.forEach { item -> if (item.url.isNotBlank()) discovered.putIfAbsent(item.url, item) } }
                    .onFailure { error -> failures.add(query + ": " + (error.message ?: error.javaClass.simpleName)) }
            }
            mainHandler.post {
                if (isFinishing || isDestroyed || selectedProvider != provider) return@post
                for (index in searchSection.childCount - 1 downTo 4) {
                    val view = searchSection.getChildAt(index)
                    if (view is TextView && view.text.toString().startsWith("Browse catalog उपलब्ध")) searchSection.removeViewAt(index)
                }
                if (discovered.isEmpty()) {
                    searchSection.addView(label("इस Provider से बिना कीवर्ड के कंटेंट सूची नहीं मिली। ऊपर Search box में नाम डालकर खोजें।", 13, 0xFFFFB6B6.toInt()))
                } else {
                    searchSection.addView(label("Auto-discovered results · " + discovered.size + " items (keyword-search fallback)", 14, 0xFFD6A84B.toInt(), true))
                    discovered.values.forEach { item ->
                        searchSection.addView(actionButton(item.title, item.mediaType) {
                            inspectSeriesOrResolve(item.providerName, item.url, item.title, item.mediaType)
                        })
                    }
                    if (failures.isNotEmpty()) searchSection.addView(label(failures.size.toString() + " discovery queries could not be completed. Use Search for more results.", 12, 0xFFB8C0CC.toInt()))
                }
            }
        }
    }

    private fun searchProvider() {

        val provider = selectedProvider
        val query = searchInput.text.toString().trim()
        if (provider.isNullOrBlank()) {
            message("Select a provider", "Choose a loaded provider first.")
            return
        }
        if (query.isBlank()) {
            message("Enter a search", "Type a title or channel name.")
            return
        }
        clearSearchResults()
        searchSection.addView(label("Searching…", 12, 0xFFB8C0CC.toInt()))
        worker.execute {
            runSuspend({ ExtensionRuntime.search(provider, query) }) { result ->
                clearSearchResults()
                result.onSuccess { items ->
                    items.forEach { item ->
                        searchSection.addView(actionButton(item.title, item.mediaType) {
                            resolveAndPlay(item.providerName, item.url, item.title, item.mediaType)
                        })
                    }
                    if (items.isEmpty()) searchSection.addView(label("No results found.", 13, 0xFFB8C0CC.toInt()))
                }.onFailure { message("Search failed", it.message ?: it.javaClass.simpleName) }
            }
        }
    }

    private fun clearSearchResults() {
        if (searchSection.childCount > 4) {
            searchSection.removeViews(4, searchSection.childCount - 4)
        }
    }


    private fun inspectSeriesOrResolve(provider: String, url: String, title: String, mediaType: String?) {
        val looksLikeSeries = mediaType?.contains("SERIES", true) == true || mediaType?.contains("TV", true) == true || mediaType?.contains("EPISODE", true) == true
        if (!looksLikeSeries) { resolveAndPlay(provider, url, title, mediaType); return }
        message("Loading series", "Reading seasons and episodes for $title…")
        worker.execute {
            runSuspend({ ExtensionRuntime.loadSeriesEpisodes(provider, url) }) { result ->
                result.onSuccess { episodes ->
                    if (episodes.isEmpty()) resolveAndPlay(provider, url, title, mediaType)
                    else {
                        val labels = episodes.map { e -> "${e.season?.let { "S%02d".format(it) } ?: "Season ?"} ${e.episode?.let { "E%02d".format(it) } ?: ""} · ${e.name}" }.toTypedArray()
                        AlertDialog.Builder(this).setTitle("$title · ${episodes.size} episodes")
                            .setItems(labels) { _, index -> resolveEpisodeAndOffer(provider, episodes[index], title) }
                            .setPositiveButton("Import all ${episodes.size} episodes") { _, _ -> importAllEpisodes(provider, title, episodes) }
                            .setNegativeButton("CLOSE", null).show()
                    }
                }.onFailure { resolveAndPlay(provider, url, title, mediaType) }
            }
        }
    }

    private fun resolveEpisodeAndOffer(provider: String, episode: ExtensionRuntime.SeriesEpisode, seriesTitle: String) {
        message("Finding episode stream", "Resolving ${episode.name}…")
        worker.execute {
            runSuspend({ ExtensionRuntime.resolveEpisode(provider, episode.data) }) { result ->
                result.onSuccess { streams ->
                    if (streams.isEmpty()) message("No playable streams", "Provider returned no links for ${episode.name}.")
                    else AlertDialog.Builder(this).setTitle("Choose stream · ${episode.name}")
                        .setItems(streams.map { it.sourceName + (it.quality?.let { q -> " · ${q}p" } ?: "") }.toTypedArray()) { _, index ->
                            showResolvedStreamActions("$seriesTitle · ${episode.name}", streams[index], "SERIES")
                        }.setNegativeButton("CLOSE", null).show()
                }.onFailure { message("Episode resolution failed", it.message ?: it.javaClass.simpleName) }
            }
        }
    }

    private fun importAllEpisodes(provider: String, seriesTitle: String, episodes: List<ExtensionRuntime.SeriesEpisode>) {
        message("Bulk import started", "Resolving ${episodes.size} episodes. This may take a while…")
        worker.execute {
            val payloads = JSONArray()
            val failures = mutableListOf<String>()
            episodes.forEach { episode ->
                try {
                    val streams = runSuspendBlocking { ExtensionRuntime.resolveEpisode(provider, episode.data) }
                    val stream = streams.firstOrNull() ?: throw IllegalStateException("No playable stream returned")
                    if (!stream.drmKey.isNullOrBlank() && stream.drmLicenseUrl.isNullOrBlank()) throw IllegalStateException("Direct DRM content key cannot be published")
                    payloads.put(catalogPrefillForStream("$seriesTitle · ${episode.name}", stream, episode.season, episode.episode))
                } catch (error: Throwable) { failures.add("${episode.name}: ${error.message ?: error.javaClass.simpleName}") }
            }
            mainHandler.post {
                if (payloads.length() == 0) message("Bulk import failed", failures.take(8).joinToString("\n").ifBlank { "No episodes could be resolved." })
                else {
                    startActivity(Intent(this, MainActivity::class.java).apply {
                        action = "com.manutech.universalstreamplayer.ADD_TO_CATALOG"
                        putExtra("admin_catalog_batch", payloads.toString())
                        putExtra("admin_catalog_batch_failures", failures.joinToString("\n"))
                    })
                    finish()
                }
            }
        }
    }

    private fun <T> runSuspendBlocking(block: suspend () -> T): T {
        var value: Result<T>? = null
        val latch = java.util.concurrent.CountDownLatch(1)
        block.startCoroutine(object : Continuation<T> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<T>) { value = result; latch.countDown() }
        })
        check(latch.await(9, java.util.concurrent.TimeUnit.MINUTES)) { "Episode request timed out." }
        return value?.getOrThrow() ?: throw IllegalStateException("Episode request returned no result.")
    }

    private fun catalogPrefillForStream(title: String, stream: ExtensionRuntime.ResolvedStream, season: Int?, episode: Int?): JSONObject {
        val mime = when (stream.streamType?.uppercase()) { "M3U8" -> "application/x-mpegURL"; "DASH" -> "application/dash+xml"; else -> null }
        val headers = JSONObject()
        stream.headers.forEach { (key, value) -> headers.put(key, value) }
        stream.referer?.takeIf { it.isNotBlank() }?.let { headers.put("Referer", it) }
        val drm = JSONObject()
        stream.drmUuid?.let { drm.put("uuid", it) }; stream.drmLicenseUrl?.let { drm.put("licenseUrl", it) }
        stream.drmKeyType?.let { drm.put("kty", it) }
        if (drm.length() > 0 && headers.length() > 0) drm.put("licenseRequestHeaders", JSONObject(headers.toString()))
        val playback = JSONObject().put("url", stream.url).put("title", title).put("mimeType", mime).put("headers", headers)
        if (drm.length() > 0) playback.put("drm", drm)
        val prefill = JSONObject().put("title", title).put("package", "NOVA_PLAYBACK_V1:$playback")
            .put("streamUrl", stream.url).put("mimeType", mime).put("headers", headers).put("category", "series")
        if (drm.length() > 0) prefill.put("drm", drm)
        if (season != null) prefill.put("season", season)
        if (episode != null) prefill.put("episode", episode)
        return prefill
    }

    private fun resolveAndPlay(provider: String, url: String, title: String, mediaType: String?) {
        message("Finding streams", "Resolving sources for $title…")
        worker.execute {
            runSuspend({ ExtensionRuntime.resolve(provider, url) }) { result ->
                result.onSuccess { streams ->
                    if (streams.isEmpty()) {
                        message("No playable streams", "The provider did not return any links.")
                    } else {
                        val labels = streams.map { stream ->
                            listOf(stream.sourceName, stream.quality?.let { "${it}p" }, stream.streamType)
                                .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
                        }.toTypedArray()
                        AlertDialog.Builder(this)
                            .setTitle("Choose stream")
                            .setItems(labels) { _, index ->
                                showResolvedStreamActions(title, streams[index], mediaType)
                            }
                            .setPositiveButton("Add first stream to Admin Catalog") { _, _ -> addStreamToCatalog(title, streams.first(), mediaType) }
                            .setNeutralButton("Copy all stream URLs") { _, _ ->
                                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Resolved stream URLs", streams.joinToString("\\n") { it.url }))
                                message("Copied", "${streams.size} stream URL(s) copied.")
                            }
                            .show()
                    }
                }.onFailure { message("Source resolution failed", it.message ?: it.javaClass.simpleName) }
            }
        }
    }

    private fun addStreamToCatalog(title: String, stream: ExtensionRuntime.ResolvedStream, mediaType: String?) {
        if (!stream.drmKey.isNullOrBlank() && stream.drmLicenseUrl.isNullOrBlank()) {
            message("Secure catalog save blocked", "This provider supplied a direct DRM content key instead of a license-server URL. The key will not be copied into the online catalog. You can still play this stream in the current session.")
            return
        }
        val headers = JSONObject()
        stream.headers.forEach { (key, value) ->
            if (stream.referer.isNullOrBlank() || !key.equals("referer", ignoreCase = true)) {
                headers.put(key, value)
            }
        }
        stream.referer?.takeIf { it.isNotBlank() }?.let { headers.put("Referer", it) }

        val drm = JSONObject()
        stream.drmUuid?.let { drm.put("uuid", it) }
        stream.drmLicenseUrl?.let { drm.put("licenseUrl", it) }
        stream.drmKid?.let { drm.put("kid", it) }
        stream.drmKeyType?.let { drm.put("kty", it) }
        val keyParameters = JSONObject()
        stream.drmKeyRequestParameters.forEach { (key, value) -> keyParameters.put(key, value) }
        if (keyParameters.length() > 0) drm.put("keyRequestParameters", keyParameters)
        if (stream.drmUuid != null && headers.length() > 0) drm.put("licenseRequestHeaders", headers)

        val mime = when (stream.streamType?.uppercase()) {
            "M3U8" -> "application/x-mpegURL"
            "DASH" -> "application/dash+xml"
            else -> ""
        }
        val packagePayload = JSONObject()
            .put("url", stream.url)
            .put("headers", headers)
            .put("mimeType", mime)
            .put("drm", drm)
        val category = when {
            mediaType?.contains("LIVE", true) == true -> "videos"
            mediaType?.contains("SERIES", true) == true || mediaType?.contains("TV", true) == true -> "series"
            else -> "movies"
        }
        val prefill = JSONObject()
            .put("title", title)
            .put("streamUrl", stream.url)
            .put("mimeType", mime)
            .put("headers", headers)
            .put("drm", drm)
            .put("package", "NOVA_PLAYBACK_V1:" + packagePayload.toString())
            .put("category", category)

        startActivity(Intent(this, MainActivity::class.java).apply {
            action = "com.manutech.universalstreamplayer.ADD_TO_CATALOG"
            putExtra("admin_catalog_prefill", prefill.toString())
        })
        finish()
    }

    private fun showResolvedStreamActions(
        title: String,
        stream: ExtensionRuntime.ResolvedStream,
        mediaType: String?
    ) {
        AlertDialog.Builder(this)
            .setTitle(stream.sourceName)
            .setItems(arrayOf("Play in Ultimate Player", "Add to Admin Catalog", "Copy stream URL")) { _, action ->
                when (action) {
                    0 -> playStream(title, stream)
                    1 -> openAdminCatalogPrefill(title, stream, mediaType)
                    2 -> {
                        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Stream URL", stream.url))
                        message("Copied", "Stream URL copied.")
                    }
                }
            }
            .show()
    }

    private fun openAdminCatalogPrefill(
        title: String,
        stream: ExtensionRuntime.ResolvedStream,
        mediaType: String?
    ) {
        val mime = when (stream.streamType?.uppercase()) {
            "M3U8" -> "application/x-mpegURL"
            "DASH" -> "application/dash+xml"
            else -> null
        }
        val headers = JSONObject()
        stream.headers.forEach { (key, value) -> headers.put(key, value) }
        stream.referer?.takeIf { it.isNotBlank() }?.let { headers.put("Referer", it) }

        // The public catalog must never receive a content key. Only the
        // authorized DRM scheme/license metadata is offered for review.
        val safeDrm = JSONObject()
        stream.drmUuid?.let { safeDrm.put("uuid", it) }
        stream.drmLicenseUrl?.let { safeDrm.put("licenseUrl", it) }
        stream.drmKeyType?.let { safeDrm.put("kty", it) }
        if (safeDrm.length() > 0 && headers.length() > 0) {
            safeDrm.put("licenseRequestHeaders", JSONObject(headers.toString()))
        }

        val playbackPackage = JSONObject()
            .put("url", stream.url)
            .put("title", title)
            .put("mimeType", mime)
            .put("headers", headers)
        if (safeDrm.length() > 0) playbackPackage.put("drm", safeDrm)

        val normalizedMediaType = mediaType?.substringAfterLast('.')?.lowercase().orEmpty()
        val category = when {
            normalizedMediaType.contains("live") -> "videos"
            normalizedMediaType.contains("series") || normalizedMediaType == "tv" -> "series"
            else -> "movies"
        }
        val prefill = JSONObject()
            .put("title", title)
            .put("package", "NOVA_PLAYBACK_V1:${playbackPackage}")
            .put("streamUrl", stream.url)
            .put("mimeType", mime)
            .put("headers", headers)
            .put("category", category)
        if (safeDrm.length() > 0) prefill.put("drm", safeDrm)

        val intent = Intent(this, MainActivity::class.java).apply {
            action = "com.manutech.universalstreamplayer.ADD_TO_CATALOG"
            putExtra("admin_catalog_prefill", prefill.toString())
        }
        startActivity(intent)
        finish()
    }

    private fun playStream(title: String, stream: ExtensionRuntime.ResolvedStream) {
        val mime = when (stream.streamType?.uppercase()) {
            "M3U8" -> "application/x-mpegURL"
            "DASH" -> "application/dash+xml"
            else -> null
        }
        val headers = JSONObject()
        stream.headers.forEach { (key, value) ->
            if (stream.referer.isNullOrBlank() || !key.equals("referer", ignoreCase = true)) {
                headers.put(key, value)
            }
        }
        stream.referer?.takeIf { it.isNotBlank() }?.let { headers.put("Referer", it) }
        val drm = JSONObject()
        stream.drmUuid?.let { drm.put("uuid", it) }
        stream.drmLicenseUrl?.let { drm.put("licenseUrl", it) }
        stream.drmKid?.let { drm.put("kid", it) }
        stream.drmKey?.let { drm.put("key", it) }
        stream.drmKeyType?.let { drm.put("kty", it) }
        val keyParameters = JSONObject()
        stream.drmKeyRequestParameters.forEach { (key, value) -> keyParameters.put(key, value) }
        if (keyParameters.length() > 0) drm.put("keyRequestParameters", keyParameters)
        if (stream.drmUuid != null && headers.length() > 0) drm.put("licenseRequestHeaders", headers)
        val subtitleArray = org.json.JSONArray()
        stream.subtitles.forEach { subtitle ->
            subtitleArray.put(JSONObject()
                .put("language", subtitle.language)
                .put("url", subtitle.url))
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            action = "com.manutech.universalstreamplayer.PLAY_STREAM"
            putExtra("media_url", stream.url)
            putExtra("media_title", title)
            putExtra("media_mime", mime)
            putExtra("media_referer", stream.referer)
            putExtra("media_headers", headers.toString())
            if (subtitleArray.length() > 0) putExtra("media_subtitles", subtitleArray.toString())
            if (stream.drmUuid != null) putExtra("universal_player_drm", drm.toString())
        }
        startActivity(intent)
        finish()
    }

    private fun showLicenseDialog() {
        val licenseText = assets.open("licenses/CLOUDSTREAM-GPL-3.0.txt")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val textView = TextView(this).apply {
            text = licenseText + "\\n\\nCloudStream source: https://github.com/recloudstream/cloudstream/tree/v4.9.1\\nUltimate Player source: https://github.com/BDM012395/Ultimate-Player"
            textSize = 11f
            setTextColor(0xFF202A36.toInt())
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val scroll = ScrollView(this).apply { addView(textView) }
        AlertDialog.Builder(this)
            .setTitle("Open-source license")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .setNeutralButton("Open source repository") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/BDM012395/Ultimate-Player/tree/feature/cloudstream-runtime-foundation/cloudstream-upstream")))
            }
            .show()
    }

    private fun message(title: String, detail: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(detail).setPositiveButton("OK", null).show()
    }

    private fun <T> runSuspend(block: suspend () -> T, callback: (Result<T>) -> Unit) {
        block.startCoroutine(object : Continuation<T> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<T>) {
                mainHandler.post { callback(result) }
            }
        })
    }

    override fun onDestroy() {
        worker.shutdownNow()
        repositoryWorker.shutdownNow()
        providerLoader.shutdownNow()
        super.onDestroy()
    }
}
