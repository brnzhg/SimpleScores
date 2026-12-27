package io.github.brnzhg.simplescores.sync

import io.github.brnzhg.simplescores.data.FORMAT_VERSION
import io.github.brnzhg.simplescores.data.FormatJson
import io.github.brnzhg.simplescores.data.Library
import io.github.brnzhg.simplescores.data.LibraryStore
import io.github.brnzhg.simplescores.data.MarkingSet
import io.github.brnzhg.simplescores.data.Piece
import io.github.brnzhg.simplescores.data.PinnedTags
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** The files in the cloud, addressed by the same paths as [LibraryStore]. */
interface Remote {
    data class Entry(val id: String, val path: String, val md5: String)

    /** Oldest first. */
    suspend fun list(): List<Entry>
    suspend fun md5(id: String): String?
    suspend fun <T> download(id: String, read: (InputStream) -> T): T
    /** [name] is what people see when browsing their Drive. */
    suspend fun create(path: String, name: String, content: Content)
    suspend fun update(id: String, bytes: ByteArray)
    suspend fun trash(id: String)

    sealed interface Content {
        class Bytes(val bytes: ByteArray) : Content
        class Pdf(val file: File) : Content
    }
}

/** A path sync will touch. Anything else found in the cloud is ignored, however it got there. */
sealed interface SyncPath {
    data class PieceFile(val id: String) : SyncPath
    data class MarkingsFile(val pieceId: String, val id: String) : SyncPath
    data class Pdf(val sha256: String) : SyncPath
    data object Tags : SyncPath

    companion object {
        private const val UUID = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"
        private val piece = Regex("pieces/($UUID)/piece\\.json")
        private val markings = Regex("pieces/($UUID)/markings/($UUID)\\.json")
        private val pdf = Regex("pdfs/([0-9a-f]{64})\\.pdf")

        fun parse(path: String): SyncPath? =
            piece.matchEntire(path)?.let { PieceFile(it.groupValues[1]) }
                ?: markings.matchEntire(path)?.let { MarkingsFile(it.groupValues[1], it.groupValues[2]) }
                ?: pdf.matchEntire(path)?.let { Pdf(it.groupValues[1]) }
                ?: Tags.takeIf { path == "tags.json" }
    }
}

/**
 * Brings the library and the cloud into step.
 *
 * [baseFile] remembers each file's hash as of the last sync. A side whose hash still matches hasn't
 * changed, so the other side's version is copied over. When both have changed, pieces and pinned tags
 * go to the later edit, and for markings both versions are kept. A file that is merely missing is put back: only an
 * explicit deletion inside the file counts as one.
 */
