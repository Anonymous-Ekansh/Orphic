package org.aura.core

import kotlinx.serialization.Serializable
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow

/**
 * How adventurous recommendations should be.
 * [discoveryShare] sets the share of picks reserved for unfamiliar tracks/artists;
 * [familiarityBias] is added to familiar candidates so Comfort stays close to home.
 */
@Serializable
enum class AdventureLevel(val label: String, val summary: String, val discoveryShare: Double, val familiarityBias: Double) {
    Comfort("Comfort", "Mostly familiar music", 0.15, 0.8),
    Balanced("Balanced", "Familiar songs and discoveries", 0.40, 0.35),
    Explore("Explore", "Mostly unfamiliar music", 0.65, 0.0),
    ;

    companion object {
        const val KEY = "adventure"
        fun fromKey(raw: String?): AdventureLevel =
            entries.firstOrNull { it.name.equals(raw, true) || it.label.equals(raw, true) } ?: Balanced
    }
}

/** Languages used for preference chips, language-aware queries and tag matching. */
@Serializable
enum class MusicLanguage(val label: String, val queries: List<String> = emptyList()) {
    English("English", listOf("english songs", "pop hits")),
    Hindi("Hindi", listOf("hindi songs", "bollywood hits")),
    Punjabi("Punjabi", listOf("punjabi songs", "punjabi hits")),
    Tamil("Tamil", listOf("tamil songs", "tamil hits")),
    Telugu("Telugu", listOf("telugu songs", "telugu hits")),
    Kannada("Kannada", listOf("kannada songs", "kannada hits")),
    Malayalam("Malayalam", listOf("malayalam songs", "malayalam hits")),
    Bengali("Bengali", listOf("bengali songs", "bengali hits")),
    Marathi("Marathi", listOf("marathi songs", "marathi hits")),
    Gujarati("Gujarati", listOf("gujarati songs", "gujarati hits")),
    Urdu("Urdu", listOf("urdu ghazal songs", "urdu songs")),
    Bhojpuri("Bhojpuri", listOf("bhojpuri songs", "bhojpuri hits")),
    Other("Other", listOf("world music")),
    ;

    companion object {
        fun fromKey(raw: String?): MusicLanguage? =
            entries.firstOrNull { it.name.equals(raw, true) || it.label.equals(raw, true) }
    }
}

/** Genres used for preference chips, tag matching and Daily Mix queries. */
@Serializable
enum class MusicGenre(val label: String, val queries: List<String> = emptyList()) {
    Bollywood("Bollywood", listOf("bollywood hits", "hindi film songs")),
    Punjabi("Punjabi", listOf("punjabi songs", "punjabi hits")),
    HindiIndie("Hindi indie", listOf("hindi indie songs", "indian indie music")),
    IndianRegional("Regional", listOf("tamil songs", "telugu songs", "regional indian hits")),
    IndianHipHop("Indian hip-hop", listOf("indian hip hop", "desi hip hop")),
    Pop("Pop", listOf("pop hits", "pop songs")),
    HipHop("Hip-hop", listOf("hip hop songs", "rap hits")),
    Indie("Indie", listOf("indie songs", "indie pop")),
    Electronic("Electronic", listOf("electronic songs", "electronic hits")),
    Rock("Rock", listOf("rock songs", "rock hits")),
    RnB("R&B", listOf("r&b songs", "soul hits")),
    KPop("K-pop", listOf("k-pop songs", "kpop hits")),
    Jazz("Jazz", listOf("jazz songs", "jazz classics")),
    Lofi("Lo-fi", listOf("lo-fi songs", "lofi beats")),
    Classical("Classical", listOf("classical music", "classical songs")),
    Folk("Folk", listOf("folk songs", "acoustic folk")),
    Devotional("Devotional", listOf("devotional songs", "bhakti songs")),
    World("World", listOf("world music", "global hits")),
    ;

    companion object {
        fun fromKey(raw: String?): MusicGenre? =
            entries.firstOrNull { it.name.equals(raw, true) || it.label.equals(raw, true) }
    }
}

data class TrackTags(
    val languages: Set<MusicLanguage>,
    val genres: Set<MusicGenre>,
)

/**
 * Lightweight, deterministic content tagger. It infers language and genre hints from
 * titles, artist names, albums, playlist names and search text. It never calls the network
 * and never claims playback rights; tags only influence on-device ranking order.
 */
object TasteTagger {
    private fun cue(vararg words: String): Regex =
        Regex("\\b(?:" + words.joinToString("|") { Regex.escape(it) } + ")\\b", RegexOption.IGNORE_CASE)

    private val HINDI = cue(
        "bollywood", "hindi", "hindustani", "arijit", "arijit singh", "shreya ghoshal", "neha kakkar",
        "atif aslam", "rahat fateh ali khan", "kumar sanu", "udit narayan", "sonu nigam", "alka yagnik",
        "lata mangeshkar", "kishore kumar", "pritam", "amit trivedi", "shankar ehsaan loy", "sunidhi chauhan",
        "himesh reshamiya", "dil", "dilbar", "pyar", "pyaar", "mohabbat", "jaan", "jaana", "sanam", "tujhe",
        "mujhe", "teri", "tere", "mera", "meri", "tumhi", "tum ho", "baat", "sajna", "sanam puri",
    )
    private val PUNJABI = cue(
        "punjabi", "bhangra", "desi", "jatt", "kudi", "mitran", "diljit", "diljit dosanjh", "sidhu moose wala",
        "sidhu moose", "karan aujla", "ap dhillon", "amrit maan", "shubh", "gurdas maan", "gippy grewal",
        "jassie gill", "harrdy sandhu", "ammy virk", "b praak", "jasleen royal", "sartaaj", "bhangra",
        "nach", "nachde", "sohna", "sohni", "chandigarh", "majha", "malwa",
    )
    private val HINDI_INDIE = cue(
        "hindi indie", "indian indie", "indie india", "homegrown", "prateek kuhad", "anuv jain", "ritviz",
        "when chai met toast", "the local train", "lifafa", "peter cat recording co", "parekh and singh",
        "parekh & singh", "nukta", "chaand", "bedroom pop india",
    )
    private val INDIAN_HIPHOP = cue(
        "indian hip hop", "desi hip hop", "gully", "divine", "nucleya", "raftaar", "seedhe maut", "mc stan",
        "kr\$na", "krsna", "emiway", "emiway bantai", "yashraj", "ikka", "kidshot", "loka", "brodha v",
        "hip hop india", "mumbai rap", "delhi rap", "desi rap",
    )
    private val REGIONAL = cue(
        "tamil", "kollywood", "telugu", "tollywood", "kannada", "sandalwood", "malayalam", "mollywood",
        "bengali", "marathi", "gujarati", "bhojpuri", "odia", "assamese", "punjabi folk", "regional",
        "anirudh", "a r rahman", "ar rahman", "devi sri prasad", "ilaiyaraaja", "yesudas", "ks chithra",
    )
    private val DEVOTIONAL = cue("devotional", "bhakti", "bhajan", "kirtan", "qawwali", "sufi", "shabad", "mantra", "aarti")
    private val POP = cue("pop", "pop hits", "dance pop", "synth pop", "chart", "top hits", "hits")
    private val HIPHOP = cue("hip hop", "hip-hop", "rap", "trap", "drill", "grime")
    private val INDIE = cue("indie", "alternative", "alt pop", "bedroom", "shoegaze", "dream pop")
    private val ELECTRONIC = cue("electronic", "edm", "house", "techno", "trance", "dubstep", "synthwave", "techno")
    private val ROCK = cue("rock", "metal", "punk", "grunge", "hardcore", "classic rock")
    private val RNB = cue("r&b", "rnb", "soul", "neo soul", "funk")
    private val KPOP = cue("k-pop", "kpop", "korean")
    private val JAZZ = cue("jazz", "bebop", "swing", "blues")
    private val LOFI = cue("lo-fi", "lofi", "chill beats", "study beats", "ambient")
    private val CLASSICAL = cue("classical", "carnatic", "hindustani classical", "opera", "symphony", "raga")
    private val FOLK = cue("folk", "acoustic", "singer songwriter", "singer-songwriter", "country")

