package xyz.midoriai.radio.cast

import android.content.Context
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManager
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.GooglePlayServicesManifestException
import com.google.android.gms.common.images.WebImage
import xyz.midoriai.radio.ui.screens.nowplaying.RadioPlaybackState

/** Cast is optional; a Play Services manifest problem must not stop local radio. */
internal fun isRadioCastAvailable(context: Context): Boolean = try {
    GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
} catch (_: GooglePlayServicesManifestException) {
    false
}

internal data class RadioCastStream(
    val url: String,
    val station: String,
    val appName: String,
    val artworkUrl: String,
) {
    fun mediaInfo(): MediaInfo = MediaInfo.Builder(url)
        .setContentUrl(url)
        .setContentType("audio/mpeg")
        .setStreamType(MediaInfo.STREAM_TYPE_LIVE)
        .setMetadata(
            MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                // Let Cast fetch the station's live artwork without reloading the audio
                // just to refresh metadata.
                putString(MediaMetadata.KEY_TITLE, station)
                putString(MediaMetadata.KEY_ARTIST, appName)
                addImage(WebImage(artworkUrl.toUri()))
            },
        )
        .build()
}

internal class RadioCastPlayback(
    private val onConnected: (hasReceiverMedia: Boolean) -> Unit,
    private val onDisconnected: () -> Unit,
    private val onState: (RadioPlaybackState) -> Unit,
    private val nextStream: () -> RadioCastStream,
) : SessionManagerListener<CastSession> {
    private var manager: SessionManager? = null
    private var session: CastSession? = null
    private var client: RemoteMediaClient? = null
    private var statusCallback: RemoteMediaClient.Callback? = null
    private var closed = false
    private var loadGeneration = 0L
    private var activeStream: RadioCastStream? = null
    private var startPending = false
    private var stopPending = false
    private var lastLoadTime = 0L
    private var playedSinceLoad = false
    private var wantsPlayback = false

    val isConnected: Boolean get() = client != null
    val isPlayingOrConnecting: Boolean get() = wantsPlayback

    fun start(context: Context) {
        if (!isRadioCastAvailable(context)) return
        val executor = ContextCompat.getMainExecutor(context)
        CastContext.getSharedInstance(context.applicationContext, executor)
            .addOnSuccessListener(executor) { castContext ->
                if (!closed) {
                    manager = castContext.sessionManager.also {
                        it.addSessionManagerListener(this, CastSession::class.java)
                        it.currentCastSession?.takeIf { current -> current.isConnected }?.let(::attach)
                    }
                }
            }
    }

    fun close() {
        closed = true
        manager?.removeSessionManagerListener(this, CastSession::class.java)
        manager = null
        clearSession()
    }

    fun play() {
        val receiver = client ?: return
        // An external pause can be resumed with a fresh live-edge load rather than a stale offset.
        if (!startPending && (stopPending || !receiver.isPlaying)) load()
    }

    fun stop() {
        val receiver = client ?: return
        val generation = ++loadGeneration
        val wasStarting = startPending
        startPending = false
        stopPending = true
        wantsPlayback = false
        onState(RadioPlaybackState.Stopped)
        receiver.stop().setResultCallback { result ->
            if (!isCurrent(receiver, generation)) return@setResultCallback
            stopPending = false
            if (!result.status.isSuccess && (receiver.isPlaying || wasStarting)) {
                // If STOP raced the initial LOAD, end the session so it cannot start later.
                manager?.endCurrentSession(true)
            }
        }
    }

    fun switchStation() {
        if (wantsPlayback) load()
    }

    private fun load() {
        val receiver = client ?: return
        val stream = nextStream()
        val generation = ++loadGeneration
        lastLoadTime = SystemClock.elapsedRealtime()
        playedSinceLoad = false
        activeStream = stream
        startPending = true
        stopPending = false
        wantsPlayback = true
        onState(RadioPlaybackState.Connecting)
        receiver.load(
            MediaLoadRequestData.Builder()
                .setMediaInfo(stream.mediaInfo())
                .setAutoplay(true)
                .build(),
        ).setResultCallback { result ->
            if (!isCurrent(receiver, generation)) return@setResultCallback
            startPending = false
            if (result.status.isSuccess) {
                update(receiver)
            } else {
                fail()
            }
        }
    }

    private fun isCurrent(receiver: RemoteMediaClient, generation: Long): Boolean =
        client === receiver && generation == loadGeneration

    private fun update(receiver: RemoteMediaClient) {
        if (client !== receiver || startPending || stopPending) return
        val status = receiver.mediaStatus ?: return
        val expected = activeStream
        if (expected != null && status.mediaInfo?.contentId != expected.url) return

        val elapsed = SystemClock.elapsedRealtime() - lastLoadTime
        when (castStatusAction(status.playerState, status.idleReason, wantsPlayback, elapsed, playedSinceLoad)) {
            CastStatusAction.Playing -> {
                playedSinceLoad = true
                wantsPlayback = true
                onState(RadioPlaybackState.Playing)
            }
            CastStatusAction.Connecting -> {
                wantsPlayback = true
                onState(RadioPlaybackState.Connecting)
            }
            CastStatusAction.Stopped -> {
                wantsPlayback = false
                onState(RadioPlaybackState.Stopped)
            }
            CastStatusAction.Reopen -> load()
            CastStatusAction.Error -> fail()
            CastStatusAction.Ignore -> Unit
        }
    }

    private fun fail() {
        wantsPlayback = false
        activeStream = null
        onState(RadioPlaybackState.CastError)
    }

    private fun attach(newSession: CastSession) {
        val receiver = newSession.remoteMediaClient ?: return
        if (session === newSession && client === receiver) {
            update(receiver)
            return
        }
        clearSession()
        session = newSession
        client = receiver
        statusCallback = object : RemoteMediaClient.Callback() {
            override fun onStatusUpdated() = update(receiver)
        }.also(receiver::registerCallback)
        onConnected(receiver.hasMediaSession())
        update(receiver)
    }

    private fun clearSession() {
        statusCallback?.let { client?.unregisterCallback(it) }
        statusCallback = null
        client = null
        session = null
        loadGeneration += 1
        startPending = false
        stopPending = false
        activeStream = null
        playedSinceLoad = false
        wantsPlayback = false
    }

    override fun onSessionStarted(session: CastSession, sessionId: String) = attach(session)

    override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = attach(session)

    override fun onSessionEnded(session: CastSession, error: Int) {
        if (this.session !== session) return
        clearSession()
        onDisconnected()
    }

    override fun onSessionStarting(session: CastSession) = Unit
    override fun onSessionStartFailed(session: CastSession, error: Int) = Unit
    override fun onSessionEnding(session: CastSession) = Unit
    override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
    override fun onSessionResumeFailed(session: CastSession, error: Int) = onSessionEnded(session, error)
    override fun onSessionSuspended(session: CastSession, reason: Int) = Unit
}

