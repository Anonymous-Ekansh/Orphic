package org.aura.core

/**
 * Curated global moods for Orphic's dedicated Mood stations.
 * Each mood owns a rotating pool of region-neutral multi-genre queries so tapping a mood
 * opens a fresh playable mix directly instead of redirecting to Search.
 */
enum class Mood(
    val id: String,
    val label: String,
    val tagline: String,
    val queries: List<String>,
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
    );

    /** Returns [count] distinct queries rotated by [round] so refreshing delivers fresh songs. */
    fun queriesFor(round: Int = 0, count: Int = 2): List<String> {
        if (queries.isEmpty()) return emptyList()
        val take = count.coerceIn(1, queries.size)
        val start = ((round % queries.size) + queries.size) % queries.size
        return List(take) { offset -> queries[(start + offset) % queries.size] }
    }
}
