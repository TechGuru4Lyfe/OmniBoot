package com.techguru.omniboot.engine

/** The commands and answers of Android's own Dynamic System Updates (DSU). All work as shell or root. */
object Dsu {
    enum class State { NONE, INSTALLED, ARMED, RUNNING, UNKNOWN }

    const val STATUS = "gsi_tool status"
    /** One boot only: the next restart after it always goes back to the stock system. */
    const val SWITCH = "gsi_tool enable -s && svc power reboot"
    const val DISARM = "gsi_tool disable"
    const val REMOVE = "gsi_tool wipe"

    /**
     * DSU only counts as installed once it was switched on for the first time. That is the job of the
     * "Restart" button in Android's notification, or of [restart]; [SWITCH] works from then on.
     */
    fun install(path: String, rawBytes: Long, userdataBytes: Long, restart: Boolean = false): String {
        require(SAFE.matches(path)) { "unsafe path" }
        require(rawBytes > 0 && rawBytes % 4096 == 0L && userdataBytes > 0)
        return "am start-activity -n com.android.dynsystem/com.android.dynsystem.VerificationActivity" +
            " -a android.os.image.action.START_INSTALL -d file://$path" +
            " --el KEY_SYSTEM_SIZE $rawBytes --el KEY_USERDATA_SIZE $userdataBytes" +
            if (restart) " --ez KEY_ENABLE_WHEN_COMPLETED true" else ""
    }

    fun parseStatus(out: String): State {
        val l = out.lines().map { it.trim() }
        return when {
            "running" in l -> State.RUNNING
            "installed" in l -> if ("enabled" in l) State.ARMED else State.INSTALLED
            "normal" in l -> State.NONE
            else -> State.UNKNOWN
        }
    }

    private val SAFE = Regex("/[A-Za-z0-9._/-]+")
}