    private val languageByName: Map<String, MusicLanguage> = mapOf(
        "hindi" to MusicLanguage.Hindi, "punjabi" to MusicLanguage.Punjabi, "tamil" to MusicLanguage.Tamil,
        "telugu" to MusicLanguage.Telugu, "kannada" to MusicLanguage.Kannada, "malayalam" to MusicLanguage.Malayalam,
        "bengali" to MusicLanguage.Bengali, "marathi" to MusicLanguage.Marathi, "gujarati" to MusicLanguage.Gujarati,
        "urdu" to MusicLanguage.Urdu, "bhojpuri" to MusicLanguage.Bhojpuri,
    )

    private val languageCues = languageByName.map { (name, language) -> cue(name) to language }

    private fun textOf(track: Track): String =
        listOfNotNull(track.title, track.artist.name, track.album?.title).joinToString(" ")

    /** Detects the scripts and romanized cues in [query] or [track]. */
    fun languagesIn(raw: String): Set<MusicLanguage> {
        val out = LinkedHashSet<MusicLanguage>()
        var latin = false
        for (ch in raw) {
            when (ch.code) {
                in 0x0900..0x097F -> {
                    out += MusicLanguage.Hindi
                    if (MARATHI_CUES.containsMatchIn(raw)) out += MusicLanguage.Marathi
                }
                in 0x0A00..0x0A7F -> out += MusicLanguage.Punjabi
                in 0x0B80..0x0BFF -> out += MusicLanguage.Tamil
                in 0x0C00..0x0C7F -> out += MusicLanguage.Telugu
                in 0x0C80..0x0CFF -> out += MusicLanguage.Kannada
                in 0x0D00..0x0D7F -> out += MusicLanguage.Malayalam
                in 0x0980..0x09FF -> out += MusicLanguage.Bengali
                in 0x0A80..0x0AFF -> out += MusicLanguage.Gujarati
                in 0x0600..0x06FF -> out += MusicLanguage.Urdu
                in 0x0041..0x005A, in 0x0061..0x007A -> latin = true
                else -> Unit
            }
        }
        if (out.isNotEmpty()) return out
        if (latin) {
            val lower = raw.lowercase()
            for ((pattern, lang) in languageCues) {
                if (pattern.containsMatchIn(lower)) out += lang
            }
            if (BHOJPURI_CUES.containsMatchIn(lower)) out += MusicLanguage.Bhojpuri
            if (REGIONAL_CUES.containsMatchIn(lower)) {
                if (TAMIL_CUES.containsMatchIn(lower)) out += MusicLanguage.Tamil
                if (TELUGU_CUES.containsMatchIn(lower)) out += MusicLanguage.Telugu
                if (BENGALI_CUES.containsMatchIn(lower)) out += MusicLanguage.Bengali
            }
            if (HINDI.containsMatchIn(lower) || HINDI_INDIE.containsMatchIn(lower) || INDIAN_HIPHOP.containsMatchIn(lower)) {
                out += MusicLanguage.Hindi
            }
            if (PUNJABI.containsMatchIn(lower)) out += MusicLanguage.Punjabi
            if (out.isEmpty()) out += MusicLanguage.English
        }
        if (out.isEmpty()) out += MusicLanguage.Other
        return out
    }

    /** Returns primary language plus any additional regional cues. */
    fun primaryLanguage(raw: String): MusicLanguage = languagesIn(raw).first()

    fun genresIn(raw: String, language: Set<MusicLanguage> = languagesIn(raw)): Set<MusicGenre> {
        val lower = raw.lowercase()
        val out = LinkedHashSet<MusicGenre>()
        if (INDIAN_HIPHOP.containsMatchIn(lower)) {
            out += MusicGenre.IndianHipHop
            out += MusicGenre.HipHop
        }
        if (HINDI_INDIE.containsMatchIn(lower)) out += MusicGenre.HindiIndie
        if (BollywoodCues.containsMatchIn(lower) || (MusicLanguage.Hindi in language && FilmCues.containsMatchIn(lower))) {
            out += MusicGenre.Bollywood
        }
        if (PUNJABI.containsMatchIn(lower)) out += MusicGenre.Punjabi
        if (REGIONAL.containsMatchIn(lower) || REGIONAL_SCRIPT_CUES.containsMatchIn(lower)) out += MusicGenre.IndianRegional
        if (DEVOTIONAL.containsMatchIn(lower)) out += MusicGenre.Devotional
        if (POP.containsMatchIn(lower)) out += MusicGenre.Pop
        if (HIPHOP.containsMatchIn(lower)) out += MusicGenre.HipHop
        if (INDIE.containsMatchIn(lower)) out += MusicGenre.Indie
        if (ELECTRONIC.containsMatchIn(lower)) out += MusicGenre.Electronic
        if (ROCK.containsMatchIn(lower)) out += MusicGenre.Rock
        if (RNB.containsMatchIn(lower)) out += MusicGenre.RnB
        if (KPOP.containsMatchIn(lower)) out += MusicGenre.KPop
        if (JAZZ.containsMatchIn(lower)) out += MusicGenre.Jazz
        if (LOFI.containsMatchIn(lower)) out += MusicGenre.Lofi
        if (CLASSICAL.containsMatchIn(lower)) out += MusicGenre.Classical
        if (FOLK.containsMatchIn(lower)) out += MusicGenre.Folk
        if (MusicLanguage.Punjabi in language && out.isEmpty()) out += MusicGenre.Punjabi
        if (out.isEmpty()) out += MusicGenre.World
        return out
    }

