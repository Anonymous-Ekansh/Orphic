package org.aura.core

import kotlinx.serialization.Serializable
import kotlin.math.ceil
import kotlin.math.exp

/** The ten personalized sections shown on the For You screen. */
@Serializable
enum class SmartSection(val id: String, val title: String, val subtitle: String) {
    MadeForYou("made_for_you", "Made for You", "A daily mix shaped by your listening"),
    DiscoverWeekly("discover_weekly", "Discover Weekly", "New music to try this week"),
    OnRepeat("on_repeat", "On Repeat", "The songs you keep coming back to"),
    Rediscover("rediscover", "Rediscover", "Favourites you have not played in a while"),
    LateNight("late_night", "Late Night", "Music shaped by your evening listening"),
    HiddenGems("hidden_gems", "Hidden Gems", "Great songs from artists you barely play"),
    YourDailyMix("daily_mix", "Your Daily Mix", "Language and genre mixes for today"),
    ContinueTheVibe("continue_vibe", "Continue the Vibe", "Keeps your current session going"),
    BecauseYouPlayed("because_you_played", "Because You Played", "A song you love opens a new door"),
    FreshReleases("fresh_releases", "Fresh Releases", "New music from artists you like"),
}

/** One explainable recommendation shown to the listener. */
@Serializable
data class RecommendationCard(
    val track: Track,
    val sectionId: String,
    val sectionTitle: String = "",
    val reason: String = "",
    val score: Double = 0.0,
)

/** A ready-to-display section with ranked cards. */
@Serializable
data class RecommendationSection(
    val id: String,
    val kind: SmartSection,
    val title: String,
    val subtitle: String = "",
    val cards: List<RecommendationCard> = emptyList(),
    val loading: Boolean = false,
    val notice: String? = null,
)

/**
 * A section before candidate fetches. [localOnly] sections are built purely from local history,
 * favourites and playlists; the others use [queries] and/or [seeds] to fetch playable candidates.
 */
data class SectionRequest(
    val kind: SmartSection,
    val key: String,
    val title: String,
    val subtitle: String,
    val queries: List<String> = emptyList(),
    val seeds: List<Track> = emptyList(),
    val tag: String? = null,
    val localOnly: Boolean = false,
)

/**
 * Pure, deterministic planner for the ten smart sections.
 *
 * Signals combined: listening duration, completion, early skips, repeats, favourites,
 * favourite artists, search history, playlist additions, listening hours, language and
 * genre preferences, recent sessions and explicit negative feedback (hidden tracks/artists).
 *
 * Methods combined: content-based tag matching, artist affinity, session similarity,
 * temporal context, recency decay, diversity-aware reranking, adventure-based
 * exploration/exploitation and an optional on-device learned ranker.
 */
object SmartSectionPlanner {
    private const val THIRTY_DAYS_MS = 30L * TasteEngine.DAY_MS
    private const val NINETY_DAYS_MS = 90L * TasteEngine.DAY_MS

    /** Builds ordered section requests for the current listener. Empty sections are skipped. */
    fun requests(
        snapshot: TasteSnapshot,
        listening: Listening,
        nowMs: Long,
        hourOfDay: Int,
        maxDailyMixes: Int = 3,
    ): List<SectionRequest> {
        val out = ArrayList<SectionRequest>()
        out += madeForYou(snapshot, listening)
        continueVibe(snapshot, listening)?.let { out += it }
        onRepeat(snapshot, listening, nowMs)?.let { out += it }
        out += discoverWeekly(snapshot, listening, nowMs)
        out += dailyMixes(snapshot, listening, nowMs, maxDailyMixes)
        becauseYouPlayed(snapshot, listening, nowMs, hourOfDay)?.let { out += it }
        rediscover(snapshot, listening, nowMs)?.let { out += it }
        lateNight(snapshot, listening, nowMs, hourOfDay)?.let { out += it }
        hiddenGems(snapshot, listening)?.let { out += it }
        freshReleases(snapshot, listening, nowMs)?.let { out += it }
        return out
    }

