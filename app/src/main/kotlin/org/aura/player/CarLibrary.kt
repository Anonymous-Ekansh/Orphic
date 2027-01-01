package org.aura.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.drop
import org.aura.core.Track
import org.aura.core.downloadKey
import org.aura.core.CarCatalogue
import org.aura.core.ListeningStore
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

@OptIn(UnstableApi::class)
internal open class CarLibrary(
    private val app: AuraApp,
    private val scope: CoroutineScope,
) : MediaLibrarySession.Callback, KoinComponent {
    private val local by inject<LocalAudio>()
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val store = ListeningStore(app.filesDir.resolve("listening.json"))
    private val downloads = app.filesDir.resolve("downloads")
    private var revision = -1L
    private var cached: CarCatalogue? = null

    fun watch(session: MediaLibrarySession) {
        scope.launch {
            app.libraryRevision.drop(1).collect {
                for (id in listOf("root", "playlists", "favourites", "recent", "local")) {
                    session.notifyChildrenChanged(id, Int.MAX_VALUE, null)
                }
            }
        }
    }

    private fun catalogue(): CarCatalogue {
        val version = app.libraryRevision.value
        cached?.takeIf { version == revision }?.let { return it }
        val saved = store.read()
        val files = local.library.indexedTracks()
        fun available(track: Track) = if (track.provider == local.library.name) local.isReadable(track.id)
            else OfflineDownloads.existingAudio(downloads, downloadKey(track)) != null
        val visible = if (!saved.offlineMode) saved else saved.copy(
            favourites = saved.favourites.filter(::available),
            recent = saved.recent.filter(::available),
            playlists = saved.playlists.map { it.copy(tracks = it.tracks.filter(::available)) },
        )
        return CarCatalogue(visible, if (saved.offlineMode) files.filter(::available) else files,
            listOf(local.library, app.youtube, app.spotify)).also {
            cached = it
            revision = version
        }
    }

    private fun <T> request(block: suspend CarCatalogue.() -> T): ListenableFuture<T> {
        val result = SettableFuture.create<T>()
        val job = scope.launch(disk) {
            try {
                result.set(catalogue().block())
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                result.setException(failure)
            }
        }
        job.invokeOnCompletion { if (it != null) result.cancel(false) }
        result.addListener({ if (result.isCancelled) job.cancel() }, Runnable::run)
        return result
    }

    private fun CarCatalogue.Entry.row(): MediaItem {
        val metadata = MediaMetadata.Builder().setTitle(title)
            .setIsBrowsable(track == null).setIsPlayable(track != null)
            .setMediaType(if (track == null) MediaMetadata.MEDIA_TYPE_FOLDER_MIXED else MediaMetadata.MEDIA_TYPE_MUSIC)
        track?.let { metadata.setArtist(it.artist.name).setSubtitle(it.artist.name).setAlbumTitle(it.album?.title) }
        return MediaItem.Builder().setMediaId(id).setMediaMetadata(metadata.build()).build()
    }

    protected fun own(controller: ControllerInfo) =
        controller.uid == android.os.Process.myUid() && controller.packageName == app.packageName

    override fun onConnect(session: MediaSession, controller: ControllerInfo): MediaSession.ConnectionResult {
        val car = session.isAutoCompanionController(controller) || session.isAutomotiveController(controller)
        if (!car && !controller.isTrusted && !own(controller) && !session.isMediaNotificationController(controller))
            return MediaSession.ConnectionResult.reject()
        val library = own(controller) || car
        val commands = if (library) MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
            else MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
        val player = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
        if (!own(controller)) {
            player.remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
            val assistant = controller.isTrusted && controller.packageName == "com.google.android.googlequicksearchbox"
            if (!library && !assistant) player.remove(Player.COMMAND_SET_MEDIA_ITEM)
        }
        return MediaSession.ConnectionResult.accept(commands, player.build())
    }

    // Legacy Android Auto needs an immediate root. No file access or network I/O on this path.
    override fun onGetLibraryRoot(session: MediaLibrarySession, browser: ControllerInfo, params: LibraryParams?) =
        Futures.immediateFuture(LibraryResult.ofItem(CarCatalogue.Entry("root", "Orphic").row(), params))

    override fun onGetChildren(session: MediaLibrarySession, browser: ControllerInfo, parentId: String,
                               page: Int, pageSize: Int, params: LibraryParams?) =
        request<LibraryResult<ImmutableList<MediaItem>>> {
            val rows = children(parentId, page, pageSize)
                ?: return@request LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            LibraryResult.ofItemList(rows.map { it.row() }, params)
        }

    override fun onGetItem(session: MediaLibrarySession, browser: ControllerInfo, mediaId: String) =
        request<LibraryResult<MediaItem>> {
            val row = item(mediaId) ?: return@request LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            LibraryResult.ofItem(row.row(), null)
        }

    override fun onSearch(session: MediaLibrarySession, browser: ControllerInfo, query: String, params: LibraryParams?) =
        request {
            val count = search(query).size
            withContext(Dispatchers.Main.immediate) { session.notifySearchResultChanged(browser, query, count, params) }
            LibraryResult.ofVoid()
        }

    override fun onGetSearchResult(session: MediaLibrarySession, browser: ControllerInfo, query: String,
                                   page: Int, pageSize: Int, params: LibraryParams?) = request {
        LibraryResult.ofItemList(search(query, page, pageSize).map { it.row() }, params)
    }

    override fun onSetMediaItems(session: MediaSession, controller: ControllerInfo, mediaItems: List<MediaItem>,
                                 startIndex: Int, startPositionMs: Long): ListenableFuture<MediaItemsWithStartPosition> {
        if (own(controller) && mediaItems.all { it.requestMetadata.mediaUri != null }) {
            return super.onSetMediaItems(session, controller, mediaItems, startIndex, startPositionMs)
        }
        // Never play a caller-supplied URI, metadata or queue. Resolve an issued row
        // against the current collection and keep its exact duplicate position.
        return request {
            val row = mediaItems.single()
            require(row.requestMetadata.mediaUri == null && row.localConfiguration == null)
            val queue = requireNotNull(queue(row.mediaId, row.requestMetadata.searchQuery))
            val items = queue.items.map { requireNotNull(org.aura.player.item(it).playable(downloads)) }
            MediaItemsWithStartPosition(items, queue.startIndex, startPositionMs.takeIf { it >= 0 } ?: C.TIME_UNSET)
        }
    }

    override fun onAddMediaItems(session: MediaSession, controller: ControllerInfo,
                                 mediaItems: List<MediaItem>): ListenableFuture<List<MediaItem>> {
        if (!own(controller)) return Futures.immediateFailedFuture(SecurityException("Private queue"))
        val items = mediaItems.map { it.playable(downloads) ?: return Futures.immediateFailedFuture(
            IllegalArgumentException("Unavailable recording")) }
        return Futures.immediateFuture(items)
    }
}
