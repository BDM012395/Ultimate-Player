package com.manutech.universalstreamplayer.extensions

import android.app.Activity
import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import dalvik.system.PathClassLoader
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.TimeUnit
import java.util.concurrent.FutureTask
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import org.json.JSONObject
import kotlinx.coroutines.launch

/**
 * Loads verified CloudStream-compatible .cs3 extensions into Ultimate Player's
 * process. All UI and stream playback remain owned by Ultimate Player.
 */
object ExtensionRuntime {
    data class ProviderSearchResult(
        val providerName: String,
        val title: String,
        val url: String,
        val posterUrl: String?,
        val mediaType: String?,
        val posterHeaders: Map<String, String> = emptyMap(),
        val backgroundPosterUrl: String? = null,
        val logoUrl: String? = null,
        val year: String? = null,
        val quality: String? = null,
        val plot: String? = null
    )

    data class ResolvedSubtitle(
        val language: String,
        val url: String,
        val headers: Map<String, String>
    )

    data class ResolvedStream(
        val sourceName: String,
        val url: String,
        val referer: String?,
        val quality: Int?,
        val headers: Map<String, String>,
        val streamType: String?,
        val drmUuid: String?,
        val drmLicenseUrl: String?,
        val drmKid: String?,
        val drmKey: String?,
        val drmKeyType: String?,
        val drmKeyRequestParameters: Map<String, String>,
        val subtitles: List<ResolvedSubtitle>
    )

    data class LoadedExtension internal constructor(
        val internalName: String,
        val displayName: String,
        val version: Int,
        val packageFile: File,
        internal val plugin: Any,
        internal val classLoader: ClassLoader
    )

    private val loaded = ConcurrentHashMap<String, LoadedExtension>()
    // Multiple Activity lifecycle paths can request installed-provider loading at once.
    // Serialize registry mutation and provider lookup so APIHolder is never read mid-rebuild.
    private val registryLock = Any()
    private data class CachedLoad(val savedAtMs: Long, val response: Any)
    private val loadResponseCache = ConcurrentHashMap<String, CachedLoad>()
    private const val LOAD_CACHE_TTL_MS = 10 * 60 * 1000L
    private const val LOAD_CACHE_MAX_SIZE = 20
    private const val BASE_PLUGIN = "com.lagradost.cloudstream3.plugins.BasePlugin"
    private const val API_HOLDER = "com.lagradost.cloudstream3.APIHolder"

