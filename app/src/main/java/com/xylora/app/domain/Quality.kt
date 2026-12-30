package com.xylora.app.domain

enum class Quality(val pref: String, val label: String, val height: Int) {
    AUTO("auto", "Auto", 2160),
    Q2160("2160", "2160p", 2160),
    Q1440("1440", "1440p", 1440),
    Q1080("1080", "1080p", 1080),
    Q720("720", "720p", 720),
    Q480("480", "480p", 480),
    Q360("360", "360p", 360);

    companion object {
        fun fromPref(pref: String?): Quality =
            entries.firstOrNull { it.pref == pref } ?: AUTO

        fun fromLabel(label: String?): Quality =
            entries.firstOrNull { it.label == label } ?: AUTO

        val selectable: List<Quality> = listOf(Q2160, Q1440, Q1080, Q720, Q480, Q360)
        val downloadOptions: List<Quality> = listOf(Q1080, Q1440, Q2160)
    }
}
