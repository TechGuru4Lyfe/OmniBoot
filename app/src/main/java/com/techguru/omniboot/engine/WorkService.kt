package com.techguru.omniboot.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import com.techguru.omniboot.MainActivity
import com.techguru.omniboot.OmniApp
import com.techguru.omniboot.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

enum class Step { DOWNLOAD, COPY, PREPARE }

sealed interface Task {
    val name: String
    data class Download(override val name: String, val link: String, val fileName: String) : Task
    data class Import(override val name: String, val uri: String) : Task
}

sealed interface Work {
    data object Idle : Work
    data class Busy(val name: String, val step: Step, val done: Long, val total: Long) : Work
    data class Done(val rom: Rom) : Work
    data class Failed(val name: String, val problem: RomProblem?, val detail: String, val link: String?) : Work
}

/** Downloads or imports one ROM at a time and turns it into a file that DSU takes. */
class WorkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel_work), NotificationManager.IMPORTANCE_LOW))
        startForeground(1, notification("", -1), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val task = pending.also { pending = null }
        if (task == null) { stopSelf(startId); return START_NOT_STICKY }
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "omniboot:work").apply { acquire(6 * 3600_000L) }
        scope.launch {
            val result = try {
                Work.Done(perform(task))
            } catch (e: InterruptedException) {
                Work.Idle
            } catch (e: Throwable) {
                val problem = (e as? RomException)?.problem ?: RomProblem.NO_SPACE.takeIf { "ENOSPC" in e.toString() }
                Work.Failed(task.name, problem, e.message ?: e.toString(), (task as? Task.Download)?.link)
            }
            state.value = result
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stop = true }

    override fun onDestroy() {
        stop = true
        scope.cancel()
        wake?.takeIf { it.isHeld }?.release()
        if (state.value is Work.Busy) state.value = Work.Idle
    }

    private fun perform(task: Task): Rom {
        val library = (application as OmniApp).library
        val id = MessageDigest.getInstance("SHA-256").digest((task.name + System.nanoTime()).toByteArray())
            .take(4).joinToString("") { "%02x".format(it) }
        val slug = task.name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "rom" }
        library.folder.mkdirs()
        val out = File(library.folder, "$slug-$id.img.gz")
        var temp: File? = null
        try {
            if (task is Task.Download) temp = download(task)
            if (task is Task.Import && RomImage.isZip(head(task))) temp = copy(task)
            fun prepare(raw: java.io.InputStream) = out.outputStream().use { o ->
                RomImage.prepare(raw, o, { report(task.name, Step.PREPARE, it, 0) }, { stop })
            }
            val file = temp
            val facts = when {
                file == null -> open(task as Task.Import).use { prepare(RomImage.rawStream(it)) }
                file.inputStream().use { s -> ByteArray(4).also { s.read(it) } }.let(RomImage::isZip) ->
                    RomImage.withZipImage(file) { prepare(RomImage.rawStream(it)) }
                else -> file.inputStream().use { prepare(RomImage.rawStream(it)) }
            }
            val rom = Rom(id, task.name, out.path, facts.rawBytes, out.length(), facts.fs, facts.sdk, facts.release, facts.fingerprint)
            library.add(rom)
            return rom
        } catch (e: Throwable) {
            out.delete()
            throw e
        } finally {
            // A cancelled download is kept so that it can go on where it stopped.
            if (!(stop && task is Task.Download)) temp?.delete()
        }
    }

    private fun open(t: Task.Import) = contentResolver.openInputStream(Uri.parse(t.uri)) ?: throw IOException("cannot open the file")
    private fun head(t: Task.Import) = open(t).use { s -> ByteArray(4).also { s.read(it) } }
    private fun tempDir() = File(getExternalFilesDir(null) ?: filesDir, "tmp").apply { mkdirs() }

    private fun copy(t: Task.Import): File {
        val f = File(tempDir(), "import.zip")
        open(t).use { i -> f.outputStream().use { o -> pump(i, o, t.name, Step.COPY, 0, 0) } }
        return f
    }

    private fun download(t: Task.Download): File {
        val f = File(tempDir(), t.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        val part = File(f.path + ".part")
        tempDir().listFiles()?.filter { it != part }?.forEach { it.delete() } // one download is kept at most
        var have = part.length()
        val c = (URL(Catalog.direct(t.link)).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000; readTimeout = 60_000
            setRequestProperty("User-Agent", "OmniBoot")
            if (have > 0) setRequestProperty("Range", "bytes=$have-")
        }
        try {
            when (val code = c.responseCode) {
                206 -> Unit
                200 -> have = 0
                416 -> { part.delete(); throw RomException(RomProblem.HTTP, "HTTP 416") }
                else -> throw RomException(RomProblem.HTTP, "HTTP $code")
            }
            if (c.contentType.orEmpty().startsWith("text/html")) throw RomException(RomProblem.SERVER_PAGE)
            val total = if (c.contentLengthLong > 0) have + c.contentLengthLong else 0L
            if (total > 0 && Device.freeBytes() < total - have) throw RomException(RomProblem.NO_SPACE)
            java.io.FileOutputStream(part, have > 0).use { o -> c.inputStream.use { pump(it, o, t.name, Step.DOWNLOAD, have, total) } }
            if (total > 0 && part.length() != total) throw IOException("download is incomplete")
        } finally {
            c.disconnect()
        }
        if (!part.renameTo(f)) throw IOException("rename failed")
        return f
    }

    private fun pump(i: java.io.InputStream, o: java.io.OutputStream, name: String, step: Step, start: Long, total: Long) {
        val b = ByteArray(1 shl 18)
        var done = start
        while (true) {
            if (stop) throw InterruptedException()
            val n = i.read(b)
            if (n < 0) return
            o.write(b, 0, n)
            done += n
            report(name, step, done, total)
        }
    }

    private var last = 0L
    private fun report(name: String, step: Step, done: Long, total: Long) {
        val now = System.nanoTime()
        if (now - last < 400_000_000L) return
        last = now
        state.value = Work.Busy(name, step, done, total)
        getSystemService(NotificationManager::class.java).notify(1, notification(name, if (total > 0) (done * 100 / total).toInt() else -1))
    }

    private fun notification(title: String, percent: Int) = Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat).setContentTitle(title.ifEmpty { getString(R.string.app_name) })
        .setContentText(getString(R.string.work_running)).setOngoing(true).setOnlyAlertOnce(true)
        .setProgress(100, percent.coerceAtLeast(0), percent < 0)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()

    companion object {
        private const val CHANNEL = "work"
        @Volatile private var stop = false
        @Volatile private var pending: Task? = null
        private val state = MutableStateFlow<Work>(Work.Idle)
        val work: StateFlow<Work> = state

        @Synchronized fun start(context: Context, task: Task) {
            if (state.value is Work.Busy) return
            stop = false
            pending = task
            state.value = Work.Busy(task.name, if (task is Task.Download) Step.DOWNLOAD else Step.PREPARE, 0, 0)
            context.startForegroundService(Intent(context, WorkService::class.java))
        }

        fun cancel() { stop = true }
        fun dismiss() { if (state.value !is Work.Busy) state.value = Work.Idle }
    }
}