    /** Ranks playable candidates for [request], enforcing diversity, filters and adventure level. */
    fun rank(
        request: SectionRequest,
        candidates: List<Track>,
        snapshot: TasteSnapshot,
        listening: Listening,
        nowMs: Long,
        hourOfDay: Int,
        ranker: OnDeviceRanker = OnDeviceRanker.untrained,
        limit: Int = 12,
        maxPerArtist: Int = 2,
        quality: RecommendationQuality = RecommendationQuality(),
        relatedKeys: Set<String> = emptySet(),
        memoryKeys: Set<String> = emptySet(),
    ): List<RecommendationCard> {
        val kind = request.kind
        val adventure = listening.adventure
        val response = quality.discoveries[request.key]
        val local = quality.section(request.key)
        val skipPressure = when {
            response != null -> (-response.preference).coerceAtLeast(0.0)
            local.plays >= 4 -> local.skipRate
            quality.overall.plays >= 4 -> quality.overall.skipRate
            else -> 0.0
        }.coerceIn(0.0, 1.0)
        val explorationScale = (1.0 - 0.75 * skipPressure + 0.3 * (response?.preference ?: 0.0).coerceAtLeast(0.0))
            .coerceIn(0.25, 1.25)
        val diversityWeight = 1.4 + 0.8 * adventure.discoveryShare
        val favArtistTokens = HashSet<String>()
        for (fav in listening.favourites) favArtistTokens += RecommendationEngine.splitArtistTokens(fav.artist.name)
        val freshArtistTokens = HashSet(favArtistTokens)
        if (!listening.pauseHistory) {
            for (artist in snapshot.topArtists) freshArtistTokens += RecommendationEngine.splitArtistTokens(artist)
        }
        val seed = request.seeds.firstOrNull()
        val seedTags = seed?.let { TasteTagger.tagsFor(it) }
        val seedKey = seed?.let(DiscoveryRotation::recording)
        val sessionKeys = if (kind == SmartSection.ContinueTheVibe) {
            snapshot.sessionEvents.mapTo(HashSet()) { DiscoveryRotation.recording(it.track) }
        } else emptySet()

        val isHistorySection = kind == SmartSection.OnRepeat || kind == SmartSection.Rediscover ||
            kind == SmartSection.HiddenGems || (kind == SmartSection.LateNight && request.localOnly)

        val pool = candidates.asSequence()
            .filter { it.hasPlaybackSource() && !snapshot.coolingDown(it) }
            .filter { if (request.localOnly) true else it.availability == Availability.Stream }
            .filter { !listening.isHidden(it) }
            .filter { track ->
                if (!listening.strictDiscoveryMode || memoryKeys.isEmpty() ||
                    kind !in setOf(SmartSection.DiscoverWeekly, SmartSection.FreshReleases)
                ) true else DiscoveryVariant.recordingKey(track) !in memoryKeys
            }
            .filter { isHistorySection || !LOW_QUALITY_TAGS.containsMatchIn(it.title) }
            .filter { if (kind == SmartSection.BecauseYouPlayed && seedKey != null) DiscoveryRotation.recording(it) != seedKey else true }
            .filter { if (kind == SmartSection.ContinueTheVibe) DiscoveryRotation.recording(it) !in sessionKeys else true }
            .filter { track ->
                if (kind != SmartSection.FreshReleases) true
                else RecommendationEngine.splitArtistTokens(track.artist.name).any { it in freshArtistTokens }
            }
            .distinctBy { it.provider to it.id }
            .distinctBy(DiscoveryRotation::recording)
            .toList()
        if (pool.isEmpty()) return emptyList()

        val dayKey = TasteEngine.dayKey(nowMs)
        val rotation = if (kind == SmartSection.DiscoverWeekly) TasteEngine.weekKey(nowMs) else dayKey

        data class Scored(
            val track: Track,
            val score: Double,
            val relevance: Double,
            val order: Int,
            val novel: Boolean,
            val tags: TrackTags,
            val artist: String,
            val album: String,
            val stale: Boolean,
        )

        val scored = pool.mapIndexed { index, track ->
            val key = RecommendationEngine.trackKey(track)
            val signal = snapshot.signal(track)
            val tags = TasteTagger.tagsFor(track)
            val recentPos = snapshot.recentTrackKeys.indexOf(key)
            val rawAffinity = snapshot.artistAffinity(track.artist.name)
            val affinity = if (rawAffinity > 0.0) 3.2 * (1.0 - exp(-rawAffinity / 3.0)) else 0.0
            val knownArtist = snapshot.isKnownArtist(track)
            val prior = snapshot.recentRecordings[DiscoveryRotation.recording(track)]
            val unseenTrack = signal == null && prior == null
            val novel = unseenTrack && !knownArtist
            val favouriteArtist = RecommendationEngine.splitArtistTokens(track.artist.name).any { it in favArtistTokens }
            val genre = snapshot.genreMatch(track, tags) * 2.2
            val language = snapshot.languageMatch(track, tags) * 1.8
            val quality = qualityScore(track)
            val skip = snapshot.trackSkipPenalty(track) + snapshot.artistSkipPenalty(track.artist.name)
            val daysSinceLast = if (signal != null && signal.lastPlayedMs > 0L) {
                ((nowMs - signal.lastPlayedMs).coerceAtLeast(0L) / TasteEngine.DAY_MS.toDouble())
            } else 60.0

            var score = when (kind) {
                SmartSection.OnRepeat -> {
                    val s = signal
                    (s?.weightedScore ?: 0.0) * 1.5 + (s?.plays ?: 0) * 0.45 + (s?.repeats ?: 0) * 0.65 +
                        if (s?.favourite == true) 0.5 else 0.0
                }
                SmartSection.Rediscover -> {
                    val s = signal
                    (s?.weightedScore ?: 0.0) * 1.2 + (if (s?.favourite == true) 1.5 else 0.0) + minOf(daysSinceLast * 0.02, 0.9) +
                        if (key in snapshot.forgottenKeys) 1.6 else 0.0
                }
                SmartSection.HiddenGems -> {
                    val s = signal
                    (s?.peakCompletion ?: 0.7) * 2.0 + (s?.weightedScore ?: 0.0) * 0.5 +
                        (if (s?.favourite == true) 1.0 else 0.0) + if (unseenTrack) 0.5 else 0.0
                }
                SmartSection.LateNight -> {
                    1.2 + affinity + genre + language + quality +
                        (if ((signal?.nightPlays ?: 0) > 0) 1.5 else 0.0) +
                        snapshot.contextMatch(track, hourOfDay, tags)
                }
                SmartSection.ContinueTheVibe -> {
                    val overlap = if (seedTags != null) tagOverlap(seedTags, tags) else 0.0
                    val sameArtist = seed != null && RecommendationEngine.primaryArtistKey(seed.artist.name).isNotEmpty() &&
                        RecommendationEngine.primaryArtistKey(seed.artist.name) == RecommendationEngine.primaryArtistKey(track.artist.name)
                    val transition = if (request.seeds.size == 1 && !request.localOnly) {
                        snapshot.transitionBetween(seed!!, track)
                    } else snapshot.sessionTransitionScore(track)
                    1.3 + overlap * 2.3 + genre * 0.4 + language * 0.35 + quality +
                        transition * 2.6 + (if (sameArtist) 0.5 else 0.0) + 0.2 * adventure.discoveryShare
                }
                SmartSection.BecauseYouPlayed -> {
                    val overlap = if (seedTags != null) tagOverlap(seedTags, tags) else 0.0
                    val neighbour = if (seed != null) snapshot.artistNeighborScore(seed.artist.name, track.artist.name) else 0.0
                    1.2 + overlap * 2.4 + neighbour * 2.0 + snapshot.sessionTransitionScore(track) * 0.6 +
                        affinity * 0.6 + genre * 0.35 + language * 0.3 + quality
                }
                SmartSection.FreshReleases -> {
                    1.0 + affinity + genre + language + quality + (if (favouriteArtist) 1.3 else 0.0) +
                        snapshot.similarArtistAffinity(track.artist.name) * 0.4
                }
                SmartSection.YourDailyMix -> {
                    val tagBonus = request.tag?.let { tagMatch(track, it) } ?: 0.0
                    affinity + genre + language + quality + tagBonus * 3.0 - if (request.tag != null && tagBonus == 0.0) 2.6 else 0.0
                }
                SmartSection.DiscoverWeekly -> {
                    affinity * 0.5 + genre * 0.8 + language * 0.7 + quality + (if (novel) 1.4 else 0.0) +
                        snapshot.similarArtistAffinity(track.artist.name) * 1.3
                }
                SmartSection.MadeForYou -> {
                    affinity + genre + language + quality + 1.5 * snapshot.contextMatch(track, hourOfDay, tags) + snapshot.similarArtistAffinity(track.artist.name) * 1.5
                }
            }

            val exposure = if (listening.pauseHistory) 0.0 else snapshot.rotation.penalty(track, nowMs)
            val lastPlay = maxOf(prior?.playedAtMs ?: 0L, signal?.lastPlayedMs ?: 0L)
            val playedToday = lastPlay > 0L && nowMs - lastPlay < TasteEngine.DAY_MS
            var softPenalty = 0.0
            if (kind != SmartSection.OnRepeat) softPenalty -= exposure
            if (!isHistorySection) {
                if (playedToday && recentPos < 0) softPenalty -= 3.4
                if (kind == SmartSection.DiscoverWeekly && !unseenTrack) softPenalty -= 1.5
                score += when {
                    novel -> (1.2 + 1.4 * adventure.discoveryShare) * explorationScale
                    unseenTrack -> (0.4 + 0.5 * adventure.discoveryShare) * explorationScale
                    else -> adventure.familiarityBias * 0.8
                }
                if (knownArtist) score += adventure.familiarityBias * 0.3
                if (skipPressure > 0.0 && !novel) {
                    score += skipPressure * (if (knownArtist || signal != null) 1.2 else 0.4)
                }
                // Fading a played track matters most right after listening; older repeats fade in weight.
                val ageScale = when {
                    signal == null || signal.lastPlayedMs <= 0L -> 0.0
                    nowMs - signal.lastPlayedMs <= TasteEngine.DAY_MS -> 1.0
                    nowMs - signal.lastPlayedMs <= 7L * TasteEngine.DAY_MS -> 0.45
                    nowMs - signal.lastPlayedMs <= THIRTY_DAYS_MS -> 0.2
                    else -> 0.0
                }
                val recentPenalty = when (kind) {
                    SmartSection.DiscoverWeekly -> when {
                        signal != null && signal.lastPlayedMs >= nowMs - NINETY_DAYS_MS -> -4.6
                        signal != null -> -0.6
                        else -> 0.0
                    }
                    SmartSection.ContinueTheVibe -> when {
                        recentPos < 0 -> 0.0
                        recentPos < 5 -> -3.8 * ageScale
                        recentPos < 12 -> -2.0 * ageScale
                        else -> -1.0 * ageScale
                    }
                    else -> when {
                        recentPos < 0 -> 0.0
                        recentPos < 5 -> -3.4 * ageScale
                        recentPos < 12 -> -1.9 * ageScale
                        else -> -0.9 * ageScale
                    }
                }
                softPenalty += recentPenalty
            }
            if (kind != SmartSection.OnRepeat && kind != SmartSection.Rediscover) {
                score -= skip
            }
            if (kind != SmartSection.OnRepeat && kind != SmartSection.Rediscover && kind != SmartSection.HiddenGems) {
                // Quality and recency play a role in discovery sections too.
                if (kind == SmartSection.FreshReleases) score += 0.2
            }

            // Provider similarity is evidence, while a broad fallback search is only a candidate.
            if (key in relatedKeys) score += if (kind == SmartSection.ContinueTheVibe) 1.8 else 0.9
            if (ranker.samples > 0) {
                score += ranker.adjustment(RankerFeatures.extract(track, snapshot, listening, hourOfDay, tags, favouriteArtist))
            }
            val relevance = score
            score += softPenalty

            // Deterministic exploration: rotate a small bonus so sections do not freeze on one order.
            val unit = exploreUnit("$key|${request.key}|$rotation")
            if (adventure.discoveryShare > 0.0) {
                score += unit * 0.85 * adventure.discoveryShare * explorationScale * (if (unseenTrack) 1.0 else 0.35)
            }

            Scored(
                track = track,
                score = score,
                relevance = relevance,
                order = index,
                novel = novel,
                tags = tags,
                artist = RecommendationEngine.primaryArtistKey(track.artist.name),
                album = track.album?.title?.trim()?.lowercase().orEmpty(),
                stale = !isHistorySection && (playedToday || (kind == SmartSection.DiscoverWeekly &&
                    (lastPlay > 0L && nowMs - lastPlay < NINETY_DAYS_MS || exposure > 0.0))),
            )
        }

        // Promote one introduction per recent artist, never a run of their whole catalogue.
        val earlyArtists = if (kind == SmartSection.MadeForYou && snapshot.totalPlays in 1..5) {
            snapshot.sessionEvents.takeLast(2).map { RecommendationEngine.primaryArtistKey(it.track.artist.name) }
                .filter { it.isNotBlank() }.toSet()
        } else emptySet()
        // Discovery shelves stop once no positive-relevance candidates remain.
        val remaining = (if (isHistorySection) scored else scored.filter { it.relevance > 0.0 }).toMutableList()
        val chosen = ArrayList<RecommendationCard>(minOf(limit, remaining.size))
        val chosenTags = ArrayList<TrackTags>()
        val artistCounts = HashMap<String, Int>()
        val albumCounts = HashMap<String, Int>()
        val recentArtists = ArrayList<String>()
        val recentAlbums = ArrayList<String>()
        // Continuity rows (vibe, because-you-played) follow the seed instead of a novelty quota.
        val continuitySection = kind == SmartSection.ContinueTheVibe || kind == SmartSection.BecauseYouPlayed
        val noveltyQuota = if (isHistorySection || continuitySection) 0
            else ceil(limit * adventure.discoveryShare * explorationScale).toInt()
        var novelChosen = 0

        while (chosen.size < limit && remaining.isNotEmpty()) {
            var bestIdx = -1
            var bestScore = Double.NEGATIVE_INFINITY
            var bestOrder = Int.MAX_VALUE
            // Soft relaxation order: (1) fresh positive-score picks, (2) relax novelty quota
            // when no fresh novel pick remains, (3) relax exposure/stale penalties, (4) relax
            // artist cap when no eligible pick remains under cap, (5) never pad with relevance <= 0.
            val fresh = remaining.any { !it.stale && it.score > 0.0 }
            val underCap = remaining.any {
                (!fresh || (!it.stale && it.score > 0.0)) && (artistCounts[it.artist] ?: 0) < maxPerArtist
            }
            val needNovelty = novelChosen < noveltyQuota && remaining.any { it.novel && it.score > 0.0 && !it.stale }
            for (i in remaining.indices) {
                val item = remaining[i]
                if (fresh && (item.stale || item.score <= 0.0)) continue
                val primary = item.artist
                val repeats = artistCounts[primary] ?: 0
                if (underCap && repeats >= maxPerArtist) continue
                var adjusted = item.score - repeats * diversityWeight
                if (primary.isNotBlank() && kind != SmartSection.OnRepeat) {
                    if (primary == recentArtists.lastOrNull()) adjusted -= 5.0
                    else if (primary in recentArtists.takeLast(3)) adjusted -= 1.4
                }
                if (repeats == 0 && primary in earlyArtists && snapshot.signal(item.track) == null) adjusted += 1.0
                if (!item.novel && needNovelty && !isHistorySection && !continuitySection) {
                    adjusted -= 2.2 * explorationScale
                }
                // Diversity-aware reranking: discourage back-to-back repeats of the same sound or language.
                if (chosenTags.isNotEmpty() && kind != SmartSection.OnRepeat) {
                    var maxOverlap = 0.0
                    var sharedLanguage = 0.0
                    for (pickedTags in chosenTags) {
                        maxOverlap = maxOf(maxOverlap, tagOverlap(pickedTags, item.tags))
                        if (pickedTags.languages.any { it != MusicLanguage.Other && it in item.tags.languages }) {
                            sharedLanguage = 1.0
                        }
                    }
                    adjusted -= diversityWeight * 0.55 * maxOverlap + 0.35 * sharedLanguage
                }
                if (item.album.isNotEmpty()) {
                    adjusted -= (albumCounts[item.album] ?: 0) * 0.7
                    if (item.album == recentAlbums.lastOrNull()) adjusted -= 1.5
                }
                if (adjusted > bestScore || (adjusted == bestScore && item.order < bestOrder)) {
                    bestScore = adjusted
                    bestOrder = item.order
                    bestIdx = i
                }
            }
            if (bestIdx < 0) break
            val picked = remaining.removeAt(bestIdx)
            chosen += RecommendationCard(
                track = picked.track,
                sectionId = request.key,
                sectionTitle = request.title,
                reason = reasonFor(kind, picked.track, snapshot, request, nowMs, hourOfDay),
                score = picked.score,
            )
            chosenTags += picked.tags
            recentArtists += picked.artist
            recentAlbums += picked.album
            if (picked.artist.isNotEmpty()) artistCounts[picked.artist] = (artistCounts[picked.artist] ?: 0) + 1
            if (picked.album.isNotEmpty()) albumCounts[picked.album] = (albumCounts[picked.album] ?: 0) + 1
            if (picked.novel) novelChosen++
        }
        return chosen
    }