    fun tagsFor(track: Track): TrackTags = tagsFor(textOf(track))

    /** Maps normalized Wikidata `P136` genre labels into Orphic's [MusicGenre] taxonomy. */
    fun mapWikidataGenres(rawGenres: Collection<String>): Set<MusicGenre> {
        if (rawGenres.isEmpty()) return emptySet()
        val out = LinkedHashSet<MusicGenre>()
        for (raw in rawGenres) {
            val g = raw.lowercase()
            when {
                "indian hip" in g || "desi hip" in g -> { out += MusicGenre.IndianHipHop; out += MusicGenre.HipHop }
                "hindi indie" in g || "indian indie" in g -> out += MusicGenre.HindiIndie
                "bollywood" in g || "filmi" in g -> out += MusicGenre.Bollywood
                "punjabi" in g || "bhangra" in g -> out += MusicGenre.Punjabi
                "indian classical" in g || "carnatic" in g || "hindustani" in g || "classical" in g || "opera" in g -> out += MusicGenre.Classical
                "devotional" in g || "bhakti" in g || "qawwali" in g || "sufi" in g -> out += MusicGenre.Devotional
                "k-pop" in g || "kpop" in g -> out += MusicGenre.KPop
                "hip-hop" in g || "hip hop" in g || "trap" in g || "rap" in g || "drill" in g -> out += MusicGenre.HipHop
                "lo-fi" in g || "lofi" in g || "ambient" in g || "downtempo" in g || "new age" in g -> out += MusicGenre.Lofi
                "jazz" in g || "bebop" in g || "swing" in g || "blues" in g || "bossa nova" in g -> out += MusicGenre.Jazz
                "r&b" in g || "rnb" in g || "soul" in g || "funk" in g || "motown" in g -> out += MusicGenre.RnB
                "electronic" in g || "edm" in g || "house" in g || "techno" in g || "synthwave" in g || "synth-pop" in g || "trance" in g || "dubstep" in g -> out += MusicGenre.Electronic
                "indie" in g || "psychedel" in g || "shoegaze" in g || "dream pop" in g || "alternative" in g -> out += MusicGenre.Indie
                "rock" in g || "metal" in g || "punk" in g || "grunge" in g -> out += MusicGenre.Rock
                "folk" in g || "acoustic" in g || "country" in g || "singer-songwriter" in g -> out += MusicGenre.Folk
                "pop" in g || "disco" in g -> out += MusicGenre.Pop
            }
        }
        return out
    }

    /** Infers track tags enriched with cached Wikidata `P136` artist genres when available. */
    fun tagsFor(track: Track, artistGenres: Map<String, Set<String>>): TrackTags {
        val base = tagsFor(track)
        if (artistGenres.isEmpty()) return base
        val primary = RecommendationEngine.primaryArtistKey(track.artist.name)
        val mapped = mapWikidataGenres(artistGenres[primary].orEmpty())
        if (mapped.isEmpty()) return base
        val mergedGenres = (base.genres.filterNot { it == MusicGenre.World } + mapped).toSet()
        return base.copy(genres = mergedGenres)
    }

    fun tagsFor(raw: String): TrackTags {
        val text = raw.trim()
        if (text.isEmpty()) return TrackTags(emptySet(), emptySet())
        val languages = languagesIn(text)
        return TrackTags(languages, genresIn(text, languages))
    }

    private val MARATHI_CUES = cue("marathi", "marathi songs", "lavani", "marathi hits")
    private val BHOJPURI_CUES = cue("bhojpuri", "pawan singh", "khesari lal")
    private val REGIONAL_CUES = cue("tamil", "telugu", "kannada", "malayalam", "bengali", "marathi", "gujarati", "odia", "assamese", "regional")
    private val TAMIL_CUES = cue("tamil", "kollywood", "anirudh", "a r rahman", "ar rahman", "ilaiyaraaja")
    private val TELUGU_CUES = cue("telugu", "tollywood", "devi sri prasad")
    private val BENGALI_CUES = cue("bengali", "kolkata", "rabindra sangeet")
    private val BollywoodCues = cue(
        "bollywood", "hindi film", "hindi songs", "filmi", "hindi movie", "arijit", "arijit singh",
        "shreya ghoshal", "neha kakkar", "atif aslam", "kumar sanu", "udit narayan", "sonu nigam",
        "alka yagnik", "lata mangeshkar", "kishore kumar", "pritam", "amit trivedi",
    )
    private val FilmCues = cue("soundtrack", "film", "movie", "ost", "title track")
    private val REGIONAL_SCRIPT_CUES = cue("tamil", "telugu", "kannada", "malayalam", "bengali", "marathi", "gujarati", "bhojpuri", "regional")
}

/** Per-track listening summary kept inside a [TasteSnapshot]. */
data class TrackSignal(
    val track: Track,
    val plays: Int = 0,
    val skips: Int = 0,
    val totalPlayMs: Long = 0L,
    val peakCompletion: Double = 0.0,
    val completions: Int = 0,
    val repeats: Int = 0,
    val firstPlayedMs: Long = 0L,
    val lastPlayedMs: Long = 0L,
    val weightedScore: Double = 0.0,
    val favourite: Boolean = false,
    val playlistAdds: Int = 0,
    val nightPlays: Int = 0,
    val lastSkippedMs: Long = 0L,
) {
    val key: String get() = RecommendationEngine.trackKey(track)
    val completionRate: Double get() = completions.toDouble() / (plays + skips).coerceAtLeast(1)
    val heardDaysAgo: Int get() = if (lastPlayedMs > 0L) 0 else -1
}

/**
 * Recency-weighted taste snapshot derived only from on-device data.
 * Every signal in [snapshot] is computed deterministically, so tests can pin timestamps.
 */
