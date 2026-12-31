package org.aura.core

/**
 * Pure Kotlin, offline lyric romanizer for Devanagari (Hindi/Marathi/Sanskrit),
 * Gurmukhi (Punjabi), Hangul (Korean), and Hiragana/Katakana (Japanese).
 * Never touches the network or alters original lyrics.
 */
object LyricRomanizer {
    fun hasNonLatinScript(lyrics: Lyrics): Boolean = lyrics.lines.any { hasNonLatinScript(it.text) }

    fun hasNonLatinScript(text: String): Boolean = text.any { ch ->
        val c = ch.code
        c in 0x0900..0x097F || // Devanagari
            c in 0x0A00..0x0A7F || // Gurmukhi
            c in 0xAC00..0xD7A3 || // Hangul syllables
            c in 0x3040..0x30FF // Hiragana & Katakana
    }

    fun romanize(text: String): String {
        if (text.isBlank() || !hasNonLatinScript(text)) return text
        val out = StringBuilder(text.length + text.length / 2)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            val code = ch.code
            when {
                code in 0x0900..0x097F -> i = romanizeDevanagari(text, i, out)
                code in 0x0A00..0x0A7F -> i = romanizeGurmukhi(text, i, out)
                code in 0xAC00..0xD7A3 -> {
                    out.append(romanizeHangulSyllable(code))
                    i++
                }
                code in 0x3040..0x30FF -> i = romanizeKana(text, i, out)
                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun isDevanagariWordCont(ch: Char): Boolean {
        val c = ch.code
        return c in 0x0900..0x0963 || c in 0x0970..0x097F
    }

    private fun isGurmukhiWordCont(ch: Char): Boolean = ch.code in 0x0A00..0x0A75

    private fun romanizeDevanagari(text: String, start: Int, out: StringBuilder): Int {
        var i = start
        while (i < text.length && text[i].code in 0x0900..0x097F) {
            val ch = text[i]
            val next = text.getOrNull(i + 1)
            val hasNukta = next == '\u093C'
            val cons = if (hasNukta) DEVA_NUKTA[ch] ?: DEVA_CONS[ch] else DEVA_CONS[ch]
            if (cons != null) {
                val afterIdx = if (hasNukta) i + 2 else i + 1
                val after = text.getOrNull(afterIdx)
                out.append(cons)
                when {
                    after == '\u094D' -> {
                        // Virama suppresses inherent 'a'.
                        i = afterIdx + 1
                    }
                    after != null && after in DEVA_MATRA -> {
                        out.append(DEVA_MATRA[after])
                        i = afterIdx + 1
                    }
                    after == null || !isDevanagariWordCont(after) -> {
                        // Hindi/Marathi word-final schwa deletion.
                        i = afterIdx
                    }
                    else -> {
                        out.append('a')
                        i = afterIdx
                    }
                }
                continue
            }
            val indep = DEVA_INDEP[ch]
            if (indep != null) {
                out.append(indep)
                i++
                continue
            }
            val sign = DEVA_SIGN[ch]
            if (sign != null) {
                out.append(sign)
                i++
                continue
            }
            val matra = DEVA_MATRA[ch]
            if (matra != null) {
                out.append(matra)
                i++
                continue
            }
            if (ch == '\u093C' || ch == '\u094D') {
                i++
                continue
            }
            val digit = ch.code - 0x0966
            if (digit in 0..9) out.append('0' + digit)
            else if (ch == '\u0964' || ch == '\u0965') out.append('.')
            else out.append(ch)
            i++
        }
        return i
    }

    private fun romanizeGurmukhi(text: String, start: Int, out: StringBuilder): Int {
        var i = start
        var geminateNext = false
        while (i < text.length && text[i].code in 0x0A00..0x0A75) {
            val ch = text[i]
            if (ch == '\u0A71') {
                // Addak geminates the following consonant.
                geminateNext = true
                i++
                continue
            }
            val next = text.getOrNull(i + 1)
            val hasNukta = next == '\u0A3C'
            val cons = if (hasNukta) GURU_NUKTA[ch] ?: GURU_CONS[ch] else GURU_CONS[ch]
            if (cons != null) {
                val afterIdx = if (hasNukta) i + 2 else i + 1
                val after = text.getOrNull(afterIdx)
                if (geminateNext && cons.isNotEmpty()) {
                    out.append(cons[0])
                    geminateNext = false
                }
                out.append(cons)
                when {
                    after == '\u0A4D' -> i = afterIdx + 1
                    after != null && after in GURU_MATRA -> {
                        out.append(GURU_MATRA[after])
                        i = afterIdx + 1
                    }
                    after == null || !isGurmukhiWordCont(after) -> i = afterIdx
                    else -> {
                        out.append('a')
                        i = afterIdx
                    }
                }
                continue
            }
            geminateNext = false
            // Iri (ੲ) and Ura (ੳ) combine with vowel signs.
            if (ch == '\u0A72' || ch == '\u0A73') {
                if (next != null && next in GURU_MATRA) {
                    out.append(GURU_MATRA[next])
                    i += 2
                } else {
                    out.append(if (ch == '\u0A72') "i" else "u")
                    i++
                }
                continue
            }
            val indep = GURU_INDEP[ch]
            if (indep != null) {
                out.append(indep)
                i++
                continue
            }
            val matra = GURU_MATRA[ch]
            if (matra != null) {
                out.append(matra)
                i++
                continue
            }
            val sign = GURU_SIGN[ch]
            if (sign != null) {
                out.append(sign)
                i++
                continue
            }
            if (ch == '\u0A3C' || ch == '\u0A4D') {
                i++
                continue
            }
            val digit = ch.code - 0x0A66
            if (digit in 0..9) out.append('0' + digit)
            else out.append(ch)
            i++
        }
        return i
    }

    private fun romanizeHangulSyllable(code: Int): String {
        val index = code - 0xAC00
        val initial = index / 588
        val medial = (index % 588) / 28
        val final = index % 28
        return HANGUL_INITIAL[initial] + HANGUL_MEDIAL[medial] + HANGUL_FINAL[final]
    }

    private fun normalizeKana(ch: Char): Char {
        val c = ch.code
        return if (c in 0x30A1..0x30F6) (c - 0x60).toChar() else ch
    }

    private fun romanizeKana(text: String, start: Int, out: StringBuilder): Int {
        var i = start
        var geminateNext = false
        while (i < text.length && text[i].code in 0x3040..0x30FF) {
            val raw = text[i]
            if (raw == 'ー') {
                val prev = out.lastOrNull()
                if (prev != null && prev in "aeiou") out.append(prev)
                i++
                continue
            }
            val ch = normalizeKana(raw)
            if (ch == 'っ') {
                geminateNext = true
                i++
                continue
            }
            val next = text.getOrNull(i + 1)?.let(::normalizeKana)
            val pair = if (next != null) "$ch$next" else null
            val digraph = if (pair != null) KANA_DIGRAPHS[pair] else null
            val rom = digraph ?: KANA_SINGLE[ch]
            if (rom != null) {
                if (geminateNext && rom.isNotEmpty() && rom[0] !in "aeiou") {
                    out.append(rom[0])
                }
                geminateNext = false
                out.append(rom)
                i += if (digraph != null) 2 else 1
            } else {
                geminateNext = false
                out.append(raw)
                i++
            }
        }
        return i
    }

    private val DEVA_INDEP = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "i", 'उ' to "u", 'ऊ' to "u",
        'ऋ' to "ri", 'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au",
        'ऑ' to "o", 'ऍ' to "e",
    )
    private val DEVA_MATRA = mapOf(
        'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "u",
        'ृ' to "ri", 'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au",
        'ॉ' to "o", 'ॅ' to "e",
    )
    private val DEVA_SIGN = mapOf('ं' to "n", 'ँ' to "n", 'ः' to "h")
    private val DEVA_CONS = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "ng",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "ny",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'ळ' to "l", 'व' to "v",
        'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
        '\u0958' to "q", '\u0959' to "kh", '\u095A' to "gh", '\u095B' to "z",
        '\u095C' to "r", '\u095D' to "rh", '\u095E' to "f",
    )
    private val DEVA_NUKTA = mapOf(
        'क' to "q", 'ख' to "kh", 'ग' to "gh", 'ज' to "z", 'ड' to "r", 'ढ' to "rh", 'फ' to "f",
    )

