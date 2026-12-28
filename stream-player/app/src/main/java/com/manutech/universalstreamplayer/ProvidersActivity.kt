package com.manutech.universalstreamplayer

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.manutech.universalstreamplayer.extensions.ExtensionRuntime
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

class ProvidersActivity : AppCompatActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF101B2B.toInt()
        window.navigationBarColor = 0xFF101B2B.toInt()
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(28))
            setBackgroundColor(0xFF101B2B.toInt())
        }
        val scroll = ScrollView(this).apply { addView(list) }
        setContentView(scroll)
        list.addView(label("PROVIDERS", 23, 0xFF21D18B.toInt(), true))
        list.addView(label("Choose which CloudStream provider Home Search should use. All Providers searches every installed provider.", 14, 0xFFB8C0CC.toInt()))
        addProviderChoice("All Providers", "Search all installed providers") 
        list.addView(action("Manage repositories and install providers") {
            startActivity(android.content.Intent(this, ExtensionsActivity::class.java))
        })
        loadProviders()
    }

    private fun loadProviders() {
        list.addView(label("Loading installed providers…", 13, 0xFFB8C0CC.toInt()))
        worker.execute {
            val task = FutureTask<List<String>> {
                ExtensionRuntime.loadInstalled(this@ProvidersActivity)
                ExtensionRuntime.providerNames()
            }
            Thread(task, "provider-list-discovery").apply { isDaemon = true }.start()
            val result = runCatching { task.get(30, TimeUnit.SECONDS) }
            if (result.isFailure) task.cancel(true)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val loading = (0 until list.childCount).map { list.getChildAt(it) }
                    .filterIsInstance<TextView>()
                    .firstOrNull { it.text.toString().startsWith("Loading installed providers") }
                loading?.let { list.removeView(it) }
                val names = result.getOrElse { error ->
                    android.util.Log.e("UltimateProviders", "Provider discovery failed or timed out", error)
                    list.addView(label(
                        "Provider discovery timed out or failed. Check installed .cs3 files and provider compatibility, then retry.",
                        13, 0xFFFFB6B6.toInt()
                    ))
                    emptyList()
                }
                if (names.isEmpty() && result.isSuccess) {
                    list.addView(label("No providers are loaded. Open Extensions & Providers to add a repository and install providers.", 13, 0xFFB8C0CC.toInt()))
                } else {
                    names.distinct().sorted().forEach { name ->
                        addProviderChoice(name, "Search only in $name")
                    }
                }
            }
        }
    }

    private fun addProviderChoice(name: String, detail: String) {
        val selected = getSharedPreferences("home_provider_selection", MODE_PRIVATE)
            .getString("selected_provider", "All Providers") == name
        list.addView(action((if (selected) "✓  " else "") + name + "\n$detail") {
            getSharedPreferences("home_provider_selection", MODE_PRIVATE).edit()
                .putString("selected_provider", name).apply()
            finish()
        })
    }

    private fun action(text: String, click: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(0xFFFFFFFF.toInt())
        setPadding(dp(14), dp(14), dp(14), dp(14))
        setBackgroundColor(0xFF1C2634.toInt())
        isClickable = true
        isFocusable = true
        setOnClickListener { click() }
        val params = LinearLayout.LayoutParams(-1, -2)
        params.bottomMargin = dp(7)
        layoutParams = params
    }

    private fun label(text: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dp(4), dp(8), dp(4), dp(12))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}
