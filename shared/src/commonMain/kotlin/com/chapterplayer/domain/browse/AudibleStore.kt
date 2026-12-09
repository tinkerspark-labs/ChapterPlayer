package com.chapterplayer.domain.browse

/**
 * An Audible country store: its web address (for the search link) and the name Audiobookshelf's metadata provider has for
 * it (for the series lookup; the server's own list, "audible" is the United States).
 */
enum class AudibleStore(val label: String, val host: String, val provider: String) {
    US("United States", "www.audible.com", "audible"),
    UK("United Kingdom", "www.audible.co.uk", "audible.uk"),
    CA("Canada", "www.audible.ca", "audible.ca"),
    AU("Australia", "www.audible.com.au", "audible.au"),
    DE("Germany", "www.audible.de", "audible.de"),
    FR("France", "www.audible.fr", "audible.fr"),
    IT("Italy", "www.audible.it", "audible.it"),
    ES("Spain", "www.audible.es", "audible.es"),
    JP("Japan", "www.audible.co.jp", "audible.jp"),
    IN("India", "www.audible.in", "audible.in");

    /** Audible's public catalogue host for this store ("api.audible.com"). */
    val catalogHost: String get() = "api." + host.removePrefix("www.")

    companion object {
        /** The store saved under [code] (its name); the United States when there is none or it is unknown. */
        fun fromCode(code: String?): AudibleStore = entries.firstOrNull { it.name == code } ?: US

        /** The store for a phone's region (two letters, "GB"); Austria and Switzerland use the German store; the United States otherwise. */
        fun forRegion(region: String?): AudibleStore = when (region?.uppercase()) {
            "GB", "UK", "IE" -> UK
            "CA" -> CA
            "AU", "NZ" -> AU
            "DE", "AT", "CH" -> DE
            "FR" -> FR
            "IT" -> IT
            "ES" -> ES
            "JP" -> JP
            "IN" -> IN
            else -> US
        }
    }
}
