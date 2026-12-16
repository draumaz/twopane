package io.github.draumaz.twopane

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import io.github.draumaz.twopane.data.Library
import io.github.draumaz.twopane.data.SettingsStore

class TwoPaneApp : Application() {
    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(this)
    }

    val library by lazy { Library(this) }
    val settings by lazy { SettingsStore(this) }
}