    /** Ranks a local-only request using its own seeds (favourites and history tracks). */
    fun rankLocal(
        request: SectionRequest,
        snapshot: TasteSnapshot,
        listening: Listening,
        nowMs: Long,
        hourOfDay: Int,
        ranker: OnDeviceRanker = OnDeviceRanker.untrained,
        limit: Int = 12,
        quality: RecommendationQuality = RecommendationQuality(),
    ): List<RecommendationCard> =
        rank(request, request.seeds, snapshot, listening, nowMs, hourOfDay, ranker, limit, quality = quality)

    /** Rotate across distinct artists, including established tastes that fell out of the
     * recent window. Keep one seed per artist so large playlists cannot monopolize a week. */
    private fun rotatingSeeds(snapshot: TasteSnapshot, listening: Listening, bucket: Long): List<Track> {
        if (listening.pauseHistory) return emptyList()
        val pool = snapshot.trackSignals.values.asSequence()
            .filter { it.favourite || it.completions > 0 || it.key in snapshot.durableDays }
            .filter { it.track.hasPlaybackSource() && !listening.isHidden(it.track) && !snapshot.coolingDown(it.track) }
            .filter { it.lastSkippedMs == 0L || it.lastSkippedMs < it.lastPlayedMs }
            .sortedByDescending { it.weightedScore.coerceAtMost(5.0) +
                (snapshot.durableDays[it.key] ?: 0).coerceAtMost(8) * 0.5 }
            .map { it.track }
            .distinctBy { RecommendationEngine.primaryArtistKey(it.artist.name) }
            .take(24).toList()
        if (pool.isEmpty()) return emptyList()
        val index = (bucket % pool.size).toInt().coerceAtLeast(0)
        return pool.drop(index) + pool.take(index)
    }

