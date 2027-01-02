// Build trigger: compile the repaired 1.10.63 IPTV external-share return flow.
package com.manutech.universalstreamplayer

import android.net.Uri
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Rect
import android.os.Bundle
import android.app.Dialog
import android.app.PictureInPictureParams
import android.app.PendingIntent
import android.app.RemoteAction
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import android.content.pm.ActivityInfo
import android.view.View
import android.view.ViewGroup
import android.view.ScaleGestureDetector
import android.view.WindowManager
import android.text.InputType
import android.provider.OpenableColumns
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject
import android.widget.*
import coil.load
import coil.request.CachePolicy
import coil.request.ImageRequest
import okhttp3.Headers
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.manutech.universalstreamplayer.extensions.ExtensionAutoUpdateWorker
import com.manutech.universalstreamplayer.extensions.ExtensionRuntime
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.exoplayer.drm.HttpMediaDrmCallback
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.ui.PlayerView
import java.util.UUID
import java.net.HttpURLConnection
import java.net.URL
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import android.util.Base64

@UnstableApi
class MainActivity : AppCompatActivity() {
    private lateinit var pv: PlayerView
    private lateinit var url: EditText
    private lateinit var status: TextView
    private lateinit var rootContent: LinearLayout
    private lateinit var rootFrame: FrameLayout
    private lateinit var rootScroll: ScrollView
    private lateinit var playerContainer: FrameLayout
    private var manualActionBar: LinearLayout? = null
    private var isFullscreen = false
    private var pipRequestInProgress = false
    private val pipVisibilityState = LinkedHashMap<View, Int>()
    private val pipSizeState = LinkedHashMap<View, Pair<Int, Int>>()
    private var pipRootContentPadding: IntArray? = null
    private var player: ExoPlayer? = null
    @Volatile private var manualRecordingActive = false
    private val recordingNotificationId = 73014
    private val recordingNotificationChannel = "ultimate_player_recording"
    @Volatile private var manualRecordingConnection: HttpURLConnection? = null
    private var manualRecordingThread: Thread? = null
    @Volatile private var playbackRequestGeneration = 0
    private var currentPlaybackUri: Uri? = null
    private var currentPlaybackHeaders: Map<String, String> = emptyMap()
    private var currentPlaybackMime: String? = null
    private var currentPlaybackDrmPackage: JSONObject? = null
    private var currentPlaybackClearKey: String? = null
    private val channels = mutableListOf<Pair<String,String>>()
    private var drmUuid: UUID? = null
    private var licenseUrl: String? = null
    private var currentSpeed = 1.0f
    private var backgroundAudioOnly = false
    private var playerControlsLocked = false
    private var preAudioOnlySurfaceVisibility = View.VISIBLE
    private var currentResizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    private var savedRootContentPadding: IntArray? = null
    private var savedRootScrollPadding: IntArray? = null
    private var fullscreenOriginalParent: android.view.ViewGroup? = null
    private var fullscreenOriginalIndex: Int = -1
    private var fullscreenOriginalLayoutParams: android.view.ViewGroup.LayoutParams? = null
    private var fullscreenOriginalResizeMode: Int? = null
    private var videoZoom = 1f
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private var gestureStartVolume = 0
    private var gestureStartBrightness = 0.5f
    private var activeVerticalGesture = false
    private var gestureIndicator: LinearLayout? = null
    private var gestureIndicatorValue: TextView? = null
    private var gestureIndicatorBar: ProgressBar? = null
    private val gestureUiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val hideGestureIndicator = Runnable { gestureIndicator?.visibility = View.GONE }
    private lateinit var zoomDetector: ScaleGestureDetector

    private data class LibraryEntry(val title: String, val uri: String, val category: String, val isPlaylist: Boolean = false, val logo: String = "", val language: String = "Other", val source: String = "user", val seriesName: String = "", val seasonName: String = "", val episodeNumber: Int = 0)
    private val libraryEntries = mutableListOf<LibraryEntry>()
    private val iptvLogoCache = object : android.util.LruCache<String, android.graphics.Bitmap>(4 * 1024) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int = value.byteCount / 1024
    }
    private val iptvLogoLoads = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val iptvLogoExecutor = java.util.concurrent.ThreadPoolExecutor(
        4, 4, 30L, java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.LinkedBlockingQueue(160)
    ) { task -> Thread(task, "iptv-logo-loader").apply { isDaemon = true } }
    private val libraryPrefs by lazy { getSharedPreferences("nova_local_library", MODE_PRIVATE) }
    // Independent pools prevent a slow homepage provider from starving title search.
    private val homeSearchExecutor = Executors.newFixedThreadPool(4) { task -> Thread(task, "home-provider-search").apply { isDaemon = true } }
    private val homeFeedExecutor = Executors.newFixedThreadPool(5) { task -> Thread(task, "home-provider-feed").apply { isDaemon = true } }
    private val homeProviderExecutor = Executors.newSingleThreadExecutor { task -> Thread(task, "home-provider-discovery").apply { isDaemon = true } }
    @Volatile private var homeSearchGeneration = 0
    @Volatile private var homeProviderNames: List<String> = emptyList()
    private val homeProviderPrefs by lazy { getSharedPreferences("home_provider_selection", MODE_PRIVATE) }

    private val playlistPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { importPlaylist(it) }
    }
    private val mediaPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { importMedia(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val extensionUpdateConstraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .build()
        val extensionUpdateRequest = PeriodicWorkRequestBuilder<ExtensionAutoUpdateWorker>(12, TimeUnit.HOURS)
            .setConstraints(extensionUpdateConstraints)
            .build()
        WorkManager.getInstance(applicationContext).enqueueUniquePeriodicWork(
            ExtensionAutoUpdateWorker.WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, extensionUpdateRequest
        )
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 73014)
        }
        setContentView(R.layout.activity_main)
        applyDivineTheme()
        rootFrame = findViewById(R.id.root_frame)
        rootContent = findViewById(R.id.root_content)
        showBrandSplash()
        rootScroll = findViewById(R.id.root_scroll)
        // Reserve a true non-interactive safe area above Android Back/Home navigation.
        // Keep the final home-screen controls scrollable but never underneath system buttons.
        rootScroll.clipToPadding = false
        val bottomNavigation = findViewById<LinearLayout>(R.id.bottom_navigation)
        val baseBottomNavigationHeight = (68 * resources.displayMetrics.density).toInt()
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(rootScroll) { view, insets ->
            if (isFullscreen) {
                view.setPadding(0, 0, 0, 0)
            } else {
                // Keep the app's tab buttons completely above Android's system
                // Back/Home/Recents area. The extra inset is reserved as empty
                // padding inside the bar, not as part of any tab's hit target.
                val navBottom = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom
                val safeBottom = navBottom + (32 * resources.displayMetrics.density).toInt()
                view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, safeBottom)

                val navParams = bottomNavigation.layoutParams
                val requiredNavHeight = baseBottomNavigationHeight + navBottom
                if (navParams.height != requiredNavHeight) {
                    navParams.height = requiredNavHeight
                    bottomNavigation.layoutParams = navParams
                }
                bottomNavigation.setPadding(
                    bottomNavigation.paddingLeft,
                    bottomNavigation.paddingTop,
                    bottomNavigation.paddingRight,
                    navBottom
                )

                val scrollParams = view.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                if (scrollParams != null && scrollParams.bottomMargin != requiredNavHeight) {
                    scrollParams.bottomMargin = requiredNavHeight
                    view.layoutParams = scrollParams
                }
            }
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(rootScroll)
        playerContainer = findViewById(R.id.player_container)
        pv = findViewById(R.id.player_view)
        installManualActionBar()
        manualActionBar?.visibility = View.GONE
        applySavedPlayerLanguageDefaults()
        // Let the first Home frame render before loading optional third-party providers.
        rootScroll.postDelayed({
            if (!isFinishing && !isDestroyed) {
                Thread({
                    runCatching { com.manutech.universalstreamplayer.extensions.ExtensionRuntime.loadInstalled(this@MainActivity) }
                        .onFailure { android.util.Log.e("UltimateExtensions", "Installed provider loading failed", it) }
                }, "ultimate-provider-startup").apply { isDaemon = true }.start()
            }
        }, 450L)
        pv.controllerShowTimeoutMs = 2500
        pv.setControllerHideOnTouch(true)
        pv.setControllerAutoShow(false)
        installGestureIndicator()
        url = findViewById(R.id.url_input)
        status = findViewById(R.id.status_text)
        installHomeSearch()
        zoomDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (!isFullscreen || isInPictureInPictureMode) return false
                videoZoom = (videoZoom * detector.scaleFactor).coerceIn(1f, 4f)
                playerContainer.scaleX = videoZoom
                playerContainer.scaleY = videoZoom
                return true
            }
        })
        val playerTapDetector = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: android.view.MotionEvent): Boolean = true
            override fun onSingleTapConfirmed(event: android.view.MotionEvent): Boolean {
                if (playerControlsLocked) return true
                if (pv.isControllerFullyVisible) pv.hideController() else pv.showController()
                return true
            }
            override fun onDoubleTap(event: android.view.MotionEvent): Boolean {
                if (!playerControlsLocked) {
                    if (player?.isPlaying == true) player?.pause() else player?.play()
                }
                return true
            }
        })
        pv.setOnTouchListener { _, event ->
            if (!isFullscreen || isInPictureInPictureMode) {
                false
            } else {
                playerTapDetector.onTouchEvent(event)
                zoomDetector.onTouchEvent(event)
                val audio = getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
                val maxVolume = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        gestureStartX = event.x
                        gestureStartY = event.y
                        gestureStartVolume = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
                        val currentBrightness = window.attributes.screenBrightness
                        gestureStartBrightness = if (currentBrightness in 0.01f..1f) currentBrightness else 0.5f
                        activeVerticalGesture = false
                        true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        if (playerControlsLocked) return@setOnTouchListener true
                        val dx = event.x - gestureStartX
                        val dy = event.y - gestureStartY
                        if (kotlin.math.abs(dy) > dpGestureThreshold() && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.25f) {
                            activeVerticalGesture = true
                            val fraction = (-dy / playerContainer.height.coerceAtLeast(1).toFloat()).coerceIn(-1f, 1f)
                            if (gestureStartX < pv.width / 2f) {
                                val params = window.attributes
                                params.screenBrightness = (gestureStartBrightness + fraction).coerceIn(0.02f, 1f)
                                window.attributes = params
                                showGestureIndicator("☼", (params.screenBrightness * 100).toInt())
                            } else {
                                val newVolume = (gestureStartVolume + fraction * maxVolume).toInt().coerceIn(0, maxVolume)
                                audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, newVolume, 0)
                                showGestureIndicator("♪", newVolume * 100 / maxVolume)
                            }
                            true
                        } else activeVerticalGesture
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        val handled = activeVerticalGesture
                        activeVerticalGesture = false
                        if (handled) gestureUiHandler.postDelayed(hideGestureIndicator, 550)
                        true
                    }
                    else -> true
                }
            }
        }
        loadLocalLibrary()
        // Parse the last-known-good online catalog off the UI thread, then refresh it remotely.
        // This keeps a large cached catalog from delaying the first interactive Home frame.
        loadCachedMediaCatalogInBackground {
            if (!isFinishing && !isDestroyed) refreshRemoteMediaCatalog()
        }
        // Stream health is checked centrally against online source playlists, never against phone library entries.
        // Stop any older periodic refresh previously scheduled by an installed version.
        androidx.work.WorkManager.getInstance(applicationContext).apply {
            cancelUniqueWork("nova_iptv_periodic_refresh")
            // Stop any periodic phone-library health checker left by an older APK.
            cancelUniqueWork("universal_player_link_health_check")
        }
        findViewById<ImageButton>(R.id.home_menu_button).setOnClickListener { showAppDrawer() }
        findViewById<Button>(R.id.nav_home).setOnClickListener { navigateBrowseTab("Home") }
        findViewById<Button>(R.id.nav_live_tv).setOnClickListener { navigateBrowseTab("Live TV") }
        findViewById<Button>(R.id.nav_movies).setOnClickListener { navigateBrowseTab("Movies") }
        findViewById<Button>(R.id.nav_series).setOnClickListener { navigateBrowseTab("Series") }

        // Horizontal swipes move between the four browse destinations while vertical
        // gestures remain owned by the ScrollView.
        var swipeStartX = 0f
        var swipeStartY = 0f
        rootScroll.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    swipeStartX = event.x
                    swipeStartY = event.y
                    false
                }
                android.view.MotionEvent.ACTION_UP -> {
                    val dx = event.x - swipeStartX
                    val dy = event.y - swipeStartY
                    if (kotlin.math.abs(dx) > dp(72) && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.25f) {
                        val tabs = listOf("Home", "Live TV", "Movies", "Series")
                        val current = tabs.indexOf(activeBrowseTab).coerceAtLeast(0)
                        val next = (current + if (dx < 0) 1 else -1).coerceIn(0, tabs.lastIndex)
                        if (next != current) navigateBrowseTab(tabs[next])
                    }
                    false
                }
                else -> false
            }
        }
        handleIncomingVideoIntent(intent)
        // The app reads only the centrally verified online IPTV catalog.
        checkOnlineCatalogUpdates()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 73016) {
            if (grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) showLocalFiles()
            else Toast.makeText(this, "लोकल वीडियो दिखाने के लिए वीडियो अनुमति जरूरी है।", Toast.LENGTH_LONG).show()
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        when (intent.action) {
            ACTION_PIP_CLOSE -> {
                player?.let { exo ->
                    exo.pause()
                    exo.stop()
                    exo.clearMediaItems()
                }
                finishAndRemoveTask()
            }
            else -> handleIncomingVideoIntent(intent)
        }
    }

    // PiP app action: close the player and stop playback.
    private fun buildPipActions(): List<RemoteAction> {
        val closeIntent = android.content.Intent(this, MainActivity::class.java).apply { action = ACTION_PIP_CLOSE }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val closePending = PendingIntent.getActivity(this, 702, closeIntent, flags)
        return listOf(
            RemoteAction(Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Close", "Close player and stop playback", closePending)
        )
    }

    private fun stopPreviousPlaybackForIncomingLink() {
        synchronized(this) { playbackRequestGeneration++ }
        player?.let { exo ->
            exo.playWhenReady = false
            exo.stop()
            exo.clearMediaItems()
        }
        if (isFullscreen) exitFullscreen()
    }

    private fun parseIncomingSubtitleConfigurations(raw: String?): List<MediaItem.SubtitleConfiguration> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val subtitleUrl = item.optString("url").trim()
                    if (!subtitleUrl.startsWith("https://", true) &&
                        !subtitleUrl.startsWith("http://", true)
                    ) continue
                    val language = item.optString("language").takeIf { it.isNotBlank() } ?: "und"
                    val path = Uri.parse(subtitleUrl).path.orEmpty().lowercase()
                    val mimeType = when {
                        path.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP
                        path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
                        path.endsWith(".ttml") || path.endsWith(".xml") -> MimeTypes.APPLICATION_TTML
                        else -> MimeTypes.TEXT_VTT
                    }
                    add(
                        MediaItem.SubtitleConfiguration.Builder(Uri.parse(subtitleUrl))
                            .setMimeType(mimeType)
                            .setLanguage(language)
                            .setLabel(language)
                            .build()
                    )
                }
            }
        }.getOrElse {
            android.util.Log.w("UltimatePlayerSubtitles", "Ignoring malformed provider subtitles", it)
            emptyList()
        }
    }

    private fun handleIncomingVideoIntent(incoming: android.content.Intent?) {
        if (incoming == null) return
        if (incoming.action == "com.manutech.universalstreamplayer.BULK_SAVE_PROVIDER") {
            val provider = incoming.getStringExtra("bulk_provider").orEmpty()
            if (provider.isNotBlank()) startHomepageBulkSave(provider, "", "all")
            return
        }
        if (incoming.action == "com.manutech.universalstreamplayer.ADD_TO_CATALOG") {
            val batchText = incoming.getStringExtra("admin_catalog_batch")
            if (!batchText.isNullOrBlank()) {
                val batch = runCatching { JSONArray(batchText) }.getOrElse {
                    AlertDialog.Builder(this).setTitle("Bulk catalog handoff failed").setMessage(it.message ?: "Invalid episode batch.").setPositiveButton("OK", null).show()
                    return
                }
                importSeriesEpisodeBatch(batch, incoming.getStringExtra("admin_catalog_batch_failures").orEmpty())
                return
            }
            val prefill = runCatching { JSONObject(incoming.getStringExtra("admin_catalog_prefill") ?: "{}") }.getOrElse {
                AlertDialog.Builder(this).setTitle("Catalog handoff failed").setMessage(it.message ?: "Invalid catalog data.").setPositiveButton("OK", null).show()
                return
            }
            showCatalogAdmin(prefill)
            return
        }
        // Invalidate any slower MPD inspection started for a previous incoming intent.
        synchronized(this) { playbackRequestGeneration++ }

        val action = incoming.action
        // Older working builds handed the resolved media URL and its browser
        // request context to the player through these extras. Read them for
        // ACTION_VIEW as well as custom actions; otherwise ACTION_VIEW returns
        // early and silently drops Referer/Cookie/User-Agent.
        val explicitMediaUrl = incoming.getStringExtra("media_url")
            ?.trim()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
        val intentHeaders = linkedMapOf<String, String>()
        incoming.getStringExtra("media_user_agent")?.takeIf { it.isNotBlank() }?.let { intentHeaders["User-Agent"] = it }
        incoming.getStringExtra("media_referer")?.takeIf { it.isNotBlank() }?.let { intentHeaders["Referer"] = it }
        incoming.getStringExtra("media_cookie")?.takeIf { it.isNotBlank() }?.let { intentHeaders["Cookie"] = it }
        // Optional JSON header map supplied by compatible external media senders.
        incoming.getStringExtra("media_headers")?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching {
                val obj = JSONObject(raw)
                obj.keys().forEach { key ->
                    obj.optString(key).takeIf { it.isNotBlank() }?.let { intentHeaders[key] = it }
                }
            }.onFailure { android.util.Log.w("UniversalPlayerIntent", "Ignoring malformed media_headers", it) }
        }
        val incomingDrmInfo = parseIncomingDrmInfo(incoming.getStringExtra("universal_player_drm"))
        val incomingSubtitles = parseIncomingSubtitleConfigurations(incoming.getStringExtra("media_subtitles"))

        var sharedUri: Uri? = explicitMediaUrl?.let { Uri.parse(it) } ?: incoming.data

        // External senders are inconsistent: even ACTION_VIEW may put
        // the media URI in EXTRA_STREAM, ClipData or EXTRA_TEXT instead of data.
        // Inspect every supported carrier for VIEW and SEND actions before opening
        // the player, so the app never silently launches with an empty media target.
        @Suppress("DEPRECATION")
        val streamUri = incoming.getParcelableExtra<Uri>(android.content.Intent.EXTRA_STREAM)
        @Suppress("DEPRECATION")
        val multipleStreams = if (action == android.content.Intent.ACTION_SEND_MULTIPLE) {
            incoming.getParcelableArrayListExtra<Uri>(android.content.Intent.EXTRA_STREAM)
        } else null
        val clipUri = incoming.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        val sharedText = incoming.getCharSequenceExtra(android.content.Intent.EXTRA_TEXT)?.toString()
            ?: incoming.getStringExtra(android.content.Intent.EXTRA_TEXT)
        val textUrl = sharedText?.let { text ->
            val candidate = text.trim()
            val urlMatch = Regex("https?://[^\\s<>\\\"]+").find(candidate)?.value
            (urlMatch ?: candidate).trim().trimEnd('.', ',', ';', ')', ']')
                .takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
                ?.let { runCatching { Uri.parse(it) }.getOrNull() }
        }
        sharedUri = sharedUri ?: streamUri ?: multipleStreams?.firstOrNull() ?: clipUri ?: textUrl

        if (action == android.content.Intent.ACTION_VIEW ||
            action == android.content.Intent.ACTION_SEND ||
            action == android.content.Intent.ACTION_SEND_MULTIPLE) {
            if (sharedUri == null) {
                val detail = "An external app opened Ultimate Player but did not provide a media URL (action=$action, type=${incoming.type ?: "none"})."
                status.text = detail
                android.util.Log.e("UniversalPlayerIntent", "$detail extras=${incoming.extras?.keySet()?.joinToString() ?: "none"}")
                Toast.makeText(this, "वीडियो लिंक नहीं मिली। Share/Open with में URL भेजें।", Toast.LENGTH_LONG).show()
                setPlayerOnlyVisible(false)
                return
            }
        }

        if ((action == android.content.Intent.ACTION_VIEW ||
                action == android.content.Intent.ACTION_SEND ||
                action == android.content.Intent.ACTION_SEND_MULTIPLE) && sharedUri != null) {
            val mime = incoming.type ?: contentResolver.getType(sharedUri).orEmpty()
            val isRemoteStreamUrl = sharedUri.scheme == "http" || sharedUri.scheme == "https"
            val sharedPath = (sharedUri.path ?: sharedUri.toString().substringBefore('?'))
                .lowercase(java.util.Locale.ROOT)
            val displayName = incoming.getStringExtra("media_title")?.trim()?.takeIf { it.isNotBlank() } ?: queryDisplayName(sharedUri)
            // Restore the proven v1.10.57-v1.10.59 routing:
            // remote URLs are direct playback targets, including remote .m3u8 links.
            // Local/content playlist files are imported into the library.
            val isPlaylist = !isRemoteStreamUrl && (
                displayName.endsWith(".m3u", true) || displayName.endsWith(".m3u8", true) ||
                sharedPath.endsWith(".m3u") || sharedPath.endsWith(".m3u8") ||
                mime.contains("mpegurl", true) || mime == "text/plain"
            )
            if (isPlaylist) {
                importPlaylist(sharedUri)
                return
            }
            try {
                stopPreviousPlaybackForIncomingLink()
                keepUriPermission(sharedUri)
                url.setText(sharedUri.toString())
                // Keep external links temporary: they must never be persisted as IPTV entries.
                setPlayerOnlyVisible(true)
                isExternalPlayerOnly = true
                val effectiveMime = incoming.getStringExtra("media_mime")?.takeIf { it.isNotBlank() }
                    ?: mime.ifBlank { null }
                play(
                    sharedUri,
                    effectiveMime,
                    intentHeaders,
                    displayTitle = displayName,
                    incomingDrmInfo = incomingDrmInfo,
                    externalSubtitles = incomingSubtitles
                )
            } catch (e: Exception) {
                status.text = "File open error: ${e.message.orEmpty()}"
            }
            return
        }

        // Compatibility fallback for integrations that use a custom action
        // rather than ACTION_VIEW/SEND.
        val mediaUrl = explicitMediaUrl ?: return
        val uri = Uri.parse(mediaUrl)
        if (uri.scheme !in listOf("http", "https")) {
            status.text = "Unsupported video source."
            return
        }
        val headers = intentHeaders
        stopPreviousPlaybackForIncomingLink()
        url.setText(mediaUrl)
        setPlayerOnlyVisible(true)
        isExternalPlayerOnly = true
        play(
            uri,
            incoming.getStringExtra("media_mime")?.takeIf { it.isNotBlank() },
            headers,
            displayTitle = incoming.getStringExtra("media_title")?.takeIf { it.isNotBlank() },
            incomingDrmInfo = incomingDrmInfo,
            externalSubtitles = incomingSubtitles
        )
    }



    private fun applySavedPlayerLanguageDefaults() {
        val prefs = getSharedPreferences(PlayerSettingsActivity.PREFS, MODE_PRIVATE)
        val appLanguage = prefs.getString("app_language", "system") ?: "system"
        val tags = when (appLanguage) { "hi" -> "hi"; "en" -> "en"; else -> "" }
        val current = androidx.appcompat.app.AppCompatDelegate.getApplicationLocales().toLanguageTags()
        if (current != tags) androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
            androidx.core.os.LocaleListCompat.forLanguageTags(tags)
        )
    }

    private var activeBrowseTab: String = "Home"
    private var mediaBrowserScreen: View? = null

    private fun activeDivineTheme(): DivineTheme {
        val prefs = getSharedPreferences("ultimate_player_theme", MODE_PRIVATE)
        val id = prefs.getString("active_theme", "radha_krishna") ?: "radha_krishna"
        return divineThemes.firstOrNull { it.id == id } ?: divineThemes.first()
    }

    /**
     * Apply the selected palette to dynamically-built catalog/browser screens.
     * ImageViews (posters/artwork) and Media3 PlayerView surfaces are deliberately
     * excluded so provider artwork and video rendering remain unchanged.
     */
    private fun styleDivineScreenTree(view: View, theme: DivineTheme) {
        when (view) {
            is androidx.media3.ui.PlayerView, is ImageView -> return
            is EditText -> {
                view.setTextColor(theme.text)
                view.setHintTextColor((theme.text and 0x00FFFFFF) or 0x66000000)
                view.backgroundTintList = android.content.res.ColorStateList.valueOf(theme.accent)
            }
            is Button -> {
                view.setTextColor(theme.accent)
                view.backgroundTintList = android.content.res.ColorStateList.valueOf(theme.surface)
            }
            is TextView -> view.setTextColor(theme.text)
            is ViewGroup -> {
                // Only recolour plain colour backgrounds; preserve custom shapes,
                // gradients, selectors, and drawable artwork.
                if (view.background is android.graphics.drawable.ColorDrawable) {
                    view.setBackgroundColor(theme.background)
                }
                for (i in 0 until view.childCount) {
                    styleDivineScreenTree(view.getChildAt(i), theme)
                }
            }
        }
    }

    private fun showMediaBrowserScreen(content: View) {
        closeMediaBrowserScreen()
        rootScroll.visibility = View.GONE
        val bottomNavigation = findViewById<View>(R.id.bottom_navigation)
        val navHeight = bottomNavigation.height.takeIf { it > 0 } ?: dp(68)
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ).apply { bottomMargin = navHeight }
        val insertAt = rootFrame.indexOfChild(bottomNavigation).let { if (it < 0) rootFrame.childCount else it }
        rootFrame.addView(content, insertAt, params)
        styleDivineScreenTree(content, activeDivineTheme())
        mediaBrowserScreen = content
        content.visibility = View.VISIBLE
    }

    private fun closeMediaBrowserScreen() {
        mediaBrowserScreen?.let { screen ->
            (screen.parent as? ViewGroup)?.removeView(screen)
        }
        mediaBrowserScreen = null
        rootScroll.visibility = View.VISIBLE
    }

    private fun navigateBrowseTab(tab: String) {
        activeBrowseTab = tab
        closeMediaBrowserScreen()
        val navIds = mapOf(
            "Home" to R.id.nav_home,
            "Live TV" to R.id.nav_live_tv,
            "Movies" to R.id.nav_movies,
            "Series" to R.id.nav_series
        )
        navIds.forEach { (name, id) ->
            val theme = activeDivineTheme()
            findViewById<Button>(id)?.apply {
                setTextColor(if (name == tab) theme.accent else theme.text)
                backgroundTintList = android.content.res.ColorStateList.valueOf(theme.surface)
            }
        }
        rootScroll.animate().cancel()
        rootScroll.translationX = 0f
        rootScroll.animate().translationX(if (tab == "Home") dp(18).toFloat() else -dp(18).toFloat())
            .setDuration(110).withEndAction { rootScroll.translationX = 0f }.start()

        when (tab) {
            "Home" -> {
                rootScroll.visibility = View.VISIBLE
                rootScroll.smoothScrollTo(0, 0)
            }
            "Live TV" -> {
                rootScroll.visibility = View.GONE
                status.text = "Live TV कैटलॉग लोड हो रहा है…"
                refreshRemoteMediaCatalog {
                    status.text = "Live TV तैयार है।"
                    showRemoteMediaGrid("Live TV & Sports")
                }
            }
            "Movies" -> {
                rootScroll.visibility = View.GONE
                status.text = "Movies कैटलॉग लोड हो रहा है…"
                refreshRemoteMediaCatalog {
                    status.text = "Movies तैयार हैं।"
                    showRemoteMediaGrid("Movies")
                }
            }
            "Series" -> {
                rootScroll.visibility = View.GONE
                refreshRemoteMediaCatalog { showRemoteMediaGrid("Series") }
            }
        }
    }

    private fun showOpenUrlDialog() {
        val field = EditText(this).apply {
            hint = "https://example.com/video.m3u8"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setTextColor(0xFFF6F4FC.toInt())
            setHintTextColor(0xFF8D90A0.toInt())
        }
        AlertDialog.Builder(this)
            .setTitle("OPEN URL")
            .setMessage("वीडियो या स्ट्रीम का URL डालें।")
            .setView(field)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("PLAY") { _, _ ->
                val value = field.text.toString().trim()
                if (value.startsWith("https://", true) || value.startsWith("http://", true)) {
                    setPlayerOnlyVisible(true)
                    play(Uri.parse(value), null)
                } else {
                    Toast.makeText(this, "कृपया valid http/https URL डालें।", Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    private fun showAppDrawer() {
        val drawer = Dialog(this)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(14), dp(18))
            setBackgroundColor(0xFF171820.toInt())
        }
        fun item(label: String, detail: String? = null, action: () -> Unit) {
            val block = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(14), dp(12), dp(14))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xFF22242D.toInt())
                    cornerRadius = dp(14).toFloat()
                    setStroke(dp(1), 0x223F4150)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener { drawer.dismiss(); action() }
            }
            block.addView(TextView(this).apply {
                text = label
                textSize = 15f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(0xFFF6F4FC.toInt())
            })
            if (detail != null) block.addView(TextView(this).apply {
                text = detail
                textSize = 11f
                setTextColor(0xFF9DA0AE.toInt())
                setPadding(0, dp(4), 0, 0)
            })
            panel.addView(block, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        panel.addView(TextView(this).apply {
            text = "ULTIMATE PLAYER"
            textSize = 21f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = 0.04f
            setTextColor(0xFFB4A7FF.toInt())
            setPadding(dp(12), dp(4), 0, dp(18))
        })
        item("⌂   Home", "Back to your entertainment library") { rootScroll.smoothScrollTo(0, 0) }
        item("▶   Open URL", "Play a direct video or stream link") { showOpenUrlDialog() }
        item("▣   Local Files", "Browse videos stored on this device") { showLocalFiles() }
        item("☷   Import Playlist", "Import an M3U / M3U8 playlist") {
            playlistPicker.launch(arrayOf("audio/x-mpegurl","application/vnd.apple.mpegurl","application/x-mpegURL","text/plain","*/*"))
        }
        item("◈   DRM Settings", "Configure authorized DRM playback") { showDrmSettings() }
        item("⚙   Settings", "Player, audio, subtitles, display and storage") {
            startActivity(android.content.Intent(this, PlayerSettingsActivity::class.java))
        }
        item("▦   Providers", "Browse available provider choices") {
            startActivity(android.content.Intent(this, ProvidersActivity::class.java))
        }
        item("Extensions & Providers", "Manage installed repositories and provider sources") {
            startActivity(android.content.Intent(this, ExtensionsActivity::class.java))
        }
        item("▤   Manage Catalog", "Add, view, edit and remove links by source") { showUnifiedCatalogManager() }
        if (getSharedPreferences("catalog_admin_settings", MODE_PRIVATE).contains("encrypted_admin_key")) {
            item("⇥   Admin Logout", "Remove saved admin access from this device") { confirmAdminLogout() }
        }
        item("⇧   Check for Updates", "Check the latest version and download the official update") { showAboutScreen() }
        item("✦   Themes", "Choose your app appearance") { showThemeChooser() }
        // Keep the drawer usable on shorter screens: all menu entries, including
        // update access, remain reachable through vertical scrolling.
        val drawerScroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(panel, android.view.ViewGroup.LayoutParams(-1, -2))
        }
        drawer.setContentView(drawerScroll)
        drawer.window?.let { window ->
            window.setBackgroundDrawableResource(android.R.color.transparent)
            window.setGravity(android.view.Gravity.START)
            window.setLayout(dp(320), android.view.WindowManager.LayoutParams.MATCH_PARENT)
        }
        drawer.show()
        drawer.window?.setBackgroundDrawableResource(android.R.color.transparent)
        drawer.window?.setLayout(dp(320), android.view.WindowManager.LayoutParams.MATCH_PARENT)
    }

    private data class DivineTheme(
        val id: String,
        val title: String,
        val subtitle: String,
        val background: Int,
        val surface: Int,
        val accent: Int,
        val text: Int
    )

    private val divineThemes = listOf(
        DivineTheme("radha_krishna", "राधा-कृष्ण युगल", "Royal Blue & Gold", 0xFF101B30.toInt(), 0xFF14233D.toInt(), 0xFFE4C27A.toInt(), 0xFFF4F0E7.toInt()),
        DivineTheme("sita_ram", "सीता-राम", "Ayodhya Saffron", 0xFF28180F.toInt(), 0xFF432719.toInt(), 0xFFFFB45C.toInt(), 0xFFFFF1DF.toInt()),
        DivineTheme("shiva", "महादेव", "Himalayan Indigo", 0xFF101B27.toInt(), 0xFF1B3042.toInt(), 0xFF83D5E8.toInt(), 0xFFEAF6FA.toInt()),
        DivineTheme("hanuman", "हनुमान जी", "Sindoor & Gold", 0xFF28120F.toInt(), 0xFF482019.toInt(), 0xFFFF9A55.toInt(), 0xFFFFF0E7.toInt()),
        DivineTheme("vishnu", "भगवान विष्णु", "Ocean Blue", 0xFF0C1D2B.toInt(), 0xFF12334A.toInt(), 0xFF75C8E8.toInt(), 0xFFEAF7FF.toInt()),
        DivineTheme("ganesh", "श्री गणेश", "Marigold", 0xFF261B0D.toInt(), 0xFF443018.toInt(), 0xFFFFC65A.toInt(), 0xFFFFF5DD.toInt()),
        DivineTheme("durga", "माता दुर्गा", "Crimson & Gold", 0xFF260F1B.toInt(), 0xFF45182B.toInt(), 0xFFFF91A8.toInt(), 0xFFFFEEF2.toInt()),
        DivineTheme("krishna", "श्री कृष्ण", "Vrindavan Peacock", 0xFF10221F.toInt(), 0xFF193B34.toInt(), 0xFF8AD8B4.toInt(), 0xFFEFFFF5.toInt())
    )

    private fun applyDivineTheme() {
        val prefs = getSharedPreferences("ultimate_player_theme", MODE_PRIVATE)
        val themeId = prefs.getString("active_theme", "radha_krishna") ?: "radha_krishna"
        val theme = divineThemes.firstOrNull { it.id == themeId } ?: divineThemes.first()
        window.statusBarColor = theme.background
        window.navigationBarColor = theme.background
        findViewById<View>(R.id.root_frame)?.setBackgroundColor(theme.background)
        findViewById<View>(R.id.root_scroll)?.setBackgroundColor(theme.background)
        findViewById<View>(R.id.root_content)?.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        findViewById<View>(R.id.bottom_navigation)?.apply {
            setBackgroundColor(theme.surface)
            elevation = dp(12).toFloat()
        }

        // Theme the stable Home chrome without touching poster ImageViews or the
        // Media3 player surface. Content artwork remains owned by its provider.
        findViewById<TextView>(R.id.header_title)?.setTextColor(theme.text)
        findViewById<TextView>(R.id.status_text)?.setTextColor(theme.accent)
        findViewById<EditText>(R.id.home_search_box)?.apply {
            setTextColor(theme.text)
            setHintTextColor((theme.text and 0x00FFFFFF) or 0x66000000)
            backgroundTintList = android.content.res.ColorStateList.valueOf(theme.accent)
        }
        findViewById<ImageButton>(R.id.home_menu_button)?.apply {
            imageTintList = android.content.res.ColorStateList.valueOf(theme.text)
            backgroundTintList = android.content.res.ColorStateList.valueOf(theme.surface)
        }
        listOf(R.id.nav_home, R.id.nav_live_tv, R.id.nav_movies, R.id.nav_series).forEach { id ->
            findViewById<Button>(id)?.let { button ->
                button.setTextColor(if (id == R.id.nav_home) theme.accent else theme.text)
                button.backgroundTintList = android.content.res.ColorStateList.valueOf(theme.surface)
            }
        }
    }

    private fun showThemeChooser() {
        val prefs = getSharedPreferences("ultimate_player_theme", MODE_PRIVATE)
        val active = prefs.getString("active_theme", "radha_krishna") ?: "radha_krishna"
        val dialog = Dialog(this)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(14))
            setBackground(android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF111820.toInt())
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), 0xFF9D7B43.toInt())
            })
        }
        panel.addView(TextView(this).apply {
            text = "DIVINE THEMES"
            textSize = 19f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setTextColor(0xFFE4C27A.toInt())
        })
        panel.addView(TextView(this).apply {
            text = "ऑफलाइन उपलब्ध भक्ति-आधारित रंग थीम चुनें"
            textSize = 12f
            setTextColor(0xFFB8C1D0.toInt())
            setPadding(0, dp(5), 0, dp(12))
        })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        divineThemes.forEach { theme ->
            val selected = active == theme.id
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(theme.surface)
                    cornerRadius = dp(14).toFloat()
                    setStroke(dp(if (selected) 2 else 1), if (selected) theme.accent else 0xFF46505C.toInt())
                }
                isClickable = true
                isFocusable = true
            }
            val swatch = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                if (theme.id == "radha_krishna") {
                    setImageResource(R.drawable.rk_background)
                    contentDescription = "Radha Krishna theme image"
                } else {
                    setImageDrawable(android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                        intArrayOf(theme.accent, theme.background, theme.surface)
                    ).apply { cornerRadius = dp(10).toFloat() })
                    contentDescription = theme.title + " colour preview"
                }
            }
            card.addView(swatch, LinearLayout.LayoutParams(dp(66), dp(54)))
            val labels = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
            }
            labels.addView(TextView(this).apply {
                text = theme.title
                textSize = 14f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(theme.text)
            })
            labels.addView(TextView(this).apply {
                text = if (selected) "✓ लागू है • " + theme.subtitle else theme.subtitle
                textSize = 11f
                setTextColor(theme.accent)
                setPadding(0, dp(3), 0, 0)
            })
            card.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            card.setOnClickListener {
                prefs.edit().putString("active_theme", theme.id).apply()
                applyDivineTheme()
                Toast.makeText(this, theme.title + " थीम लागू हो गई", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = false
            addView(list, android.view.ViewGroup.LayoutParams(-1, -2))
        }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { height = dp(430) })
        val close = Button(this).apply {
            text = "CLOSE"
            isAllCaps = true
            setTextColor(0xFFE4C27A.toInt())
            backgroundTintList = android.content.res.ColorStateList.valueOf(0xFF263A5A.toInt())
            setOnClickListener { dialog.dismiss() }
        }
        panel.addView(close, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(6) })
        dialog.setContentView(panel)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels - dp(28)).coerceAtMost(dp(440)), dp(570))
    }

    private fun showUnifiedCatalogManager() {
        val options = arrayOf(
            "＋ Add Link",
            "Local Device Links",
            "GitHub — sports.json",
            "GitHub — iptv.m3u",
            "GitHub — extra-iptv.m3u",
            "Cloudflare Admin Media Catalog"
        )
        AlertDialog.Builder(this).setTitle("MANAGE CATALOG")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showAddLinkDialog()
                    1 -> showLocalCatalogItems()
                    2 -> showGitHubCatalogItems("sports")
                    3 -> showGitHubCatalogItems("iptv")
                    4 -> showGitHubCatalogItems("extra-iptv")
                    5 -> showCatalogAdmin()
                }
            }.setNegativeButton("CLOSE", null).show()
    }

    private fun showLocalCatalogItems() {
        val entries = libraryEntries.filter { it.source == "user" }
        if (entries.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Local Device Links")
                .setMessage("इस डिवाइस पर कोई local link सेव नहीं है। Online GitHub और Cloudflare items अपने-अपने source में मैनेज होते हैं।")
                .setPositiveButton("OK", null).show()
            return
        }
        val labels = entries.map { "${it.title}  •  ${it.category}\nLOCAL DEVICE" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("LOCAL DEVICE — केवल इसी फोन पर")
            .setItems(labels) { _, index -> showLocalCatalogItemActions(entries[index]) }
            .setNegativeButton("CLOSE", null).show()
    }

    private fun showLocalCatalogItemActions(entry: LibraryEntry) {
        AlertDialog.Builder(this).setTitle(entry.title)
            .setMessage("Source: Local Device\nयह कार्रवाई केवल इस डिवाइस की लाइब्रेरी पर लागू होगी।\n\n${entry.uri}")
            .setPositiveButton("EDIT") { _, _ ->
                val titleInput = EditText(this).apply { setText(entry.title); setSingleLine(true) }
                val urlInput = EditText(this).apply { setText(entry.uri); setSingleLine(false); minLines = 2 }
                val categoryInput = EditText(this).apply { setText(entry.category); setSingleLine(true) }
                val form = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(20), dp(8), dp(20), 0)
                    addView(TextView(this@MainActivity).apply { text = "Title" }); addView(titleInput)
                    addView(TextView(this@MainActivity).apply { text = "URL" }); addView(urlInput)
                    addView(TextView(this@MainActivity).apply { text = "Category" }); addView(categoryInput)
                }
                AlertDialog.Builder(this).setTitle("Edit Local Link").setView(form)
                    .setNegativeButton("CANCEL", null).setPositiveButton("SAVE") { _, _ ->
                        val title = titleInput.text.toString().trim()
                        val uri = urlInput.text.toString().trim()
                        val category = categoryInput.text.toString().trim()
                        if (title.isBlank() || category.isBlank() || !(uri.startsWith("https://") || uri.startsWith("http://"))) {
                            Toast.makeText(this, "Valid title, category और HTTP/HTTPS URL जरूरी हैं।", Toast.LENGTH_LONG).show()
                        } else {
                            val index = libraryEntries.indexOfFirst { it.uri == entry.uri && it.source == entry.source }
                            if (index >= 0) {
                                libraryEntries[index] = entry.copy(title = title, uri = uri, category = category)
                                saveLocalLibrary()
                                Toast.makeText(this, "Local link अपडेट हो गया।", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }.show()
            }
            .setNegativeButton("CLOSE", null)
            .setNeutralButton("DELETE") { _, _ ->
                AlertDialog.Builder(this).setTitle("Delete from Local Device?")
                    .setMessage("'${entry.title}' को केवल इस डिवाइस की Local Library से हटाया जाएगा। Online GitHub या Cloudflare source नहीं बदलेगा।")
                    .setNegativeButton("CANCEL", null).setPositiveButton("DELETE") { _, _ ->
                        libraryEntries.removeAll { it.uri == entry.uri && it.source == entry.source }
                        saveLocalLibrary()
                        Toast.makeText(this, "केवल Local Device से हटाया गया।", Toast.LENGTH_SHORT).show()
                    }.show()
            }.show()
    }

    private fun showGitHubCatalogItems(source: String) {
        require(source in setOf("sports", "iptv", "extra-iptv"))
        Toast.makeText(this, "GitHub ऑनलाइन कैटलॉग लोड हो रहा है…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                // Public catalog browsing is read directly from the independent Updates repository.
                // It deliberately does not call the Cloudflare Admin Worker.
                val raw = readPublicGitHubCatalogSource(source)
                val rows = mutableListOf<Pair<String, String>>()
                if (source == "sports") {
                    val root = JSONObject(raw)
                    val items = root.optJSONArray("items") ?: JSONArray()
                    for (i in 0 until items.length()) {
                        val item = items.optJSONObject(i) ?: continue
                        val title = item.optString("title", "Untitled").ifBlank { "Untitled" }
                        val url = item.optString("url").trim()
                        if (url.startsWith("https://") || url.startsWith("http://")) rows.add(title to url)
                    }
                } else {
                    var pendingTitle = ""
                    raw.lineSequence().forEach { line ->
                        when {
                            line.startsWith("#EXTINF", true) -> pendingTitle = line.substringAfterLast(',').trim().ifBlank { "Untitled" }
                            line.isNotBlank() && !line.startsWith("#") -> {
                                val url = line.trim()
                                if (url.startsWith("https://") || url.startsWith("http://")) {
                                    rows.add((pendingTitle.ifBlank { url.substringAfterLast('/').take(80) }) to url)
                                }
                                pendingTitle = ""
                            }
                        }
                    }
                }
                runOnUiThread {
                    if (rows.isEmpty()) {
                        AlertDialog.Builder(this).setTitle("GitHub — $source")
                            .setMessage("GitHub source पढ़ा गया, लेकिन इसमें कोई valid HTTP/HTTPS item नहीं मिला।")
                            .setPositiveButton("OK", null).show()
                    } else {
                        val fileName = if (source == "sports") "sports.json" else if (source == "iptv") "iptv.m3u" else "extra-iptv.m3u"
                        val labels = rows.map { "${it.first}\n${it.second}\nGITHUB: $fileName" }.toTypedArray()
                        AlertDialog.Builder(this).setTitle("GITHUB — $source (${rows.size})")
                            .setItems(labels) { _, index -> showGitHubCatalogItemActions(source, rows[index].first, rows[index].second) }
                            .setPositiveButton("＋ ADD LINK") { _, _ -> showGitHubCatalogAddDialog(source) }
                            .setNegativeButton("CLOSE", null).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { AlertDialog.Builder(this).setTitle("GitHub source unavailable")
                    .setMessage(e.message ?: "GitHub repository से source पढ़ा नहीं जा सका।")
                    .setPositiveButton("OK", null).show() }
            }
        }.start()
    }

    private fun readPublicGitHubCatalogSource(source: String): String {
        val fileName = when (source) {
            "sports" -> "sports.json"
            "iptv" -> "iptv.m3u"
            "extra-iptv" -> "extra-iptv.m3u"
            else -> throw IllegalArgumentException("Unsupported GitHub catalog source.")
        }
        val url = URL("https://raw.githubusercontent.com/BDM012395/Universal-Player-Updates/main/$fileName")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("Accept", "text/plain, application/json")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw java.io.IOException("GitHub $fileName HTTP $code")
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun showGitHubCatalogItemActions(source: String, oldTitle: String, oldUrl: String) {
        val fileName = if (source == "sports") "sports.json" else if (source == "iptv") "iptv.m3u" else "extra-iptv.m3u"
        AlertDialog.Builder(this).setTitle(oldTitle)
            .setMessage("Source: GitHub / $fileName\\n\\n$oldUrl\\n\\nयहीं से GitHub लिंक Edit या Delete कर सकते हैं।")
            .setPositiveButton("EDIT") { _, _ -> showGitHubCatalogEditDialog(source, oldTitle, oldUrl) }
            .setNeutralButton("DELETE") { _, _ ->
                AlertDialog.Builder(this).setTitle("GitHub से Delete करें?")
                    .setMessage("'$oldTitle' को $fileName से स्थायी रूप से हटाया जाएगा।")
                    .setNegativeButton("CANCEL", null)
                    .setPositiveButton("DELETE") { _, _ -> mutateGitHubCatalogItem(source, oldTitle, oldUrl, "", "", true) }
                    .show()
            }
            .setNegativeButton("CLOSE", null).show()
    }

    private fun showGitHubCatalogEditDialog(source: String, oldTitle: String, oldUrl: String) {
        val titleInput = EditText(this).apply { setText(oldTitle); setSingleLine(true); hint = "Link title" }
        val urlInput = EditText(this).apply { setText(oldUrl); minLines = 2; hint = "https://..." }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(TextView(this@MainActivity).apply { text = "Title" }); addView(titleInput)
            addView(TextView(this@MainActivity).apply { text = "URL" }); addView(urlInput)
        }
        AlertDialog.Builder(this).setTitle("Edit GitHub Link").setView(form)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("SAVE") { _, _ ->
                mutateGitHubCatalogItem(source, oldTitle, oldUrl, titleInput.text.toString().trim(), urlInput.text.toString().trim(), false)
            }.show()
    }

    private fun showGitHubCatalogAddDialog(source: String) {
        val titleInput = EditText(this).apply { hint = "Link title"; setSingleLine(true) }
        val urlInput = EditText(this).apply { hint = "https://..."; minLines = 2 }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(TextView(this@MainActivity).apply { text = "Title" }); addView(titleInput)
            addView(TextView(this@MainActivity).apply { text = "URL" }); addView(urlInput)
        }
        AlertDialog.Builder(this).setTitle("Add to GitHub — $source").setView(form)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("ADD LINK") { _, _ ->
                val title = titleInput.text.toString().trim()
                val url = urlInput.text.toString().trim()
                if (title.isBlank() || !(url.startsWith("https://") || url.startsWith("http://"))) {
                    Toast.makeText(this, "Valid title और HTTP/HTTPS URL जरूरी हैं।", Toast.LENGTH_LONG).show()
                } else appendGitHubCatalogItem(source, title, url)
            }.show()
    }

    private fun appendGitHubCatalogItem(source: String, title: String, url: String) {
        val prefs = getSharedPreferences("catalog_admin_settings", MODE_PRIVATE)
        val endpoint = prefs.getString("endpoint", "").orEmpty()
        val key = runCatching { decryptAdminKey(prefs.getString("encrypted_admin_key", null)) }.getOrNull()
        if (endpoint.isBlank() || key.isNullOrBlank()) {
            Toast.makeText(this, "GitHub में Add करने के लिए Admin login जरूरी है।", Toast.LENGTH_LONG).show()
            showCatalogAdmin()
            return
        }
        Thread {
            try {
                val raw = adminSourceRequest(endpoint, key, source).optString("content")
                val updated = if (source == "sports") {
                    val root = JSONObject(raw)
                    val items = root.optJSONArray("items") ?: JSONArray()
                    if ((0 until items.length()).any { items.optJSONObject(it)?.optString("url") == url })
                        throw IllegalStateException("यह लिंक GitHub catalog में पहले से मौजूद है।")
                    items.put(JSONObject().put("title", title).put("url", url).put("category", "Live Sports"))
                    root.put("version", root.optInt("version", 1) + 1).put("items", items).toString(2)
                } else {
                    if (raw.contains(url)) throw IllegalStateException("यह लिंक GitHub playlist में पहले से मौजूद है।")
                    raw.trimEnd() + "\\n#EXTINF:-1," + title.replace("\\n", " ") + "\\n" + url + "\\n"
                }
                val publishResult = adminSourceRequest(endpoint, key, source, updated)
                val savedPath = publishResult.optString("path").ifBlank {
                    if (source == "sports") "sports.json" else if (source == "iptv") "iptv.m3u" else "extra-iptv.m3u"
                }
                runOnUiThread {
                    AlertDialog.Builder(this)
                        .setTitle("GitHub में लिंक सेव हो गया")
                        .setMessage("'$title' सफलतापूर्वक $savedPath में सेव हो गया है।")
                        .setPositiveButton("OK") { _, _ -> showGitHubCatalogItems(source) }
                        .setOnCancelListener { showGitHubCatalogItems(source) }
                        .show()
                }
            } catch (e: Exception) {
                runOnUiThread { AlertDialog.Builder(this).setTitle("GitHub Add असफल")
                    .setMessage(e.message ?: "Unknown error").setPositiveButton("OK", null).show() }
            }
        }.start()
    }

    private fun mutateGitHubCatalogItem(source: String, oldTitle: String, oldUrl: String, newTitle: String, newUrl: String, delete: Boolean) {
        if (!delete && (newTitle.isBlank() || !(newUrl.startsWith("https://") || newUrl.startsWith("http://")))) {
            Toast.makeText(this, "Valid title और HTTP/HTTPS URL जरूरी हैं।", Toast.LENGTH_LONG).show()
            return
        }
        val prefs = getSharedPreferences("catalog_admin_settings", MODE_PRIVATE)
        val endpoint = prefs.getString("endpoint", "").orEmpty()
        val key = runCatching { decryptAdminKey(prefs.getString("encrypted_admin_key", null)) }.getOrNull()
        if (endpoint.isBlank() || key.isNullOrBlank()) { showCatalogAdmin(); return }
        Thread {
            try {
                val raw = adminSourceRequest(endpoint, key, source).optString("content")
                val updated = if (source == "sports") {
                    val root = JSONObject(raw)
                    val items = root.optJSONArray("items") ?: JSONArray()
                    val next = JSONArray()
                    var found = false
                    for (i in 0 until items.length()) {
                        val item = items.optJSONObject(i) ?: continue
                        if (!found && item.optString("url") == oldUrl) {
                            found = true
                            if (!delete) next.put(item.put("title", newTitle).put("url", newUrl))
                        } else next.put(item)
                    }
                    if (!found) throw IllegalStateException("यह item अब sports.json में मौजूद नहीं है।")
                    root.put("version", root.optInt("version", 1) + 1).put("items", next).toString(2)
                } else {
                    val lines = raw.lines().toMutableList()
                    val next = mutableListOf<String>()
                    var i = 0
                    var found = false
                    while (i < lines.size) {
                        val line = lines[i]
                        if (!found && line.trim() == oldUrl) {
                            found = true
                            if (!delete) {
                                val previous = next.lastOrNull()?.takeIf { it.startsWith("#EXTINF", true) }
                                if (previous != null) next[next.lastIndex] = "#EXTINF:-1,$newTitle"
                                else next.add("#EXTINF:-1,$newTitle")
                                next.add(newUrl)
                            }
                            i++
                        } else { next.add(line); i++ }
                    }
                    if (!found) throw IllegalStateException("यह URL source playlist में नहीं मिला।")
                    next.joinToString("\n").trimEnd() + "\n"
                }
                val saved = adminSourceRequest(endpoint, key, source, updated)
                runOnUiThread {
                    Toast.makeText(this, if (delete) "GitHub source से हटाया गया।" else "GitHub source अपडेट हुआ।", Toast.LENGTH_LONG).show()
                    showGitHubCatalogItems(source)
                }
            } catch (e: Exception) {
                runOnUiThread { AlertDialog.Builder(this).setTitle("GitHub update failed")
                    .setMessage(e.message ?: "Unknown error").setPositiveButton("OK", null).show() }
            }
        }.start()
    }

    // Owner-only catalog editor. The admin endpoint and key are entered at runtime;
    // no privileged credentials are bundled in the APK.
    private data class AdminCatalogItem(val categoryId: String, val data: JSONObject)

    private fun importSeriesEpisodeBatch(batch: JSONArray, failures: String) {
        if (batch.length() == 0) {
            AlertDialog.Builder(this).setTitle("No episodes to import").setMessage(failures.ifBlank { "No playable episode links were resolved." }).setPositiveButton("OK", null).show()
            return
        }
        val prefs = getSharedPreferences("catalog_admin_settings", MODE_PRIVATE)
        val endpoint = prefs.getString("endpoint", "").orEmpty()
        val key = runCatching { decryptAdminKey(prefs.getString("encrypted_admin_key", null)) }.getOrNull()
        if (endpoint.isBlank() || key.isNullOrBlank()) {
            AlertDialog.Builder(this).setTitle("Admin login required")
                .setMessage("पहले Admin Catalog में लॉगिन करें। उसके बाद series के Import All Episodes बटन को दोबारा दबाएँ।")
                .setPositiveButton("OPEN ADMIN LOGIN") { _, _ -> showCatalogAdmin() }.setNegativeButton("CLOSE", null).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Bulk import episodes")
            .setMessage("${batch.length()} resolved episode(s) will be saved to the Series category and published to the Cloudflare Admin Catalog. Continue?")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("IMPORT & PUBLISH") { _, _ ->
                Toast.makeText(this, "Importing ${batch.length()} episodes…", Toast.LENGTH_LONG).show()
                Thread {
                    try {
                        val response = adminRequest(endpoint, key, "GET")
                        val catalog = response.optJSONObject("catalog") ?: throw IllegalStateException("Worker returned no catalog.")
                        val categories = catalog.optJSONArray("categories") ?: throw IllegalStateException("Catalog categories are missing.")
                        val series = (0 until categories.length()).mapNotNull { categories.optJSONObject(it) }
                            .firstOrNull { it.optString("id") == "series" }
                            ?: throw IllegalStateException("Series category is missing.")
                        val items = series.optJSONArray("items") ?: JSONArray()
                        var savedCount = 0
                        var skippedCount = 0
                        for (i in 0 until batch.length()) {
                            val prefill = batch.optJSONObject(i) ?: continue
                            val rawPackage = prefill.optString("package")
                            require(rawPackage.startsWith("NOVA_PLAYBACK_V1:")) { "Episode package is invalid." }
                            val playback = JSONObject(rawPackage.removePrefix("NOVA_PLAYBACK_V1:"))
                            val streamUrl = playback.optString("url")
                            val parsed = Uri.parse(streamUrl)
                            require(parsed.scheme in listOf("http", "https") && !parsed.host.isNullOrBlank()) { "Episode URL is invalid." }
                            if ((0 until items.length()).any { index ->
                                val old = items.optJSONObject(index) ?: return@any false
                                old.optString("title") == prefill.optString("title") &&
                                    old.optInt("season", -1) == prefill.optInt("season", -1) &&
                                    old.optInt("episode", -1) == prefill.optInt("episode", -1)
                            }) { skippedCount++; continue }
                            val configId = "admin-" + java.util.UUID.randomUUID().toString()
                            privatePlaybackAdminRequest(endpoint, key, configId, playback)
                            val item = JSONObject().put("id", configId).put("title", prefill.optString("title"))
                                .put("playbackConfigId", configId).put("enabled", true)
                            if (prefill.has("season")) item.put("season", prefill.optInt("season"))
                            if (prefill.has("episode")) item.put("episode", prefill.optInt("episode"))
                            items.put(item)
                            savedCount++
                        }
                        series.put("items", items)
                        val published = adminRequest(endpoint, key, "PUT", catalog)
                        runOnUiThread {
                            refreshRemoteMediaCatalog()
                            val detail = "Saved: $savedCount\nAlready present: $skippedCount" +
                                if (failures.isBlank()) "" else "\nUnresolved episodes:\n" + failures.take(1800)
                            AlertDialog.Builder(this).setTitle("SERIES BULK IMPORT COMPLETE")
                                .setMessage(detail + "\n\n" + published.optString("commit").takeIf { it.isNotBlank() }?.let { "Catalog commit: ${it.take(12)}" }.orEmpty())
                                .setPositiveButton("OK", null).show()
                        }
                    } catch (error: Exception) {
                        runOnUiThread {
                            AlertDialog.Builder(this).setTitle("Bulk import failed")
                                .setMessage(error.message ?: "Unknown catalog error.").setPositiveButton("OK", null).show()
                        }
                    }
                }.start()
            }.show()
    }

    private fun showCatalogAdmin(prefill: JSONObject? = null) {
        val prefs = getSharedPreferences("catalog_admin_settings", MODE_PRIVATE)
        val endpoint = prefs.getString("endpoint", "https://universal-player-catalog-admin.veersingh-dhaked93.workers.dev/v1/admin/catalog").orEmpty()
        val savedKey = runCatching { decryptAdminKey(prefs.getString("encrypted_admin_key", null)) }.getOrNull()
        if (savedKey != null && endpoint.isNotBlank()) { loadAdminCatalog(endpoint, savedKey, prefill); return }
        val endpointInput = EditText(this).apply { hint = "https://your-admin-worker.workers.dev/v1/admin/catalog"; setText(endpoint); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        val keyInput = EditText(this).apply { hint = "Admin API Key"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(TextView(this@MainActivity).apply { text = "Sign in once. Admin access stays on this device until you choose ADMIN LOGOUT."; setTextColor(0xFFB8C0CC.toInt()) })
            addView(endpointInput); addView(keyInput)
        }
        AlertDialog.Builder(this).setTitle("ADMIN LOGIN").setView(form).setNegativeButton("CANCEL", null).setPositiveButton("LOGIN", null).create().also { dialog ->
            dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val entered=endpointInput.text.toString().trim().trimEnd('/'); val ep=if (entered.endsWith("/v1/admin/catalog")) entered else "$entered/v1/admin/catalog"; val key=keyInput.text.toString()
                if (!ep.startsWith("https://") || !ep.endsWith("/v1/admin/catalog") || key.isBlank()) { Toast.makeText(this,"Enter a valid HTTPS Admin Worker URL and key.",Toast.LENGTH_LONG).show(); return@setOnClickListener }
                dialog.dismiss()
                Thread { try {
                    val response=adminRequest(ep,key,"GET"); val catalog=response.optJSONObject("catalog") ?: throw IllegalStateException("Worker returned no catalog.")
                    val encrypted=encryptAdminKey(key)
                    runOnUiThread { prefs.edit().putString("endpoint",ep).putString("encrypted_admin_key",encrypted).apply(); showAdminCatalogEditor(ep,key,catalog,prefill); Toast.makeText(this,"Admin login saved on this device.",Toast.LENGTH_SHORT).show() }
                } catch(e:Exception) { runOnUiThread { AlertDialog.Builder(this).setTitle("Admin login failed").setMessage(e.message ?: "Unknown error").setPositiveButton("OK",null).show() } } }.start()
            } }
        }.show()
    }

    private fun adminSecretKey(): SecretKey {
        val store=java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }; val alias="universal_player_admin_key"
        (store.getKey(alias,null) as? SecretKey)?.let { return it }
        val gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build())
        return gen.generateKey()
    }
    private fun encryptAdminKey(value:String):String {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE,adminSecretKey())
        return Base64.encodeToString(cipher.iv,Base64.NO_WRAP)+":"+Base64.encodeToString(cipher.doFinal(value.toByteArray(Charsets.UTF_8)),Base64.NO_WRAP)
    }
    private fun decryptAdminKey(value:String?):String? {
        if(value.isNullOrBlank()) return null; val parts=value.split(":",limit=2); require(parts.size==2)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE,adminSecretKey(),javax.crypto.spec.GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)))
        return String(cipher.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),Charsets.UTF_8)
    }
    private fun confirmAdminLogout() {
        AlertDialog.Builder(this).setTitle("ADMIN LOGOUT?").setMessage("Saved admin access will be removed from this device. You will need the Admin Password to log in again.")
            .setNegativeButton("CANCEL",null).setPositiveButton("LOGOUT") { _,_ ->
                getSharedPreferences("catalog_admin_settings",MODE_PRIVATE).edit().remove("encrypted_admin_key").apply()
                Toast.makeText(this,"Admin logged out on this device.",Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun adminRequest(endpoint: String, key: String, method: String, body: JSONObject? = null): JSONObject {
        val requestUrl = URL(endpoint)
        require(requestUrl.protocol.equals("https", ignoreCase = true) &&
            requestUrl.path.endsWith("/v1/admin/catalog")) {
            "Admin API must use the HTTPS catalog endpoint."
        }
        val connection = (requestUrl.openConnection() as HttpURLConnection).apply {
            // Never forward the bearer key to another host through an HTTP redirect.
            instanceFollowRedirects = false
            requestMethod = method
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val result = if (response.isBlank()) JSONObject() else JSONObject(response)
            if (code !in 200..299) throw java.io.IOException(result.optString("error").ifBlank { "Admin API HTTP $code" })
            return result
        } finally {
            connection.disconnect()
        }
    }

    private fun adminSourceRequest(endpoint: String, key: String, source: String, content: String? = null): JSONObject {
        require(source in setOf("sports", "iptv", "extra-iptv")) { "Unsupported GitHub catalog source." }
        val base = endpoint.substringBefore("/v1/admin/catalog").trimEnd('/')
        require(base.startsWith("https://")) { "Admin API must use HTTPS." }
        val connection = (URL("$base/v1/admin/source/$source").openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            requestMethod = if (content == null) "GET" else "PUT"
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            if (content != null) { doOutput = true; setRequestProperty("Content-Type", "application/json; charset=utf-8") }
        }
        try {
            if (content != null) connection.outputStream.use {
                it.write(JSONObject().put("content", content).toString().toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val result = if (raw.isBlank()) JSONObject() else JSONObject(raw)
            if (code !in 200..299) throw java.io.IOException(result.optString("error").ifBlank { "GitHub catalog API HTTP $code" })
            return result
        } finally { connection.disconnect() }
    }

    private fun publishGitHubLink(category: String, title: String, url: String) {
        val prefs = getSharedPreferences("catalog_admin_settings", MODE_PRIVATE)
        val endpoint = prefs.getString("endpoint", "").orEmpty()
        val key = runCatching { decryptAdminKey(prefs.getString("encrypted_admin_key", null)) }.getOrNull()
        if (endpoint.isBlank() || key.isNullOrBlank()) {
            Toast.makeText(this, "GitHub Publish के लिए पहले Admin Catalog में लॉगिन करें।", Toast.LENGTH_LONG).show()
            showCatalogAdmin()
            return
        }
        Thread {
            try {
                val source = if (category == "Live Sports") "sports" else "iptv"
                val current = adminSourceRequest(endpoint, key, source)
                val old = current.optString("content")
                val updated = if (source == "sports") {
                    val root = JSONObject(old)
                    val items = root.optJSONArray("items") ?: JSONArray()
                    val duplicate = (0 until items.length()).any { i -> items.optJSONObject(i)?.optString("url") == url }
                    if (!duplicate) items.put(JSONObject().put("title", title).put("url", url).put("category", "Live Sports"))
                    root.put("version", root.optInt("version", 1) + 1).put("items", items).toString(2)
                } else {
                    if (old.contains(url)) old else old.trimEnd() + "\n#EXTINF:-1," + title.replace("\n", " ") + "\n" + url + "\n"
                }
                if (updated == old) throw IllegalStateException("यह लिंक पहले से GitHub कैटलॉग में मौजूद है।")
                val saved = adminSourceRequest(endpoint, key, source, updated)
                runOnUiThread {
                    Toast.makeText(this, "GitHub पर प्रकाशित: " + saved.optString("path"), Toast.LENGTH_LONG).show()
                    if (category == "Live Sports") refreshOnlineLiveSports(force = true)
                    else refreshOnlineIptvPlaylist(force = true)
                }
            } catch (e: Exception) {
                runOnUiThread { AlertDialog.Builder(this).setTitle("GitHub Publish असफल").setMessage(e.message ?: "Unknown error").setPositiveButton("OK", null).show() }
            }
        }.start()
    }

    private fun privatePlaybackAdminRequest(endpoint: String, key: String, id: String, payload: JSONObject) {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,120}"))) { "Invalid playback configuration ID." }
        val base = endpoint.substringBefore("/v1/admin/catalog").trimEnd('/')
        require(base.startsWith("https://")) { "Admin API must use HTTPS." }
        val connection = (URL("$base/v1/admin/playback/$id").openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            instanceFollowRedirects = false
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Cache-Control", "no-store")
            doOutput = true
        }
        try {
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val result = if (body.isBlank()) JSONObject() else JSONObject(body)
            if (code !in 200..299 || !result.optBoolean("encrypted", false)) {
                throw java.io.IOException(result.optString("error").ifBlank { "Private playback save failed (HTTP $code)." })
            }
        } finally { connection.disconnect() }
    }

    private fun loadAdminCatalog(endpoint: String, key: String, prefill: JSONObject? = null) {
        Toast.makeText(this, "Connecting to secure catalog...", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val response = adminRequest(endpoint, key, "GET")
                val catalog = response.optJSONObject("catalog") ?: throw IllegalStateException("Worker returned no catalog.")
                runOnUiThread { showAdminCatalogEditor(endpoint, key, catalog, prefill) }
            } catch (e: Exception) {
                runOnUiThread { AlertDialog.Builder(this).setTitle("Admin connection failed")
                    .setMessage(e.message ?: "Unknown error").setPositiveButton("OK", null).show() }
            }
        }.start()
    }

    private fun showAdminCatalogEditor(endpoint: String, key: String, catalog: JSONObject, prefill: JSONObject? = null) {
        val categories = catalog.optJSONArray("categories") ?: JSONArray()
        val categoryLabels = arrayOf("Movies", "Live TV & Sports", "Series")
        val categoryIds = arrayOf("movies", "videos", "series")
        fun categoryTitle(id: String) = when (id) {
            "movies" -> "Movies"
            "videos" -> "Live TV & Sports"
            "series" -> "Series"
            else -> id
        }
        fun refreshList() {
            data class CatalogRow(val category: String, val item: JSONObject)
            val rows = mutableListOf<CatalogRow>()
            for (i in 0 until categories.length()) {
                val group = categories.optJSONObject(i) ?: continue
                val items = group.optJSONArray("items") ?: JSONArray()
                for (j in 0 until items.length()) items.optJSONObject(j)?.let { rows.add(CatalogRow(group.optString("id"), it)) }
            }
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(10), dp(18), dp(4))
            }
            val search = EditText(this).apply {
                hint = "Search title, series, season or episode"
                setSingleLine(true)
                inputType = InputType.TYPE_CLASS_TEXT
            }
            val filter = Spinner(this)
            val filterLabels = listOf("All categories", "Movies", "Series", "Live TV & Sports")
            filter.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, filterLabels)
            root.addView(search, LinearLayout.LayoutParams(-1, dp(48)))
            root.addView(filter, LinearLayout.LayoutParams(-1, dp(48)))
            val list = ListView(this).apply {
                divider = android.graphics.drawable.ColorDrawable(0x33444444)
                dividerHeight = dp(1)
                isFastScrollEnabled = true
            }
            root.addView(list, LinearLayout.LayoutParams(-1, dp(440)))
            val dialog = AlertDialog.Builder(this)
                .setTitle("ONLINE CATALOG  ·  ${rows.size} LINKS")
                .setView(root)
                .setNeutralButton("+ ADD LINK", null)
                .setPositiveButton("PUBLISH", null)
                .setNegativeButton("CLOSE", null)
                .create()
            fun categoryMatches(row: CatalogRow, selected: Int): Boolean = when (selected) {
                1 -> row.category == "movies"
                2 -> row.category == "series"
                3 -> row.category == "videos"
                else -> true
            }
            fun rowPrimary(row: CatalogRow): String {
                val item = row.item
                val series = item.optString("seriesName").trim()
                return if (row.category == "series" && series.isNotBlank()) {
                    val season = item.optInt("season", 0)
                    val episode = item.optInt("episode", 0)
                    "$series  ·  S${season} E${episode}"
                } else item.optString("title", "Untitled")
            }
            fun seriesFolderName(row: CatalogRow): String {
                val explicit = row.item.optString("seriesName").trim()
                if (explicit.isNotBlank()) return explicit
                val title = row.item.optString("title").trim()
                val separators = listOf(" · ", " • ", " | ", " — ", " – ", " - ")
                return separators.firstNotNullOfOrNull { sep ->
                    title.indexOf(sep).takeIf { it > 0 }?.let { title.substring(0, it).trim() }
                } ?: title.replace(Regex("(?i)\\s+s[0-9]{1,2}\\s*e[0-9]{1,3}.*$"), "")
                    .trim().ifBlank { title }
            }
            fun visibleRows(): List<CatalogRow> {
                val query = search.text.toString().trim()
                val selected = filter.selectedItemPosition
                val filtered = rows.filter { row ->
                    categoryMatches(row, selected) &&
                        (query.isBlank() || listOf(rowPrimary(row), row.item.optString("title"),
                            row.item.optString("seriesName"), categoryTitle(row.category))
                            .any { it.contains(query, true) })
                }
                if (selected == 2 && query.isBlank()) {
                    return filtered.groupBy(::seriesFolderName).toSortedMap(String.CASE_INSENSITIVE_ORDER)
                        .values.mapNotNull { it.firstOrNull() }
                }
                return filtered.sortedWith(compareBy<CatalogRow>({ categoryTitle(it.category) }, { rowPrimary(it).lowercase() }))
            }
            fun render() {
                val visible = visibleRows()
                val selected = filter.selectedItemPosition
                val query = search.text.toString().trim()
                list.adapter = object : android.widget.BaseAdapter() {
                    override fun getCount() = visible.size
                    override fun getItem(position: Int) = visible[position]
                    override fun getItemId(position: Int) = position.toLong()
                    override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup?): android.view.View {
                        val row = visible[position]
                        val item = row.item
                        val enabled = item.optBoolean("enabled", true)
                        val cell = (convertView as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                        }
                        cell.removeAllViews()
                        val folder = selected == 2 && query.isBlank()
                        val heading = if (folder) seriesFolderName(row) else rowPrimary(row)
                        cell.addView(TextView(this@MainActivity).apply {
                            text = (if (folder) "📁  " else "") + heading
                            textSize = 16f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            setTextColor(0xFFFFFFFF.toInt())
                        })
                        val detail = if (folder) {
                            val entries = rows.filter { it.category == "series" && seriesFolderName(it).equals(heading, true) }
                            val seasons = entries.map { it.item.optString("seasonName").ifBlank { "Season " + it.item.optString("season").ifBlank { "1" } } }.distinct()
                            "${seasons.size} Season(s)  ·  ${entries.size} Episode(s)  ·  Open folder"
                        } else if (row.category == "series" && item.optString("seriesName").isNotBlank()) item.optString("title")
                        else item.optString("description").take(90)
                        cell.addView(TextView(this@MainActivity).apply {
                            text = if (folder) detail else listOf(if (enabled) "● ENABLED" else "● DISABLED", categoryTitle(row.category), detail)
                                .filter { it.isNotBlank() }.joinToString("  ·  ")
                            textSize = 12f
                            setTextColor(if (enabled) 0xFF9CCC65.toInt() else 0xFFFF8A80.toInt())
                        })
                        return cell
                    }
                }
                dialog.setTitle("ONLINE CATALOG  ·  ${rows.size} LINKS  ·  ${visible.size} SHOWN")
            }
            filter.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) { render() }
            }
            search.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { render() }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
            list.setOnItemClickListener { _, _, position, _ ->
                val visible = visibleRows()
                val selected = filter.selectedItemPosition
                val row = visible.getOrNull(position) ?: return@setOnItemClickListener
                if (selected == 2 && search.text.isBlank()) {
                    val name = seriesFolderName(row)
                    val entries = rows.filter { it.category == "series" && seriesFolderName(it).equals(name, true) }
                    val seasons = entries.groupBy { it.item.optString("seasonName").ifBlank { "Season " + it.item.optString("season").ifBlank { "1" } } }
                        .toSortedMap(String.CASE_INSENSITIVE_ORDER)
                    val seasonNames = seasons.keys.toList()
                    AlertDialog.Builder(this@MainActivity).setTitle("📁 $name")
                        .setItems(seasonNames.map { season -> "$season  ·  ${seasons[season].orEmpty().size} Episodes" }.toTypedArray()) { _, seasonIndex ->
                            val seasonName = seasonNames[seasonIndex]
                            val seasonEntries = seasons[seasonName].orEmpty().sortedWith(compareBy({ it.item.optInt("episode", Int.MAX_VALUE) }, { it.item.optString("title").lowercase() }))
                            val labels = seasonEntries.map { episode ->
                                val item = episode.item
                                val number = item.optString("episode").ifBlank { "?" }
                                val title = item.optString("episodeTitle").ifBlank { item.optString("title") }
                                "${if (item.optBoolean("enabled", true)) "🟢" else "🔴"}  Episode $number  ·  $title"
                            }.toTypedArray()
                            AlertDialog.Builder(this@MainActivity).setTitle("$name  ·  $seasonName")
                                .setItems(labels) { _, episodeIndex ->
                                    val episode = seasonEntries[episodeIndex]
                                    showAdminItemActions(endpoint, key, catalog, categories, episode.category, episode.item, ::refreshList)
                                }.setNegativeButton("BACK", null).show()
                        }.setNegativeButton("CLOSE", null).show()
                } else {
                    showAdminItemActions(endpoint, key, catalog, categories, row.category, row.item, ::refreshList)
                }
            }
            dialog.show()
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                dialog.dismiss()
                showAdminItemForm(endpoint, key, catalog, categories, null, ::refreshList)
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dialog.dismiss()
                publishAdminCatalog(endpoint, key, catalog, ::refreshList)
            }
            render()
        }
        if (prefill != null) showAdminItemForm(endpoint, key, catalog, categories, null, ::refreshList, prefill)
        else refreshList()
    }

    private fun showAdminItemActions(
        endpoint: String, key: String, catalog: JSONObject, categories: JSONArray,
        category: String, item: JSONObject, refresh: () -> Unit
    ) {
        val currentlyEnabled = item.optBoolean("enabled", true)
        val toggleLabel = if (currentlyEnabled) "🔴 DISABLE LINK  ·  CURRENTLY ENABLED" else "🟢 ENABLE LINK  ·  CURRENTLY DISABLED"
        AlertDialog.Builder(this)
            .setTitle(item.optString("title") + if (currentlyEnabled) "  ·  ENABLED" else "  ·  DISABLED")
            .setItems(arrayOf("Edit link", toggleLabel, "Delete link")) { _, which ->
                when (which) {
                    0 -> showAdminItemForm(endpoint, key, catalog, categories, category to item, refresh)
                    1 -> {
                        item.put("enabled", !currentlyEnabled)
                        refresh()
                    }
                    2 -> AlertDialog.Builder(this).setTitle("Delete this link?")
                        .setMessage(item.optString("title")).setNegativeButton("CANCEL", null)
                        .setPositiveButton("DELETE") { _, _ ->
                            for (i in 0 until categories.length()) {
                                val group = categories.optJSONObject(i) ?: continue
                                if (group.optString("id") != category) continue
                                val old = group.optJSONArray("items") ?: JSONArray()
                                val kept = JSONArray()
                                for (j in 0 until old.length()) if (old.getJSONObject(j).optString("id") != item.optString("id")) kept.put(old.getJSONObject(j))
                                group.put("items", kept)
                            }
                            refresh()
                        }.show()
                }
            }.show()
    }

    private fun showAdminItemForm(
        endpoint: String, key: String, catalog: JSONObject, categories: JSONArray,
        editing: Pair<String, JSONObject>?, refresh: () -> Unit, prefill: JSONObject? = null
    ) {
        val title = EditText(this).apply { hint = "Title"; setText(prefill?.optString("title")?.takeIf { it.isNotBlank() } ?: editing?.second?.optString("title").orEmpty()) }
        val fullPackage = EditText(this).apply {
            hint = "Paste NOVA package OR any direct stream link here (optional)"
            minLines = 3
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText(prefill?.optString("package").orEmpty())
        }
        val stream = EditText(this).apply {
            hint = "Stream URL (https://...)"
            setText(prefill?.optString("streamUrl")?.takeIf { it.isNotBlank() } ?: editing?.second?.let { it.optString("streamUrl").ifBlank { it.optString("url") } }.orEmpty())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val poster = EditText(this).apply { hint = "Poster image URL (optional — paste manually if link has no image)"; setText(prefill?.optString("posterUrl")?.takeIf { it.isNotBlank() } ?: editing?.second?.optString("posterUrl").orEmpty()) }
        val posterHeaders = JSONObject(prefill?.optJSONObject("posterHeaders")?.toString() ?: editing?.second?.optJSONObject("posterHeaders")?.toString() ?: "{}")
        val metadataStatus = TextView(this).apply {
            text = "Stream/page link से उपलब्ध title, poster और description अपने-आप लाने की कोशिश करें। बाकी जानकारी manually भर सकते हैं।"
            setTextColor(0xFFB8C0CC.toInt())
            setPadding(0, dp(4), 0, dp(6))
        }
        val category = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, categoryLabelsForAdmin())
        }
        category.setSelection(when (prefill?.optString("category") ?: editing?.first) { "movies" -> 0; "videos" -> 1; "series" -> 2; else -> 0 })
        val description = EditText(this).apply {
            hint = "Description / synopsis (optional)"
            setText(prefill?.optString("description")?.takeIf { it.isNotBlank() } ?: editing?.second?.optString("description").orEmpty())
            minLines = 2
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val detectMetadata = Button(this).apply {
            text = "लिंक से जानकारी लाएँ"
            isAllCaps = false
            setOnClickListener {
                val raw = stream.text.toString().trim().ifBlank {
                    runCatching {
                        val packageText = fullPackage.text.toString().trim()
                        if (packageText.startsWith("NOVA_PLAYBACK_V1:")) {
                            val obj = JSONObject(packageText.removePrefix("NOVA_PLAYBACK_V1:"))
                            obj.optString("url").ifBlank { obj.optString("streamUrl") }
                        } else ""
                    }.getOrDefault("")
                }
                if (!raw.startsWith("http://", true) && !raw.startsWith("https://", true)) {
                    stream.error = "पहले HTTP/HTTPS stream या page link डालें"
                    return@setOnClickListener
                }
                isEnabled = false
                metadataStatus.text = "लिंक से उपलब्ध जानकारी खोजी जा रही है…"
                Thread {
                    try {
                        val info = detectLinkMetadata(raw)
                        val host = runCatching { URL(raw).host.removePrefix("www.") }.getOrDefault("")
                        runOnUiThread {
                            if (info.title.isNotBlank() && !info.title.equals(host, true)) title.setText(info.title)
                            if (poster.text.isNullOrBlank() && info.image.isNotBlank()) poster.setText(info.image)
                            if (description.text.isNullOrBlank() && info.description.isNotBlank()) description.setText(info.description)
                            if (editing == null) {
                                val target = when (info.category) {
                                    "Movies" -> 0
                                    "Live Sports" -> 1
                                    "Series" -> 2
                                    else -> category.selectedItemPosition
                                }
                                category.setSelection(target)
                            }
                            val found = buildList {
                                if (info.title.isNotBlank() && !info.title.equals(host, true)) add("नाम")
                                if (info.image.isNotBlank()) add("पोस्टर")
                                if (info.description.isNotBlank()) add("विवरण")
                            }
                            metadataStatus.text = if (found.isEmpty()) {
                                "इस लिंक से उपयोगी जानकारी नहीं मिली। बाकी जानकारी मैन्युअली भर सकते हैं।"
                            } else {
                                "मिली जानकारी भरी गई: " + found.joinToString(" • ") + "। साल, Genre या Rating न मिले तो मैन्युअली भरें।"
                            }
                            isEnabled = true
                        }
                    } catch (_: Exception) {
                        runOnUiThread {
                            metadataStatus.text = "लिंक से जानकारी नहीं मिली। बाकी फ़ील्ड मैन्युअली भर सकते हैं।"
                            isEnabled = true
                        }
                    }
                }.start()
            }
        }
        val year = EditText(this).apply {
            hint = "Release year (optional)"
            setText(editing?.second?.optString("year") ?: "")
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val genre = EditText(this).apply {
            hint = "Genre (optional)"
            setText(editing?.second?.optString("genre") ?: "")
        }
        val readPoster = Button(this).apply {
            text = "पोस्टर से टेक्स्ट / Genre पहचानें"
            isAllCaps = false
            setOnClickListener {
                val imageUrl = poster.text.toString().trim()
                if (!imageUrl.startsWith("https://", true) && !imageUrl.startsWith("http://", true)) {
                    poster.error = "पहले poster image URL डालें"
                    return@setOnClickListener
                }
                isEnabled = false
                metadataStatus.text = "पोस्टर पढ़ा जा रहा है…"
                Thread {
                    try {
                        val bitmap = URL(imageUrl).openStream().use { android.graphics.BitmapFactory.decodeStream(it) }
                            ?: throw IllegalArgumentException("Poster image नहीं खुला")
                        val input = com.google.mlkit.vision.common.InputImage.fromBitmap(bitmap, 0)
                        val recognizer = com.google.mlkit.vision.text.TextRecognition.getClient(
                            com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS
                        )
                        recognizer.process(input)
                            .addOnSuccessListener { result ->
                                val posterText = result.text
                                val knownGenres = listOf("Action", "Adventure", "Animation", "Biography", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy", "History", "Horror", "Mystery", "Musical", "Romance", "Sci-Fi", "Sport", "Thriller", "War", "Western")
                                val detected = knownGenres.filter { genreName ->
                                    Regex("(?i)(?<![A-Za-z])" + Regex.escape(genreName) + "(?![A-Za-z])").containsMatchIn(posterText)
                                }
                                runOnUiThread {
                                    if (title.text.isNullOrBlank()) {
                                        val candidate = posterText.lineSequence().map { it.trim() }
                                            .filter { it.length in 2..70 && it.any(Char::isLetter) }
                                            .maxByOrNull { line -> line.count(Char::isLetter) }
                                        if (!candidate.isNullOrBlank()) title.setText(candidate)
                                    }
                                    if (detected.isNotEmpty()) {
                                        val existing = genre.text.toString().split(",").map { it.trim() }.filter { it.isNotBlank() }
                                        genre.setText((existing + detected).distinct().joinToString(", "))
                                    }
                                    metadataStatus.text = when {
                                        detected.isNotEmpty() -> "पोस्टर पर लिखे Genre मिले: " + detected.joinToString(", ") + "। कृपया SAVE से पहले जाँच लें।"
                                        posterText.isNotBlank() -> "पोस्टर का टेक्स्ट पढ़ा गया, लेकिन कोई स्पष्ट Genre नाम नहीं मिला। गलत category अनुमान नहीं लगाया गया।"
                                        else -> "पोस्टर से पढ़ने योग्य टेक्स्ट नहीं मिला।"
                                    }
                                    isEnabled = true
                                    recognizer.close()
                                    bitmap.recycle()
                                }
                            }
                            .addOnFailureListener { error ->
                                runOnUiThread {
                                    metadataStatus.text = "पोस्टर पढ़ने में समस्या: " + (error.message ?: "Unknown error")
                                    isEnabled = true
                                    recognizer.close()
                                    bitmap.recycle()
                                }
                            }
                    } catch (e: Exception) {
                        runOnUiThread {
                            metadataStatus.text = "पोस्टर नहीं पढ़ा जा सका: " + (e.message ?: "Unknown error")
                            isEnabled = true
                        }
                    }
                }.start()
            }
        }
        val rating = EditText(this).apply {
            hint = "Rating (optional)"
            setText(editing?.second?.optString("rating") ?: "")
        }
        val industry = EditText(this).apply {
            hint = "Industry (e.g. Bollywood, Hollywood, South Indian)"
            setText(editing?.second?.optString("industry") ?: "")
        }
        val language = EditText(this).apply {
            hint = "Language(s), comma separated (e.g. Hindi, Tamil)"
            setText(editing?.second?.optString("language") ?: "")
        }
        val country = EditText(this).apply {
            hint = "Country / origin (e.g. India, Korea, USA)"
            setText(editing?.second?.optString("country") ?: "")
        }
        val tags = EditText(this).apply {
            hint = "Extra genres / collections / tags, comma separated"
            setText(editing?.second?.optString("tags") ?: "")
        }
        val featured = android.widget.CheckBox(this).apply {
            text = "Featured on Home"
            isChecked = editing?.second?.optBoolean("featured", false) ?: false
        }
        val trending = android.widget.CheckBox(this).apply {
            text = "Trending"
            isChecked = editing?.second?.optBoolean("trending", false) ?: false
        }
        val mimeType = EditText(this).apply {
            hint = "MIME type (optional, e.g. application/dash+xml)"
            setText(prefill?.optString("mimeType")?.takeIf { it.isNotBlank() } ?: editing?.second?.optString("mimeType").orEmpty())
        }
        val headersJson = EditText(this).apply {
            hint = "Request headers JSON (optional)"
            setText(prefill?.optJSONObject("headers")?.toString(2) ?: editing?.second?.optJSONObject("headers")?.toString().orEmpty())
            minLines = 2
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val drmJson = EditText(this).apply {
            hint = "DRM config JSON (license-server settings only)"
            setText(prefill?.optJSONObject("drm")?.toString(2) ?: editing?.second?.optJSONObject("drm")?.toString().orEmpty())
            minLines = 2
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val clearKeyInput = EditText(this).apply {
            hint = "ClearKey KID:KEY (optional; stored encrypted)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText(prefill?.optString("clearKey")?.takeUnless { it == "null" }.orEmpty())
        }
        val autoFill = Button(this).apply {
            text = "AUTO-FILL FROM PACKAGE OR LINK"
            isAllCaps = false
            setOnClickListener {
                try {
                    val raw = fullPackage.text.toString().trim().ifBlank { stream.text.toString().trim() }
                    if (raw.isBlank()) throw IllegalArgumentException("पहले NOVA package या HTTP/HTTPS link डालें।")
                    val parsedInput = parseStreamInput(raw)
                    val payload = if (raw.startsWith("NOVA_PLAYBACK_V1:")) JSONObject(raw.removePrefix("NOVA_PLAYBACK_V1:")) else JSONObject()
                    stream.setText(parsedInput.manifestUrl)
                    mimeType.setText(parsedInput.mimeType ?: payload.optString("mimeType").takeUnless { it == "null" }.orEmpty())
                    val mergedHeaders = JSONObject(payload.optJSONObject("headers")?.toString() ?: "{}")
                    parsedInput.headers.forEach { (name, value) -> mergedHeaders.put(name, value) }
                    headersJson.setText(if (mergedHeaders.length() > 0) mergedHeaders.toString(2) else "")
                    val drm = payload.optJSONObject("drm")
                    if (drm != null) {
                        val safeDrm = JSONObject(drm.toString())
                        listOf("key", "keys", "clearKey", "contentKey", "password", "token", "authorization").forEach { safeDrm.remove(it) }
                        drmJson.setText(safeDrm.toString(2))
                    }
                    val clearKey = parsedInput.clearKey ?: payload.optString("clearKey").takeUnless { it.isBlank() || it == "null" }
                    if (!clearKey.isNullOrBlank()) clearKeyInput.setText(clearKey)
                    val details = buildList {
                        add("URL")
                        if (mergedHeaders.length() > 0) add("headers")
                        if (!clearKey.isNullOrBlank()) add("ClearKey")
                        if (parsedInput.mimeType != null) add("MIME")
                        if (drm != null) add("DRM settings")
                    }
                    Toast.makeText(this@MainActivity, "Auto-detected: " + details.joinToString(", "), Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, e.message ?: "Link/package could not be read.", Toast.LENGTH_LONG).show()
                }
            }
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(TextView(this@MainActivity).apply { text = "Category"; setTextColor(0xFFFFFFFF.toInt()) })
            addView(category); addView(title); addView(fullPackage); addView(autoFill)
            addView(stream)
            addView(detectMetadata)
            addView(poster); addView(readPoster)
            addView(metadataStatus)
             addView(description); addView(year); addView(genre); addView(rating)
            addView(industry); addView(language); addView(country); addView(tags); addView(featured); addView(trending)
            addView(mimeType); addView(headersJson); addView(drmJson); addView(clearKeyInput)
            addView(TextView(this@MainActivity).apply {
                text = "Security: playback settings and ClearKey values are stored in the encrypted private playback package, not in the public catalog. Never enter account passwords or unrelated private tokens."
                setTextColor(0xFFFFB86B.toInt())
                setPadding(0, dp(8), 0, dp(4))
            })
        }
        val scrollForm = ScrollView(this).apply {
            isFillViewport = true
            addView(form, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        AlertDialog.Builder(this).setTitle(if (editing == null) "ADD ONLINE LINK" else "EDIT ONLINE LINK")
            .setView(scrollForm).setNegativeButton("CANCEL", null).setPositiveButton("SAVE", null).create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val name = title.text.toString().trim()
                        val rawPackage = fullPackage.text.toString().trim()
                        val urlText = stream.text.toString().trim()
                        val headersText = headersJson.text.toString().trim()
                        val drmText = drmJson.text.toString().trim()
                        val headersObject = try { if (headersText.isBlank()) JSONObject() else JSONObject(headersText) }
                            catch (_: Exception) { Toast.makeText(this, "Headers must be valid JSON object.", Toast.LENGTH_LONG).show(); return@setOnClickListener }
                        val drmObject = try { if (drmText.isBlank()) JSONObject() else JSONObject(drmText) }
                            catch (_: Exception) { Toast.makeText(this, "DRM config must be valid JSON object.", Toast.LENGTH_LONG).show(); return@setOnClickListener }
                        val playback = try {
                            // Keep NOVA packages compatible and also accept raw external URLs.
                            // parseStreamInput separates supported DRM/header suffixes from the URL.
                            val input = rawPackage.ifBlank { urlText }
                            require(input.isNotBlank()) { "Paste a NOVA package or an HTTP/HTTPS stream URL." }
                            val parsedInput = parseStreamInput(input)
                            val packageObject = if (input.startsWith("NOVA_PLAYBACK_V1:")) JSONObject(input.removePrefix("NOVA_PLAYBACK_V1:"))
                                else JSONObject().put("url", parsedInput.manifestUrl)
                            if (packageObject.optString("url").isBlank() && packageObject.optString("streamUrl").isNotBlank()) {
                                packageObject.put("url", packageObject.optString("streamUrl"))
                            }
                            // Store only the clean manifest URL; the DRM suffix is moved into
                            // the encrypted playback package fields below.
                            packageObject.put("url", parsedInput.manifestUrl)
                            packageObject.remove("streamUrl")
                            val mergedHeaders = packageObject.optJSONObject("headers") ?: JSONObject()
                            parsedInput.headers.forEach { (header, value) -> mergedHeaders.put(header, value) }
                            headersObject.keys().forEach { header -> mergedHeaders.put(header, headersObject.optString(header)) }
                            if (mergedHeaders.length() > 0) packageObject.put("headers", mergedHeaders)
                            if (drmObject.length() > 0) packageObject.put("drm", drmObject)
                            if (mimeType.text.toString().trim().isNotBlank()) packageObject.put("mimeType", mimeType.text.toString().trim())
                            val clearKey = clearKeyInput.text.toString().trim()
                                .ifBlank { parsedInput.clearKey.orEmpty() }
                                .ifBlank { packageObject.optString("clearKey").takeUnless { it == "null" }.orEmpty() }
                            if (clearKey.isNotBlank()) {
                                require(parseClearKey(clearKey) != null) { "ClearKey must be a valid 32-hex KID:32-hex KEY pair." }
                                packageObject.put("clearKey", clearKey)
                            }
                            packageObject
                        } catch (e: Exception) {
                            Toast.makeText(this, e.message ?: "Invalid playback package or stream link.", Toast.LENGTH_LONG).show()
                            return@setOnClickListener
                        }
                        val privateUrl = playback.optString("url").ifBlank { playback.optString("streamUrl") }
                        val parsed = Uri.parse(privateUrl)
                        if (name.isBlank() || parsed.scheme !in listOf("http", "https") || parsed.host.isNullOrBlank()) {
                            Toast.makeText(this, "Title and valid HTTP(S) URL are required.", Toast.LENGTH_LONG).show()
                            return@setOnClickListener
                        }
                        val targetId = arrayOf("movies", "videos", "series")[category.selectedItemPosition]
                        val target = (0 until categories.length()).mapNotNull { categories.optJSONObject(it) }
                            .firstOrNull { it.optString("id") == targetId }
                        if (target == null) {
                            Toast.makeText(this, "Catalog category missing.", Toast.LENGTH_LONG).show()
                            return@setOnClickListener
                        }
                        val saved = editing?.second ?: JSONObject().put("id", "admin-" + java.util.UUID.randomUUID().toString())
                        val configId = saved.optString("playbackConfigId").ifBlank { saved.optString("id") }
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).text = "SAVING…"
                        Thread {
                            try {
                                privatePlaybackAdminRequest(endpoint, key, configId, playback)
                                runOnUiThread {
                                    saved.put("title", name).put("playbackConfigId", configId).put("enabled", true)
                                    saved.remove("streamUrl"); saved.remove("url"); saved.remove("uri")
                                    saved.remove("playbackPackage"); saved.remove("package")
                                    saved.remove("headers"); saved.remove("drm"); saved.remove("clearKey"); saved.remove("mimeType")
                                    val posterUrl = poster.text.toString().trim()
                                    if (posterUrl.isNotBlank()) saved.put("posterUrl", posterUrl) else saved.remove("posterUrl")
                                    if (posterHeaders.length() > 0) saved.put("posterHeaders", posterHeaders) else saved.remove("posterHeaders")
                                    val descriptionText = description.text.toString().trim()
                                    if (descriptionText.isNotBlank()) saved.put("description", descriptionText) else saved.remove("description")
                                    val yearText = year.text.toString().trim()
                                    if (yearText.isNotBlank()) saved.put("year", yearText) else saved.remove("year")
                                    val genreText = genre.text.toString().trim()
                                    if (genreText.isNotBlank()) saved.put("genre", genreText) else saved.remove("genre")
                                    val ratingText = rating.text.toString().trim()
                                    if (ratingText.isNotBlank()) saved.put("rating", ratingText) else saved.remove("rating")
                                    fun saveOptionalText(field: String, value: String) {
                                        val clean = value.trim()
                                        if (clean.isNotBlank()) saved.put(field, clean) else saved.remove(field)
                                    }
                                    saveOptionalText("industry", industry.text.toString())
                                    saveOptionalText("language", language.text.toString())
                                    saveOptionalText("country", country.text.toString())
                                    saveOptionalText("tags", tags.text.toString())
                                    saved.put("featured", featured.isChecked)
                                    saved.put("trending", trending.isChecked)
                                    if (editing != null && editing.first != targetId) {
                                        for (i in 0 until categories.length()) {
                                            val group = categories.optJSONObject(i) ?: continue
                                            if (group.optString("id") == editing.first) {
                                                val old = group.optJSONArray("items") ?: JSONArray()
                                                val kept = JSONArray()
                                                for (j in 0 until old.length()) if (old.getJSONObject(j).optString("id") != saved.optString("id")) kept.put(old.getJSONObject(j))
                                                group.put("items", kept)
                                            }
                                        }
                                    }
                                    if (editing == null || editing.first != targetId) target.put("items", (target.optJSONArray("items") ?: JSONArray()).put(saved))
                                    dialog.dismiss()
                                    Toast.makeText(this, "Private playback package encrypted and saved. Press PUBLISH to update catalog.", Toast.LENGTH_LONG).show()
                                    refresh()
                                }
                            } catch (e: Exception) {
                                runOnUiThread {
                                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).text = "SAVE"
                                    AlertDialog.Builder(this).setTitle("Private save failed")
                                        .setMessage(e.message ?: "Unknown error").setPositiveButton("OK", null).show()
                                }
                            }
                        }.start()

                    }
                }
            }.show()
    }

    private fun categoryLabelsForAdmin(): Array<String> = arrayOf("Movies", "Live TV & Sports", "Series")

    private fun publishAdminCatalog(endpoint: String, key: String, catalog: JSONObject, refresh: () -> Unit) {
        Thread {
            try {
                val result = adminRequest(endpoint, key, "PUT", catalog)
                val commit = result.optString("commit").takeIf { it.isNotBlank() && it != "null" }
                runOnUiThread {
                    AlertDialog.Builder(this)
                        .setTitle("PUBLISH SUCCESSFUL")
                        .setMessage(if (commit != null) "Catalog saved to GitHub.\nCommit: ${commit.take(12)}" else "Catalog saved to GitHub successfully.")
                        .setPositiveButton("OK", null)
                        .show()
                    refreshRemoteMediaCatalog()
                }
            } catch (e: Exception) {
                runOnUiThread { AlertDialog.Builder(this).setTitle("Publish failed")
                    .setMessage(e.message ?: "Unknown error").setPositiveButton("OK", null).show() }
            }
        }.start()
    }

    private fun showAboutScreen() {
        val info = packageManager.getPackageInfo(packageName, 0)
        val installedVersion = info.versionName ?: "Unknown"
        val installedCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 20, 28, 8) }
        panel.addView(TextView(this).apply { text = "ULTIMATE PLAYER"; textSize = 20f; typeface = android.graphics.Typeface.DEFAULT_BOLD; setTextColor(android.graphics.Color.WHITE) })
        panel.addView(TextView(this).apply { text = "Installed Version: $installedVersion (Build $installedCode)"; textSize = 14f; setTextColor(0xFFB8C0CC.toInt()); setPadding(0, 10, 0, 8) })
        val latestStatus = TextView(this).apply { text = "Latest Available Version: Tap Check for Updates"; textSize = 14f; setTextColor(0xFFB8C0CC.toInt()); setPadding(0, 4, 0, 12) }
        panel.addView(latestStatus)
        val downloadProgress = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        panel.addView(downloadProgress, LinearLayout.LayoutParams(-1, dp(8)).apply {
            topMargin = dp(4)
            bottomMargin = dp(8)
        })
        val downloadButton = Button(this).apply {
            text = "DOWNLOAD UPDATE"
            visibility = View.GONE
        }
        panel.addView(downloadButton)
        val checkButton = Button(this).apply {
            text = "CHECK FOR UPDATES"
            setOnClickListener { checkForAppUpdates(installedCode, installedVersion, latestStatus, this, downloadButton, downloadProgress) }
        }
        panel.addView(checkButton)

        panel.addView(Button(this).apply {
            text = "SHARE APP"
            setOnClickListener {
                val downloadLink = "https://github.com/BDM012395/Ultimate-Player/releases/latest/download/Ultimate-Player.apk"
                val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "Ultimate Player")
                    putExtra(android.content.Intent.EXTRA_TEXT, "Download Ultimate Player:\n$downloadLink")
                }
                startActivity(android.content.Intent.createChooser(sendIntent, "Share Ultimate Player"))
            }
        })
        val aboutDialog = AlertDialog.Builder(this).setTitle("About").setView(panel).setPositiveButton("CLOSE", null).create()
        aboutDialog.setOnShowListener {
            // Check automatically when About opens; the manual button remains available.
            checkForAppUpdates(installedCode, installedVersion, latestStatus, checkButton, downloadButton, downloadProgress)
        }
        aboutDialog.show()
    }

    private fun checkForAppUpdates(
        installedCode: Long,
        installedVersion: String,
        statusView: TextView,
        checkButton: Button,
        downloadButton: Button,
        downloadProgress: android.widget.ProgressBar
    ) {
        checkButton.isEnabled = false
        checkButton.text = "CHECKING..."
        downloadButton.visibility = View.GONE
        statusView.text = "Checking the official update server..."
        Thread {
            var connection: java.net.HttpURLConnection? = null
            try {
                // Fetch the public manifest directly with a cache-busting URL.
                val endpoint = "https://raw.githubusercontent.com/BDM012395/Ultimate-Player/main/latest.json?nocache=" + System.currentTimeMillis()
                connection = (java.net.URL(endpoint).openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    useCaches = false
                    connectTimeout = 15000
                    readTimeout = 20000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                    setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
                    setRequestProperty("Pragma", "no-cache")
                    setRequestProperty("User-Agent", "UltimatePlayer-UpdateChecker")
                }
                val responseCode = connection.responseCode
                if (responseCode !in 200..299) {
                    throw java.io.IOException("Update server HTTP $responseCode")
                }
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                if (body.isBlank()) throw IllegalStateException("Official update manifest is empty.")
                val manifest = JSONObject(body)
                val latestVersion = manifest.optString("version", "").trim()
                val targetPackage = manifest.optString("packageName", "").trim()
                val latestCode = manifest.optLong("versionCode", 0L)
                val apkUrl = manifest.optString("apkUrl", "").trim()
                val notes = manifest.optString("releaseNotes", "").trim()
                if (latestVersion.isBlank() || latestCode <= 0L || targetPackage != packageName || !apkUrl.startsWith("https://") || !apkUrl.startsWith("https://github.com/BDM012395/Ultimate-Player/releases/download/")) {
                    throw IllegalStateException("The official update manifest is invalid or belongs to a different app.")
                }
                runOnUiThread {
                    checkButton.isEnabled = true
                    checkButton.text = "CHECK AGAIN"
                    statusView.text = "Installed: v$installedVersion (build $installedCode)\nServer: v$latestVersion (build $latestCode)"
                    if (latestCode > installedCode) {
                        statusView.append("\nNEW UPDATE AVAILABLE\n$notes")
                        downloadButton.visibility = View.VISIBLE
                        downloadButton.text = "DOWNLOAD v$latestVersion"
                        downloadButton.setOnClickListener {
                            downloadAndInstallUpdate(apkUrl, downloadButton, statusView, downloadProgress)
                        }
                    } else {
                        statusView.append("\nYou are up to date.")
                        Toast.makeText(this, "You already have the latest version.", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                runOnUiThread {
                    checkButton.isEnabled = true
                    checkButton.text = "TRY AGAIN"
                    statusView.text = "Update check failed: $detail\nInstalled: v$installedVersion (build $installedCode)"
                    Toast.makeText(this, "Update check failed: $detail", Toast.LENGTH_LONG).show()
                }
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    private fun downloadAndInstallUpdate(
        apkUrl: String,
        button: Button,
        statusView: TextView,
        progressBar: android.widget.ProgressBar
    ) {
        button.isEnabled = false
        button.text = "STARTING DOWNLOAD..."
        progressBar.progress = 0
        progressBar.visibility = View.VISIBLE
        statusView.text = "Starting Android system download..."

        Thread {
            var downloadId = -1L
            try {
                val manager = getSystemService(DOWNLOAD_SERVICE) as android.app.DownloadManager
                val request = android.app.DownloadManager.Request(Uri.parse(apkUrl)).apply {
                    setTitle("Ultimate Player v0.9.53")
                    setDescription("Downloading app update")
                    setMimeType("application/vnd.android.package-archive")
                    setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setAllowedOverMetered(true)
                    setAllowedOverRoaming(false)
                    setDestinationInExternalFilesDir(
                        this@MainActivity,
                        android.os.Environment.DIRECTORY_DOWNLOADS,
                        "Ultimate-Player-v0.9.53.apk"
                    )
                }
                downloadId = manager.enqueue(request)
                val startedAt = android.os.SystemClock.elapsedRealtime()
                var lastUiUpdate = 0L
                var finished = false

                while (!finished) {
                    if (android.os.SystemClock.elapsedRealtime() - startedAt > 15L * 60L * 1000L) {
                        manager.remove(downloadId)
                        throw java.io.IOException("Download timed out after 15 minutes. Please retry.")
                    }
                    val query = android.app.DownloadManager.Query().setFilterById(downloadId)
                    manager.query(query)?.use { cursor ->
                        if (!cursor.moveToFirst()) throw java.io.IOException("System download record was not found.")
                        val status = cursor.getInt(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS))
                        val downloaded = cursor.getLong(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val total = cursor.getLong(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        val reason = cursor.getInt(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_REASON))
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastUiUpdate >= 500L || status == android.app.DownloadManager.STATUS_SUCCESSFUL || status == android.app.DownloadManager.STATUS_FAILED) {
                            lastUiUpdate = now
                            val percent = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
                            runOnUiThread {
                                if (percent >= 0) {
                                    progressBar.progress = percent
                                    button.text = "DOWNLOADING $percent%"
                                    statusView.text = "System download: $percent%\n${downloaded / (1024 * 1024)} MB of ${total / (1024 * 1024)} MB"
                                } else {
                                    button.text = "DOWNLOADING"
                                    statusView.text = "System download: ${downloaded / (1024 * 1024)} MB received"
                                }
                            }
                        }
                        when (status) {
                            android.app.DownloadManager.STATUS_SUCCESSFUL -> finished = true
                            android.app.DownloadManager.STATUS_FAILED -> {
                                val reasonText = when (reason) {
                                    android.app.DownloadManager.ERROR_CANNOT_RESUME -> "Cannot resume download"
                                    android.app.DownloadManager.ERROR_DEVICE_NOT_FOUND -> "Download storage unavailable"
                                    android.app.DownloadManager.ERROR_FILE_ERROR -> "Download file error"
                                    android.app.DownloadManager.ERROR_HTTP_DATA_ERROR -> "HTTP data error"
                                    android.app.DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough storage space"
                                    android.app.DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "Too many server redirects"
                                    android.app.DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "Unsupported HTTP response"
                                    android.app.DownloadManager.ERROR_UNKNOWN -> "Unknown system download error"
                                    else -> "Download failed (code $reason)"
                                }
                                throw java.io.IOException(reasonText)
                            }
                        }
                    } ?: throw java.io.IOException("Android Download Manager is unavailable.")
                    if (!finished) Thread.sleep(500L)
                }

                val updatesDir = java.io.File(cacheDir, "updates").apply { mkdirs() }
                val apkFile = java.io.File(updatesDir, "Ultimate-Player-update.apk")
                if (apkFile.exists()) apkFile.delete()
                manager.openDownloadedFile(downloadId).use { descriptor ->
                    java.io.FileInputStream(descriptor.fileDescriptor).use { input ->
                        java.io.FileOutputStream(apkFile).use { output ->
                            input.copyTo(output)
                            output.fd.sync()
                        }
                    }
                }
                if (!apkFile.isFile || apkFile.length() < 1024L) throw java.io.IOException("Downloaded APK is incomplete.")
                val validZip = java.io.FileInputStream(apkFile).use { input ->
                    val header = ByteArray(4)
                    input.read(header) == 4 && header[0] == 0x50.toByte() && header[1] == 0x4b.toByte()
                }
                if (!validZip) throw java.io.IOException("Downloaded file is not a valid APK archive.")

                runOnUiThread {
                    try {
                        progressBar.progress = 100
                        button.isEnabled = true
                        button.text = "INSTALL UPDATE"
                        statusView.append("\nDownload complete. Opening Android installer...")
                        val apkUri = androidx.core.content.FileProvider.getUriForFile(
                            this, "$packageName.fileprovider", apkFile
                        )
                        val installIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                            setDataAndType(apkUri, "application/vnd.android.package-archive")
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(installIntent)
                    } catch (e: Exception) {
                        button.isEnabled = true
                        button.text = "RETRY DOWNLOAD"
                        statusView.append("\nCould not start installer: ${e.message.orEmpty()}")
                    }
                }
            } catch (e: Exception) {
                if (downloadId >= 0L) {
                    runCatching { (getSystemService(DOWNLOAD_SERVICE) as android.app.DownloadManager).remove(downloadId) }
                }
                val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                runOnUiThread {
                    button.isEnabled = true
                    button.text = "RETRY DOWNLOAD"
                    statusView.append("\nUpdate download failed: $detail")
                    Toast.makeText(this, "Update download failed: $detail", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun openLatestDownloadPage() {
        val downloadUrl = "https://github.com/BDM012395/Ultimate-Player/releases/latest/download/Universal-Player-v0.7.1.apk"
        try { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(downloadUrl))) }
        catch (_: android.content.ActivityNotFoundException) {
            AlertDialog.Builder(this).setTitle("Browser not available").setMessage("Please open this link in your browser:\n$downloadUrl").setPositiveButton("OK", null).show()
        }
    }

    override fun onResume() {
        super.onResume()
        // CloudStream providers may call CommonActivity helpers (dialogs, toasts,
        // activity-bound APIs). Bind the live host Activity on the main thread;
        // ExtensionRuntime loads providers from background workers using applicationContext.
        com.lagradost.cloudstream3.CommonActivity.setActivityInstance(this)
        // CloudStream app code expects Globals.updateTv() to run during Activity startup.
        // Without it, layoutId stays INVALID and providers that inspect PHONE/TV can fail.
        com.lagradost.cloudstream3.ui.settings.Globals.run { this@MainActivity.updateTv() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) updatePictureInPictureParams()
        val spinner = findViewById<Spinner?>(R.id.home_provider_spinner) ?: return
        homeSearchExecutor.execute {
            val names = runCatching {
                ExtensionRuntime.loadInstalled(this@MainActivity)
                ExtensionRuntime.providerInfo()
            }.getOrDefault(emptyList())
            val providerInfos = names.distinctBy { it.name }.sortedBy { it.name }
            homeProviderNames = providerInfos.map { it.name }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val choices = listOf(
                ExtensionRuntime.ProviderInfo("None", null, "Do not load provider homepage"),
                ExtensionRuntime.ProviderInfo("All Providers", null, "All installed providers")
            ) + providerInfos
                val adapter = object : ArrayAdapter<ExtensionRuntime.ProviderInfo>(
                    this, android.R.layout.simple_spinner_item, choices
                ) {
                    private fun row(position: Int, convertView: View?): View {
                        val info = getItem(position) ?: choices.first()
                        val container = (convertView as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = android.view.Gravity.CENTER_VERTICAL
                            setPadding(dp(8), dp(5), dp(8), dp(5))
                        }
                        container.removeAllViews()
                        val icon = ImageView(this@MainActivity).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            setBackgroundColor(0xFF303846.toInt())
                        }
                        container.addView(icon, LinearLayout.LayoutParams(dp(32), dp(32)))
                        info.iconUrl?.takeIf { it.isNotBlank() }?.let { icon.load(it) {
                            crossfade(true)
                            placeholder(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                            error(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                        } }
                        container.addView(TextView(this@MainActivity).apply {
                            text = info.name
                            textSize = 14f
                            setTextColor(0xFFFFFFFF.toInt())
                            setPadding(dp(10), 0, 0, 0)
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        return container
                    }
                    override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View = row(position, convertView)
                    override fun getDropDownView(position: Int, convertView: View?, parent: android.view.ViewGroup): View = row(position, convertView)
                }
                spinner.adapter = adapter
                val selected = homeProviderPrefs.getString("selected_provider", "All Providers") ?: "All Providers"
                spinner.setSelection(choices.indexOfFirst { it.name == selected }.coerceAtLeast(0), false)
            }
        }
    }

    private fun showBrandSplash() {
        // Full-bleed Radha-Krishna artwork is the app's opening brand identity.
        val splash = FrameLayout(this).apply { isClickable = true }
        splash.addView(ImageView(this).apply {
            setImageResource(R.drawable.rk_background)
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Radha Krishna"
        }, FrameLayout.LayoutParams(-1, -1))
        splash.addView(View(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x33200B35, 0xB3000715.toInt(), 0xD9000715.toInt())
            )
        }, FrameLayout.LayoutParams(-1, -1))
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding(dpSplash(24), dpSplash(28), dpSplash(24), dpSplash(28))
        }
        content.addView(ImageView(this).apply {
            setImageResource(R.drawable.rk_icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Radha Krishna"
        }, LinearLayout.LayoutParams(dpSplash(112), dpSplash(112)))
        content.addView(TextView(this).apply {
            text = "ULTIMATE PLAYER"
            textSize = 27f
            letterSpacing = 0.09f
            gravity = android.view.Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(android.graphics.Color.WHITE)
            setShadowLayer(dpSplash(8).toFloat(), 0f, dpSplash(2).toFloat(), 0xCC000000.toInt())
            setPadding(0, dpSplash(20), 0, dpSplash(8))
        })
        content.addView(TextView(this).apply {
            text = "राधे राधे"
            textSize = 17f
            gravity = android.view.Gravity.CENTER
            setTextColor(0xFFFFD98A.toInt())
            letterSpacing = 0.12f
        })
        splash.addView(content, FrameLayout.LayoutParams(-1, -1, android.view.Gravity.CENTER))
        rootFrame.addView(splash, FrameLayout.LayoutParams(-1, -1))
        splash.postDelayed({
            splash.animate().alpha(0f).setDuration(450)
                .withEndAction { (splash.parent as? android.view.ViewGroup)?.removeView(splash) }.start()
        }, 2100)
    }
    private fun dpSplash(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun installGestureIndicator() {
        val symbol = TextView(this).apply {
            textSize = 18f
            setTextColor(android.graphics.Color.WHITE)
            gravity = android.view.Gravity.CENTER
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 50
            rotation = -90f
            progressTintList = android.content.res.ColorStateList.valueOf(0xFF9B8CFF.toInt())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFF555B63.toInt())
        }
        val value = TextView(this).apply {
            textSize = 11f
            setTextColor(android.graphics.Color.WHITE)
            gravity = android.view.Gravity.CENTER
        }
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding(dp(10), dp(12), dp(10), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xCC17191D.toInt())
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), 0x665FFFFFFF.toInt())
            }
            visibility = View.GONE
            elevation = dp(10).toFloat()
            tag = symbol
        }
        overlay.addView(symbol, LinearLayout.LayoutParams(dp(34), dp(28)))
        overlay.addView(bar, LinearLayout.LayoutParams(dp(74), dp(12)).apply {
            topMargin = dp(8)
            bottomMargin = dp(8)
        })
        overlay.addView(value, LinearLayout.LayoutParams(dp(42), dp(20)))
        playerContainer.addView(overlay, FrameLayout.LayoutParams(dp(64), dp(142), android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START).apply { leftMargin = dp(14) })
        gestureIndicator = overlay
        gestureIndicatorValue = value
        gestureIndicatorBar = bar
    }

    private fun showGestureIndicator(symbol: String, percent: Int) {
        val indicator = gestureIndicator ?: return
        (indicator.tag as? TextView)?.text = symbol
        gestureIndicatorValue?.text = "$percent%"
        gestureIndicatorBar?.progress = percent.coerceIn(0, 100)
        val params = indicator.layoutParams as FrameLayout.LayoutParams
        params.gravity = android.view.Gravity.CENTER_VERTICAL or if (symbol == "☼") android.view.Gravity.START else android.view.Gravity.END
        params.leftMargin = if (symbol == "☼") dp(14) else 0
        params.rightMargin = if (symbol == "♪") dp(14) else 0
        indicator.layoutParams = params
        gestureUiHandler.removeCallbacks(hideGestureIndicator)
        indicator.visibility = View.VISIBLE
        gestureUiHandler.postDelayed(hideGestureIndicator, 900)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun dpGestureThreshold(): Float = 24f * resources.displayMetrics.density


    private fun scheduleLinkHealthChecks() {
        val constraints = androidx.work.Constraints.Builder()
            .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build()
        val request = androidx.work.PeriodicWorkRequestBuilder<LinkHealthWorker>(12, java.util.concurrent.TimeUnit.HOURS)
            .setConstraints(constraints).build()
        androidx.work.WorkManager.getInstance(applicationContext).enqueueUniquePeriodicWork(
            "universal_player_link_health_check",
            androidx.work.ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    private fun showLinkHealthReport() {
        val prefs = getSharedPreferences("link_health_state", MODE_PRIVATE)
        val report = prefs.getString("last_removed_report", "").orEmpty()
        if (report.isBlank()) return
        prefs.edit().remove("last_removed_report").apply()
        android.os.Handler(mainLooper).postDelayed({
            if (!isFinishing && !isDestroyed) AlertDialog.Builder(this)
                .setTitle("Link checker — हटाए गए लिंक")
                .setMessage(report)
                .setPositiveButton("ठीक है", null).show()
        }, 900)
    }

    private fun loadLocalLibrary() {
        libraryEntries.clear()
        try {
            val array = JSONArray(libraryPrefs.getString("entries", "[]") ?: "[]")
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                libraryEntries.add(LibraryEntry(
                    item.optString("title"), item.optString("uri"),
                    item.optString("category", "Movies & Videos"), item.optBoolean("playlist", false), item.optString("logo", ""), item.optString("language", "Other"), item.optString("source", "user"), item.optString("seriesName", ""), item.optString("seasonName", ""), item.optInt("episodeNumber", 0)
                ))
            }
        } catch (_: Exception) { libraryEntries.clear() }
    }

    // Fetch the remotely managed Live Sports list every time the app opens.
    // The list can be updated online without publishing a new APK.
    // A tiny manifest is checked at every launch. Large M3U files are fetched only
    // when their version changes; the full public IPTV catalogue remains daily-only.
    private fun checkOnlineCatalogUpdates() {
        Thread {
            // Always refresh Live Sports once on app launch. This is independent of
            // catalog-version changes so online list edits appear without an APK update.
            refreshOnlineLiveSports(force = true)
            try {
                val endpoint = "https://raw.githubusercontent.com/BDM012395/Universal-Player-Updates/main/catalog-version.json?nocache=" + System.currentTimeMillis()
                val connection = java.net.URL(endpoint).openConnection()
                connection.useCaches = false
                connection.setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
                connection.setRequestProperty("Pragma", "no-cache")
                connection.connectTimeout = 10000
                connection.readTimeout = 12000
                val manifest = JSONObject(connection.getInputStream().bufferedReader().use { it.readText() })
                val iptvVersion = manifest.optInt("iptvVersion", 0)
                val sportsVersion = manifest.optInt("sportsVersion", 0)
                val extraVersion = manifest.optInt("extraIptvVersion", 0)
                val prefs = getSharedPreferences("iptv_refresh_control", MODE_PRIVATE)
                // A stored version number alone is not proof that the playlist is present.
                // If the local catalogue is missing, fetch it even when the manifest version is unchanged.
                val hasOwnOnlinePlaylist = libraryEntries.any { it.category.startsWith("IPTV: ") && it.source == "remote_base" }
                if (iptvVersion > prefs.getInt("iptv_catalog_version", 0) || !hasOwnOnlinePlaylist) {
                    refreshOnlineIptvPlaylist(force = true, catalogVersion = iptvVersion)
                }
                // Live Sports is refreshed unconditionally above on every app launch.
                // Keep the stored version for diagnostics/compatibility with older builds.
                if (extraVersion > prefs.getInt("extra_m3u_catalog_version", 0)) {
                    refreshOnlineExtraIptvPlaylist(force = true, catalogVersion = extraVersion)
                }
            } catch (_: Exception) {
                // Keep all last-known-good lists; retry the small manifest on next app launch.
            }
        }.start()
    }

    // The shared server-side checker builds this playlist from the configured India and global IPTV sources.
    // The app consumes only the cleaned online catalog; it does not health-check phone-library entries.
    private fun refreshOnlineIptvPlaylist(force: Boolean = false, catalogVersion: Int? = null) {
        val refreshPrefs = getSharedPreferences("iptv_refresh_control", MODE_PRIVATE)
        if (!force && catalogVersion == null && refreshPrefs.getInt("iptv_catalog_version", 0) > 0) return
        Thread {
            try {
                val endpoint = "https://raw.githubusercontent.com/BDM012395/Universal-Player-Updates/main/iptv.m3u?nocache=" + System.currentTimeMillis()
                val connection = java.net.URL(endpoint).openConnection()
                connection.useCaches = false
                connection.setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
                connection.setRequestProperty("Pragma", "no-cache")
                connection.connectTimeout = 15000
                connection.readTimeout = 35000
                val playlistText = connection.getInputStream().bufferedReader().use { it.readText() }
                // The shared catalogue often omits group-title. Resolve channel IDs through
                // the upstream metadata file so News, Music, Movies, Entertainment, Kids,
                // Sports, Documentary and other categories remain distinct in the app.
                val channelMeta = HashMap<String, Pair<String, String>>()
                try {
                    val metadataUrl = "https://raw.githubusercontent.com/gnaidu05/iptv/main/playlists/channel-meta.json"
                    val metaConnection = java.net.URL(metadataUrl).openConnection()
                    metaConnection.connectTimeout = 12000
                    metaConnection.readTimeout = 18000
                    val root = JSONObject(metaConnection.getInputStream().bufferedReader().use { it.readText() })
                    val channels = root.optJSONObject("channels")
                    if (channels != null) {
                        val keys = channels.keys()
                        while (keys.hasNext()) {
                            val id = keys.next()
                            val item = channels.optJSONObject(id) ?: continue
                            val language = item.optJSONArray("langs")?.optString(0).orEmpty()
                            val category = item.optJSONArray("cats")?.optString(0).orEmpty()
                            channelMeta[id.substringBefore('@').lowercase()] = category to language
                        }
                    }
                } catch (_: Exception) { }
                val parsed = parseM3u(playlistText, Uri.parse(endpoint), channelMeta)
                if (parsed.isEmpty()) throw IllegalStateException("Online IPTV catalog में कोई verified channel नहीं मिला।")
                runOnUiThread {
                    // Replace the previous online base catalog while preserving the separately managed extra M3U.
                    saveImportedPlaylist(playlistText, Uri.parse(endpoint), channelMeta, isIptvScreen, "remote_base")
                    if (catalogVersion != null) {
                        refreshPrefs.edit().putInt("iptv_catalog_version", catalogVersion).apply()
                    }
                    status.text = "Online IPTV catalog updated: ${parsed.size} verified channel(s)."
                }
            } catch (e: Exception) {
                // Keep last-known-good display list if the online catalog cannot be fetched.
                runOnUiThread { status.text = "Online IPTV catalog refresh failed; previous channels kept." }
            }
        }.start()
    }

    private fun refreshOnlineLiveSports(force: Boolean = false, catalogVersion: Int? = null) {
        val refreshPrefs = getSharedPreferences("iptv_refresh_control", MODE_PRIVATE)
        if (!force && catalogVersion == null && refreshPrefs.getInt("sports_catalog_version", 0) > 0) return
        Thread {
            try {
                val endpoint = "https://raw.githubusercontent.com/BDM012395/Universal-Player-Updates/main/sports.json?nocache=" + System.currentTimeMillis()
                val connection = java.net.URL(endpoint).openConnection()
                connection.useCaches = false
                connection.setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
                connection.setRequestProperty("Pragma", "no-cache")
                connection.connectTimeout = 12000
                connection.readTimeout = 18000
                val root = JSONObject(connection.getInputStream().bufferedReader().use { it.readText() })
                val items = root.optJSONArray("items") ?: JSONArray()
                val refreshed = mutableListOf<LibraryEntry>()
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val title = item.optString("title").trim()
                    val streamUrl = item.optString("url").trim()
                    val parsed = Uri.parse(streamUrl)
                    if (title.isBlank() || parsed.scheme !in listOf("http", "https") || parsed.host.isNullOrBlank()) continue
                    refreshed.add(LibraryEntry(title, streamUrl, "Live Sports", false, "__remote_sports__", "Online"))
                }
                runOnUiThread {
                    libraryEntries.removeAll { it.category == "Live Sports" && it.logo == "__remote_sports__" }
                    libraryEntries.addAll(0, refreshed)
                    saveLocalLibrary()
                    if (catalogVersion != null) refreshPrefs.edit().putInt("sports_catalog_version", catalogVersion).apply()
                    status.text = if (refreshed.isEmpty()) "Live Sports online list is empty."
                        else "Live Sports updated: ${refreshed.size} match(es) available."
                    // Also surface protected live entries from the private Worker catalog
                    // in Live Sports. DRM packages never need to be placed in public sports.json.
                    refreshRemoteMediaCatalog {
                        val catalogSports = remoteMediaEntries.filter { it.category == "Live TV & Sports" }
                        libraryEntries.removeAll { it.category == "Live Sports" && it.logo == "__remote_media_sports__" }
                        libraryEntries.addAll(0, catalogSports.map {
                            LibraryEntry(it.title, it.playbackValue, "Live Sports", false, "__remote_media_sports__", "Online")
                        })
                        saveLocalLibrary()
                    }
                }
            } catch (e: Exception) {
                // Keep the last successful online sports list available if refresh fails.
                runOnUiThread {
                    status.text = "Live Sports refresh failed; saved matches are unchanged."
                }
            }
        }.start()
    }

    private fun saveLocalLibrary() {
        val array = JSONArray()
        libraryEntries.forEach { entry ->
            array.put(JSONObject().put("title", entry.title).put("uri", entry.uri)
                .put("category", entry.category).put("playlist", entry.isPlaylist).put("logo", entry.logo).put("language", entry.language).put("source", entry.source).put("seriesName", entry.seriesName).put("seasonName", entry.seasonName).put("episodeNumber", entry.episodeNumber))
        }
        libraryPrefs.edit().putString("entries", array.toString()).apply()
    }

    private fun addLibraryEntry(entry: LibraryEntry) {
        libraryEntries.removeAll { it.uri == entry.uri }
        libraryEntries.add(0, entry)
        saveLocalLibrary()
        status.text = "${entry.title} — library में सेव हो गया।"
    }

    private data class LinkPreview(val title: String, val description: String, val image: String, val category: String)

    private fun detectLinkMetadata(rawUrl: String): LinkPreview {
        val connection = URL(rawUrl).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = 9000
        connection.readTimeout = 9000
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
        connection.setRequestProperty("Accept", "text/html,application/vnd.apple.mpegurl,application/x-mpegURL,text/plain,*/*")
        try {
            val body = connection.inputStream.bufferedReader().use { it.readText().take(1_500_000) }
            fun meta(vararg keys: String): String {
                for (key in keys) {
                    val k = Regex.escape(key)
                    val patterns = listOf(
                        Regex("<meta[^>]+(?:property|name)\\s*=\\s*['\"]$k['\"][^>]+content\\s*=\\s*['\"]([^'\"]+)['\"][^>]*>", RegexOption.IGNORE_CASE),
                        Regex("<meta[^>]+content\\s*=\\s*['\"]([^'\"]+)['\"][^>]+(?:property|name)\\s*=\\s*['\"]$k['\"][^>]*>", RegexOption.IGNORE_CASE)
                    )
                    for (p in patterns) p.find(body)?.groupValues?.getOrNull(1)?.let {
                        return android.text.Html.fromHtml(it, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()
                    }
                }
                return ""
            }
            var title = meta("og:title", "twitter:title")
            if (title.isBlank()) title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(body)?.groupValues?.getOrNull(1)?.let { android.text.Html.fromHtml(it, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim() }.orEmpty()
            val description = meta("og:description", "description", "twitter:description")
            var image = meta("og:image", "og:image:url", "twitter:image")
            if (image.startsWith("//")) image = "https:$image"
            else if (image.startsWith("/")) image = URL(URL(rawUrl), image).toString()
            if (title.isBlank() && rawUrl.substringBefore('?').endsWith(".m3u8", true)) {
                title = Regex("""#EXT-X-SESSION-DATA:[^\r\n]*DATA-ID=["'][^"']*(?:title|name)[^"']*["'][^\r\n]*VALUE=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(body)?.groupValues?.getOrNull(1).orEmpty()
            }
            if (title.isBlank()) title = URL(rawUrl).host.removePrefix("www.")
            val search = "$title $description $rawUrl".lowercase()
            val category = when {
                listOf("cricket", "football", "soccer", "match", "sports", "ipl", "t20", "india vs", "sri lanka").any { search.contains(it) } -> "Live Sports"
                listOf("series", "season", "episode").any { search.contains(it) } -> "Series"
                listOf("movie", "film", "cinema", "trailer").any { search.contains(it) } -> "Movies"
                else -> "IPTV"
            }
            return LinkPreview(title.take(120), description.take(400), image, category)
        } finally { connection.disconnect() }
    }

    private fun showAddLinkDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 8, 28, 0) }
        val linkInput = EditText(this).apply {
            hint = "Stream URL paste करें"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 2; maxLines = 5; setSingleLine(false)
        }
        val detectButton = Button(this).apply { text = "लिंक से जानकारी पहचानें"; isAllCaps = false }
        val titleInput = EditText(this).apply { hint = "नाम अपने-आप आएगा (बदल भी सकते हैं)"; setSingleLine(true) }
        val category = Spinner(this)
        val categories = listOf("Live Sports", "Movies", "Series", "IPTV")
        category.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, categories)
        val destination = Spinner(this)
        val destinations = listOf("इस डिवाइस में सेव करें", "GitHub ऑनलाइन कैटलॉग में Publish करें", "Cloudflare Admin Catalog में Publish करें")
        destination.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, destinations)
        val destinationHint = TextView(this).apply {
            text = "GitHub: Live Sports → sports.json, IPTV → iptv.m3u. Movies/Series के लिए Cloudflare Admin Catalog चुनें।"
            textSize = 12f; setTextColor(0xFFC9C6D6.toInt()); setPadding(0, dp(4), 0, dp(4))
        }
        val seriesInput = EditText(this).apply { hint = "Series का नाम"; setSingleLine(true) }
        val seasonInput = EditText(this).apply { hint = "Season (जैसे Season 1)"; setSingleLine(true) }
        val episodeInput = EditText(this).apply { hint = "Episode नंबर"; inputType = InputType.TYPE_CLASS_NUMBER; setSingleLine(true) }
        fun updateSeriesFields() {
            val visible = categories.getOrNull(category.selectedItemPosition) == "Series"
            seriesInput.visibility = if (visible) View.VISIBLE else View.GONE
            seasonInput.visibility = if (visible) View.VISIBLE else View.GONE
            episodeInput.visibility = if (visible) View.VISIBLE else View.GONE
        }
        category.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) { updateSeriesFields() }
        }
        val previewStatus = TextView(this).apply {
            text = "लिंक डालकर Auto Detect दबाएँ। उपलब्ध नाम, इमेज और कैटेगरी अपने-आप भरेंगे।"
            textSize = 12f; setTextColor(0xFFC9C6D6.toInt()); setPadding(0, dp(6), 0, dp(6))
        }
        box.addView(linkInput); box.addView(detectButton); box.addView(titleInput); box.addView(category)
        box.addView(destination); box.addView(destinationHint)
        box.addView(seriesInput); box.addView(seasonInput); box.addView(episodeInput); box.addView(previewStatus)
        updateSeriesFields()
        detectButton.setOnClickListener {
            val raw = linkInput.text.toString().trim()
            if (!raw.startsWith("http://", true) && !raw.startsWith("https://", true)) {
                linkInput.error = "पहले सही HTTP/HTTPS लिंक डालें"; return@setOnClickListener
            }
            detectButton.isEnabled = false
            previewStatus.text = "लिंक की जानकारी खोजी जा रही है…"
            Thread {
                try {
                    val info = detectLinkMetadata(raw)
                    runOnUiThread {
                        titleInput.setText(info.title)
                        category.setSelection(categories.indexOf(info.category).coerceAtLeast(0))
                        titleInput.tag = info.image
                        previewStatus.text = buildString {
                            append("पहचाना गया: \${info.title}")
                            if (info.description.isNotBlank()) append("\n\${info.description}")
                            append(if (info.image.isNotBlank()) "\nपोस्टर/इमेज मिली।" else "\nइमेज नहीं मिली; डिफॉल्ट इमेज रहेगी।")
                        }
                        detectButton.isEnabled = true
                    }
                } catch (_: Exception) {
                    runOnUiThread {
                        previewStatus.text = "इस लिंक से जानकारी नहीं मिली। नाम/कैटेगरी खुद भर सकते हैं।"
                        detectButton.isEnabled = true
                    }
                }
            }.start()
        }
        AlertDialog.Builder(this).setTitle("Add to Entertainment Library").setView(box)
            .setPositiveButton("SAVE", null).setNegativeButton("CANCEL", null).create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val title = titleInput.text.toString().trim()
                        val link = linkInput.text.toString().trim()
                        if (title.isBlank()) { titleInput.error = "Auto Detect करें या नाम लिखें"; return@setOnClickListener }
                        val parsed = try { parseStreamInput(link) } catch (e: Exception) {
                            linkInput.error = e.message ?: "Playback package पढ़ा नहीं जा सका"; return@setOnClickListener
                        }
                        val parsedUri = Uri.parse(parsed.manifestUrl)
                        if (parsedUri.scheme !in listOf("http", "https") || parsedUri.host.isNullOrBlank()) {
                            linkInput.error = "Valid http/https stream URL डालें"; return@setOnClickListener
                        }
                        val isPackage = link.startsWith("NOVA_PLAYBACK_V1:")
                        val isPlaylist = !isPackage && (parsed.manifestUrl.substringBefore('?').endsWith(".m3u", true) ||
                            parsed.manifestUrl.substringBefore('?').endsWith(".m3u8", true))
                        val selectedCategory = categories[category.selectedItemPosition]
                        val seriesName = if (selectedCategory == "Series") seriesInput.text.toString().trim().ifBlank { title } else ""
                        val seasonName = if (selectedCategory == "Series") seasonInput.text.toString().trim().ifBlank { "Season 1" } else ""
                        val episodeNumber = if (selectedCategory == "Series") episodeInput.text.toString().trim().toIntOrNull() ?: 0 else 0
                        if (selectedCategory == "Series" && episodeNumber <= 0) {
                            episodeInput.error = "Episode नंबर डालें"
                            return@setOnClickListener
                        }
                        when (destination.selectedItemPosition) {
                            1 -> {
                                if (selectedCategory !in listOf("Live Sports", "IPTV")) {
                                    Toast.makeText(this, "GitHub sports.json और IPTV playlist के लिए है। Movies/Series हेतु Cloudflare चुनें।", Toast.LENGTH_LONG).show()
                                    return@setOnClickListener
                                }
                                if (isPackage) { linkInput.error = "GitHub public playlists में NOVA package नहीं भेजा जा सकता।"; return@setOnClickListener }
                                dialog.dismiss()
                                publishGitHubLink(selectedCategory, title, parsed.manifestUrl)
                            }
                            2 -> {
                                dialog.dismiss()
                                val prefill = JSONObject().put("title", title).put("streamUrl", parsed.manifestUrl)
                                    .put("category", when (selectedCategory) { "Movies" -> "movies"; "Series" -> "series"; else -> "videos" })
                                    .put("posterUrl", titleInput.tag as? String ?: "")
                                showCatalogAdmin(prefill)
                            }
                            else -> {
                                addLibraryEntry(LibraryEntry(title, link, selectedCategory, isPlaylist, titleInput.tag as? String ?: "", "Other", "user", seriesName, seasonName, episodeNumber))
                                dialog.dismiss()
                            }
                        }
                    }
                }
                dialog.show()
            }
    }

    private fun queryDisplayName(uri: Uri): String {
        var name: String? = null
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) name = cursor.getString(index)
                }
            }
        } catch (_: Exception) { }
        return name?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "Imported media"
    }

    private fun keepUriPermission(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) { }
    }

    private fun importPlaylist(uri: Uri) {
        keepUriPermission(uri)
        try {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: throw IllegalStateException("Playlist file पढ़ी नहीं जा सकी।")
            saveImportedPlaylist(text, uri)
        } catch (e: Exception) {
            status.text = "Playlist import error: ${e.message.orEmpty()}"
        }
    }

    private fun saveImportedPlaylist(text: String, base: Uri, channelMeta: Map<String, Pair<String, String>> = emptyMap(), showScreen: Boolean = true, sourceTag: String = "user") {
        val parsed = parseM3u(text, base, channelMeta)
        if (parsed.isEmpty()) {
            status.text = "इस M3U में कोई channel नहीं मिला।"
            return
        }
        val newEntries = parsed.map { channel ->
            LibraryEntry(channel.first, channel.second, "IPTV: ${channel.third}", false, channel.fourth, channel.fifth, sourceTag)
        }
        // Replace only the catalogue that initiated this refresh. User-imported playlists,
        // external-app links and other IPTV sources must never be erased by a remote refresh.
        if (sourceTag != "user") {
            libraryEntries.removeAll { it.category.startsWith("IPTV: ") && it.source == sourceTag }
        }
        val existingUris = libraryEntries.map { it.uri }.toHashSet()
        libraryEntries.addAll(0, newEntries.filter { it.uri !in existingUris })
        saveLocalLibrary()
        status.text = "${newEntries.size} IPTV channels आपकी NOVA Library में सेव हो गए।"
        if (showScreen) showIptvCategories()
    }

    private var iptvScreenContainer: LinearLayout? = null
    private var iptvOriginalScrollParent: android.view.ViewGroup? = null
    private var iptvSelectedCategory: String? = null
    private var isIptvScreen = false
    private var iptvRefreshError: String? = null

    // India-first native-player playlists, refreshed once per local calendar day.
    private fun loadIndiaFreeTvPlaylist(force: Boolean = false) {
        val refreshPrefs = getSharedPreferences("iptv_refresh_control", MODE_PRIVATE)
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        if (!force && refreshPrefs.getString("base_m3u_last_success_day", "") == today) {
            status.text = "IPTV playlists already refreshed today."
            return
        }
        val sources = listOf(
            "https://raw.githubusercontent.com/gnaidu05/iptv/main/playlists/india-active.m3u",
            "https://raw.githubusercontent.com/gnaidu05/iptv/main/playlists/india-active-http.m3u",
            "https://raw.githubusercontent.com/gnaidu05/iptv/main/playlists/india-geo.m3u",
            "https://iptv-org.github.io/iptv/countries/in.m3u"
        )
        // Global sports playlist is used only for cricket-focused channels, never for all foreign sports channels.
        val globalCricketSource = "https://iptv-org.github.io/iptv/categories/sports.m3u"
        val cricketNamePattern = Regex("cricket|willow", RegexOption.IGNORE_CASE)
        val metadataUrl = "https://raw.githubusercontent.com/gnaidu05/iptv/main/playlists/channel-meta.json"
        iptvRefreshError = null
        status.text = "Indian channels और global cricket feeds लोड हो रहे हैं…"
        Thread {
            try {
                val seen = HashSet<String>()
                val merged = StringBuilder("#EXTM3U\n")
                var loadedSources = 0
                for (source in sources) {
                    try {
                        val connection = java.net.URL(source).openConnection()
                        connection.connectTimeout = 15000
                        connection.readTimeout = 25000
                        val playlist = connection.getInputStream().bufferedReader().use { it.readLines() }
                        var block = mutableListOf<String>()
                        var addedFromSource = false
                        for (raw in playlist) {
                            val line = raw.trim()
                            if (line.isEmpty() || line.startsWith("#EXTM3U")) continue
                            if (line.startsWith("#EXTINF", true)) block = mutableListOf(line)
                            else if (line.startsWith("#")) { if (block.isNotEmpty()) block.add(line) }
                            else if (line.startsWith("http://", true) || line.startsWith("https://", true)) {
                                if (seen.add(line)) {
                                    block.forEach { merged.append(it).append('\n') }
                                    merged.append(line).append('\n')
                                    addedFromSource = true
                                }
                                block = mutableListOf()
                            }
                        }
                        if (addedFromSource) loadedSources++
                    } catch (_: Exception) { }
                }
                // From the global sports catalogue, import only explicitly cricket-branded feeds.
                try {
                    val connection = java.net.URL(globalCricketSource).openConnection()
                    connection.connectTimeout = 15000
                    connection.readTimeout = 25000
                    val playlist = connection.getInputStream().bufferedReader().use { it.readLines() }
                    var block = mutableListOf<String>()
                    var isCricketEntry = false
                    var addedCricket = false
                    for (raw in playlist) {
                        val line = raw.trim()
                        if (line.isEmpty() || line.startsWith("#EXTM3U")) continue
                        if (line.startsWith("#EXTINF", true)) {
                            block = mutableListOf(line)
                            isCricketEntry = cricketNamePattern.containsMatchIn(line)
                        } else if (line.startsWith("#")) {
                            if (block.isNotEmpty()) block.add(line)
                        } else if (line.startsWith("http://", true) || line.startsWith("https://", true)) {
                            if (isCricketEntry && seen.add(line)) {
                                val sportsBlock = block.map { item ->
                                    if (item.startsWith("#EXTINF", true)) {
                                        val groupTitleRegex = Regex("group-title=\"[^\"]*\"", RegexOption.IGNORE_CASE)
                                        if (groupTitleRegex.containsMatchIn(item))
                                            item.replace(groupTitleRegex, "group-title=\"Sports\"")
                                        else item.replaceFirst(",", " group-title=\"Sports\",")
                                    } else item
                                }
                                sportsBlock.forEach { merged.append(it).append('\n') }
                                merged.append(line).append('\n')
                                addedCricket = true
                            }
                            block = mutableListOf()
                            isCricketEntry = false
                        }
                    }
                    if (addedCricket) loadedSources++
                } catch (_: Exception) { }
                // Import the global IPTV-org music category and expose it inside IPTV as Music.
                // Each entry is relabelled so the app's category parser places it under Music.
                try {
                    val musicSource = "https://iptv-org.github.io/iptv/categories/music.m3u"
                    val connection = java.net.URL(musicSource).openConnection()
                    connection.connectTimeout = 15000
                    connection.readTimeout = 25000
                    val playlist = connection.getInputStream().bufferedReader().use { it.readLines() }
                    var block = mutableListOf<String>()
                    var addedMusic = false
                    for (raw in playlist) {
                        val line = raw.trim()
                        if (line.isEmpty() || line.startsWith("#EXTM3U")) continue
                        if (line.startsWith("#EXTINF", true)) {
                            val groupRegex = Regex("group-title=\"[^\"]*\"", RegexOption.IGNORE_CASE)
                            val musicInfo = if (groupRegex.containsMatchIn(line)) line.replace(groupRegex, "group-title=\"Music\"")
                                else line.replaceFirst(",", " group-title=\"Music\",")
                            block = mutableListOf(musicInfo)
                        } else if (line.startsWith("#")) {
                            if (block.isNotEmpty()) block.add(line)
                        } else if (line.startsWith("http://", true) || line.startsWith("https://", true)) {
                            if (seen.add(line)) {
                                block.forEach { merged.append(it).append('\n') }
                                merged.append(line).append('\n')
                                addedMusic = true
                            }
                            block = mutableListOf()
                        }
                    }
                    if (addedMusic) loadedSources++
                } catch (_: Exception) { }
                if (seen.isEmpty()) throw IllegalStateException("किसी भी source से channel list नहीं मिली।")
                val channelMeta = HashMap<String, Pair<String, String>>()
                try {
                    val connection = java.net.URL(metadataUrl).openConnection()
                    connection.connectTimeout = 12000
                    connection.readTimeout = 18000
                    val root = JSONObject(connection.getInputStream().bufferedReader().use { it.readText() })
                    val channels = root.optJSONObject("channels")
                    if (channels != null) {
                        val keys = channels.keys()
                        while (keys.hasNext()) {
                            val id = keys.next()
                            val item = channels.optJSONObject(id) ?: continue
                            val language = item.optJSONArray("langs")?.optString(0).orEmpty()
                            val category = item.optJSONArray("cats")?.optString(0).orEmpty()
                            channelMeta[id.substringBefore('@').lowercase()] = category to language
                        }
                    }
                } catch (_: Exception) { }
                val combined = merged.toString()
                val parsedChannels = parseM3u(combined, Uri.parse(sources.first()), channelMeta)
                if (parsedChannels.isEmpty()) throw IllegalStateException("M3U डाउनलोड हुई, लेकिन कोई पढ़ने योग्य चैनल नहीं मिला। Playlist format या EXTINF/stream URL entries जाँचें।")
                runOnUiThread {
                    // Rebuild the visible IPTV screen from the refreshed shared playlist.
                    val reopenIptv = isIptvScreen
                    if (reopenIptv) closeIptvScreen()
                    saveImportedPlaylist(combined, Uri.parse(sources.first()), channelMeta, reopenIptv, "india_base")
                    refreshPrefs.edit().putString("base_m3u_last_success_day", today).apply()
                    iptvRefreshError = null
                    status.text = "${parsedChannels.size} पढ़ने योग्य चैनल • $loadedSources sources • ${channelMeta.size} metadata entries."
                }
            } catch (e: Exception) {
                runOnUiThread {
                    // Keep the last saved channels intact when every remote source is unavailable.
                    iptvRefreshError = "IPTV डाउनलोड/रीड नहीं हो पाई। कारण: ${e.message ?: e.javaClass.simpleName}"
                    status.text = iptvRefreshError.orEmpty()
                    if (isIptvScreen) closeIptvScreen()
                    showIptvCategories()
                }
            }
        }.start()
    }

    // Fetch the user's separately managed M3U playlist without replacing built-in IPTV channels.
    // Updating extra-iptv.m3u online does not require another APK release.
    private fun refreshOnlineExtraIptvPlaylist(force: Boolean = false, catalogVersion: Int? = null) {
        val refreshPrefs = getSharedPreferences("iptv_refresh_control", MODE_PRIVATE)
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        if (!force && refreshPrefs.getString("extra_m3u_last_success_day", "") == today) return
        Thread {
            try {
                val endpoint = "https://raw.githubusercontent.com/BDM012395/Universal-Player-Updates/main/extra-iptv.m3u?nocache=" + System.currentTimeMillis()
                val connection = java.net.URL(endpoint).openConnection()
                connection.useCaches = false
                connection.setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
                connection.setRequestProperty("Pragma", "no-cache")
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                val playlistText = connection.getInputStream().bufferedReader().use { it.readText() }
                val parsed = parseM3u(playlistText, Uri.parse(endpoint))
                if (parsed.isEmpty() && playlistText.lineSequence().any { it.trim().startsWith("#EXTINF", true) }) {
                    throw IllegalStateException("Online M3U में valid channel links नहीं मिले।")
                }
                runOnUiThread {
                    libraryEntries.removeAll { it.logo == "__remote_extra_iptv__" }
                    val existingUris = libraryEntries.filter { it.category.startsWith("IPTV: ") }.map { it.uri }.toHashSet()
                    val additions = parsed.filter { it.second !in existingUris }.map { channel ->
                        LibraryEntry(channel.first, channel.second, "IPTV: ${channel.third}", false, "__remote_extra_iptv__", channel.fifth, "remote_extra")
                    }
                    libraryEntries.addAll(0, additions)
                    saveLocalLibrary()
                    refreshPrefs.edit().putString("extra_m3u_last_success_day", today).apply()
                    if (catalogVersion != null) refreshPrefs.edit().putInt("extra_m3u_catalog_version", catalogVersion).apply()
                    status.text = "Extra online M3U refreshed: ${additions.size} channel(s) added."
                    if (isIptvScreen) {
                        closeIptvScreen()
                        showIptvCategories()
                    }
                }
            } catch (e: Exception) {
                // Keep the last successful extra playlist if the server is unavailable.
                runOnUiThread { status.text = "Extra M3U refresh failed; saved extra channels are unchanged." }
            }
        }.start()
    }

    private fun showIptvCategories() {
        val entries = libraryEntries.filter { it.category.startsWith("IPTV: ") }
        val categories = entries.map { it.category.removePrefix("IPTV: ") }.distinct()
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val originalParent = rootScroll.parent as? android.view.ViewGroup ?: return

        isIptvScreen = true
        iptvOriginalScrollParent = originalParent
        (playerContainer.parent as? android.view.ViewGroup)?.removeView(playerContainer)
        originalParent.removeView(rootScroll)
        (manualActionBar?.parent as? android.view.ViewGroup)?.removeView(manualActionBar)

        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF111218.toInt())
            // Android 15 edge-to-edge can place app content behind the system
            // navigation bar. Keep the IPTV footer safely above Back/Home/Recents.
            // The footer stays well above the system navigation zone; the bottom
            // spacer is deliberately empty and cannot receive taps.
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val navBottom = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.navigationBars()
                ).bottom
                view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, navBottom + dp(32))
                insets
            }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(12), dp(8))
            setBackgroundColor(0xFF191B23.toInt())
        }
        header.addView(TextView(this).apply {
            text = "NOVA  •  LIVE TV"
            textSize = 18f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(-1)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(TextView(this).apply {
            text = "✕"
            textSize = 23f
            setTextColor(-1)
            setPadding(dp(12), dp(4), dp(4), dp(4))
            setOnClickListener { closeIptvScreen() }
        })
        screen.addView(header)
        screen.addView(playerContainer, LinearLayout.LayoutParams(-1, dp(230)))
        manualActionBar?.let { screen.addView(it, LinearLayout.LayoutParams(-1, dp(38))) }

        val categoryStrip = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(0xFF191B23.toInt())
        }
        val categoryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        categoryStrip.addView(categoryRow)
        screen.addView(categoryStrip, LinearLayout.LayoutParams(-1, -2))

        var selectedLanguage = "All"
        val favoritePrefs = getSharedPreferences("iptv_favorites", MODE_PRIVATE)
        val favoriteUris = favoritePrefs.getStringSet("uris", emptySet())?.toMutableSet() ?: mutableSetOf()
        val languageOptions = listOf("All languages") + entries.map { it.language.trim() }
            .filter { it.isNotBlank() && it != "Other" }
            .distinct().sorted()
            .let { it + if (entries.any { entry -> entry.language == "Other" }) listOf("Other") else emptyList() }
        val languageFilter = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, languageOptions)
            setPrompt("Filter by language")
            setPadding(dp(12), dp(3), dp(12), dp(3))
            setBackgroundColor(0xFF1B2635.toInt())
        }
        screen.addView(languageFilter, LinearLayout.LayoutParams(-1, dp(48)).apply {
            setMargins(dp(10), dp(6), dp(10), dp(4))
        })

        val searchBox = EditText(this).apply {
            hint = "चैनल खोजें — जैसे Star Sports, Zee, Sony…"
            isSingleLine = true
            textSize = 14f
            setTextColor(0xFFF4F6F9.toInt())
            setHintTextColor(0xFF9AA7B7.toInt())
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setBackgroundColor(0xFF1B2635.toInt())
        }
        screen.addView(searchBox, LinearLayout.LayoutParams(-1, dp(48)).apply {
            setMargins(dp(10), dp(6), dp(10), dp(4))
        })
        val favoritesOnly = CheckBox(this).apply {
            text = "★ पसंदीदा चैनल"
            setTextColor(0xFFFFD166.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFFFFD166.toInt())
        }
        screen.addView(favoritesOnly, LinearLayout.LayoutParams(-1, dp(40)).apply {
            setMargins(dp(12), 0, dp(10), 0)
        })
        val listScroll = ScrollView(this).apply { isFillViewport = true }
        val listContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(14))
        }
        listScroll.addView(listContent)
        screen.addView(listScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun showCategory(category: String) {
            iptvSelectedCategory = category
            listContent.removeAllViews()
            val query = searchBox.text.toString().trim()
            val showFavorites = favoritesOnly.isChecked
            val items = entries.filter { entry ->
                val matchesCategory = query.isNotBlank() || showFavorites || entry.category.removePrefix("IPTV: ") == category
                val matchesLanguage = selectedLanguage == "All" || entry.language.equals(selectedLanguage, true)
                val matchesQuery = query.isBlank() || entry.title.contains(query, true) || entry.category.contains(query, true)
                val matchesFavorite = !showFavorites || favoriteUris.contains(entry.uri)
                matchesCategory && matchesLanguage && matchesQuery && matchesFavorite
            }
            items.forEach { entry ->
                val channelRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    setBackgroundColor(0xFF1B2635.toInt())
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        status.text = "Loading " + entry.title + "…"
                        playSavedStream(entry.uri, entry.title)
                    }
                }
                if (entry.logo.isNotBlank()) {
                    val artwork = ImageView(this).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setPadding(dp(3), dp(3), dp(3), dp(3))
                        setBackgroundColor(0xFF2A3A50.toInt())
                        contentDescription = entry.title + " logo"
                        tag = entry.logo
                    }
                    channelRow.addView(artwork, LinearLayout.LayoutParams(dp(52), dp(46)))
                    val cachedLogo = iptvLogoCache.get(entry.logo)
                    if (cachedLogo != null) {
                        artwork.setImageBitmap(cachedLogo)
                    } else if (iptvLogoLoads.add(entry.logo)) {
                        try {
                            iptvLogoExecutor.execute {
                                try {
                                    val connection = (java.net.URL(entry.logo).openConnection() as java.net.HttpURLConnection).apply {
                                        connectTimeout = 3500
                                        readTimeout = 4500
                                        instanceFollowRedirects = true
                                        setRequestProperty("User-Agent", "UniversalPlayer/1.10")
                                    }
                                    try {
                                        val bytes = connection.inputStream.use { it.readBytes() }
                                        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                                        val sample = if (bounds.outWidth > 0 && bounds.outHeight > 0)
                                            maxOf(1, Integer.highestOneBit(maxOf(bounds.outWidth / 128, bounds.outHeight / 128))) else 1
                                        val bitmap = android.graphics.BitmapFactory.decodeByteArray(
                                            bytes, 0, bytes.size,
                                            android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                                        )
                                        if (bitmap != null) {
                                            iptvLogoCache.put(entry.logo, bitmap)
                                            runOnUiThread {
                                                if (artwork.tag == entry.logo) artwork.setImageBitmap(bitmap)
                                            }
                                        }
                                    } finally { connection.disconnect() }
                                } catch (_: Exception) { }
                                finally { iptvLogoLoads.remove(entry.logo) }
                            }
                        } catch (_: java.util.concurrent.RejectedExecutionException) {
                            iptvLogoLoads.remove(entry.logo)
                        }
                    }
                } else {
                    val artwork = TextView(this).apply {
                        text = categoryEmoji(entry.category.removePrefix("IPTV: "))
                        textSize = 23f
                        gravity = android.view.Gravity.CENTER
                        setTextColor(-1)
                        setBackgroundColor(0xFF2A3A50.toInt())
                    }
                    channelRow.addView(artwork, LinearLayout.LayoutParams(dp(52), dp(46)))
                }
                channelRow.addView(TextView(this).apply {
                    text = entry.title
                    textSize = 14f
                    maxLines = 2
                    setTextColor(0xFFF4F6F9.toInt())
                    setPadding(dp(12), 0, dp(8), 0)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                channelRow.addView(TextView(this).apply {
                    text = if (favoriteUris.contains(entry.uri)) "★" else "☆"
                    textSize = 22f
                    setTextColor(0xFFFFD166.toInt())
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    setOnClickListener {
                        if (!favoriteUris.add(entry.uri)) favoriteUris.remove(entry.uri)
                        favoritePrefs.edit().putStringSet("uris", HashSet(favoriteUris)).apply()
                        showCategory(iptvSelectedCategory ?: category)
                    }
                })
                listContent.addView(channelRow, LinearLayout.LayoutParams(-1, -2).apply {
                    setMargins(0, dp(3), 0, dp(3))
                })
            }
            if (items.isEmpty()) {
                listContent.addView(TextView(this).apply {
                    text = "इस कैटेगरी में कोई चैनल नहीं है।"
                    setTextColor(0xFFE5EAF1.toInt())
                    setPadding(dp(12), dp(18), dp(12), dp(18))
                })
            }
            for (index in 0 until categoryRow.childCount) {
                val child = categoryRow.getChildAt(index)
                if (child is TextView) {
                    val selected = child.tag == category
                    child.setTextColor(if (selected) 0xFF07150F.toInt() else -1)
                    child.setBackgroundColor(if (selected) 0xFF9B8CFF.toInt() else 0xFF30323D.toInt())
                }
            }
        }

        languageFilter.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) { }
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                selectedLanguage = if (position == 0) "All" else languageOptions[position]
                iptvSelectedCategory?.let { showCategory(it) }
            }
        }

        favoritesOnly.setOnCheckedChangeListener { _, _ ->
            iptvSelectedCategory?.let { showCategory(it) }
        }
        val searchHandler = android.os.Handler(mainLooper)
        var pendingSearch: Runnable? = null
        searchBox.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) { }
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                pendingSearch?.let { searchHandler.removeCallbacks(it) }
                val task = Runnable { iptvSelectedCategory?.let { showCategory(it) } }
                pendingSearch = task
                searchHandler.postDelayed(task, 180)
            }
            override fun afterTextChanged(s: android.text.Editable?) { }
        })

        if (entries.isEmpty()) {
            iptvRefreshError?.takeIf { it.isNotBlank() }?.let { errorMessage ->
                listContent.addView(TextView(this).apply {
                    text = errorMessage
                    textSize = 15f
                    setTextColor(0xFFFFC4A8.toInt())
                    setPadding(dp(18), dp(22), dp(18), dp(14))
                })
            }
            listContent.addView(TextView(this).apply {
                text = "अभी कोई चैनल सेव नहीं है। M3U playlist import करें।"
                textSize = 15f
                setTextColor(0xFFE5EAF1.toInt())
                setPadding(dp(18), dp(28), dp(18), dp(18))
            })
            listContent.addView(Button(this).apply {
                text = "RETRY ONLINE IPTV"
                setOnClickListener {
                    iptvRefreshError = null
                    status.text = "ऑनलाइन IPTV चैनल डाउनलोड हो रहे हैं…"
                    loadIndiaFreeTvPlaylist(force = true)
                    closeIptvScreen()
                    showIptvCategories()
                }
            })
            listContent.addView(Button(this).apply {
                text = "IMPORT M3U"
                setOnClickListener {
                    playlistPicker.launch(arrayOf("audio/x-mpegurl", "application/vnd.apple.mpegurl", "text/plain", "*/*"))
                }
            })
        } else {
            categories.forEach { category ->
                categoryRow.addView(TextView(this).apply {
                    tag = category
                    text = categoryEmoji(category) + "  " + category.uppercase()
                    textSize = 13f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    gravity = android.view.Gravity.CENTER
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    setTextColor(-1)
                    setBackgroundColor(0xFF30323D.toInt())
                    setOnClickListener { showCategory(category) }
                }, LinearLayout.LayoutParams(-2, -2).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                })
            }
            showCategory(iptvSelectedCategory?.takeIf { categories.contains(it) } ?: categories.first())
        }

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), dp(5), dp(6), dp(5))
            setBackgroundColor(0xFF191B23.toInt())
        }
        footer.addView(Button(this).apply {
            text = "MANAGE"
            setOnClickListener { showManageLibrary("IPTV"); showIptvCategories() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (entries.isNotEmpty()) screen.addView(footer)

        iptvScreenContainer = screen
        originalParent.addView(screen, android.view.ViewGroup.LayoutParams(-1, -1))
    }

    private fun installHomeSearch() {
        fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
        val searchBox = findViewById<EditText>(R.id.home_search_box)
        val providerSpinner = findViewById<Spinner>(R.id.home_provider_spinner)
        findViewById<Spinner>(R.id.home_mode_spinner).visibility = View.GONE
        val results = findViewById<LinearLayout>(R.id.home_search_results)
        val feed = findViewById<LinearLayout>(R.id.home_feed_container)
        val handler = android.os.Handler(mainLooper)
        var pending: Runnable? = null
        var selectedProvider = homeProviderPrefs.getString("selected_provider", "Castle TV") ?: "Castle TV"
        // Search remains available independently; provider choice controls homepage loading.
        var feedLoading = false
        var feedGeneration = 0
        var feedHasNext = true
        // Pagination cursors are provider-specific: one provider reaching its final page
        // must not stop other providers, and a provider must not be advanced on failure.
        val providerNextPage = mutableMapOf<String, Int>()
        val providerHasNext = mutableMapOf<String, Boolean>()
        val feedSeen = mutableSetOf<String>()
        val categoryItems = linkedMapOf<String, MutableList<ExtensionRuntime.HomePageItem>>()

        fun openCategory(provider: String, category: String, items: List<ExtensionRuntime.HomePageItem>) {
            val dialog = android.app.Dialog(this)
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xFF111218.toInt())
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val heading = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            heading.addView(TextView(this).apply {
                text = if (selectedProvider == "All Providers") "$provider · $category" else category
                textSize = 19f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(0xFF9B8CFF.toInt())
            }, LinearLayout.LayoutParams(0, -2, 1f))
            heading.addView(Button(this).apply {
                text = "CLOSE"
                setOnClickListener { dialog.dismiss() }
            })
            root.addView(heading)
            val scroll = android.widget.ScrollView(this)
            val grid = android.widget.GridLayout(this).apply {
                columnCount = 2
                useDefaultMargins = false
                alignmentMode = android.widget.GridLayout.ALIGN_BOUNDS
            }
            items.forEach { item ->
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(5), dp(7), dp(5), dp(7))
                    setBackgroundColor(0xFF20222B.toInt())
                    isClickable = true
                    isFocusable = true
                }
                val poster = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(0xFF303846.toInt())
                }
                val wide = item.horizontalImages
                tile.addView(poster, LinearLayout.LayoutParams(-1, if (wide) dp(112) else dp(190)))
                tile.addView(TextView(this).apply {
                    text = item.title
                    textSize = 13f
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(0xFFFFFFFF.toInt())
                    setPadding(dp(3), dp(6), dp(3), dp(2))
                })
                val imageUrl = item.posterUrl?.takeIf { it.isNotBlank() } ?: item.backgroundPosterUrl?.takeIf { it.isNotBlank() }
                if (!imageUrl.isNullOrBlank()) {
                    val requestHeaders = Headers.Builder().apply {
                        item.posterHeaders.forEach { (key, value) -> add(key, value) }
                    }.build()
                    poster.load(imageUrl) {
                        headers(requestHeaders)
                        crossfade(true)
                        placeholder(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                        error(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                    }
                }
                tile.setOnClickListener {
                    dialog.dismiss()
                    showHomeItemDetails(ExtensionRuntime.ProviderSearchResult(
                        item.providerName, item.title, item.url, item.posterUrl, item.mediaType,
                        item.posterHeaders, item.backgroundPosterUrl, item.logoUrl,
                        item.year, item.quality, item.plot
                    ))
                }
                val lp = android.widget.GridLayout.LayoutParams().apply {
                    width = 0
                    height = -2
                    columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f)
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                }
                grid.addView(tile, lp)
            }
            scroll.addView(grid)
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            dialog.setContentView(root)
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
            dialog.show()
            dialog.window?.setLayout(-1, -1)
        }

        fun loadHomeFeed(append: Boolean) {
            if (selectedProvider == "None") return
            if (append && (feedLoading || !feedHasNext)) return
            if (!append) {
                feedGeneration++
                feedLoading = false
                feed.removeAllViews()
                feedSeen.clear()
                categoryItems.clear()
                providerNextPage.clear()
                providerHasNext.clear()
                feedHasNext = true
            }
            if (feedLoading || !feedHasNext) return
            feedLoading = true
            val requestGeneration = feedGeneration
            val loading = TextView(this).apply {
                text = if (!append) "होम कंटेंट लोड हो रहा है…" else "अगला पेज लोड हो रहा है…"
                setTextColor(0xFFC9C6D6.toInt())
                setPadding(dp(12), dp(12), dp(12), dp(12))
                tag = "home-feed-loading"
            }
            feed.addView(loading)
            val providers = if (selectedProvider == "All Providers" || selectedProvider == "None") homeProviderNames else listOf(selectedProvider)
            if (providers.isEmpty()) {
                feedLoading = false
                loading.text = "कोई CloudStream Provider उपलब्ध नहीं है।"
                return
            }
            val pageRequests = providers.mapNotNull { provider ->
                val page = providerNextPage[provider] ?: 1
                if (append && providerHasNext[provider] != true) null else provider to page
            }
            if (pageRequests.isEmpty()) {
                feedLoading = false
                feedHasNext = false
                feed.findViewWithTag<View>("home-feed-loading")?.let { feed.removeView(it) }
                return
            }
            val remaining = java.util.concurrent.atomic.AtomicInteger(pageRequests.size)
            val cardCount = java.util.concurrent.atomic.AtomicInteger(0)
            val anySuccess = java.util.concurrent.atomic.AtomicBoolean(false)

            fun finishProvider() {
                if (remaining.decrementAndGet() != 0) return
                runOnUiThread {
                    if (requestGeneration != feedGeneration || isFinishing || isDestroyed) return@runOnUiThread
                    feedLoading = false
                    feedHasNext = providers.any { providerHasNext[it] == true }
                    feed.findViewWithTag<View>("home-feed-loading")?.let { feed.removeView(it) }
                    if (cardCount.get() == 0 && !append) {
                        feed.addView(TextView(this).apply {
                            text = if (anySuccess.get()) "चुने हुए Providers ने Homepage Content नहीं दिया।"
                                   else "Provider Home Feed लोड नहीं हो पाया। Provider और Internet connection जाँचें।"
                            setTextColor(0xFFC9C6D6.toInt())
                            setPadding(dp(12), dp(16), dp(12), dp(16))
                        })
                    } else if (!feedHasNext) {
                        feed.addView(TextView(this).apply {
                            text = "अभी के लिए इतना ही कंटेंट उपलब्ध है।"
                            setTextColor(0xFFB8C0CC.toInt())
                            setPadding(dp(12), dp(14), dp(12), dp(14))
                        })
                    }
                }
            }

            pageRequests.forEach { (provider, requestedPage) ->
                val providerHasMore = java.util.concurrent.atomic.AtomicBoolean(false)
                val providerCardCount = java.util.concurrent.atomic.AtomicInteger(0)
                var providerPageCompleted = false
                var providerTask: java.util.concurrent.FutureTask<Unit>? = null
                homeFeedExecutor.execute {
                    try {
                        // Bound the entire provider homepage call, including registry lookup,
                        // category reflection and provider callbacks. A provider that ignores
                        // coroutine cancellation must not keep the Home feed spinner forever.
                        providerTask = java.util.concurrent.FutureTask<Unit> {
                            kotlinx.coroutines.runBlocking { ExtensionRuntime.getMainPage(provider, requestedPage) }.forEach { section ->
                            anySuccess.set(true)
                            providerCardCount.addAndGet(section.items.size)
                            if (section.hasNext) providerHasMore.set(true)
                            runOnUiThread {
                                if (requestGeneration != feedGeneration || isFinishing || isDestroyed) return@runOnUiThread
                                val visibleItems = section.items.filter { item ->
                                    feedSeen.add(provider + "|" + section.name + "|" + item.url)
                                }
                                if (visibleItems.isEmpty()) return@runOnUiThread
                                feed.findViewWithTag<View>("home-feed-loading")?.let { feed.removeView(it) }
                                val categoryKey = provider + "|" + section.name
                                val accumulated = categoryItems.getOrPut(categoryKey) { mutableListOf() }
                                visibleItems.forEach { item ->
                                    if (accumulated.none { it.url == item.url }) accumulated.add(item)
                                }
                                val sectionItems = accumulated.toList()
                                val sectionBlock = LinearLayout(this).apply {
                                    orientation = LinearLayout.VERTICAL
                                    setPadding(0, dp(5), 0, dp(10))
                                }
                                val sectionHeader = LinearLayout(this).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = android.view.Gravity.CENTER_VERTICAL
                                }
                                sectionHeader.addView(TextView(this).apply {
                                    text = if (selectedProvider == "All Providers") provider + " · " + section.name else section.name
                                    textSize = 17f
                                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                                    setTextColor(0xFF9B8CFF.toInt())
                                    setPadding(dp(4), dp(10), dp(4), dp(7))
                                }, LinearLayout.LayoutParams(0, -2, 1f))
                                sectionHeader.addView(Button(this).apply {
                                    text = "SAVE ALL"
                                    isAllCaps = false
                                    textSize = 10f
                                    setOnClickListener { startHomepageBulkSave(provider, section.name, "all") }
                                }, LinearLayout.LayoutParams(-2, dp(38)).apply { rightMargin = dp(4) })
                                sectionHeader.addView(TextView(this).apply {
                                    text = "MORE"
                                    textSize = 12f
                                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                                    setTextColor(0xFFFFFFFF.toInt())
                                    setPadding(dp(12), dp(10), dp(8), dp(10))
                                    isClickable = true
                                    isFocusable = true
                                    setOnClickListener { openCategory(provider, section.name, categoryItems[categoryKey]?.toList().orEmpty()) }
                                })
                                sectionBlock.addView(sectionHeader)
                                // Every homepage category is a vertical section; its titles are always
                                // rendered in a horizontally swipeable rail, independent of provider flags.
                                val horizontalScroll = android.widget.HorizontalScrollView(this).apply {
                                    isHorizontalScrollBarEnabled = false
                                    clipToPadding = false
                                    setPadding(dp(2), 0, dp(2), 0)
                                }
                                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                                visibleItems.forEach { item ->
                                    cardCount.incrementAndGet()
                                    val wideArtwork = item.horizontalImages
                                    val tileWidth = if (wideArtwork) dp(184) else dp(124)
                                    val posterHeight = if (wideArtwork) dp(104) else dp(166)
                                    val tile = LinearLayout(this).apply {
                                        orientation = LinearLayout.VERTICAL
                                        setPadding(dp(5), dp(5), dp(5), dp(5))
                                        setBackgroundColor(0xFF20222B.toInt())
                                        isClickable = true
                                        isFocusable = true
                                    }
                                    val poster = ImageView(this).apply {
                                        scaleType = ImageView.ScaleType.CENTER_CROP
                                        setBackgroundColor(0xFF303846.toInt())
                                    }
                                    tile.addView(poster, LinearLayout.LayoutParams(tileWidth - dp(10), posterHeight))
                                    tile.addView(TextView(this).apply {
                                        text = item.title
                                        textSize = 12f
                                        maxLines = 2
                                        ellipsize = android.text.TextUtils.TruncateAt.END
                                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                                        setTextColor(0xFFFFFFFF.toInt())
                                        setPadding(dp(2), dp(6), dp(2), dp(2))
                                    }, LinearLayout.LayoutParams(tileWidth - dp(10), -2))
                                    val imageUrl = item.posterUrl?.takeIf { it.isNotBlank() } ?: item.backgroundPosterUrl?.takeIf { it.isNotBlank() }
                                    if (!imageUrl.isNullOrBlank()) {
                                        val requestHeaders = Headers.Builder().apply {
                                            item.posterHeaders.forEach { (key, value) -> add(key, value) }
                                        }.build()
                                        poster.load(imageUrl) {
                                            headers(requestHeaders)
                                            crossfade(true)
                                            memoryCachePolicy(CachePolicy.ENABLED)
                                            diskCachePolicy(CachePolicy.ENABLED)
                                            placeholder(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                                            error(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                                        }
                                    }
                                    tile.setOnClickListener {
                                        showHomeItemDetails(ExtensionRuntime.ProviderSearchResult(
                                            item.providerName, item.title, item.url, item.posterUrl, item.mediaType,
                                            item.posterHeaders, item.backgroundPosterUrl, item.logoUrl,
                                            item.year, item.quality, item.plot
                                        ))
                                    }
                                    row.addView(tile, LinearLayout.LayoutParams(tileWidth, -2).apply {
                                        rightMargin = dp(7)
                                    })
                                }
                                horizontalScroll.addView(row)
                                sectionBlock.addView(horizontalScroll)
                                feed.addView(sectionBlock, LinearLayout.LayoutParams(-1, -2))
                            }
                        }
                        }
                        val task = requireNotNull(providerTask)
                        Thread(task, "home-feed-provider-" + provider).apply { isDaemon = true }.start()
                        task.get(ExtensionRuntime.homepageTimeoutMs(provider) + 5_000L, TimeUnit.MILLISECONDS)
                        providerPageCompleted = true
                        // Match Provider Browse: when the provider has no homepage items,
                        // use its existing Search API as a best-effort discovery fallback.
                        if (providerCardCount.get() == 0) {
                            val discovered = linkedMapOf<String, ExtensionRuntime.ProviderSearchResult>()
                            listOf("a", "e", "i", "o", "s", "m", "t", "r", "n", "c").forEach { query ->
                                runCatching {
                                    kotlinx.coroutines.runBlocking { ExtensionRuntime.search(provider, query) }
                                }.onSuccess { items ->
                                    items.forEach { item ->
                                        if (item.url.isNotBlank()) discovered.putIfAbsent(item.url, item)
                                    }
                                }.onFailure { error ->
                                    android.util.Log.w("UltimateHomeFeed", "Search fallback failed for " + provider + " query=" + query, error)
                                }
                            }
                            if (discovered.isNotEmpty() && requestGeneration == feedGeneration && !isFinishing && !isDestroyed) {
                                runOnUiThread {
                                    if (requestGeneration != feedGeneration || isFinishing || isDestroyed) return@runOnUiThread
                                    val fallbackItems = discovered.values.map { item ->
                                        ExtensionRuntime.HomePageItem(
                                            providerName = item.providerName,
                                            sectionName = "Auto-discovered",
                                            title = item.title,
                                            url = item.url,
                                            posterUrl = item.posterUrl,
                                            posterHeaders = item.posterHeaders,
                                            backgroundPosterUrl = item.backgroundPosterUrl,
                                            logoUrl = item.logoUrl,
                                            mediaType = item.mediaType,
                                            year = item.year,
                                            quality = item.quality,
                                            plot = item.plot,
                                            horizontalImages = false
                                        )
                                    }
                                    val fallbackSection = ExtensionRuntime.HomePageSection(
                                        providerName = provider,
                                        name = "Auto-discovered",
                                        items = fallbackItems,
                                        hasNext = false
                                    )
                                    val block = LinearLayout(this@MainActivity).apply {
                                        orientation = LinearLayout.VERTICAL
                                        setPadding(0, dp(5), 0, dp(10))
                                    }
                                    block.addView(TextView(this@MainActivity).apply {
                                        text = "Auto-discovered · " + fallbackItems.size + " items"
                                        textSize = 17f
                                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                                        setTextColor(0xFF9B8CFF.toInt())
                                        setPadding(dp(4), dp(10), dp(4), dp(7))
                                    })
                                    val scroll = android.widget.HorizontalScrollView(this@MainActivity).apply {
                                        isHorizontalScrollBarEnabled = false
                                        clipToPadding = false
                                    }
                                    val rail = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                                    fallbackSection.items.forEach { item ->
                                        val tile = LinearLayout(this@MainActivity).apply {
                                            orientation = LinearLayout.VERTICAL
                                            setPadding(dp(5), dp(5), dp(5), dp(5))
                                            setBackgroundColor(0xFF20222B.toInt())
                                            isClickable = true
                                            isFocusable = true
                                        }
                                        val poster = ImageView(this@MainActivity).apply {
                                            scaleType = ImageView.ScaleType.CENTER_CROP
                                            setBackgroundColor(0xFF303846.toInt())
                                        }
                                        tile.addView(poster, LinearLayout.LayoutParams(dp(114), dp(166)))
                                        tile.addView(TextView(this@MainActivity).apply {
                                            text = item.title
                                            textSize = 12f
                                            maxLines = 2
                                            ellipsize = android.text.TextUtils.TruncateAt.END
                                            setTextColor(0xFFFFFFFF.toInt())
                                            setPadding(dp(2), dp(6), dp(2), dp(2))
                                        }, LinearLayout.LayoutParams(dp(114), -2))
                                        val imageUrl = item.posterUrl?.takeIf { it.isNotBlank() }
                                            ?: item.backgroundPosterUrl?.takeIf { it.isNotBlank() }
                                        if (!imageUrl.isNullOrBlank()) {
                                            val headers = Headers.Builder().apply {
                                                item.posterHeaders.forEach { (key, value) -> add(key, value) }
                                            }.build()
                                            poster.load(imageUrl) {
                                                headers(headers)
                                                crossfade(true)
                                                memoryCachePolicy(CachePolicy.ENABLED)
                                                diskCachePolicy(CachePolicy.ENABLED)
                                                placeholder(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                                                error(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                                            }
                                        }
                                        tile.setOnClickListener {
                                            showHomeItemDetails(ExtensionRuntime.ProviderSearchResult(
                                                item.providerName, item.title, item.url, item.posterUrl, item.mediaType,
                                                item.posterHeaders, item.backgroundPosterUrl, item.logoUrl,
                                                item.year, item.quality, item.plot
                                            ))
                                        }
                                        rail.addView(tile, LinearLayout.LayoutParams(dp(124), -2).apply { rightMargin = dp(7) })
                                    }
                                    scroll.addView(rail)
                                    block.addView(scroll)
                                    feed.findViewWithTag<View>("home-feed-loading")?.let { feed.removeView(it) }
                                    feed.addView(block, LinearLayout.LayoutParams(-1, -2))
                                    cardCount.addAndGet(fallbackItems.size)
                                }
                            }
                        }
                    } catch (error: Throwable) {
                        providerTask?.cancel(true)
                        android.util.Log.w("UltimateHomeFeed", "getMainPage failed or timed out for " + provider + " page " + requestedPage, error)
                    } finally {
                        if (providerPageCompleted) {
                            synchronized(providerNextPage) {
                                providerHasNext[provider] = providerHasMore.get()
                                if (providerHasMore.get()) providerNextPage[provider] = requestedPage + 1
                                else providerNextPage.remove(provider)
                            }
                        }
                        finishProvider()
                    }
                }
            }
        }

        fun applyHomeMode() {
            searchBox.visibility = View.VISIBLE
            providerSpinner.visibility = View.VISIBLE
            feed.visibility = if (selectedProvider == "None") View.GONE else View.VISIBLE
            if (selectedProvider == "None") {
                feed.removeAllViews()
                results.visibility = if (searchBox.text.isNullOrBlank()) View.GONE else View.VISIBLE
            } else if (feed.childCount == 0) {
                loadHomeFeed(false)
            }
        }

        fun updateProviderChoices(infos: List<ExtensionRuntime.ProviderInfo>) {
            val providerInfos = infos.distinctBy { it.name }.sortedBy { it.name }
            homeProviderNames = providerInfos.map { it.name }
            val choices = listOf(
                ExtensionRuntime.ProviderInfo("None", null, "Do not load provider homepage"),
                ExtensionRuntime.ProviderInfo("All Providers", null, "All installed providers")
            ) + providerInfos
            val adapter = object : ArrayAdapter<ExtensionRuntime.ProviderInfo>(
                this, android.R.layout.simple_spinner_item, choices
            ) {
                private fun row(position: Int, convertView: View?): View {
                    val info = getItem(position) ?: choices.first()
                    val container = (convertView as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        setPadding(dp(8), dp(5), dp(8), dp(5))
                    }
                    container.removeAllViews()
                    val icon = ImageView(this@MainActivity).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setBackgroundColor(0xFF303846.toInt())
                    }
                    container.addView(icon, LinearLayout.LayoutParams(dp(32), dp(32)))
                    if (!info.iconUrl.isNullOrBlank()) {
                        icon.load(info.iconUrl) {
                            crossfade(true)
                            placeholder(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                            error(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                        }
                    }
                    container.addView(TextView(this@MainActivity).apply {
                        text = info.name
                        textSize = 14f
                        setTextColor(0xFFFFFFFF.toInt())
                        setPadding(dp(10), 0, 0, 0)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    return container
                }
                override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                    row(position, convertView)
                override fun getDropDownView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                    row(position, convertView)
            }
            providerSpinner.adapter = adapter
            if (choices.none { it.name == selectedProvider } || selectedProvider == "None" || selectedProvider == "All Providers") {
                val castle = choices.firstOrNull { it.name.equals("Castle TV", ignoreCase = true) }
                    ?: choices.firstOrNull { it.name.contains("castle", ignoreCase = true) }
                selectedProvider = castle?.name ?: "All Providers"
            }
            providerSpinner.setSelection(choices.indexOfFirst { it.name == selectedProvider }.coerceAtLeast(0), false)
            homeProviderPrefs.edit().putString("selected_provider", selectedProvider).apply()
            // applyHomeMode owns the initial feed request; do not start a second
            // identical provider request after restoring the saved selection.
        }

        // Castle TV is the preferred first-run homepage provider; None remains an explicit manual choice.

        providerSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                selectedProvider = (parent?.getItemAtPosition(position) as? ExtensionRuntime.ProviderInfo)?.name ?: "All Providers"
                homeProviderPrefs.edit().putString("selected_provider", selectedProvider).apply()
                providerNextPage.clear()
                providerHasNext.clear()
                feedHasNext = true
                // Provider selection is a browse action: clear the previous provider's
                // feed, then let applyHomeMode start exactly one request.
                homeSearchGeneration++
                pending?.let { handler.removeCallbacks(it) }
                searchBox.text?.clear()
                results.removeAllViews()
                results.visibility = View.GONE
                feed.removeAllViews()
                feedLoading = false
                applyHomeMode()
            }
        }

        homeProviderExecutor.execute {
            runCatching {
                ExtensionRuntime.loadInstalled(this@MainActivity)
                ExtensionRuntime.providerInfo()
            }.onSuccess { infos -> runOnUiThread { updateProviderChoices(infos) } }
                .onFailure { android.util.Log.w("UltimateHomeSearch", "Provider list unavailable", it) }
        }

        searchBox.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                pending?.let { handler.removeCallbacks(it) }
                // Keep the existing search box behavior unchanged.
                val query = s?.toString()?.trim().orEmpty()
                val generation = ++homeSearchGeneration
                val task = Runnable {
                    results.removeAllViews()
                    if (query.isBlank()) {
                        results.visibility = View.GONE
                        return@Runnable
                    }
                    // The top-level Home search is CloudStream-provider-only; local/IPTV search remains in its own screens.

                    fun addResult(title: String, detail: String, onClick: () -> Unit) {
                        results.addView(TextView(this@MainActivity).apply {
                            text = "▶  $title\n     $detail"
                            textSize = 14f
                            setTextColor(0xFFFFFFFF.toInt())
                            setPadding(dp(14), dp(10), dp(14), dp(10))
                            setBackgroundColor(0xFF20222B.toInt())
                            isClickable = true
                            setOnClickListener { onClick() }
                        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
                    }

                    results.visibility = View.VISIBLE
                    val providers = if (selectedProvider == "All Providers") homeProviderNames else listOf(selectedProvider)
                    if (providers.isEmpty()) {
                        results.addView(TextView(this@MainActivity).apply {
                            text = "कोई CloudStream Provider परिणाम नहीं मिला। पहले Extensions & Providers से provider install करें।"
                            setTextColor(0xFFC9C6D6.toInt()); setPadding(dp(14), dp(12), dp(14), dp(12))
                        })
                        return@Runnable
                    }
                    results.addView(TextView(this@MainActivity).apply {
                        text = "CloudStream providers खोजे जा रहे हैं…"
                        setTextColor(0xFFC9C6D6.toInt()); setPadding(dp(14), dp(8), dp(14), dp(8))
                    })
                    homeSearchExecutor.execute {
                        runHomeSuspend({ searchHomeProviders(providers, query) }) { searchResult ->
                            runOnUiThread {
                                if (generation != homeSearchGeneration || isFinishing || isDestroyed) return@runOnUiThread
                                val loading = (0 until results.childCount).map { results.getChildAt(it) }
                                    .firstOrNull { (it as? TextView)?.text?.toString()?.contains("खोजे जा रहे हैं") == true }
                                loading?.let { results.removeView(it) }
                                searchResult.onSuccess { (providerResults, failures) ->
                                    providerResults.distinctBy { it.providerName + "|" + it.url }.take(30).forEach { item ->
                                        val resultCard = LinearLayout(this@MainActivity).apply {
                                            orientation = LinearLayout.HORIZONTAL
                                            gravity = android.view.Gravity.CENTER_VERTICAL
                                            setPadding(dp(8), dp(7), dp(10), dp(7))
                                            setBackgroundColor(0xFF20222B.toInt())
                                            isClickable = true
                                            isFocusable = true
                                        }
                                        val poster = ImageView(this@MainActivity).apply {
                                            scaleType = ImageView.ScaleType.CENTER_CROP
                                            setBackgroundColor(0xFF303846.toInt())
                                            contentDescription = "${item.title} poster"
                                        }
                                        resultCard.addView(poster, LinearLayout.LayoutParams(dp(76), dp(108)))
                                        val info = LinearLayout(this@MainActivity).apply {
                                            orientation = LinearLayout.VERTICAL
                                            setPadding(dp(12), dp(2), dp(2), dp(2))
                                        }
                                        info.addView(TextView(this@MainActivity).apply {
                                            text = item.title
                                            textSize = 14f
                                            maxLines = 2
                                            ellipsize = android.text.TextUtils.TruncateAt.END
                                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                                            setTextColor(0xFFFFFFFF.toInt())
                                        })
                                        info.addView(TextView(this@MainActivity).apply {
                                            text = "${item.providerName} · ${item.mediaType ?: "Media"}"
                                            textSize = 11f
                                            setTextColor(0xFFC9C6D6.toInt())
                                            setPadding(0, dp(5), 0, 0)
                                        })
                                        resultCard.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                                        (item.posterUrl?.takeIf { it.isNotBlank() } ?: item.backgroundPosterUrl?.takeIf { it.isNotBlank() })?.let { imageUrl ->
                                            val searchHeaders = Headers.Builder().apply {
                                                item.posterHeaders.forEach { (key, value) -> add(key, value) }
                                            }.build()
                                            poster.load(imageUrl) {
                                                headers(searchHeaders)
                                                crossfade(true)
                                                memoryCachePolicy(CachePolicy.ENABLED)
                                                diskCachePolicy(CachePolicy.ENABLED)
                                                placeholder(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                                                error(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                                            }
                                        }
                                        resultCard.setOnClickListener {
                                            results.visibility = View.GONE
                                            searchBox.clearFocus()
                                            showHomeItemDetails(item)
                                        }
                                        results.addView(resultCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
                                    }
                                    if (providerResults.isEmpty()) {
                                        results.addView(TextView(this@MainActivity).apply {
                                            text = if (failures.isNotEmpty()) "Provider खोज पूरी नहीं हो सकी। Extensions & Providers में provider status जाँचें।" else "कोई संबंधित चैनल या वीडियो नहीं मिला।"
                                            setTextColor(0xFFC9C6D6.toInt()); setPadding(dp(14), dp(12), dp(14), dp(12))
                                        })
                                    } else if (failures.isNotEmpty()) {
                                        results.addView(TextView(this@MainActivity).apply {
                                            text = "${failures.size} provider(s) से परिणाम नहीं मिले।"
                                            setTextColor(0xFFB8C0CC.toInt()); setPadding(dp(14), dp(8), dp(14), dp(8))
                                        })
                                    }
                                }.onFailure { error ->
                                    results.addView(TextView(this@MainActivity).apply {
                                        text = "Provider search error: ${error.message ?: error.javaClass.simpleName}"
                                        setTextColor(0xFFC9C6D6.toInt()); setPadding(dp(14), dp(12), dp(14), dp(12))
                                    })
                                }
                            }
                        }
                    }
                }
                pending = task
                handler.postDelayed(task, 450)
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        applyHomeMode()
        rootScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (selectedProvider != "None" && rootScroll.getChildAt(0) != null) {
                val child = rootScroll.getChildAt(0)
                if (scrollY + rootScroll.height >= child.height - dp(420)) loadHomeFeed(true)
            }
        }
    }

    private suspend fun searchHomeProviders(
        providers: List<String>,
        query: String
    ): Pair<List<ExtensionRuntime.ProviderSearchResult>, List<String>> {
        val tasks = providers.map { provider ->
            java.util.concurrent.CompletableFuture.supplyAsync({
                runCatching { runSuspendBlocking { ExtensionRuntime.search(provider, query) } }
                    .onFailure { android.util.Log.w("UltimateHomeSearch", "Search failed for $provider", it) }
            }, homeSearchExecutor)
        }
        val results = mutableListOf<ExtensionRuntime.ProviderSearchResult>()
        val failures = mutableListOf<String>()
        tasks.forEachIndexed { index, task ->
            runCatching { task.join().getOrThrow() }
                .onSuccess { results.addAll(it) }
                .onFailure { failures.add(providers[index]) }
        }
        return results to failures
    }

    private fun <T> runSuspendBlocking(block: suspend () -> T): T {
        val completed = java.util.concurrent.atomic.AtomicBoolean(false)
        var result: Result<T>? = null
        block.startCoroutine(object : Continuation<T> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(value: Result<T>) {
                result = value
                completed.set(true)
            }
        })
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!completed.get() && System.nanoTime() < deadline) Thread.sleep(5)
        if (!completed.get()) throw java.util.concurrent.TimeoutException("Provider request timed out after 20 seconds.")
        return result!!.getOrThrow()
    }

    private fun <T> runHomeSuspend(block: suspend () -> T, callback: (Result<T>) -> Unit) {
        block.startCoroutine(object : Continuation<T> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<T>) { callback(result) }
        })
    }

    private fun startHomepageBulkSave(providerName: String, sectionName: String, type: String) {
        val prefs = getSharedPreferences("catalog_admin_settings", MODE_PRIVATE)
        val endpoint = prefs.getString("endpoint", "").orEmpty()
        val key = runCatching { decryptAdminKey(prefs.getString("encrypted_admin_key", null)) }.getOrNull()
        if (endpoint.isBlank() || key.isNullOrBlank()) {
            AlertDialog.Builder(this).setTitle("Admin login required")
                .setMessage("Bulk save करने से पहले Admin Catalog में login करें।")
                .setPositiveButton("OPEN ADMIN") { _, _ -> showCatalogAdmin() }.setNegativeButton("CLOSE", null).show()
            return
        }
        val progress = AlertDialog.Builder(this).setTitle("BULK CATALOG SAVE")
            .setMessage("Provider catalog और उसकी Collections लोड हो रही हैं…").setCancelable(false).create()
        progress.show()
        homeSearchExecutor.execute {
            try {
                val found = linkedMapOf<String, Pair<ExtensionRuntime.HomePageItem, LinkedHashSet<String>>>()
                var page = 1
                var hasNext = true
                while (hasNext && page <= 20) {
                    var sectionHasNext = false
                    ExtensionRuntime.getMainPageProgressive(providerName, page) { section ->
                        if (sectionName.isBlank() || section.name.equals(sectionName, true)) {
                            section.items.forEach { item ->
                                val existing = found[item.url]
                                if (existing == null) found[item.url] = item to linkedSetOf(section.name)
                                else existing.second.add(section.name)
                            }
                            sectionHasNext = sectionHasNext || section.hasNext
                        }
                    }
                    hasNext = sectionHasNext
                    page++
                }
                val candidates = found.values.toList()
                if (candidates.isEmpty()) throw IllegalStateException("इस सेक्शन में कोई title नहीं मिला।")
                val catalog = adminRequest(endpoint, key, "GET").optJSONObject("catalog")
                    ?: throw IllegalStateException("Online catalog उपलब्ध नहीं है।")
                val categories = catalog.optJSONArray("categories") ?: throw IllegalStateException("Catalog categories missing.")
                val groups = linkedMapOf<String, JSONObject>()
                val itemArrays = linkedMapOf<String, JSONArray>()
                listOf("movies", "series", "videos").forEach { id ->
                    val group = (0 until categories.length()).mapNotNull { categories.optJSONObject(it) }
                        .firstOrNull { it.optString("id") == id }
                        ?: throw IllegalStateException("Catalog category missing: " + id)
                    groups[id] = group
                    itemArrays[id] = group.optJSONArray("items") ?: JSONArray()
                }
                var saved = 0
                var updated = 0
                var skipped = 0
                val failures = mutableListOf<String>()
                fun mergeProviderSections(entry: JSONObject, incoming: List<String>): Boolean {
                    val merged = linkedSetOf<String>()
                    jsonStringList(entry.optJSONArray("providerSections")).forEach(merged::add)
                    incoming.map { it.trim() }.filter { it.isNotBlank() }.forEach(merged::add)
                    if (merged.size == jsonStringList(entry.optJSONArray("providerSections")).size) return false
                    entry.put("providerSections", JSONArray(merged.toList()))
                    return true
                }
                candidates.forEachIndexed { index, candidate ->
                    val item = candidate.first
                    val providerSections = candidate.second.toList()
                    try {
                        val media = item.mediaType.orEmpty().uppercase()
                        val seriesSection = providerSections.any {
                            it.contains("series", true) || it.contains("webseries", true) ||
                                it.contains("reality show", true) || it.contains("tv show", true)
                        }
                        // Genre/collection metadata is optional: it must never gate a catalog import.
                        // CloudStream media type and explicit series section names determine the main catalog bucket.
                        val isSeries = media.contains("SERIES") || media == "TV" || media.contains("EPISODE") ||
                            media.contains("ANIME") || media.contains("CARTOON") || media.contains("SHOW") ||
                            seriesSection || sectionName.contains("series", true)
                        val targetId = if (isSeries) "series" else if (media.contains("LIVE") || media.contains("CHANNEL") || media.contains("VIDEO")) "videos" else "movies"
                        val items = itemArrays.getValue(targetId)
                        if (!isSeries) {
                            val duplicate = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
                                .firstOrNull { it.optString("title").trim().equals(item.title.trim(), true) }
                            if (duplicate != null) {
                                if (mergeProviderSections(duplicate, providerSections)) updated++ else skipped++
                            } else {
                                val stream = runSuspendBlocking { ExtensionRuntime.resolve(providerName, item.url) }.firstOrNull()
                                    ?: throw IllegalStateException("No playable stream")
                                val configId = "admin-" + java.util.UUID.randomUUID().toString()
                                val headers = JSONObject()
                                stream.headers.forEach { (k, v) -> headers.put(k, v) }
                                stream.referer?.takeIf { it.isNotBlank() }?.let { headers.put("Referer", it) }
                                val drm = JSONObject()
                                stream.drmUuid?.let { drm.put("uuid", it) }
                                stream.drmLicenseUrl?.let { drm.put("licenseUrl", it) }
                                stream.drmKid?.let { drm.put("kid", it) }
                                stream.drmKey?.let { drm.put("key", it) }
                                stream.drmKeyType?.let { drm.put("kty", it) }
                                stream.drmKeyRequestParameters.forEach { (k, v) -> drm.put(k, v) }
                                val mime = when (stream.streamType?.uppercase()) { "M3U8" -> "application/x-mpegURL"; "DASH" -> "application/dash+xml"; else -> "" }
                                privatePlaybackAdminRequest(endpoint, key, configId, JSONObject().put("url", stream.url).put("headers", headers).put("drm", drm).put("mimeType", mime))
                                val entry = JSONObject().put("id", configId).put("title", item.title).put("playbackConfigId", configId)
                                    .put("enabled", true).put("providerSections", JSONArray(providerSections))
                                (item.posterUrl?.takeIf { it.isNotBlank() } ?: item.backgroundPosterUrl?.takeIf { it.isNotBlank() })?.let { entry.put("posterUrl", it) }
                                if (item.posterHeaders.isNotEmpty()) { val ph = JSONObject(); item.posterHeaders.forEach { (k, v) -> ph.put(k, v) }; entry.put("posterHeaders", ph) }
                                item.plot?.takeIf { it.isNotBlank() }?.let { entry.put("description", it) }
                                item.year?.takeIf { it.isNotBlank() }?.let { entry.put("year", it) }
                                items.put(entry)
                                saved++
                            }
                        } else {
                            val episodes = runSuspendBlocking { ExtensionRuntime.loadSeriesEpisodes(providerName, item.url) }
                            if (episodes.isEmpty()) throw IllegalStateException("No episodes returned")
                            episodes.forEachIndexed { epIndex, ep ->
                                val season = ep.season ?: 0
                                val number = ep.episode ?: epIndex + 1
                                val duplicate = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
                                    .firstOrNull { old ->
                                        old.optString("seriesName").equals(item.title, true) &&
                                            old.optInt("season", -1) == season && old.optInt("episode", -1) == number
                                    }
                                if (duplicate != null) {
                                    if (mergeProviderSections(duplicate, providerSections)) updated++ else skipped++
                                } else {
                                    val stream = runSuspendBlocking { ExtensionRuntime.resolveEpisode(providerName, ep.data) }.firstOrNull()
                                        ?: throw IllegalStateException("No playable stream for S" + season + "E" + number)
                                    val configId = "admin-" + java.util.UUID.randomUUID().toString()
                                    val headers = JSONObject(); stream.headers.forEach { (k, v) -> headers.put(k, v) }
                                    stream.referer?.takeIf { it.isNotBlank() }?.let { headers.put("Referer", it) }
                                    val drm = JSONObject(); stream.drmUuid?.let { drm.put("uuid", it) }; stream.drmLicenseUrl?.let { drm.put("licenseUrl", it) }
                                    stream.drmKeyRequestParameters.forEach { (k, v) -> drm.put(k, v) }
                                    val mime = when (stream.streamType?.uppercase()) { "M3U8" -> "application/x-mpegURL"; "DASH" -> "application/dash+xml"; else -> "" }
                                    privatePlaybackAdminRequest(endpoint, key, configId, JSONObject().put("url", stream.url).put("headers", headers).put("drm", drm).put("mimeType", mime))
                                    val id = (item.title + "-s" + season + "-e" + number).lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(100)
                                    val entry = JSONObject().put("id", id).put("title", ep.name).put("seriesName", item.title)
                                        .put("season", season).put("seasonName", "Season " + season).put("episode", number)
                                        .put("episodeNumber", number).put("episodeTitle", ep.name).put("playbackConfigId", configId)
                                        .put("enabled", true).put("providerSections", JSONArray(providerSections))
                                    (ep.posterUrl?.takeIf { it.isNotBlank() } ?: ep.backgroundPosterUrl?.takeIf { it.isNotBlank() } ?: item.posterUrl?.takeIf { it.isNotBlank() } ?: item.backgroundPosterUrl?.takeIf { it.isNotBlank() })?.let { entry.put("posterUrl", it) }
                                    val phs = ep.posterHeaders.ifEmpty { item.posterHeaders }
                                    if (phs.isNotEmpty()) { val ph = JSONObject(); phs.forEach { (k, v) -> ph.put(k, v) }; entry.put("posterHeaders", ph) }
                                    ep.description?.takeIf { it.isNotBlank() }?.let { entry.put("description", it) }
                                    items.put(entry)
                                    saved++
                                }
                            }
                        }
                    } catch (error: Exception) { failures.add(item.title + ": " + (error.message ?: error.javaClass.simpleName)) }
                    val done = index + 1
                    runOnUiThread { if (!isFinishing && !isDestroyed) progress.setMessage(done.toString() + " / " + candidates.size + " titles · Saved " + saved + " · Collections updated " + updated) }
                }
                if (saved > 0 || updated > 0) {
                    groups.forEach { (id, group) -> group.put("items", itemArrays.getValue(id)) }
                    adminRequest(endpoint, key, "PUT", catalog)
                }
                runOnUiThread {
                    progress.dismiss()
                    val report = "New items saved: " + saved + "\nExisting items linked to new Collections: " + updated +
                        "\nAlready present: " + skipped + "\nFailed: " + failures.size +
                        if (failures.isEmpty()) "" else "\n\n" + failures.take(10).joinToString("\n")
                    AlertDialog.Builder(this).setTitle("BULK SAVE COMPLETE").setMessage(report).setPositiveButton("OK", null).show()
                    if (saved > 0 || updated > 0) refreshRemoteMediaCatalog()
                }
            } catch (error: Exception) {
                runOnUiThread { progress.dismiss(); AlertDialog.Builder(this).setTitle("Bulk save failed").setMessage(error.message ?: error.javaClass.simpleName).setPositiveButton("OK", null).show() }
            }
        }
    }

    private fun showHomeItemDetails(item: ExtensionRuntime.ProviderSearchResult) {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(8))
        }
        val backdrop = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF303846.toInt())
            contentDescription = "${item.title} background"
        }
        content.addView(backdrop, LinearLayout.LayoutParams(-1, dp(170)))
        val backdropUrl = item.backgroundPosterUrl ?: item.posterUrl
        if (!backdropUrl.isNullOrBlank()) {
            val imageHeaders = Headers.Builder().apply {
                item.posterHeaders.forEach { (key, value) -> add(key, value) }
            }.build()
            backdrop.load(backdropUrl) {
                headers(imageHeaders)
                crossfade(true)
                memoryCachePolicy(CachePolicy.ENABLED)
                diskCachePolicy(CachePolicy.ENABLED)
                placeholder(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                error(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
            }
        }
        item.logoUrl?.takeIf { it.isNotBlank() }?.let { logoUrl ->
            val logo = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "${item.title} logo"
            }
            content.addView(logo, LinearLayout.LayoutParams(-1, dp(66)).apply {
                topMargin = dp(8)
            })
            logo.load(logoUrl) {
                crossfade(true)
                placeholder(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                error(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
            }
        }
        content.addView(TextView(this).apply {
            text = item.title
            textSize = 19f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, dp(10), 0, dp(5))
        })
        content.addView(TextView(this).apply {
            text = listOfNotNull(item.providerName, item.mediaType, item.year, item.quality).joinToString(" · ")
            textSize = 12f
            setTextColor(0xFFC9C6D6.toInt())
        })
        item.plot?.takeIf { it.isNotBlank() }?.let { plot ->
            content.addView(TextView(this).apply {
                text = plot
                textSize = 14f
                setTextColor(0xFFE0E5EC.toInt())
                setPadding(0, dp(10), 0, dp(8))
            })
        }
        val isSeriesResult = item.mediaType.orEmpty().contains("series", ignoreCase = true) ||
            item.mediaType.orEmpty().contains("tv show", ignoreCase = true)
        AlertDialog.Builder(this).setTitle("Details").setView(content)
            .setPositiveButton("PLAY") { _, _ -> resolveHomeProviderResult(item) }
            .setNeutralButton(if (isSeriesResult) "IMPORT SERIES" else "ADD TO CATALOG") { _, _ ->
                if (isSeriesResult) loadSeriesForCatalogImport(item)
                else resolveHomeProviderResult(item)
            }
            .setNegativeButton("CLOSE", null).show()
    }

    private fun loadSeriesForCatalogImport(item: ExtensionRuntime.ProviderSearchResult) {
        Toast.makeText(this, "सीरीज़ के एपिसोड लोड हो रहे हैं…", Toast.LENGTH_SHORT).show()
        homeSearchExecutor.execute {
            val result = runCatching { runSuspendBlocking { ExtensionRuntime.loadSeriesEpisodes(item.providerName, item.url) } }
            runOnUiThread {
                result.onFailure { error ->
                    AlertDialog.Builder(this).setTitle("Series import unavailable")
                        .setMessage(error.message ?: error.javaClass.simpleName).setPositiveButton("OK", null).show()
                }.onSuccess { episodes ->
                    if (episodes.isEmpty()) {
                        AlertDialog.Builder(this).setTitle("No episodes found")
                            .setMessage("इस provider ने कोई episode सूची नहीं दी।").setPositiveButton("OK", null).show()
                    } else {
                        val labels = episodes.map { ep -> "S${ep.season ?: "?"} · E${ep.episode ?: "?"} · ${ep.name}" }.toTypedArray()
                        AlertDialog.Builder(this).setTitle("IMPORT ${episodes.size} EPISODES")
                            .setMessage("हर episode अलग resolve और encrypt होगा। पूरी सूची जोड़ने के लिए BULK IMPORT चुनें।")
                            .setItems(labels) { _, index ->
                                val ep = episodes[index]
                                AlertDialog.Builder(this).setTitle(ep.name)
                                    .setMessage("केवल यह episode Cloudflare Series Catalog में जोड़ें?")
                                    .setNegativeButton("CANCEL", null)
                                    .setPositiveButton("IMPORT") { _, _ -> importResolvedSeriesEpisodes(item, listOf(ep)) }.show()
                            }
                            .setNeutralButton("BULK IMPORT ALL") { _, _ -> importResolvedSeriesEpisodes(item, episodes) }
                            .setNegativeButton("CLOSE", null).show()
                    }
                }
            }
        }
    }

    private fun importResolvedSeriesEpisodes(series: ExtensionRuntime.ProviderSearchResult, episodes: List<ExtensionRuntime.SeriesEpisode>) {
        val prefs = getSharedPreferences("catalog_admin_settings", MODE_PRIVATE)
        val endpoint = prefs.getString("endpoint", "").orEmpty()
        val key = runCatching { decryptAdminKey(prefs.getString("encrypted_admin_key", null)) }.getOrNull()
        if (endpoint.isBlank() || key.isNullOrBlank()) {
            Toast.makeText(this, "Cloudflare Admin में पहले login करें।", Toast.LENGTH_LONG).show()
            showCatalogAdmin()
            return
        }
        val progress = AlertDialog.Builder(this).setTitle("BULK SERIES IMPORT")
            .setMessage("0 / ${episodes.size} episodes processed…").setCancelable(false).create()
        progress.show()
        Thread {
            try {
                val catalog = adminRequest(endpoint, key, "GET").optJSONObject("catalog")
                    ?: throw IllegalStateException("Cloudflare catalog unavailable.")
                val categories = catalog.optJSONArray("categories") ?: throw IllegalStateException("Catalog categories missing.")
                val group = (0 until categories.length()).mapNotNull { categories.optJSONObject(it) }
                    .firstOrNull { it.optString("id") == "series" }
                    ?: throw IllegalStateException("Series category is missing.")
                val items = group.optJSONArray("items") ?: JSONArray()
                val existing = (0 until items.length()).mapNotNull { items.optJSONObject(it)?.optString("id") }.toMutableSet()
                val failures = mutableListOf<String>()
                var saved = 0
                episodes.forEachIndexed { index, episode ->
                    try {
                        val stream = runSuspendBlocking { ExtensionRuntime.resolveEpisode(series.providerName, episode.data) }.firstOrNull()
                            ?: throw IllegalStateException("No playable stream")
                        val configId = java.util.UUID.randomUUID().toString().replace("-", "")
                        val headers = JSONObject()
                        stream.headers.forEach { (name, value) -> headers.put(name, value) }
                        stream.referer?.takeIf { it.isNotBlank() }?.let { headers.put("Referer", it) }
                        val drm = JSONObject()
                        stream.drmUuid?.let { drm.put("uuid", it) }
                        stream.drmLicenseUrl?.let { drm.put("licenseUrl", it) }
                        stream.drmKeyRequestParameters.forEach { (name, value) -> drm.put(name, value) }
                        val mime = when (stream.streamType?.uppercase()) { "M3U8" -> "application/x-mpegURL"; "DASH" -> "application/dash+xml"; else -> "" }
                        privatePlaybackAdminRequest(endpoint, key, configId,
                            JSONObject().put("url", stream.url).put("headers", headers).put("drm", drm).put("mimeType", mime))
                        val season = episode.season ?: 0
                        val number = episode.episode ?: index + 1
                        val id = (series.title + "-s" + season + "-e" + number).lowercase()
                            .replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(100)
                        if (!existing.add(id)) throw IllegalStateException("Duplicate episode ID")
                        val entry = JSONObject().put("id", id).put("title", episode.name)
                            .put("seriesName", series.title).put("season", season)
                            .put("seasonName", "Season " + season).put("episode", number)
                            .put("episodeNumber", number).put("episodeTitle", episode.name)
                            .put("playbackConfigId", configId).put("enabled", true)
                        (episode.posterUrl?.takeIf { it.isNotBlank() }
                            ?: episode.backgroundPosterUrl?.takeIf { it.isNotBlank() }
                            ?: series.posterUrl?.takeIf { it.isNotBlank() }
                            ?: series.backgroundPosterUrl?.takeIf { it.isNotBlank() })
                            ?.let { entry.put("posterUrl", it) }
                        val episodePosterHeaders = episode.posterHeaders.ifEmpty { series.posterHeaders }
                        if (episodePosterHeaders.isNotEmpty()) {
                            val posterHeaders = JSONObject()
                            episodePosterHeaders.forEach { (name, value) -> posterHeaders.put(name, value) }
                            entry.put("posterHeaders", posterHeaders)
                        }
                        episode.description?.takeIf { it.isNotBlank() }?.let { entry.put("description", it) }
                        items.put(entry)
                        saved++
                    } catch (error: Exception) {
                        failures.add("S${episode.season ?: "?"}E${episode.episode ?: index + 1}: ${error.message ?: error.javaClass.simpleName}")
                    }
                    runOnUiThread { progress.setMessage("$saved / ${episodes.size} episodes processed…") }
                }
                group.put("items", items)
                if (saved > 0) adminRequest(endpoint, key, "PUT", catalog)
                runOnUiThread {
                    progress.dismiss()
                    val report = "Saved: $saved / ${episodes.size} episodes." +
                        if (failures.isEmpty()) "\nCatalog publish completed." else "\n\nFailed:\n" + failures.take(12).joinToString("\n")
                    AlertDialog.Builder(this).setTitle("SERIES IMPORT REPORT").setMessage(report).setPositiveButton("OK", null).show()
                    if (saved > 0) refreshRemoteMediaCatalog()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    progress.dismiss()
                    AlertDialog.Builder(this).setTitle("Bulk import failed")
                        .setMessage(error.message ?: error.javaClass.simpleName).setPositiveButton("OK", null).show()
                }
            }
        }.start()
    }

    private fun resolveHomeProviderResult(item: ExtensionRuntime.ProviderSearchResult) {
        Toast.makeText(this, "Resolving ${item.title} · ${item.providerName}", Toast.LENGTH_SHORT).show()
        homeSearchExecutor.execute {
            runHomeSuspend({ ExtensionRuntime.resolve(item.providerName, item.url) }) { result ->
                runOnUiThread {
                    result.onFailure { error ->
                        // Series LoadResponses expose episodes rather than a movie dataUrl.
                        // If ordinary resolution reports missing playback data, load the
                        // episode list and let the user choose an episode to resolve.
                        if (error.message?.contains("no playback data", ignoreCase = true) == true) {
                            homeSearchExecutor.execute {
                                val episodeResult = runCatching {
                                    runSuspendBlocking { ExtensionRuntime.loadSeriesEpisodes(item.providerName, item.url) }
                                }
                                runOnUiThread {
                                    episodeResult.onSuccess { episodes ->
                                        if (episodes.isEmpty()) {
                                            AlertDialog.Builder(this).setTitle("Series episodes unavailable")
                                                .setMessage("Provider ने playback data या episode list नहीं दी।")
                                                .setPositiveButton("OK", null).show()
                                        } else {
                                            val labels = episodes.map { ep ->
                                                "S${ep.season ?: "?"} · E${ep.episode ?: "?"} · ${ep.name}"
                                            }.toTypedArray()
                                            AlertDialog.Builder(this).setTitle("${item.title} · Episodes")
                                                .setItems(labels) { _, index ->
                                                    resolveHomeProviderEpisode(item.title, item.providerName, episodes[index].data)
                                                }
                                                .setNegativeButton("CLOSE", null).show()
                                        }
                                    }.onFailure { episodeError ->
                                        AlertDialog.Builder(this).setTitle("Source resolution failed")
                                            .setMessage(episodeError.message ?: error.message ?: error.javaClass.simpleName)
                                            .setPositiveButton("OK", null).show()
                                    }
                                }
                            }
                        } else {
                            AlertDialog.Builder(this).setTitle("Source resolution failed")
                                .setMessage(error.message ?: error.javaClass.simpleName).setPositiveButton("OK", null).show()
                        }
                    }.onSuccess { streams ->
                        if (streams.isEmpty()) {
                            AlertDialog.Builder(this).setTitle("No playable streams")
                                .setMessage("इस provider ने इस title के लिए कोई playable link नहीं दिया।")
                                .setPositiveButton("OK", null).show()
                        } else {
                            val labels = streams.map { stream ->
                                listOf(stream.sourceName, stream.quality?.let { "${it}p" }, stream.streamType)
                                    .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
                            }.toTypedArray()
                            AlertDialog.Builder(this).setTitle(item.title)
                                .setItems(labels) { _, index ->
                                    val selected = streams[index]
                                    AlertDialog.Builder(this).setTitle(item.title)
                                        .setMessage("Selected source: " + selected.sourceName + (selected.quality?.let { " · ${it}p" } ?: "") + "\nWhat would you like to do?")
                                        .setPositiveButton("PLAY") { _, _ -> playHomeResolvedStream(item.title, selected) }
                                        .setNeutralButton("ADD TO CATALOG") { _, _ -> addHomeMovieToCatalog(item, selected) }
                                        .setNegativeButton("CLOSE", null).show()
                                }
                                .setNegativeButton("CLOSE", null).show()
                        }
                    }
                }
            }
        }
    }

    private fun addHomeMovieToCatalog(item: ExtensionRuntime.ProviderSearchResult, stream: ExtensionRuntime.ResolvedStream) {
        val headers = JSONObject()
        stream.headers.forEach { (name, value) -> headers.put(name, value) }
        stream.referer?.takeIf { it.isNotBlank() }?.let { headers.put("Referer", it) }
        val drm = JSONObject()
        stream.drmUuid?.let { drm.put("uuid", it) }
        stream.drmLicenseUrl?.let { drm.put("licenseUrl", it) }
        stream.drmKid?.let { drm.put("kid", it) }
        stream.drmKey?.let { drm.put("key", it) }
        stream.drmKeyType?.let { drm.put("kty", it) }
        val mime = when (stream.streamType?.uppercase()) {
            "M3U8" -> "application/x-mpegURL"
            "DASH" -> "application/dash+xml"
            else -> ""
        }
        val playback = JSONObject().put("url", stream.url).put("headers", headers)
            .put("drm", drm).put("mimeType", mime)
        val prefill = JSONObject().put("title", item.title).put("category", "Movies")
            .put("streamUrl", stream.url).put("package", "NOVA_PLAYBACK_V1:" + playback.toString())
        (item.posterUrl?.takeIf { it.isNotBlank() } ?: item.backgroundPosterUrl?.takeIf { it.isNotBlank() })
            ?.let { prefill.put("posterUrl", it) }
        if (item.posterHeaders.isNotEmpty()) {
            val posterHeaders = JSONObject()
            item.posterHeaders.forEach { (name, value) -> posterHeaders.put(name, value) }
            prefill.put("posterHeaders", posterHeaders)
        }
        item.plot?.takeIf { it.isNotBlank() }?.let { prefill.put("description", it) }
        item.year?.takeIf { it.isNotBlank() }?.let { prefill.put("year", it) }
        loadAdminCatalogForMovie(prefill)
    }

    private fun loadAdminCatalogForMovie(prefill: JSONObject) {
        val prefs = getSharedPreferences("catalog_admin_settings", MODE_PRIVATE)
        val endpoint = prefs.getString("endpoint", "").orEmpty()
        val key = runCatching { decryptAdminKey(prefs.getString("encrypted_admin_key", null)) }.getOrNull()
        if (endpoint.isBlank() || key.isNullOrBlank()) {
            AlertDialog.Builder(this).setTitle("Admin login required")
                .setMessage("Movie को Cloudflare Movies Catalog में जोड़ने के लिए पहले Admin login करें।")
                .setPositiveButton("OPEN ADMIN LOGIN") { _, _ -> showCatalogAdmin() }
                .setNegativeButton("CLOSE", null).show()
            return
        }
        loadAdminCatalog(endpoint, key, prefill)
    }

    private fun resolveHomeProviderEpisode(title: String, providerName: String, episodeData: String) {
        Toast.makeText(this, "Episode source resolve हो रहा है…", Toast.LENGTH_SHORT).show()
        homeSearchExecutor.execute {
            val result = runCatching {
                runSuspendBlocking { ExtensionRuntime.resolveEpisode(providerName, episodeData) }
            }
            runOnUiThread {
                result.onFailure { error ->
                    AlertDialog.Builder(this).setTitle("Episode resolution failed")
                        .setMessage(error.message ?: error.javaClass.simpleName).setPositiveButton("OK", null).show()
                }.onSuccess { streams ->
                    if (streams.isEmpty()) {
                        AlertDialog.Builder(this).setTitle("No playable streams")
                            .setMessage("इस episode के लिए provider ने कोई playable link नहीं दिया।")
                            .setPositiveButton("OK", null).show()
                    } else {
                        val labels = streams.map { stream ->
                            listOf(stream.sourceName, stream.quality?.let { "${it}p" }, stream.streamType)
                                .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
                        }.toTypedArray()
                        AlertDialog.Builder(this).setTitle(title)
                            .setItems(labels) { _, index -> playHomeResolvedStream(title, streams[index]) }
                            .setNegativeButton("CLOSE", null).show()
                    }
                }
            }
        }
    }

    private fun playHomeResolvedStream(title: String, stream: ExtensionRuntime.ResolvedStream) {
        val headers = JSONObject()
        stream.headers.forEach { (key, value) -> headers.put(key, value) }
        stream.referer?.takeIf { it.isNotBlank() }?.let { headers.put("Referer", it) }
        val drm = JSONObject()
        stream.drmUuid?.let { drm.put("uuid", it) }
        stream.drmLicenseUrl?.let { drm.put("licenseUrl", it) }
        stream.drmKid?.let { drm.put("kid", it) }
        stream.drmKey?.let { drm.put("key", it) }
        stream.drmKeyType?.let { drm.put("kty", it) }
        val subtitleArray = JSONArray()
        stream.subtitles.forEach { subtitle ->
            subtitleArray.put(JSONObject().put("language", subtitle.language).put("url", subtitle.url))
        }
        val mime = when (stream.streamType?.uppercase()) {
            "M3U8" -> "application/x-mpegURL"
            "DASH" -> "application/dash+xml"
            else -> null
        }
        startActivity(android.content.Intent(this, MainActivity::class.java).apply {
            action = "com.manutech.universalstreamplayer.PLAY_STREAM"
            putExtra("media_url", stream.url)
            putExtra("media_title", title)
            putExtra("media_mime", mime)
            putExtra("media_referer", stream.referer)
            putExtra("media_headers", headers.toString())
            if (subtitleArray.length() > 0) putExtra("media_subtitles", subtitleArray.toString())
            if (stream.drmUuid != null) putExtra("universal_player_drm", drm.toString())
        })
    }

    private fun closeIptvScreen() {
        isIptvScreen = false
        val screen = iptvScreenContainer ?: return
        (screen.parent as? android.view.ViewGroup)?.removeView(screen)
        iptvScreenContainer = null
        val originalParent = iptvOriginalScrollParent
        if (originalParent != null) {
            (playerContainer.parent as? android.view.ViewGroup)?.removeView(playerContainer)
            originalParent.addView(rootScroll, android.view.ViewGroup.LayoutParams(-1, -1))
            rootContent.addView(playerContainer, 1, LinearLayout.LayoutParams(-1, (230 * resources.displayMetrics.density).toInt()))
            manualActionBar?.let { bar -> (bar.parent as? android.view.ViewGroup)?.removeView(bar); rootContent.addView(bar, 2) }
            val playbackStillActive = currentPlaybackUri != null && player?.let {
                it.mediaItemCount > 0 && it.playbackState != Player.STATE_IDLE && it.playbackState != Player.STATE_ENDED
            } == true
            playerContainer.visibility = if (playbackStillActive) View.VISIBLE else View.GONE
            manualActionBar?.visibility = if (playbackStillActive) View.VISIBLE else View.GONE
            findViewById<View?>(R.id.player_empty_state)?.visibility = View.GONE
            rootFrame.visibility = View.VISIBLE
            rootContent.visibility = View.VISIBLE
            rootScroll.visibility = View.VISIBLE
            for (index in 0 until rootContent.childCount) {
                val child = rootContent.getChildAt(index)
                if (child !== playerContainer && child !== manualActionBar) child.visibility = View.VISIBLE
            }
            rootScroll.post { rootScroll.requestLayout(); rootContent.requestLayout() }
        }
    }

    private fun categoryEmoji(category: String): String {
        val c = category.lowercase()
        return when { c.contains("devotional") || c.contains("bhakti") || c.contains("spiritual") -> "🛕"; c.contains("news") -> "📰"; c.contains("music") -> "🎵"; c.contains("sport") -> "🏏"; c.contains("movie") || c.contains("cinema") -> "🎬"; c.contains("kids") -> "🧸"; c.contains("entertain") -> "📺"; else -> "▶" }
    }

    private fun showIptvChannels(category: String) {
        val entries = libraryEntries.filter { it.category == "IPTV: $category" }
        if (entries.isEmpty()) return
        AlertDialog.Builder(this).setTitle(category)
            .setItems(entries.map { it.title }.toTypedArray()) { _, index ->
                status.text = "Loading ${entries[index].title}…"
                playSavedStream(entries[index].uri)
            }
            .setNegativeButton("BACK") { _, _ -> showIptvCategories() }
            .show()
    }

    private data class LocalVideoEntry(val uri: Uri, val name: String, val category: String, val durationMs: Long)
    private var pendingLocalRenameUri: Uri? = null
    private var pendingLocalRenameName: String? = null
    private val localMediaPermissionResult = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val target = pendingLocalRenameUri
            val newName = pendingLocalRenameName
            if (target != null && !newName.isNullOrBlank()) {
                val values = ContentValues().apply { put(MediaStore.Video.Media.DISPLAY_NAME, newName) }
                runCatching { contentResolver.update(target, values, null, null) }
                    .onSuccess { Toast.makeText(this, "नाम बदल दिया गया।", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(this, "नाम नहीं बदल सका।", Toast.LENGTH_LONG).show() }
            } else Toast.makeText(this, "वीडियो डिलीट हो गया।", Toast.LENGTH_SHORT).show()
        }
        pendingLocalRenameUri = null
        pendingLocalRenameName = null
        showLocalFiles()
    }

    private fun queryLocalVideos(): List<LocalVideoEntry> {
        val result = mutableListOf<LocalVideoEntry>()
        val projection = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.RELATIVE_PATH, MediaStore.Video.Media.DURATION)
        runCatching {
            contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, projection, null, null, MediaStore.Video.Media.DATE_ADDED + " DESC")?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val pathCol = cursor.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
                val durationCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol).orEmpty().ifBlank { "Video " + id }
                    val folder = if (pathCol >= 0) cursor.getString(pathCol).orEmpty().lowercase() else ""
                    val category = when { folder.contains("download") -> "Downloaded"; folder.contains("dcim") || folder.contains("camera") -> "Camera"; folder.contains("movies") -> "Movies"; else -> "Other videos" }
                    val duration = if (durationCol >= 0) cursor.getLong(durationCol) else 0L
                    val uri = android.content.ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    result.add(LocalVideoEntry(uri, name, category, duration))
                }
            }
        }.onFailure { Toast.makeText(this, "फोन के वीडियो नहीं पढ़ सके: " + it.message, Toast.LENGTH_LONG).show() }
        return result
    }

    private fun showLocalFiles() {
        val permission = if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_VIDEO else android.Manifest.permission.READ_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(permission), 73016)
            return
        }
        val videos = queryLocalVideos()
        val categories = listOf("All videos", "Downloaded", "Movies", "Camera", "Other videos")
        val counts = videos.groupingBy { it.category }.eachCount()
        val labels = categories.map { name -> name + "  •  " + (if (name == "All videos") videos.size else counts[name] ?: 0) }.toTypedArray()
        AlertDialog.Builder(this).setTitle("LOCAL VIDEOS").setItems(labels) { _, index ->
            val category = categories[index]
            showLocalVideoList(category, if (category == "All videos") videos else videos.filter { it.category == category })
        }.setNegativeButton("CLOSE", null).show()
    }

    private fun showLocalVideoList(category: String, entries: List<LocalVideoEntry>) {
        if (entries.isEmpty()) { AlertDialog.Builder(this).setTitle(category).setMessage("इस कैटेगरी में कोई वीडियो नहीं मिला।").setPositiveButton("OK", null).show(); return }
        val labels = entries.map { entry -> entry.name + if (entry.durationMs > 0) "  •  " + (entry.durationMs / 60000) + ":" + ((entry.durationMs / 1000) % 60).toString().padStart(2, '0') else "" }.toTypedArray()
        AlertDialog.Builder(this).setTitle(category + " • " + entries.size).setItems(labels) { _, index ->
            val entry = entries[index]
            AlertDialog.Builder(this).setTitle(entry.name).setItems(arrayOf("PLAY", "RENAME", "DELETE")) { _, action ->
                when (action) {
                    0 -> { setPlayerOnlyVisible(true); play(entry.uri, contentResolver.getType(entry.uri)) }
                    1 -> renameLocalVideo(entry)
                    2 -> deleteLocalVideo(entry)
                }
            }.setNegativeButton("CANCEL", null).show()
        }.setNegativeButton("BACK") { _, _ -> showLocalFiles() }.show()
    }

    private fun renameLocalVideo(entry: LocalVideoEntry) {
        val input = EditText(this).apply { setText(entry.name); setSelection(text.length) }
        AlertDialog.Builder(this).setTitle("Rename video").setView(input).setPositiveButton("SAVE") { _, _ ->
            val name = input.text.toString().trim()
            if (name.isBlank()) return@setPositiveButton
            if (Build.VERSION.SDK_INT >= 30) {
                pendingLocalRenameUri = entry.uri; pendingLocalRenameName = name
                val request = MediaStore.createWriteRequest(contentResolver, listOf(entry.uri))
                localMediaPermissionResult.launch(androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build())
            } else {
                val values = ContentValues().apply { put(MediaStore.Video.Media.DISPLAY_NAME, name) }
                runCatching { contentResolver.update(entry.uri, values, null, null) }.onSuccess { showLocalFiles() }.onFailure { Toast.makeText(this, "Rename failed", Toast.LENGTH_LONG).show() }
            }
        }.setNegativeButton("CANCEL", null).show()
    }

    private fun deleteLocalVideo(entry: LocalVideoEntry) {
        AlertDialog.Builder(this).setTitle("Delete video?").setMessage(entry.name + "\nयह वीडियो फोन से डिलीट होगा।").setPositiveButton("DELETE") { _, _ ->
            if (Build.VERSION.SDK_INT >= 30) {
                pendingLocalRenameUri = entry.uri; pendingLocalRenameName = null
                val request = MediaStore.createDeleteRequest(contentResolver, listOf(entry.uri))
                localMediaPermissionResult.launch(androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build())
            } else {
                runCatching { contentResolver.delete(entry.uri, null, null) }.onSuccess { showLocalFiles() }.onFailure { Toast.makeText(this, "Delete failed", Toast.LENGTH_LONG).show() }
            }
        }.setNegativeButton("CANCEL", null).show()
    }
    private fun importMedia(uri: Uri) {
        keepUriPermission(uri)
        val mime = contentResolver.getType(uri).orEmpty()
        val category = if (mime.startsWith("audio/")) "Music" else "Movies & Videos"
        val title = queryDisplayName(uri)
        addLibraryEntry(LibraryEntry(title, uri.toString(), category, false))
        play(uri, mime.ifBlank { null })
    }


    // Remote Movies / Videos / Series catalog. Served by the Cloudflare Worker backed by the private GitHub catalog.
    private data class RemoteMediaEntry(
        val id: String,
        val title: String,
        val category: String,
        val streamUrl: String,
        val posterUrl: String = "",
        val year: String = "",
        val rating: String = "",
        val description: String = "",
        val season: String = "",
        val episode: String = "",
        val episodeTitle: String = "",
        val genre: String = "",
        val director: String = "",
        val cast: String = "",
        val language: String = "",
        val playbackValue: String = streamUrl,
        val isPlaylist: Boolean = false,
        val playbackConfigId: String = "",
        val posterHeaders: Map<String, String> = emptyMap(),
        val seriesName: String = "",
        val seasonName: String = "",
        val providerSections: List<String> = emptyList()
    )

    private val remoteMediaEntries = mutableListOf<RemoteMediaEntry>()
    private val mediaCatalogPrefs by lazy { getSharedPreferences("universal_media_catalog", MODE_PRIVATE) }
    private val mediaCatalogApiUrl = "https://raw.githubusercontent.com/BDM012395/Universal-Player-Updates/main/media-catalog/catalog.json"
    private val privatePlaybackApiBase = "https://universal-player-catalog-admin.veersingh-dhaked93.workers.dev"

    private fun jsonObjectStringMap(value: JSONObject?): Map<String, String> {
        if (value == null) return emptyMap()
        return buildMap {
            val keys = value.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val item = value.optString(key)
                if (key.isNotBlank() && item.isNotBlank()) put(key, item)
            }
        }
    }

    private fun jsonStringList(value: JSONArray?): List<String> {
        if (value == null) return emptyList()
        return buildList {
            for (index in 0 until value.length()) {
                value.optString(index).trim().takeIf { it.isNotBlank() }?.let(::add)
            }
        }.distinctBy { it.lowercase(java.util.Locale.ROOT) }
    }

    private fun mediaPlaybackValue(item: JSONObject, streamUrl: String): String {
        val explicitPackage = item.optString("playbackPackage").trim()
            .ifBlank { item.optString("package").trim() }
        if (explicitPackage.startsWith("NOVA_PLAYBACK_V1:")) return explicitPackage
        val hasPlaybackOptions = item.has("headers") || item.has("drm") || item.has("clearKey") || item.has("mimeType")
        if (!hasPlaybackOptions) return streamUrl
        val payload = JSONObject().put("url", streamUrl)
        listOf("headers", "drm", "clearKey", "mimeType").forEach { key ->
            if (item.has(key) && !item.isNull(key)) payload.put(key, item.get(key))
        }
        return "NOVA_PLAYBACK_V1:" + payload.toString()
    }

    private fun refreshRemoteMediaCatalog(onComplete: (() -> Unit)? = null) {
        Thread {
            try {
                val catalogUrl = mediaCatalogApiUrl + "?refresh=" + System.currentTimeMillis()
                val connection = java.net.URL(catalogUrl).openConnection()
                connection.useCaches = false
                connection.setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
                connection.setRequestProperty("Pragma", "no-cache")
                connection.connectTimeout = 12000
                connection.readTimeout = 18000
                val root = JSONObject(connection.getInputStream().bufferedReader().use { it.readText() })
                if (root.optInt("schemaVersion", -1) != 1) {
                    throw IllegalArgumentException("Unsupported catalog schema")
                }
                val categories = root.optJSONArray("categories")
                    ?: throw IllegalArgumentException("Catalog is missing categories")
                val categoryIds = mutableSetOf<String>()
                for (index in 0 until categories.length()) {
                    val group = categories.optJSONObject(index)
                        ?: throw IllegalArgumentException("Invalid catalog category")
                    val id = group.optString("id").trim().lowercase()
                    if (id in listOf("movies", "videos", "series")) {
                        if (group.optJSONArray("items") == null) {
                            throw IllegalArgumentException("Category items are missing")
                        }
                        categoryIds.add(id)
                    }
                }
                if (!categoryIds.containsAll(listOf("movies", "videos", "series"))) {
                    throw IllegalArgumentException("Catalog categories are incomplete")
                }
                val loaded = mutableListOf<RemoteMediaEntry>()
                for (i in 0 until categories.length()) {
                    val categoryObject = categories.optJSONObject(i) ?: continue
                    if (!categoryObject.optBoolean("enabled", true)) continue
                    val categoryId = categoryObject.optString("id").trim().lowercase()
                    val category = when (categoryId) {
                        "movies" -> "Movies"
                        "videos" -> "Live TV & Sports"
                        "series" -> "Series"
                        else -> continue
                    }
                    val items = categoryObject.optJSONArray("items") ?: JSONArray()
                    for (j in 0 until items.length()) {
                        val item = items.optJSONObject(j) ?: continue
                        if (!item.optBoolean("enabled", true)) continue
                        val title = item.optString("title").trim()
                        val streamUrl = item.optString("streamUrl").trim()
                            .ifBlank { item.optString("url").trim() }
                            .ifBlank { item.optString("uri").trim() }
                        val playbackConfigId = item.optString("playbackConfigId").trim()
                        val parsed = Uri.parse(streamUrl)
                        val hasPrivateConfig = playbackConfigId.isNotBlank()
                        if (title.isBlank() || (!hasPrivateConfig && (parsed.scheme !in listOf("http", "https") || parsed.host.isNullOrBlank()))) continue
                        loaded.add(RemoteMediaEntry(
                            item.optString("id", categoryId + "-" + j),
                            title, category, streamUrl,
                            item.optString("posterUrl").trim().ifBlank { item.optString("imageUrl").trim() }.ifBlank { item.optString("thumbnailUrl").trim() },
                            item.optString("year").trim(),
                            item.optString("rating").trim(),
                            item.optString("description").trim(),
                            item.optString("season").trim(),
                            item.optString("episode").trim(),
                            item.optString("episodeTitle").trim(),
                            item.optString("genre").trim(),
                            item.optString("director").trim(),
                            item.optString("cast").trim(),
                            item.optString("language").trim(),
                            mediaPlaybackValue(item, streamUrl),
                            item.optBoolean("playlist", false),
                            playbackConfigId,
                            posterHeaders = jsonObjectStringMap(item.optJSONObject("posterHeaders")),
                            seriesName = item.optString("seriesName").trim(),
                            seasonName = item.optString("seasonName").trim(),
                            providerSections = jsonStringList(item.optJSONArray("providerSections"))
                        ))
                    }
                }
                runOnUiThread {
                    remoteMediaEntries.clear()
                    remoteMediaEntries.addAll(loaded)
                    mediaCatalogPrefs.edit().putString("cached_catalog", root.toString()).apply()
                    onComplete?.invoke()
                }
            } catch (_: Exception) {
                // Keep the last known-good catalog when the API is temporarily unavailable.
                // The caller may update dialogs/views, so always invoke it on the UI thread.
                runOnUiThread { onComplete?.invoke() }
            }
        }.start()
    }

    private fun loadCachedMediaCatalog() {
        try {
            val raw = mediaCatalogPrefs.getString("cached_catalog", null) ?: return
            val root = JSONObject(raw)
            if (root.optInt("schemaVersion", -1) != 1) return
            val categories = root.optJSONArray("categories") ?: return
            val cachedCategoryIds = mutableSetOf<String>()
            for (index in 0 until categories.length()) {
                val group = categories.optJSONObject(index) ?: return
                val id = group.optString("id").trim().lowercase()
                if (id in listOf("movies", "videos", "series")) {
                    if (group.optJSONArray("items") == null) return
                    cachedCategoryIds.add(id)
                }
            }
            if (!cachedCategoryIds.containsAll(listOf("movies", "videos", "series"))) return
            remoteMediaEntries.clear()
            for (i in 0 until categories.length()) {
                val group = categories.optJSONObject(i) ?: continue
                if (!group.optBoolean("enabled", true)) continue
                val id = group.optString("id").lowercase()
                val category = when (id) {
                    "movies" -> "Movies"
                    "videos" -> "Live TV & Sports"
                    "series" -> "Series"
                    else -> continue
                }
                val items = group.optJSONArray("items") ?: JSONArray()
                for (j in 0 until items.length()) {
                    val item = items.optJSONObject(j) ?: continue
                    if (!item.optBoolean("enabled", true)) continue
                    val stream = item.optString("streamUrl").trim()
                        .ifBlank { item.optString("url").trim() }
                        .ifBlank { item.optString("uri").trim() }
                    val playbackConfigId = item.optString("playbackConfigId").trim()
                    val parsed = Uri.parse(stream)
                    if (item.optString("title").isBlank() || (playbackConfigId.isBlank() && (parsed.scheme !in listOf("http", "https") || parsed.host.isNullOrBlank()))) continue
                    remoteMediaEntries.add(RemoteMediaEntry(
                        item.optString("id", id + "-" + j), item.optString("title"), category, stream,
                        item.optString("posterUrl").ifBlank { item.optString("imageUrl") }.ifBlank { item.optString("thumbnailUrl") }, item.optString("year"), item.optString("rating"), item.optString("description"),
                        item.optString("season"), item.optString("episode"), item.optString("episodeTitle"),
                        item.optString("genre"), item.optString("director"), item.optString("cast"), item.optString("language"),
                        mediaPlaybackValue(item, stream), item.optBoolean("playlist", false), playbackConfigId,
                        posterHeaders = jsonObjectStringMap(item.optJSONObject("posterHeaders")),
                        seriesName = item.optString("seriesName").trim(),
                        seasonName = item.optString("seasonName").trim(),
                        providerSections = jsonStringList(item.optJSONArray("providerSections"))
                    ))
                }
            }
        } catch (_: Exception) { }
    }

    private fun loadCachedMediaCatalogInBackground(onLoaded: (() -> Unit)? = null) {
        Thread({
            val loaded = mutableListOf<RemoteMediaEntry>()
            var validCatalog = false
            try {
                val raw = mediaCatalogPrefs.getString("cached_catalog", null)
                if (!raw.isNullOrBlank()) {
                    val root = JSONObject(raw)
                    if (root.optInt("schemaVersion", -1) == 1) {
                        val categories = root.optJSONArray("categories")
                        if (categories != null) {
                            val cachedCategoryIds = mutableSetOf<String>()
                            var valid = true
                            for (index in 0 until categories.length()) {
                                val group = categories.optJSONObject(index)
                                if (group == null) { valid = false; break }
                                val id = group.optString("id").trim().lowercase()
                                if (id in listOf("movies", "videos", "series")) {
                                    if (group.optJSONArray("items") == null) { valid = false; break }
                                    cachedCategoryIds.add(id)
                                }
                            }
                            if (valid && cachedCategoryIds.containsAll(listOf("movies", "videos", "series"))) {
                                validCatalog = true
                                for (i in 0 until categories.length()) {
                                    val group = categories.optJSONObject(i) ?: continue
                                    if (!group.optBoolean("enabled", true)) continue
                                    val id = group.optString("id").trim().lowercase()
                                    val category = when (id) {
                                        "movies" -> "Movies"
                                        "videos" -> "Live TV & Sports"
                                        "series" -> "Series"
                                        else -> continue
                                    }
                                    val items = group.optJSONArray("items") ?: JSONArray()
                                    for (j in 0 until items.length()) {
                                        val item = items.optJSONObject(j) ?: continue
                                        if (!item.optBoolean("enabled", true)) continue
                                        val stream = item.optString("streamUrl").trim()
                                            .ifBlank { item.optString("url").trim() }
                                            .ifBlank { item.optString("uri").trim() }
                                        val playbackConfigId = item.optString("playbackConfigId").trim()
                                        val parsed = Uri.parse(stream)
                                        if (item.optString("title").isBlank() ||
                                            (playbackConfigId.isBlank() && (parsed.scheme !in listOf("http", "https") || parsed.host.isNullOrBlank()))) continue
                                        loaded.add(RemoteMediaEntry(
                                            item.optString("id", id + "-" + j), item.optString("title"), category, stream,
                                            item.optString("posterUrl").ifBlank { item.optString("imageUrl") }.ifBlank { item.optString("thumbnailUrl") },
                                            item.optString("year"), item.optString("rating"), item.optString("description"),
                                            item.optString("season"), item.optString("episode"), item.optString("episodeTitle"),
                                            item.optString("genre"), item.optString("director"), item.optString("cast"), item.optString("language"),
                                            mediaPlaybackValue(item, stream), item.optBoolean("playlist", false), playbackConfigId,
                                            posterHeaders = jsonObjectStringMap(item.optJSONObject("posterHeaders")),
                                            seriesName = item.optString("seriesName").trim(),
                                            seasonName = item.optString("seasonName").trim(),
                                            providerSections = jsonStringList(item.optJSONArray("providerSections"))
                                        ))
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (error: Exception) {
                android.util.Log.w("UltimateMediaCatalog", "Could not load cached catalog", error)
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed && validCatalog) {
                    remoteMediaEntries.clear()
                    remoteMediaEntries.addAll(loaded)
                }
                onLoaded?.invoke()
            }
        }, "ultimate-catalog-cache").apply { isDaemon = true }.start()
    }

    private fun showMediaCategories() {
        loadCachedMediaCatalog()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(12))
            setBackgroundColor(0xFF111218.toInt())
        }
        panel.addView(TextView(this).apply {
            text = "MOVIES & ENTERTAINMENT"
            textSize = 19f
            setTextColor(0xFFFFFFFF.toInt())
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(4), dp(4), dp(4), dp(14))
        })
        val dialog = Dialog(this)
        val countLabels = linkedMapOf<String, TextView>()
        fun categoryCard(label: String, subtitle: String, category: String, symbol: String) {
            val count = remoteMediaEntries.count { it.category == category }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(17), dp(14), dp(17))
                setBackgroundColor(0xFF202B3A.toInt())
                isClickable = true
                isFocusable = true
            }
            card.addView(TextView(this).apply {
                text = symbol; textSize = 27f; setTextColor(0xFF9B8CFF.toInt())
                gravity = android.view.Gravity.CENTER; width = dp(48)
            })
            val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            textColumn.addView(TextView(this).apply {
                text = label; textSize = 16f; setTextColor(0xFFFFFFFF.toInt())
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            val countLabel = TextView(this).apply {
                text = "$subtitle  •  $count items"; textSize = 11f; setTextColor(0xFF9DA0AE.toInt())
                setPadding(0, dp(3), 0, 0)
            }
            countLabels[category] = countLabel
            textColumn.addView(countLabel)
            card.addView(textColumn, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(TextView(this).apply { text = "›"; textSize = 28f; setTextColor(0xFF9DA0AE.toInt()) })
            card.setOnClickListener {
                // A category may be tapped before the background refresh finishes.
                // Fetch once more and open the grid only after fresh entries are loaded.
                card.isEnabled = false
                refreshRemoteMediaCatalog {
                    dialog.dismiss()
                    showRemoteMediaGrid(category)
                }
            }
            panel.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        categoryCard("Movies", "Films and cinema", "Movies", "▶")
        categoryCard("Series", "Seasons and episodes", "Series", "▤")
        val refreshLabel = TextView(this).apply {
            text = "Refreshing online catalog…"
            textSize = 11f; setTextColor(0xFF9DA0AE.toInt()); setPadding(dp(4), dp(6), dp(4), dp(8))
        }
        panel.addView(refreshLabel)
        dialog.setContentView(panel)
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(), -2)

        // Refresh after rendering cached data, then update the visible counts.
        // Previously the network refresh completed silently after the dialog had
        // already captured stale counts, making newly published items appear absent.
        refreshRemoteMediaCatalog {
            if (isFinishing || isDestroyed) return@refreshRemoteMediaCatalog
            countLabels.forEach { (category, labelView) ->
                val count = remoteMediaEntries.count { it.category == category }
                val subtitle = when (category) {
                    "Movies" -> "Films and cinema"
                    "Live TV & Sports" -> "Live channels and sports"
                    else -> "Seasons and episodes"
                }
                labelView.text = "$subtitle  •  $count items"
            }
            refreshLabel.text = "Online catalog refreshed."
        }
    }

    private fun showSeriesFolderBrowser(
        seriesName: String? = null,
        seasonName: String? = null,
        providerSection: String? = null
    ) {
        val hiddenPrefs = getSharedPreferences("catalog_hidden_entries", MODE_PRIVATE)
        val hiddenIds = hiddenPrefs.getStringSet("remote_ids", emptySet()).orEmpty()
        val hiddenUris = hiddenPrefs.getStringSet("hidden_uris", emptySet()).orEmpty()
        val allEpisodes = remoteMediaEntries.filter { it.category == "Series" }
        val providerSections = allEpisodes.flatMap { it.providerSections }
            .map { it.trim() }.filter { it.isNotBlank() }
            .distinctBy { it.lowercase(java.util.Locale.ROOT) }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
        val episodes = allEpisodes
            .filter { providerSection.isNullOrBlank() || it.providerSections.any { name -> name.equals(providerSection, true) } }
            .filterNot { it.id in hiddenIds || it.playbackValue in hiddenUris }
        // Catalog episode titles may be stored as "Series · Episode title"
        // (for example, "Dhindora · Lag Gayi"). Group by the series portion
        // instead of treating every episode title as a separate series folder.
        fun inferredSeriesName(entry: RemoteMediaEntry): String {
            val explicit = entry.seriesName.trim()
            if (explicit.isNotBlank()) return explicit
            val title = entry.title.trim()
            val separators = listOf(" · ", " • ", " | ", " — ", " – ", " - ")
            val separated = separators.firstNotNullOfOrNull { separator ->
                title.indexOf(separator).takeIf { it > 0 }?.let { title.substring(0, it).trim() }
            }
            if (!separated.isNullOrBlank()) return separated
            return title.replace(Regex("(?i)\\s+s[0-9]{1,2}\\s*e[0-9]{1,3}.*$"), "")
                .replace(Regex("(?i)\\s+-\\s+season\\s+[0-9]+.*$"), "")
                .trim().ifBlank { title }
        }
        val groups = episodes.groupBy(::inferredSeriesName)
            .toSortedMap(String.CASE_INSENSITIVE_ORDER)
        if (seriesName == null) {
            val names = groups.keys.toList()
            if (names.isEmpty()) {
                AlertDialog.Builder(this).setTitle("SERIES").setMessage("अभी कोई Series उपलब्ध नहीं है।").setPositiveButton("CLOSE", null).show()
                return
            }
            // Render artwork stored on imported episode rows; text-only folder rows hid it.
            val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(10)); setBackgroundColor(0xFF111218.toInt()) }
            root.addView(TextView(this).apply {
                text = if (providerSection.isNullOrBlank()) "SERIES" else providerSection.uppercase()
                textSize = 19f; setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(0xFFFFFFFF.toInt())
                setPadding(dp(4), dp(4), dp(4), dp(12))
            })
            if (providerSections.isNotEmpty()) {
                val chooserScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                val chooser = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                (listOf("All Collections") + providerSections).forEach { name ->
                    chooser.addView(Button(this).apply {
                        text = name; isAllCaps = false; textSize = 11f
                        setOnClickListener {
                            showSeriesFolderBrowser(providerSection = if (name == "All Collections") null else name)
                        }
                    }, LinearLayout.LayoutParams(-2, dp(40)).apply { rightMargin = dp(5) })
                }
                chooserScroll.addView(chooser)
                root.addView(chooserScroll)
            }
            val scroll = ScrollView(this)
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            names.forEach { name ->
                val entries = groups[name].orEmpty()
                val artwork = entries.firstOrNull { it.posterUrl.isNotBlank() }
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(10), dp(8)); setBackgroundColor(0xFF202B3A.toInt()); isClickable = true; isFocusable = true }
                val poster = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF303846.toInt()); contentDescription = "$name poster" }
                row.addView(poster, LinearLayout.LayoutParams(dp(68), dp(96)))
                artwork?.let { art ->
                    val headers = Headers.Builder().apply { art.posterHeaders.forEach { (key, value) -> add(key, value) } }.build()
                    poster.load(art.posterUrl) { headers(headers); crossfade(true); placeholder(android.graphics.drawable.ColorDrawable(0xFF303846.toInt())); error(android.graphics.drawable.ColorDrawable(0xFF303846.toInt())) }
                }
                val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(6), 0) }
                details.addView(TextView(this).apply { text = name; textSize = 15f; maxLines = 2; setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(0xFFFFFFFF.toInt()) })
                val seasonCount = entries.map { it.seasonName.ifBlank { "Season " + it.season.ifBlank { "1" } } }.distinct().size
                details.addView(TextView(this).apply { text = "$seasonCount season(s)  ·  ${entries.size} episode(s)"; textSize = 11f; setTextColor(0xFFB8C4D3.toInt()); setPadding(0, dp(5), 0, 0) })
                row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(TextView(this).apply { text = "›"; textSize = 26f; setTextColor(0xFFB8C4D3.toInt()) })
                row.setOnClickListener { closeMediaBrowserScreen(); showSeriesFolderBrowser(name, providerSection = providerSection) }
                list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
            scroll.addView(list)
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            showMediaBrowserScreen(root)
            return
        }
        val selected = groups[seriesName].orEmpty()
        val seasons = selected.groupBy { it.seasonName.ifBlank { "Season " + it.season.ifBlank { "1" } } }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
        if (seasonName == null) {
            val names = seasons.keys.toList()
            if (names.isEmpty()) {
                AlertDialog.Builder(this).setTitle(seriesName).setMessage("इस Series में अभी कोई Season उपलब्ध नहीं है।")
                    .setNegativeButton("BACK") { _, _ -> showSeriesFolderBrowser(providerSection = providerSection) }.setPositiveButton("CLOSE", null).show()
                return
            }
            // Use the first episode artwork as the season thumbnail so the season
            // picker follows the same visual card language as Series and Episodes.
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(10))
                setBackgroundColor(0xFF111218.toInt())
            }
            root.addView(TextView(this).apply {
                text = seriesName
                textSize = 19f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(0xFFFFFFFF.toInt())
                setPadding(dp(4), dp(4), dp(4), dp(12))
            })
            val scroll = ScrollView(this)
            val seasonList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            names.forEach { name ->
                val seasonEpisodes = seasons[name].orEmpty()
                val artwork = seasonEpisodes.firstOrNull { it.posterUrl.isNotBlank() }
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(8), dp(10), dp(8))
                    setBackgroundColor(0xFF202B3A.toInt())
                    isClickable = true
                    isFocusable = true
                }
                val poster = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(68), dp(96))
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(0xFF303846.toInt())
                    setImageResource(R.drawable.rk_icon)
                    contentDescription = "$name poster"
                }
                artwork?.let { art ->
                    if (art.posterUrl.startsWith("https://", true) || art.posterUrl.startsWith("http://", true)) {
                        val headers = Headers.Builder().apply { art.posterHeaders.forEach { (key, value) -> add(key, value) } }.build()
                        poster.load(art.posterUrl) {
                            headers(headers)
                            crossfade(true)
                            placeholder(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                            error(R.drawable.rk_icon)
                        }
                    }
                }
                row.addView(poster)
                val details = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, dp(6), 0)
                }
                details.addView(TextView(this).apply {
                    text = name
                    textSize = 15f
                    maxLines = 2
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(0xFFFFFFFF.toInt())
                })
                details.addView(TextView(this).apply {
                    text = "${seasonEpisodes.size} episode(s)"
                    textSize = 11f
                    setTextColor(0xFFB8C4D3.toInt())
                    setPadding(0, dp(5), 0, 0)
                })
                row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(TextView(this).apply {
                    text = "›"
                    textSize = 26f
                    setTextColor(0xFFB8C4D3.toInt())
                })
                row.setOnClickListener {
                    closeMediaBrowserScreen()
                    showSeriesFolderBrowser(seriesName, name, providerSection)
                }
                seasonList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
            scroll.addView(seasonList)
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            root.addView(Button(this).apply {
                text = "BACK"
                setOnClickListener {
                    closeMediaBrowserScreen()
                    showSeriesFolderBrowser(providerSection = providerSection)
                }
            })
            showMediaBrowserScreen(root)
            return
        }
        val list = seasons[seasonName].orEmpty().sortedWith(compareBy<RemoteMediaEntry> { it.episode.toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it.title.lowercase() })
        if (list.isEmpty()) {
            AlertDialog.Builder(this).setTitle("$seriesName / $seasonName").setMessage("इस Season में अभी कोई Episode उपलब्ध नहीं है।").setNegativeButton("BACK") { _, _ -> showSeriesFolderBrowser(seriesName, providerSection = providerSection) }.setPositiveButton("CLOSE", null).show()
            return
        }

        // Show episodes as poster cards instead of a plain text-only AlertDialog list.
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(10))
            setBackgroundColor(0xFF111218.toInt())
        }
        root.addView(TextView(this).apply {
            text = "$seriesName  /  $seasonName"
            textSize = 19f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(dp(4), dp(4), dp(4), dp(4))
        })
        root.addView(TextView(this).apply {
            text = "${list.size} Episodes"
            textSize = 12f
            setTextColor(0xFF9DA0AE.toInt())
            setPadding(dp(4), 0, dp(4), dp(10))
        })
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val grid = android.widget.GridLayout(this).apply {
            columnCount = 2
            useDefaultMargins = false
        }
        val cardWidth = ((resources.displayMetrics.widthPixels * 0.94f).toInt() - dp(52)) / 2
        list.forEach { entry ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(5), dp(5), dp(5), dp(8))
                setBackgroundColor(0xFF202B3A.toInt())
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    closeMediaBrowserScreen()
                    showRemoteMediaDetails(entry)
                }
            }
            val poster = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(184))
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xFF303846.toInt())
                setImageResource(R.drawable.rk_icon)
                contentDescription = "Episode ${entry.episode} poster"
            }
            if (entry.posterUrl.startsWith("https://", true) || entry.posterUrl.startsWith("http://", true)) {
                val headers = Headers.Builder().apply {
                    entry.posterHeaders.forEach { (key, value) -> add(key, value) }
                }.build()
                poster.load(entry.posterUrl) {
                    headers(headers)
                    crossfade(true)
                    placeholder(android.graphics.drawable.ColorDrawable(0xFF303846.toInt()))
                    error(R.drawable.rk_icon)
                }
            }
            card.addView(poster)
            card.addView(TextView(this).apply {
                text = "EPISODE " + entry.episode.ifBlank { "—" }
                textSize = 10f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(0xFF65D6B0.toInt())
                setPadding(dp(3), dp(7), dp(3), dp(2))
            })
            card.addView(TextView(this).apply {
                text = entry.episodeTitle.ifBlank { entry.title }
                textSize = 13f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(0xFFFFFFFF.toInt())
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(3), dp(2), dp(3), dp(3))
            })
            val params = android.widget.GridLayout.LayoutParams().apply {
                width = cardWidth
                height = -2
                setMargins(dp(4), dp(4), dp(4), dp(8))
            }
            grid.addView(card, params)
        }
        scroll.addView(grid)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(Button(this).apply {
            text = "BACK TO SEASONS"
            setOnClickListener {
                closeMediaBrowserScreen()
                showSeriesFolderBrowser(seriesName, providerSection = providerSection)
            }
        })
        showMediaBrowserScreen(root)
    }

    private fun showRemoteMediaGrid(category: String, providerSection: String? = null) {
        if (category == "Series") { showSeriesFolderBrowser(providerSection = providerSection); return }
        val allCatalogEntries = remoteMediaEntries.filter { it.category == category }
        val providerSections = allCatalogEntries.flatMap { it.providerSections }
            .map { it.trim() }.filter { it.isNotBlank() }
            .distinctBy { it.lowercase(java.util.Locale.ROOT) }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
        val catalogEntries = if (providerSection.isNullOrBlank()) allCatalogEntries
            else allCatalogEntries.filter { entry -> entry.providerSections.any { it.equals(providerSection, true) } }
        // Merge the legacy online Live Sports playlist into the single Live TV & Sports destination.
        // Catalog-backed sports are already present above, so exclude their mirror library rows.
        val legacySportsEntries = if (category == "Live TV & Sports") {
            libraryEntries.filter { it.category == "Live Sports" && it.logo != "__remote_media_sports__" }
                .mapIndexed { index, item ->
                    RemoteMediaEntry(
                        id = "legacy-sports-$index",
                        title = item.title,
                        category = "Live TV & Sports",
                        streamUrl = item.uri,
                        language = item.language,
                        playbackValue = item.uri,
                        isPlaylist = item.isPlaylist
                    )
                }
        } else emptyList()
        val hiddenPrefs = getSharedPreferences("catalog_hidden_entries", MODE_PRIVATE)
        val hiddenIds = hiddenPrefs.getStringSet("remote_ids", emptySet()).orEmpty()
        val hiddenUris = hiddenPrefs.getStringSet("hidden_uris", emptySet()).orEmpty()
        val entries = (catalogEntries + legacySportsEntries).distinctBy {
            (it.title.trim().lowercase() + "|" + it.playbackValue.trim())
        }.filterNot { it.id in hiddenIds || it.playbackValue in hiddenUris }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundColor(0xFF111218.toInt())
        }
        root.addView(TextView(this).apply {
            text = if (providerSection.isNullOrBlank()) category.uppercase() else providerSection.uppercase()
            textSize = 18f; setTextColor(0xFFFFFFFF.toInt())
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(4), dp(4), dp(4), dp(12))
        })
        if (providerSections.isNotEmpty()) {
            val chooserScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val chooser = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val choices = listOf("All Collections") + providerSections
            choices.forEach { name ->
                val selected = if (providerSection.isNullOrBlank()) name == "All Collections" else name.equals(providerSection, true)
                chooser.addView(Button(this).apply {
                    text = name
                    isAllCaps = false
                    textSize = 11f
                    isSelected = selected
                    setOnClickListener {
                        showRemoteMediaGrid(category, if (name == "All Collections") null else name)
                    }
                }, LinearLayout.LayoutParams(-2, dp(40)).apply { rightMargin = dp(5) })
            }
            chooserScroll.addView(chooser)
            root.addView(chooserScroll)
        }
        if (entries.isEmpty()) {
            root.addView(TextView(this).apply {
                text = "अभी इस कैटेगरी में कोई कंटेंट उपलब्ध नहीं है। नया कंटेंट कैटलॉग में जोड़ने के बाद यहाँ अपने आप दिखाई देगा।"
                textSize = 14f; setTextColor(0xFFB8C4D3.toInt()); setPadding(dp(8), dp(12), dp(8), dp(18))
            })
        } else {
            val scroll = ScrollView(this)
            val grid = android.widget.GridLayout(this).apply { columnCount = 2; useDefaultMargins = false }
            val cardWidth = ((resources.displayMetrics.widthPixels * 0.92f).toInt() - dp(44)) / 2
            entries.forEach { entry ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(5), dp(5), dp(5), dp(10))
                    isClickable = true; isFocusable = true
                    setOnClickListener {
                        showRemoteMediaDetails(entry)
                    }
                }
                val poster = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(205))
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(0xFF273446.toInt())
                    contentDescription = entry.title + " poster"
                }
                card.addView(poster)
                if (entry.posterUrl.startsWith("https://") || entry.posterUrl.startsWith("http://")) {
                    Thread {
                        try {
                            val connection = java.net.URL(entry.posterUrl).openConnection()
                            connection.connectTimeout = 8000; connection.readTimeout = 10000
                            entry.posterHeaders.forEach { (name, value) -> connection.setRequestProperty(name, value) }
                            if (connection.contentLength > 5 * 1024 * 1024) return@Thread
                            val imageBytes = connection.getInputStream().use { input ->
                                val output = java.io.ByteArrayOutputStream()
                                val buffer = ByteArray(8192)
                                var total = 0
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    total += count
                                    if (total > 5 * 1024 * 1024) throw java.io.IOException("Poster exceeds 5 MB limit")
                                    output.write(buffer, 0, count)
                                }
                                output.toByteArray()
                            }
                            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            android.graphics.BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, bounds)
                            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                                throw java.io.IOException("Invalid poster image")
                            }
                            var sampleSize = 1
                            val targetWidth = dp(180).coerceAtLeast(1)
                            val targetHeight = dp(205).coerceAtLeast(1)
                            while (bounds.outWidth / sampleSize > targetWidth * 2 ||
                                bounds.outHeight / sampleSize > targetHeight * 2) {
                                sampleSize *= 2
                            }
                            val options = android.graphics.BitmapFactory.Options().apply {
                                inSampleSize = sampleSize
                                inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                            }
                            val bitmap = android.graphics.BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, options)
                            if (bitmap != null) runOnUiThread {
                                if (!isFinishing && !isDestroyed) poster.setImageBitmap(bitmap) else bitmap.recycle()
                            }
                        } catch (_: Exception) { }
                    }.start()
                } else {
                    poster.setImageResource(R.drawable.rk_icon)
                    poster.scaleType = ImageView.ScaleType.CENTER_INSIDE
                }
                card.addView(TextView(this).apply {
                    text = entry.title; textSize = 13f; setTextColor(0xFFFFFFFF.toInt())
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(3), dp(7), dp(3), 0)
                })
                val episodeLabel = if (entry.season.isNotBlank() || entry.episode.isNotBlank()) {
                    listOf(
                        if (entry.season.isNotBlank()) "S" + entry.season else "",
                        if (entry.episode.isNotBlank()) "E" + entry.episode else ""
                    ).filter { it.isNotBlank() }.joinToString(" ")
                } else ""
                val details = listOf(
                    entry.year,
                    episodeLabel,
                    entry.episodeTitle,
                    if (entry.rating.isNotBlank()) "★ " + entry.rating else ""
                ).filter { it.isNotBlank() }.joinToString("  •  ")
                if (details.isNotBlank()) card.addView(TextView(this).apply {
                    text = details; textSize = 10f; setTextColor(0xFF9DA0AE.toInt())
                    setPadding(dp(3), dp(3), dp(3), 0)
                })
                val manage = Button(this).apply {
                    text = "MANAGE  ·  DELETE"
                    isAllCaps = false
                    textSize = 11f
                    setOnClickListener {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Manage link")
                            .setMessage(entry.title + "\\n\\nयह लिंक इस डिवाइस की Home सूची से हटेगा। GitHub/online source में मूल entry नहीं बदलेगी।")
                            .setNegativeButton("CANCEL", null)
                            .setPositiveButton("DELETE") { _, _ ->
                                hiddenPrefs.edit().putStringSet("remote_ids", HashSet(hiddenIds + entry.id))
                                    .putStringSet("hidden_uris", HashSet(hiddenUris + entry.playbackValue)).apply()
                                libraryEntries.removeAll { it.uri == entry.playbackValue }
                                saveLocalLibrary()
                                showRemoteMediaGrid(category)
                            }.show()
                    }
                }
                card.addView(manage, LinearLayout.LayoutParams(-1, dp(38)))
                val params = android.widget.GridLayout.LayoutParams().apply {
                    width = cardWidth; height = -2
                    setMargins(dp(3), dp(3), dp(3), dp(8))
                }
                grid.addView(card, params)
            }
            scroll.addView(grid)
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        showMediaBrowserScreen(root)
    }


    private fun showRemoteMediaDetails(entry: RemoteMediaEntry) {
        val detailDialog = Dialog(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(14))
            setBackgroundColor(0xFF111218.toInt())
        }
        content.addView(TextView(this).apply {
            text = entry.title
            textSize = 21f
            setTextColor(0xFFFFFFFF.toInt())
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(2), dp(2), dp(2), dp(12))
        })
        val poster = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(250))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xFF202B3A.toInt())
            setImageResource(R.drawable.rk_icon)
            contentDescription = entry.title + " poster"
        }
        content.addView(poster)
        if (entry.posterUrl.startsWith("https://") || entry.posterUrl.startsWith("http://")) {
            Thread {
                try {
                    val connection = java.net.URL(entry.posterUrl).openConnection()
                    connection.connectTimeout = 8000
                    connection.readTimeout = 10000
                    entry.posterHeaders.forEach { (name, value) -> connection.setRequestProperty(name, value) }
                    val bytes = connection.getInputStream().use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > 5 * 1024 * 1024) throw java.io.IOException("Image too large")
                            output.write(buffer, 0, n)
                        }
                        output.toByteArray()
                    }
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > dp(700) || bounds.outHeight / sample > dp(900)) sample *= 2
                    val options = android.graphics.BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                    }
                    val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    if (bitmap != null) runOnUiThread {
                        if (!isFinishing && !isDestroyed) poster.setImageBitmap(bitmap) else bitmap.recycle()
                    }
                } catch (_: Exception) { }
            }.start()
        }
        val meta = listOf(entry.year, entry.genre, entry.language,
            if (entry.rating.isNotBlank()) "★ " + entry.rating else "").filter { it.isNotBlank() }
        if (meta.isNotEmpty()) content.addView(TextView(this).apply {
            text = meta.joinToString("  •  ")
            textSize = 12f
            setTextColor(0xFFB8C4D3.toInt())
            setPadding(dp(2), dp(10), dp(2), dp(6))
        })
        if (entry.director.isNotBlank()) content.addView(TextView(this).apply {
            text = "Director: " + entry.director
            textSize = 13f; setTextColor(0xFFE0E7F0.toInt()); setPadding(dp(2), dp(3), dp(2), dp(3))
        })
        if (entry.cast.isNotBlank()) content.addView(TextView(this).apply {
            text = "Cast: " + entry.cast
            textSize = 13f; setTextColor(0xFFE0E7F0.toInt()); setPadding(dp(2), dp(3), dp(2), dp(3))
        })
        if (entry.description.isNotBlank()) content.addView(TextView(this).apply {
            text = entry.description
            textSize = 14f; setTextColor(0xFFB8C4D3.toInt()); setPadding(dp(2), dp(8), dp(2), dp(10))
        })
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(Button(this).apply {
            text = "PLAY"
            setOnClickListener {
                detailDialog.dismiss()
                closeMediaBrowserScreen()
                stopPreviousPlaybackForIncomingLink()
                setPlayerOnlyVisible(true)
                if (entry.playbackConfigId.isNotBlank()) fetchAndPlayPrivatePackage(entry.playbackConfigId, entry.title)
                else if (entry.isPlaylist) loadPlaylistUrl(entry.streamUrl)
                else playSavedStream(entry.playbackValue, entry.title)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        buttons.addView(Button(this).apply {
            text = "CLOSE"
            setOnClickListener { detailDialog.dismiss() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(buttons)
        val scroll = ScrollView(this).apply { addView(content) }
        detailDialog.setContentView(scroll)
        detailDialog.show()
        detailDialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        detailDialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (resources.displayMetrics.heightPixels * 0.82f).toInt())
    }

    private fun showLibrary(category: String?) {
        val entries = libraryEntries.filter { category == null || it.category == category || (category == "IPTV" && it.category.startsWith("IPTV: ")) }
        val heading = category ?: "My Entertainment Library"
        if (entries.isEmpty()) {
            AlertDialog.Builder(this).setTitle(heading)
                .setMessage("इस section में अभी कोई content सेव नहीं है। ADD LINK या IMPORT से content जोड़ें।")
                .setPositiveButton("OK", null).show()
            return
        }
        if (category == "Series") {
            val seriesGroups = entries.groupBy { it.seriesName.ifBlank { it.title } }
            val seriesNames = seriesGroups.keys.sorted().toTypedArray()
            AlertDialog.Builder(this).setTitle("Series").setItems(seriesNames) { _, seriesIndex ->
                val seasons = seriesGroups[seriesNames[seriesIndex]].orEmpty().groupBy { it.seasonName.ifBlank { "Season 1" } }
                val seasonNames = seasons.keys.sorted().toTypedArray()
                AlertDialog.Builder(this).setTitle(seriesNames[seriesIndex]).setItems(seasonNames) { _, seasonIndex ->
                    val episodes = seasons[seasonNames[seasonIndex]].orEmpty().sortedWith(compareBy<LibraryEntry> { if (it.episodeNumber > 0) it.episodeNumber else Int.MAX_VALUE }.thenBy { it.title })
                    val episodeLabels = episodes.map { if (it.episodeNumber > 0) "Episode ${it.episodeNumber} • ${it.title}" else it.title }.toTypedArray()
                    AlertDialog.Builder(this).setTitle(seasonNames[seasonIndex]).setItems(episodeLabels) { _, episodeIndex ->
                        val episode = episodes[episodeIndex]
                        playSavedStream(episode.uri, episode.title)
                    }.setNegativeButton("CLOSE", null).show()
                }.setNegativeButton("CLOSE", null).show()
            }.setNegativeButton("CLOSE", null).show()
            return
        }
        val labels = entries.map { entry ->
            val icon = when (entry.category) {
                "Live Sports" -> "LIVE"
                "Music" -> "AUDIO"
                "IPTV" -> "IPTV"
                else -> "VIDEO"
            }
            "$icon  •  ${entry.title}"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle(heading).setItems(labels) { _, index ->
            val entry = entries[index]
            // Older v1.10.81 entries may already have isPlaylist=true because
            // their package wraps an .m3u8 URL. Recognize the package prefix first
            // so existing saved items work without asking the user to re-add them.
            if (entry.isPlaylist && !entry.uri.startsWith("NOVA_PLAYBACK_V1:")) {
                val uri = Uri.parse(entry.uri)
                if (uri.scheme == "content") loadPlaylistFile(uri) else loadPlaylistUrl(entry.uri)
            } else {
                playSavedStream(entry.uri, entry.title)
            }
        }.setNeutralButton("MANAGE") { _, _ -> showManageLibrary(category) }
            .setNegativeButton("CLOSE", null).show()
    }

    private fun showManageLibrary(category: String?) {
        val entries = libraryEntries.filter { category == null || it.category == category || (category == "IPTV" && it.category.startsWith("IPTV: ")) }
        if (entries.isEmpty()) return
        val labels = entries.map { it.title }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Remove saved item").setItems(labels) { _, index ->
            val entry = entries[index]
            libraryEntries.remove(entry)
            saveLocalLibrary()
            status.text = "${entry.title} हटाया गया।"
        }.setNegativeButton("CANCEL", null).show()
    }


    private fun showExtraPlayerTools() {
        val labels = arrayOf(
            "Playback speed", "Video quality (HD)", "Audio track", "Subtitles",
            "Screen ratio · Fit / Fill / Zoom", "Volume", "Background audio · Hide video",
            "Rotate screen", "Take screenshot", "Copy Link", "Save to My Library",
            "Picture-in-Picture", "Decoder information"
        )
        AlertDialog.Builder(this).setTitle("Player settings & tools").setItems(labels) { _, which ->
            when (which) {
                0 -> showSpeedGrid()
                1 -> showVideoQualityOnly()
                2 -> showTrackOptions(C.TRACK_TYPE_AUDIO)
                3 -> showTrackOptions(C.TRACK_TYPE_TEXT)
                4 -> showFitOptions()
                5 -> showVolumeOptions()
                6 -> toggleBackgroundAudio()
                7 -> togglePlayerOrientation()
                8 -> capturePlayerFrame()
                9 -> copyCurrentPlaybackLink()
                10 -> savePlayingLink()
                11 -> enterMiniPlayer()
                12 -> showPlayerSettings()
            }
        }.show()
    }

    private fun toggleBackgroundAudio() {
        val surface = pv.videoSurfaceView
        if (surface == null) {
            Toast.makeText(this, "इस वीडियो में background audio mode उपलब्ध नहीं है।", Toast.LENGTH_SHORT).show()
            return
        }
        backgroundAudioOnly = !backgroundAudioOnly
        if (backgroundAudioOnly) {
            preAudioOnlySurfaceVisibility = surface.visibility
            surface.visibility = View.GONE
            Toast.makeText(this, "Video hidden — audio playback जारी है", Toast.LENGTH_SHORT).show()
        } else {
            surface.visibility = preAudioOnlySurfaceVisibility
            Toast.makeText(this, "Video वापस दिखाया जा रहा है", Toast.LENGTH_SHORT).show()
        }
    }

    private fun togglePlayerOrientation() {
        requestedOrientation = if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
    }

    private fun togglePlayerControlsLock() {
        playerControlsLocked = !playerControlsLocked
        val ids = intArrayOf(
            R.id.nova_fullscreen, R.id.nova_audio, R.id.nova_subtitles, R.id.nova_quality,
            R.id.nova_quick_settings, R.id.nova_previous, R.id.nova_bottom_play_pause,
            R.id.nova_next, R.id.nova_fit, R.id.nova_pip
        )
        ids.forEach { id -> pv.findViewById<View>(id)?.isEnabled = !playerControlsLocked }
        pv.findViewById<ImageButton>(R.id.nova_lock)?.alpha = 1f
        Toast.makeText(this, if (playerControlsLocked) "Player controls locked" else "Player controls unlocked", Toast.LENGTH_SHORT).show()
    }

    @android.annotation.SuppressLint("NewApi")
    private fun capturePlayerFrame() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(this, "इस Android version पर video screenshot उपलब्ध नहीं है (Android 8.0+ आवश्यक)।", Toast.LENGTH_SHORT).show()
            return
        }
        val width = playerContainer.width
        val height = playerContainer.height
        if (width <= 0 || height <= 0) {
            Toast.makeText(this, "वीडियो फ्रेम अभी उपलब्ध नहीं है।", Toast.LENGTH_SHORT).show()
            return
        }
        val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
        val location = IntArray(2)
        playerContainer.getLocationInWindow(location)
        val rect = Rect(location[0], location[1], location[0] + width, location[1] + height)
        android.view.PixelCopy.request(window, rect, bitmap, { result ->
            if (result != android.view.PixelCopy.SUCCESS) {
                bitmap.recycle()
                Toast.makeText(this, "Screenshot नहीं लिया जा सका।", Toast.LENGTH_SHORT).show()
                return@request
            }
            try {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "UniversalPlayer_${System.currentTimeMillis()}.png")
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                    if (Build.VERSION.SDK_INT >= 29) put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/UniversalPlayer")
                }
                val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Gallery location unavailable")
                contentResolver.openOutputStream(uri)?.use { output ->
                    if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)) throw IllegalStateException("Image encoding failed")
                } ?: throw IllegalStateException("Image file unavailable")
                Toast.makeText(this, "Screenshot Gallery में सेव हो गया।", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Screenshot error: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                bitmap.recycle()
            }
        }, android.os.Handler(android.os.Looper.getMainLooper()))
    }

    private fun showVolumeOptions() {
        val exo = player ?: return
        val slider = SeekBar(this).apply {
            max = 100
            progress = (exo.volume * 100).toInt().coerceIn(0, 100)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 12, 28, 0)
            addView(slider)
        }
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) exo.volume = progress / 100f
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        AlertDialog.Builder(this).setTitle("Volume").setView(box).setPositiveButton("Done", null).show()
    }

    private fun updatePictureInPictureParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !::pv.isInitialized) return
        val exo = player
        val canEnter = exo != null && exo.playWhenReady &&
            (exo.playbackState == Player.STATE_READY || exo.playbackState == Player.STATE_BUFFERING)
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .setActions(buildPipActions())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setSeamlessResizeEnabled(true)
            // Android 12+ needs this set BEFORE the user leaves the activity.
            builder.setAutoEnterEnabled(canEnter)
        }
        if (canEnter) {
            val sourceRect = Rect()
            if (pv.getGlobalVisibleRect(sourceRect) && !sourceRect.isEmpty) {
                builder.setSourceRectHint(sourceRect)
            }
        }
        setPictureInPictureParams(builder.build())
    }

    private fun enterMiniPlayer() {
        val exo = player
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && exo != null && exo.playWhenReady &&
            (exo.playbackState == Player.STATE_READY || exo.playbackState == Player.STATE_BUFFERING)) {
            updatePictureInPictureParams()
            pipRequestInProgress = true
            val entered = enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .setActions(buildPipActions())
                    .build()
            )
            if (!entered) {
                pipRequestInProgress = false
                status.text = "इस डिवाइस पर अभी Picture-in-Picture शुरू नहीं हो पाया।"
            }
        } else {
            status.text = "पहले वीडियो चलाएँ, फिर MINI दबाएँ।"
        }
    }

    private fun showSpeedOptions() {
        val speeds = floatArrayOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f)
        val labels = speeds.map { if (it == 1f) "Normal · 1x" else "${it}x" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Playback speed")
            .setSingleChoiceItems(labels, speeds.indexOfFirst { it == currentSpeed }.coerceAtLeast(0)) { dialog, which ->
                currentSpeed = speeds[which]
                player?.setPlaybackSpeed(currentSpeed)
                status.text = "Playback speed: ${labels[which]}"
                Toast.makeText(this, status.text, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }.setNegativeButton("CLOSE", null).show()
    }

    private fun fitVideoToScreen() {
        currentResizeMode = when (currentResizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        videoZoom = 1f
        pv.resizeMode = currentResizeMode
        playerContainer.scaleX = 1f
        playerContainer.scaleY = 1f
    }


    private fun showPlayerSettings() {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(22, 8, 22, 8) }
        fun row(title: String, detail: String, action: () -> Unit) {
            val item = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 14, 12, 14); isClickable = true; isFocusable = true; setBackgroundResource(android.R.drawable.list_selector_background); setOnClickListener { action() } }
            item.addView(TextView(this).apply { text = title; textSize = 15f; setTextColor(0xFFF5F7FA.toInt()) })
            item.addView(TextView(this).apply { text = detail; textSize = 11f; setTextColor(0xFF9DA0AE.toInt()); setPadding(0, 3, 0, 0) })
            panel.addView(item)
        }
        row("Screen ratio", "Fit / Fill / Zoom") { showFitOptions() }
        row("Decoder", "Media3 automatically selects an available decoder") {
            AlertDialog.Builder(this).setTitle("Decoder").setMessage("Media3 अभी डिवाइस के उपलब्ध hardware/software decoder को अपने-आप चुनता है। अलग decoder force करने का वास्तविक विकल्प उपलब्ध नहीं है, इसलिए कोई नकली switch नहीं दिखाया जाएगा।").setPositiveButton("OK", null).show()
        }
        row("Audio track", "Select an available language") { showTrackOptions(C.TRACK_TYPE_AUDIO) }
        row("Subtitles", "Select Off or an available subtitle") { showTrackOptions(C.TRACK_TYPE_TEXT) }
        AlertDialog.Builder(this).setTitle("Player settings").setView(panel).setPositiveButton("DONE", null).show()
    }

    private fun showFitOptions() {
        val labels = arrayOf("Fit screen", "Fill screen", "Zoom")
        val modes = intArrayOf(AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_FILL, AspectRatioFrameLayout.RESIZE_MODE_ZOOM)
        val selected = modes.indexOf(currentResizeMode).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Screen ratio").setSingleChoiceItems(labels, selected) { dialog, which ->
            currentResizeMode = modes[which]
            val fitValue = when (currentResizeMode) {
                AspectRatioFrameLayout.RESIZE_MODE_FILL -> "fill"
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "zoom"
                else -> "fit"
            }
            getSharedPreferences(PlayerSettingsActivity.PREFS, MODE_PRIVATE).edit().putString("fit", fitValue).apply()
            pv.resizeMode = currentResizeMode
            videoZoom = 1f
            playerContainer.scaleX = 1f
            playerContainer.scaleY = 1f
            dialog.dismiss()
        }.setNegativeButton("CLOSE", null).show()
    }

    private fun showVideoQualityOnly() {
        val exo = player ?: return
        data class Q(val label: String, val group: androidx.media3.common.TrackGroup?, val index: Int)
        val choices = mutableListOf(Q("Auto (recommended)", null, -1))
        exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.forEach { group ->
            for (i in 0 until group.length) { val f = group.getTrackFormat(i); choices.add(Q((if (f.height > 0) f.height.toString() + "p" else "Video") + (if (f.bitrate > 0) " · " + (f.bitrate/1000) + " kbps" else ""), group.mediaTrackGroup, i)) }
        }
        var selected = 0
        val dialog = AlertDialog.Builder(this).setTitle("Video quality · HD").setSingleChoiceItems(choices.map { it.label }.toTypedArray(), 0) { _, which -> selected = which }.setNegativeButton("CANCEL", null).setPositiveButton("APPLY", null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val c = choices[selected]
            if (c.group != null && c.index >= 0) {
                val stillAvailable = exo.currentTracks.groups.any { current ->
                    current.type == C.TRACK_TYPE_VIDEO &&
                        current.mediaTrackGroup == c.group &&
                        c.index < current.length
                }
                if (!stillAvailable) {
                    Toast.makeText(this, "यह video quality अब उपलब्ध नहीं है। सूची दोबारा खोलें।", Toast.LENGTH_LONG).show()
                    dialog.dismiss()
                    return@setOnClickListener
                }
            }
            val b = exo.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            if (c.group != null && c.index >= 0) b.addOverride(TrackSelectionOverride(c.group, c.index))
            exo.trackSelectionParameters = b.build()
            status.text = "Video quality: " + c.label
            dialog.dismiss()
        } }; dialog.show()
    }

    private fun showSpeedGrid() {
        val values = floatArrayOf(0.25f,0.5f,0.75f,1f,1.25f,1.5f,1.75f,2f,2.5f,3f)
        var selected = values.indexOfFirst { it == currentSpeed }.coerceAtLeast(0)
        val grid = android.widget.GridLayout(this).apply { columnCount = 3; setPadding(18,12,18,8) }
        val buttons = mutableListOf<Button>()
        values.forEachIndexed { i, v ->
            val b = Button(this).apply { text = v.toString() + "x"; textSize = 12f; minWidth = 0; minHeight = (44 * resources.displayMetrics.density).toInt(); backgroundTintList = android.content.res.ColorStateList.valueOf(if (i == selected) 0xFF9B8CFF.toInt() else 0xFF344253.toInt()); setTextColor(if (i == selected) 0xFF07150F.toInt() else -1) }
            b.setOnClickListener { selected = i; buttons.forEachIndexed { j, item -> item.backgroundTintList = android.content.res.ColorStateList.valueOf(if (j == selected) 0xFF9B8CFF.toInt() else 0xFF344253.toInt()); item.setTextColor(if (j == selected) 0xFF07150F.toInt() else -1) } }
            buttons.add(b); grid.addView(b, android.widget.GridLayout.LayoutParams().apply { width = 0; columnSpec = android.widget.GridLayout.spec(i % 3, 1f); setMargins(3,3,3,3) })
        }
        val dialog = AlertDialog.Builder(this).setTitle("Playback speed").setView(grid).setNegativeButton("CANCEL", null).setPositiveButton("APPLY", null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { currentSpeed = values[selected]; player?.setPlaybackSpeed(currentSpeed); dialog.dismiss() } }; dialog.show()
    }

    private fun showQualitySettings() {
        val exo = player ?: run {
            status.text = "पहले कोई वीडियो या स्ट्रीम चलाएँ।"
            return
        }
        data class Choice(val label: String, val group: androidx.media3.common.TrackGroup?, val index: Int, val auto: Boolean)
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(18, 8, 18, 4) }
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val videoTab = TextView(this).apply { text = "VIDEO QUALITY"; textSize = 13f; gravity = android.view.Gravity.CENTER; setTextColor(-1); setPadding(12, 14, 12, 14) }
        val audioTab = TextView(this).apply { text = "AUDIO TRACK"; textSize = 13f; gravity = android.view.Gravity.CENTER; setTextColor(0xFFB8B8B8.toInt()); setPadding(12, 14, 12, 14) }
        tabs.addView(videoTab, LinearLayout.LayoutParams(0, -2, 1f))
        tabs.addView(audioTab, LinearLayout.LayoutParams(0, -2, 1f))
        val options = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroller = ScrollView(this).apply { addView(options); isFillViewport = true }
        panel.addView(tabs)
        panel.addView(View(this).apply { setBackgroundColor(0xFF555555.toInt()) }, LinearLayout.LayoutParams(-1, 1))
        panel.addView(scroller, LinearLayout.LayoutParams(-1, 360))
        var selectedType = C.TRACK_TYPE_VIDEO
        var selectedChoice = Choice("Auto (recommended)", null, -1, true)
        val dialog = AlertDialog.Builder(this).setTitle("Playback settings")
            .setView(panel).setNegativeButton("CANCEL", null).setPositiveButton("OK", null).create()
        fun renderOptions(type: Int) {
            selectedType = type
            options.removeAllViews()
            videoTab.setTextColor(if (type == C.TRACK_TYPE_VIDEO) -1 else 0xFFB8B8B8.toInt())
            audioTab.setTextColor(if (type == C.TRACK_TYPE_AUDIO) -1 else 0xFFB8B8B8.toInt())
            val choices = mutableListOf(Choice("Auto (recommended)", null, -1, true))
            exo.currentTracks.groups.filter { it.type == type }.forEach { group ->
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)
                    val label = if (type == C.TRACK_TYPE_VIDEO) {
                        val h = format.height.takeIf { it > 0 }?.let { "${it}p" } ?: "Video"
                        val bitrate = format.bitrate.takeIf { it > 0 }?.let { " · ${it / 1000} kbps" }.orEmpty()
                        h + bitrate
                    } else {
                        val language = format.language?.lowercase()?.substringBefore('-')
                        val name = when (language) {
                            "hi" -> "Hindi"; "en" -> "English"; "zh" -> "Chinese"; "ta" -> "Tamil"
                            "te" -> "Telugu"; "bn" -> "Bengali"; "mr" -> "Marathi"; "ur" -> "Urdu"
                            "pa" -> "Punjabi"; "ja" -> "Japanese"; "ko" -> "Korean"; "es" -> "Spanish"
                            "fr" -> "French"; "de" -> "German"; else -> format.label ?: format.language ?: "Audio ${i + 1}"
                        }
                        name + (format.channelCount.takeIf { it > 0 }?.let { " · ${it} ch" } ?: "")
                    }
                    choices.add(Choice(label, group.mediaTrackGroup, i, false))
                }
            }
            selectedChoice = choices.first()
            if (choices.size == 1) {
                options.addView(TextView(this).apply {
                    text = if (type == C.TRACK_TYPE_VIDEO) "इस stream में अलग-अलग quality उपलब्ध नहीं है। Auto mode इस्तेमाल होगा।" else "इस stream में alternate audio track उपलब्ध नहीं है।"
                    textSize = 14f; setTextColor(0xFFE0E0E0.toInt()); setPadding(16, 24, 16, 24)
                })
            }
            choices.forEachIndexed { index, choice ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(18, 12, 18, 12)
                    minimumHeight = (56 * resources.displayMetrics.density).toInt()
                    isClickable = true; isFocusable = true
                    background = android.util.TypedValue().let { value ->
                        theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)
                        androidx.core.content.ContextCompat.getDrawable(this@MainActivity, value.resourceId)
                    }
                }
                val label = TextView(this).apply { text = choice.label; textSize = 15f; setTextColor(0xFFF4F4F4.toInt()); isClickable = false }
                val marker = TextView(this).apply { text = ""; textSize = 18f; setTextColor(0xFF3EA6FF.toInt()); isClickable = false }
                row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(marker)
                fun markSelected() {
                    selectedChoice = choice
                    for (childIndex in 0 until options.childCount) {
                        val child = options.getChildAt(childIndex) as? LinearLayout ?: continue
                        val mark = child.getChildAt(1) as? TextView
                        mark?.text = if (child === row) "✓" else ""
                    }
                }
                row.setOnClickListener { markSelected() }
                options.addView(row)
                if (index < choices.lastIndex) options.addView(View(this).apply { setBackgroundColor(0xFF444444.toInt()) }, LinearLayout.LayoutParams(-1, 1))
            }
            if (options.childCount > 0) (options.getChildAt(0) as? LinearLayout)?.performClick()
        }
        videoTab.setOnClickListener { renderOptions(C.TRACK_TYPE_VIDEO) }
        audioTab.setOnClickListener { renderOptions(C.TRACK_TYPE_AUDIO) }
        renderOptions(C.TRACK_TYPE_VIDEO)
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val builder = exo.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(selectedType, false)
                    .clearOverridesOfType(selectedType)
                val choiceToApply = selectedChoice
                val selectedGroup = choiceToApply.group
                if (!choiceToApply.auto && selectedGroup != null && choiceToApply.index >= 0) {
                    builder.addOverride(TrackSelectionOverride(selectedGroup, choiceToApply.index))
                }
                exo.trackSelectionParameters = builder.build()
                val message = if (selectedType == C.TRACK_TYPE_AUDIO)
                    "Audio selected: ${selectedChoice.label}" else "Video quality: ${selectedChoice.label}"
                status.text = message
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun showTrackOptions(trackType: Int) {
        val exo = player ?: run { Toast.makeText(this, "पहले stream चलाएँ।", Toast.LENGTH_SHORT).show(); return }
        data class TrackChoice(val label: String, val group: androidx.media3.common.TrackGroup?, val index: Int)
        val isCaption = trackType == C.TRACK_TYPE_TEXT
        val choices = mutableListOf(TrackChoice(if (isCaption) "Off" else "Auto (recommended)", null, -1))
        exo.currentTracks.groups.filter { it.type == trackType }.forEach { group ->
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                val lang = format.language?.lowercase()?.substringBefore('-')
                val name = when (lang) { "hi" -> "Hindi"; "en" -> "English"; "ta" -> "Tamil"; "te" -> "Telugu"; "bn" -> "Bengali"; "mr" -> "Marathi"; "ur" -> "Urdu"; "pa" -> "Punjabi"; "ja" -> "Japanese"; "ko" -> "Korean"; "es" -> "Spanish"; "fr" -> "French"; "de" -> "German"; else -> format.label ?: format.language ?: "Track ${i+1}" }
                choices.add(TrackChoice(name, group.mediaTrackGroup, i))
            }
        }
        if (isCaption && choices.size == 1) {
            AlertDialog.Builder(this).setTitle("Captions / Subtitles").setMessage("इस stream में कोई subtitle track उपलब्ध नहीं है।").setPositiveButton("OK", null).show(); return
        }
        val density = resources.displayMetrics.density
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((18*density).toInt(), (12*density).toInt(), (18*density).toInt(), (8*density).toInt()); setBackgroundColor(0xFF151D28.toInt()) }
        panel.addView(TextView(this).apply { text = if (isCaption) "Captions & subtitles" else "Audio track"; textSize = 18f; typeface = android.graphics.Typeface.DEFAULT_BOLD; setTextColor(-1); setPadding(0,0,0,(8*density).toInt()) })
        panel.addView(TextView(this).apply { text = if (isCaption) "Select subtitle language" else "Choose the audio language for playback"; textSize = 12f; setTextColor(0xFF9DA0AE.toInt()); setPadding(0,0,0,(8*density).toInt()) })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var selected = 0
        choices.forEachIndexed { index, choice ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding((12*density).toInt(), (11*density).toInt(), (12*density).toInt(), (11*density).toInt()); isClickable = true; isFocusable = true; setBackgroundResource(android.R.drawable.list_selector_background) }
            val label = TextView(this).apply { text = choice.label; textSize = 15f; setTextColor(0xFFF1F4F8.toInt()) }
            val check = TextView(this).apply { text = if (index == 0) "✓" else ""; textSize = 18f; setTextColor(0xFF9B8CFF.toInt()) }
            row.addView(label, LinearLayout.LayoutParams(0, -2, 1f)); row.addView(check)
            row.setOnClickListener { selected = index; for (j in choices.indices) { val optionRow = list.getChildAt(j * 2) as? LinearLayout ?: continue; (optionRow.getChildAt(1) as? TextView)?.text = if (j == selected) "✓" else "" } }
            list.addView(row)
            list.addView(View(this).apply { setBackgroundColor(0xFF2B3542.toInt()) }, LinearLayout.LayoutParams(-1, 1))
        }
        val scroll = ScrollView(this).apply { addView(list) }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, (minOf(choices.size, 5)*52*density).toInt().coerceAtLeast((104*density).toInt())))
        val dialog = AlertDialog.Builder(this).setView(panel).setNegativeButton("CANCEL", null).setPositiveButton("OK", null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val choice = choices[selected]
            try {
                // Auto audio must remain enabled; only the subtitle "Off" choice disables its track type.
                val disableTrackType = isCaption && selected == 0
                val builder = exo.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(trackType)
                    .setTrackTypeDisabled(trackType, disableTrackType)
                if (selected > 0) {
                    val selectedGroup = choice.group
                    val selectedIndex = choice.index
                    val stillAvailable = selectedGroup != null && exo.currentTracks.groups.any { current ->
                        current.type == trackType &&
                            current.mediaTrackGroup == selectedGroup &&
                            selectedIndex >= 0 && selectedIndex < current.length
                    }
                    if (!stillAvailable) {
                        Toast.makeText(this, "यह track अब उपलब्ध नहीं है। Track list फिर से खोलें।", Toast.LENGTH_LONG).show()
                        dialog.dismiss()
                        return@setOnClickListener
                    }
                    builder.setTrackTypeDisabled(trackType, false)
                        .addOverride(TrackSelectionOverride(selectedGroup!!, selectedIndex))
                }
                exo.trackSelectionParameters = builder.build()
                status.text = (if (isCaption) "Subtitles: " else "Audio: ") + choice.label
                Toast.makeText(this, status.text, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            } catch (error: Exception) {
                android.util.Log.e("UniversalPlayer", "Unable to apply selected track type=$trackType", error)
                Toast.makeText(this, "Track बदल नहीं पाया: ${error.message ?: "Playback error"}", Toast.LENGTH_LONG).show()
            }
        } }; dialog.show()
    }

    // Accept both legacy "?|key=value" and common "|key=value" stream syntax.
    private data class ParsedStreamInput(
        val manifestUrl: String,
        val headers: Map<String, String>,
        val clearKey: String?,
        val mimeType: String? = null,
        val drmInfo: IncomingDrmInfo? = null
    )

    private fun parseStreamInput(rawValue: String): ParsedStreamInput {
        val value = rawValue.trim()
        val packagePrefix = "NOVA_PLAYBACK_V1:"
        if (value.startsWith(packagePrefix)) {
            return runCatching {
                val payload = JSONObject(value.removePrefix(packagePrefix))
                val manifestUrl = payload.optString("url").trim()
                require(manifestUrl.startsWith("https://", true) || manifestUrl.startsWith("http://", true)) {
                    "Playback package में valid HTTP(S) URL नहीं है।"
                }
                val headersJson = payload.optJSONObject("headers") ?: JSONObject()
                val headers = linkedMapOf<String, String>()
                headersJson.keys().forEach { key ->
                    headersJson.optString(key).takeIf { it.isNotBlank() }?.let { headers[key] = it }
                }
                val drmJson = payload.optJSONObject("drm")
                ParsedStreamInput(
                    manifestUrl = manifestUrl,
                    headers = headers,
                    clearKey = payload.optString("clearKey").takeIf { it.isNotBlank() && it != "null" },
                    mimeType = payload.optString("mimeType").takeIf { it.isNotBlank() && it != "null" },
                    drmInfo = drmJson?.let { parseIncomingDrmInfo(it.toString()) }
                )
            }.getOrElse {
                throw IllegalArgumentException("Playback package पढ़ा नहीं जा सका: ${it.message.orEmpty()}")
            }
        }

        val pipeMarker = value.indexOf('|')
        if (pipeMarker < 0) return ParsedStreamInput(value, emptyMap(), null)

        val manifestUrl = value.substring(0, pipeMarker).trim().trimEnd('?')
        val parameterText = value.substring(pipeMarker + 1).trim().removePrefix("?")
        val headers = linkedMapOf<String, String>()
        var clearKeyText: String? = null
        parameterText.split('&').forEach { pair ->
            val equals = pair.indexOf('=')
            if (equals > 0) {
                val name = Uri.decode(pair.substring(0, equals)).trim()
                val content = Uri.decode(pair.substring(equals + 1)).trim()
                when {
                    name.equals("drmScheme", true) -> Unit
                    name.equals("drmLicense", true) -> clearKeyText = content
                    else -> headers[name] = content
                }
            }
        }
        return ParsedStreamInput(manifestUrl, headers, clearKeyText)
    }

    private fun fetchAndPlayPrivatePackage(configId: String, title: String) {
        status.text = "सुरक्षित Playback Package लोड हो रहा है…"
        Thread {
            try {
                require(configId.matches(Regex("[A-Za-z0-9_-]{1,120}"))) { "Invalid playback configuration ID." }
                val connection = (URL("$privatePlaybackApiBase/v1/viewer/playback/$configId").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 15000
                    readTimeout = 25000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Cache-Control", "no-store")
                }
                val code = connection.responseCode
                val body = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                connection.disconnect()
                if (code !in 200..299) {
                    val error = runCatching { JSONObject(body).optString("error") }.getOrDefault("")
                    throw java.io.IOException(error.ifBlank { "Playback API HTTP $code" })
                }
                val root = JSONObject(body)
                val playback = root.optJSONObject("playback") ?: throw IllegalStateException("Playback package missing.")
                val value = "NOVA_PLAYBACK_V1:" + playback.toString()
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        try { playSavedStream(value, title) }
                        catch (e: Exception) { status.text = "Playback package error: ${e.message}" }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        status.text = "Private playback error: ${e.message}"
                        Toast.makeText(this, "Playback configuration लोड नहीं हुई: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }.start()
    }

    private fun playSavedStream(savedValue: String, displayTitle: String? = null) {
        val parsed = parseStreamInput(savedValue)
        // Catalog playback should use its own DRM license URL first, then the
        // manifest URL, and finally the Admin player's saved authorized license URL.
        play(Uri.parse(parsed.manifestUrl), parsed.mimeType, parsed.headers, parsed.clearKey, displayTitle,
            incomingDrmInfo = parsed.drmInfo, allowSavedLicenseFallback = true)
    }

    private fun playEnteredUrl() {
        val value = url.text.toString().trim()
        if (value.isBlank()) { status.text = "पहले URL डालें।"; return }
        val parsed = try { parseStreamInput(value) } catch (e: Exception) {
            status.text = e.message ?: "Playback package invalid है।"
            return
        }
        if (parsed.clearKey != null || parsed.headers.isNotEmpty() || parsed.drmInfo != null || parsed.mimeType != null) {
            play(Uri.parse(parsed.manifestUrl), parsed.mimeType, parsed.headers, parsed.clearKey,
                incomingDrmInfo = parsed.drmInfo)
        } else if (parsed.manifestUrl.substringBefore('?').endsWith(".m3u", true)) {
            loadPlaylistUrl(parsed.manifestUrl)
        } else {
            play(Uri.parse(parsed.manifestUrl), null)
        }
    }

    private fun loadPlaylistUrl(value: String) {
        status.text = "Playlist लोड हो रही है…"
        Thread {
            try {
                val base = Uri.parse(value)
                val text = java.net.URL(value).openStream().bufferedReader().use { it.readText() }
                runOnUiThread { saveImportedPlaylist(text, base) }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Playlist error: ${e.message}" }
            }
        }.start()
    }

    private fun loadPlaylistFile(uri: Uri) {
        try {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: throw IllegalStateException("Playlist file पढ़ी नहीं जा सकी।")
            saveImportedPlaylist(text, uri)
        } catch (e: Exception) {
            status.text = "File error: ${e.message}"
        }
    }

    private fun normalizeIptvCategory(group: String?, title: String, metadataCategory: String = ""): String {
        val g = group.orEmpty().trim().lowercase()
        val m = metadataCategory.trim().lowercase()
        val t = title.trim().lowercase()
        val ignored = setOf("general", "other", "undefined", "misc", "miscellaneous")
        // IPTV group-title commonly contains multiple labels (for example
        // "Music;Religious"). Match each label independently instead of
        // incorrectly classifying the entire combined string as Other.
        val source = (if (g.isNotBlank() && g !in ignored) g else m)
            .split(Regex("[;,|]"))
            .map { it.trim() }
            .filter { it.isNotBlank() && it !in ignored }
        fun hasAny(values: List<String>, words: List<String>) =
            values.any { value -> words.any { word ->
                value == word || value.startsWith("$word ") || value.startsWith("$word-") ||
                    value.contains(" $word ") || value.endsWith(" $word")
            } }
        return when {
            hasAny(source, listOf("documentary", "documentaries", "docu", "infotainment", "wildlife", "nature", "history", "science", "discovery", "education", "educational", "animal planet", "national geographic", "nat geo")) -> "Documentary"
            hasAny(source, listOf("news", "samachar", "khabar", "current affairs")) -> "News"
            hasAny(source, listOf("music", "songs", "song", "radio")) -> "Music"
            hasAny(source, listOf("devotional", "bhakti", "spiritual", "religious", "religion", "temple")) -> "Devotional"
            hasAny(source, listOf("movie", "movies", "cinema", "film", "films")) -> "Movies"
            hasAny(source, listOf("sport", "sports", "cricket")) -> "Sports"
            hasAny(source, listOf("kids", "children", "cartoon", "animation", "family")) -> "Kids"
            hasAny(source, listOf("entertainment", "series", "serial", "drama", "comedy")) -> "Entertainment"
            hasAny(source, listOf("travel", "tourism", "outdoor")) -> "Travel"
            hasAny(source, listOf("cooking", "food", "lifestyle", "fashion")) -> "Lifestyle"
            g.isNotBlank() && g !in ignored -> "Other"
            m.isNotBlank() && m !in ignored -> "Other"
            group.isNullOrBlank() && hasAny(listOf(t), listOf("news", "samachar", "khabar")) -> "News"
            group.isNullOrBlank() && hasAny(listOf(t), listOf("bhajan", "aarti", "darshan", "satsang", "bhakti", "devotional")) -> "Devotional"
            group.isNullOrBlank() && hasAny(listOf(t), listOf("music", "songs", "radio")) -> "Music"
            else -> "Other"
        }
    }

    private fun parseM3u(text: String, base: Uri, channelMeta: Map<String, Pair<String, String>> = emptyMap()): List<Quintuple<String, String, String, String, String>> {
        val result = mutableListOf<Quintuple<String, String, String, String, String>>()
        var title = ""; var group = ""; var logo = ""; var tvgId = ""; var tvgLanguage = ""
        fun attribute(line: String, key: String): String {
            val pattern = """(?:^|\s)""" + Regex.escape(key) + """=(?:"([^"]*)"|'([^']*)'|([^\s,]+))"""
            val match = Regex(pattern, RegexOption.IGNORE_CASE).find(line)
            return match?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }.orEmpty()
        }
        fun resetEntry() { title = ""; group = ""; logo = ""; tvgId = ""; tvgLanguage = "" }
        for (raw in text.lineSequence()) {
            val line = raw.trim().removePrefix("\uFEFF")
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF", true)) {
                val comma = line.indexOf(',')
                val tvgName = attribute(line, "tvg-name")
                title = if (comma >= 0) line.substring(comma + 1).trim().ifBlank { tvgName } else tvgName
                if (title.isBlank()) title = "Live channel ${result.size + 1}"
                group = attribute(line, "group-title")
                logo = attribute(line, "tvg-logo")
                tvgId = attribute(line, "tvg-id").substringBefore('@').lowercase()
                tvgLanguage = attribute(line, "tvg-language")
            } else if (!line.startsWith("#")) {
                val resolved = try {
                    val candidate = java.net.URI(line)
                    if (candidate.isAbsolute) candidate.toString() else java.net.URI(base.toString()).resolve(candidate).toString()
                } catch (_: Exception) { line }
                val uri = Uri.parse(resolved)
                if (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) {
                    val safeTitle = title.ifBlank { uri.host?.removePrefix("www.") ?: "Live channel ${result.size + 1}" }
                    val metadata = channelMeta[tvgId]
                    val category = normalizeIptvCategory(group, safeTitle, metadata?.first.orEmpty())
                    val language = tvgLanguage.ifBlank { metadata?.second.orEmpty() }.ifBlank { "Other" }
                    result.add(Quintuple(safeTitle, resolved, category, logo, language))
                    resetEntry()
                }
            }
        }
        return result.distinctBy { it.second }
    }

    private data class Quintuple<A, B, C, D, E>(val first: A, val second: B, val third: C, val fourth: D, val fifth: E)
    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    private fun showChannels() {
        showIptvCategories()
    }

    private fun showDrmSettings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
        }
        val helper = TextView(this).apply {
            text = "केवल अधिकृत content और उसके वैध license server के लिए DRM सेट करें।"
            textSize = 13f
            setTextColor(0xFFB8BAC7.toInt())
            setPadding(0, 0, 0, dp(14))
        }
        val type = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("No DRM", "Widevine license server", "ClearKey license server"))
            setSelection(when (drmUuid) { C.WIDEVINE_UUID -> 1; C.CLEARKEY_UUID -> 2; else -> 0 })
        }
        val license = EditText(this).apply {
            hint = "Authorized DRM license server URL"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(licenseUrl.orEmpty())
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setTextColor(0xFFF6F4FC.toInt())
            setHintTextColor(0xFF8D90A0.toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF242630.toInt())
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), 0x445F5B83)
            }
        }
        box.addView(helper)
        box.addView(TextView(this).apply {
            text = "DRM TYPE"; textSize = 10f; typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(0xFFB4A7FF.toInt()); setPadding(0, 0, 0, dp(5))
        })
        box.addView(type, LinearLayout.LayoutParams(-1, dp(48)))
        box.addView(TextView(this).apply {
            text = "LICENSE SERVER URL"; textSize = 10f; typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(0xFFB4A7FF.toInt()); setPadding(0, dp(16), 0, dp(5))
        })
        box.addView(license, LinearLayout.LayoutParams(-1, dp(50)))
        AlertDialog.Builder(this).setTitle("DRM Settings")
            .setView(box).setPositiveButton("SAVE") { _, _ ->
                drmUuid = when (type.selectedItemPosition) { 1 -> C.WIDEVINE_UUID; 2 -> C.CLEARKEY_UUID; else -> null }
                licenseUrl = license.text.toString().trim().ifBlank { null }
                status.text = "DRM settings saved."
            }.setNegativeButton("CANCEL", null).show()
    }

    private fun parseClearKey(value: String): Pair<ByteArray, ByteArray>? {
        return try {
            val parts = value.split(':', limit = 2)
            if (parts.size != 2) return null
            fun decodeHex(hex: String): ByteArray? {
                val clean = hex.trim().removePrefix("0x").removePrefix("0X")
                if (clean.isEmpty() || clean.length % 2 != 0 || !clean.matches(Regex("[0-9a-fA-F]+"))) return null
                return ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            }
            val kid = decodeHex(parts[0]) ?: return null
            val key = decodeHex(parts[1]) ?: return null
            if (kid.size != 16 || key.size != 16) return null
            kid to key
        } catch (_: Exception) { null }
    }

    private fun base64Url(bytes: ByteArray): String =
        android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)


    private data class MpdDrmInfo(
        val uuid: UUID?,
        val licenseUrl: String?,
        val isEncrypted: Boolean
    )

    /** DRM metadata explicitly supplied by an authorized external media sender. */
    private data class IncomingDrmInfo(
        val uuid: UUID,
        val licenseUrl: String?,
        val kid: String?,
        val key: String?,
        val kty: String?,
        val keyRequestParameters: Map<String, String>,
        val licenseRequestHeaders: Map<String, String>
    )

    private fun parseIncomingDrmInfo(raw: String?): IncomingDrmInfo? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            val uuidText = obj.optString("uuid").takeIf { it.isNotBlank() } ?: return null
            val uuid = UUID.fromString(uuidText)
            fun readMap(name: String): Map<String, String> {
                val value = obj.optJSONObject(name) ?: return emptyMap()
                val out = linkedMapOf<String, String>()
                value.keys().forEach { key ->
                    value.optString(key).takeIf { it.isNotBlank() }?.let { out[key] = it }
                }
                return out
            }
            IncomingDrmInfo(
                uuid = uuid,
                licenseUrl = obj.optString("licenseUrl").takeIf { it.isNotBlank() && it != "null" },
                kid = obj.optString("kid").takeIf { it.isNotBlank() && it != "null" },
                key = obj.optString("key").takeIf { it.isNotBlank() && it != "null" },
                kty = obj.optString("kty").takeIf { it.isNotBlank() && it != "null" },
                keyRequestParameters = readMap("keyRequestParameters"),
                licenseRequestHeaders = readMap("licenseRequestHeaders")
            )
        }.onFailure {
            android.util.Log.e("UniversalPlayerDRM", "Invalid incoming DRM metadata", it)
        }.getOrNull()
    }

    private fun base64UrlKey(value: String): String {
        val decoded = android.util.Base64.decode(
            value,
            android.util.Base64.DEFAULT or android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP
        )
        return android.util.Base64.encodeToString(
            decoded,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP
        )
    }

    /** Reads public DASH manifest DRM metadata only; it never derives keys or bypasses DRM. */
    private fun inspectMpdDrm(manifestUrl: String, headers: Map<String, String>): MpdDrmInfo {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(manifestUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 10000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                headers.forEach { (name, value) -> setRequestProperty(name, value) }
            }
            val xml = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText().take(2 * 1024 * 1024) }
            val widevine = Regex("(?i)urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed").containsMatchIn(xml)
            val clearKey = Regex("(?i)urn:uuid:e2719d58-a985-b3c9-781a-b030af78d30e").containsMatchIn(xml)
            val tagLicense = Regex(
                "(?is)<(?:[\\w.-]+:)?(?:laurl|license)\\b[^>]*(?:licenseUrl|url)\\s*=\\s*[\\\"']([^\\\"']+)[\\\"']"
            ).find(xml)?.groupValues?.getOrNull(1)
            val textLicense = Regex(
                "(?is)<(?:[\\w.-]+:)?laurl\\b[^>]*>\\s*(https?://[^<\\s]+)\\s*</(?:[\\w.-]+:)?laurl\\s*>"
            ).find(xml)?.groupValues?.getOrNull(1)
            val candidate = (tagLicense ?: textLicense)?.trim()?.takeIf { it.isNotBlank() }
            val resolvedLicense = candidate?.let {
                try { URL(URL(manifestUrl), it).toString() } catch (_: Exception) { null }
            }
            MpdDrmInfo(
                uuid = when { widevine -> C.WIDEVINE_UUID; clearKey -> C.CLEARKEY_UUID; else -> null },
                licenseUrl = resolvedLicense,
                isEncrypted = widevine || clearKey || Regex("(?i)cenc:pssh|default_KID").containsMatchIn(xml)
            )
        } catch (_: Exception) {
            MpdDrmInfo(null, null, false)
        } finally {
            connection?.disconnect()
        }
    }

    private fun ensurePlayerAttachedToHome() {
        if (rootScroll.parent == null) {
            val scrollParent = rootFrame
            (rootScroll.parent as? android.view.ViewGroup)?.removeView(rootScroll)
            scrollParent.addView(rootScroll, android.view.ViewGroup.LayoutParams(-1, -1))
        }
        val currentParent = playerContainer.parent as? android.view.ViewGroup
        if (currentParent !== rootContent) currentParent?.removeView(playerContainer)
        // Keep the active player directly below the search field and above results/library.
        val targetIndex = 2.coerceAtMost(rootContent.childCount)
        val existingIndex = if (playerContainer.parent === rootContent) rootContent.indexOfChild(playerContainer) else -1
        if (existingIndex != targetIndex) {
            if (existingIndex >= 0) rootContent.removeView(playerContainer)
            rootContent.addView(
                playerContainer,
                targetIndex.coerceAtMost(rootContent.childCount),
                LinearLayout.LayoutParams(-1, (230 * resources.displayMetrics.density).toInt())
            )
        }
        findViewById<View?>(R.id.home_search_results)?.visibility = View.GONE
        manualActionBar?.let { bar ->
            val barParent = bar.parent as? android.view.ViewGroup
            if (barParent !== rootContent) {
                barParent?.removeView(bar)
                rootContent.addView(bar, (2).coerceAtMost(rootContent.childCount))
            }
        }
        rootFrame.visibility = View.VISIBLE
        rootContent.visibility = View.VISIBLE
        rootScroll.visibility = View.VISIBLE
    }

    private fun play(
        uri: Uri,
        mimeOverride: String?,
        requestHeaders: Map<String, String> = emptyMap(),
        clearKeyValue: String? = null,
        displayTitle: String? = null,
        manifestDrmInfo: MpdDrmInfo? = null,
        mpdInspectionComplete: Boolean = false,
        incomingDrmInfo: IncomingDrmInfo? = null,
        playbackGeneration: Int? = null,
        allowSavedLicenseFallback: Boolean = false,
        externalSubtitles: List<MediaItem.SubtitleConfiguration> = emptyList()
    ) {
        val activeGeneration = playbackGeneration ?: synchronized(this) {
            playbackRequestGeneration++
            playbackRequestGeneration
        }
        currentPlaybackUri = uri
        currentPlaybackHeaders = requestHeaders.toMap()
        ensurePlayerAttachedToHome()
        setPlayerOnlyVisible(true)
        playerContainer.visibility = View.VISIBLE
        manualActionBar?.visibility = View.VISIBLE
        findViewById<View?>(R.id.player_empty_state)?.visibility = View.GONE
        if (uri.scheme !in listOf("http","https","content","file")) { status.text = "Unsupported URL."; return }
        val path = uri.path.orEmpty().lowercase()
        val isDashManifest = path.substringBefore('?').endsWith(".mpd") ||
            mimeOverride?.contains("dash+xml", true) == true
        if (isDashManifest && !mpdInspectionComplete && uri.scheme in listOf("http", "https")) {
            status.text = "DASH / CENC DRM जानकारी जाँची जा रही है…"
            Thread {
                val drmInfo = inspectMpdDrm(uri.toString(), requestHeaders)
                runOnUiThread {
                    if (activeGeneration != playbackRequestGeneration || isFinishing || isDestroyed) return@runOnUiThread
                    play(uri, mimeOverride, requestHeaders, clearKeyValue, displayTitle, drmInfo, true, incomingDrmInfo, activeGeneration, allowSavedLicenseFallback, externalSubtitles)
                }
            }.start()
            return
        }
        val inlineClearKey = clearKeyValue?.let { parseClearKey(it) }
        val selectedDrmUuid = incomingDrmInfo?.uuid ?: drmUuid ?: manifestDrmInfo?.uuid
        // Do not reuse a manually configured license server for a different external
        // sender handoff, use only its supplied URL or the URL
        // explicitly advertised by this manifest; manual settings remain for local playback.
        val selectedLicenseUrl = if (incomingDrmInfo != null) {
            incomingDrmInfo.licenseUrl
                ?: manifestDrmInfo?.licenseUrl
                ?: if (allowSavedLicenseFallback) licenseUrl else null
        } else {
            licenseUrl ?: manifestDrmInfo?.licenseUrl
        }
        // A redirecting app may label a real HLS/DASH manifest as
        // application/octet-stream or another generic MIME type. Prefer the
        // manifest extractor when the URL or MIME identifies HLS/DASH; otherwise
        // preserve a meaningful sender MIME before falling back to extension hints.
        val mime = when {
            path.substringBefore('?').endsWith(".m3u8") ||
                mimeOverride?.contains("mpegurl", true) == true -> MimeTypes.APPLICATION_M3U8
            path.substringBefore('?').endsWith(".mpd") ||
                mimeOverride?.contains("dash+xml", true) == true -> MimeTypes.APPLICATION_MPD
            mimeOverride != null && mimeOverride !in listOf("*/*", "application/octet-stream", "binary/octet-stream") -> mimeOverride
            path.substringBefore('?').endsWith(".mp4") || path.substringBefore('?').endsWith(".m4v") -> MimeTypes.VIDEO_MP4
            path.substringBefore('?').endsWith(".webm") -> MimeTypes.VIDEO_WEBM
            path.substringBefore('?').endsWith(".ts") -> MimeTypes.VIDEO_MP2T
            path.substringBefore('?').endsWith(".mp3") -> MimeTypes.AUDIO_MPEG
            path.substringBefore('?').endsWith(".aac") -> MimeTypes.AUDIO_AAC
            else -> mimeOverride?.takeIf { it != "*/*" }
        }
        currentPlaybackMime = mime
        currentPlaybackClearKey = clearKeyValue
        currentPlaybackDrmPackage = selectedDrmUuid?.let { uuid ->
            JSONObject().put("uuid", uuid.toString())
                .put("licenseUrl", selectedLicenseUrl)
                .put("kid", incomingDrmInfo?.kid)
                .put("key", incomingDrmInfo?.key)
                .put("kty", incomingDrmInfo?.kty ?: "oct")
                .put("keyRequestParameters", JSONObject(incomingDrmInfo?.keyRequestParameters ?: emptyMap<String, String>()))
                .put("licenseRequestHeaders", JSONObject(incomingDrmInfo?.licenseRequestHeaders ?: emptyMap<String, String>()))
        }
        player?.release()
        val resolvedTitle = displayTitle?.trim()?.takeIf { it.isNotBlank() } ?: run {
            val segment = Uri.decode(uri.lastPathSegment.orEmpty()).substringBefore("?").substringBeforeLast(".")
                .replace(Regex("[_\\-]+"), " ").trim()
            segment.takeIf { it.isNotBlank() } ?: uri.host?.removePrefix("www.") ?: "Now Playing"
        }
        val item = MediaItem.Builder().setUri(uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(resolvedTitle).build()).apply {
            if (mime != null) setMimeType(mime)
            if (externalSubtitles.isNotEmpty()) setSubtitleConfigurations(externalSubtitles)
            val uuid = if (inlineClearKey != null) null else selectedDrmUuid
            val license = selectedLicenseUrl
            if (uuid != null && !license.isNullOrBlank()) {
                val drmBuilder = MediaItem.DrmConfiguration.Builder(uuid)
                    .setLicenseUri(license)
                    .setMultiSession(true)
                if (requestHeaders.isNotEmpty()) drmBuilder.setLicenseRequestHeaders(requestHeaders)
                setDrmConfiguration(drmBuilder.build())
            }
        }.build()
        // Use a mainstream Android browser User-Agent for servers that reject ExoPlayer's
        // default client identity. Caller-supplied headers override these defaults.
        val defaultHeaders = linkedMapOf(
            "User-Agent" to "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            "Accept" to "*/*"
        )
        defaultHeaders.putAll(requestHeaders)
        val httpFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(defaultHeaders)
        val dataSourceFactory = DefaultDataSource.Factory(this, httpFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(this).setDataSourceFactory(dataSourceFactory)
        val incomingDrm = incomingDrmInfo
        if (incomingDrm != null) {
            val licenseHeaders = linkedMapOf<String, String>()
            licenseHeaders.putAll(requestHeaders)
            licenseHeaders.putAll(incomingDrm.licenseRequestHeaders)
            when {
                incomingDrm.uuid == C.CLEARKEY_UUID && !incomingDrm.kid.isNullOrBlank() && !incomingDrm.key.isNullOrBlank() -> {
                    val clearKeyResponse = runCatching {
                        val kid = base64UrlKey(incomingDrm.kid)
                        val key = base64UrlKey(incomingDrm.key)
                        JSONObject()
                            .put("keys", JSONArray().put(JSONObject()
                                .put("kty", incomingDrm.kty ?: "oct")
                                .put("kid", kid)
                                .put("k", key)))
                            .put("type", "temporary")
                            .toString()
                    }.getOrNull()
                    if (clearKeyResponse != null) {
                        val manager = DefaultDrmSessionManager.Builder()
                            .setPlayClearSamplesWithoutKeys(true)
                            .setMultiSession(false)
                            .setKeyRequestParameters(incomingDrm.keyRequestParameters)
                            .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                            .build(LocalMediaDrmCallback(clearKeyResponse.toByteArray(Charsets.UTF_8)))
                        mediaSourceFactory.setDrmSessionManagerProvider { manager }
                        status.text = "ClearKey DRM metadata received. Preparing stream…"
                    } else {
                        status.text = "ClearKey DRM metadata is invalid."
                    }
                }
                incomingDrm.uuid != C.CLEARKEY_UUID || !selectedLicenseUrl.isNullOrBlank() -> {
                    // ClearKey may be supplied either as local JWK key material or by an
                    // authorized provider license endpoint. Do not silently skip the
                    // license callback merely because the DRM scheme is ClearKey.
                    val licenseHeadersWithDefaults = defaultHeaders.toMutableMap().apply {
                        putAll(licenseHeaders)
                    }
                    val licenseFactory = DefaultHttpDataSource.Factory()
                        .setDefaultRequestProperties(licenseHeadersWithDefaults)
                    val callback = HttpMediaDrmCallback(selectedLicenseUrl, licenseFactory)
                    val manager = DefaultDrmSessionManager.Builder()
                        .setPlayClearSamplesWithoutKeys(true)
                        .setMultiSession(true)
                        .setKeyRequestParameters(incomingDrm.keyRequestParameters)
                        .setUuidAndExoMediaDrmProvider(incomingDrm.uuid, FrameworkMediaDrm.DEFAULT_PROVIDER)
                        .build(callback)
                    mediaSourceFactory.setDrmSessionManagerProvider { manager }
                    status.text = "DRM metadata received. Preparing authorized license session…"
                }
                else -> {
                    status.text = "DRM metadata received, but ClearKey key material is missing."
                    android.util.Log.e("UniversalPlayerDRM", "Missing ClearKey key material for incoming DRM")
                }
            }
        }
        if (incomingDrm == null && inlineClearKey != null) {
            val (kid, key) = inlineClearKey
            val response = "{\"keys\":[{\"kty\":\"oct\",\"kid\":\"" + base64Url(kid) + "\",\"k\":\"" + base64Url(key) + "\"}],\"type\":\"temporary\"}"
            val drmManager = DefaultDrmSessionManager.Builder()
                .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                .build(LocalMediaDrmCallback(response.toByteArray(Charsets.UTF_8)))
            mediaSourceFactory.setDrmSessionManagerProvider { drmManager }
            status.text = "ClearKey parameters detected. Preparing DRM stream…"
        }
        val languagePrefs = getSharedPreferences(PlayerSettingsActivity.PREFS, MODE_PRIVATE)
        val builder = ExoPlayer.Builder(this).setMediaSourceFactory(mediaSourceFactory)
        player = builder.build().also { exo ->
            val audioLanguage = languagePrefs.getString("audio_language", "hi") ?: "hi"
            val subtitleLanguage = languagePrefs.getString("subtitle_language", "off") ?: "off"
            currentSpeed = (languagePrefs.getString("speed", "1.0") ?: "1.0").toFloatOrNull()?.coerceIn(0.25f, 3f) ?: 1f
            currentResizeMode = when (languagePrefs.getString("fit", "fit")) {
                "fill" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                "zoom" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
            pv.resizeMode = currentResizeMode
            playerContainer.scaleX = 1f
            playerContainer.scaleY = 1f
            exo.setPlaybackSpeed(currentSpeed)
            if (languagePrefs.getString("keep_awake", "on") == "on") {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage(audioLanguage.takeUnless { it == "auto" })
                .setPreferredTextLanguage(subtitleLanguage.takeUnless { it == "off" || it == "auto" })
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, subtitleLanguage == "off")
                .build()
            pv.player = exo
            pv.findViewById<ImageButton>(R.id.nova_download)?.setOnClickListener { downloadCurrentMedia() }
            pv.findViewById<ImageButton>(R.id.nova_record_start)?.setOnClickListener { startManualRecording() }
            pv.findViewById<ImageButton>(R.id.nova_record_stop)?.setOnClickListener { stopManualRecording() }
            refreshManualRecordingButtons()
            pv.findViewById<ImageButton>(R.id.nova_quick_settings)?.setOnClickListener { showExtraPlayerTools() }
            
            pv.findViewById<ImageButton>(R.id.nova_subtitles)?.setOnClickListener { showTrackOptions(C.TRACK_TYPE_TEXT) }
            pv.findViewById<Button>(R.id.nova_quality)?.setOnClickListener { showVideoQualityOnly() }
            pv.findViewById<ImageButton>(R.id.nova_audio)?.setOnClickListener { showTrackOptions(C.TRACK_TYPE_AUDIO) }
            pv.findViewById<ImageButton>(R.id.nova_fit)?.setOnClickListener { showFitOptions() }
            pv.findViewById<ImageButton>(R.id.nova_fullscreen)?.setOnClickListener { if (isFullscreen) exitFullscreen() else enterFullscreen() }
            pv.findViewById<ImageButton>(R.id.nova_pip)?.setOnClickListener { enterMiniPlayer() }
            pv.findViewById<ImageButton>(R.id.nova_lock)?.setOnClickListener { togglePlayerControlsLock() }
                        val bottomPlayPause = pv.findViewById<ImageButton>(R.id.nova_bottom_play_pause)
            bottomPlayPause?.setOnClickListener { if (exo.isPlaying) exo.pause() else exo.play() }
            pv.findViewById<ImageButton>(R.id.nova_previous)?.setOnClickListener {
                if (exo.mediaItemCount > 1) exo.seekToPreviousMediaItem()
                else Toast.makeText(this, "इस playback session में पिछला वीडियो नहीं है।", Toast.LENGTH_SHORT).show()
            }
            pv.findViewById<ImageButton>(R.id.nova_next)?.setOnClickListener {
                if (exo.mediaItemCount > 1) exo.seekToNextMediaItem()
                else Toast.makeText(this, "इस playback session में अगला वीडियो नहीं है।", Toast.LENGTH_SHORT).show()
            }
            resources.getIdentifier("nova_save_link", "id", packageName).takeIf { it != 0 }?.let { saveLinkId ->
                pv.findViewById<Button>(saveLinkId)?.setOnClickListener { savePlayingLink() }
            }
            val bottomPlayPauseButton = pv.findViewById<ImageButton>(R.id.nova_bottom_play_pause)
            fun refreshPlayPauseIcon() {
                val icon = if (exo.playWhenReady) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
                bottomPlayPauseButton?.setImageResource(icon)
                bottomPlayPauseButton?.contentDescription = if (exo.playWhenReady) "Pause" else "Play"
            }
            bottomPlayPauseButton?.setOnClickListener {
                if (exo.playWhenReady) exo.pause() else exo.play()
                refreshPlayPauseIcon()
            }
            val nowPlayingTitle = pv.findViewById<TextView>(R.id.nova_now_playing)
            fun refreshNowPlayingTitle(metadataTitle: CharSequence? = exo.mediaMetadata.title) {
                val title = metadataTitle?.toString()?.trim().orEmpty().ifBlank { resolvedTitle }
                nowPlayingTitle?.text = title
                nowPlayingTitle?.contentDescription = "Now playing: $title"
            }
            refreshNowPlayingTitle()
            fun refreshTrackAvailability() {
                val hasAudio = exo.currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO && it.length > 0 }
                val hasText = exo.currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.length > 0 }
                pv.findViewById<ImageButton>(R.id.nova_audio)?.apply {
                    isEnabled = hasAudio
                    alpha = if (hasAudio) 1f else 0.42f
                }
                pv.findViewById<ImageButton>(R.id.nova_subtitles)?.apply {
                    isEnabled = hasText
                    alpha = if (hasText) 1f else 0.42f
                    contentDescription = if (hasText) "Subtitles available" else "No subtitles in this stream"
                }
            }
            refreshTrackAvailability()
            exo.addListener(object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    refreshTrackAvailability()
                    val videoGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO && it.length > 0 }
                    val selectedVideo = videoGroups.firstOrNull { it.isSelected }
                    val videoFormat = selectedVideo?.let { group ->
                        (0 until group.length).firstNotNullOfOrNull { index ->
                            if (group.isTrackSelected(index)) group.getTrackFormat(index) else null
                        }
                    }
                    status.text = when {
                        videoGroups.isEmpty() -> "Tracks loaded: no video track detected. Audio/manifest may load, but no picture stream was found."
                        videoFormat != null -> "Video track detected: ${videoFormat.width}×${videoFormat.height} • ${videoFormat.sampleMimeType ?: videoFormat.codecs ?: "codec unknown"} • selected"
                        else -> "Video track detected but not selected/decodable yet. Checking renderer…"
                    }
                    android.util.Log.i("UniversalPlayerVideo", "videoGroups=${videoGroups.size}, selected=${selectedVideo != null}, format=${videoFormat?.sampleMimeType}, size=${videoFormat?.width}x${videoFormat?.height}")
                }
                override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                    status.text = "Video output: ${videoSize.width}×${videoSize.height} • stream decoded"
                    android.util.Log.i("UniversalPlayerVideo", "videoSize=${videoSize.width}x${videoSize.height}, pixelRatio=${videoSize.pixelWidthHeightRatio}")
                }
                override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                    refreshNowPlayingTitle(mediaMetadata.title)
                }
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    refreshPlayPauseIcon()
                    updatePictureInPictureParams()
                }
                override fun onPlaybackStateChanged(state: Int) {
                    refreshPlayPauseIcon()
                    updatePictureInPictureParams()
                    status.text = when (state) {
                        Player.STATE_BUFFERING -> "Buffering media… waiting for video/audio data."
                        Player.STATE_READY -> {
                            val hasVideo = exo.currentTracks.groups.any { it.type == C.TRACK_TYPE_VIDEO && it.length > 0 }
                            if (hasVideo) "Player ready • video track present; waiting for first rendered frame."
                            else "Player ready, but no video track is available in this stream."
                        }
                        Player.STATE_ENDED -> "Playback ended."
                        Player.STATE_IDLE -> "Player idle."
                        else -> status.text.ifBlank { "Player state changed." }
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (incomingDrmInfo == null && manifestDrmInfo?.isEncrypted == true && selectedLicenseUrl.isNullOrBlank()) {
                        val drmName = when (selectedDrmUuid) {
                            C.WIDEVINE_UUID -> "Widevine"
                            C.CLEARKEY_UUID -> "ClearKey"
                            else -> "unknown CENC DRM"
                        }
                        status.text = "Encrypted DASH ($drmName) मिला, लेकिन MPD में अधिकृत DRM License URL नहीं मिला। इस स्ट्रीम के provider का license endpoint/authorization जरूरी है।"
                        return
                    }
                    val httpError = generateSequence<Throwable>(error) { it.cause }
                        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                        .firstOrNull()
                    status.text = if (httpError != null) {
                        "HTTP ${httpError.responseCode}: ${httpError.message.orEmpty()}. Server ने stream request reject की। URL, access permission और required headers जाँचें।"
                    } else {
                        "Playback error: ${error.errorCodeName} — ${error.message.orEmpty()}"
                    }
                }
            })
            status.text = "Loading media…"
            exo.setMediaItem(item); exo.prepare(); exo.playWhenReady = true
            // Keep the video clean on start; the user reveals the custom controls with a tap.
            pv.hideController()
            updatePictureInPictureParams()
        }
    }

    private fun installManualActionBar() {
        // Download and recording actions are embedded in the PlayerView overlay.
        manualActionBar = null
    }
    private fun downloadCurrentMedia() {
        val uri = currentPlaybackUri
        if (uri == null || uri.scheme !in listOf("http", "https")) {
            Toast.makeText(this, "डाउनलोड के लिए इंटरनेट वीडियो लिंक उपलब्ध नहीं है।", Toast.LENGTH_LONG).show()
            return
        }
        val path = uri.path.orEmpty().lowercase()
        val mime = currentPlaybackMime.orEmpty().lowercase()
        if (path.endsWith(".m3u8") || path.endsWith(".mpd") ||
            mime.contains("mpegurl") || mime.contains("dash+xml")) {
            Toast.makeText(this, "यह HLS/DASH adaptive stream है। इसे सामान्य फ़ाइल की तरह डाउनलोड नहीं किया जा सकता।", Toast.LENGTH_LONG).show()
            return
        }
        val rawName = uri.lastPathSegment?.substringBefore('?').orEmpty().ifBlank { "Ultimate-Player-video" }
        val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(100)
        val fileName = if (safeName.contains('.')) safeName else "$safeName.mp4"
        try {
            val request = android.app.DownloadManager.Request(uri)
                .setTitle(fileName)
                .setDescription("Downloading with Ultimate Player")
                .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, fileName)
            if (mime.isNotBlank()) request.setMimeType(mime)
            currentPlaybackHeaders.forEach { (name, value) -> request.addRequestHeader(name, value) }
            val manager = getSystemService(DOWNLOAD_SERVICE) as android.app.DownloadManager
            manager.enqueue(request)
            Toast.makeText(this, "डाउनलोड शुरू हो गया। Downloads फ़ोल्डर में मिलेगा।", Toast.LENGTH_LONG).show()
        } catch (error: Exception) {
            Toast.makeText(this, "डाउनलोड शुरू नहीं हो सका: ${error.message.orEmpty()}", Toast.LENGTH_LONG).show()
        }
    }

    private fun startManualRecording() {
        val uri = currentPlaybackUri
        if (manualRecordingActive) {
            Toast.makeText(this, "रिकॉर्डिंग पहले से चल रही है।", Toast.LENGTH_SHORT).show()
            return
        }
        if (uri == null || uri.scheme !in listOf("http", "https")) {
            Toast.makeText(this, "रिकॉर्डिंग के लिए इंटरनेट मीडिया लिंक जरूरी है।", Toast.LENGTH_LONG).show()
            return
        }
        if (currentPlaybackDrmPackage != null || currentPlaybackClearKey != null) {
            Toast.makeText(this, "इस मीडिया पर DRM/ClearKey सुरक्षा कॉन्फ़िगर है। रिकॉर्डिंग शुरू नहीं की गई।", Toast.LENGTH_LONG).show()
            return
        }
        val path = uri.path.orEmpty().lowercase()
        val mime = currentPlaybackMime.orEmpty().lowercase()
        val isHls = path.endsWith(".m3u8") || mime.contains("mpegurl")
        val isDash = path.endsWith(".mpd") || mime.contains("dash+xml")
        if (isDash) {
            Toast.makeText(this, "DASH रिकॉर्डिंग अभी उपलब्ध नहीं है। सामान्य और HLS रिकॉर्डिंग उपलब्ध लिंक पर जाँची जा सकती है।", Toast.LENGTH_LONG).show()
            return
        }
        val folder = getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES)
        if (folder == null) {
            Toast.makeText(this, "रिकॉर्डिंग स्टोरेज उपलब्ध नहीं है।", Toast.LENGTH_LONG).show()
            return
        }
        if (!folder.exists() && !folder.mkdirs()) {
            Toast.makeText(this, "रिकॉर्डिंग फ़ोल्डर नहीं बन सका।", Toast.LENGTH_LONG).show()
            return
        }
        ensureRecordingNotificationChannel()
        showRecordingNotification("रिकॉर्डिंग चालू है", "वीडियो रिकॉर्ड हो रहा है। रोकने पर Movies/Ultimate Player में सेव होगा।", ongoing = true)
        manualRecordingActive = true
        refreshManualRecordingButtons()
        status.text = if (isHls) "HLS recording started…" else "Recording started…"
        manualRecordingThread = Thread({
            var outputFile: java.io.File? = null
            try {
                outputFile = if (isHls) {
                    recordHlsStream(uri, folder)
                } else {
                    val extension = when {
                        path.endsWith(".ts") -> ".ts"
                        path.endsWith(".mp4") -> ".mp4"
                        path.endsWith(".mkv") -> ".mkv"
                        path.endsWith(".webm") -> ".webm"
                        path.endsWith(".mov") -> ".mov"
                        else -> ".bin"
                    }
                    val file = java.io.File(folder, "Ultimate-Player-${System.currentTimeMillis()}$extension")
                    val connection = openManualRecordingConnection(uri.toString())
                    try {
                        val response = connection.responseCode
                        if (response !in 200..299) throw java.io.IOException("HTTP $response")
                        connection.inputStream.use { input ->
                            java.io.FileOutputStream(file).use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (manualRecordingActive) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    if (count > 0) output.write(buffer, 0, count)
                                }
                                        output.flush()
                            }
                        }
                    } finally {
                        connection.disconnect()
                        manualRecordingConnection = null
                    }
                    file
                }
                runOnUiThread {
                    if (outputFile != null && outputFile!!.exists() && outputFile!!.length() > 0L) {
                        val savedUri = publishRecordingToMovies(outputFile!!)
                        val location = if (savedUri != null) "Movies/Ultimate Player" else outputFile!!.parent.orEmpty()
                        status.text = "Recording saved: ${outputFile!!.name} • $location"
                        Toast.makeText(this, "रिकॉर्डिंग सेव: $location", Toast.LENGTH_LONG).show()
                        showRecordingNotification("रिकॉर्डिंग सेव हो गई", "${outputFile!!.name} • $location", savedUri, ongoing = false)
                    } else {
                        status.text = "Recording stopped; no media data was received."
                        Toast.makeText(this, "रिकॉर्डिंग में डेटा नहीं मिला।", Toast.LENGTH_LONG).show()
                        cancelRecordingNotification()
                    }
                }
            } catch (error: Exception) {
                if (manualRecordingActive) {
                    runOnUiThread {
                        status.text = "Recording failed: ${error.message.orEmpty()}"
                        Toast.makeText(this, "रिकॉर्डिंग विफल: ${error.message.orEmpty()}", Toast.LENGTH_LONG).show()
                        showRecordingNotification("रिकॉर्डिंग विफल", error.message.orEmpty(), ongoing = false)
                    }
                } else {
                    runOnUiThread {
                        status.text = if (outputFile?.exists() == true && outputFile!!.length() > 0L) {
                            "Recording saved: ${outputFile!!.name}"
                        } else "Recording stopped."
                    }
                }
            } finally {
                manualRecordingActive = false
                manualRecordingConnection?.disconnect()
                manualRecordingConnection = null
                runOnUiThread {
                    refreshManualRecordingButtons()
                }
            }
        }, "ultimate-player-manual-recording").apply { isDaemon = true; start() }
        Toast.makeText(this, "रिकॉर्डिंग शुरू हो गई।", Toast.LENGTH_SHORT).show()
    }

    private fun openManualRecordingConnection(address: String): HttpURLConnection {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            currentPlaybackHeaders.forEach { (name, value) -> setRequestProperty(name, value) }
            requestMethod = "GET"
        }
        manualRecordingConnection = connection
        connection.connect()
        return connection
    }

    // Records an unencrypted HLS media playlist by saving its media segments in order.
    // Muxed TS and fragmented-MP4 playlists retain the audio/video streams carried by each segment.
    private fun recordHlsStream(masterUri: Uri, folder: java.io.File): java.io.File {
        fun fetchPlaylist(address: String): String {
            val connection = openManualRecordingConnection(address)
            try {
                val response = connection.responseCode
                if (response !in 200..299) throw java.io.IOException("HLS playlist HTTP $response")
                return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                connection.disconnect()
                manualRecordingConnection = null
            }
        }
        fun resolve(base: String, reference: String): String {
            val ref = reference.trim()
            val resolved = URL(URL(base), ref)
            // Some live HLS CDNs put a signed token on the playlist URL but
            // publish segment names without repeating the query string.
            // Carry that token to relative segment/init/variant URLs only.
            val isAbsolute = ref.startsWith("http://", true) || ref.startsWith("https://", true)
            val baseQuery = URL(base).query
            if (!isAbsolute && !ref.contains("?") && resolved.query == null && !baseQuery.isNullOrBlank()) {
                return URL(resolved.protocol, resolved.host, resolved.port,
                    resolved.file + "?" + baseQuery).toString()
            }
            return resolved.toString()
        }

        var playlistUrl = masterUri.toString()
        var playlist = fetchPlaylist(playlistUrl)
        if (!playlist.trimStart().startsWith("#EXTM3U")) throw java.io.IOException("यह मान्य HLS playlist नहीं है।")

        // For a master playlist, select the highest-bandwidth variant advertised by it.
        if (playlist.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
            val lines = playlist.lines()
            var bestBandwidth = -1L
            var bestVariant: String? = null
            for (index in lines.indices) {
                val line = lines[index].trim()
                if (line.startsWith("#EXT-X-STREAM-INF", true)) {
                    val bandwidth = Regex("(?:AVERAGE-BANDWIDTH|BANDWIDTH)=(\\d+)", RegexOption.IGNORE_CASE)
                        .find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val variant = lines.drop(index + 1).firstOrNull { it.trim().isNotEmpty() && !it.trim().startsWith("#") }?.trim()
                    if (variant != null && bandwidth >= bestBandwidth) {
                        bestBandwidth = bandwidth
                        bestVariant = variant
                    }
                }
            }
            if (bestVariant == null) throw java.io.IOException("HLS master playlist में playable variant नहीं मिला।")
            playlistUrl = resolve(playlistUrl, bestVariant)
            playlist = fetchPlaylist(playlistUrl)
        }

        val outputExtension = if (playlist.contains("#EXT-X-MAP", true)) ".mp4" else ".ts"
        val file = java.io.File(folder, "Ultimate-Player-${System.currentTimeMillis()}$outputExtension")
        val seenSegments = HashSet<String>()
        var initSegmentSaved = false
        var completedVod = false
        var targetDurationMs = 6000L

        while (manualRecordingActive && !completedVod) {
            if (playlist.contains("#EXT-X-KEY", true)) {
                val keyLines = playlist.lines().filter { it.trim().startsWith("#EXT-X-KEY", true) }
                val encrypted = keyLines.any { line ->
                    val method = Regex("METHOD=([^,]+)", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)?.trim()?.trim('"')
                    method != null && !method.equals("NONE", true)
                }
                if (encrypted) throw java.io.IOException("यह HLS playlist encrypted है; सुरक्षित रिकॉर्डिंग के लिए इसे रिकॉर्ड नहीं किया गया।")
            }
            targetDurationMs = Regex("#EXT-X-TARGETDURATION:(\\d+)", RegexOption.IGNORE_CASE)
                .find(playlist)?.groupValues?.get(1)?.toLongOrNull()?.times(1000L) ?: targetDurationMs

            val mapLine = playlist.lines().firstOrNull { it.trim().startsWith("#EXT-X-MAP", true) }
            if (!initSegmentSaved && mapLine != null) {
                val initUri = Regex("URI=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(mapLine)?.groupValues?.get(1)
                    ?: throw java.io.IOException("HLS initialization segment URI नहीं मिला।")
                val connection = openManualRecordingConnection(resolve(playlistUrl, initUri))
                try {
                    if (connection.responseCode !in 200..299) throw java.io.IOException("HLS init segment HTTP ${connection.responseCode}")
                    connection.inputStream.use { input ->
                        java.io.FileOutputStream(file, true).use { output -> input.copyTo(output) }
                    }
                } finally {
                    connection.disconnect()
                    manualRecordingConnection = null
                }
                initSegmentSaved = true
            }

            val segmentReferences = playlist.lines().map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
            for (reference in segmentReferences) {
                if (!manualRecordingActive) break
                val segmentUrl = resolve(playlistUrl, reference)
                if (!seenSegments.add(segmentUrl)) continue
                var segmentSaved = false
                var lastResponse = -1
                // Live CDNs can briefly advertise a segment before every edge has it.
                // Retry once; a still-missing live segment is skipped so recording
                // can continue with the next playlist refresh instead of terminating.
                repeat(2) { attempt ->
                    if (segmentSaved) return@repeat
                    val connection = openManualRecordingConnection(segmentUrl)
                    try {
                        val response = connection.responseCode
                        lastResponse = response
                        if (response in 200..299) {
                            connection.inputStream.use { input ->
                                java.io.FileOutputStream(file, true).use { output ->
                                    val buffer = ByteArray(64 * 1024)
                                    while (manualRecordingActive) {
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        if (count > 0) output.write(buffer, 0, count)
                                    }
                                    output.flush()
                                }
                            }
                            segmentSaved = true
                        } else if (response != 404 || playlist.contains("#EXT-X-ENDLIST", true)) {
                            throw java.io.IOException("HLS segment HTTP $response")
                        }
                    } finally {
                        connection.disconnect()
                        manualRecordingConnection = null
                    }
                    if (!segmentSaved && attempt == 0 && manualRecordingActive) Thread.sleep(1200L)
                }
                if (!segmentSaved && lastResponse == 404 && playlist.contains("#EXT-X-ENDLIST", true)) {
                    throw java.io.IOException("HLS segment HTTP 404")
                }
            }

            completedVod = playlist.contains("#EXT-X-ENDLIST", true)
            if (manualRecordingActive && !completedVod) {
                Thread.sleep((targetDurationMs / 2L).coerceIn(1000L, 10000L))
                playlist = fetchPlaylist(playlistUrl)
            }
        }
        return file
    }

    private fun ensureRecordingNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                recordingNotificationChannel,
                "Recording status",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Shows when Ultimate Player is recording a stream." }
            manager.createNotificationChannel(channel)
        }
    }

    private fun showRecordingNotification(
        title: String,
        message: String,
        savedUri: Uri? = null,
        ongoing: Boolean
    ) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        val openIntent = if (savedUri != null) {
            android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                setDataAndType(savedUri, contentResolver.getType(savedUri) ?: "video/*")
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else android.content.Intent(this, MainActivity::class.java).apply {
            flags = android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            this, 73014, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        )
        val builder = NotificationCompat.Builder(this, recordingNotificationChannel)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(pending)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (savedUri != null) {
            val viewIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                setDataAndType(savedUri, contentResolver.getType(savedUri) ?: "video/*")
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val viewPending = PendingIntent.getActivity(
                this, 73015, viewIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            )
            builder.addAction(android.R.drawable.ic_media_play, "वीडियो खोलें", viewPending)
        }
        NotificationManagerCompat.from(this).notify(recordingNotificationId, builder.build())
    }

    private fun cancelRecordingNotification() {
        NotificationManagerCompat.from(this).cancel(recordingNotificationId)
    }

    // Publish completed recordings to the shared Movies collection so they are
    // visible in Android gallery/file apps instead of being trapped in Android/data.
    private fun publishRecordingToMovies(source: java.io.File): Uri? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val extension = source.extension.lowercase()
                val mime = when (extension) {
                    "mp4", "mov" -> "video/mp4"
                    "webm" -> "video/webm"
                    "mkv" -> "video/x-matroska"
                    "ts" -> "video/mp2t"
                    else -> "application/octet-stream"
                }
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, source.name)
                    put(MediaStore.Video.Media.MIME_TYPE, mime)
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Ultimate Player")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                try {
                    contentResolver.openOutputStream(uri, "w")!!.use { output ->
                        source.inputStream().use { input -> input.copyTo(output) }
                    }
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    contentResolver.update(uri, values, null, null)
                    source.delete()
                    uri
                } catch (error: Exception) {
                    contentResolver.delete(uri, null, null)
                    throw error
                }
            } else {
                val publicFolder = java.io.File(
                    android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES),
                    "Ultimate Player"
                )
                if (!publicFolder.exists() && !publicFolder.mkdirs()) return null
                val destination = java.io.File(publicFolder, source.name)
                source.copyTo(destination, overwrite = true)
                source.delete()
                android.media.MediaScannerConnection.scanFile(this, arrayOf(destination.absolutePath), null, null)
                Uri.fromFile(destination)
            }
        } catch (error: Exception) {
            android.util.Log.e("UltimatePlayerRecording", "Could not publish recording to Movies", error)
            null
        }
    }

    private fun refreshManualRecordingButtons() {
        if (!::pv.isInitialized) return
        pv.findViewById<ImageButton>(R.id.nova_record_start)?.apply {
            isEnabled = !manualRecordingActive
            alpha = if (isEnabled) 1f else 0.42f
        }
        pv.findViewById<ImageButton>(R.id.nova_record_stop)?.apply {
            isEnabled = manualRecordingActive
            alpha = if (isEnabled) 1f else 0.42f
        }
    }

    private fun stopManualRecording() {
        if (!manualRecordingActive) {
            Toast.makeText(this, "अभी कोई रिकॉर्डिंग चालू नहीं है।", Toast.LENGTH_SHORT).show()
            return
        }
        manualRecordingActive = false
        refreshManualRecordingButtons()
        manualRecordingConnection?.disconnect()
        showRecordingNotification("रिकॉर्डिंग बंद — फाइल तैयार हो रही है", "सेव पूरा होने तक प्रतीक्षा करें।", ongoing = false)
        status.text = "Stopping recording…"
        Toast.makeText(this, "रिकॉर्डिंग बंद करके Movies फ़ोल्डर में सेव की जा रही है।", Toast.LENGTH_SHORT).show()
    }

    private fun copyCurrentPlaybackLink() {
        val uri = currentPlaybackUri
        if (uri == null) {
            Toast.makeText(this, "अभी कोई वीडियो लिंक उपलब्ध नहीं है।", Toast.LENGTH_SHORT).show()
            return
        }
        if (uri.scheme !in listOf("http", "https")) {
            Toast.makeText(this, "इस मीडिया का reusable internet URL उपलब्ध नहीं है।", Toast.LENGTH_LONG).show()
            return
        }
        val payload = JSONObject()
            .put("version", 1)
            .put("url", uri.toString())
            .put("mimeType", currentPlaybackMime)
            .put("headers", JSONObject(currentPlaybackHeaders))
            .put("drm", currentPlaybackDrmPackage)
            .put("clearKey", currentPlaybackClearKey)
        val clipboardText = "NOVA_PLAYBACK_V1:" + payload.toString()
        val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Ultimate Player playback package", clipboardText))
        val details = buildList {
            add("Video URL")
            if (currentPlaybackHeaders.isNotEmpty()) add("request headers")
            if (currentPlaybackDrmPackage != null) add("DRM configuration")
            if (currentPlaybackClearKey != null) add("ClearKey configuration")
        }.joinToString(", ")
        Toast.makeText(this, "Playback package कॉपी हुआ: $details", Toast.LENGTH_LONG).show()
    }

    private fun savePlayingLink() {
        val uri = currentPlaybackUri
        if (uri == null) {
            Toast.makeText(this, "कोई मीडिया अभी प्ले नहीं हो रहा।", Toast.LENGTH_SHORT).show()
            return
        }
        if (uri.scheme !in listOf("http", "https")) {
            Toast.makeText(this, "अभी केवल online stream links सेव किए जा सकते हैं।", Toast.LENGTH_LONG).show()
            return
        }
        val pathName = Uri.decode(uri.lastPathSegment.orEmpty())
            .substringBefore('?').substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()
        val suggestedTitle = pathName.takeIf { it.isNotBlank() } ?: "Saved Stream"
        val hint = (uri.toString() + " " + suggestedTitle).lowercase()
        val categories = listOf("Live Sports", "Movies", "Series", "Videos", "IPTV")
        val suggestedCategory = when {
            listOf("cricket", "football", "soccer", "sports", "match", "live", "ipl", "t20").any { hint.contains(it) } -> "Live Sports"
            listOf("series", "season", "episode", "s01", "e01").any { hint.contains(it) } -> "Series"
            listOf("movie", "film", "cinema").any { hint.contains(it) } -> "Movies"
            else -> "Videos"
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 8, 28, 0)
        }
        val titleInput = EditText(this).apply {
            setText(suggestedTitle)
            setHint("नाम लिखें")
            setSingleLine(true)
        }
        val category = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, categories)
            setSelection(categories.indexOf(suggestedCategory))
        }
        box.addView(TextView(this).apply { text = "इस लिंक का नाम"; textSize = 13f })
        box.addView(titleInput)
        box.addView(TextView(this).apply { text = "किस फोल्डर में सेव करें?"; textSize = 13f; setPadding(0, 12, 0, 4) })
        box.addView(category)
        AlertDialog.Builder(this).setTitle("Save to My Library").setView(box)
            .setPositiveButton("SAVE", null).setNegativeButton("CANCEL", null).create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val title = titleInput.text.toString().trim()
                        if (title.isBlank()) {
                            titleInput.error = "नाम लिखें"
                            return@setOnClickListener
                        }
                        val selected = categories[category.selectedItemPosition]
                        addLibraryEntry(LibraryEntry(title, uri.toString(), selected, false))
                        Toast.makeText(this, "$title — $selected में सेव हो गया", Toast.LENGTH_LONG).show()
                        dialog.dismiss()
                    }
                }
                dialog.show()
            }
    }

    private fun copyPlayingLink() {
        val uri = currentPlaybackUri
        if (uri == null) {
            Toast.makeText(this, "कोई मीडिया अभी प्ले नहीं हो रहा।", Toast.LENGTH_SHORT).show()
            return
        }
        if (uri.scheme !in listOf("http", "https")) {
            AlertDialog.Builder(this)
                .setTitle("Original link उपलब्ध नहीं")
                .setMessage("इस ऐप को स्रोत से केवल ${uri.scheme ?: "unknown"} URI मिला है। यह लोकल/शेयर किया गया फाइल संदर्भ है, मूल इंटरनेट स्ट्रीम URL नहीं।")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Playing stream URL", uri.toString()))
        Toast.makeText(this, "Playing link copied", Toast.LENGTH_LONG).show()
    }

    private var isExternalPlayerOnly = false

    private fun setPlayerOnlyVisible(visible: Boolean) {
        isExternalPlayerOnly = visible
        for (index in 0 until rootContent.childCount) {
            val child = rootContent.getChildAt(index)
            // During playback keep only the app header, search field, player and status.
            // Hide the entire result dropdown and the remaining home library sections.
            val keepVisible = child.id == R.id.player_container ||
                child.id == R.id.status_text ||
                child.id == R.id.home_search_box ||
                child.id == R.id.header_title ||
                child === manualActionBar ||
                (index == 0 && child is LinearLayout)
            child.visibility = if (!visible || keepVisible) View.VISIBLE else View.GONE
        }
        rootFrame.visibility = View.VISIBLE
        rootScroll.visibility = View.VISIBLE
        rootContent.visibility = View.VISIBLE
        if (!visible) {
            playerContainer.visibility = View.GONE
            manualActionBar?.visibility = View.GONE
        }
    }

    private fun enterFullscreen() {
        if (isFullscreen) return
        // Close the URL keyboard/IME before switching orientation and hiding system bars.
        val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        currentFocus?.let { focused ->
            imm.hideSoftInputFromWindow(focused.windowToken, 0)
            focused.clearFocus()
        }
        url.clearFocus()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        isFullscreen = true
        savedRootContentPadding = intArrayOf(rootContent.paddingLeft, rootContent.paddingTop, rootContent.paddingRight, rootContent.paddingBottom)
        savedRootScrollPadding = intArrayOf(rootScroll.paddingLeft, rootScroll.paddingTop, rootScroll.paddingRight, rootScroll.paddingBottom)
        rootScroll.scrollTo(0, 0)
        rootScroll.visibility = View.GONE
        // Detach the video surface from the scrolling home page. This guarantees
        // fullscreen uses the actual window bounds, not the 230dp home tile.
        fullscreenOriginalParent = playerContainer.parent as? android.view.ViewGroup
        fullscreenOriginalIndex = fullscreenOriginalParent?.indexOfChild(playerContainer) ?: -1
        fullscreenOriginalLayoutParams = playerContainer.layoutParams
        fullscreenOriginalParent?.removeView(playerContainer)
        rootFrame.addView(playerContainer, FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT
        ))
        pv.layoutParams = FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT
        )
        playerContainer.scaleX = 1f
        playerContainer.scaleY = 1f
        videoZoom = 1f
        fullscreenOriginalResizeMode = pv.resizeMode
        pv.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
        // Follow the device sensor in both directions while immersive fullscreen is active.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        val keepAwake = getSharedPreferences(PlayerSettingsActivity.PREFS, MODE_PRIVATE)
            .getString("keep_awake", "on") == "on"
        if (keepAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        androidx.core.view.ViewCompat.requestApplyInsets(rootScroll)
        playerContainer.requestLayout()
    }

    private fun exitFullscreen() {
        if (!isFullscreen) return
        isFullscreen = false
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        val keepAwake = getSharedPreferences(PlayerSettingsActivity.PREFS, MODE_PRIVATE)
            .getString("keep_awake", "on") == "on"
        if (keepAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        (playerContainer.parent as? android.view.ViewGroup)?.removeView(playerContainer)
        fullscreenOriginalParent?.let { parent ->
            val index = fullscreenOriginalIndex.coerceIn(0, parent.childCount)
            parent.addView(playerContainer, index, fullscreenOriginalLayoutParams)
        }
        fullscreenOriginalParent = null
        fullscreenOriginalIndex = -1
        fullscreenOriginalLayoutParams = null
        fullscreenOriginalResizeMode?.let { pv.resizeMode = it }
        fullscreenOriginalResizeMode = null
        rootScroll.visibility = View.VISIBLE
        savedRootContentPadding?.let { rootContent.setPadding(it[0], it[1], it[2], it[3]) }
        savedRootContentPadding = null
        savedRootScrollPadding?.let { rootScroll.setPadding(it[0], it[1], it[2], it[3]) }
        savedRootScrollPadding = null
        rootContent.requestLayout()
        playerContainer.requestLayout()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && isFullscreen && !isInPictureInPictureMode) {
            androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isInPictureInPictureMode) return
        if (newConfig.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            if (!isFullscreen) enterFullscreen()
        } else if (newConfig.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT) {
            if (isFullscreen) exitFullscreen()
        }
    }

    private fun isMediaPlaybackActive(): Boolean {
        val exo = player ?: return false
        return currentPlaybackUri != null && exo.mediaItemCount > 0 &&
            exo.playbackState != Player.STATE_IDLE && exo.playbackState != Player.STATE_ENDED
    }

    private fun stopPlaybackAndReturnHome() {
        closeMediaBrowserScreen()
        playbackRequestGeneration++
        player?.let { exo ->
            exo.playWhenReady = false
            exo.stop()
            exo.clearMediaItems()
        }
        currentPlaybackUri = null
        currentPlaybackHeaders = emptyMap()
        if (isFullscreen) exitFullscreen()
        if (isIptvScreen) closeIptvScreen()
        if (isExternalPlayerOnly) {
            setPlayerOnlyVisible(false)
            isExternalPlayerOnly = false
        }
        // Rebuild the normal home hierarchy explicitly after playback/fullscreen.
        // This avoids leaving only the blurred window background visible.
        rootFrame.visibility = View.VISIBLE
        rootContent.visibility = View.VISIBLE
        rootScroll.visibility = View.VISIBLE
        for (index in 0 until rootContent.childCount) {
            val child = rootContent.getChildAt(index)
            child.visibility = if (child === playerContainer || child === manualActionBar) View.GONE else View.VISIBLE
        }
        playerContainer.visibility = View.GONE
        manualActionBar?.visibility = View.GONE
        findViewById<View?>(R.id.player_empty_state)?.visibility = View.GONE
        val homeSearch = findViewById<EditText>(R.id.home_search_box)
        val homeResults = findViewById<View>(R.id.home_search_results)
        val homeFeed = findViewById<View>(R.id.home_feed_container)
        val homeProvider = findViewById<View>(R.id.home_provider_spinner)
        val homeMode = findViewById<View>(R.id.home_mode_spinner)
        val selectedHomeProvider = homeProviderPrefs.getString("selected_provider", "Castle TV") ?: "Castle TV"
        homeMode.visibility = View.GONE
        homeSearch.visibility = View.VISIBLE
        homeResults.visibility = if (homeSearch.text.toString().isNotBlank()) View.VISIBLE else View.GONE
        homeFeed.visibility = if (selectedHomeProvider == "None") View.GONE else View.VISIBLE
        homeProvider.visibility = View.VISIBLE
        rootScroll.post { rootScroll.requestLayout(); rootContent.requestLayout() }
        status.text = "Ready to play"
        setIntent(android.content.Intent(this, MainActivity::class.java).apply {
            action = android.content.Intent.ACTION_MAIN
        })
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            isMediaPlaybackActive() -> stopPlaybackAndReturnHome()
            isFullscreen -> exitFullscreen()
            isIptvScreen -> closeIptvScreen()
            isExternalPlayerOnly -> stopPlaybackAndReturnHome()
            mediaBrowserScreen != null -> navigateBrowseTab("Home")
            else -> super.onBackPressed()
        }
    }


    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Home/background gesture is the PiP entry point; no separate on-screen MINI control.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            player?.let { it.playWhenReady && (it.playbackState == Player.STATE_READY || it.playbackState == Player.STATE_BUFFERING) } == true) {
            enterMiniPlayer()
        }
    }
    private fun viewContainsPlayer(view: View): Boolean {
        if (view === playerContainer) return true
        val group = view as? android.view.ViewGroup ?: return false
        for (i in 0 until group.childCount) {
            if (viewContainsPlayer(group.getChildAt(i))) return true
        }
        return false
    }

    private fun saveAndHideNonPlayerViews(group: android.view.ViewGroup) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (viewContainsPlayer(child)) {
                (child as? android.view.ViewGroup)?.let { saveAndHideNonPlayerViews(it) }
            } else {
                if (!pipVisibilityState.containsKey(child)) pipVisibilityState[child] = child.visibility
                child.visibility = View.GONE
            }
        }
    }

    private fun resizePlayerAncestorsForPip() {
        var current: View? = playerContainer
        while (current != null && current !== rootFrame) {
            val view = current
            val lp = view.layoutParams
            if (lp != null) {
                if (!pipSizeState.containsKey(view)) pipSizeState[view] = lp.width to lp.height
                lp.width = android.view.ViewGroup.LayoutParams.MATCH_PARENT
                lp.height = android.view.ViewGroup.LayoutParams.MATCH_PARENT
                view.layoutParams = lp
            }
            current = (view.parent as? View)
        }
    }

    private fun restoreViewsAfterPip() {
        pipVisibilityState.forEach { (view, visibility) -> view.visibility = visibility }
        pipVisibilityState.clear()
        pipSizeState.forEach { (view, size) ->
            view.layoutParams?.let { lp ->
                lp.width = size.first
                lp.height = size.second
                view.layoutParams = lp
            }
        }
        pipSizeState.clear()
        pipRootContentPadding?.let { p -> rootContent.setPadding(p[0], p[1], p[2], p[3]) }
        pipRootContentPadding = null
        rootFrame.setBackgroundColor(0xFF101114.toInt())
        rootContent.setBackgroundColor(0xFF101114.toInt())
        pv.useController = true
        rootFrame.requestLayout()
        playerContainer.requestLayout()
        pv.requestLayout()
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        pipRequestInProgress = false
        if (inPip) {
            // Critical: never detach/re-parent PlayerView or its TextureView surface.
            // Hide every sibling view while preserving the original player/surface hierarchy.
            pipRootContentPadding = intArrayOf(rootContent.paddingLeft, rootContent.paddingTop, rootContent.paddingRight, rootContent.paddingBottom)
            rootContent.setPadding(0, 0, 0, 0)
            rootFrame.setBackgroundColor(android.graphics.Color.BLACK)
            rootContent.setBackgroundColor(android.graphics.Color.BLACK)
            saveAndHideNonPlayerViews(rootFrame)
            resizePlayerAncestorsForPip()
            playerContainer.visibility = View.VISIBLE
            pv.visibility = View.VISIBLE
            pv.useController = false
            pv.hideController()
            pv.setKeepContentOnPlayerReset(true)
            pv.requestLayout()
            playerContainer.requestLayout()
            rootFrame.requestLayout()
        } else {
            restoreViewsAfterPip()
        }
    }

    override fun onStop() {
        // Do not stop ExoPlayer here: moving the PiP task to the background
        // for audio-only playback also triggers onStop(). The player is released
        // in onDestroy when Android actually finishes the activity (for example,
        // when the user dismisses the PiP window with the system X).
        super.onStop()
    }
    override fun onDestroy() {
        if (com.lagradost.cloudstream3.CommonActivity.activity === this) {
            com.lagradost.cloudstream3.CommonActivity.setActivityInstance(null)
        }
        stopManualRecording()
        pv.player = null
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        private const val ACTION_PIP_CLOSE = "com.manutech.universalstreamplayer.PIP_CLOSE"
    }
}