package com.zakius.tiledhome

import java.text.Normalizer

object Search {
    private val marks = Regex("\\p{Mn}+")

    /** [text] in lower case without accents, so that "zdjecia" finds "Zdjęcia". */
    fun fold(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(marks, "")
        // These letters have no decomposition.
        .replace('ł', 'l').replace('ø', 'o').replace('đ', 'd').replace("ß", "ss")

    /** How well [folded] matches [query], best first from 0, or -1 for no match. Both must be folded. */
    fun rank(folded: String, query: String): Int {
        if (folded.startsWith(query)) return 0
        val words = folded.split(' ', '-', '.', ':', '_').filter { it.isNotEmpty() }
        if (words.any { it.startsWith(query) }) return 1
        // "g m" and "go ma" find "Google Maps".
        val parts = query.split(' ').filter { it.isNotEmpty() }
        if (parts.size > 1 && parts.all { part -> words.any { it.startsWith(part) } }) return 1
        if (words.joinToString("") { it.take(1) }.startsWith(query)) return 2
        return if (folded.contains(query)) 3 else -1
    }

    /** The items that match [query], best first; ties keep their order. */
    fun <T> filter(items: List<T>, query: String, folded: (T) -> String): List<T> {
        val wanted = fold(query.trim())
        if (wanted.isEmpty()) return items
        return items.map { it to rank(folded(it), wanted) }.filter { it.second >= 0 }.sortedBy { it.second }.map { it.first }
    }
}
