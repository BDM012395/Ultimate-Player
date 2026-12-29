package com.manutech.universalstreamplayer

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.setPadding
import com.manutech.universalstreamplayer.extensions.ExtensionRuntime
import org.json.JSONObject
import java.util.concurrent.Executors
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/**
 * CloudStream is a second page inside Ultimate Player, not a second application.
 * It uses the installed CloudStream-compatible provider runtime and hands playback
 * back to MainActivity so Media3 remains the only player.
 */
class CloudStreamActivity : AppCompatActivity() {
    private val worker = Executors.newFixedThreadPool(3)
    private lateinit var root: LinearLayout
    private lateinit var providerSpinner: Spinner
    private lateinit var searchInput: EditText
    private lateinit var results: LinearLayout
    private var providers: List<String> = emptyList()
    private var selectedProvider = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF101722.toInt()
        window.navigationBarColor = 0xFF101722.toInt()
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14))
            setBackgroundColor(0xFF101722.toInt())
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(label("CLOUDSTREAM", 22, 0xFFD6A84B.toInt(), true), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(action("HOME") { finish() }, LinearLayout.LayoutParams(-2, dp(42)))
        root.addView(header)
        root.addView(label("Ultimate Player के अंदर CloudStream • Playback: Ultimate Player Media3", 12, 0xFFB8C0CC.toInt()))
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabs.addView(action("Browse") { showBrowse() }, LinearLayout.LayoutParams(0, dp(44), 1f))
        tabs.addView(action("Search") { searchInput.requestFocus() }, LinearLayout.LayoutParams(0, dp(44), 1f))
        tabs.addView(action("Providers") { showProviders() }, LinearLayout.LayoutParams(0, dp(44), 1f))
        tabs.addView(action("Repositories") { startActivity(Intent(this@CloudStreamActivity, ExtensionsActivity::class.java)) }, LinearLayout.LayoutParams(0, dp(44), 1f))
        root.addView(tabs)
        providerSpinner = Spinner(this)
        root.addView(providerSpinner, LinearLayout.LayoutParams(-1, dp(48)))
        val searchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        searchInput = EditText(this).apply {
            hint = "Search movies, series and shows"
            setSingleLine(true)
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9EADBF.toInt())
            setPadding(dp(10))
        }
        searchRow.addView(searchInput, LinearLayout.LayoutParams(0, dp(50), 1f))
        searchRow.addView(action("GO") { search() }, LinearLayout.LayoutParams(dp(72), dp(46)))
        root.addView(searchRow)
        root.addView(action("Manage Extensions & Repositories") {
            startActivity(Intent(this, ExtensionsActivity::class.java))
        })
        val scroll = ScrollView(this)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(results)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        loadProviders()
    }

    private fun loadProviders() {
        status("Checking installed providers…")
        providerSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("Loading providers…")
        )
        providerSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val choices = listOf("All Providers") + providers
                if (position < choices.size) {
                    selectedProvider = choices[position]
                    if (providers.isNotEmpty()) showBrowse()
                }
            }
        }

        worker.execute {
            val outcome = runCatching {
                ExtensionRuntime.loadInstalled(applicationContext) {
                    // Publish each provider as soon as its extension has registered.
                    val currentNames = ExtensionRuntime.providerNames()
                    runOnUiThread {
                        if (!isFinishing) publishProviders(currentNames, loading = true)
                    }
                }
                ExtensionRuntime.providerNames()
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                val finalNames = outcome.getOrDefault(ExtensionRuntime.providerNames())
                publishProviders(finalNames, loading = false)
                if (finalNames.isEmpty()) {
                    status("No provider could be loaded. Open Repositories to check or install providers.")
                } else if (selectedProvider == "All Providers") {
                    showBrowse()
                }
            }
        }
    }

    private fun publishProviders(names: List<String>, loading: Boolean) {
        val previousSelection = selectedProvider
        providers = names.distinct().sorted()
        val choices = listOf("All Providers") + providers
        providerSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, choices)
        selectedProvider = if (previousSelection in choices) previousSelection else "All Providers"
        providerSpinner.setSelection(choices.indexOf(selectedProvider).coerceAtLeast(0))
        results.removeAllViews()
        if (providers.isNotEmpty()) {
            results.addView(label("Installed providers (${providers.size})", 16, 0xFFD6A84B.toInt(), true))
            providers.forEach { name ->
                results.addView(label("✓  $name", 14, 0xFFFFFFFF.toInt()))
            }
        } else {
            results.addView(label(if (loading) "Waiting for the first provider…" else "No provider loaded.", 13, 0xFFB8C0CC.toInt()))
        }
        if (loading && providers.isNotEmpty()) {
            results.addView(label("Loading remaining providers…", 12, 0xFFB8C0CC.toInt()))
        }
    }

    private fun showBrowse() {
        results.removeAllViews()
        val targets = if (selectedProvider == "All Providers") providers else listOf(selectedProvider)
        if (targets.isEmpty()) { status("No providers available."); return }
        status("Loading CloudStream home categories…")
        targets.forEach { provider ->
            worker.execute {
                val sections = runCatching {
                    val found = mutableListOf<ExtensionRuntime.HomePageSection>()
                    ExtensionRuntime.getMainPageProgressive(provider, 1) { found.add(it) }
                    found
                }
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    val values = sections.getOrDefault(emptyList())
                    if (values.isEmpty()) {
                        results.addView(label("$provider: No homepage categories provided.", 13, 0xFFB8C0CC.toInt()))
                    } else values.forEach { section -> addSection(section) }
                }
            }
        }
    }

    private fun addSection(section: ExtensionRuntime.HomePageSection) {
        val heading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(label(section.name, 17, 0xFFD6A84B.toInt(), true), LinearLayout.LayoutParams(0, dp(44), 1f))
        heading.addView(action("MORE") { showGrid(section) })
        results.addView(heading)
        val row = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val cards = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        section.items.forEach { item -> cards.addView(itemCard(item, item.horizontalImages), LinearLayout.LayoutParams(dp(132), -2).apply { marginEnd = dp(8) }) }
        row.addView(cards)
        results.addView(row)
    }

    private fun showGrid(section: ExtensionRuntime.HomePageSection) {
        val dialogContent = ScrollView(this)
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12)) }
        section.items.forEach { grid.addView(itemCard(it, false), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }) }
        dialogContent.addView(grid)
        AlertDialog.Builder(this).setTitle(section.name).setView(dialogContent).setPositiveButton("Close", null).show()
    }

    private fun itemCard(item: ExtensionRuntime.HomePageItem, wide: Boolean): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8))
            setBackgroundColor(0xFF1C2634.toInt())
            isClickable = true
            isFocusable = true
        }
        card.addView(label(item.title, 14, 0xFFFFFFFF.toInt(), true))
        item.year?.let { card.addView(label(it, 11, 0xFFB8C0CC.toInt())) }
        item.plot?.takeIf { it.isNotBlank() }?.let { card.addView(label(it, 11, 0xFFB8C0CC.toInt())) }
        card.setOnClickListener { openTitle(item.providerName, item.title, item.url) }
        return card
    }

    private fun search() {
        val query = searchInput.text.toString().trim()
        if (query.isBlank()) { searchInput.error = "Enter a search term"; return }
        results.removeAllViews()
        val targets = if (selectedProvider == "All Providers") providers else listOf(selectedProvider)
        targets.forEach { provider ->
            worker.execute {
                val found = runSuspendResult { ExtensionRuntime.search(provider, query) }
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    found.fold(
                        onSuccess = { list ->
                            results.addView(label("$provider · ${list.size} results", 16, 0xFFD6A84B.toInt(), true))
                            list.forEach { item ->
                                val row = action("${item.title}${item.year?.let { " • $it" } ?: ""}") {
                                    openTitle(item.providerName, item.title, item.url)
                                }
                                results.addView(row)
                            }
                        },
                        onFailure = { results.addView(label("$provider: ${it.message ?: "Search failed"}", 12, 0xFFFFB6B6.toInt())) }
                    )
                }
            }
        }
    }

    private fun openTitle(provider: String, title: String, url: String) {
        status("Loading $title…")
        worker.execute {
            val episodes = runSuspendResult { ExtensionRuntime.loadSeriesEpisodes(provider, url) }
            if (episodes.isSuccess && episodes.getOrNull().orEmpty().isNotEmpty()) {
                runOnUiThread {
                    val options = episodes.getOrThrow().map { ep ->
                        "${ep.season?.let { "S$it " } ?: ""}${ep.episode?.let { "E$it " } ?: ""}${ep.name}"
                    }.toTypedArray()
                    AlertDialog.Builder(this).setTitle(title).setItems(options) { _, index ->
                        resolveEpisode(provider, episodes.getOrThrow()[index])
                    }.setNegativeButton("Cancel", null).show()
                }
            } else resolveMovie(provider, title, url)
        }
    }

    private fun resolveMovie(provider: String, title: String, url: String) {
        worker.execute {
            val streams = runSuspendResult { ExtensionRuntime.resolve(provider, url) }
            showStreams(title, streams)
        }
    }

    private fun resolveEpisode(provider: String, episode: ExtensionRuntime.SeriesEpisode) {
        worker.execute {
            val streams = runSuspendResult { ExtensionRuntime.resolveEpisode(provider, episode.data) }
            showStreams(episode.name, streams)
        }
    }

    private fun showStreams(title: String, streams: Result<List<ExtensionRuntime.ResolvedStream>>) {
        runOnUiThread {
            streams.fold(
                onSuccess = { list ->
                    if (list.isEmpty()) { status("No playable streams found."); return@fold }
                    val options = list.map { "${it.sourceName} • ${it.quality?.let { q -> "$q" } ?: "Auto"}" }.toTypedArray()
                    AlertDialog.Builder(this).setTitle("Play $title").setItems(options) { _, index ->
                        playInUltimatePlayer(title, list[index])
                    }.setNegativeButton("Cancel", null).show()
                },
                onFailure = { status("Could not resolve stream: ${it.message ?: "Unknown error"}") }
            )
        }
    }

    private fun playInUltimatePlayer(title: String, stream: ExtensionRuntime.ResolvedStream) {
        val headers = JSONObject()
        stream.headers.forEach { (key, value) -> headers.put(key, value) }
        stream.referer?.let { headers.put("Referer", it) }

        // Preserve the provider's authorized playback metadata when handing off to
        // the existing Media3 player. Do not attempt to derive or bypass DRM keys.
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
        stream.subtitles.forEach { subtitle ->
            val item = JSONObject()
                .put("url", subtitle.url)
                .put("language", subtitle.language)
            if (subtitle.headers.isNotEmpty()) {
                val subtitleHeaders = JSONObject()
                subtitle.headers.forEach { (key, value) -> subtitleHeaders.put(key, value) }
                item.put("headers", subtitleHeaders)
            }
            subtitles.put(item)
        }

        val intent = Intent(this, MainActivity::class.java).apply {
            action = "com.manutech.universalstreamplayer.PLAY_CLOUDSTREAM"
            putExtra("media_url", stream.url)
            putExtra("media_headers", headers.toString())
            putExtra("media_title", title)
            if (drm.has("uuid")) putExtra("universal_player_drm", drm.toString())
            if (subtitles.length() > 0) putExtra("media_subtitles", subtitles.toString())
            stream.referer?.let { putExtra("media_referer", it) }
            stream.headers["User-Agent"]?.let { putExtra("media_user_agent", it) }
            stream.headers["Cookie"]?.let { putExtra("media_cookie", it) }
        }
        startActivity(intent)
    }

    private fun showProviders() {
        val message = if (providers.isEmpty()) "No providers are installed." else providers.joinToString("\n")
        AlertDialog.Builder(this).setTitle("Installed CloudStream Providers").setMessage(message)
            .setPositiveButton("Manage") { _, _ -> startActivity(Intent(this, ExtensionsActivity::class.java)) }
            .setNegativeButton("Close", null).show()
    }

    private fun status(message: String) {
        results.removeAllViews()
        results.addView(label(message, 13, 0xFFB8C0CC.toInt()))
    }

    private fun label(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color); setPadding(dp(6))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun action(value: String, click: () -> Unit) = Button(this).apply {
        text = value; isAllCaps = false; textSize = 11f
        setTextColor(0xFFFFFFFF.toInt()); setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF5B2676.toInt()))
        setOnClickListener { click() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun <T> runSuspendResult(block: suspend () -> T): Result<T> {
        val lock = java.util.concurrent.CountDownLatch(1)
        var outcome: Result<T>? = null
        block.startCoroutine(object : Continuation<T> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<T>) { outcome = result; lock.countDown() }
        })
        if (!lock.await(55, java.util.concurrent.TimeUnit.SECONDS)) return Result.failure(IllegalStateException("Provider request timed out."))
        return outcome ?: Result.failure(IllegalStateException("Provider returned no result."))
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}
