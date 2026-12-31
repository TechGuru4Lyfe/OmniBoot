package com.techguru.omniboot

import com.techguru.omniboot.engine.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EngineTest {
    @get:Rule val tmp = TemporaryFolder()

    /** ext4-like image; the properties sit across the 1 MiB read boundary. */
    private fun image(size: Int = 3 * 1024 * 1024 + 512): ByteArray {
        val b = ByteArray(size).also { Random(7).nextBytes(it) }
        b[1080] = 0x53; b[1081] = 0xEF.toByte()
        val p = "ro.build.version.sdk=\nro.system.build.version.sdk=37\nro.system.build.version.release=17\n".toByteArray()
        p.copyInto(b, 1024 * 1024 - 30)
        return b
    }
    private fun gz(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()
    private fun xz(b: ByteArray) = ByteArrayOutputStream().also { o -> XZOutputStream(o, LZMA2Options(1)).use { it.write(b) } }.toByteArray()
    private fun prep(b: ByteArray): Pair<RomFacts, ByteArray> {
        val o = ByteArrayOutputStream()
        val f = RomImage.prepare(RomImage.rawStream(ByteArrayInputStream(b)), o)
        return f to GZIPInputStream(o.toByteArray().inputStream()).readBytes()
    }
    private fun check(packed: ByteArray, raw: ByteArray) {
        val (f, out) = prep(packed)
        assertEquals(0L, f.rawBytes % 4096); assertEquals(out.size.toLong(), f.rawBytes)
        assertArrayEquals(raw, out.copyOf(raw.size)); assertTrue(out.drop(raw.size).all { it == 0.toByte() })
        assertEquals("ext4", f.fs); assertEquals(37, f.sdk); assertEquals("17", f.release)
    }

    @Test fun rawGzXzAndNested() { val i = image(); check(i, i); check(gz(i), i); check(xz(i), i); check(xz(gz(i)), i) }

    @Test fun realSparseImage() { // made by AOSP's img2simg when the host has it
        val raw = image(4 * 1024 * 1024)
        raw.fill(0, 2_000_000, 3_500_000)
        val tool = System.getenv("IMG2SIMG") ?: "img2simg"
        val src = tmp.newFile("a.img").apply { writeBytes(raw) }; val dst = File(tmp.root, "a.simg")
        val ran = runCatching { ProcessBuilder(tool, src.path, dst.path).start().waitFor() == 0 }.getOrDefault(false)
        org.junit.Assume.assumeTrue(ran)
        check(dst.readBytes(), raw); check(gz(dst.readBytes()), raw)
    }

    @Test fun cutOffFilesFail() {
        val g = gz(image())
        assertThrows(java.io.IOException::class.java) { prep(g.copyOf(g.size / 2)) }
        val e = assertThrows(RomException::class.java) { prep(ByteArray(9000)) }
        assertEquals(RomProblem.NOT_A_SYSTEM_IMAGE, e.problem)
    }

    private fun zip(vararg e: Pair<String, ByteArray>) = tmp.newFile().also { f ->
        ZipOutputStream(f.outputStream()).use { z -> e.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }
    private fun problem(f: File) = assertThrows(RomException::class.java) { RomImage.withZipImage(f) { } }.problem

    @Test fun zips() {
        val i = image()
        val o = ByteArrayOutputStream()
        val f = RomImage.withZipImage(zip("vbmeta.img" to ByteArray(9), "Hyperos-AB.img" to i)) { RomImage.prepare(RomImage.rawStream(it), o) }
        assertEquals(37, f.sdk)
        assertEquals(RomProblem.FULL_FIRMWARE, problem(zip("payload.bin" to ByteArray(9))))
        assertEquals(RomProblem.SPLIT_IMAGES, problem(zip("system.img" to i, "product.img" to i)))
        assertEquals(RomProblem.NO_IMAGE_IN_ZIP, problem(zip("readme.txt" to ByteArray(9))))
    }

    @Test fun dsu() {
        assertEquals(Dsu.State.NONE, Dsu.parseStatus("normal\n"))
        assertEquals(Dsu.State.INSTALLED, Dsu.parseStatus("installed\ndisabled"))
        assertEquals(Dsu.State.ARMED, Dsu.parseStatus("installed\nenabled\n[0] dsu\ninstalled: system_gsi"))
        assertEquals(Dsu.State.RUNNING, Dsu.parseStatus("running\ninstalled\nenabled"))
        assertThrows(IllegalArgumentException::class.java) { Dsu.install("/sdcard/a;reboot", 4096, 1) }
        assertTrue(Dsu.install("/storage/emulated/0/Download/OmniBoot/a.img.gz", 4096, 5).endsWith("--el KEY_SYSTEM_SIZE 4096 --el KEY_USERDATA_SIZE 5"))
    }

    @Test fun deviceAndFit() {
        assertEquals(true, Device.unlocked("0", "")); assertEquals(false, Device.unlocked("1", "green")); assertNull(Device.unlocked("", ""))
        assertEquals(37, Compat.sdkOf("17")); assertEquals(36, Compat.sdkOf("16.0")); assertNull(Compat.sdkOf("CinnamonBun"))
        assertEquals(Compat.Verdict.OLDER_THAN_PHONE, Compat.verdict(36, 37))
    }

    @Test fun catalogLinks() {
        assertEquals("https://drive.usercontent.google.com/download?id=AbC_-9&export=download&confirm=t", Catalog.direct("https://drive.google.com/open?id=AbC_-9"))
        assertEquals("https://x.org/a.img", Catalog.direct("https://x.org/a.img"))
        assertEquals(Brand.SAMSUNG, Catalog.brand("One UI (pa3q)")); assertEquals(Brand.AOSP, Catalog.brand("PixelOS")); assertEquals(Brand.PIXEL, Catalog.brand("Pixel 17 (MysticGSI)"))
    }

    @Test fun liveCatalogSnapshot() {
        val f = File(System.getenv("CATALOG_JSON") ?: return)
        val l = Catalog.parse(f.readText())
        println("CATALOG " + l.size + " " + l.groupingBy { it.brand to it.android }.eachCount())
        println("OTHER " + l.filter { it.brand == Brand.OTHER }.map { it.title })
        assertTrue(l.size > 50)
    }
}
