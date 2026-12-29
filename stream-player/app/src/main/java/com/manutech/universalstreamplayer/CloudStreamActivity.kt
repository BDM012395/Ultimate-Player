package com.manutech.universalstreamplayer

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import coil.load
import com.manutech.universalstreamplayer.extensions.ExtensionRuntime
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/** Full CloudStream-style browsing UI hosted inside Ultimate Player. */
class CloudStreamActivity : AppCompatActivity() {
    private val worker = Executors.newFixedThreadPool(4)
    private val prefs by lazy { getSharedPreferences("cloudstream_ui", MODE_PRIVATE) }
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var search: EditText
    private lateinit var providerSpinner: Spinner
    private var providers: List<String> = emptyList()
    private var selectedProvider = ALL_PROVIDERS
    private var currentTab = "Home"
    private var generation = 0

    private data class TitleCard(
        val provider: String, val title: String, val url: String,
        val poster: String? = null, val year: String? = null,
        val plot: String? = null, val type: String? = null
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        buildShell()
        loadProviders()
    }

    private fun buildShell() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        header.addView(label("C", 26, GOLD, true).apply {
            gravity = Gravity.CENTER
            background = rounded(PURPLE, 14)
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
        brand.addView(label("CLOUDSTREAM", 19, Color.WHITE, true))
        brand.addView(label("Discover • Watch • Enjoy", 11, MUTED))
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(action("⌂") { finish() }, LinearLayout.LayoutParams(dp(44), dp(42)))
        root.addView(header)

        val providerRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(8))
        }
        providerRow.addView(label("SOURCE", 10, MUTED, true), LinearLayout.LayoutParams(dp(58), -2))
        providerSpinner = Spinner(this)
        providerRow.addView(providerSpinner, LinearLayout.LayoutParams(0, dp(44), 1f))
        providerRow.addView(action("↻") { loadProviders() }, LinearLayout.LayoutParams(dp(46), dp(42)))
        root.addView(providerRow)

        search = EditText(this).apply {
            hint = "Search movies, series, anime…"
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(MUTED)
            setPadding(dp(14), 0, dp(14), 0)
            background = rounded(SURFACE, 12)
            setOnEditorActionListener { _, id, _ ->
                if (id == EditorInfo.IME_ACTION_SEARCH) { runSearch(); true } else false
            }
        }
        val searchRow = LinearLayout(this).apply { setPadding(dp(16), 0, dp(16), dp(10)) }
        searchRow.addView(search, LinearLayout.LayoutParams(0, dp(48), 1f))
        searchRow.addView(action("Search") { runSearch() }, LinearLayout.LayoutParams(dp(86), dp(48)).apply { leftMargin = dp(8) })
        root.addView(searchRow)

