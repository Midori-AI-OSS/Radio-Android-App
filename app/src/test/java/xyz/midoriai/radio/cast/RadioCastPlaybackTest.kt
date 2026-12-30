package xyz.midoriai.radio.cast

import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.midoriai.radio.radioapi.buildArtworkImageUrl
import xyz.midoriai.radio.radioapi.buildStreamUrl

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RadioCastPlaybackTest {
    @Test
    fun receiverLoadsTheSelectedStationAndQualityAsLiveMp3() {
        val url = buildStreamUrl(channel = "test station", quality = "high")
        val info = RadioCastStream(
            url = url,
            station = "Test station",
            appName = "Midori AI Radio",
            artworkUrl = buildArtworkImageUrl("test station"),
        ).mediaInfo()

        assertEquals(url, info.contentUrl)
        assertEquals(url, info.contentId)
        assertEquals("audio/mpeg", info.contentType)
        assertEquals(MediaInfo.STREAM_TYPE_LIVE, info.streamType)
        assertEquals("Test station", info.metadata?.getString(MediaMetadata.KEY_TITLE))
        assertEquals(
            "https://radio.midori-ai.xyz/radio/v1/art/image?channel=test%20station",
            info.metadata?.images?.single()?.url?.toString(),
        )
    }

    @Test
    fun activeStreamReopensAtItsEndButNeverAfterStop() {
        assertEquals(CastStatusAction.Reopen, ended(wantsPlayback = true, elapsed = 60_000))
        assertEquals(CastStatusAction.Stopped, ended(wantsPlayback = false, elapsed = 60_000))
        assertEquals(CastStatusAction.Error, ended(wantsPlayback = true, elapsed = 500))
    }

    @Test
    fun receiverStateDistinguishesPlayingBufferingStoppedAndFailed() {
        assertEquals(CastStatusAction.Playing, status(MediaStatus.PLAYER_STATE_PLAYING))
        assertEquals(CastStatusAction.Connecting, status(MediaStatus.PLAYER_STATE_BUFFERING))
        assertEquals(CastStatusAction.Stopped, status(MediaStatus.PLAYER_STATE_PAUSED))
        assertEquals(CastStatusAction.Error, status(MediaStatus.PLAYER_STATE_IDLE, MediaStatus.IDLE_REASON_ERROR))
        assertEquals(CastStatusAction.Ignore, status(MediaStatus.PLAYER_STATE_IDLE))
    }

    @Test
    fun receiverErrorCanReopenAnEstablishedStreamButNotAFailedLoad() {
        fun failed(played: Boolean) = castStatusAction(
            MediaStatus.PLAYER_STATE_IDLE,
            MediaStatus.IDLE_REASON_ERROR,
            wantsPlayback = true,
            elapsedSinceLoadMs = 30_000,
            playedSinceLoad = played,
        )

        assertEquals(CastStatusAction.Reopen, failed(played = true))
        assertEquals(CastStatusAction.Error, failed(played = false))
    }

    private fun ended(wantsPlayback: Boolean, elapsed: Long) =
        castStatusAction(MediaStatus.PLAYER_STATE_IDLE, MediaStatus.IDLE_REASON_FINISHED, wantsPlayback, elapsed)

    private fun status(state: Int, reason: Int = MediaStatus.IDLE_REASON_NONE) =
        castStatusAction(state, reason, wantsPlayback = true, elapsedSinceLoadMs = 30_000)
}
