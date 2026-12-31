package com.techguru.omniboot.engine

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/** Expands an Android sparse image (simg) to the raw image while it is read. */
class SparseInputStream(private val src: InputStream) : InputStream() {
    private val blockSize: Int
    private val chunkHdr: Int
    private var chunksLeft: Int
    private var kind = 0
    private var left = 0L // raw bytes left in the current chunk
    private val fill = ByteArray(4)
    private var fillPos = 0

    init {
        val h = readFully(28)
        if (le32(h, 0) != MAGIC) throw IOException("not a sparse image")
        val fileHdr = le16(h, 8)
        chunkHdr = le16(h, 10)
        blockSize = le32(h, 12)
        chunksLeft = le32(h, 20)
        if (fileHdr < 28 || chunkHdr < 12 || blockSize <= 0 || blockSize % 4 != 0) throw IOException("bad sparse header")
        skipFully((fileHdr - 28).toLong())
    }

    private fun next(): Boolean {
        while (left == 0L) {
            if (chunksLeft-- <= 0) return false
            val h = readFully(12)
            skipFully((chunkHdr - 12).toLong())
            kind = le16(h, 0)
            val blocks = le32(h, 4).toLong() and 0xffffffffL
            val body = (le32(h, 8).toLong() and 0xffffffffL) - chunkHdr
            left = blocks * blockSize
            when (kind) {
                RAW -> if (body != left) throw IOException("bad raw chunk")
                FILL -> { readFully(4).copyInto(fill); fillPos = 0 }
                SKIP -> Unit
                CRC -> { skipFully(body); left = 0 }
                else -> throw IOException("unknown chunk type 0x${kind.toString(16)}")
            }
        }
        return true
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!next()) return -1
        val want = minOf(len.toLong(), left).toInt()
        val n = when (kind) {
            RAW -> src.read(b, off, want).also { if (it < 0) throw EOFException("sparse image is cut short") }
            FILL -> { for (i in 0 until want) b[off + i] = fill[fillPos++ and 3]; fillPos = fillPos and 3; want }
            else -> { b.fill(0, off, off + want); want }
        }
        left -= n
        return n
    }

    override fun read(): Int {
        val one = ByteArray(1)
        while (true) when (read(one, 0, 1)) { -1 -> return -1; 1 -> return one[0].toInt() and 0xff }
    }

    override fun close() = src.close()

    private fun readFully(n: Int): ByteArray {
        val out = ByteArray(n)
        var at = 0
        while (at < n) {
            val r = src.read(out, at, n - at)
            if (r < 0) throw EOFException("sparse image is cut short")
            at += r
        }
        return out
    }

    private fun skipFully(n: Long) {
        var todo = n
        while (todo > 0) todo -= readFully(minOf(todo, 4096L).toInt()).size
    }

    companion object {
        const val MAGIC = 0xED26FF3A.toInt()
        private const val RAW = 0xCAC1
        private const val FILL = 0xCAC2
        private const val SKIP = 0xCAC3
        private const val CRC = 0xCAC4
        fun le16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
        fun le32(b: ByteArray, o: Int) = le16(b, o) or (le16(b, o + 2) shl 16)
    }
}
