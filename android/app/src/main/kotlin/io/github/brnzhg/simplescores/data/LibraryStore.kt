package io.github.brnzhg.simplescores.data

import java.io.File
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.serialization.KSerializer

/**
 * Plain files, laid out as they will be on Google Drive:
 *
 *     pdfs/<sha256>.pdf
 *     pieces/<piece id>/piece.json
 *     pieces/<piece id>/markings/<set id>.json
 *     tags.json
 *
 * Does blocking IO and isn't thread-safe; [Library] takes care of both.
 */
class LibraryStore(private val root: File) {
    private val pdfs = File(root, "pdfs")
    private val pieces = File(root, "pieces")
    private val tagsFile = File(root, "tags.json")

    data class Loaded<T>(val items: List<T>, val unreadable: List<File>)

    fun loadPieces(): Loaded<Piece> =
        load(pieces.listFiles().orEmpty().map { File(it, "piece.json") }.filter { it.exists() }, Piece.serializer()) { it.format }

    fun savePiece(piece: Piece) =
        writeAtomically(File(pieceDir(piece.id), "piece.json"), FormatJson.encodeToString(Piece.serializer(), piece))

    fun loadMarkings(pieceId: String): Loaded<MarkingSet> =
        load(markingsDir(pieceId).listFiles { f -> f.extension == "json" }.orEmpty().toList(), MarkingSet.serializer()) { it.format }

    fun saveMarkings(set: MarkingSet) =
        writeAtomically(File(markingsDir(set.pieceId), "${set.id}.json"), FormatJson.encodeToString(MarkingSet.serializer(), set))

    fun deleteMarkings(pieceId: String) {
        markingsDir(pieceId).deleteRecursively()
    }

    fun loadPinnedTags(): Loaded<PinnedTags> =
        load(listOf(tagsFile).filter { it.exists() }, PinnedTags.serializer()) { it.format }

    fun savePinnedTags(tags: PinnedTags) = writeAtomically(tagsFile, FormatJson.encodeToString(PinnedTags.serializer(), tags))

    fun pdfFile(sha256: String) = File(pdfs, "$sha256.pdf")

    /** Copies a PDF in and returns its hash. Identical files are stored once. */
    fun addPdf(input: InputStream): String {
        pdfs.mkdirs()
        val temp = File.createTempFile("import", ".tmp", pdfs)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            temp.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            val target = pdfFile(sha)
            if (!target.exists()) move(temp, target)
            return sha
        } finally {
            temp.delete()
        }
    }

    fun deletePdf(sha256: String) {
        pdfFile(sha256).delete()
    }

    // Used by sync, which copies whole files by path

    /** Paths of every file but the PDFs. */
    fun jsonPaths(): List<String> = (pieces.walkTopDown() + tagsFile).filter { it.isFile && it.extension == "json" }
        .map { it.relativeTo(root).invariantSeparatorsPath }.toList()

    fun read(path: String): ByteArray? = File(root, path).takeIf { it.isFile }?.readBytes()

    fun write(path: String, bytes: ByteArray) = writeAtomically(File(root, path), bytes)

    private fun pieceDir(id: String) = File(pieces, id)
    private fun markingsDir(pieceId: String) = File(pieceDir(pieceId), "markings")

    private fun <T> load(files: List<File>, serializer: KSerializer<T>, format: (T) -> Int): Loaded<T> {
        val items = mutableListOf<T>()
        val unreadable = mutableListOf<File>()
        for (file in files) {
            // A damaged file, or one from a newer version of the app, is left alone and reported.
            val item = runCatching { FormatJson.decodeFromString(serializer, file.readText()) }.getOrNull()
            if (item != null && format(item) <= FORMAT_VERSION) items += item else unreadable += file
        }
        return Loaded(items, unreadable)
    }

    private fun writeAtomically(target: File, text: String) = writeAtomically(target, text.toByteArray())

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val dir = target.parentFile!!
        dir.mkdirs()
        val temp = File.createTempFile(target.name, ".tmp", dir)
        try {
            temp.outputStream().use {
                it.write(bytes)
                it.fd.sync()
            }
            move(temp, target)
        } finally {
            temp.delete()
        }
    }

    private fun move(from: File, to: File) {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