data class TasteSnapshot(
    val nowMs: Long,
    val hourOfDay: Int,
    val trackSignals: Map<String, TrackSignal>,
    val artistWeights: Map<String, Double>,
    val artistPlayCounts: Map<String, Int>,
    val favouriteArtists: List<String>,
    val genreWeights: Map<MusicGenre, Double>,
    val languageWeights: Map<MusicLanguage, Double>,
    val hourListeningMs: List<Long>,
    val sessionEvents: List<PlayRecord>,
    val recentTrackKeys: List<String>,
    val skipTrackPenalties: Map<String, Double>,
    val skipArtistPenalties: Map<String, Double>,
    val totalListeningMs: Long,
    val totalPlays: Int,
    val activeDays: Int,
    val nightShare: Double,
    val topGenres: List<MusicGenre>,
    val topLanguages: List<MusicLanguage>,
    val topArtists: List<String>,
    val explicitPreferredLanguages: Set<MusicLanguage>,
    val explicitPreferredGenres: Set<MusicGenre>,
    val dayPartListeningMs: List<Long> = List(4) { 0L },
    val weekendShare: Double = 0.0,
    val artistNames: Map<String, String> = emptyMap(),
    val artistNeighbors: Map<String, Map<String, Double>> = emptyMap(),
    val trackTransitions: Map<String, Map<String, Double>> = emptyMap(),
    val forgottenKeys: Set<String> = emptySet(),
    val durableDays: Map<String, Int> = emptyMap(),
    val artistHours: Map<String, DoubleArray> = emptyMap(),
    val genreHours: Map<MusicGenre, DoubleArray> = emptyMap(),
    val recentRecordings: Map<String, PlayRecord> = emptyMap(),
    val rotation: RotationHistory = RotationHistory(),
) {
    val isColdStart: Boolean get() = totalPlays == 0 && trackSignals.isEmpty()
    val nightListener: Boolean get() = nightShare >= 0.22 || hourOfDay >= 21 || hourOfDay <= 4

    fun artistAffinity(rawArtist: String): Double {
        val parts = RecommendationEngine.splitArtistTokens(rawArtist)
        if (parts.isEmpty()) return 0.0
        return parts.maxOfOrNull { artistWeights[it] ?: 0.0 } ?: 0.0
    }

    fun artistSkipPenalty(rawArtist: String): Double {
        val parts = RecommendationEngine.splitArtistTokens(rawArtist)
        if (parts.isEmpty()) return 0.0
        return parts.maxOfOrNull { skipArtistPenalties[it] ?: 0.0 } ?: 0.0
    }

    fun signal(track: Track): TrackSignal? = trackSignals[RecommendationEngine.trackKey(track)]

    fun isKnownArtist(track: Track): Boolean =
        RecommendationEngine.splitArtistTokens(track.artist.name).any { (artistPlayCounts[it] ?: 0) > 0 }

    /** Smoothed candidate-specific time preference. A single play is weak evidence. */
    fun contextMatch(track: Track, hour: Int, tags: TrackTags = TasteTagger.tagsFor(track)): Double {
        if (hour !in 0..23) return 0.0
        val part = TasteEngine.dayPart(hour)
        fun evidence(weights: DoubleArray?): Double {
            if (weights == null) return 0.0
            return weights[part] / (weights.sum() + 2.0)
        }
        val artist = evidence(artistHours[RecommendationEngine.primaryArtistKey(track.artist.name)])
        val genre = tags.genres.maxOfOrNull { evidence(genreHours[it]) } ?: 0.0
        return 0.7 * artist + 0.3 * genre
    }

    fun coolingDown(track: Track): Boolean {
        val last = recentRecordings[DiscoveryRotation.recording(track)]
        if (last != null) return last.outcome.isSkip && nowMs - last.playedAtMs < TasteEngine.DAY_MS
        val signal = signal(track) ?: return false
        return signal.lastSkippedMs > 0L && signal.lastSkippedMs == signal.lastPlayedMs &&
            nowMs - signal.lastSkippedMs < TasteEngine.DAY_MS
    }

    fun trackSkipPenalty(track: Track): Double = skipTrackPenalties[RecommendationEngine.trackKey(track)] ?: 0.0

    private fun cosine(keys: Set<MusicGenre>, weights: Map<MusicGenre, Double>): Double {
        if (keys.isEmpty() || weights.isEmpty()) return 0.0
        var dot = 0.0
        var a = 0.0
        for (g in keys) {
            val w = weights[g] ?: 0.0
            dot += w
            a += 1.0
        }
        val b = weights.values.sumOf { it * it }
        if (a == 0.0 || b == 0.0) return 0.0
        return (dot / (kotlin.math.sqrt(a) * kotlin.math.sqrt(b))).coerceIn(0.0, 1.0)
    }

    /** 0..1 match between the track's inferred genres and the listener's recency-weighted genres. */
    fun genreMatch(track: Track, tags: TrackTags = TasteTagger.tagsFor(track)): Double = cosine(tags.genres, genreWeights)

    /** 0..1 match between the track's inferred languages and the listener's language weights. */
    fun languageMatch(track: Track, tags: TrackTags = TasteTagger.tagsFor(track)): Double {
        val langs = tags.languages
        if (langs.isEmpty() || languageWeights.isEmpty()) return 0.0
        val maxWeight = languageWeights.values.maxOrNull() ?: 0.0
        if (maxWeight <= 0.0) return 0.0
        val best = langs.maxOfOrNull { languageWeights[it] ?: 0.0 } ?: 0.0
        return (best / maxWeight).coerceIn(0.0, 1.0)
    }

    /** How strongly the listener's recent plays cluster around the current hour. */
    fun hourAffinity(hour: Int = hourOfDay): Double {
        if (hour !in 0..23) return 0.0
        val total = hourListeningMs.sum().coerceAtLeast(1L).toDouble()
        val sameBlock = hourListeningMs.indices
            .filter { circularHourDistance(it, hour) <= 2 }
            .sumOf { hourListeningMs[it] }
        return (sameBlock / total).coerceIn(0.0, 1.0)
    }

    fun hourListeningShare(hour: Int): Double {
        if (hour !in 0..23) return 0.0
        val total = hourListeningMs.sum().coerceAtLeast(1L).toDouble()
        return (hourListeningMs[hour] / total).coerceIn(0.0, 1.0)
    }

    /** 0..1 share of listening in the same day part (night, morning, afternoon, evening) as [hour]. */
    fun dayPartAffinity(hour: Int = hourOfDay): Double {
        if (hour !in 0..23) return 0.0
        val total = dayPartListeningMs.sum().coerceAtLeast(1L).toDouble()
        return (dayPartListeningMs[TasteEngine.dayPart(hour)] / total).coerceIn(0.0, 1.0)
    }

    /** How much the listener plays on weekends (or weekdays) relative to the current day. */
    fun weekendAffinity(nowMs: Long = this.nowMs): Double {
        val share = weekendShare.coerceIn(0.0, 1.0)
        return if (TasteEngine.isWeekend(nowMs)) share else 1.0 - share
    }

    /** Similarity to an artist heard in the same playlists or listening sessions as artists you play. */
    fun similarArtistAffinity(rawArtist: String): Double {
        val tokens = RecommendationEngine.splitArtistTokens(rawArtist)
        if (tokens.isEmpty()) return 0.0
        var best = 0.0
        for ((artist, weight) in artistWeights) {
            if (weight <= 0.0 || artist in tokens) continue
            val neighbors = artistNeighbors[artist] ?: continue
            for (token in tokens) {
                val edge = neighbors[token] ?: continue
                val contribution = edge * (weight / (weight + 1.5))
                if (contribution > best) best = contribution
            }
        }
        return best.coerceIn(0.0, 1.0)
    }

    /** Edge strength between two artists from local playlists and sessions, 0..1. */
    fun artistNeighborScore(rawFrom: String, rawTo: String): Double {
        val fromKeys = RecommendationEngine.splitArtistTokens(rawFrom)
        val toKeys = RecommendationEngine.splitArtistTokens(rawTo)
        if (fromKeys.isEmpty() || toKeys.isEmpty()) return 0.0
        var best = 0.0
        for (from in fromKeys) {
            val neighbors = artistNeighbors[from] ?: continue
            for (to in toKeys) {
                val edge = neighbors[to] ?: 0.0
                if (edge > best) best = edge
            }
        }
        return best
    }

    /** Display names of artists that co-occur with [rawArtist] in playlists or sessions. */
    fun neighborArtists(rawArtist: String, limit: Int = 2): List<String> {
        val keys = RecommendationEngine.splitArtistTokens(rawArtist)
        if (keys.isEmpty()) return emptyList()
        val merged = LinkedHashMap<String, Double>()
        for (key in keys) {
            artistNeighbors[key]?.forEach { (neighbor, weight) ->
                if (neighbor !in keys) merged[neighbor] = maxOf(merged[neighbor] ?: 0.0, weight)
            }
        }
        return merged.entries.sortedByDescending { it.value }.take(limit)
            .mapNotNull { artistNames[it.key]?.takeIf { name -> name.isNotBlank() } ?: it.key }
    }

    /** How likely [to] followed [from] in past sessions or playlists, 0..1. */
    fun transitionBetween(from: Track, to: Track): Double {
        val fromKey = RecommendationEngine.trackKey(from)
        val toKey = RecommendationEngine.trackKey(to)
        if (fromKey == toKey) return 0.0
        val trackEdge = trackTransitions[fromKey]?.get(toKey) ?: 0.0
        val artistEdge = artistNeighborScore(from.artist.name, to.artist.name) * 0.65
        return maxOf(trackEdge, artistEdge).coerceIn(0.0, 1.0)
    }

    /** Transition strength from the latest session tracks to [track], 0..1. */
    fun sessionTransitionScore(track: Track): Double {
        if (sessionEvents.isEmpty()) return 0.0
        var best = 0.0
        for (event in sessionEvents.takeLast(3)) {
            val edge = transitionBetween(event.track, track)
            if (edge > best) best = edge
        }
        return best
    }

    private fun circularHourDistance(a: Int, b: Int): Int {
        val raw = kotlin.math.abs(a - b)
        return minOf(raw, 24 - raw)
    }
}

