package com.livetv.app.data

object M3uParser {
    private val logoRegex = Regex("""tvg-logo="([^"]*)"""")
    private val groupRegex = Regex("""group-title="([^"]*)"""")
    private val uaRegex = Regex("""http-user-agent="([^"]*)"""")
    private val refRegex = Regex("""http-referrer="([^"]*)"""")
    private val resRegex = Regex("""\((\d{3,4}p)\)""")
    private val tagStripRegex = Regex("""\s*\((?:1080p|720p|576p|504p|480p|360p|240p|1080i|576i|480i|Geo-blocked|Not 24/7)\)\s*""")
    private val bracketStripRegex = Regex("""\s*\[.*?\]\s*""")

    private val blockedKeywords = listOf("xxx", "adult", "erotic", "18+", "playboy", "porn")

    fun parse(content: String, forcedCategory: String? = null, isCustom: Boolean = false): List<Channel> {
        val lines = content.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()

        val result = ArrayList<Channel>()
        val seenUrls = HashSet<String>()
        var i = 0

        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXTINF")) {
                var ua = ""
                var ref = ""
                var j = i + 1
                while (j < lines.size && lines[j].startsWith("#")) {
                    val opt = lines[j]
                    when {
                        opt.startsWith("#EXTVLCOPT:http-user-agent=") ->
                            ua = opt.substringAfter("=").trim()
                        opt.startsWith("#EXTVLCOPT:http-referrer=") ->
                            ref = opt.substringAfter("=").trim()
                    }
                    j++
                }
                val url = if (j < lines.size && lines[j].startsWith("http")) lines[j] else null
                if (url != null && seenUrls.add(url)) {
                    val rawName = extractExtinfTitle(line)
                    val lowerName = rawName.lowercase()
                    if (blockedKeywords.none { lowerName.contains(it) }) {
                        val logo = logoRegex.find(line)?.groupValues?.get(1).orEmpty()
                        val group = groupRegex.find(line)?.groupValues?.get(1).orEmpty()
                        if (ua.isEmpty()) ua = uaRegex.find(line)?.groupValues?.get(1).orEmpty()
                        if (ref.isEmpty()) ref = refRegex.find(line)?.groupValues?.get(1).orEmpty()
                        val res = resRegex.find(rawName)?.groupValues?.get(1)
                            ?: if (lowerName.contains("hd")) "HD" else ""

                        val cleanName = rawName
                            .replace(tagStripRegex, " ")
                            .replace(bracketStripRegex, " ")
                            .replace(Regex("""\s+"""), " ")
                            .trim()
                            .ifEmpty { "Live Channel" }

                        val category = forcedCategory ?: mapGroupToCategory(group)
                        result.add(
                            Channel(
                                id = "${category.lowercase()}_${kotlin.math.abs(url.hashCode())}",
                                name = cleanName,
                                url = url,
                                logo = logo,
                                category = category,
                                quality = res,
                                userAgent = ua,
                                referrer = ref,
                                isCustom = isCustom
                            )
                        )
                    }
                }
                i = j + 1
            } else {
                i++
            }
        }
        return result
    }

    /**
     * Finds the last comma outside double-quotes so user-agent commas never corrupt channel names.
     */
    private fun extractExtinfTitle(meta: String): String {
        var inQuotes = false
        var lastComma = -1
        for (idx in meta.indices) {
            when (meta[idx]) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) lastComma = idx
            }
        }
        return if (lastComma != -1) meta.substring(lastComma + 1).trim()
        else meta.substringAfterLast(',').trim()
    }

    private fun mapGroupToCategory(group: String): String {
        val g = group.lowercase()
        return when {
            g.contains("sport") -> Categories.SPORTS
            g.contains("kid") || g.contains("animation") -> Categories.KIDS
            g.contains("doc") || g.contains("science") -> Categories.DOCUMENTARY
            g.contains("pakistan") -> Categories.PAK
            g.contains("india") -> Categories.IND
            else -> Categories.CUSTOM
        }
    }
}
