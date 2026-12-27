package com.manutech.universalstreamplayer.extensions

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * Network/catalog layer for CloudStream-compatible extension repositories.
 *
 * Extension bytecode is deliberately NOT loaded here. Downloads are staged,
 * size-limited and SHA-256 verified before they are made visible to the runtime.
 */
object ExtensionRepositoryClient {
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 25_000
    private const val MAX_REPOSITORY_BYTES = 1 * 1024 * 1024
    private const val MAX_PLUGIN_LIST_BYTES = 5 * 1024 * 1024
    private const val MAX_EXTENSION_BYTES = 64L * 1024L * 1024L

    data class Repository(
        val url: String,
        val name: String,
        val description: String,
        val pluginLists: List<String>
    )

    data class Extension(
        val name: String,
        val internalName: String,
        val version: Int,
        val apiVersion: Int,
        val url: String,
        val fileHash: String?,
        val description: String,
        val authors: List<String>,
        val language: String?,
        val status: Int
    )

    fun loadRepository(repositoryUrl: String): Repository {
        val canonicalUrl = requireHttps(repositoryUrl)
        val json = JSONObject(readText(canonicalUrl, MAX_REPOSITORY_BYTES))
        val pluginLists = json.optJSONArray("pluginLists") ?: JSONArray()
        val urls = buildList {
            for (index in 0 until pluginLists.length()) {
                val value = pluginLists.optString(index).trim()
                if (value.isNotEmpty()) add(requireHttps(value))
            }
        }.distinct()
        require(urls.isNotEmpty()) { "Repository does not contain any plugin lists." }
        return Repository(
            url = canonicalUrl,
            name = json.optString("name", URL(canonicalUrl).host),
            description = json.optString("description", ""),
            pluginLists = urls
        )
    }

