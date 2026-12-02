package com.raijin.app.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class QueueTrack(
    val uri: String,
    val title: String,
    val artist: String,
)

data class PlayerUiState(
    val nowPlaying: QueueTrack? = null,
    val isPlaying: Boolean = false,
    val queue: List<QueueTrack> = emptyList(),
    val currentIndex: Int = -1,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
)

/**
 * Built-in Media3 audio player for Raijin with queue, shuffle, repeat, now playing, and playlists.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class RaijinPlayerService : MediaSessionService() {

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null

    private val eventTracker = PlayerEventTracker()
    private val tasteStore by lazy { MusicTasteStore(java.io.File(filesDir, "music_taste.json")) }
    private val eventScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
    )
    private var openTrackId: String? = null
    private var openTitle: String? = null
    private var openArtist: String? = null
    private var openDurationMs: Long = 0L

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm?.getNotificationChannel(CHANNEL_MUSIC) == null) {
                nm?.createNotificationChannel(
                    NotificationChannel(CHANNEL_MUSIC, "Raijin Music Playback", NotificationManager.IMPORTANCE_LOW),
                )
            }
        }
    }

    private fun buildPlayerNotification(title: String?, artist: String?): Notification {
        ensureChannel()
        return NotificationCompat.Builder(this, CHANNEL_MUSIC)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title?.takeIf { it.isNotBlank() } ?: "Raijin Player")
            .setContentText(artist?.takeIf { it.isNotBlank() } ?: "Playing local audio")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun promoteForeground(title: String? = null, artist: String? = null) {
        val notif = buildPlayerNotification(title, artist)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(PLAYER_NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(PLAYER_NOTIF_ID, notif)
            }
        }.onFailure { e ->
            Log.w(TAG, "Player startForeground fallback: ${e.message}")
            runCatching { startForeground(PLAYER_NOTIF_ID, notif) }
        }
    }

    private fun publishState() {
        val p = player ?: return
        val items = (0 until p.mediaItemCount).map { idx ->
            val mi = p.getMediaItemAt(idx)
            QueueTrack(
                uri = mi.localConfiguration?.uri?.toString().orEmpty(),
                title = mi.mediaMetadata.title?.toString().orEmpty().ifBlank { "Track ${idx + 1}" },
                artist = mi.mediaMetadata.artist?.toString().orEmpty(),
            )
        }
        val curIdx = p.currentMediaItemIndex.takeIf { it in items.indices } ?: -1
        val cur = items.getOrNull(curIdx)
        _uiState.value = PlayerUiState(
            nowPlaying = cur,
            isPlaying = p.isPlaying,
            queue = items,
            currentIndex = curIdx,
            shuffleEnabled = p.shuffleModeEnabled,
            repeatMode = p.repeatMode,
        )
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        promoteForeground()
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val p = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttrs, true)
            .build()
            .apply {
                setHandleAudioBecomingNoisy(true)
            }
        p.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                val id = openTrackId ?: return
                val oldUri = oldPosition.mediaItem?.localConfiguration?.uri?.toString()
                if (oldUri != null && oldUri != id) return
                if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                    reason == Player.DISCONTINUITY_REASON_SKIP ||
                    reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION ||
                    reason == Player.DISCONTINUITY_REASON_REMOVE
                ) {
                    recordEnd(id, oldPosition.positionMs)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val uri = mediaItem?.localConfiguration?.uri?.toString()
                if (uri != null) {
                    if (openTrackId != null && openTrackId != uri) {
                        eventTracker.onOpenAbandoned()
                        openTrackId = null
                        openDurationMs = 0L
                    }
                    openTrackId = uri
                    openTitle = mediaItem.mediaMetadata.title?.toString() ?: uri
                    openArtist = mediaItem.mediaMetadata.artist?.toString() ?: ""
                    openDurationMs = 0L
                    promoteForeground(openTitle, openArtist)
                    recordEvent(eventTracker.onTrackStart(uri, openTitle ?: uri, openArtist ?: ""))
                }
                publishState()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                publishState()
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                publishState()
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                publishState()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        val d = p.duration
                        if (d > 0) openDurationMs = d
                    }
                    Player.STATE_ENDED -> {
                        val id = openTrackId ?: return
                        recordEnd(id, openDurationMs)
                    }
                }
                publishState()
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.e(TAG, "ExoPlayer playback error: ${error.errorCodeName} — ${error.message}", error)
                eventTracker.onOpenAbandoned()
                openTrackId = null
                openDurationMs = 0L
                publishState()
            }
        })
        player = p
        mediaSession = MediaSession.Builder(this, p)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                ): MediaSession.ConnectionResult =
                    SessionTrustPolicy.connectionResultFor(session, controller.isTrusted)
            })
            .build()
        publishState()
    }

    private fun recordEnd(id: String, positionMs: Long) {
        val title = openTitle ?: id
        val artist = openArtist ?: ""
        val duration = openDurationMs
        openTrackId = null
        openDurationMs = 0L
        val event = eventTracker.onTrackEnd(id, title, artist, positionMs, duration) ?: return
        recordEvent(event)
    }

    private fun recordEvent(event: io.raijin.contract.MusicEvent) {
        eventScope.launch {
            runCatching { tasteStore.recordMusicEvent(event) }
                .onFailure { Log.w(TAG, "taste event not recorded: ${event.type}") }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promoteForeground(intent?.getStringExtra(EXTRA_TITLE), intent?.getStringExtra(EXTRA_ARTIST))
        when (intent?.action) {
            ACTION_PLAY_TRACK -> {
                val uri = intent.getStringExtra(EXTRA_URI)
                if (!uri.isNullOrBlank()) {
                    playQueueInternal(
                        listOf(QueueTrack(uri, intent.getStringExtra(EXTRA_TITLE).orEmpty(), intent.getStringExtra(EXTRA_ARTIST).orEmpty())),
                        startIndex = 0,
                    )
                }
            }
            ACTION_PLAY_QUEUE -> {
                val uris = intent.getStringArrayListExtra(EXTRA_URIS).orEmpty()
                val titles = intent.getStringArrayListExtra(EXTRA_TITLES).orEmpty()
                val artists = intent.getStringArrayListExtra(EXTRA_ARTISTS).orEmpty()
                val startIdx = intent.getIntExtra(EXTRA_START_INDEX, 0)
                val tracks = uris.mapIndexed { i, u ->
                    QueueTrack(u, titles.getOrElse(i) { "Track ${i + 1}" }, artists.getOrElse(i) { "" })
                }
                if (tracks.isNotEmpty()) playQueueInternal(tracks, startIdx.coerceIn(0, tracks.lastIndex))
            }
            ACTION_ENQUEUE_TRACK -> {
                val uri = intent.getStringExtra(EXTRA_URI)
                if (!uri.isNullOrBlank()) {
                    val p = player
                    if (p != null) {
                        p.addMediaItem(toMediaItem(QueueTrack(uri, intent.getStringExtra(EXTRA_TITLE).orEmpty(), intent.getStringExtra(EXTRA_ARTIST).orEmpty())))
                        if (p.playbackState == Player.STATE_IDLE) p.prepare()
                        publishState()
                    }
                }
            }
            ACTION_TOGGLE_PLAY_PAUSE -> {
                player?.let { if (it.isPlaying) it.pause() else it.play() }
                publishState()
            }
            ACTION_NEXT -> {
                player?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }
                publishState()
            }
            ACTION_PREV -> {
                player?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() else it.seekTo(0) }
                publishState()
            }
            ACTION_JUMP_INDEX -> {
                val idx = intent.getIntExtra(EXTRA_START_INDEX, 0)
                player?.let {
                    if (idx in 0 until it.mediaItemCount) {
                        it.seekTo(idx, 0L)
                        it.play()
                    }
                }
                publishState()
            }
            ACTION_TOGGLE_SHUFFLE -> {
                player?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
                publishState()
            }
            ACTION_TOGGLE_REPEAT -> {
                player?.let {
                    it.repeatMode = when (it.repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                }
                publishState()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun toMediaItem(track: QueueTrack): MediaItem = MediaItem.Builder()
        .setUri(Uri.parse(track.uri))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .setIsPlayable(true)
                .build(),
        )
        .build()

    private fun playQueueInternal(tracks: List<QueueTrack>, startIndex: Int) {
        val p = player ?: return
        p.setMediaItems(tracks.map(::toMediaItem), startIndex, 0L)
        p.prepare()
        p.play()
        publishState()
        Log.i(TAG, "Playing queue of ${tracks.size} track(s) starting at #$startIndex")
    }

    override fun onDestroy() {
        instance = null
        eventTracker.onOpenAbandoned()
        eventScope.cancel()
        mediaSession?.release()
        mediaSession = null
        player?.release()
        player = null
        _uiState.value = PlayerUiState()
        super.onDestroy()
    }

    companion object {
        const val ACTION_PLAY_TRACK = "com.raijin.app.media.action.PLAY_TRACK"
        const val ACTION_PLAY_QUEUE = "com.raijin.app.media.action.PLAY_QUEUE"
        const val ACTION_ENQUEUE_TRACK = "com.raijin.app.media.action.ENQUEUE_TRACK"
        const val ACTION_TOGGLE_PLAY_PAUSE = "com.raijin.app.media.action.TOGGLE_PLAY_PAUSE"
        const val ACTION_NEXT = "com.raijin.app.media.action.NEXT"
        const val ACTION_PREV = "com.raijin.app.media.action.PREV"
        const val ACTION_JUMP_INDEX = "com.raijin.app.media.action.JUMP_INDEX"
        const val ACTION_TOGGLE_SHUFFLE = "com.raijin.app.media.action.TOGGLE_SHUFFLE"
        const val ACTION_TOGGLE_REPEAT = "com.raijin.app.media.action.TOGGLE_REPEAT"
        const val EXTRA_URI = "com.raijin.app.media.extra.URI"
        const val EXTRA_TITLE = "com.raijin.app.media.extra.TITLE"
        const val EXTRA_ARTIST = "com.raijin.app.media.extra.ARTIST"
        const val EXTRA_URIS = "com.raijin.app.media.extra.URIS"
        const val EXTRA_TITLES = "com.raijin.app.media.extra.TITLES"
        const val EXTRA_ARTISTS = "com.raijin.app.media.extra.ARTISTS"
        const val EXTRA_START_INDEX = "com.raijin.app.media.extra.START_INDEX"
        private const val CHANNEL_MUSIC = "raijin_music_playback"
        private const val PLAYER_NOTIF_ID = 42
        private const val TAG = "RaijinPlayerService"

        @Volatile var instance: RaijinPlayerService? = null
            private set

        private val _uiState = MutableStateFlow(PlayerUiState())
        val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

        private fun startServiceCompat(context: Context, intent: Intent) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.w(TAG, "startForegroundService failed (${e.javaClass.simpleName}), trying startService")
                runCatching { context.startService(intent) }
            }
        }

        fun playTrack(context: Context, track: LibraryTrack) {
            val intent = Intent(context, RaijinPlayerService::class.java).apply {
                action = ACTION_PLAY_TRACK
                putExtra(EXTRA_URI, track.contentUri)
                putExtra(EXTRA_TITLE, track.title)
                putExtra(EXTRA_ARTIST, track.artist)
            }
            startServiceCompat(context, intent)
        }

        fun playQueue(context: Context, tracks: List<LibraryTrack>, startIndex: Int = 0) {
            if (tracks.isEmpty()) return
            val intent = Intent(context, RaijinPlayerService::class.java).apply {
                action = ACTION_PLAY_QUEUE
                putStringArrayListExtra(EXTRA_URIS, ArrayList(tracks.map { it.contentUri }))
                putStringArrayListExtra(EXTRA_TITLES, ArrayList(tracks.map { it.title }))
                putStringArrayListExtra(EXTRA_ARTISTS, ArrayList(tracks.map { it.artist }))
                putExtra(EXTRA_START_INDEX, startIndex)
            }
            startServiceCompat(context, intent)
        }

        fun enqueueTrack(context: Context, track: LibraryTrack) {
            val intent = Intent(context, RaijinPlayerService::class.java).apply {
                action = ACTION_ENQUEUE_TRACK
                putExtra(EXTRA_URI, track.contentUri)
                putExtra(EXTRA_TITLE, track.title)
                putExtra(EXTRA_ARTIST, track.artist)
            }
            startServiceCompat(context, intent)
        }

        fun togglePlayPause(context: Context) = startServiceCompat(context, Intent(context, RaijinPlayerService::class.java).setAction(ACTION_TOGGLE_PLAY_PAUSE))
        fun next(context: Context) = startServiceCompat(context, Intent(context, RaijinPlayerService::class.java).setAction(ACTION_NEXT))
        fun previous(context: Context) = startServiceCompat(context, Intent(context, RaijinPlayerService::class.java).setAction(ACTION_PREV))
        fun jumpTo(context: Context, index: Int) = startServiceCompat(context, Intent(context, RaijinPlayerService::class.java).setAction(ACTION_JUMP_INDEX).putExtra(EXTRA_START_INDEX, index))
        fun toggleShuffle(context: Context) = startServiceCompat(context, Intent(context, RaijinPlayerService::class.java).setAction(ACTION_TOGGLE_SHUFFLE))
        fun toggleRepeat(context: Context) = startServiceCompat(context, Intent(context, RaijinPlayerService::class.java).setAction(ACTION_TOGGLE_REPEAT))
    }
}
