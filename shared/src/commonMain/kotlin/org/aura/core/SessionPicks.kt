package org.aura.core

/** Fast, in-memory suggestions from material already available on the device. */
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
        val request = SectionRequest(SmartSection.ContinueTheVibe, ID, "More like " + seed.title,
            "Based on this listening session", seeds = listOf(seed), localOnly = true)
        val cards = SmartSectionPlanner.rank(request, candidates, snapshot, saved, snapshot.nowMs,
            snapshot.hourOfDay, OnDeviceRanker.fromState(model.ranker), limit = 8, quality = model.quality,
            relatedKeys = direct)
        return if (cards.isEmpty()) null else RecommendationSection(ID, request.kind, request.title, request.subtitle, cards)
    }

    /** Reserve the first appearance for each recording, with history rows kept intact. */
    fun distinctRows(rows: List<RecommendationSection>): List<RecommendationSection> {
        val used = hashSetOf<String>()
        return rows.mapNotNull { row ->
            if (row.kind in setOf(SmartSection.OnRepeat, SmartSection.Rediscover, SmartSection.HiddenGems)) return@mapNotNull row
            val cards = row.cards.filter { used.add(RecommendationEngine.trackKey(it.track)) }
            if (cards.isEmpty() && row.notice == null) null else row.copy(cards = cards)
        }
    }
}
