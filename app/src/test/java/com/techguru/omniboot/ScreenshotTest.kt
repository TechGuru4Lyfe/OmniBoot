package com.techguru.omniboot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.techguru.omniboot.engine.*
import com.techguru.omniboot.ui.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-420dpi")
class ScreenshotTest {
    @get:Rule val rule = createComposeRule()
    private val pixel = DeviceInfo("Pixel 10 Pro", "blazer", "Tensor G5", true, 37, "17", true, true, true, 121_000_000_000)
    private val rom = Rom("1", "HyperOS (dada)", "/storage/emulated/0/Download/OmniBoot/hyperos-1.img.gz", 6_442_450_944, 3_000_000_000, "ext4", 36, "16", null)
    private val catalog = System.getenv("CATALOG_JSON")?.let { Catalog.parse(File(it).readText()) }
        ?: listOf(RomLink("ColorOS (OP5E11L1)", "Coloros-AB.img.xz", Brand.OPPO, "17", 4900, "2026-03-25", "https://example.org/a"))
    private val base = UiState(pixel, Access.SHIZUKU, true, true, Dsu.State.INSTALLED, "ColorOS (OP5E11L1)", listOf(rom.copy(id = "2", name = "ColorOS (OP5E11L1)", sdk = 37, release = "17"), rom), catalog)

    private fun shot(name: String, s: UiState, tab: Int) {
        rule.setContent { OmniTheme { OmniScreen(s, object : Actions {}, tab) } }
        rule.waitForIdle()
        rule.onNode(isRoot()).captureRoboImage("build/shots/$name.png")
    }

    @Test @Config(qualifiers = "+tr") fun homeTr() = shot("home-tr", base, 0)
    @Test fun homeLocked() = shot("home-locked", base.copy(device = pixel.copy(unlocked = false), ready = false, shizukuRunning = false, dsu = Dsu.State.UNKNOWN), 0)
    @Test @Config(qualifiers = "+tr") fun catalogTr() = shot("catalog-tr", base.copy(work = Work.Busy("ColorOS (OP5E11L1)", Step.DOWNLOAD, 2_100_000_000, 4_900_000_000)), 1)
    @Test @Config(qualifiers = "+tr-night") fun libraryTr() = shot("library-tr", base, 2)
    @Test @Config(qualifiers = "+tr") fun installTr() {
        rule.setContent { OmniTheme { InstallDialog(rom, base.copy(access = Access.COMPUTER), object : Actions {}) {} } }
        rule.onNode(isDialog()).captureRoboImage("build/shots/install-tr.png")
    }
}