class SyncEngine(
    private val library: Library,
    private val remote: Remote,
    private val baseFile: File,
    private val deviceName: String,
) {
    data class Result(val skipped: Int)

    private val base = ConcurrentHashMap<String, String>()
    private val replacedMarkings: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile private var pdfsArrived = false
    /** Files left for next time, because they were changing while we looked or need a newer app. */
    private val skipped: MutableSet<String> = ConcurrentHashMap.newKeySet()

    suspend fun run(): Result {
        baseFile.parentFile!!.mkdirs()
        loadBase()
        try {
            val files = remote.list().filter { SyncPath.parse(it.path) != null }.distinctBy { it.path }.associateBy { it.path }
            val local = library.withStore { it.jsonPaths() }
            val json = (local + files.keys).distinct().filter { SyncPath.parse(it).let { p -> p != null && p !is SyncPath.Pdf } }
            json.filter { SyncPath.parse(it) == SyncPath.Tags }.forEach { syncJson(it, files[it]) }
            val pieces = json.filter { SyncPath.parse(it) is SyncPath.PieceFile }
            val markings = json.filter { SyncPath.parse(it) is SyncPath.MarkingsFile }
            val (known, new) = pieces.partition { it in files }
            each(known, FILES_AT_ONCE) { syncJson(it, files[it]) }
            // PDFs go up before the new pieces that need them, but after we've heard which pieces are gone.
            val hashes = library.withStore { s -> neededPdfs(s).filter { s.pdfFile(it).exists() } }
            each(hashes.filter { pdfPath(it) !in files }, PDFS_AT_ONCE) { uploadPdf(it) }
            each(new, FILES_AT_ONCE) { syncJson(it, null) }

            val purged = library.withStore { s -> s.loadPieces().items.filter { it.purged } }
            val purgedIds = purged.map { it.id }.toSet()
            val (dead, live) = markings.partition { (SyncPath.parse(it) as SyncPath.MarkingsFile).pieceId in purgedIds }
            each(dead, FILES_AT_ONCE) { path -> files[path]?.let { remote.trash(it.id) }; base -= path }
            each(live, FILES_AT_ONCE) { syncJson(it, files[it]) }

            syncPdfs(files, purged)
        } finally {
            saveBase()
            library.onSynced(replacedMarkings.toSet(), pdfsArrived)
        }
        return Result(skipped.size)
    }

    private suspend fun syncPdfs(files: Map<String, Remote.Entry>, purged: List<Piece>) {
        val missing = library.withStore { s -> neededPdfs(s).filterNot { s.pdfFile(it).exists() } }
        each(missing, PDFS_AT_ONCE) { sha ->
            val entry = files[pdfPath(sha)] ?: return@each
            val temp = File.createTempFile("download", ".pdf", baseFile.parentFile)
            try {
                remote.download(entry.id) { input -> temp.outputStream().use { input.copyTo(it) } }
                // Stored under the hash of what actually arrived, so a wrong file can't pose as this one.
                val stored = library.withStore { s -> temp.inputStream().use(s::addPdf).also { if (it != sha && it !in neededPdfs(s)) s.deletePdf(it) } }
                if (stored == sha) pdfsArrived = true else skipped += entry.path
            } finally {
                temp.delete()
            }
        }
        val unused = library.withStore { s ->
            // A piece we can't read might still need its PDF.
            if (s.loadPieces().unreadable.isNotEmpty()) emptySet()
            else (purged.map { it.pdf.sha256 }.toSet() - neededPdfs(s)).onEach(s::deletePdf)
        }
        for (sha in unused) files[pdfPath(sha)]?.let { remote.trash(it.id) }
    }

    private suspend fun uploadPdf(sha: String) {
        val (file, title) = library.withStore { s ->
            s.pdfFile(sha) to s.loadPieces().items.first { it.pdf.sha256 == sha && !it.purged }.title
        }
        remote.create(pdfPath(sha), "$title.pdf", Remote.Content.Pdf(file))
    }

    private suspend fun syncJson(path: String, entry: Remote.Entry?) {
        val bytes = library.withStore { it.read(path) }
        val local = bytes?.let(::md5)
        val known = base[path]
        when {
            entry != null && local == entry.md5 -> base[path] = entry.md5
            bytes == null -> entry?.let { copyDown(path, it, expected = null) }
            entry == null -> copyUp(path, bytes, null)
            local == known -> copyDown(path, entry, expected = local)
            entry.md5 == known -> copyUp(path, bytes, entry)
            else -> resolve(path, bytes, entry)
        }
    }

    private suspend fun copyUp(path: String, bytes: ByteArray, entry: Remote.Entry?) {
        // Never spread a damaged file, or one we don't fully understand.
        val document = parse(path, bytes)
        if (document == null) {
            skipped += path
            return
        }
        if (entry == null) {
            remote.create(path, visibleName(document), Remote.Content.Bytes(bytes))
        } else {
            if (remote.md5(entry.id) != entry.md5) {
                skipped += path
                return
            }
            remote.update(entry.id, bytes)
        }
        base[path] = md5(bytes)
    }

    private suspend fun copyDown(path: String, entry: Remote.Entry, expected: String?) =
        apply(path, remote.download(entry.id) { it.readBytes() }, expected)

    /** Writes a file from the cloud, unless ours has changed since we looked. */
    private suspend fun apply(path: String, bytes: ByteArray, expected: String?) {
        val document = parse(path, bytes)
        val written = document != null && library.withStore { store ->
            val unchanged = store.read(path)?.let(::md5) == expected
            if (!unchanged || document is MarkingSet && library.isHeld(document.id)) return@withStore false
            store.write(path, bytes)
            if (document is Piece && document.purged) store.deleteMarkings(document.id)
            true
        }
        if (!written) {
            skipped += path
            return
        }
        base[path] = md5(bytes)
        if (document is MarkingSet) replacedMarkings += document.pieceId
    }

    private suspend fun resolve(path: String, ourBytes: ByteArray, entry: Remote.Entry) {
        val theirBytes = remote.download(entry.id) { it.readBytes() }
        val ours = parse(path, ourBytes)
        val theirs = parse(path, theirBytes)
        val takeTheirs = when {
            theirs == null -> null
            ours is Piece && theirs is Piece ->
                if (ours.purged != theirs.purged) theirs.purged else theirs.updatedAt >= ours.updatedAt
            ours is PinnedTags && theirs is PinnedTags -> theirs.updatedAt >= ours.updatedAt
            ours is MarkingSet && theirs is MarkingSet -> when {
                // Strokes beat a deletion.
                (ours.deletedAt == null) != (theirs.deletedAt == null) -> theirs.deletedAt == null
                ours.deletedAt != null || ours.pages == theirs.pages -> theirs.updatedAt >= ours.updatedAt
                else -> {
                    if (library.isHeld(ours.id)) null else {
                        keepAsCopy(ours)
                        true
                    }
                }
            }
            else -> null
        }
        when (takeTheirs) {
            true -> apply(path, theirBytes, md5(ourBytes))
            false -> copyUp(path, ourBytes, entry)
            null -> skipped += path
        }
    }

    private suspend fun keepAsCopy(set: MarkingSet) {
        val copy = set.copy(id = Library.newId(), name = "${set.name} ($deviceName)")
        val path = "pieces/${copy.pieceId}/markings/${copy.id}.json"
        val bytes = library.withStore { it.saveMarkings(copy); it.read(path)!! }
        replacedMarkings += copy.pieceId
        copyUp(path, bytes, null)
    }

    /** The document at [path], or null if it's damaged, from a newer version or not what the path says. */
    private fun parse(path: String, bytes: ByteArray): Any? = runCatching {
        val text = bytes.decodeToString()
        when (val p = SyncPath.parse(path)) {
            is SyncPath.PieceFile -> FormatJson.decodeFromString(Piece.serializer(), text)
                .takeIf { it.id == p.id && it.format <= FORMAT_VERSION && SyncPath.parse(pdfPath(it.pdf.sha256)) != null }
            is SyncPath.MarkingsFile -> FormatJson.decodeFromString(MarkingSet.serializer(), text)
                .takeIf { it.id == p.id && it.pieceId == p.pieceId && it.format <= FORMAT_VERSION }
            SyncPath.Tags -> FormatJson.decodeFromString(PinnedTags.serializer(), text).takeIf { it.format <= FORMAT_VERSION }
            else -> null
        }
    }.getOrNull()

    private suspend fun visibleName(document: Any): String = when (document) {
        is Piece -> "${document.title} - details.json"
        is MarkingSet -> {
            val title = library.withStore { s -> s.loadPieces().items.firstOrNull { it.id == document.pieceId }?.title }
            "${title ?: "Score"} - ${document.name}.json"
        }
        is PinnedTags -> "Pinned tags.json"
        else -> "file.json"
    }

    private fun neededPdfs(store: LibraryStore): Set<String> =
        store.loadPieces().items.filterNot { it.purged }.map { it.pdf.sha256 }.toSet()

    private fun pdfPath(sha: String) = "pdfs/$sha.pdf"

    private suspend fun <T> each(items: Collection<T>, atOnce: Int, action: suspend (T) -> Unit) = coroutineScope {
        val permits = Semaphore(atOnce)
        items.map { async { permits.withPermit { action(it) } } }.awaitAll()
    }

    private fun loadBase() {
        if (baseFile.exists()) runCatching { base += FormatJson.decodeFromString(baseSerializer, baseFile.readText()) }
    }

    private fun saveBase() {
        val temp = File(baseFile.path + ".tmp")
        temp.writeText(FormatJson.encodeToString(baseSerializer, base.toSortedMap()))
        if (!temp.renameTo(baseFile)) throw IOException("Couldn't save the sync state")
    }

    companion object {
        private const val FILES_AT_ONCE = 6
        private const val PDFS_AT_ONCE = 2
        private val baseSerializer = MapSerializer(String.serializer(), String.serializer())

        fun md5(bytes: ByteArray): String =
            MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
