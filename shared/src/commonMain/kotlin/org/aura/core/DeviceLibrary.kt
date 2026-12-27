package org.aura.core

import org.aura.db.AuraDatabase

class DeviceLibrary(
    database: AuraDatabase,
    private val readable: (String) -> Boolean,
) : MusicProvider {
    override val capabilities = setOf(Capability.Search, Capability.Playback)
    override val name = "Device"
    private val sql = database.libraryQueries

    fun save(uri: String, title: String, artist: String, album: String?, duration: Long, artwork: String?) =
        sql.save(uri, title, artist, album, duration, artwork)

    fun forget(uri: String) = sql.forget(uri)

    override suspend fun browse(query: String, offset: Int, filter: SearchFilter): Page {
        if (filter != SearchFilter.Songs) return Page()
        val page = sql.listFiles { uri, title, artist, album, duration, artwork ->
            Track(uri, name, title, Artist(artist), album?.let { Album(it, artwork) }, duration, artwork,
                Availability.Local)
        }.executeAsList().page(query, offset)
        return page.copy(tracks = page.tracks.map {
            if (readable(it.id)) it else it.copy(availability = Availability.MetadataOnly)
        })
    }

    override suspend fun resolve(track: Track): String? = track.id.takeIf {
        track.provider == name && track.availability == Availability.Local &&
            (it.startsWith("content://") || it.startsWith("file://"))
    }
}
