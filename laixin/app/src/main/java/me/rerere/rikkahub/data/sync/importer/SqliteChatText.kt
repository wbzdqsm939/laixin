package me.rerere.rikkahub.data.sync.importer

/** SQLite substr(TEXT) counts code points, not UTF-16 units. Never accept a truncated value. */
internal fun readSqliteTextInChunks(
    length: Long, chunkChars: Int = 65_536, readChunk: (offset: Long, size: Int) -> String,
): String {
    checkImport(length in 0L..(16 * MIB), ChatImportIssue.RECORD_SIZE)
    require(chunkChars in 1..65_536)
    val output = StringBuilder(minOf(length, MIB).toInt())
    var offset = 1L
    while (offset <= length) {
        val requested = minOf(chunkChars.toLong(), length - offset + 1).toInt()
        val piece = readChunk(offset, requested)
        val points = piece.codePointCount(0, piece.length)
        check(points in 1..requested)
        output.append(piece)
        offset += points
    }
    return output.toString()
}
