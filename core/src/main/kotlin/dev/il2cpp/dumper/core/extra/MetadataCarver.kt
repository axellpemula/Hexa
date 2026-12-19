package dev.il2cpp.dumper.core.extra

import dev.il2cpp.dumper.core.il2cpp.Il2CppGlobalMetadataHeader
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Finds a clean `global-metadata.dat` image inside a much larger file — typically a process
 * memory dump in which the game has already decrypted metadata into RAM.
 *
 * Two passes: a cheap streaming search for the AF1BB1FA magic (overlap-safe across chunk
 * boundaries), then per candidate a fresh stream that checks the header layout, bounds the
 * declared size, and finally re-parses the whole candidate with [MetadataDoctor.parses].
 * Random magic occurrences in noise are therefore never reported. Memory stays bounded by
 * one candidate at a time (real metadata is well under ~128 MB).
 */
object MetadataCarver {
    private val MAGIC = byteArrayOf(0xAF.toByte(), 0x1B, 0xB1.toByte(), 0xFA.toByte())
    private const val MAX_CANDIDATE = 128L * 1024 * 1024
    private const val DEFAULT_CHUNK = 16 * 1024 * 1024

    /** A validated metadata image found at [offset] of the scanned file. */
    data class Hit(val offset: Long, val size: Int, val version: Int)

    /**
     * Scans the file opened by [open] for embedded metadata images.
     *
     * @param totalSize full file size for progress reporting; −1 when unknown.
     * @param chunkSize streaming buffer size (tests lower it to exercise boundaries).
     * @param progress called with the number of bytes scanned so far.
     * @param cancelled checked between chunks; scanning stops early when it returns true.
     */
    fun scan(
        open: () -> InputStream?,
        totalSize: Long = -1L,
        chunkSize: Int = DEFAULT_CHUNK,
        maxHits: Int = 4,
        maxCandidates: Int = 64,
        progress: (Long) -> Unit = {},
        cancelled: () -> Boolean = { false },
    ): List<Hit> {
        // Pass 1: stream for the magic. carry keeps the last 3 bytes so a magic that
        // straddles a chunk boundary is seen whole in the next window (a4-byte magic
        // cannot fit entirely inside the3-byte carry, so nothing is counted twice).
        val candidates = ArrayList<Long>()
        run {
            val input = open() ?: return emptyList()
            input.use {
                val buf = ByteArray(chunkSize)
                var carry = ByteArray(0)
                var prevEnd = 0L
                while (candidates.size < maxCandidates && !cancelled()) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    val window = if (carry.isEmpty()) buf.copyOf(n) else carry + buf.copyOf(n)
                    val windowStart = prevEnd - carry.size
                    var i = 0
                    while (i + 4 <= window.size) {
                        if (window[i] == MAGIC[0] && window[i + 1] == MAGIC[1] &&
                            window[i + 2] == MAGIC[2] && window[i + 3] == MAGIC[3]
                        ) {
                            candidates.add(windowStart + i)
                        }
                        i++
                    }
                    carry = if (window.size >= 3) window.copyOfRange(window.size - 3, window.size) else window
                    prevEnd = windowStart + window.size
                    progress(prevEnd)
                }
            }
        }
        if (candidates.isEmpty() || cancelled()) return emptyList()

        // Pass 2: validate each candidate from a fresh stream.
        val hits = ArrayList<Hit>(minOf(candidates.size, maxHits))
        for (offset in candidates) {
            if (hits.size >= maxHits || cancelled()) break
            val input = open() ?: break
            input.use {
                skipFully(input, offset)
                val remaining = if (totalSize >= 0) totalSize - offset else Long.MAX_VALUE
                val probeLen = minOf(1024L, if (remaining == Long.MAX_VALUE) 1024L else remaining).toInt()
                if (probeLen < 8) return@use
                val probe = ByteArray(probeLen)
                var got = 0
                while (got < probe.size) {
                    val n = input.read(probe, got, probe.size - got)
                    if (n < 0) break
                    got += n
                }
                if (got < 8) return@use
                if (!probe.copyOfRange(0, 4).contentEquals(MAGIC)) return@use
                val version = ByteBuffer.wrap(probe).order(ByteOrder.LITTLE_ENDIAN).getInt(4)
                if (!isSupportedMetadataVersion(version)) return@use
                val headerSize = Il2CppGlobalMetadataHeader.size(version.toDouble())
                if (got < headerSize + 8) return@use
                val buf = ByteBuffer.wrap(probe, 0, got).order(ByteOrder.LITTLE_ENDIAN)
                if (MetadataDoctor.layoutScore(buf, version.toDouble(), remaining) < 0.9) return@use
                val dataSize = MetadataTools.dataSize(buf, version.toDouble())
                if (dataSize < headerSize || dataSize > MAX_CANDIDATE || dataSize > remaining) return@use
                // Read the whole candidate and insist it actually parses.
                val full = ByteArray(dataSize.toInt())
                val head = minOf(got, full.size)
                System.arraycopy(probe, 0, full, 0, head)
                if (head < full.size && !readFullyRange(input, full, head)) return@use
                if (MetadataDoctor.parses(full)) hits.add(Hit(offset, full.size, version))
            }
        }
        return hits
    }

    /** Copies [hit]'s bytes out of the file opened by [open] into [out], streaming. */
    fun carveTo(open: () -> InputStream?, hit: Hit, out: OutputStream) {
        val input = open() ?: throw EOFException("Couldn't reopen the source file.")
        input.use {
            skipFully(input, hit.offset)
            val buf = ByteArray(256 * 1024)
            var left = hit.size
            while (left > 0) {
                val n = input.read(buf, 0, minOf(buf.size, left))
                if (n < 0) throw EOFException("Source ended before the metadata image did.")
                out.write(buf, 0, n)
                left -= n
            }
        }
    }

    /** Skips exactly [n] bytes; [InputStream.skip] may legally skip fewer. */
    internal fun skipFully(input: InputStream, n: Long) {
        var left = n
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped > 0) {
                left -= skipped
            } else {
                if (input.read() < 0) throw EOFException("Unexpected end of stream while skipping.")
                left--
            }
        }
    }

    /** Fills dst[from..] until full; false when the stream ends early. */
    private fun readFullyRange(input: InputStream, dst: ByteArray, from: Int): Boolean {
        var got = from
        while (got < dst.size) {
            val n = input.read(dst, got, dst.size - got)
            if (n < 0) return false
            got += n
        }
        return true
    }
}
