package com.techguru.omniboot.engine

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.techguru.omniboot.BuildConfig
import com.techguru.omniboot.IShell
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** How the app gets the shell rights that DSU needs. */
enum class Access { SHIZUKU, ROOT, COMPUTER }

data class ShellResult(val code: Int, val out: String) { val ok get() = code == 0 }

/** Runs in Shizuku's process, as the shell user. */
class ShellService : IShell.Stub() {
    override fun destroy() { exitProcess(0) }
    override fun run(command: String): String = exec(listOf("sh", "-c", command)).let { "${it.code}\n${it.out}" }
}

internal fun exec(cmd: List<String>): ShellResult = runCatching {
    val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
    p.outputStream.close()
    val out = p.inputStream.bufferedReader().use { it.readText() }
    if (!p.waitFor(60, TimeUnit.SECONDS)) { p.destroy(); ShellResult(-1, out) } else ShellResult(p.exitValue(), out.trim())
}.getOrElse { ShellResult(-1, it.message ?: it.toString()) }

class Shell(private val context: Context) {
    private var remote: IShell? = null
    private val lock = Mutex()

    fun shizukuRunning() = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    fun shizukuAllowed() = shizukuRunning() && runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
    fun askShizuku() { runCatching { Shizuku.requestPermission(1) } }

    suspend fun run(access: Access, command: String): ShellResult = withContext(Dispatchers.IO) {
        when (access) {
            Access.ROOT -> exec(listOf("su", "-c", command))
            Access.SHIZUKU -> {
                val s = service() ?: return@withContext ShellResult(-1, "Shizuku is not ready")
                runCatching { s.run(command) }.fold({ r ->
                    ShellResult(r.substringBefore('\n').toIntOrNull() ?: -1, r.substringAfter('\n', ""))
                }, { remote = null; ShellResult(-1, it.toString()) })
            }
            Access.COMPUTER -> ShellResult(-1, "")
        }
    }

    private suspend fun service(): IShell? = lock.withLock {
        remote?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        if (!shizukuAllowed()) return null
        val got = CompletableDeferred<IShell?>()
        val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShellService::class.java.name))
            .daemon(false).processNameSuffix("shell").debuggable(BuildConfig.DEBUG).version(BuildConfig.VERSION_CODE)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName?, b: IBinder?) { got.complete(b?.takeIf { it.pingBinder() }?.let(IShell.Stub::asInterface)) }
            override fun onServiceDisconnected(n: ComponentName?) { remote = null }
        }
        runCatching { Shizuku.bindUserService(args, conn) }.onFailure { got.complete(null) }
        withTimeoutOrNull(15_000) { got.await() }.also { remote = it }
    }
}