        val scroll = ScrollView(this).apply { isFillViewport = true }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(20))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val nav = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(5), dp(5), dp(7))
            background = rounded(SURFACE, 0)
        }
        listOf("Home", "Discover", "Search", "Library", "Settings").forEach { tab ->
            nav.addView(action(navLabel(tab)) { selectTab(tab) }, LinearLayout.LayoutParams(0, dp(52), 1f))
        }
        root.addView(nav)
        setContentView(root)
    }

    private fun loadProviders() {
        showMessage("Loading installed providers…")
        worker.execute {
            val result = runCatching {
                ExtensionRuntime.loadInstalled(applicationContext)
                ExtensionRuntime.providerNames()
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                providers = result.getOrDefault(emptyList())
                val choices = listOf(ALL_PROVIDERS) + providers
                providerSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, choices)
                providerSpinner.setSelection(choices.indexOf(selectedProvider).coerceAtLeast(0))
                providerSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                    override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                        selectedProvider = choices.getOrElse(position) { ALL_PROVIDERS }
                    }
                }
                if (providers.isEmpty()) showEmpty("No providers installed", "Open Extensions to add a repository and install providers.")
                else showHome()
            }
        }
    }

    private fun selectTab(tab: String) {
        currentTab = tab
        when (tab) {
            "Home" -> showHome()
            "Discover" -> showDiscover()
            "Search" -> showSearchLanding()
            "Library" -> showLibrary()
            "Settings" -> showSettings()
        }
    }

    private fun showHome() {
        currentTab = "Home"
        content.removeAllViews()
        heading("Welcome back", "Browse titles from your installed providers")
        val targets = providerTargets()
        if (targets.isEmpty()) { showEmpty("Nothing to browse yet", "Install a provider from Extensions to load its catalogue."); return }
        val request = ++generation
        targets.forEach { provider ->
            worker.execute {
                val sections = runCatching {
                    val found = mutableListOf<ExtensionRuntime.HomePageSection>()
                    ExtensionRuntime.getMainPageProgressive(provider, 1) { found.add(it) }
                    found
                }
                runOnUiThread {
                    if (isFinishing || request != generation || currentTab != "Home") return@runOnUiThread
                    sections.getOrDefault(emptyList()).forEach { section ->
                        addSection(section.name, section.items.map {
                            TitleCard(it.providerName, it.title, it.url, it.posterUrl, it.year, it.plot, it.mediaType)
                        })
                    }
                }
            }
        }
        addNotice("Loading catalogue collections from installed providers…")
    }

    private fun showDiscover() {
        currentTab = "Discover"
        content.removeAllViews()
        heading("Discover", "Explore categories and available sources")
        providerTargets().forEach { provider ->
            val card = panel()
            card.addView(label(provider, 17, Color.WHITE, true))
            card.addView(label("Browse homepage collections from this provider", 12, MUTED))
            card.addView(action("Explore provider") { selectedProvider = provider; showHome() })
            content.addView(card)
        }
        if (providers.isEmpty()) showEmpty("No sources available", "Install providers from Extensions.")
        content.addView(action("Manage Extensions & Repositories") {
            startActivity(Intent(this, ExtensionsActivity::class.java))
        })
    }

    private fun showSearchLanding() {
        currentTab = "Search"
        content.removeAllViews()
        heading("Search", "Find movies, shows and anime across providers")
        content.addView(label("Choose a provider above, enter a title, then tap Search.", 13, MUTED))
        content.addView(action("Search all providers") { selectedProvider = ALL_PROVIDERS; runSearch() })
        content.addView(action("Search selected provider") { runSearch() })
    }

    private fun runSearch() {
        val query = search.text.toString().trim()
        if (query.isBlank()) { search.error = "Enter a title to search"; return }
        currentTab = "Search"
        content.removeAllViews()
        heading("Results", "Search: " + query)
        val request = ++generation
        val targets = providerTargets()
        if (targets.isEmpty()) { showEmpty("No providers installed", "Install a provider to search."); return }
        targets.forEach { provider ->
            worker.execute {
                val result = runSuspendResult { ExtensionRuntime.search(provider, query) }
                runOnUiThread {
                    if (isFinishing || request != generation || currentTab != "Search") return@runOnUiThread
                    result.fold(
                        onSuccess = { list ->
                            if (list.isNotEmpty()) addSection(provider + " · " + list.size + " results", list.map {
                                TitleCard(it.providerName, it.title, it.url, it.posterUrl, it.year, it.plot, it.mediaType)
                            })
                        },
                        onFailure = { addNotice(provider + ": " + (it.message ?: "Search failed")) }
                    )
                }
            }
        }
        addNotice("Searching installed providers…")
    }

    private fun addSection(name: String, items: List<TitleCard>) {
        if (items.isEmpty()) return
        val titleRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        titleRow.addView(label(name, 17, Color.WHITE, true), LinearLayout.LayoutParams(0, dp(42), 1f))
        content.addView(titleRow)
        val rail = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        items.forEach { item ->
            row.addView(posterCard(item), LinearLayout.LayoutParams(dp(142), dp(246)).apply { rightMargin = dp(10) })
        }
        rail.addView(row)
        content.addView(rail)
    }

    private fun posterCard(item: TitleCard): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(SURFACE, 12)
            clipToOutline = true
            isClickable = true
            isFocusable = true
            setOnClickListener { openDetails(item) }
        }
        val poster = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF263244.toInt())
            contentDescription = item.title
        }
        if (!item.poster.isNullOrBlank()) poster.load(item.poster)
        card.addView(poster, LinearLayout.LayoutParams(-1, dp(184)))
        card.addView(label(item.title, 12, Color.WHITE, true).apply { maxLines = 2 })
        card.addView(label(item.year ?: item.provider, 10, MUTED).apply { maxLines = 1 })
        card.setPadding(dp(5), dp(5), dp(5), dp(6))
        return card
    }

    private fun openDetails(item: TitleCard) {
        currentTab = "Details"
        content.removeAllViews()
        val hero = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(SURFACE)
            contentDescription = item.title
        }
        if (!item.poster.isNullOrBlank()) hero.load(item.poster)
        content.addView(hero, LinearLayout.LayoutParams(-1, dp(230)))
        heading(item.title, listOfNotNull(item.year, item.provider, item.type).joinToString(" • "))
        item.plot?.takeIf { it.isNotBlank() }?.let { content.addView(label(it, 13, MUTED)) }
        content.addView(action("▶  Play / Find sources") { resolveMovie(item) })
        content.addView(action("♡  Add to favourites") { saveFavourite(item) })
        content.addView(action("← Back to browse") { showHome() })
        addNotice("Loading seasons and episodes…")
        worker.execute {
            val episodes = runSuspendResult { ExtensionRuntime.loadSeriesEpisodes(item.provider, item.url) }
            runOnUiThread {
                if (isFinishing || currentTab != "Details") return@runOnUiThread
                val list = episodes.getOrNull().orEmpty()
                if (list.isNotEmpty()) {
                    heading("Episodes", list.size.toString() + " episodes")
                    list.forEach { episode ->
                        val row = panel()
                        row.addView(label("S" + (episode.season ?: "?") + " · E" + (episode.episode ?: "?") + "  " + episode.name, 14, Color.WHITE, true))
                        episode.description?.takeIf { it.isNotBlank() }?.let { row.addView(label(it, 11, MUTED)) }
                        row.addView(action("Play episode") { resolveEpisode(item.title, item.provider, episode) })
                        content.addView(row)
                    }
                }
            }
        }
    }

    private fun resolveMovie(item: TitleCard) {
        showMessage("Finding playable sources for " + item.title + "…")
        worker.execute { showStreams(item.title, runSuspendResult { ExtensionRuntime.resolve(item.provider, item.url) }) }
    }

    private fun resolveEpisode(title: String, provider: String, episode: ExtensionRuntime.SeriesEpisode) {
        showMessage("Finding sources for " + episode.name + "…")
        worker.execute { showStreams(title + " · " + episode.name, runSuspendResult { ExtensionRuntime.resolveEpisode(provider, episode.data) }) }
    }

    private fun showStreams(title: String, result: Result<List<ExtensionRuntime.ResolvedStream>>) {
        runOnUiThread {
            result.fold(
                onSuccess = { streams ->
                    if (streams.isEmpty()) { showMessage("No playable sources found."); return@fold }
                    val labels = streams.map { it.sourceName + "  •  " + (it.quality?.toString() ?: "Auto") }.toTypedArray()
                    android.app.AlertDialog.Builder(this).setTitle("Choose source · " + title)
                        .setItems(labels) { _, index -> playInUltimatePlayer(title, streams[index]) }
                        .setNegativeButton("Cancel", null).show()
                },
                onFailure = { showMessage("Could not load sources: " + (it.message ?: "Unknown error")) }
            )
        }
    }

    private fun playInUltimatePlayer(title: String, stream: ExtensionRuntime.ResolvedStream) {
        val headers = JSONObject()
        stream.headers.forEach { (key, value) -> headers.put(key, value) }
        stream.referer?.let { headers.put("Referer", it) }
        val drm = JSONObject()
        stream.drmUuid?.takeIf { it.isNotBlank() }?.let { drm.put("uuid", it) }
        stream.drmLicenseUrl?.takeIf { it.isNotBlank() }?.let { drm.put("licenseUrl", it) }
        stream.drmKid?.takeIf { it.isNotBlank() }?.let { drm.put("kid", it) }
        stream.drmKey?.takeIf { it.isNotBlank() }?.let { drm.put("key", it) }
        stream.drmKeyType?.takeIf { it.isNotBlank() }?.let { drm.put("kty", it) }
        val drmParameters = JSONObject()
        stream.drmKeyRequestParameters.forEach { (key, value) -> drmParameters.put(key, value) }
        if (drmParameters.length() > 0) drm.put("keyRequestParameters", drmParameters)
        val subtitles = org.json.JSONArray()
        stream.subtitles.forEach { sub ->
            val obj = JSONObject().put("url", sub.url).put("language", sub.language)
            if (sub.headers.isNotEmpty()) {
                val subHeaders = JSONObject()
                sub.headers.forEach { (key, value) -> subHeaders.put(key, value) }
                obj.put("headers", subHeaders)
            }
            subtitles.put(obj)
        }
        startActivity(Intent(this, MainActivity::class.java).apply {
            action = "com.manutech.universalstreamplayer.PLAY_CLOUDSTREAM"
            putExtra("media_url", stream.url)
            putExtra("media_headers", headers.toString())
            putExtra("media_title", title)
            if (drm.has("uuid")) putExtra("universal_player_drm", drm.toString())
            if (subtitles.length() > 0) putExtra("media_subtitles", subtitles.toString())
            stream.referer?.let { putExtra("media_referer", it) }
            stream.headers["User-Agent"]?.let { putExtra("media_user_agent", it) }
            stream.headers["Cookie"]?.let { putExtra("media_cookie", it) }
        })
        val history = prefs.getString("history", "").orEmpty().lines().filter { it.isNotBlank() }.toMutableList()
        history.remove(title)
        history.add(0, title)
        prefs.edit().putString("history", history.take(30).joinToString("\n")).apply()
    }

    private fun showLibrary() {
        currentTab = "Library"
        content.removeAllViews()
        heading("Your Library", "Saved favourites and recent activity")
        val favourites = prefs.getStringSet("favourites", emptySet()).orEmpty().toList().sorted()
        heading("Favourites", favourites.size.toString() + " saved titles")
        if (favourites.isEmpty()) addNotice("Your favourite titles will appear here.")
        favourites.forEach { title -> content.addView(panel().apply { addView(label(title, 14, Color.WHITE, true)) }) }
        heading("Watch history", "Recently opened titles")
        val history = prefs.getString("history", "").orEmpty().lines().filter { it.isNotBlank() }.take(30)
        if (history.isEmpty()) addNotice("Your watch history is empty.")
        history.forEach { addNotice(it) }
        addNotice("Provider downloads are not available in this custom interface yet.")
    }

    private fun saveFavourite(item: TitleCard) {
        val saved = prefs.getStringSet("favourites", emptySet()).orEmpty().toMutableSet()
        saved.add(item.title)
        prefs.edit().putStringSet("favourites", saved).apply()
        Toast.makeText(this, "Added to favourites", Toast.LENGTH_SHORT).show()
    }

    private fun showSettings() {
        currentTab = "Settings"
        content.removeAllViews()
        heading("Settings", "CloudStream experience")
        content.addView(panel().apply {
            addView(label("Provider", 15, Color.WHITE, true))
            addView(label("Current source: " + selectedProvider, 12, MUTED))
            addView(action("Manage Extensions & Repositories") {
                startActivity(Intent(this@CloudStreamActivity, ExtensionsActivity::class.java))
            })
        })
        content.addView(panel().apply {
            addView(label("Playback", 15, Color.WHITE, true))
            addView(label("Streams open in Ultimate Player's built-in Media3 player.", 12, MUTED))
            addView(action("Open player settings") {
                startActivity(Intent(this@CloudStreamActivity, PlayerSettingsActivity::class.java))
            })
        })
        content.addView(action("Reload providers") { loadProviders() })
        content.addView(action("Return to Ultimate Player") { finish() })
    }

    private fun providerTargets(): List<String> =
        if (selectedProvider == ALL_PROVIDERS) providers else listOf(selectedProvider).filter { it in providers }

    private fun showEmpty(title: String, detail: String) {
        content.removeAllViews()
        heading(title, detail)
        content.addView(action("Open Extensions") { startActivity(Intent(this, ExtensionsActivity::class.java)) })
    }

    private fun showMessage(message: String) {
        runOnUiThread {
            content.removeAllViews()
            heading("CloudStream", message)
            content.addView(ProgressBar(this).apply { isIndeterminate = true })
        }
    }

    private fun heading(title: String, subtitle: String = "") {
        content.addView(label(title, 22, Color.WHITE, true))
        if (subtitle.isNotBlank()) content.addView(label(subtitle, 12, MUTED).apply {
            setPadding(0, dp(3), 0, dp(10))
        })
    }

    private fun addNotice(message: String) {
        content.addView(label(message, 12, MUTED).apply { setPadding(dp(3), dp(7), dp(3), dp(7)) })
    }

    private fun panel() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(SURFACE, 12)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
    }

    private fun label(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(3), dp(4), dp(3), dp(4))
    }

    private fun action(value: String, click: () -> Unit) = Button(this).apply {
        text = value
        textSize = 11f
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = rounded(PURPLE, 10)
        setOnClickListener { click() }
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun navLabel(tab: String) = when (tab) {
        "Home" -> "⌂\nHome"
        "Discover" -> "◇\nDiscover"
        "Search" -> "⌕\nSearch"
        "Library" -> "♡\nLibrary"
        else -> "⚙\nSettings"
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun <T> runSuspendResult(block: suspend () -> T): Result<T> {
        val latch = CountDownLatch(1)
        var outcome: Result<T>? = null
        block.startCoroutine(object : Continuation<T> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<T>) { outcome = result; latch.countDown() }
        })
        if (!latch.await(55, TimeUnit.SECONDS)) return Result.failure(IllegalStateException("Provider request timed out."))
        return outcome ?: Result.failure(IllegalStateException("Provider returned no result."))
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val ALL_PROVIDERS = "All Providers"
        private const val BG = 0xFF101722.toInt()
        private const val SURFACE = 0xFF1C2634.toInt()
        private const val PURPLE = 0xFF5B2676.toInt()
        private const val GOLD = 0xFFD6A84B.toInt()
        private const val MUTED = 0xFFB8C0CC.toInt()
    }
}
