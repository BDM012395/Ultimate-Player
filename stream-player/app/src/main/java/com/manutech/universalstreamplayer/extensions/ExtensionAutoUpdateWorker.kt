package com.manutech.universalstreamplayer.extensions

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * Quiet, Wi-Fi-only repository refresh. Verified packages are staged in the app's
 * private extension directory; ExtensionRuntime activates them on the next app start.
 */
class ExtensionAutoUpdateWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): Result {
        val urls = applicationContext
            .getSharedPreferences("extension_repositories", Context.MODE_PRIVATE)
            .getStringSet("urls", emptySet())
            .orEmpty()
        if (urls.isEmpty()) return Result.success()

        val directory = File(applicationContext.filesDir, "extensions")
        var hadTransientFailure = false
        urls.forEach { repositoryUrl ->
            try {
                val repository = ExtensionRepositoryClient.loadRepository(repositoryUrl)
                val extensions = ExtensionRepositoryClient.loadExtensions(repository)
                extensions.filter { it.status != 0 && it.apiVersion == 1 }.forEach { extension ->
                    try {
                        val installedFile = File(directory, extension.internalName + ".cs3")
                        val installedVersion = if (installedFile.isFile) {
                            ZipFile(installedFile).use { zip ->
                                val manifest = zip.getEntry("manifest.json")
                                    ?: throw IllegalStateException("Installed extension manifest is missing.")
                                zip.getInputStream(manifest).bufferedReader(Charsets.UTF_8).use {
                                    JSONObject(it.readText()).optInt("version", 0)
                                }
                            }
                        } else {
                            -1
                        }
                        if (extension.version > installedVersion) {
                            // downloadVerified enforces HTTPS, size bounds, SHA-256 integrity,
                            // atomic replacement and last-known-good rollback preservation.
                            ExtensionRepositoryClient.downloadVerified(extension, directory)
                        }
                    } catch (_: IllegalArgumentException) {
                        // Missing/invalid checksums are not trusted; do not weaken integrity.
                        hadTransientFailure = true
                    } catch (_: Throwable) {
                        hadTransientFailure = true
                    }
                }
            } catch (_: Throwable) {
                hadTransientFailure = true
            }
        }
        return if (hadTransientFailure) Result.retry() else Result.success()
    }

    companion object {
        const val WORK_NAME = "ultimate-player-extension-auto-update"
    }
}
