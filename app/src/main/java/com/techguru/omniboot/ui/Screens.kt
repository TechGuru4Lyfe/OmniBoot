package com.techguru.omniboot.ui

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techguru.omniboot.R
import com.techguru.omniboot.engine.*
import java.util.Locale

data class UiState(
    val device: DeviceInfo,
    val access: Access = Access.SHIZUKU,
    val shizukuRunning: Boolean = false,
    val ready: Boolean = false,
    val dsu: Dsu.State = Dsu.State.UNKNOWN,
    val guest: String? = null,
    val roms: List<Rom> = emptyList(),
    val catalog: List<RomLink> = emptyList(),
    val catalogLoading: Boolean = false,
    val catalogError: String? = null,
    val work: Work = Work.Idle,
    val running: Boolean = false,
    val message: Message? = null,
    val error: String? = null,
) { enum class Message { INSTALL_STARTED } }

interface Actions {
    fun access(a: Access) {}
    fun reloadCatalog() {}
    fun download(l: RomLink) {}
    fun openLink(url: String) {}
    fun import() {}
    fun install(r: Rom, userdataGb: Int, restart: Boolean) {}
    fun copy(text: String, rom: Rom? = null) {}
    fun deleteRom(r: Rom) {}
    fun switchNow() {}
    fun removeGuest() {}
    fun cancelWork() {}
    fun dismissWork() {}
    fun clearMessage() {}
}

@Composable
fun OmniTheme(content: @Composable () -> Unit) {
    val c = LocalContext.current
    val dark = isSystemInDarkTheme()
    val colors = if (Build.VERSION.SDK_INT >= 31) { if (dark) dynamicDarkColorScheme(c) else dynamicLightColorScheme(c) }
    else if (dark) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = colors, content = content)
}

internal fun size(b: Long) = String.format(Locale.getDefault(), "%.1f GB", b / 1e9)

@Composable
fun OmniScreen(s: UiState, a: Actions, startTab: Int = 0) {
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    var chosen by remember { mutableStateOf<Rom?>(null) }
    var confirmSwitch by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val tabs = listOf(R.string.tab_home to Icons.Default.Home, R.string.tab_catalog to Icons.Default.Search, R.string.tab_library to Icons.Default.Star)
    Scaffold(bottomBar = {
        NavigationBar {
            tabs.forEachIndexed { i, (label, icon) ->
                NavigationBarItem(tab == i, { tab = i }, { Icon(icon, null) }, label = { Text(stringResource(label)) })
            }
        }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            WorkCard(s.work, a) { tab = 2 }
            when (tab) {
                0 -> Home(s, a, { tab = 1 }, { confirmSwitch = true }, { confirmRemove = true })
                1 -> CatalogTab(s, a)
                else -> LibraryTab(s, a) { chosen = it }
            }
        }
    }
    chosen?.let { rom -> InstallDialog(rom, s, a) { chosen = null } }
    if (confirmSwitch) Confirm(R.string.switch_title, stringResource(R.string.switch_body), R.string.switch_go, { confirmSwitch = false }) { a.switchNow() }
    if (confirmRemove) Confirm(R.string.remove_title, stringResource(R.string.remove_body), R.string.remove_go, { confirmRemove = false }) { a.removeGuest() }
    s.error?.let { e ->
        AlertDialog({ a.clearMessage() }, { TextButton({ a.clearMessage() }) { Text(stringResource(R.string.ok)) } },
            title = { Text(stringResource(R.string.command_failed)) }, text = { Text(e, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) })
    }
    if (s.message == UiState.Message.INSTALL_STARTED)
        AlertDialog({ a.clearMessage() }, { TextButton({ a.clearMessage(); tab = 0 }) { Text(stringResource(R.string.ok)) } },
            title = { Text(stringResource(R.string.install_started)) }, text = { Text(stringResource(R.string.install_started_body)) })
}

@Composable
private fun Confirm(@StringRes title: Int, body: String, @StringRes go: Int, close: () -> Unit, run: () -> Unit) =
    AlertDialog(close, { Button({ close(); run() }) { Text(stringResource(go)) } }, title = { Text(stringResource(title)) },
        text = { Text(body) }, dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } })

@Composable
private fun Title(@StringRes id: Int) = Text(stringResource(id), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
    modifier = Modifier.padding(top = 20.dp, bottom = 12.dp))

