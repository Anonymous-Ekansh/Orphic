package org.aura.core

/** Fast, in-memory suggestions from material already available on the device. */
internal fun shelfDisplayTitle(raw: String, maxChars: Int = 34): String {
    var s = raw.trim()
    val pipe = s.indexOf(" | ")
    if (pipe > 0) s = s.substring(0, pipe)
    repeat(2) {
        s = s.replace(Regex("""\s*[(\[（【][^\])）】]*[)\]）】]"""), " ")
    }
    s = s.replace(
        Regex("""\s+[-–—]\s+.*(version|unplugged|remix|remaster|acoustic|live|radio edit|slowed|reverb|lofi|lo-fi|from\s).*$""", RegexOption.IGNORE_CASE),
        "",
    )
    s = s.replace(Regex("""\s+"""), " ").trim()
    val clean = s.ifBlank { raw.trim() }
    return if (clean.length <= maxChars) clean else clean.take(maxChars - 1).trimEnd() + "…"
}

object SessionPicks {
    const val ID = "listening_now"

    // At ten seconds PlayTracker writes an EarlySkip placeholder. While the play is
    // active it is neither a rejection nor a completion. Do not train on that row.
    fun settled(events: List<PlayRecord>, pending: PlayRecord?): List<PlayRecord> =
        if (pending == null) events else events.filterNot {
            it.playedAtMs == pending.playedAtMs && it.track.sameAs(pending.track) && it.outcome.isSkip
        }

    fun build(
        seed: Track,
        related: List<Track>,
        available: List<Track>,
        saved: Listening,
        snapshot: TasteSnapshot,
        model: RecommendationTasteState,
    ): RecommendationSection? {
        if (saved.pauseHistory || saved.isHidden(seed) || !seed.hasPlaybackSource()) return null
        val artist = RecommendationEngine.primaryArtistKey(seed.artist.name)
        val direct = related.mapTo(HashSet(), RecommendationEngine::trackKey)
        val neighbours = snapshot.neighborArtists(seed.artist.name, 6)
            .mapTo(HashSet(), RecommendationEngine::primaryArtistKey)
        val tags = TasteTagger.tagsFor(seed).genres - MusicGenre.World
        val candidates = (related.asSequence() + available.asSequence())
            .filter { it.hasPlaybackSource() && !saved.isHidden(it) && !snapshot.coolingDown(it) }
            .distinctBy(RecommendationEngine::trackKey)
            .filterNot { SimilarQueueBuilder.isSameSongVariant(seed, it) }
            .filter { track ->
                val primary = RecommendationEngine.primaryArtistKey(track.artist.name)
                RecommendationEngine.trackKey(track) in direct ||
                    (primary.isNotEmpty() && (primary == artist || primary in neighbours)) ||
                    (tags.isNotEmpty() && TasteTagger.tagsFor(track).genres.any { it in tags })
            }.take(80).toList()
        if (candidates.isEmpty()) return null
        val request = SectionRequest(SmartSection.ContinueTheVibe, ID, "More like " + shelfDisplayTitle(seed.title),
            "Based on this listening session", seeds = listOf(seed), localOnly = true)
        val cards = SmartSectionPlanner.rank(request, candidates, snapshot, saved, snapshot.nowMs,
            snapshot.hourOfDay, OnDeviceRanker.fromState(model.ranker), limit = 8, quality = model.quality,
            relatedKeys = direct)
        return if (cards.isEmpty()) null else RecommendationSection(ID, request.kind, request.title, request.subtitle, cards)
    }

    /** Give each recording one slot across shelves. Preserve the intent of history
     * shelves, then spread repeated artists away from the front of discovery rows. */
    fun distinctRows(rows: List<RecommendationSection>): List<RecommendationSection> {
        val used = hashSetOf<String>()
        val ids = hashSetOf<String>()
        val featured = hashSetOf<String>()
        val history = setOf(SmartSection.OnRepeat, SmartSection.Rediscover, SmartSection.HiddenGems)
        val allocated = mutableMapOf<String, RecommendationSection>()
        for (row in rows.sortedBy { if (it.kind in history) 0 else 1 }) {
            val cards = row.cards.filter {
                val id = RecommendationEngine.trackKey(it.track)
                val key = DiscoveryRotation.recording(it.track)
                id !in ids && key !in used
            }
            val ordered = if (row.kind in history || row.id == ID) cards else cards.sortedBy {
                RecommendationEngine.primaryArtistKey(it.track.artist.name) in featured
            }
            val selected = ordered.take(12)
            for (card in selected) {
                used += DiscoveryRotation.recording(card.track)
                ids += RecommendationEngine.trackKey(card.track)
            }
            if (row.kind !in history) selected.take(3).forEach { card ->
                val artist = RecommendationEngine.primaryArtistKey(card.track.artist.name)
                if (artist.isNotBlank()) featured += artist
            }
            if (selected.isNotEmpty() || row.notice != null) allocated[row.id] = row.copy(cards = selected)
        }
        return rows.mapNotNull { allocated[it.id] }
    }
}
