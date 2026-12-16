package io.github.amandhakar.contacts.agent

import java.text.Normalizer

/**
 * Forgiving name matching for agent searches: a spoken or typed name often differs from how the contact is
 * saved ("nandini" for Nandani, "maasum" for Masum, a nickname, a first name only).
 */
object NameMatch {

    /** How well [query] matches one contact. 0 means no match; higher is better. */
    data class Score(val value: Int, val how: String)

    private val NONE = Score(0, "")

    fun normalize(s: String): String {
        val plain = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        return plain.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
            .trim().replace(Regex("\\s+"), " ")
    }

    private fun tokens(s: String) = normalize(s).split(' ').filter { it.isNotEmpty() }

    /**
     * A rough sound-alike key: vowels become one "a", h after the first letter and repeated letters drop,
     * so nandini, nandani and nandinee share "nandana", and maasum, masum and maasoom share "masam".
     */
    fun soundKey(word: String): String {
        val sb = StringBuilder()
        var prev = ' '
        for ((i, raw) in word.withIndex()) {
            var c = when (raw) {
                'a', 'e', 'i', 'o', 'u', 'y' -> 'a'
                'w' -> 'v'
                'z' -> 's'
                'q' -> 'k'
                'c' -> 'k'
                else -> raw
            }
            // h is mostly silent inside a name (John/Jon, Rahul/Raul, Abhishek/Abishek).
            if (c == 'h' && i > 0) continue
            if (c == prev) continue
            sb.append(c); prev = c
        }
        return sb.toString()
    }

    /** Edit distance where swapping two neighbouring letters counts as one edit. */
    fun distance(a: String, b: String): Int {
        val n = a.length; val m = b.length
        if (n == 0) return m
        if (m == 0) return n
        val d = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) d[i][0] = i
        for (j in 0..m) d[0][j] = j
        for (i in 1..n) for (j in 1..m) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            var v = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, d[i - 2][j - 2] + 1)
            d[i][j] = v
        }
        return d[n][m]
    }

    private fun allowedEdits(len: Int) = when {
        len <= 3 -> 0
        len <= 5 -> 1
        len <= 8 -> 2
        else -> 3
    }

    /** Best match of one query word against one name word: 0 none, up to 100 exact. */
    private fun word(q: String, w: String): Int {
        if (q == w) return 100
        if (w.startsWith(q) && q.length >= 2) return 90
        if (q.length >= 3 && soundKey(q) == soundKey(w)) return 80
        if (q.length >= 4 && w.length > q.length && soundKey(w).startsWith(soundKey(q))) return 70
        val dist = distance(q, w)
        if (dist <= allowedEdits(q.length)) return 75 - dist * 10
        // A partial name typed with a mistake: compare against the start of the longer word.
        if (q.length >= 4 && w.length > q.length) {
            val head = w.substring(0, q.length)
            val dh = distance(q, head)
            if (dh <= allowedEdits(q.length) - 1 || (dh == 1 && q.length >= 5)) return 60 - dh * 10
        }
        return 0
    }

    /**
     * Scores [query] against a contact's [name] and [nicknames]. Every word of the query must match some word
     * of the name (or of one nickname); the score is the weakest of those word matches.
     */
    fun score(query: String, name: String, nicknames: List<String> = emptyList()): Score {
        val q = normalize(query)
        if (q.isEmpty()) return NONE
        val n = normalize(name)
        if (n.contains(q)) return Score(if (n == q) 120 else 110, "name")
        val qWords = tokens(query)
        var best = NONE
        for ((label, candidate) in listOf("name" to name) + nicknames.map { "nickname" to it }) {
            val cWords = tokens(candidate)
            if (cWords.isEmpty()) continue
            if (label == "nickname" && normalize(candidate).contains(q)) {
                best = maxOf(best, Score(105, "nickname"), compareBy { it.value }); continue
            }
            // The whole name written as one word ("nandanisharma") also counts.
            val joined = cWords.joinToString("")
            val perWord = qWords.map { qw -> maxOf(cWords.maxOf { word(qw, it) }, if (qWords.size == 1) word(qw, joined) else 0) }
            val s = perWord.minOrNull() ?: 0
            if (s > 0) {
                val how = if (label == "nickname") "nickname" else if (s >= 90) "name" else "similar name"
                best = maxOf(best, Score(s, how), compareBy { it.value })
            }
        }
        return best
    }
}
