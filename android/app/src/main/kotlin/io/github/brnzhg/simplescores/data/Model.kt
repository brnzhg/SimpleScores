package io.github.brnzhg.simplescores.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * These classes are the on-disk (and later, Google Drive) format, shared with the web app.
 * docs/format.md describes it; change the two together.
 */

const val FORMAT_VERSION = 1

@Serializable
data class Piece(
    val format: Int = FORMAT_VERSION,
    val id: String,
    val title: String,
    val composer: String = "",
    val tags: List<String> = emptyList(),
    val pdf: PdfRef,
    /** Part of the PDF this piece covers; null means all of it. */
    val pages: PageRange? = null,
    val cropMargins: Boolean = false,
    val bookmarks: List<Bookmark> = emptyList(),
    val createdAt: Long,
    val updatedAt: Long,
    /** Set while the piece is in the trash. */
    val deletedAt: Long? = null,
    /** Permanently deleted. The record stays so that a device that was offline can't restore it. */
    val purged: Boolean = false,
) {
    val range: PageRange get() = pages ?: PageRange(0, pdf.pageCount - 1)
}

@Serializable
data class PdfRef(val sha256: String, val pageCount: Int)

/** A movement, exercise or other place to jump to. */
@Serializable
data class Bookmark(
    val id: String,
    /** Zero-based page index in the PDF. */
    val page: Int,
    val title: String,
    /** Belongs under the nearest earlier bookmark that isn't a sub-item. */
    val sub: Boolean = false,
)

/** Zero-based and inclusive. */
@Serializable
data class PageRange(val first: Int, val last: Int)

@Serializable
data class MarkingSet(
    val format: Int = FORMAT_VERSION,
    val id: String,
    val pieceId: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
    /** Keyed by zero-based page index in the PDF, not in the piece's page range. */
    val pages: Map<Int, List<InkStroke>> = emptyMap(),
)

/** The tags that come first everywhere, in the order they were put in. One file for the whole library. */
@Serializable
data class PinnedTags(
    val format: Int = FORMAT_VERSION,
    val pinned: List<String> = emptyList(),
    val updatedAt: Long,
)

@Serializable
enum class InkTool {
    @SerialName("pen") Pen,
    @SerialName("highlighter") Highlighter,
}

/**
 * Lengths are fractions of the page's width (vertically too), so markings fit any screen.
 * [points] is flat: x, y, pressure (0..1), milliseconds since the stroke began, and so on.
 */
@Serializable
data class InkStroke(
    val id: String,
    val tool: InkTool,
    /** "#rrggbb" */
    val color: String,
    val width: Float,
    val points: List<Float>,
) {
    val pointCount: Int get() = points.size / POINT_SIZE
    fun x(i: Int) = points[i * POINT_SIZE]
    fun y(i: Int) = points[i * POINT_SIZE + 1]
    fun pressure(i: Int) = points[i * POINT_SIZE + 2]
    fun millis(i: Int) = points[i * POINT_SIZE + 3].toLong()

    companion object {
        const val POINT_SIZE = 4
    }
}

val FormatJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}
