package com.techguru.omniboot.engine

import org.json.JSONObject

enum class Brand(val label: String) {
    SAMSUNG("Samsung"), XIAOMI("Xiaomi"), OPPO("Oppo"), ONEPLUS("OnePlus"), VIVO("vivo"), NOTHING("Nothing"),
    HONOR("Honor"), REALME("realme"), SONY("Sony"), MOTOROLA("Motorola"), PIXEL("Pixel"), AOSP("AOSP"), OTHER("…")
}

data class RomLink(
    val title: String, val file: String, val brand: Brand, val android: String?, val sizeMb: Long,
    val date: String, val link: String,
)

object Catalog {
    /** Rebuilt daily by github.com/Gl1ch5/Android-GSI from the ROM builders' own channels. */
    const val URL = "https://raw.githubusercontent.com/Gl1ch5/Android-GSI/main/state.json"
    const val MORE_URL = "https://sourceforge.net/projects/mystic-gsi-updates/files/"

    fun parse(json: String): List<RomLink> {
        val root = JSONObject(json)
        return root.keys().asSequence().mapNotNull { root.optJSONObject(it) }.mapNotNull { o ->
            val link = o.optString("link")
            val file = o.optString("file")
            if (!link.startsWith("https://") || file.isEmpty()) return@mapNotNull null
            val low = file.lowercase()
            if (ARM32.any { it in low }) return@mapNotNull null
            val name = o.optString("name").ifEmpty { file }
            RomLink(name, file, brand("$name $file"), o.optString("android").takeIf { it.isNotEmpty() && it != "?" },
                o.optLong("size_mb"), o.optString("date"), link)
        }.distinctBy { it.link }.sortedByDescending { it.date }.toList()
    }

    fun brand(text: String): Brand {
        val t = text.lowercase().replace(" ", "")
        return RULES.firstOrNull { (keys, _) -> keys.any { it in t } }?.second ?: Brand.OTHER
    }

    /** Drive's own page only shows a warning for big files; this address is the file itself. */
    fun direct(link: String): String {
        val id = Regex("drive\\.google\\.com/(?:open\\?id=|uc\\?(?:.*&)?id=|file/d/)([A-Za-z0-9_-]+)").find(link)?.groupValues?.get(1)
        return if (id == null) link else "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
    }

    private val ARM32 = listOf("arm32", "a64_", "-a64", "_a64", "x86")
    private val RULES = listOf(
        listOf("oneui") to Brand.SAMSUNG,
        listOf("hyperos", "miui") to Brand.XIAOMI,
        listOf("oxygen") to Brand.ONEPLUS,
        listOf("realmeui") to Brand.REALME,
        listOf("coloros") to Brand.OPPO,
        listOf("originos", "funtouch") to Brand.VIVO,
        listOf("nothing") to Brand.NOTHING,
        listOf("honor", "magicos") to Brand.HONOR,
        listOf("xperia") to Brand.SONY,
        listOf("myui", "helloui", "motorola") to Brand.MOTOROLA,
        listOf("pixelos", "lineage", "crdroid", "evolution", "evox", "infinity", "derpfest", "aosp", "axion", "mistos", "rising",
            "restless", "treble", "gsi_gms", "bestgsi") to Brand.AOSP,
        listOf("pixel") to Brand.PIXEL,
    )
}