    fun load(context: Context, packageFile: File, expectedSha256: String): LoadedExtension = synchronized(registryLock) {
        // Initialize the Android-specific CloudStream API context before extension
        // code runs; the JVM target intentionally has a no-op context bridge.
        com.lagradost.api.setContext(context.applicationContext)
        (context as? Activity)?.let { com.lagradost.cloudstream3.CommonActivity.setActivityInstance(it) }
        val extensionsDir = File(context.filesDir, "extensions").canonicalFile
        val canonicalFile = packageFile.canonicalFile
        require(canonicalFile.parentFile == extensionsDir) {
            "Extension package must be stored in Ultimate Player's private extensions directory."
        }
        require(canonicalFile.isFile && canonicalFile.length() > 0L) { "Extension package is missing or empty." }
        verifySha256(canonicalFile, expectedSha256)
        canonicalFile.setReadOnly()

        val manifestJson = ZipFile(canonicalFile).use { zip ->
            val entry = zip.getEntry("manifest.json")
                ?: throw IllegalArgumentException("Extension package has no manifest.json.")
            zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
        val manifest = JSONObject(manifestJson)
        val displayName = manifest.optString("name").ifBlank { canonicalFile.nameWithoutExtension }
        val className = manifest.optString("pluginClassName").trim()
        require(className.matches(Regex("[A-Za-z_$][A-Za-z0-9_$.]*"))) {
            "Extension manifest has an invalid pluginClassName."
        }
        val internalName = canonicalFile.nameWithoutExtension
        loaded[internalName]?.let { return it }

        val classLoader = PathClassLoader(canonicalFile.absolutePath, context.classLoader)
        val pluginClass = classLoader.loadClass(className)
        val basePluginClass = Class.forName(BASE_PLUGIN, true, context.classLoader)
        require(basePluginClass.isAssignableFrom(pluginClass)) {
            "The extension was built for an incompatible provider API."
        }

        val plugin = reflectionStage("Plugin constructor for " + displayName) { pluginClass.getDeclaredConstructor().newInstance() }
        reflectionStage("setFilename for " + displayName) { basePluginClass.getMethod("setFilename", String::class.java).invoke(plugin, canonicalFile.absolutePath) }

        if (manifest.optBoolean("requiresResources", false)) {
            reflectionStage("Resource setup for " + displayName) {
                val assetManager = AssetManager::class.java.getDeclaredConstructor().newInstance()
                val addAssetPath = AssetManager::class.java.getMethod("addAssetPath", String::class.java)
                addAssetPath.invoke(assetManager, canonicalFile.absolutePath)
                val resources = Resources(assetManager, context.resources.displayMetrics, context.resources.configuration)
                pluginClass.methods.firstOrNull { method -> method.name == "setResources" && method.parameterTypes.contentEquals(arrayOf(Resources::class.java)) }?.invoke(plugin, resources)
            }
        }

        // A plugin can register providers/extractors before its load() method throws,
        // or registry initialization can fail after load() returns. Roll back both
        // registries and invoke the upstream lifecycle hook so a failed package cannot
        // leave partially registered providers in the host process.
        try {
            reflectionStage("Plugin load for " + displayName) {
                val androidLoad = pluginClass.methods.firstOrNull { method -> method.name == "load" && method.parameterTypes.contentEquals(arrayOf(Context::class.java)) }
                if (androidLoad != null) androidLoad.invoke(plugin, context)
                else basePluginClass.getMethod("load").invoke(plugin)
            }
            reflectionStage("Provider registry initialization for " + displayName) { initializeProviderRegistry(context) }
        } catch (error: Throwable) {
            runCatching {
                basePluginClass.getMethod("beforeUnload").invoke(plugin)
            }.onFailure { cleanupError ->
                error.addSuppressed(cleanupError)
            }
            runCatching {
                removeRegisteredProviders(context, canonicalFile.absolutePath)
            }.onFailure { cleanupError ->
                error.addSuppressed(cleanupError)
            }
            loadResponseCache.clear()
            throw error
        }
        val loadedExtension = LoadedExtension(
            internalName = internalName,
            displayName = displayName,
            version = manifest.optInt("version", 0),
            packageFile = canonicalFile,
            plugin = plugin,
            classLoader = classLoader
        )
        loaded[internalName] = loadedExtension
        return loadedExtension
    }

    fun loadInstalled(context: Context): List<LoadedExtension> = synchronized(registryLock) {
        val directory = File(context.filesDir, "extensions")
        if (!directory.isDirectory) return emptyList()

        // Recover a crash between preserving the old package and moving the new one.
        directory.listFiles { file -> file.isFile && file.name.endsWith(".cs3.previous") }
            ?.forEach { backupPackage ->
                val packageName = backupPackage.name.removeSuffix(".previous")
                val packageFile = File(directory, packageName)
                val hashFile = File(directory, packageName + ".sha256")
                val backupHash = File(directory, hashFile.name + ".previous")
                if (!packageFile.exists()) {
                    if (!hashFile.exists() && backupHash.isFile) backupHash.renameTo(hashFile)
                    if (hashFile.isFile) backupPackage.renameTo(packageFile)
                }
            }

        val packages = directory.listFiles { file ->
            file.isFile && file.extension.equals("cs3", ignoreCase = true)
        }?.sortedBy { it.name } ?: return emptyList()
        val loadedNow = mutableListOf<LoadedExtension>()

        packages.forEach { packageFile ->
            val hashFile = File(directory, packageFile.name + ".sha256")
            val previousPackage = File(directory, packageFile.name + ".previous")
            val previousHash = File(directory, hashFile.name + ".previous")

            fun attemptLoad(file: File, hash: File): LoadedExtension? {
                if (!hash.isFile) return null
                // Third-party provider startup can block indefinitely. Bound the wait
                // so UI screens can report a failed provider instead of spinning forever.
                val task = FutureTask<LoadedExtension> {
                    val extension = load(context.applicationContext, file, hash.readText().trim())
                    if (Thread.currentThread().isInterrupted) {
                        // A timed-out FutureTask may continue running when provider
                        // code ignores interruption. Clean up only after load() has
                        // returned, so late registrations cannot survive the timeout.
                        runCatching {
                            Class.forName(BASE_PLUGIN, true, context.classLoader)
                                .getMethod("beforeUnload")
                                .invoke(extension.plugin)
                        }.onFailure {
                            android.util.Log.w("ExtensionRuntime", "Late provider cleanup hook failed for " + file.name, it)
                        }
                        loaded.remove(extension.internalName, extension)
                        runCatching {
                            removeRegisteredProviders(context.applicationContext, file.canonicalPath)
                        }.onFailure {
                            android.util.Log.w("ExtensionRuntime", "Late provider registry cleanup failed for " + file.name, it)
                        }
                        loadResponseCache.clear()
                        throw InterruptedException("Provider load completed after its startup timeout.")
                    }
                    extension
                }
                Thread(task, "provider-load-" + file.name).apply { isDaemon = true }.start()
                return try {
                    task.get(20, TimeUnit.SECONDS)
                } catch (error: java.util.concurrent.TimeoutException) {
                    // FutureTask.cancel(true) interrupts the loader thread but cannot
                    // force-stop provider code that ignores interruption. If that code
                    // later returns from load(), the worker must undo its registrations
                    // before it exits; otherwise a timed-out package can register after
                    // the previous version has already been restored.
                    task.cancel(true)
                    android.util.Log.e("ExtensionRuntime", "Timed out loading installed provider " + file.name, error)
                    null
                } catch (error: Throwable) {
                    android.util.Log.e("ExtensionRuntime", "Could not load installed provider " + file.name, error)
                    null
                }
            }

            val current = attemptLoad(packageFile, hashFile)
            if (current != null) {
                previousPackage.delete()
                previousHash.delete()
                loadedNow.add(current)
            } else if (previousPackage.isFile && previousHash.isFile) {
                removeRegisteredProviders(context, packageFile.absolutePath)
                packageFile.delete()
                hashFile.delete()
                val restoredPackage = previousPackage.renameTo(packageFile)
                val restoredHash = previousHash.renameTo(hashFile)
                if (restoredPackage && restoredHash) {
                    attemptLoad(packageFile, hashFile)?.let(loadedNow::add)
                } else {
                    if (restoredPackage) packageFile.renameTo(previousPackage)
                    if (restoredHash) hashFile.renameTo(previousHash)
                }
            }
        }
        return loadedNow
    }

    private fun removeRegisteredProviders(context: Context, packagePath: String) {
        runCatching {
            val holderClass = Class.forName(API_HOLDER, true, context.classLoader)
            val holder = holderClass.getField("INSTANCE").get(null)
            val allProviders = holderClass.getMethod("getAllProviders").invoke(holder) as? MutableCollection<Any>
            val staleProviders = allProviders?.filter { readProperty(it, "sourcePlugin") == packagePath }.orEmpty()
            val removeMapping = holderClass.methods.firstOrNull {
                it.name == "removePluginMapping" && it.parameterCount == 1
            }
            staleProviders.forEach { provider ->
                runCatching { removeMapping?.invoke(holder, provider) }
                allProviders?.remove(provider)
            }
        }
        runCatching {
            val extractorClass = Class.forName(
                "com.lagradost.cloudstream3.utils.ExtractorApiKt",
                true,
                context.classLoader
            )
            val extractors = extractorClass.getMethod("getExtractorApis").invoke(null) as? MutableCollection<Any>
            extractors?.removeAll { readProperty(it, "sourcePlugin") == packagePath }
        }
    }

    fun loadedExtensions(): List<LoadedExtension> = loaded.values.sortedBy { it.displayName }

    fun providerNames(): List<String> {
        return providers().mapNotNull { readProperty(it, "name") as? String }.distinct().sorted()
    }

    suspend fun search(providerName: String, query: String): List<ProviderSearchResult> {
        require(query.isNotBlank()) { "Enter a search term." }
        val provider = findProvider(providerName)
        // Use the paginated API entry point: its upstream default delegates to
        // search(query), while providers may override only search(query, page).
        val method = findSuspendMethod(provider, "search", 2)
        val response = kotlinx.coroutines.withTimeout(providerTimeoutMs(provider, "searchTimeoutMs")) {
            invokeSuspend(provider, method, arrayOf(query, 1))
        }
        val result = (readProperty(response ?: return emptyList(), "items") as? Iterable<*>)
            ?: (response as? Iterable<*>)
            ?: return emptyList()
        return result.mapNotNull { item ->
            if (item == null) return@mapNotNull null
            val title = readProperty(item, "name") as? String ?: return@mapNotNull null
            val url = readProperty(item, "url") as? String ?: return@mapNotNull null
            ProviderSearchResult(
                providerName = providerName,
                title = title,
                url = url,
                posterUrl = readProperty(item, "posterUrl") as? String,
                mediaType = readProperty(item, "type")?.toString(),
                posterHeaders = stringHeaders(readProperty(item, "posterHeaders")),
                backgroundPosterUrl = readProperty(item, "backgroundPosterUrl") as? String,
                logoUrl = readProperty(item, "logoUrl") as? String,
                year = readProperty(item, "year")?.toString(),
                quality = readProperty(item, "quality")?.toString(),
                plot = readProperty(item, "plot") as? String
            )
        }
    }

    data class SeriesEpisode(
        val name: String,
        val data: String,
        val season: Int?,
        val episode: Int?,
        val posterUrl: String?,
        val description: String?,
        val posterHeaders: Map<String, String> = emptyMap(),
        val backgroundPosterUrl: String? = null
    )

    suspend fun loadSeriesEpisodes(providerName: String, mediaUrl: String): List<SeriesEpisode> {
        val provider = findProvider(providerName)
        val response = loadProviderResponse(provider, mediaUrl)
        val rawEpisodes = readProperty(response, "episodes") as? Iterable<*>
            ?: throw IllegalStateException("This provider result does not expose a series episode list.")

        // Some CloudStream providers put artwork only on the parent LoadResponse,
        // while others expose it on each Episode. Preserve both and use the parent
        // artwork as a safe fallback so imported episodes are not left posterless.
        fun firstArtwork(target: Any?, vararg propertyNames: String): String? {
            if (target == null) return null
            return propertyNames.asSequence()
                .mapNotNull { property -> readProperty(target, property) as? String }
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
        }

        val seriesPoster = firstArtwork(response, "posterUrl", "imageUrl", "thumbnailUrl")
        val seriesBackground = firstArtwork(response, "backgroundPosterUrl", "posterUrl", "imageUrl", "thumbnailUrl")
        val seriesPosterHeaders = stringHeaders(readProperty(response, "posterHeaders"))

        return rawEpisodes.mapNotNull { raw ->
            if (raw == null) return@mapNotNull null
            val name = readProperty(raw, "name") as? String ?: return@mapNotNull null
            val data = readProperty(raw, "data") as? String ?: return@mapNotNull null
            if (name.isBlank() || data.isBlank()) return@mapNotNull null
            val episodePoster = firstArtwork(raw, "posterUrl", "imageUrl", "thumbnailUrl")
            val episodeBackground = firstArtwork(raw, "backgroundPosterUrl", "posterUrl", "imageUrl", "thumbnailUrl")
            val episodeHeaders = stringHeaders(readProperty(raw, "posterHeaders"))
            SeriesEpisode(
                name = name,
                data = data,
                season = (readProperty(raw, "season") as? Number)?.toInt(),
                episode = (readProperty(raw, "episode") as? Number)?.toInt(),
                posterUrl = episodePoster ?: seriesPoster ?: seriesBackground,
                description = readProperty(raw, "description") as? String,
                posterHeaders = episodeHeaders.ifEmpty { seriesPosterHeaders },
                backgroundPosterUrl = episodeBackground ?: seriesBackground
            )
        }.sortedWith(compareBy<SeriesEpisode> { it.season ?: Int.MAX_VALUE }.thenBy { it.episode ?: Int.MAX_VALUE }.thenBy { it.name })
    }

    suspend fun resolve(providerName: String, mediaUrl: String): List<ResolvedStream> {
        val provider = findProvider(providerName)
        val loadResponse = loadProviderResponse(provider, mediaUrl)

        // CloudStream-compatible providers do not all populate LoadResponse.dataUrl
        // consistently. Prefer the dedicated playback payload, then the response URL,
        // and finally the original provider URL. The provider's loadLinks() remains the
        // authority for turning that payload into playable streams.
        val dedicatedDataUrl = readProperty(loadResponse, "dataUrl") as? String
        val dataUrl = sequenceOf(
            dedicatedDataUrl,
            readProperty(loadResponse, "url") as? String,
            mediaUrl
        ).filterNotNull().firstOrNull { candidate ->
            candidate.isNotBlank() && !isInvalidProviderData(candidate)
        } ?: throw IllegalStateException(
            "Provider '$providerName' returned ${loadResponse.javaClass.simpleName} without usable playback data."
        )

        if (dataUrl != dedicatedDataUrl) {
            android.util.Log.w(
                "ExtensionRuntime",
                "Provider '$providerName' omitted LoadResponse.dataUrl; using response/original URL fallback."
            )
        }
        return resolveDataUrl(providerName, dataUrl)
    }

    suspend fun resolveEpisode(providerName: String, episodeData: String): List<ResolvedStream> =
        resolveDataUrl(providerName, episodeData)

    private suspend fun resolveDataUrl(providerName: String, dataUrl: String): List<ResolvedStream> {
        val provider = findProvider(providerName)
        val links = Collections.synchronizedList(mutableListOf<ResolvedStream>())
        val subtitles = Collections.synchronizedList(mutableListOf<ResolvedSubtitle>())
        val subtitleCallback: (Any?) -> Unit = { subtitle ->
            if (subtitle != null) {
                val subtitleUrl = readProperty(subtitle, "url") as? String
                if (!subtitleUrl.isNullOrBlank() &&
                    (subtitleUrl.startsWith("https://", true) || subtitleUrl.startsWith("http://", true))
                ) {
                    @Suppress("UNCHECKED_CAST")
                    val subtitleHeaders = (readProperty(subtitle, "headers") as? Map<*, *>)
                        ?.mapNotNull { (key, value) ->
                            if (key is String && value is String) key to value else null
                        }?.toMap() ?: emptyMap()
                    subtitles.add(
                        ResolvedSubtitle(
                            language = readProperty(subtitle, "lang") as? String ?: "Unknown",
                            url = subtitleUrl,
                            headers = subtitleHeaders
                        )
                    )
                }
            }
            Unit
        }
        val linkCallback: (Any?) -> Unit = { link ->
            if (link != null) {
                val url = readProperty(link, "url") as? String
                if (!url.isNullOrBlank() &&
                    (url.startsWith("https://", true) || url.startsWith("http://", true))
                ) {
                    @Suppress("UNCHECKED_CAST")
                    val headers = readProperty(link, "headers") as? Map<String, String> ?: emptyMap()
                    links.add(
                        ResolvedStream(
                            sourceName = readProperty(link, "name") as? String ?: providerName,
                            url = url,
                            referer = readProperty(link, "referer") as? String,
                            quality = (readProperty(link, "quality") as? Number)?.toInt(),
                            headers = headers,
                            streamType = readProperty(link, "type")?.toString(),
                            drmUuid = readProperty(link, "uuid")?.toString(),
                            drmLicenseUrl = readProperty(link, "licenseUrl") as? String,
                            drmKid = readProperty(link, "kid") as? String,
                            drmKey = readProperty(link, "key") as? String,
                            drmKeyType = readProperty(link, "kty") as? String,
                            drmKeyRequestParameters = (readProperty(link, "keyRequestParameters") as? Map<*, *>)
                                ?.mapNotNull { (key, value) ->
                                    if (key is String && value is String) key to value else null
                                }?.toMap() ?: emptyMap(),
                            subtitles = emptyList()
                        )
                    )
                }
            }
            Unit
        }
        val method = findSuspendMethod(provider, "loadLinks", 4)
        if (isInvalidProviderData(dataUrl)) return emptyList()
        kotlinx.coroutines.withTimeout(providerTimeoutMs(provider, "loadLinksTimeoutMs")) {
            invokeSuspend(provider, method, arrayOf(dataUrl, false, subtitleCallback, linkCallback))
        }
        val resolvedSubtitles = subtitles.toList()
        return links.map { it.copy(subtitles = resolvedSubtitles) }
    }


    data class ProviderInfo(
        val name: String,
        val iconUrl: String?,
        val description: String?
    )

    data class HomePageItem(
        val providerName: String,
        val sectionName: String,
        val title: String,
        val url: String,
        val posterUrl: String?,
        val posterHeaders: Map<String, String> = emptyMap(),
        val backgroundPosterUrl: String? = null,
        val logoUrl: String? = null,
        val mediaType: String?,
        val year: String? = null,
        val quality: String? = null,
        val plot: String? = null,
        val horizontalImages: Boolean
    )

    data class HomePageSection(
        val providerName: String,
        val name: String,
        val items: List<HomePageItem>,
        val hasNext: Boolean
    )

    fun providerInfo(): List<ProviderInfo> = providers().mapNotNull { provider ->
        val name = readProperty(provider, "name") as? String ?: return@mapNotNull null
        ProviderInfo(
            name = name,
            iconUrl = readProperty(provider, "iconUrl") as? String,
            description = readProperty(provider, "description") as? String
        )
    }.distinctBy { it.name }.sortedBy { it.name }

    private fun stringHeaders(value: Any?): Map<String, String> =
        (value as? Map<*, *>)?.mapNotNull { (key, item) ->
            if (key is String && item is String) key to item else null
        }?.toMap() ?: emptyMap()

    private fun providerTimeoutMs(provider: Any, property: String): Long {
        val requested = (readProperty(provider, property) as? Number)?.toLong()
        return (requested ?: 120_000L).coerceIn(5_000L, 480_000L)
    }

    private fun fixProviderUrl(provider: Any, url: String): String {
        if (url.startsWith("http", true) || url.startsWith("{\"") || url.startsWith("[")) return url
        if (url.isEmpty()) return url
        if (url.startsWith("//")) return "https:$url"
        val mainUrl = (readProperty(provider, "mainUrl") as? String).orEmpty().trimEnd('/')
        return if (url.startsWith('/')) mainUrl + url else "$mainUrl/$url"
    }

    private suspend fun loadProviderResponse(provider: Any, rawUrl: String): Any {
        require(!isInvalidProviderData(rawUrl)) { "Invalid provider URL." }
        val fixedUrl = fixProviderUrl(provider, rawUrl)
        val cacheKey = (readProperty(provider, "name") as? String).orEmpty() + "|" + fixedUrl
        val now = System.currentTimeMillis()
        loadResponseCache[cacheKey]?.let { cached ->
            if (now - cached.savedAtMs < LOAD_CACHE_TTL_MS) return cached.response
            loadResponseCache.remove(cacheKey, cached)
        }
        val method = findSuspendMethod(provider, "load", 1)
        val response = kotlinx.coroutines.withTimeout(providerTimeoutMs(provider, "loadTimeoutMs")) {
            invokeSuspend(provider, method, arrayOf(fixedUrl))
        } ?: throw IllegalStateException("Provider could not load this title.")
        if (loadResponseCache.size >= LOAD_CACHE_MAX_SIZE) {
            loadResponseCache.entries.minByOrNull { it.value.savedAtMs }?.let { loadResponseCache.remove(it.key, it.value) }
        }
        loadResponseCache[cacheKey] = CachedLoad(now, response)
        return response
    }

    private suspend fun waitForHomeDelay(provider: Any) {
        val delayMs = (readProperty(provider, "sequentialMainPageScrollDelay") as? Number)?.toLong()
            ?.coerceAtLeast(0L) ?: 0L
        val lastRequest = (readProperty(provider, "lastHomepageRequest") as? Number)?.toLong() ?: 0L
        val remaining = delayMs + lastRequest - System.currentTimeMillis()
        if (remaining > 0L) kotlinx.coroutines.delay(remaining)
    }

    suspend fun quickSearch(providerName: String, query: String): List<ProviderSearchResult> {
        if (query.isBlank()) return emptyList()
        val provider = findProvider(providerName)
        if (readProperty(provider, "hasQuickSearch") != true) return emptyList()
        val method = findSuspendMethod(provider, "quickSearch", 1)
        val response = kotlinx.coroutines.withTimeout(providerTimeoutMs(provider, "quickSearchTimeoutMs")) {
            invokeSuspend(provider, method, arrayOf(query))
        } as? Iterable<*> ?: return emptyList()
        return response.mapNotNull { item ->
            if (item == null) return@mapNotNull null
            val title = readProperty(item, "name") as? String ?: return@mapNotNull null
            val url = readProperty(item, "url") as? String ?: return@mapNotNull null
            ProviderSearchResult(
                providerName, title, url, readProperty(item, "posterUrl") as? String,
                readProperty(item, "type")?.toString(),
                posterHeaders = stringHeaders(readProperty(item, "posterHeaders")),
                backgroundPosterUrl = readProperty(item, "backgroundPosterUrl") as? String,
                logoUrl = readProperty(item, "logoUrl") as? String,
                year = readProperty(item, "year")?.toString(),
                quality = readProperty(item, "quality")?.toString(),
                plot = readProperty(item, "plot") as? String
            )
        }
    }

    private fun isInvalidProviderData(data: String): Boolean =
        data.isEmpty() || data == "[]" || data == "about:blank"

    /**
     * Match CloudStream's homepage timeout contract: 120s default, provider override,
     * bounded to 5s..8m.
     */
    fun homepageTimeoutMs(providerName: String): Long {
        return try {
            val provider = findProvider(providerName)
            val requested = (readProperty(provider, "getMainPageTimeoutMs") as? Number)?.toLong()
            (requested ?: 120_000L).coerceIn(5_000L, 480_000L)
        } catch (error: Throwable) {
            android.util.Log.w("ExtensionRuntime", "Could not read homepage timeout for " + providerName, error)
            120_000L
        }
    }

    suspend fun getMainPage(providerName: String, page: Int): List<HomePageSection> {
        val sections = mutableListOf<HomePageSection>()
        getMainPageProgressive(providerName, page) { sections.add(it) }
        return sections
    }

    /** Emits categories as they complete; one category failure does not cancel siblings. */
    fun getMainPageProgressive(
        providerName: String,
        page: Int,
        onSection: (HomePageSection) -> Unit
    ): Boolean = kotlinx.coroutines.runBlocking {
        require(page >= 1) { "Homepage page numbers start at 1." }
        val provider = findProvider(providerName)
        waitForHomeDelay(provider)
        runCatching {
            provider.javaClass.methods.firstOrNull { it.name == "setLastHomepageRequest" && it.parameterCount == 1 }
                ?.invoke(provider, System.currentTimeMillis())
        }
        val entries = (readProperty(provider, "mainPage") as? Iterable<*>)?.filterNotNull().orEmpty()
        if (entries.isEmpty()) return@runBlocking false
        val method = findSuspendMethod(provider, "getMainPage", 2)
        val requestClass = Class.forName(
            "com.lagradost.cloudstream3.MainPageRequest", true, provider.javaClass.classLoader
        )
        val constructor = requestClass.constructors.firstOrNull { it.parameterCount == 3 }
            ?: throw NoSuchMethodException("CloudStream MainPageRequest constructor is unavailable.")
        val sequential = readProperty(provider, "sequentialMainPage") as? Boolean ?: false
        val delayMs = (readProperty(provider, "sequentialMainPageDelay") as? Number)
            ?.toLong()?.coerceAtLeast(0L) ?: 0L

        suspend fun fetch(entry: Any): List<HomePageSection> {
            val name = readProperty(entry, "name") as? String ?: return emptyList()
            val data = readProperty(entry, "data") as? String ?: return emptyList()
            if (name.isBlank() || data.isBlank()) return emptyList()
            val horizontal = readProperty(entry, "horizontalImages") as? Boolean ?: false
            val request = constructor.newInstance(name, data, horizontal)
            val response = invokeSuspend(provider, method, arrayOf(page, request)) ?: return emptyList()
            val responseItems = readProperty(response, "items") as? Iterable<*> ?: return emptyList()
            val hasNext = readProperty(response, "hasNext") as? Boolean ?: false
            return responseItems.mapNotNull { pageList ->
                if (pageList == null) return@mapNotNull null
                val sectionName = (readProperty(pageList, "name") as? String).orEmpty().ifBlank { name }
                val responseHorizontal =
                    (readProperty(pageList, "isHorizontalImages") as? Boolean)
                        ?: (readProperty(pageList, "horizontalImages") as? Boolean) ?: false
                val items = (readProperty(pageList, "list") as? Iterable<*>)?.mapNotNull { item ->
                    if (item == null) return@mapNotNull null
                    val title = readProperty(item, "name") as? String ?: return@mapNotNull null
                    val url = readProperty(item, "url") as? String ?: return@mapNotNull null
                    if (title.isBlank() || url.isBlank()) return@mapNotNull null
                    HomePageItem(
                        providerName = providerName,
                        sectionName = sectionName,
                        title = title,
                        url = url,
                        posterUrl = readProperty(item, "posterUrl") as? String,
                        posterHeaders = stringHeaders(readProperty(item, "posterHeaders")),
                        backgroundPosterUrl = readProperty(item, "backgroundPosterUrl") as? String,
                        logoUrl = readProperty(item, "logoUrl") as? String,
                        mediaType = readProperty(item, "type")?.toString(),
                        year = readProperty(item, "year")?.toString(),
                        quality = readProperty(item, "quality")?.toString(),
                        plot = readProperty(item, "plot") as? String,
                        horizontalImages = horizontal || responseHorizontal
                    )
                }.orEmpty()
                HomePageSection(providerName, sectionName, items, hasNext)
            }
        }

        kotlinx.coroutines.withTimeout(homepageTimeoutMs(providerName)) {
            if (sequential) {
                for ((index, entry) in entries.withIndex()) {
                    try {
                        fetch(entry).forEach(onSection)
                    } catch (error: Throwable) {
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        val category = (readProperty(entry, "name") as? String) ?: "unnamed"
                        android.util.Log.w(
                            "ExtensionRuntime",
                            "Homepage category failed: provider=$providerName category=$category",
                            error
                        )
                    }
                    if (delayMs > 0L && index < entries.lastIndex) kotlinx.coroutines.delay(delayMs)
                }
            } else {
                kotlinx.coroutines.supervisorScope {
                    val completed = kotlinx.coroutines.channels.Channel<Pair<Any, Result<List<HomePageSection>>>>(
                        kotlinx.coroutines.channels.Channel.UNLIMITED
                    )
                    for (entry in entries) {
                        this.launch {
                            val result = runCatching { fetch(entry) }
                            completed.send(entry to result)
                        }
                    }
                    repeat(entries.size) {
                        val (entry, result) = completed.receive()
                        result.fold(
                            onSuccess = { sections -> sections.forEach(onSection) },
                            onFailure = { error ->
                                if (error is kotlinx.coroutines.CancellationException) throw error
                                android.util.Log.w(
                                    "ExtensionRuntime",
                                    "Homepage category failed: provider=$providerName category=${readProperty(entry, "name")}",
                                    error
                                )
                            }
                        )
                    }
                    completed.close()
                }
            }
        }
        true
    }

    private fun initializeProviderRegistry(context: Context) {
        val holderClass = Class.forName(API_HOLDER, true, context.classLoader)
        val holder = holderClass.getField("INSTANCE").get(null)
        holderClass.getMethod("initAll").invoke(holder)
    }

    private fun providers(): List<Any> = synchronized(registryLock) {
        val holderClass = Class.forName(API_HOLDER)
        val holder = holderClass.getField("INSTANCE").get(null)
        val value = holderClass.getMethod("getAllProviders").invoke(holder) as? Iterable<*>
        return value?.filterNotNull() ?: emptyList()
    }

    private fun findProvider(name: String): Any {
        return providers().firstOrNull { readProperty(it, "name") == name }
            ?: throw IllegalArgumentException("Provider '$name' is not loaded.")
    }

    private fun findSuspendMethod(target: Any, name: String, argumentCount: Int): Method {
        return target.javaClass.methods.firstOrNull { method ->
            method.name == name &&
                method.parameterCount == argumentCount + 1 &&
                Continuation::class.java.isAssignableFrom(method.parameterTypes.last())
        } ?: throw NoSuchMethodException("Provider API method $name/$argumentCount is unavailable.")
    }

    private suspend fun invokeSuspend(target: Any, method: Method, arguments: Array<Any?>): Any? {
        // Preserve the caller's Job in the Continuation passed into the provider.
        // CloudStream providers frequently suspend inside network calls; a plain
        // suspendCoroutine bridge drops prompt cancellation and can leave timed-out
        // category requests running after the Home Feed has already failed.
        return suspendCancellableCoroutine { continuation ->
            try {
                val result = method.invoke(target, *(arguments + continuation))
                if (result !== COROUTINE_SUSPENDED && continuation.isActive) {
                    continuation.resume(result)
                }
            } catch (error: InvocationTargetException) {
                if (continuation.isActive) continuation.resumeWithException(error.targetException)
            } catch (error: Throwable) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        }
    }

    private fun readProperty(target: Any, name: String): Any? {
        val suffix = name.replaceFirstChar { it.uppercase() }
        // Kotlin Boolean properties declared as "isX" expose an exact JVM
        // accessor named "isX()" (not "isIsX()"). Check it before bean getters.
        val getter = target.javaClass.methods.firstOrNull {
            it.parameterCount == 0 && (
                it.name == name ||
                it.name == "get$suffix" ||
                it.name == "is$suffix"
            )
        }
        if (getter != null) return getter.invoke(target)
        return runCatching {
            target.javaClass.getField(name).get(target)
        }.getOrNull()
    }

    private inline fun <T> reflectionStage(stage: String, block: () -> T): T {
        try {
            return block()
        } catch (error: InvocationTargetException) {
            val cause = generateSequence(error.targetException) { it.cause }.lastOrNull() ?: error.targetException
            throw IllegalStateException(stage + " failed: " + cause.javaClass.simpleName + ": " + (cause.message ?: "no detail supplied"), cause)
        } catch (error: Throwable) {
            val cause = generateSequence(error) { it.cause }.lastOrNull() ?: error
            throw IllegalStateException(stage + " failed: " + cause.javaClass.simpleName + ": " + (cause.message ?: "no detail supplied"), cause)
        }
    }
    private fun verifySha256(file: File, expectedValue: String) {
        val expected = expectedValue.trim()
            .removePrefix("sha256-")
            .removePrefix("sha256:")
            .lowercase()
        require(expected.matches(Regex("[0-9a-f]{64}"))) { "A valid SHA-256 hash is required before loading an extension." }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        require(actual.equals(expected, ignoreCase = true)) { "Extension package changed after download; refusing to load it." }
    }
}