    private fun madeForYou(snapshot: TasteSnapshot, listening: Listening): SectionRequest {
        val queries = LinkedHashSet<String>()
        listening.discoveryQuery()?.let { queries += it }
        val genres = if (snapshot.explicitPreferredGenres.isNotEmpty()) {
            snapshot.explicitPreferredGenres.sortedByDescending { snapshot.genreWeights[it] ?: 0.0 }
        } else {
            snapshot.topGenres.filter { it != MusicGenre.World }
        }
        if (!listening.pauseHistory) {
            snapshot.topArtists.take(2).filter { RecommendationEngine.isHideableArtist(it) }
                .forEach { queries += "$it songs" }
        }
        genres.firstOrNull()?.queries?.firstOrNull()?.let { queries += it }
        if (listening.preferredLanguages.isNotEmpty() || snapshot.explicitPreferredLanguages.isNotEmpty()) {
            val lang = snapshot.topLanguages.firstOrNull { it != MusicLanguage.Other }
            lang?.queries?.firstOrNull()?.let { queries += it }
        }
        if (queries.isEmpty()) queries += RecommendationEngine.GLOBAL_DISCOVERY_QUERIES
        val daily = rotatingSeeds(snapshot, listening, TasteEngine.dayKey(snapshot.nowMs))
        val seeds = (snapshot.sessionEvents.asReversed().map { it.track }.take(1) + daily + listening.favourites +
            snapshot.trackSignals.values.filter { it.plays > 0 || it.playlistAdds > 0 }
                .sortedByDescending { it.weightedScore }.map { it.track })
            .filter { it.hasPlaybackSource() && !listening.isHidden(it) && !snapshot.coolingDown(it) }
            .distinctBy { it.provider to it.id }
            .take(16)
        return SectionRequest(
            kind = SmartSection.MadeForYou,
            key = SmartSection.MadeForYou.id,
            title = SmartSection.MadeForYou.title,
            subtitle = SmartSection.MadeForYou.subtitle,
            queries = queries.toList().take(4),
            seeds = seeds,
        )
    }