@Composable
private fun Home(s: UiState, a: Actions, browse: () -> Unit, switch: () -> Unit, remove: () -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), Arrangement.spacedBy(12.dp)) {
        Title(R.string.app_name)
        ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.elevatedCardColors(MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(8.dp)) {
                val installed = s.dsu == Dsu.State.INSTALLED || s.dsu == Dsu.State.ARMED
                Text(stringResource(R.string.second_system), style = MaterialTheme.typography.labelLarge)
                Text(when {
                    installed -> s.guest ?: stringResource(R.string.unknown_rom)
                    s.dsu == Dsu.State.RUNNING -> stringResource(R.string.inside_guest)
                    s.dsu == Dsu.State.NONE -> s.guest ?: stringResource(R.string.none_installed)
                    s.access == Access.COMPUTER -> stringResource(R.string.state_on_computer)
                    else -> stringResource(R.string.state_unknown)
                }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                when {
                    installed -> {
                        Text(stringResource(R.string.installed_hint), style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(switch, enabled = !s.running) { Text(stringResource(R.string.switch_go)) }
                            TextButton(remove, enabled = !s.running, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onPrimaryContainer)) { Text(stringResource(R.string.remove_go)) }
                        }
                    }
                    s.dsu == Dsu.State.RUNNING -> Text(stringResource(R.string.inside_hint))
                    s.access == Access.COMPUTER -> {
                        Text(stringResource(R.string.computer_switch), style = MaterialTheme.typography.bodyMedium)
                        CommandBox("adb shell \"${Dsu.SWITCH}\"") { a.copy(it) }
                        CommandBox("adb shell ${Dsu.REMOVE}") { a.copy(it) }
                    }
                    s.dsu == Dsu.State.NONE && s.guest != null -> {
                        Text(stringResource(R.string.first_switch), style = MaterialTheme.typography.bodyMedium)
                        Button(browse) { Text(stringResource(R.string.browse)) }
                    }
                    else -> Button(browse) { Text(stringResource(R.string.browse)) }
                }
            }
        }
        Section(R.string.your_phone) {
            val d = s.device
            Check(if (d.isPixel) Level.OK else Level.WARN, listOfNotNull(d.model, d.codename, d.soc).joinToString(" · "),
                stringResource(if (d.isPixel) R.string.pixel_ok else R.string.pixel_no, d.release))
            Check(when (d.unlocked) { true -> Level.OK; false -> Level.BAD; null -> Level.WARN }, stringResource(R.string.bootloader),
                stringResource(when (d.unlocked) { true -> R.string.bl_open; false -> R.string.bl_locked; null -> R.string.bl_unknown }))
            Check(if (d.freeBytes > 25e9) Level.OK else if (d.freeBytes > 14e9) Level.WARN else Level.BAD,
                stringResource(R.string.free_space, size(d.freeBytes)), stringResource(R.string.free_space_hint))
        }
        Section(R.string.access) {
            Text(stringResource(R.string.access_hint), style = MaterialTheme.typography.bodyMedium)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Access.entries.forEachIndexed { i, x ->
                    SegmentedButton(s.access == x, { a.access(x) }, SegmentedButtonDefaults.itemShape(i, Access.entries.size), icon = {}) {
                        Text(when (x) { Access.SHIZUKU -> "Shizuku"; Access.ROOT -> "Root"; Access.COMPUTER -> stringResource(R.string.computer) }, maxLines = 1)
                    }
                }
            }
            Text(stringResource(when {
                s.access == Access.COMPUTER -> R.string.access_computer
                s.ready -> R.string.access_ready
                s.access == Access.ROOT -> R.string.access_root_wait
                s.shizukuRunning -> R.string.access_shizuku_allow
                else -> R.string.access_shizuku_off
            }), color = if (s.ready || s.access == Access.COMPUTER) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium)
            if (s.access == Access.SHIZUKU && !s.ready) FilledTonalButton({
                if (s.shizukuRunning) a.access(Access.SHIZUKU) else a.openLink("https://shizuku.rikka.app/download/")
            }) { Text(stringResource(if (s.shizukuRunning) R.string.allow else R.string.get_shizuku)) }
        }
    }
}

@Composable
private fun Section(@StringRes title: Int, body: @Composable ColumnScope.() -> Unit) =
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            body()
        }
    }

