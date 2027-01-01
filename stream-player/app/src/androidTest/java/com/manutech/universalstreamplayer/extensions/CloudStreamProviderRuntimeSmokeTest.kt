package com.manutech.universalstreamplayer.extensions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudStreamProviderRuntimeSmokeTest {
    @Test
    fun officialDailymotionExtensionLoadsSearchesAndResolvesStreams() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repository = ExtensionRepositoryClient.loadRepository(
            "https://raw.githubusercontent.com/recloudstream/extensions/master/repo.json"
        )
        val extension = ExtensionRepositoryClient.loadExtensions(repository)
            .first { it.internalName == "DailymotionProvider" }

        assertTrue("Official Dailymotion extension must publish a SHA-256 hash", !extension.fileHash.isNullOrBlank())

        val packageFile = ExtensionRepositoryClient.downloadVerified(
            extension,
            File(context.filesDir, "extensions")
        )
        val loaded = ExtensionRuntime.load(context, packageFile, extension.fileHash.orEmpty())

        assertTrue("Extension must register its Dailymotion provider", loaded.displayName.isNotBlank())
        assertTrue(
            "Dailymotion provider must appear in the runtime registry",
            ExtensionRuntime.providerNames().any { it.equals("Dailymotion", ignoreCase = true) }
        )

        val results = runBlocking {
            ExtensionRuntime.search("Dailymotion", "Big Buck Bunny")
        }
        assertFalse("Dailymotion search should return at least one result", results.isEmpty())

        val streams = runBlocking {
            ExtensionRuntime.resolve("Dailymotion", results.first().url)
        }
        assertFalse("Dailymotion extractor should resolve at least one playable stream", streams.isEmpty())
        assertTrue("Resolved stream URLs must be HTTP(S)", streams.all {
            it.url.startsWith("https://", true) || it.url.startsWith("http://", true)
        })
    }

    @Test
    fun cloudStreamAppGlobalsCompatibilitySurfaceIsPresent() {
        val globals = Class.forName("com.lagradost.cloudstream3.ui.settings.Globals")
        val instance = globals.getField("INSTANCE").get(null)
        assertTrue("Globals.isLayout(Int) must be available", globals.methods.any {
            it.name == "isLayout" && it.parameterTypes.contentEquals(arrayOf(Int::class.javaPrimitiveType!!))
        })
        assertTrue("Globals.isLandscape() must be available", globals.methods.any {
            it.name == "isLandscape" && it.parameterCount == 0
        })
        val isLayout = globals.getMethod("isLayout", Int::class.javaPrimitiveType)
        assertFalse("Official CloudStream starts with an invalid layout until updateTv()", isLayout.invoke(instance, 1) as Boolean)
        val updateTv = globals.getMethod("updateTv", Context::class.java)
        updateTv.invoke(instance, ApplicationProvider.getApplicationContext<Context>())
        val phone = isLayout.invoke(instance, 1) as Boolean
        val tv = isLayout.invoke(instance, 2) as Boolean
        assertTrue("updateTv(Context) must select exactly one device layout", phone.xor(tv))
        assertTrue("Globals.isLandscape() must execute", globals.getMethod("isLandscape").invoke(instance) is Boolean)
    }
}