internal enum class CastStatusAction { Playing, Connecting, Stopped, Reopen, Error, Ignore }

internal fun castStatusAction(
    state: Int,
    idleReason: Int,
    wantsPlayback: Boolean,
    elapsedSinceLoadMs: Long,
    playedSinceLoad: Boolean = false,
): CastStatusAction = when (state) {
    MediaStatus.PLAYER_STATE_PLAYING -> CastStatusAction.Playing
    MediaStatus.PLAYER_STATE_LOADING, MediaStatus.PLAYER_STATE_BUFFERING -> CastStatusAction.Connecting
    MediaStatus.PLAYER_STATE_PAUSED -> CastStatusAction.Stopped
    MediaStatus.PLAYER_STATE_IDLE -> when {
        idleReason == MediaStatus.IDLE_REASON_ERROR && wantsPlayback ->
            // A finite MP3 response can end while the receiver regards it as live.
            // Retry only an established stream, not an initial or repeated load failure.
            if (playedSinceLoad && elapsedSinceLoadMs >= 3_000) CastStatusAction.Reopen else CastStatusAction.Error
        idleReason == MediaStatus.IDLE_REASON_FINISHED && wantsPlayback ->
            // Normal stream endings reopen live; a loop ending immediately is a failed source.
            if (elapsedSinceLoadMs >= 3_000) CastStatusAction.Reopen else CastStatusAction.Error
        idleReason == MediaStatus.IDLE_REASON_NONE && wantsPlayback -> CastStatusAction.Ignore
        else -> CastStatusAction.Stopped
    }
    else -> CastStatusAction.Ignore
}