@Composable
private fun Check(level: Level, title: String, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    val (icon, color) = when (level) {
        Level.OK -> Icons.Default.Check to MaterialTheme.colorScheme.primary
        Level.WARN -> Icons.Default.Info to MaterialTheme.colorScheme.tertiary
        Level.BAD -> Icons.Default.Warning to MaterialTheme.colorScheme.error
    }
    Icon(icon, null, tint = color, modifier = Modifier.padding(top = 2.dp).size(20.dp))
    Column { Text(title, fontWeight = FontWeight.Medium); Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun CommandBox(cmd: String, copy: (String) -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
    Text(cmd, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    TextButton({ copy(cmd) }, Modifier.align(Alignment.End)) { Text(stringResource(R.string.copy)) }
}

@Composable
private fun CatalogTab(s: UiState, a: Actions) {
    var query by rememberSaveable { mutableStateOf("") }
    var brand by rememberSaveable { mutableStateOf<Brand?>(null) }
    var fits by rememberSaveable { mutableStateOf(false) }
    val brands = remember(s.catalog) { s.catalog.map { it.brand }.distinct().sorted() }
    val shown = remember(s.catalog, query, brand, fits) {
        s.catalog.filter { r ->
            (brand == null || r.brand == brand) && (query.isBlank() || query.trim().lowercase() in "${r.title} ${r.file} ${r.brand.label}".lowercase()) &&
                (!fits || Compat.verdict(Compat.sdkOf(r.android), s.device.sdk) != Compat.Verdict.OLDER_THAN_PHONE)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Title(R.string.tab_catalog)
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.search)) }, singleLine = true, shape = CircleShape)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                FilterChip(fits, { fits = !fits }, { Text(stringResource(R.string.only_fitting, s.device.release)) })
                brands.forEach { b -> FilterChip(brand == b, { brand = if (brand == b) null else b }, { Text(if (b == Brand.OTHER) stringResource(R.string.other) else b.label) }) }
            }
            if (s.catalogLoading && s.catalog.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (s.catalogError != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.catalog_error), Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                TextButton({ a.reloadCatalog() }) { Text(stringResource(R.string.retry)) }
            }
            if (shown.isEmpty() && !s.catalogLoading && s.catalog.isNotEmpty()) Text(stringResource(if (fits) R.string.nothing_fits else R.string.nothing_found, s.device.release))
        }
        items(shown, key = { it.link }) { r ->
            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(r.title, fontWeight = FontWeight.Medium)
                        Text(listOfNotNull(r.android?.let { "Android $it" }, size(r.sizeMb * 1_000_000).takeIf { r.sizeMb > 0 }, r.date).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(r.file, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, color = MaterialTheme.colorScheme.outline)
                        VerdictText(Compat.verdict(Compat.sdkOf(r.android), s.device.sdk), s.device.release)
                    }
                    FilledTonalButton({ a.download(r) }, enabled = s.work !is Work.Busy) { Text(stringResource(R.string.get)) }
                }
            }
        }
        item {
            Column(Modifier.padding(top = 12.dp)) {
                Text(stringResource(R.string.catalog_credit), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton({ a.openLink(Catalog.MORE_URL) }) { Text(stringResource(R.string.more_roms)) }
            }
        }
    }
}

@Composable
private fun VerdictText(v: Compat.Verdict, release: String) {
    val id = when (v) {
        Compat.Verdict.LIKELY -> return
        Compat.Verdict.OLDER_THAN_PHONE -> R.string.v_older
        Compat.Verdict.NEWER_THAN_PHONE -> R.string.v_newer
        Compat.Verdict.UNKNOWN -> R.string.v_unknown
    }
    Text(stringResource(id, release), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.tertiary)
}

@Composable
private fun LibraryTab(s: UiState, a: Actions, open: (Rom) -> Unit) =
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Title(R.string.tab_library)
            Text(stringResource(R.string.library_hint), style = MaterialTheme.typography.bodyMedium)
            FilledTonalButton({ a.import() }, Modifier.padding(vertical = 8.dp), enabled = s.work !is Work.Busy) { Text(stringResource(R.string.import_file)) }
        }
        items(s.roms, key = { it.id }) { r ->
            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(r.name, fontWeight = FontWeight.Medium)
                    Text(listOfNotNull(r.release?.let { "Android $it" }, stringResource(R.string.unpacked, size(r.rawBytes)), r.fs).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    VerdictText(Compat.verdict(r.sdk, s.device.sdk), s.device.release)
                    Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                        Button({ open(r) }) { Text(stringResource(R.string.install)) }
                        TextButton({ a.deleteRom(r) }) { Text(stringResource(R.string.delete_file)) }
                    }
                }
            }
        }
    }

