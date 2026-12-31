package org.aura.core

/**
 * Curated global moods for Orphic's dedicated Mood stations.
 * Each mood owns a rotating pool of region-neutral multi-genre queries plus preferred/excluded
 * genre tags so Mood stations can verify tracks whenever artist genres are cached.
 */
enum class Mood(
    val id: String,
    val label: String,
    val tagline: String,
    val queries: List<String>,
    val preferredGenres: Set<String> = emptySet(),
    val excludedGenres: Set<String> = emptySet(),
) {
    FeelGood(
        id = "feel_good",
        label = "Feel good",
        tagline = "Bright, upbeat songs to lift the room.",
        queries = listOf(
            "feel good upbeat pop hits",
            "happy indie pop songs",
            "sunny groove funk pop",
            "uplifting alt pop songs",
        ),
        preferredGenres = setOf("pop", "indie pop", "funk", "disco", "dance-pop", "soul"),
        excludedGenres = setOf("death metal", "black metal", "doom metal", "funeral doom"),
    ),
    Focus(
        id = "focus",
        label = "Focus",
        tagline = "Steady rhythms for deep work and flow.",
        queries = listOf(
            "instrumental focus beats",
            "deep concentration lo-fi instrumental",
            "minimal electronic study music",
            "soft ambient piano focus",
        ),
        preferredGenres = setOf("ambient", "lo-fi", "instrumental", "minimal", "classical", "electronic", "downtempo"),
        excludedGenres = setOf("heavy metal", "death metal", "trap", "gangsta rap", "punk rock", "hardcore"),
    ),
    Chill(
        id = "chill",
        label = "Chill",
        tagline = "Soft grooves and easy evenings.",
        queries = listOf(
            "chill indie r&b songs",
            "laid back bedroom pop",
            "mellow evening acoustic songs",
            "smooth downtempo neo soul",
        ),
        preferredGenres = setOf("r&b", "contemporary r&b", "indie", "dream pop", "neo soul", "downtempo", "bedroom pop"),
        excludedGenres = setOf("death metal", "hardcore punk", "dubstep", "thrash metal"),
    ),
    Workout(
        id = "workout",
        label = "Workout",
        tagline = "High-energy tracks built to move.",
        queries = listOf(
            "high energy workout hip hop",
            "upbeat gym electronic hits",
            "fast tempo running songs",
            "energetic rock workout anthems",
        ),
        preferredGenres = setOf("hip-hop", "electronic", "house", "hard rock", "drum and bass", "edm", "rap", "trap"),
        excludedGenres = setOf("ambient", "lullaby", "new age", "sleep"),
    ),
    Romance(
        id = "romance",
        label = "Romance",
        tagline = "Warm melodies and late-night closeness.",
        queries = listOf(
            "romantic r&b love songs",
            "soft indie love ballads",
            "warm acoustic love songs",
            "dreamy slow dance pop songs",
        ),
        preferredGenres = setOf("r&b", "contemporary r&b", "soul", "indie pop", "ballad", "soft rock", "acoustic"),
        excludedGenres = setOf("death metal", "thrash metal", "hardcore punk", "dubstep"),
    ),
    Party(
        id = "party",
        label = "Party",
        tagline = "Loud hooks and dancefloor energy.",
        queries = listOf(
            "dancefloor party pop hits",
            "house electronic club anthems",
            "upbeat hip hop party tracks",
            "funk disco dance hits",
        ),
        preferredGenres = setOf("dance-pop", "house", "electronic", "hip-hop", "disco", "funk", "edm"),
        excludedGenres = setOf("ambient", "classical", "lullaby", "funeral doom"),
    ),
    RainyDay(
        id = "rainy_day",
        label = "Rainy day",
        tagline = "Quiet chords for overcast skies.",
        queries = listOf(
            "rainy day indie acoustic songs",
            "cozy mellow folk songs",
            "soft piano atmospheric songs",
            "dreamy melancholic indie pop",
        ),
        preferredGenres = setOf("indie folk", "folk", "indie rock", "dream pop", "ambient", "acoustic", "piano"),
        excludedGenres = setOf("dubstep", "thrash metal", "hardcore", "edm"),
    ),
    LateDrive(
        id = "late_drive",
        label = "Late drive",
        tagline = "Night roads, synth glow and bass.",
        queries = listOf(
            "synthwave night drive songs",
            "late night atmospheric r&b",
            "alt pop midnight cruise",
            "melodic electronic night drive",
        ),
        preferredGenres = setOf("synthwave", "synth-pop", "contemporary r&b", "electronic", "dream pop", "neo-psychedelia"),
        excludedGenres = setOf("lullaby", "children's music", "bluegrass"),
    ),
    Sleep(
        id = "sleep",
        label = "Sleep",
        tagline = "Slow, gentle soundscapes to drift off.",
        queries = listOf(
            "ambient sleep piano music",
            "peaceful nocturnal ambient soundscapes",
            "calm soft acoustic lullabies",
            "quiet warm synthesizer sleep",
        ),
        preferredGenres = setOf("ambient", "classical", "piano", "new age", "acoustic", "downtempo"),
        excludedGenres = setOf("metal", "heavy metal", "hard rock", "punk rock", "alternative rock", "garage rock", "trap", "punk", "hardcore", "dubstep", "rap"),
    ),
    Morning(
        id = "morning",
        label = "Morning",
        tagline = "Fresh acoustics to start the day.",
        queries = listOf(
            "morning coffee indie folk",
            "warm sunrise acoustic songs",
            "easy upbeat morning pop",
            "bright soul morning grooves",
        ),
        preferredGenres = setOf("indie folk", "folk", "pop", "soul", "indie pop", "acoustic", "soft rock"),
        excludedGenres = setOf("death metal", "black metal", "dubstep", "industrial"),
    );

    /** Returns [count] distinct queries rotated by [round] so refreshing delivers fresh songs. */
    fun queriesFor(round: Int = 0, count: Int = 2): List<String> {
        if (queries.isEmpty()) return emptyList()
        val take = count.coerceIn(1, queries.size)
        val start = ((round % queries.size) + queries.size) % queries.size
        return List(take) { offset -> queries[(start + offset) % queries.size] }
    }

    /**
     * Scores how well an artist's cached genres match this mood.
     * Returns `0.0` when genres are unknown (neutral — never drops un-tagged songs).
     */
    fun genreAlignment(artistGenres: Set<String>): Double {
        if (artistGenres.isEmpty()) return 0.0
        var bonus = 0.0
        var penalty = 0.0
        for (raw in artistGenres) {
            val g = TasteProfileV3.normalizeGenre(raw)
            if (preferredGenres.any { g == it || g.contains(it) }) bonus += 0.65
            if (excludedGenres.any { g == it || g.contains(it) }) penalty += 1.4
        }
        return (bonus.coerceAtMost(1.3) - penalty.coerceAtMost(2.8))
    }
}