/**
 * Builds [TasteSnapshot] from listening state, play events, favourites, playlists and search history.
 *
 * - Recency: every event decays with a 14-day half-life.
 * - Completion: longer listens weigh more; early skips never add positive affinity.
 * - Skips: instant skips and early skips create decaying track and artist penalties.
 * - Time: listening time is bucketed by hour-of-day to learn temporal context.
 * - Sessions: the latest play session is exposed for session-based recommendations.
 * - Explicit prefs: language and genre choices work even before any plays exist.
 * - Pause history: events, skips, sessions and search hints are ignored when history is paused.
 */
object TasteEngine {
    const val DAY_MS = 86_400_000L
    const val HOUR_MS = 3_600_000L
    const val WEEK_MS = 7L * DAY_MS
    const val HALF_LIFE_DAYS = 14.0
    const val NIGHT_START_HOUR = 21
    const val EVENING_START_HOUR = 19
    const val SESSION_GAP_MS = 30L * 60L * 1000L
    private const val THIRTY_DAYS_MS = 30L * DAY_MS
    private const val MAX_EVENT_AGE_DAYS = 365.0

    /** Day part index: 0 night (22-4), 1 morning (5-11), 2 afternoon (12-16), 3 evening (17-21). */
    fun dayPart(hour: Int): Int = when (hour) {
        in 5..11 -> 1
        in 12..16 -> 2
        in 17..21 -> 3
        else -> 0
    }

    fun isWeekendDayOfWeek(dayOfWeek: Int): Boolean = dayOfWeek == 1 || dayOfWeek == 7

    /** True on Saturday and Sunday. Epoch day 0 (1970-01-01) was a Thursday. */
    fun isWeekend(nowMs: Long): Boolean {
        val index = (((dayKey(nowMs) + 4L) % 7L) + 7L) % 7L
        return index == 0L || index == 6L
    }

    fun dayKey(nowMs: Long): Long = nowMs / DAY_MS
    fun weekKey(nowMs: Long): Long = nowMs / WEEK_MS
    fun yearFor(nowMs: Long): Int = 1970 + (dayKey(nowMs) / 365.2425).toInt()

    fun decay(ageMs: Long): Double {
        val days = (ageMs.coerceAtLeast(0L) / DAY_MS.toDouble()).coerceAtMost(MAX_EVENT_AGE_DAYS)
        return 2.0.pow(-days / HALF_LIFE_DAYS)
    }

