package io.github.brnzhg.simplescores

import android.app.Application
import io.github.brnzhg.simplescores.data.Library
import io.github.brnzhg.simplescores.data.LibraryStore
import io.github.brnzhg.simplescores.data.SettingsStore
import io.github.brnzhg.simplescores.pdf.PdfDocument
import io.github.brnzhg.simplescores.pdf.Thumbnails
import io.github.brnzhg.simplescores.sync.SyncManager
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    /** For work that must outlive a screen, such as saving markings. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var library: Library private set
    lateinit var settings: SettingsStore private set
    lateinit var thumbnails: Thumbnails private set
    lateinit var sync: SyncManager private set

    override fun onCreate() {
        super.onCreate()
        library = Library(LibraryStore(File(filesDir, "library")), PdfDocument::countPages)
        settings = SettingsStore(this)
        thumbnails = Thumbnails(File(cacheDir, "thumbnails"), library)
        sync = SyncManager(this)
        scope.launch {
            library.load()
            sync.watchForChanges()
        }
    }
}