    fun loadExtensions(repository: Repository): List<Extension> {
        return repository.pluginLists.flatMap { listUrl ->
            val array = JSONArray(readText(listUrl, MAX_PLUGIN_LIST_BYTES))
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val url = item.optString("url").trim()
                    val internalName = item.optString("internalName").trim()
                    if (url.isEmpty() || internalName.isEmpty()) continue
                    add(
                        Extension(
                            name = item.optString("name", internalName),
                            internalName = safeInternalName(internalName),
                            version = item.optInt("version", 0),
                            apiVersion = item.optInt("apiVersion", 0),
                            url = requireHttps(url),
                            fileHash = item.optString("fileHash").takeIf { it.isNotBlank() },
                            description = item.optString("description", ""),
                            authors = item.optJSONArray("authors").toStringList(),
                            language = item.optString("language").takeIf { it.isNotBlank() },
                            status = item.optInt("status", 1)
                        )
                    )
                }
            }
        }.distinctBy { it.internalName }
    }

    /**
     * Downloads one .cs3 package into app-private storage.
     * A valid SHA-256 hash is mandatory; no unverified package is installed.
     */
    fun downloadVerified(extension: Extension, pluginDirectory: File): File {
        val expectedHash = parseSha256(extension.fileHash)
            ?: throw IllegalArgumentException("This extension has no valid SHA-256 hash.")
        val downloadUrl = requireHttps(extension.url)
        require(extension.status != 0) { "This extension is disabled by its repository." }

        if (!pluginDirectory.exists() && !pluginDirectory.mkdirs()) {
            throw IllegalStateException("Cannot create the extension storage directory.")
        }
        require(pluginDirectory.isDirectory) { "Extension storage path is not a directory." }

        val destination = File(pluginDirectory, safeInternalName(extension.internalName) + ".cs3")
        val temporary = File(pluginDirectory, destination.name + ".download")
        if (temporary.exists()) temporary.delete()

        try {
            val connection = openConnection(downloadUrl)
            try {
                val declaredLength = connection.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
                require(declaredLength <= MAX_EXTENSION_BYTES) { "Extension package is too large." }
                connection.inputStream.use { input ->
                    temporary.outputStream().use { output ->
                        val digest = MessageDigest.getInstance("SHA-256")
                        val buffer = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= MAX_EXTENSION_BYTES) { "Extension package exceeded the size limit." }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                        }
                        val actualHash = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
                        require(actualHash.equals(expectedHash, ignoreCase = true)) {
                            "Extension SHA-256 verification failed."
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }

            val hashFile = File(pluginDirectory, destination.name + ".sha256")
            val hashTemp = File(pluginDirectory, hashFile.name + ".tmp")
            val packageBackup = File(pluginDirectory, destination.name + ".previous")
            val hashBackup = File(pluginDirectory, hashFile.name + ".previous")
            require(!packageBackup.exists() && !hashBackup.exists()) {
                "A previous extension update is awaiting runtime verification. Restart Ultimate Player before applying another update."
            }
            if (hashTemp.exists()) hashTemp.delete()
            hashTemp.writeText(expectedHash)

            val hadPreviousPackage = destination.exists()
            val hadPreviousHash = hashFile.exists()
            if (hadPreviousPackage && !destination.renameTo(packageBackup)) {
                throw IllegalStateException("Cannot preserve the previous extension package.")
            }
            if (hadPreviousHash && !hashFile.renameTo(hashBackup)) {
                if (hadPreviousPackage) packageBackup.renameTo(destination)
                throw IllegalStateException("Cannot preserve the previous extension verification hash.")
            }

            try {
                if (!temporary.renameTo(destination)) {
                    throw IllegalStateException("Cannot finalize the verified extension package.")
                }
                if (!hashTemp.renameTo(hashFile)) {
                    throw IllegalStateException("Cannot save the verified extension hash.")
                }
            } catch (error: Throwable) {
                destination.delete()
                hashFile.delete()
                if (hadPreviousPackage && !packageBackup.renameTo(destination)) {
                    error.addSuppressed(IllegalStateException("Could not restore the previous extension package."))
                }
                if (hadPreviousHash && !hashBackup.renameTo(hashFile)) {
                    error.addSuppressed(IllegalStateException("Could not restore the previous extension hash."))
                }
                throw error
            }

            // Keep the previous verified package until the new one successfully loads
            // after restart. ExtensionRuntime removes these backups on successful load.
            return destination
        } catch (error: Throwable) {
            temporary.delete()
            File(pluginDirectory, destination.name + ".sha256.tmp").delete()
            throw error
        }
    }

    private fun readText(url: String, maxBytes: Int): String {
        val connection = openConnection(url)
        try {
            val declaredLength = connection.contentLengthLong
            require(declaredLength <= maxBytes.toLong()) { "Repository response is too large." }
            val bytes = connection.inputStream.use { it.readBounded(maxBytes) }
            return bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(url: String): HttpURLConnection {
        val connection = URL(requireHttps(url)).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("Accept", "application/json, application/octet-stream")
        connection.setRequestProperty("User-Agent", "UltimatePlayer-Extensions/1.0")
        connection.connect()
        require(connection.responseCode in 200..299) {
            "Repository request failed with HTTP ${connection.responseCode}."
        }
        require(connection.url.protocol.equals("https", ignoreCase = true)) {
            "Repository redirected to an insecure URL."
        }
        return connection
    }

    private fun requireHttps(value: String): String {
        val url = URL(value.trim())
        require(url.protocol.equals("https", ignoreCase = true)) { "Only HTTPS repository URLs are supported." }
        require(url.host.isNotBlank() && url.userInfo == null) { "Invalid repository URL." }
        return url.toExternalForm()
    }

    private fun parseSha256(value: String?): String? {
        if (value.isNullOrBlank()) return null
        val normalized = value.trim()
            .removePrefix("sha256-")
            .removePrefix("sha256:")
            .lowercase(Locale.ROOT)
        return normalized.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
    }

    private fun safeInternalName(value: String): String {
        val safe = value.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.')
        require(safe.isNotBlank() && safe != "." && safe != "..") { "Invalid extension name." }
        return safe.take(100)
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (index in 0 until length()) {
                optString(index).takeIf { it.isNotBlank() }?.let(::add)
            }
        }
    }

    private fun InputStream.readBounded(maxBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "Repository response exceeded the size limit." }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
}
