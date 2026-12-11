package org.schabi.newpipe

import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.facebook.stetho.Stetho
import com.facebook.stetho.okhttp3.StethoInterceptor
import leakcanary.LeakCanary
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.local.history.IncognitoMode

class DebugApp : App() {
    private var privateHeap = false
    private val heapPreferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { preferences, key ->
        if (key == null || key == IncognitoMode.KEY || key == getString(R.string.allow_heap_dumping_key)) {
            updateHeapDumping(preferences)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (isIsolatedRuntime()) return
        initStetho()

        val preferences = PreferenceManager.getDefaultSharedPreferences(this)
        preferences.registerOnSharedPreferenceChangeListener(heapPreferenceListener)
        updateHeapDumping(preferences)
    }

    private fun updateHeapDumping(preferences: SharedPreferences) {
        // A heap can still contain data from an earlier private session after it ends.
        privateHeap = privateHeap || IncognitoMode.isEnabled(preferences)
        LeakCanary.config = LeakCanary.config.copy(
            dumpHeap = !privateHeap && preferences.getBoolean(getString(R.string.allow_heap_dumping_key), true)
        )
    }

    override fun getDownloader(): Downloader {
        val downloader = DownloaderImpl.init(
            OkHttpClient.Builder()
                .addNetworkInterceptor(StethoInterceptor())
        )
        setCookiesToDownloader(downloader)
        return downloader
    }

    private fun initStetho() {
        // Create an InitializerBuilder
        val initializerBuilder = Stetho.newInitializerBuilder(this)

        // Enable Chrome DevTools
        initializerBuilder.enableWebKitInspector(Stetho.defaultInspectorModulesProvider(this))

        // Enable command line interface
        initializerBuilder.enableDumpapp(
            Stetho.defaultDumperPluginsProvider(applicationContext)
        )

        // Use the InitializerBuilder to generate an Initializer
        val initializer = initializerBuilder.build()

        // Initialize Stetho with the Initializer
        Stetho.initialize(initializer)
    }

    override fun isDisposedRxExceptionsReported(): Boolean {
        return PreferenceManager.getDefaultSharedPreferences(this)
            .getBoolean(getString(R.string.allow_disposed_exceptions_key), false)
    }
}