    fun snapshot(
        listening: Listening,
        events: List<PlayRecord> = emptyList(),
        nowMs: Long,
        hourOfDay: Int = -1,
        durable: List<DurableTrack> = emptyList(),
        rotation: RotationHistory = RotationHistory(),
        artistGenres: Map<String, Set<String>> = emptyMap(),
    ): TasteSnapshot {
        val historyOn = !listening.pauseHistory
        val artistWeights = LinkedHashMap<String, Double>()
        val artistNames = LinkedHashMap<String, String>()
        val artistPlayCounts = LinkedHashMap<String, Int>()
        val genreWeights = LinkedHashMap<MusicGenre, Double>()
        val languageWeights = LinkedHashMap<MusicLanguage, Double>()
        val trackSignals = LinkedHashMap<String, TrackSignal>()
        val skipTrackPenalties = LinkedHashMap<String, Double>()
        val skipArtistPenalties = LinkedHashMap<String, Double>()
        val hourListeningMs = MutableList(24) { 0L }
        val dayPartListeningMs = MutableList(4) { 0L }
        var weekendMs = 0L
        var weekdayMs = 0L
        val playMsOld = HashMap<String, Long>()
        val playMsRecent = HashMap<String, Long>()
        val artistHours = mutableMapOf<String, DoubleArray>()
        val genreHours = mutableMapOf<MusicGenre, DoubleArray>()
        val recentRecordings = mutableMapOf<String, PlayRecord>()
        val durableDays = mutableMapOf<String, Int>()
        val tagsByKey = mutableMapOf<String, TrackTags>()
        fun tagsFor(track: Track) = tagsByKey.getOrPut(RecommendationEngine.trackKey(track)) { TasteTagger.tagsFor(track, artistGenres) }

        val preferredLanguages = listening.preferredLanguages.mapNotNull { MusicLanguage.fromKey(it) }.toSet()
        val preferredGenres = listening.preferredGenres.mapNotNull { MusicGenre.fromKey(it) }.toSet()
        for (language in preferredLanguages) languageWeights[language] = (languageWeights[language] ?: 0.0) + 3.0
        for (genre in preferredGenres) genreWeights[genre] = (genreWeights[genre] ?: 0.0) + 3.0

        fun bumpArtist(raw: String, delta: Double, countPlay: Boolean = false) {
            if (delta <= 0.0) return
            for (segment in splitArtistSegments(raw)) {
                val key = RecommendationEngine.normalizeArtistKey(segment)
                if (key.length < 2 || key in JUNK_ARTISTS) continue
                artistWeights[key] = (artistWeights[key] ?: 0.0) + delta
                artistNames.putIfAbsent(key, segment)
                if (countPlay) artistPlayCounts[key] = (artistPlayCounts[key] ?: 0) + 1
            }
        }

        fun bumpGenres(tags: TrackTags, delta: Double) {
            for (genre in tags.genres) genreWeights[genre] = (genreWeights[genre] ?: 0.0) + delta
            for (language in tags.languages) languageWeights[language] = (languageWeights[language] ?: 0.0) + delta
        }

        // Discovery style picked during setup is an explicit hint and works without history.
        listening.discoveryQuery()?.let { styleQuery ->
            val styleText = styleQuery.removeSuffix(" music")
            val tags = TasteTagger.tagsFor(styleText)
            for (g in tags.genres) genreWeights[g] = (genreWeights[g] ?: 0.0) + 1.5
            for (l in tags.languages) languageWeights[l] = (languageWeights[l] ?: 0.0) + 1.5
        }

        // Explicit favourites carry strong, intentional weight (capped per artist for balance).
        val favCounts = HashMap<String, Int>()
        val favouriteTrackKeys = HashSet<String>()
        for (track in listening.favourites) {
            if (track.availability == Availability.MetadataOnly || listening.isHidden(track)) continue
            val key = RecommendationEngine.trackKey(track)
            favouriteTrackKeys += key
            val primary = RecommendationEngine.primaryArtistKey(track.artist.name)
            val seen = favCounts[primary] ?: 0
            if (seen < 4) {
                bumpArtist(track.artist.name, 3.5 / (1.0 + seen * 0.35))
                favCounts[primary] = seen + 1
            }
            val tags = tagsFor(track)
            bumpGenres(tags, 0.6)
            val existing = trackSignals[key]
            trackSignals[key] = (existing ?: TrackSignal(track = track)).let {
                it.copy(track = track, favourite = true, weightedScore = it.weightedScore + 2.0)
            }
        }

        // Saved and imported playlists add a softer signal, damped by list size.
        val playlistArtistCounts = HashMap<String, Int>()
        val playlistGenreCounts = HashMap<MusicGenre, Int>()
        val playlistLanguageCounts = HashMap<MusicLanguage, Int>()
        for (playlist in listening.playlists) {
            val size = playlist.tracks.size.coerceAtLeast(1)
            val damp = 1.0 / ln(2.0 + size.toDouble())
            val listTags = TasteTagger.tagsFor(listOfNotNull(playlist.name, playlist.description).joinToString(" "))
            for (g in listTags.genres) {
                if ((playlistGenreCounts[g] ?: 0) < 4) {
                    genreWeights[g] = (genreWeights[g] ?: 0.0) + 1.1 * damp
                    playlistGenreCounts[g] = (playlistGenreCounts[g] ?: 0) + 1
                }
            }
            for (l in listTags.languages) {
                if ((playlistLanguageCounts[l] ?: 0) < 4) {
                    languageWeights[l] = (languageWeights[l] ?: 0.0) + 1.1 * damp
                    playlistLanguageCounts[l] = (playlistLanguageCounts[l] ?: 0) + 1
                }
            }
            for (track in playlist.tracks) {
                if (track.availability == Availability.MetadataOnly || listening.isHidden(track)) continue
                val key = RecommendationEngine.trackKey(track)
                val primary = RecommendationEngine.primaryArtistKey(track.artist.name)
                val seen = playlistArtistCounts[primary] ?: 0
                if (seen < 3) {
                    bumpArtist(track.artist.name, 0.9 * damp / (1.0 + seen * 0.4))
                    playlistArtistCounts[primary] = seen + 1
                }
                bumpGenres(tagsFor(track), 0.3 * damp)
                val existing = trackSignals[key]
                trackSignals[key] = (existing ?: TrackSignal(track = track)).let {
                    it.copy(
                        track = track,
                        playlistAdds = it.playlistAdds + 1,
                        weightedScore = it.weightedScore + 0.35 * damp,
                    )
                }
            }
        }

        val positiveForSessions = ArrayList<PlayRecord>()
        var totalListeningMs = 0L
        var totalPlays = 0
        val activeDays = HashSet<Long>()
        var nightMs = 0L
        val ordered = if (historyOn) events.sortedBy { it.playedAtMs } else emptyList()

        for (event in ordered) {
            val track = event.track
            if (track.availability == Availability.MetadataOnly || listening.isHidden(track)) continue
            val key = RecommendationEngine.trackKey(track)
            val ageMs = nowMs - event.playedAtMs
            if (ageMs > MAX_EVENT_AGE_DAYS.toLong() * DAY_MS) continue
            if (ageMs < 0L) continue
            recentRecordings[DiscoveryRotation.recording(track)] = event
            val decay = decay(ageMs)
            val playMs = event.playTimeMs.coerceAtLeast(0L)
            val hour = event.hourOfDay.coerceIn(-1, 23)
            val existing = trackSignals[key] ?: TrackSignal(track = track, firstPlayedMs = event.playedAtMs)
            val aggregate = existing.copy(
                track = if (existing.firstPlayedMs == 0L || event.playedAtMs < existing.firstPlayedMs) track else existing.track,
                firstPlayedMs = if (existing.firstPlayedMs == 0L) event.playedAtMs else minOf(existing.firstPlayedMs, event.playedAtMs),
                lastPlayedMs = maxOf(existing.lastPlayedMs, event.playedAtMs),
                favourite = existing.favourite || key in favouriteTrackKeys,
            )

            if (event.outcome.isSkip) {
                val base = if (event.outcome == ListenOutcome.InstantSkip) 3.2 else 1.7
                val penalty = base * max(decay, 0.35)
                skipTrackPenalties[key] = max(skipTrackPenalties[key] ?: 0.0, penalty)
                for (token in RecommendationEngine.splitArtistTokens(track.artist.name)) {
                    val delta = if (event.outcome == ListenOutcome.InstantSkip) 0.55 else 0.28
                    skipArtistPenalties[token] = ((skipArtistPenalties[token] ?: 0.0) + delta * max(decay, 0.35)).coerceAtMost(2.4)
                }
                trackSignals[key] = aggregate.copy(skips = aggregate.skips + 1, lastSkippedMs = event.playedAtMs)
                continue
            }

            // A later positive play releases a skip cooldown for this recording.
            skipTrackPenalties.remove(key)
            val completion = when {
                track.durationMs > 0L -> (playMs / track.durationMs.toDouble()).coerceIn(0.0, 1.0)
                event.outcome == ListenOutcome.Complete -> 1.0
                event.outcome == ListenOutcome.Substantial -> 0.75
                event.outcome == ListenOutcome.Partial -> 0.4
                else -> 0.5
            }
            val quality = 0.35 + 0.65 * completion
            val w = decay * quality * (if (event.isReplay) 1.2 else 1.0)
            val completed = event.outcome == ListenOutcome.Complete ||
                event.outcome == ListenOutcome.Substantial ||
                completion >= 0.6
            trackSignals[key] = aggregate.copy(
                plays = aggregate.plays + 1,
                totalPlayMs = aggregate.totalPlayMs + playMs,
                peakCompletion = max(aggregate.peakCompletion, completion),
                completions = aggregate.completions + if (completed) 1 else 0,
                repeats = aggregate.repeats + if (event.isReplay) 1 else 0,
                weightedScore = aggregate.weightedScore + w,
                nightPlays = aggregate.nightPlays + if (hour >= NIGHT_START_HOUR || hour in 0..4) 1 else 0,
            )
            if (!historyOn) continue
            bumpArtist(track.artist.name, w * 1.15, countPlay = true)
            val tags = tagsFor(track)
            bumpGenres(tags, w * 0.85)
            if (hour in 0..23 && completed) {
                val part = dayPart(hour)
                val primary = RecommendationEngine.primaryArtistKey(track.artist.name)
                if (primary.isNotEmpty()) artistHours.getOrPut(primary) { DoubleArray(4) }[part] += w
                for (g in tags.genres) if (g != MusicGenre.World) genreHours.getOrPut(g) { DoubleArray(4) }[part] += w
            }
            // Dampen skipped-artist cooldown when the listener actually finishes that artist's track.
            for (token in RecommendationEngine.splitArtistTokens(track.artist.name)) {
                val current = skipArtistPenalties[token] ?: continue
                val next = current * 0.7
                if (next < 0.15) skipArtistPenalties.remove(token) else skipArtistPenalties[token] = next
            }
            if (hour in 0..23) {
                val decayedMs = (playMs * decay).toLong()
                hourListeningMs[hour] += decayedMs
                dayPartListeningMs[dayPart(hour)] += decayedMs
                if (hour >= NIGHT_START_HOUR || hour in 0..4) nightMs += decayedMs
            }
            val eventWeekend = if (event.dayOfWeek in 1..7) isWeekendDayOfWeek(event.dayOfWeek) else isWeekend(event.playedAtMs)
            if (eventWeekend) weekendMs += playMs else weekdayMs += playMs
            if (event.playedAtMs >= nowMs - THIRTY_DAYS_MS) {
                playMsRecent[key] = (playMsRecent[key] ?: 0L) + playMs
            } else {
                playMsOld[key] = (playMsOld[key] ?: 0L) + playMs
            }
            totalListeningMs += playMs
            totalPlays += 1
            activeDays += event.playedAtMs / DAY_MS
            positiveForSessions += event
        }

        // A slower signal for music that stayed relevant on different days. Never manufacture
        // play events, transitions, session timestamps or additional completions from aggregates.
        if (historyOn) {
            val support = mutableMapOf<String, Double>()
            for ((track, days, last) in durable) {
                if (days < 2 || !track.hasPlaybackSource() || listening.isHidden(track)) continue
                val age = nowMs - last
                if (age !in 0..365L * DAY_MS) continue
                val key = RecommendationEngine.trackKey(track)
                val previous = trackSignals[key] ?: TrackSignal(track)
                if (previous.lastSkippedMs >= last || previous.lastPlayedMs > last) continue
                durableDays[key] = days
                val primary = RecommendationEngine.primaryArtistKey(track.artist.name)
                val strength = ln(1.0 + days) * 2.0.pow(-age.toDouble() / (180L * DAY_MS))
                val bonus = minOf(strength, 3.0 - (support[primary] ?: 0.0))
                if (bonus > 0.0) {
                    support[primary] = (support[primary] ?: 0.0) + bonus
                    bumpArtist(track.artist.name, bonus)
                    bumpGenres(tagsFor(track), bonus * 0.55)
                }
                if (primary.isNotEmpty()) artistPlayCounts.putIfAbsent(primary, 1)
                trackSignals[key] = previous.copy(lastPlayedMs = last,
                    weightedScore = previous.weightedScore + minOf(strength, 2.0))
            }
            for (query in listening.searchHistory.take(12)) {
                val tags = TasteTagger.tagsFor(query)
                for (g in tags.genres) genreWeights[g] = (genreWeights[g] ?: 0.0) + 0.45
                for (l in tags.languages) languageWeights[l] = (languageWeights[l] ?: 0.0) + 0.45
                val normalized = RecommendationEngine.normalizeArtistKey(query)
                val artistTokens = RecommendationEngine.splitArtistTokens(query)
                if (artistTokens.isNotEmpty()) {
                    val head = artistTokens.first()
                    if ((artistWeights[head] ?: 0.0) > 0.0) {
                        artistWeights[head] = (artistWeights[head] ?: 0.0) + 0.5
                    }
                }
                if (normalized.isEmpty()) continue
            }
        }

        // Co-occurrence edges and sequence transitions stay on the device.
        val trackTransitionsRaw = LinkedHashMap<String, LinkedHashMap<String, Double>>()
        val artistNeighborsRaw = LinkedHashMap<String, LinkedHashMap<String, Double>>()
        if (historyOn) {
            fun bumpEdge(map: LinkedHashMap<String, LinkedHashMap<String, Double>>, from: String, to: String, weight: Double) {
                if (from.isEmpty() || to.isEmpty() || from == to || weight <= 0.0) return
                val inner = map.getOrPut(from) { LinkedHashMap() }
                inner[to] = (inner[to] ?: 0.0) + weight
            }
            fun bumpArtistPair(a: String, b: String, weight: Double) {
                if (a.isEmpty() || b.isEmpty() || a == b || weight <= 0.0) return
                bumpEdge(artistNeighborsRaw, a, b, weight)
                bumpEdge(artistNeighborsRaw, b, a, weight)
            }
            fun displayArtist(key: String, raw: String) {
                if (key.isNotEmpty()) artistNames.putIfAbsent(key, raw.trim())
            }
            for (playlist in listening.playlists) {
                val tracks = playlist.tracks.filter { !listening.isHidden(it) }.take(200)
                if (tracks.size < 2) continue
                val weight = 1.0 / ln(2.0 + tracks.size.toDouble())
                val keys = tracks.mapNotNull { track ->
                    val primary = RecommendationEngine.primaryArtistKey(track.artist.name)
                    if (primary.isEmpty()) null else {
                        displayArtist(primary, track.artist.name)
                        primary
                    }
                }.distinct()
                for (i in keys.indices) {
                    for (j in i + 1 until keys.size) bumpArtistPair(keys[i], keys[j], weight)
                }
            }
            val bySession = LinkedHashMap<Long, MutableList<PlayRecord>>()
            var implicitSession = 0L
            var lastPlayedAt = Long.MIN_VALUE
            val positiveOrdered = positiveForSessions.sortedBy { it.playedAtMs }
            for (event in positiveOrdered) {
                if (listening.isHidden(event.track)) continue
                val sid = if (event.sessionId > 0L) event.sessionId else {
                    if (lastPlayedAt == Long.MIN_VALUE || event.playedAtMs - lastPlayedAt > SESSION_GAP_MS) implicitSession -= 1L
                    implicitSession
                }
                lastPlayedAt = event.playedAtMs
                bySession.getOrPut(sid) { ArrayList() } += event
            }
            for ((_, seq) in bySession) {
                val orderedSeq = seq.sortedBy { it.playedAtMs }
                for (i in orderedSeq.indices) {
                    val cur = orderedSeq[i]
                    val curArtist = RecommendationEngine.primaryArtistKey(cur.track.artist.name)
                    displayArtist(curArtist, cur.track.artist.name)
                    if (i == 0) continue
                    val prev = orderedSeq[i - 1]
                    if (cur.playedAtMs - prev.playedAtMs > SESSION_GAP_MS) continue
                    val prevKey = RecommendationEngine.trackKey(prev.track)
                    val curKey = RecommendationEngine.trackKey(cur.track)
                    bumpEdge(trackTransitionsRaw, prevKey, curKey, 1.0)
                    val prevArtist = RecommendationEngine.primaryArtistKey(prev.track.artist.name)
                    displayArtist(prevArtist, prev.track.artist.name)
                    bumpArtistPair(prevArtist, curArtist, 0.9)
                }
            }
        }
        fun normalizedEdges(raw: LinkedHashMap<String, LinkedHashMap<String, Double>>, cap: Int): Map<String, Map<String, Double>> {
            if (raw.isEmpty()) return emptyMap()
            val out = LinkedHashMap<String, Map<String, Double>>()
            for ((from, inner) in raw) {
                val max = inner.values.maxOrNull()?.takeIf { it > 0.0 } ?: continue
                out[from] = inner.entries.sortedByDescending { it.value }.take(cap)
                    .associate { it.key to (it.value / max).coerceIn(0.0, 1.0) }
            }
            return out
        }
        val artistNeighbors = normalizedEdges(artistNeighborsRaw, 12)
        val transitions = normalizedEdges(trackTransitionsRaw, 8)
        val forgottenKeys = if (!historyOn) emptySet() else playMsOld.filter { (key, oldMs) ->
            oldMs >= 180_000L && (playMsRecent[key] ?: 0L) < oldMs * 0.2
        }.keys + durableDays.keys.filter { (trackSignals[it]?.lastPlayedMs ?: nowMs) < nowMs - THIRTY_DAYS_MS }

        // Latest session: explicit session ids win; otherwise cluster recent positive plays by 30-minute gaps.
        val sessionEvents: List<PlayRecord> = if (!historyOn) emptyList() else {
            val withSession = positiveForSessions.filter { it.sessionId > 0L }
            val latestSessionId = withSession.maxOfOrNull { it.sessionId }
            if (latestSessionId != null) {
                positiveForSessions.filter { it.sessionId == latestSessionId }
                    .sortedBy { it.playedAtMs }
                    .takeLast(12)
            } else {
                val sorted = positiveForSessions.sortedBy { it.playedAtMs }
                val latest = sorted.lastOrNull()
                if (latest == null) emptyList() else {
                    val out = ArrayList<PlayRecord>()
                    var cursor = latest.playedAtMs
                    for (event in sorted.asReversed()) {
                        if (cursor - event.playedAtMs > SESSION_GAP_MS && out.isNotEmpty()) break
                        out += event
                        cursor = event.playedAtMs
                    }
                    out.reversed().takeLast(12)
                }
            }
        }

        // Recent track keys ordered newest first.
        val recentOrdered = if (historyOn) {
            positiveForSessions.asReversed().asSequence().map { RecommendationEngine.trackKey(it.track) }.distinct().take(40).toList()
        } else emptyList()

        val topArtists = artistWeights.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .mapNotNull { artistNames[it.key] }
            .take(12)

        return TasteSnapshot(
            nowMs = nowMs,
            hourOfDay = hourOfDay,
            trackSignals = trackSignals,
            artistWeights = artistWeights,
            artistPlayCounts = artistPlayCounts,
            favouriteArtists = topArtists,
            genreWeights = genreWeights,
            languageWeights = languageWeights,
            hourListeningMs = hourListeningMs,
            sessionEvents = sessionEvents,
            recentTrackKeys = if (historyOn) recentOrdered else emptyList(),
            skipTrackPenalties = skipTrackPenalties,
            skipArtistPenalties = skipArtistPenalties,
            totalListeningMs = totalListeningMs,
            totalPlays = totalPlays,
            activeDays = activeDays.size,
            nightShare = if (totalListeningMs > 0L && historyOn) (nightMs.toDouble() / totalListeningMs).coerceIn(0.0, 1.0) else 0.0,
            topGenres = genreWeights.entries.sortedByDescending { it.value }.map { it.key }.take(8),
            topLanguages = languageWeights.entries.sortedByDescending { it.value }.map { it.key }.take(6),
            topArtists = topArtists,
            explicitPreferredLanguages = preferredLanguages,
            explicitPreferredGenres = preferredGenres,
            dayPartListeningMs = dayPartListeningMs,
            weekendShare = if (weekendMs + weekdayMs > 0L && historyOn) {
                (weekendMs.toDouble() / (weekendMs + weekdayMs).toDouble()).coerceIn(0.0, 1.0)
            } else 0.0,
            artistNames = artistNames.toMap(),
            artistNeighbors = artistNeighbors,
            trackTransitions = transitions,
            forgottenKeys = forgottenKeys,
            durableDays = durableDays,
            artistHours = artistHours,
            genreHours = genreHours,
            recentRecordings = recentRecordings,
            rotation = if (historyOn) rotation else RotationHistory(),
        )
    }

    private val JUNK_ARTISTS = setOf("youtube", "spotify", "device", "unknown", "various artists", "music", "vevo")

    private fun splitArtistSegments(raw: String): List<String> =
        raw.replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
            .split(Regex("""\s*(?:,|&|\bfeat\.?\b|\bft\.?\b|\bx\b)\s*""", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
}
