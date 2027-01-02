package com.lagradost.cloudstream3

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.*
import androidx.appcompat.app.AlertDialog
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Catalog form edits are persisted in the selected category before publishing.
class OnlineCatalogActivity : Activity() {
    private val defaultEndpoint = "https://universal-player-catalog-admin.veersingh-dhaked93.workers.dev/v1/admin/catalog"
    private val prefs by lazy { getSharedPreferences("catalog_admin_settings", MODE_PRIVATE) }
    private var endpoint = defaultEndpoint
    private var adminKey = ""
    private var catalog = JSONObject()
    private lateinit var root: LinearLayout
    private var selectedCategory = "all"
    private var searchText = ""
    private var pendingPrefillHandled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 18)
        }
        setContentView(root)
        title = "Ultimate Player · Online Catalog"
        endpoint = prefs.getString("endpoint", defaultEndpoint) ?: defaultEndpoint
        adminKey = restoreAdminKey()
        home()
    }

    // Keep the Cloudflare admin credential encrypted with a key held by Android Keystore.
    private fun saveAdminKey(secret: String) {
        try {
            val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val alias = "ultimate_player_catalog_admin_key"
            val key = (store.getKey(alias, null) as? SecretKey) ?: KeyGenerator
                .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                    init(KeyGenParameterSpec.Builder(alias,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setRandomizedEncryptionRequired(true)
                        .build())
                    generateKey()
                }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val encrypted = cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString("admin_key_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putString("admin_key_ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .apply()
        } catch (_: Exception) {
            clearSavedAdminKey()
        }
    }

    private fun restoreAdminKey(): String {
        return try {
            val ivText = prefs.getString("admin_key_iv", null) ?: return ""
            val encryptedText = prefs.getString("admin_key_ciphertext", null) ?: return ""
            val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val key = store.getKey("ultimate_player_catalog_admin_key", null) as? SecretKey ?: return ""
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key,
                GCMParameterSpec(128, Base64.decode(ivText, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(encryptedText, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (_: Exception) {
            clearSavedAdminKey()
            ""
        }
    }

    private fun clearSavedAdminKey() {
        prefs.edit().remove("admin_key_iv").remove("admin_key_ciphertext").apply()
    }

    private fun button(label: String, action: () -> Unit) =
        Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
        }

    private fun home() {
        root.removeAllViews()
        root.addView(TextView(this).apply { text = "ONLINE CATALOG"; textSize = 22f })
        root.addView(button("MANAGE ONLINE CATALOG") { loginOrLoad() })
        root.addView(button("LOGOUT") {
            adminKey = ""
            clearSavedAdminKey()
            catalog = JSONObject()
            toast("Logged out")
            home()
        })
    }

    private fun loginOrLoad() {
        if (adminKey.isNotBlank()) loadCatalog() else login()
    }

    private fun login() {
        val endpointInput = EditText(this).apply {
            setText(prefs.getString("endpoint", defaultEndpoint))
            hint = "HTTPS Worker endpoint"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val keyInput = EditText(this).apply {
            hint = "Admin API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(endpointInput)
            addView(keyInput)
        }
        AlertDialog.Builder(this)
            .setTitle("Cloudflare Admin Login")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Login") { _, _ ->
                val url = endpointInput.text.toString().trim()
                val secret = keyInput.text.toString()
                if (!url.startsWith("https://") || !url.endsWith("/v1/admin/catalog") || secret.isBlank()) {
                    toast("Valid HTTPS endpoint and key required")
                    return@setPositiveButton
                }
                Thread {
                    try {
                        api(url, secret, "GET")
                        endpoint = url
                        adminKey = secret
                        saveAdminKey(secret)
                        prefs.edit().putString("endpoint", url).apply()
                        runOnUiThread { loadCatalog() }
                    } catch (e: Exception) {
                        runOnUiThread { error(e) }
                    }
                }.start()
            }
            .show()
    }

    private fun loadCatalog() {
        Thread {
            try {
                val response = api(endpoint, adminKey, "GET")
                val loaded = response.optJSONObject("catalog")
                    ?: throw Exception("Cloudflare returned no catalog.")
                if (loaded.optInt("schemaVersion", -1) != 1 || loaded.optJSONArray("categories") == null) {
                    throw Exception("Unsupported catalog format. No changes were made.")
                }
                catalog = loaded
                runOnUiThread {
                    selectedCategory = "all"
                    searchText = ""
                    renderCatalog()
                    if (!pendingPrefillHandled) {
                        val raw = intent.getStringExtra("catalog_prefill_json")
                        if (!raw.isNullOrBlank()) {
                            pendingPrefillHandled = true
                            try { editItem(null, JSONObject(raw)) } catch (e: Exception) { error(e) }
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { error(e) }
            }
        }.start()
    }

    private fun categories(): JSONArray = catalog.optJSONArray("categories") ?: JSONArray()

    private fun renderCatalog() {
        root.removeAllViews()
        root.addView(TextView(this).apply {
            text = "ONLINE CATALOG MANAGEMENT"
            textSize = 20f
        })
        root.addView(TextView(this).apply {
            text = "Connected to your existing Cloudflare catalog"
            textSize = 13f
        })
        root.addView(button("LOGOUT") {
            adminKey = ""
            clearSavedAdminKey()
            catalog = JSONObject()
            toast("Logged out")
            home()
        })
        root.addView(button("+ ADD ITEM") { editItem(null) })
        root.addView(button("PUBLISH / UPDATE") { publish() })
        root.addView(button("REFRESH FROM CLOUDFARE") { loadCatalog() })

        val categoryIds = mutableListOf("all")
        val categoryLabels = mutableListOf("All categories")
        val cats = categories()
        for (i in 0 until cats.length()) {
            val group = cats.optJSONObject(i) ?: continue
            val id = group.optString("id")
            if (id.isNotBlank()) {
                categoryIds.add(id)
                categoryLabels.add(group.optString("name").ifBlank { id.replaceFirstChar { it.uppercase() } })
            }
        }
        val categorySpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@OnlineCatalogActivity, android.R.layout.simple_spinner_dropdown_item, categoryLabels)
            setSelection(categoryIds.indexOf(selectedCategory).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    selectedCategory = categoryIds.getOrElse(position) { "all" }
                    renderItemsIntoList()
                }
            }
        }
        root.addView(categorySpinner)

        val search = EditText(this).apply {
            hint = "Search catalog title"
            setSingleLine(true)
            setText(searchText)
            addTextChangedListener(SimpleTextWatcher { searchText = it; renderItemsIntoList() })
        }
        root.addView(search)

        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        renderItemsIntoList(list)
    }

    private var currentList: LinearLayout? = null

    private fun renderItemsIntoList(target: LinearLayout? = currentList) {
        if (target == null) return
        currentList = target
        target.removeAllViews()
        var shown = 0
        val cats = categories()
        for (i in 0 until cats.length()) {
            val group = cats.optJSONObject(i) ?: continue
            val categoryId = group.optString("id")
            if (selectedCategory != "all" && selectedCategory != categoryId) continue
            val items = group.optJSONArray("items") ?: JSONArray()
            val matches = (0 until items.length()).mapNotNull { index ->
                items.optJSONObject(index)?.let { index to it }
            }.filter { (_, item) ->
                item.optString("title").contains(searchText, ignoreCase = true)
            }
            if (matches.isEmpty()) continue
            target.addView(TextView(this).apply {
                text = group.optString("name").ifBlank { categoryId } + " (" + matches.size + ")"
                textSize = 18f
                setPadding(0, 14, 0, 6)
            })
            for ((_, item) in matches) {
                shown++
                val status = if (item.optBoolean("enabled", true)) "Enabled" else "Disabled"
                target.addView(button(item.optString("title", "Untitled") + " · " + status) {
                    showItemActions(categoryId, item)
                })
            }
        }
        if (shown == 0) {
            target.addView(TextView(this).apply {
                text = "No matching catalog items."
                setPadding(0, 20, 0, 20)
            })
        }
    }

    private fun showItemActions(categoryId: String, item: JSONObject) {
        AlertDialog.Builder(this)
            .setTitle(item.optString("title", "Catalog item"))
            .setItems(arrayOf("View details", "Edit metadata", "Enable / Disable", "Delete")) { _, choice ->
                when (choice) {
                    0 -> AlertDialog.Builder(this)
                        .setMessage(item.toString(2))
                        .setPositiveButton("OK", null)
                        .show()
                    1 -> editItem(categoryId to item)
                    2 -> {
                        item.put("enabled", !item.optBoolean("enabled", true))
                        renderItemsIntoList()
                    }
                    3 -> AlertDialog.Builder(this)
                        .setMessage("Delete this item from the existing catalog?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ ->
                            val group = findCategory(categoryId) ?: return@setPositiveButton
                            val oldItems = group.optJSONArray("items") ?: JSONArray()
                            val kept = JSONArray()
                            for (i in 0 until oldItems.length()) {
                                val candidate = oldItems.optJSONObject(i) ?: continue
                                if (candidate.optString("id") != item.optString("id")) kept.put(candidate)
                            }
                            group.put("items", kept)
                            renderItemsIntoList()
                        }
                        .show()
                }
            }
            .show()
    }

    private fun findCategory(id: String): JSONObject? {
        val cats = categories()
        for (i in 0 until cats.length()) {
            val group = cats.optJSONObject(i) ?: continue
            if (group.optString("id") == id) return group
        }
        return null
    }

    private fun editItem(edit: Pair<String, JSONObject>?, prefill: JSONObject? = null) {
        val cats = categories()
        val ids = mutableListOf<String>()
        val labels = mutableListOf<String>()
        for (i in 0 until cats.length()) {
            val group = cats.optJSONObject(i) ?: continue
            ids.add(group.optString("id"))
            labels.add(group.optString("name").ifBlank { group.optString("id") })
        }

        // Clone the existing JSON object so every field not shown in this form survives an edit.
        val existing = (edit?.second ?: prefill)?.let { JSONObject(it.toString()) }
        val hasPrivatePlayback = !existing?.optString("playbackConfigId").isNullOrBlank()
        val titleInput = EditText(this).apply {
            hint = "Title"
            setText(existing?.optString("title") ?: "")
        }
        val streamInput = EditText(this).apply {
            hint = if (hasPrivatePlayback) "Stream managed by secure playback record" else "Stream URL (HTTP or HTTPS)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(existing?.optString("streamUrl").orEmpty().ifBlank { existing?.optString("url").orEmpty() })
            isEnabled = !hasPrivatePlayback
        }
        val posterInput = EditText(this).apply {
            hint = "Poster URL (optional)"
            setText(existing?.optString("posterUrl") ?: "")
        }
        val descriptionInput = EditText(this).apply {
            hint = "Description (optional)"
            minLines = 2
            setText(existing?.optString("description") ?: "")
        }
        val yearInput = EditText(this).apply { hint = "Year"; setText(existing?.optString("year") ?: "") }
        val ratingInput = EditText(this).apply { hint = "Rating"; setText(existing?.optString("rating") ?: "") }
        val languageInput = EditText(this).apply { hint = "Language"; setText(existing?.optString("language") ?: "") }
        val backdropInput = EditText(this).apply { hint = "Backdrop URL"; setText(existing?.optString("backdropUrl") ?: "") }
        val logoInput = EditText(this).apply { hint = "Logo URL"; setText(existing?.optString("logoUrl") ?: "") }
        val providerInput = EditText(this).apply { hint = "Provider page URL (reference only)"; setText(existing?.optString("providerUrl") ?: "") }
        val categorySpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@OnlineCatalogActivity, android.R.layout.simple_spinner_dropdown_item, labels)
            setSelection(ids.indexOf(edit?.first ?: "movies").let { if (it >= 0) it else 0 })
        }
        val note = TextView(this).apply {
            text = if (hasPrivatePlayback) {
                "This item uses a secure playbackConfigId. Its playback record will be preserved; edit title and artwork here without changing its stream."
            } else {
                "Existing catalog fields not shown here will be preserved."
            }
            textSize = 12f
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 8, 22, 0)
            addView(note)
            addView(categorySpinner)
            addView(titleInput)
            addView(streamInput)
            addView(posterInput)
            addView(descriptionInput)
            addView(yearInput)
            addView(ratingInput)
            addView(languageInput)
            addView(backdropInput)
            addView(logoInput)
            addView(providerInput)
        }

        AlertDialog.Builder(this)
            .setTitle(if (edit == null) "Add catalog item" else "Edit catalog item")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val title = titleInput.text.toString().trim()
                val stream = streamInput.text.toString().trim()
                if (title.isBlank()) {
                    toast("Title is required")
                    return@setPositiveButton
                }
                if (!hasPrivatePlayback && (stream.isBlank() ||
                        !(stream.startsWith("https://", true) || stream.startsWith("http://", true)))) {
                    toast("A valid HTTP(S) stream URL is required for this item")
                    return@setPositiveButton
                }
                val newCategoryId = ids.getOrNull(categorySpinner.selectedItemPosition)
                    ?: run { toast("Select a category"); return@setPositiveButton }
                val target = findCategory(newCategoryId)
                    ?: run { toast("Selected category is unavailable"); return@setPositiveButton }

                val item = existing ?: JSONObject().put("id", "admin-" + UUID.randomUUID().toString().replace("-", ""))
                item.put("title", title)
                item.put("posterUrl", posterInput.text.toString().trim())
                item.put("description", descriptionInput.text.toString().trim())
                item.put("year", yearInput.text.toString().trim())
                item.put("rating", ratingInput.text.toString().trim())
                item.put("language", languageInput.text.toString().trim())
                item.put("backdropUrl", backdropInput.text.toString().trim())
                item.put("logoUrl", logoInput.text.toString().trim())
                item.put("providerUrl", providerInput.text.toString().trim())
                if (!hasPrivatePlayback) {
                    item.put("url", stream)
                    item.put("streamUrl", stream)
                }
                if (edit == null) {
                    val targetItems = target.optJSONArray("items") ?: JSONArray()
                    val incomingUrl = item.optString("streamUrl").ifBlank { item.optString("url") }.trim()
                    val incomingProvider = item.optString("providerUrl").trim()
                    val incomingTitle = item.optString("title").trim()
                    val alreadyPresent = (0 until targetItems.length()).any { index ->
                        val candidate = targetItems.optJSONObject(index) ?: return@any false
                        val candidateUrl = candidate.optString("streamUrl").ifBlank { candidate.optString("url") }.trim()
                        val candidateProvider = candidate.optString("providerUrl").trim()
                        val sameId = candidate.optString("id") == item.optString("id")
                        val sameProvider = incomingProvider.isNotBlank() && candidateProvider.equals(incomingProvider, true)
                        val sameStream = incomingUrl.isNotBlank() && candidateUrl.equals(incomingUrl, true)
                        val sameTitleAndSource = incomingTitle.isNotBlank() &&
                            candidate.optString("title").trim().equals(incomingTitle, true) &&
                            candidate.optString("source").trim().equals(item.optString("source").trim(), true)
                        sameId || sameProvider || sameStream || sameTitleAndSource
                    }
                    if (!alreadyPresent) target.put("items", targetItems.put(item))
                    else {
                        toast("This item is already in the selected catalog category.")
                        return@setPositiveButton
                    }
                } else if (edit.first != newCategoryId) {
                    val oldGroup = findCategory(edit.first)
                    val oldItems = oldGroup?.optJSONArray("items") ?: JSONArray()
                    val kept = JSONArray()
                    for (i in 0 until oldItems.length()) {
                        val candidate = oldItems.optJSONObject(i) ?: continue
                        if (candidate.optString("id") != item.optString("id")) kept.put(candidate)
                    }
                    oldGroup?.put("items", kept)
                    target.put("items", (target.optJSONArray("items") ?: JSONArray()).put(item))
                } else {
                    // Replace the edited object in-place; editing a clone without this
                    // replacement silently discarded same-category metadata changes.
                    val targetItems = target.optJSONArray("items") ?: JSONArray()
                    val replaced = JSONArray()
                    var found = false
                    for (i in 0 until targetItems.length()) {
                        val candidate = targetItems.optJSONObject(i) ?: continue
                        if (!found && candidate.optString("id") == item.optString("id")) {
                            replaced.put(item)
                            found = true
                        } else {
                            replaced.put(candidate)
                        }
                    }
                    if (!found) throw IllegalStateException("Edited catalog item was not found")
                    target.put("items", replaced)
                }
                renderCatalog()
            }
            .show()
    }

    private fun publish() {
        AlertDialog.Builder(this)
            .setMessage("Publish these changes to your existing Cloudflare Online Catalog?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Publish") { _, _ ->
                Thread {
                    try {
                        val result = api(endpoint, adminKey, "PUT", catalog)
                        runOnUiThread {
                            toast("Published " + result.optString("commit").take(12))
                            loadCatalog()
                        }
                    } catch (e: Exception) {
                        runOnUiThread { error(e) }
                    }
                }.start()
            }
            .show()
    }

    private fun api(url: String, secret: String, method: String, body: JSONObject? = null): JSONObject {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.requestMethod = method
        connection.connectTimeout = 15000
        connection.readTimeout = 25000
        connection.setRequestProperty("Authorization", "Bearer $secret")
        connection.setRequestProperty("Accept", "application/json")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        val code = connection.responseCode
        val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        connection.disconnect()
        if (code !in 200..299) throw Exception("Admin API HTTP $code: " + raw.take(400))
        return if (raw.isBlank()) JSONObject() else JSONObject(raw)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun error(exception: Exception) {
        AlertDialog.Builder(this)
            .setTitle("Online Catalog error")
            .setMessage(exception.message ?: "Unknown error")
            .setPositiveButton("OK", null)
            .show()
    }

    private class SimpleTextWatcher(private val changed: (String) -> Unit) : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            changed(s?.toString().orEmpty())
        }
        override fun afterTextChanged(s: android.text.Editable?) = Unit
    }
}