    private fun discoverWeekly(snapshot: TasteSnapshot, listening: Listening, nowMs: Long): SectionRequest {
        val pool = LinkedHashSet<String>()
        val genre = if (snapshot.explicitPreferredGenres.isNotEmpty()) {
            snapshot.explicitPreferredGenres.sortedByDescending { snapshot.genreWeights[it] ?: 0.0 }.firstOrNull()
        } else {
            snapshot.topGenres.firstOrNull { it != MusicGenre.World }
        }
        if (genre != null) pool += "new ${genre.label.lowercase()} songs"
        if (!listening.pauseHistory) {
            val language = snapshot.topLanguages.firstOrNull { it != MusicLanguage.Other && it != MusicLanguage.English }
            if (language != null) pool += "new ${language.label.lowercase()} songs"
            snapshot.topArtists.firstOrNull { RecommendationEngine.isHideableArtist(it) }
                ?.let { pool += "artists like $it" }
        }
        pool += listOf("new songs this week", "new music discoveries", "fresh songs discovery")
        val week = TasteEngine.weekKey(nowMs)
        val weekly = rotatingSeeds(snapshot, listening, week)
        val list = pool.toList()
        val start = ((week % list.size) + list.size) % list.size.toLong()
        val queries = List(minOf(3, list.size)) { offset -> list[((start + offset) % list.size).toInt()] }
        return SectionRequest(
            kind = SmartSection.DiscoverWeekly,
            key = SmartSection.DiscoverWeekly.id,
            title = SmartSection.DiscoverWeekly.title,
            subtitle = SmartSection.DiscoverWeekly.subtitle,
            seeds = weekly.take(1),
            queries = queries,
        )
    }

