package com.techguru.omniboot.engine

import android.os.Build
import android.os.Environment
import android.os.StatFs

enum class Level { OK, WARN, BAD }

data class DeviceInfo(
    val model: String, val codename: String, val soc: String?, val isPixel: Boolean,
    val sdk: Int, val release: String, val unlocked: Boolean?, val dynamicPartitions: Boolean?,
    val arm64: Boolean, val freeBytes: Long,
)

object Device {
    /** Pixels with a Tensor chip; older ones are recognised by their model name only. */
    private val TENSOR = mapOf(
        "oriole" to "Tensor", "raven" to "Tensor", "bluejay" to "Tensor",
        "panther" to "Tensor G2", "cheetah" to "Tensor G2", "lynx" to "Tensor G2", "tangorpro" to "Tensor G2", "felix" to "Tensor G2",
        "shiba" to "Tensor G3", "husky" to "Tensor G3", "akita" to "Tensor G3",
        "tokay" to "Tensor G4", "caiman" to "Tensor G4", "komodo" to "Tensor G4", "comet" to "Tensor G4", "tegu" to "Tensor G4",
        "frankel" to "Tensor G5", "blazer" to "Tensor G5", "mustang" to "Tensor G5", "rango" to "Tensor G5", "stallion" to "Tensor G4",
    )

    fun read() = DeviceInfo(
        model = Build.MODEL, codename = Build.DEVICE, soc = TENSOR[Build.DEVICE],
        isPixel = Build.MANUFACTURER.equals("Google", true) && (Build.DEVICE in TENSOR || Build.MODEL.startsWith("Pixel")),
        sdk = Build.VERSION.SDK_INT, release = Build.VERSION.RELEASE,
        unlocked = unlocked(prop("ro.boot.flash.locked"), prop("ro.boot.verifiedbootstate")),
        dynamicPartitions = prop("ro.boot.dynamic_partitions").let { if (it.isEmpty()) null else it == "true" },
        arm64 = "arm64-v8a" in Build.SUPPORTED_ABIS,
        freeBytes = freeBytes(),
    )

    fun freeBytes(): Long = StatFs(Environment.getDataDirectory().path).availableBytes

    fun unlocked(flashLocked: String, bootState: String): Boolean? = when {
        flashLocked == "0" || bootState == "orange" -> true
        flashLocked == "1" || bootState == "green" || bootState == "yellow" -> false
        else -> null
    }

    private fun prop(name: String): String = runCatching {
        ProcessBuilder("getprop", name).start().inputStream.bufferedReader().use { it.readText().trim() }
    }.getOrDefault("")
}

object Compat {
    enum class Verdict { LIKELY, OLDER_THAN_PHONE, NEWER_THAN_PHONE, UNKNOWN }

    /** A guest older than the phone's own software usually does not know its hardware services. */
    fun verdict(guestSdk: Int?, hostSdk: Int): Verdict = when {
        guestSdk == null -> Verdict.UNKNOWN
        guestSdk < hostSdk -> Verdict.OLDER_THAN_PHONE
        guestSdk > hostSdk -> Verdict.NEWER_THAN_PHONE
        else -> Verdict.LIKELY
    }

    fun sdkOf(androidVersion: String?): Int? =
        androidVersion?.substringBefore('.')?.trim()?.toIntOrNull()?.takeIf { it in 13..30 }?.plus(20)

    /** DSU writes both images on the phone's own storage and needs room to spare. */
    fun neededBytes(rawBytes: Long, userdataBytes: Long) = (rawBytes + userdataBytes) * 11 / 10
}