    private val GURU_INDEP = mapOf(
        'ਅ' to "a", 'ਆ' to "aa", 'ਇ' to "i", 'ਈ' to "i", 'ਉ' to "u", 'ਊ' to "u",
        'ਏ' to "e", 'ਐ' to "ai", 'ਓ' to "o", 'ਔ' to "au",
    )
    private val GURU_MATRA = mapOf(
        'ਾ' to "a", 'ਿ' to "i", 'ੀ' to "i", 'ੁ' to "u", 'ੂ' to "u",
        'ੇ' to "e", 'ੈ' to "ai", 'ੋ' to "o", 'ੌ' to "au",
    )
    private val GURU_SIGN = mapOf('ਂ' to "n", 'ੰ' to "n", 'ਃ' to "h")
    private val GURU_CONS = mapOf(
        'ਕ' to "k", 'ਖ' to "kh", 'ਗ' to "g", 'ਘ' to "gh", 'ਙ' to "ng",
        'ਚ' to "ch", 'ਛ' to "chh", 'ਜ' to "j", 'ਝ' to "jh", 'ਞ' to "ny",
        'ਟ' to "t", 'ਠ' to "th", 'ਡ' to "d", 'ਢ' to "dh", 'ਣ' to "n",
        'ਤ' to "t", 'ਥ' to "th", 'ਦ' to "d", 'ਧ' to "dh", 'ਨ' to "n",
        'ਪ' to "p", 'ਫ' to "ph", 'ਬ' to "b", 'ਭ' to "bh", 'ਮ' to "m",
        'ਯ' to "y", 'ਰ' to "r", 'ਲ' to "l", 'ਵ' to "v", 'ੜ' to "r",
        'ਸ' to "s", 'ਹ' to "h",
        '\u0A36' to "sh", '\u0A59' to "kh", '\u0A5A' to "gh", '\u0A5B' to "z",
        '\u0A5E' to "f", '\u0A33' to "l",
    )
    private val GURU_NUKTA = mapOf(
        'ਸ' to "sh", 'ਖ' to "kh", 'ਗ' to "gh", 'ਜ' to "z", 'ਫ' to "f", 'ਲ' to "l",
    )