    private fun onRepeat(snapshot: TasteSnapshot, listening: Listening, nowMs: Long): SectionRequest? {
        val seeds = snapshot.trackSignals.values
            .filter { s ->
                !listening.isHidden(s.track) && s.skips == 0 && s.lastPlayedMs >= nowMs - THIRTY_DAYS_MS &&
                    (s.plays >= 2 || s.repeats >= 1)
            }
            .sortedWith(compareByDescending<TrackSignal> { it.weightedScore }.thenByDescending { it.plays })
            .map { it.track }
            .distinctBy { it.provider to it.id }
            .take(16)
        if (seeds.isEmpty()) return null
        return SectionRequest(
            kind = SmartSection.OnRepeat,
            key = SmartSection.OnRepeat.id,
            title = SmartSection.OnRepeat.title,
            subtitle = SmartSection.OnRepeat.subtitle,
            seeds = seeds,
            localOnly = true,
        )
    }

    private fun rediscover(snapshot: TasteSnapshot, listening: Listening, nowMs: Long): SectionRequest? {
        val cutoff = nowMs - THIRTY_DAYS_MS
        val seeds = snapshot.trackSignals.values
            .filter { s ->
                if (listening.isHidden(s.track) || s.skips > 0) return@filter false
                val stale = s.lastPlayedMs == 0L || s.lastPlayedMs < cutoff
                val likedBefore = stale && (s.favourite || s.completions >= 1 || s.weightedScore >= 1.0)
                // Forgotten favourites: heavy past listening with little recent listening.
                likedBefore || (stale && s.key in snapshot.forgottenKeys)
            }
            .sortedWith(compareByDescending<TrackSignal> {
                it.weightedScore + (if (it.favourite) 1.5 else 0.0) + (if (it.key in snapshot.forgottenKeys) 1.8 else 0.0)
            })
            .map { it.track }
        val favouriteOnly = listening.favourites.filter { fav ->
            if (listening.isHidden(fav)) return@filter false
            val last = snapshot.trackSignals[RecommendationEngine.trackKey(fav)]?.lastPlayedMs ?: 0L
            last == 0L || last < cutoff
        }
        val pool = (seeds + favouriteOnly).distinctBy(DiscoveryRotation::recording).take(80)
        if (pool.isEmpty()) return null
        return SectionRequest(
            kind = SmartSection.Rediscover,
            key = SmartSection.Rediscover.id,
            title = SmartSection.Rediscover.title,
            subtitle = SmartSection.Rediscover.subtitle,
            seeds = pool,
            localOnly = true,
        )
    }

    private fun lateNight(snapshot: TasteSnapshot, listening: Listening, nowMs: Long, hourOfDay: Int): SectionRequest? {
        val nightTracks = snapshot.trackSignals.values
            .filter { !listening.isHidden(it.track) && it.skips == 0 && it.nightPlays > 0 }
            .sortedByDescending { it.weightedScore }
            .map { it.track }
            .distinctBy { it.provider to it.id }
            .take(16)
        if (nightTracks.isNotEmpty()) {
            return SectionRequest(
                kind = SmartSection.LateNight,
                key = SmartSection.LateNight.id,
                title = SmartSection.LateNight.title,
                subtitle = SmartSection.LateNight.subtitle,
                seeds = nightTracks,
                localOnly = true,
            )
        }
        // No night history yet: only offer the section when it is actually late, with neutral picks.
        val isLate = hourOfDay >= TasteEngine.EVENING_START_HOUR || hourOfDay in 0..4
        if (!isLate || listening.pauseHistory || snapshot.isColdStart) return null
        return SectionRequest(
            kind = SmartSection.LateNight,
            key = SmartSection.LateNight.id,
            title = SmartSection.LateNight.title,
            subtitle = SmartSection.LateNight.subtitle,
            queries = listOf("late night chill songs", "late night soft songs"),
        )
    }

    private fun hiddenGems(snapshot: TasteSnapshot, listening: Listening): SectionRequest? {
        val seeds = snapshot.trackSignals.values
            .filter { s ->
                if (listening.isHidden(s.track) || s.skips > 0 || s.plays > 2) return@filter false
                val artistPlays = RecommendationEngine.splitArtistTokens(s.track.artist.name)
                    .sumOf { snapshot.artistPlayCounts[it] ?: 0 }
                artistPlays <= 4 && (s.favourite || s.completions >= 1 || s.peakCompletion >= 0.8)
            }
            .sortedWith(compareByDescending<TrackSignal> { it.peakCompletion }.thenByDescending { it.favourite })
            .map { it.track }
            .distinctBy { it.provider to it.id }
            .take(12)
        if (seeds.isEmpty()) return null
        return SectionRequest(
            kind = SmartSection.HiddenGems,
            key = SmartSection.HiddenGems.id,
            title = SmartSection.HiddenGems.title,
            subtitle = SmartSection.HiddenGems.subtitle,
            seeds = seeds,
            localOnly = true,
        )
    }

    private fun continueVibe(snapshot: TasteSnapshot, listening: Listening): SectionRequest? {
        if (listening.pauseHistory) return null
        val session = snapshot.sessionEvents
        if (session.isEmpty()) return null
        val seeds = session.asReversed()
            .map { it.track }
            .filter { it.hasPlaybackSource() && !listening.isHidden(it) && !snapshot.coolingDown(it) }
            .distinctBy { it.provider to it.id }
            .take(2)
        if (seeds.isEmpty()) return null
        val last = seeds.first()
        val queries = buildList {
            seeds.firstOrNull { RecommendationEngine.isHideableArtist(it.artist.name) }
                ?.let { add("${it.artist.name} songs") }
            snapshot.neighborArtists(last.artist.name, limit = 1).firstOrNull()
                ?.takeIf { it != last.artist.name && RecommendationEngine.isHideableArtist(it) }
                ?.let { add("$it songs") }
            TasteTagger.tagsFor(last).genres.firstOrNull { it != MusicGenre.World }
                ?.queries?.firstOrNull()?.let { add(it) }
        }
        return SectionRequest(
            kind = SmartSection.ContinueTheVibe,
            key = SmartSection.ContinueTheVibe.id,
            title = SmartSection.ContinueTheVibe.title,
            subtitle = SmartSection.ContinueTheVibe.subtitle,
            queries = queries,
            seeds = seeds,
        )
    }