@Composable
fun InstallDialog(rom: Rom, s: UiState, a: Actions, close: () -> Unit) {
    var gb by remember { mutableIntStateOf(8) }
    var restart by remember { mutableStateOf(false) }
    val need = Compat.neededBytes(rom.rawBytes, gb * 1_073_741_824L)
    val room = s.device.freeBytes >= need
    val locked = s.device.unlocked == false
    val computer = s.access == Access.COMPUTER
    AlertDialog(close, {
        if (!computer) Button({ close(); a.install(rom, gb, restart) }, enabled = room && !locked && s.ready && !s.running && s.dsu != Dsu.State.RUNNING) { Text(stringResource(R.string.install)) }
        else TextButton(close) { Text(stringResource(R.string.ok)) }
    }, dismissButton = { if (!computer) TextButton(close) { Text(stringResource(R.string.cancel)) } },
        title = { Text(rom.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.install_body))
                Text(stringResource(R.string.userdata, gb), fontWeight = FontWeight.Medium)
                Slider(gb.toFloat(), { gb = it.toInt() }, valueRange = 4f..64f, steps = 14)
                Text(stringResource(R.string.needs, size(need), size(s.device.freeBytes)), color = if (room) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                Row(Modifier.toggleable(restart, role = Role.Checkbox) { restart = it }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(restart, null); Text(stringResource(R.string.auto_restart), Modifier.padding(start = 12.dp))
                }
                VerdictText(Compat.verdict(rom.sdk, s.device.sdk), s.device.release)
                if (s.dsu == Dsu.State.INSTALLED || s.dsu == Dsu.State.ARMED) Text(stringResource(R.string.replaces, s.guest ?: stringResource(R.string.unknown_rom)), color = MaterialTheme.colorScheme.error)
                if (locked) Text(stringResource(R.string.bl_locked), color = MaterialTheme.colorScheme.error)
                else if (computer) { if (room) { Text(stringResource(R.string.computer_install)); CommandBox("adb shell " + Dsu.install(rom.path, rom.rawBytes, gb * 1_073_741_824L, restart)) { a.copy(it, rom) } } }
                else if (!s.ready) Text(stringResource(R.string.need_access), color = MaterialTheme.colorScheme.error)
            }
        })
}

@Composable
private fun WorkCard(w: Work, a: Actions, library: () -> Unit) {
    if (w == Work.Idle) return
    val bad = w is Work.Failed
    Surface(Modifier.fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 0.dp), RoundedCornerShape(20.dp),
        color = if (bad) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) {
            when (w) {
                is Work.Busy -> {
                    Text(w.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(when (w.step) { Step.DOWNLOAD -> R.string.s_download; Step.COPY -> R.string.s_copy; Step.PREPARE -> R.string.s_prepare }) +
                        "  " + size(w.done) + if (w.total > 0) " / " + size(w.total) else "", style = MaterialTheme.typography.bodySmall)
                    if (w.total > 0) LinearProgressIndicator({ w.done.toFloat() / w.total }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
                    TextButton({ a.cancelWork() }, Modifier.align(Alignment.End)) { Text(stringResource(R.string.cancel)) }
                }
                is Work.Done -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.rom_ready, w.rom.name), Modifier.weight(1f))
                    TextButton({ a.dismissWork(); library() }) { Text(stringResource(R.string.open)) }
                }
                is Work.Failed -> {
                    Text(w.name, fontWeight = FontWeight.Medium)
                    Text(when (w.problem) {
                        RomProblem.FULL_FIRMWARE, RomProblem.SPLIT_IMAGES -> stringResource(R.string.p_full)
                        RomProblem.NO_IMAGE_IN_ZIP, RomProblem.NOT_A_SYSTEM_IMAGE, RomProblem.NEEDS_FILE -> stringResource(R.string.p_not_image)
                        RomProblem.NO_SPACE -> stringResource(R.string.p_space)
                        RomProblem.SERVER_PAGE -> stringResource(R.string.p_page)
                        RomProblem.HTTP, null -> stringResource(R.string.p_other, w.detail)
                    }, style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.align(Alignment.End)) {
                        w.link?.let { l -> TextButton({ a.openLink(l) }) { Text(stringResource(R.string.open_browser)) } }
                        TextButton({ a.dismissWork() }) { Text(stringResource(R.string.ok)) }
                    }
                }
                Work.Idle -> Unit
            }
        }
    }
}