    private val HANGUL_INITIAL = arrayOf(
        "g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s",
        "ss", "", "j", "jj", "ch", "k", "t", "p", "h",
    )
    private val HANGUL_MEDIAL = arrayOf(
        "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa",
        "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i",
    )
    private val HANGUL_FINAL = arrayOf(
        "", "k", "k", "k", "n", "n", "n", "t", "l", "k",
        "m", "p", "l", "t", "p", "l", "m", "p", "p", "t",
        "t", "ng", "t", "t", "k", "t", "p", "t",
    )

    private val KANA_DIGRAPHS = mapOf(
        "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo",
        "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
        "しゃ" to "sha", "しゅ" to "shu", "しょ" to "sho",
        "じゃ" to "ja", "じゅ" to "ju", "じょ" to "jo",
        "ちゃ" to "cha", "ちゅ" to "chu", "ちょ" to "cho",
        "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
        "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo",
        "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
        "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo",
        "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
        "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo",
        "ふぁ" to "fa", "ふぃ" to "fi", "ふぇ" to "fe", "ふぉ" to "fo",
        "てぃ" to "ti", "でぃ" to "di", "ちぇ" to "che", "しぇ" to "she", "じぇ" to "je",
    )
    private val KANA_SINGLE = mapOf(
        'あ' to "a", 'い' to "i", 'う' to "u", 'え' to "e", 'お' to "o",
        'か' to "ka", 'き' to "ki", 'く' to "ku", 'け' to "ke", 'こ' to "ko",
        'が' to "ga", 'ぎ' to "gi", 'ぐ' to "gu", 'げ' to "ge", 'ご' to "go",
        'さ' to "sa", 'し' to "shi", 'す' to "su", 'せ' to "se", 'そ' to "so",
        'ざ' to "za", 'じ' to "ji", 'ず' to "zu", 'ぜ' to "ze", 'ぞ' to "zo",
        'た' to "ta", 'ち' to "chi", 'つ' to "tsu", 'て' to "te", 'と' to "to",
        'だ' to "da", 'ぢ' to "ji", 'づ' to "zu", 'で' to "de", 'ど' to "do",
        'な' to "na", 'に' to "ni", 'ぬ' to "nu", 'ね' to "ne", 'の' to "no",
        'は' to "ha", 'ひ' to "hi", 'ふ' to "fu", 'へ' to "he", 'ほ' to "ho",
        'ば' to "ba", 'び' to "bi", 'ぶ' to "bu", 'べ' to "be", 'ぼ' to "bo",
        'ぱ' to "pa", 'ぴ' to "pi", 'ぷ' to "pu", 'ぺ' to "pe", 'ぽ' to "po",
        'ま' to "ma", 'み' to "mi", 'む' to "mu", 'め' to "me", 'も' to "mo",
        'や' to "ya", 'ゆ' to "yu", 'よ' to "yo",
        'ら' to "ra", 'り' to "ri", 'る' to "ru", 'れ' to "re", 'ろ' to "ro",
        'わ' to "wa", 'ゐ' to "wi", 'ゑ' to "we", 'を' to "o", 'ん' to "n",
        'ぁ' to "a", 'ぃ' to "i", 'ぅ' to "u", 'ぇ' to "e", 'ぉ' to "o",
        'ゃ' to "ya", 'ゅ' to "yu", 'ょ' to "yo", 'ゔ' to "vu",
    )
}