    private fun becauseYouPlayed(snapshot: TasteSnapshot, listening: Listening, nowMs: Long, hourOfDay: Int): SectionRequest? {
        val pool = rotatingSeeds(snapshot, listening, TasteEngine.dayKey(nowMs) + hourOfDay / 6)
        val seed = pool.firstOrNull() ?: return null
        val queries = buildList {
            if (RecommendationEngine.isHideableArtist(seed.artist.name)) add("${seed.artist.name} songs")
            snapshot.neighborArtists(seed.artist.name, limit = 2).forEach { neighbour ->
                if (neighbour.lowercase() != seed.artist.name.lowercase() && RecommendationEngine.isHideableArtist(neighbour)) {
                    add("$neighbour songs")
                }
            }
            val tags = TasteTagger.tagsFor(seed)
            tags.genres.firstOrNull { it != MusicGenre.World }?.queries?.firstOrNull()?.let { q ->
                if (q.lowercase() != "${seed.artist.name.lowercase()} songs") add(q)
            }
        }
        if (queries.isEmpty()) return null
        return SectionRequest(
            kind = SmartSection.BecauseYouPlayed,
            key = SmartSection.BecauseYouPlayed.id,
            title = "Because you played ${shelfDisplayTitle(seed.title)}",
            subtitle = "Songs that share its sound and mood",
            queries = queries.distinct().take(3),
            seeds = listOf(seed),
        )
    }

    private fun freshReleases(snapshot: TasteSnapshot, listening: Listening, nowMs: Long): SectionRequest? {
        if (listening.pauseHistory) return null
        val artists = (listening.favourites.map { it.artist.name } + snapshot.topArtists)
            .filter { RecommendationEngine.isHideableArtist(it) && RecommendationEngine.primaryArtistKey(it) !in listening.hiddenArtists }
            .distinctBy { RecommendationEngine.primaryArtistKey(it) }
            .take(4)
        if (artists.isEmpty()) return null
        val year = TasteEngine.yearFor(nowMs)
        val queries = buildList {
            artists.forEach { add("$it new song $year") }
            artists.take(2).forEach { add("$it latest release") }
        }
        return SectionRequest(
            kind = SmartSection.FreshReleases,
            key = SmartSection.FreshReleases.id,
            title = SmartSection.FreshReleases.title,
            subtitle = SmartSection.FreshReleases.subtitle,
            queries = queries,
        )
    }

    private fun dailyMixes(
        snapshot: TasteSnapshot,
        listening: Listening,
        nowMs: Long,
        maxMixes: Int,
    ): List<SectionRequest> {
        data class Basis(val title: String, val key: String, val queries: List<String>, val tag: String)

        val bases = LinkedHashMap<String, Basis>()
        fun addGenre(genre: MusicGenre) {
            if (genre == MusicGenre.World) return
            val title = "${genre.label} Daily Mix"
            if (title.lowercase() !in bases) {
                bases[title.lowercase()] = Basis(title, "daily_mix_${genre.name.lowercase()}", genre.queries, genre.label)
            }
        }
        fun addLanguage(language: MusicLanguage) {
            if (language == MusicLanguage.Other) return
            val title = "${language.label} Daily Mix"
            if (title.lowercase() !in bases) {
                bases[title.lowercase()] = Basis(title, "daily_mix_${language.name.lowercase()}", language.queries, language.label)
            }
        }

        if (snapshot.explicitPreferredGenres.isNotEmpty() || snapshot.explicitPreferredLanguages.isNotEmpty()) {
            snapshot.explicitPreferredGenres.sortedByDescending { snapshot.genreWeights[it] ?: 0.0 }.forEach(::addGenre)
            snapshot.explicitPreferredLanguages.sortedByDescending { snapshot.languageWeights[it] ?: 0.0 }.forEach(::addLanguage)
        } else {
            snapshot.topGenres.filter { it != MusicGenre.World }.take(2).forEach(::addGenre)
            snapshot.topLanguages.firstOrNull { it != MusicLanguage.Other }?.let(::addLanguage)
        }
        if (bases.isEmpty()) {
            listening.discoveryStyle?.takeIf { it in DiscoveryStyles && listening.setupComplete }?.let { style ->
                val title = "$style Daily Mix"
                bases[title.lowercase()] = Basis(
                    title = title,
                    key = "daily_mix_${style.lowercase().replace(' ', '_')}",
                    queries = listOf("$style music", "${style.lowercase()} songs"),
                    tag = style,
                )
            }
        }
        val day = TasteEngine.dayKey(nowMs)
        val choices = bases.values.toList()
        val offset = if (choices.size > maxMixes) (day % choices.size).toInt().coerceAtLeast(0) else 0
        return (choices.drop(offset) + choices.take(offset)).take(maxMixes).mapIndexed { index, basis ->
            val shift = ((day + index) % basis.queries.size).toInt()
            val rotated = List(basis.queries.size) { offset -> basis.queries[(shift + offset) % basis.queries.size] }
            SectionRequest(
                kind = SmartSection.YourDailyMix,
                key = basis.key,
                title = basis.title,
                subtitle = "A fresh ${basis.tag} mix for today",
                queries = rotated,
                tag = basis.tag,
            )
        }
    }

