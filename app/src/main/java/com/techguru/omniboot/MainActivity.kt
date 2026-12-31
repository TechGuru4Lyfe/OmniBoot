package com.techguru.omniboot

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.techguru.omniboot.engine.*
import com.techguru.omniboot.ui.Actions
import com.techguru.omniboot.ui.OmniScreen
import com.techguru.omniboot.ui.OmniTheme
import com.techguru.omniboot.ui.UiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainModel(app: android.app.Application) : AndroidViewModel(app) {
    private val omni = app as OmniApp
    private val prefs = app.getSharedPreferences("omniboot", 0)
    private val cache = File(app.filesDir, "catalog.json")
    private val own = MutableStateFlow(UiState(Device.read(),
        access = runCatching { Access.valueOf(prefs.getString("access", "")!!) }.getOrDefault(Access.SHIZUKU),
        guest = prefs.getString("guest", null)))
    val ui = combine(own, omni.library.roms, WorkService.work) { s, roms, work -> s.copy(roms = roms, work = work) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, own.value)
    private val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> viewModelScope.launch { poll() } }

    init {
        runCatching { Shizuku.addRequestPermissionResultListener(permission) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { Catalog.parse(cache.readText()) }.onSuccess { l -> own.update { it.copy(catalog = l) } }
            loadCatalog()
        }
    }

    override fun onCleared() { runCatching { Shizuku.removeRequestPermissionResultListener(permission) } }

    fun loadCatalog() = viewModelScope.launch(Dispatchers.IO) {
        own.update { it.copy(catalogLoading = true, catalogError = null) }
        runCatching {
            val c = URL(Catalog.URL).openConnection() as HttpURLConnection
            c.connectTimeout = 20_000; c.readTimeout = 30_000
            val text = c.inputStream.bufferedReader().use { it.readText() }
            Catalog.parse(text).also { require(it.isNotEmpty()); cache.writeText(text) }
        }.fold({ l -> own.update { it.copy(catalog = l, catalogLoading = false) } },
            { e -> own.update { it.copy(catalogLoading = false, catalogError = e.message ?: e.toString()) } })
    }

    fun access(a: Access) {
        prefs.edit().putString("access", a.name).apply()
        own.update { it.copy(access = a, dsu = Dsu.State.UNKNOWN, message = null) }
        if (a == Access.SHIZUKU && omni.shell.shizukuRunning() && !omni.shell.shizukuAllowed()) omni.shell.askShizuku()
        viewModelScope.launch { poll() }
    }

    /** Asks the phone what DSU is doing. [Access.ROOT] is only asked after the user chose it. */
    suspend fun poll() {
        val s = own.value
        omni.library.refresh()
        val free = withContext(Dispatchers.IO) { Device.freeBytes() }
        own.update { it.copy(shizukuRunning = omni.shell.shizukuRunning(), device = it.device.copy(freeBytes = free)) }
        if (s.access == Access.COMPUTER) { own.update { it.copy(ready = false, dsu = Dsu.State.UNKNOWN) }; return }
        val r = omni.shell.run(s.access, Dsu.STATUS)
        own.update { if (it.access != s.access) it else it.copy(ready = r.ok, dsu = if (r.ok) Dsu.parseStatus(r.out) else Dsu.State.UNKNOWN) }
    }

    fun install(rom: Rom, userdataGb: Int, restart: Boolean) = command(Dsu.install(rom.path, rom.rawBytes, userdataGb * 1_073_741_824L, restart)) { ok ->
        if (ok) { prefs.edit().putString("guest", rom.name).apply(); own.update { it.copy(guest = rom.name, message = UiState.Message.INSTALL_STARTED) } }
    }
    fun switch() = command(Dsu.SWITCH)
    fun removeGuest() = command(Dsu.REMOVE) { ok -> if (ok) { prefs.edit().remove("guest").apply(); own.update { it.copy(guest = null) } } }
    /** Root managers announce every use of su, so root is asked less often. */
    val pollEvery get() = if (own.value.access == Access.ROOT) 60_000L else 4_000L
    fun remember(rom: Rom) { prefs.edit().putString("guest", rom.name).apply(); own.update { it.copy(guest = rom.name) } }
    fun deleteRom(rom: Rom) = viewModelScope.launch(Dispatchers.IO) { omni.library.remove(rom) }
    fun clearMessage() = own.update { it.copy(message = null, error = null) }

    private fun command(cmd: String, then: (Boolean) -> Unit = {}) {
        if (own.value.running) return
        own.update { it.copy(running = true, error = null) }
        viewModelScope.launch {
            val r = omni.shell.run(own.value.access, cmd)
            // "am" reports refused starts on its output, not always by its exit code.
            val ok = r.ok && "Error" !in r.out && "Exception" !in r.out
            own.update { it.copy(running = false, error = if (ok) null else r.out.ifEmpty { "exit ${r.code}" }.take(600)) }
            then(ok)
            poll()
        }
    }
}

class MainActivity : ComponentActivity() {
    private val model: MainModel by viewModels()
    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) WorkService.start(this, Task.Import(displayName(uri), uri.toString()))
    }
    private val notify = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null && android.os.Build.VERSION.SDK_INT >= 33) notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { model.poll(); delay(model.pollEvery) } } }
        val actions = object : Actions {
            override fun access(a: Access) { model.access(a) }
            override fun reloadCatalog() { model.loadCatalog() }
            override fun download(l: RomLink) { WorkService.start(this@MainActivity, Task.Download(l.title, l.link, l.file)) }
            override fun openLink(url: String) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
            override fun import() { pick.launch(arrayOf("*/*")) }
            override fun install(r: Rom, userdataGb: Int, restart: Boolean) { model.install(r, userdataGb, restart) }
            override fun copy(text: String, rom: Rom?) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", text))
                if (rom != null) model.remember(rom)
            }
            override fun deleteRom(r: Rom) { model.deleteRom(r) }
            override fun switchNow() { model.switch() }
            override fun removeGuest() { model.removeGuest() }
            override fun cancelWork() = WorkService.cancel()
            override fun dismissWork() = WorkService.dismiss()
            override fun clearMessage() = model.clearMessage()
        }
        setContent {
            val s by model.ui.collectAsStateWithLifecycle()
            OmniTheme { OmniScreen(s, actions) }
        }
    }

    private fun displayName(uri: Uri): String {
        val n = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        return (n ?: "ROM").replace(Regex("\\.(img|raw|gz|xz|zip)", RegexOption.IGNORE_CASE), "")
    }
}
