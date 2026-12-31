package com.techguru.omniboot.engine

import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipFile

enum class RomProblem { FULL_FIRMWARE, NO_IMAGE_IN_ZIP, NOT_A_SYSTEM_IMAGE, SPLIT_IMAGES, NEEDS_FILE, NO_SPACE, SERVER_PAGE, HTTP }

class RomException(val problem: RomProblem, detail: String = "") : Exception(detail.ifEmpty { problem.name })

/** What one pass over the unpacked image told us. */
data class RomFacts(val rawBytes: Long, val fs: String, val sdk: Int?, val release: String?, val fingerprint: String?)

/** Turns any ROM download (.img, .gz, .xz, sparse, or a zip of those) into the raw system image. */
object RomImage {
    private const val PEEK = 2048

    /** [open] a non-zip source, or pass a [zip] on disk (zip needs random access). */
    fun rawStream(source: InputStream): InputStream {
        var s = source.buffered(1 shl 16)
        repeat(4) {
            val h = peek(s)
            s = when {
                h.starts(0x1f, 0x8b) -> GZIPInputStream(s, 1 shl 16).buffered(1 shl 16)
                h.starts(0xfd, 0x37, 0x7a, 0x58, 0x5a, 0x00) -> XZInputStream(s).buffered(1 shl 16)
                h.starts(0x3a, 0xff, 0x26, 0xed) -> SparseInputStream(s).buffered(1 shl 16)
                h.starts(0x50, 0x4b, 0x03, 0x04) -> throw RomException(RomProblem.NEEDS_FILE)
                h.starts('C'.code, 'r'.code, 'A'.code, 'U'.code) -> throw RomException(RomProblem.FULL_FIRMWARE)
                else -> return s
            }
        }
        return s
    }

    fun isZip(head: ByteArray) = head.starts(0x50, 0x4b, 0x03, 0x04)

    /** The image entry of a GSI zip. Full OTAs and split images are told apart so the user gets a useful answer. */
    fun <T> withZipImage(file: File, block: (InputStream) -> T): T = ZipFile(file).use { zip ->
        val entries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
        fun base(n: String) = n.substringAfterLast('/').lowercase()
        if (entries.any { base(it.name) in FULL }) throw RomException(RomProblem.FULL_FIRMWARE)
        val images = entries.filter { e -> IMAGE_EXT.any { base(e.name).endsWith(it) } && base(e.name) !in IGNORED }
        if (images.any { base(it.name) == "system.img" } && images.any { base(it.name) in SPLIT })
            throw RomException(RomProblem.SPLIT_IMAGES)
        val pick = images.maxByOrNull { it.size } ?: throw RomException(RomProblem.NO_IMAGE_IN_ZIP)
        block(zip.getInputStream(pick))
    }

    /**
     * One pass: read [raw], check that it is a filesystem image, scan it for the
     * Android version, and write it as the .gz that Android's DSU installer takes.
     */
    fun prepare(raw: InputStream, out: OutputStream, progress: (Long) -> Unit = {}, cancelled: () -> Boolean = { false }): RomFacts {
        val scan = PropScanner()
        var total = 0L
        var fs = ""
        val buf = ByteArray(1 shl 20)
        object : GZIPOutputStream(out, 1 shl 16) { init { def.setLevel(Deflater.BEST_SPEED) } }.use { gz ->
            while (true) {
                var n = 0
                while (n < buf.size) { val r = raw.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                if (n == 0) break
                if (total == 0L) fs = filesystem(buf, n) ?: throw RomException(RomProblem.NOT_A_SYSTEM_IMAGE)
                scan.feed(buf, n)
                gz.write(buf, 0, n)
                total += n
                progress(total)
                if (cancelled()) throw InterruptedException()
                if (n < buf.size) break
            }
            // gsid wants whole sectors; use whole 4K blocks.
            val pad = ((4096 - total % 4096) % 4096).toInt()
            if (pad > 0) { gz.write(ByteArray(pad)); total += pad }
        }
        return RomFacts(total, fs, scan["ro.system.build.version.sdk"]?.toIntOrNull() ?: scan["ro.build.version.sdk"]?.toIntOrNull(),
            scan["ro.system.build.version.release"] ?: scan["ro.build.version.release"], scan["ro.system.build.fingerprint"])
    }

    fun filesystem(b: ByteArray, n: Int): String? = when {
        n >= 1082 && b[1080] == 0x53.toByte() && b[1081] == 0xEF.toByte() -> "ext4"
        n >= 1028 && SparseInputStream.le32(b, 1024) == 0xE0F5E1E2.toInt() -> "erofs"
        else -> null
    }

    private fun peek(s: BufferedInputStream): ByteArray {
        s.mark(PEEK)
        val b = ByteArray(16)
        var n = 0
        while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }
        s.reset()
        return b
    }

    private fun InputStream.buffered(n: Int) = BufferedInputStream(this, n)
    private fun ByteArray.starts(vararg v: Int) = size >= v.size && v.indices.all { this[it] == v[it].toByte() }

    private val IMAGE_EXT = listOf(".img", ".img.gz", ".img.xz", ".raw", ".raw.gz")
    private val FULL = setOf("payload.bin", "super.img", "system.new.dat", "system.new.dat.br", "update.app")
    private val SPLIT = setOf("product.img", "system_ext.img")
    private val IGNORED = setOf("vbmeta.img", "boot.img", "init_boot.img", "vendor_boot.img", "dtbo.img", "userdata.img", "vendor.img")
}

/** Finds `key=value` build properties in an uncompressed filesystem image as it streams past. */
class PropScanner {
    private val found = HashMap<String, String>()
    private var tail = ByteArray(0)

    operator fun get(key: String) = found[key]

    fun feed(data: ByteArray, n: Int) {
        if (found.size == KEYS.size) return
        val b = if (tail.isEmpty()) data else tail + data.copyOf(n)
        val end = if (tail.isEmpty()) n else tail.size + n
        // The last MAX bytes are looked at again with the next block, where a line is whole.
        val stop = end - MAX
        var i = 0
        while (i < stop) {
            if (b[i] == R && b[i + 1] == O && b[i + 2] == DOT) match(b, i)
            i++
        }
        val keep = minOf(MAX, end)
        tail = b.copyOfRange(end - keep, end)
    }

    private fun match(b: ByteArray, at: Int) {
        for ((key, bytes) in KEYS) {
            if (key in found || !bytes.indices.all { b[at + it] == bytes[it] }) continue
            val from = at + bytes.size
            var to = from
            while (to < at + MAX && b[to] != NL && b[to] in 0x20..0x7e) to++
            val v = String(b, from, to - from, Charsets.US_ASCII).trim()
            if (b[to] == NL && v.isNotEmpty() && (!key.endsWith(".sdk") || v.all(Char::isDigit))) found[key] = v
            return
        }
    }

    private companion object {
        const val MAX = 256
        val R = 'r'.code.toByte(); val O = 'o'.code.toByte(); val DOT = '.'.code.toByte(); val NL = '\n'.code.toByte()
        val KEYS = listOf("ro.system.build.version.sdk", "ro.build.version.sdk", "ro.system.build.version.release",
            "ro.build.version.release", "ro.system.build.fingerprint").map { it to "$it=".toByteArray() }
    }
}