    private fun reasonFor(
        kind: SmartSection,
        track: Track,
        snapshot: TasteSnapshot,
        request: SectionRequest,
        nowMs: Long,
        hourOfDay: Int,
    ): String {
        val signal = snapshot.signal(track)
        val artist = track.artist.name.substringBefore(",").trim().ifBlank { track.artist.name }
        return when (kind) {
            SmartSection.OnRepeat -> {
                val plays = signal?.plays ?: 0
                val repeats = signal?.repeats ?: 0
                when {
                    repeats > 0 -> if (repeats == 1) "Replayed once this month" else "Replayed $repeats times this month"
                    plays > 1 -> "Played $plays times recently"
                    else -> "On repeat lately"
                }
            }
            SmartSection.Rediscover -> {
                val last = signal?.lastPlayedMs ?: 0L
                when {
                    signal?.favourite == true && last > 0L -> {
                        val days = ((nowMs - last).coerceAtLeast(0L) / TasteEngine.DAY_MS).toInt()
                        "A favourite you have not played in $days days"
                    }
                    signal?.favourite == true -> "A favourite waiting for a replay"
                    signal != null && RecommendationEngine.trackKey(track) in snapshot.forgottenKeys && last > 0L -> {
                        val days = ((nowMs - last).coerceAtLeast(0L) / TasteEngine.DAY_MS).toInt()
                        "You played this a lot before. Last played $days days ago"
                    }
                    last > 0L -> "Last played ${((nowMs - last).coerceAtLeast(0L) / TasteEngine.DAY_MS).toInt()} days ago"
                    else -> "Worth a rediscovery"
                }
            }
            SmartSection.LateNight -> if ((signal?.nightPlays ?: 0) > 0) "A late night favourite" else "Fits your late night listening"
            SmartSection.HiddenGems -> "Hidden gem from $artist"
            SmartSection.ContinueTheVibe -> {
                val seed = request.seeds.firstOrNull()
                if (seed != null) "Continues ${seed.artist.name}" else "Continues the vibe"
            }
            SmartSection.BecauseYouPlayed -> "Because you played ${request.seeds.firstOrNull()?.title?.let(::shelfDisplayTitle) ?: artist}"
            SmartSection.FreshReleases -> "New from $artist"
            SmartSection.YourDailyMix -> "${request.tag ?: "Daily"} pick for you"
            SmartSection.DiscoverWeekly -> if (signal == null && !snapshot.isKnownArtist(track)) "New for you this week" else "Worth another listen"
            SmartSection.MadeForYou -> when {
                signal?.favourite == true -> "One of your favourites"
                snapshot.similarArtistAffinity(track.artist.name) >= 0.3 && !snapshot.isKnownArtist(track) ->
                    "Close to artists in your playlists"
                !snapshot.isKnownArtist(track) -> "New artist for you"
                hourOfDay >= TasteEngine.NIGHT_START_HOUR || hourOfDay in 0..4 -> "Fits your late night"
                else -> "Picked from your taste"
            }
        }
    }

    private fun tagMatch(track: Track, tag: String): Double {
        val lower = tag.trim().lowercase()
        if (lower.isEmpty()) return 0.0
        val tags = TasteTagger.tagsFor(track)
        if (tags.genres.any { it.label.equals(tag, true) || it.name.equals(tag, true) }) return 1.0
        if (tags.languages.any { it.label.equals(tag, true) || it.name.equals(tag, true) }) return 1.0
        val text = listOfNotNull(track.title, track.artist.name, track.album?.title).joinToString(" ").lowercase()
        return if (lower in text) 0.65 else 0.0
    }

    private fun tagOverlap(a: TrackTags, b: TrackTags): Double {
        val genresA = a.genres.filter { it != MusicGenre.World }.toSet()
        val genresB = b.genres.filter { it != MusicGenre.World }.toSet()
        val sharedGenres = genresA.count { it in genresB }
        val sharedLanguages = a.languages.count { it in b.languages && it != MusicLanguage.Other }
        val genreDenom = (genresA.size + genresB.size).coerceAtLeast(1)
        val languageDenom = (a.languages.size + b.languages.size).coerceAtLeast(1)
        return (sharedGenres.toDouble() / genreDenom + sharedLanguages.toDouble() / languageDenom * 0.7).coerceIn(0.0, 1.0)
    }

    private fun exploreUnit(raw: String): Double {
        val hash = raw.hashCode().toLong() and 0x7fffffffL
        return (hash % 1000L) / 1000.0
    }

    private fun qualityScore(track: Track): Double {
        var score = 0.0
        if (!track.artwork.isNullOrBlank()) score += 0.35
        if (track.durationMs in 90_000L..480_000L) score += 0.35
        if (track.title.length in 2..52) score += 0.15
        if (LOW_QUALITY_TAGS.containsMatchIn(track.title)) score -= 2.5
        return score
    }

    private val LOW_QUALITY_TAGS = Regex(
        """\b(slowed|reverb|nightcore|8d\s+audio|sped\s+up|ringtone|karaoke|reaction|podcast|full\s+album|1\s+hour|bass\s+boosted)\b""",
        RegexOption.IGNORE_CASE,
    )


}
