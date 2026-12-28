package com.example.infiniteplay

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** 화면과 서비스가 같이 보는 값 */
object Live {
    var laps = 1
    var startLaps = 1 // 이어 들을 때 시작할 바퀴 수
    var sleepAt = 0L
    val listeners = LinkedHashSet<() -> Unit>()
    fun changed() = listeners.toList().forEach { it() }
}

/** 화면을 꺼도, 앱을 나가도 계속 반복 재생하는 서비스 */
@OptIn(UnstableApi::class)
class PlayService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private val main = Handler(Looper.getMainLooper())
    private var errors = 0
    private val keep = object : Runnable {
        override fun run() {
            save()
            main.postDelayed(this, 5000)
        }
    }
    private val sleep = Runnable {
        player.pause()
        Live.sleepAt = 0
        Live.changed()
    }

    override fun onCreate() {
        super.onCreate()
        self = this
        Store.init(this)
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).setChannelName(R.string.ch_play).build()
                .apply { setSmallIcon(R.drawable.ic_stat) }
        )
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this, DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        // 영상도 소리만: 화면 쪽은 아예 풀지 않아서 배터리를 아낀다
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                when (reason) {
                    Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> Live.laps++
                    Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> if (player.currentMediaItemIndex == 0) Live.laps++
                    Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> if (player.repeatMode == Player.REPEAT_MODE_ONE) Live.laps = 1
                    else -> {
                        Live.laps = Live.startLaps
                        Live.startLaps = 1
                    }
                }
                item?.let { Store.cur = keyOf(it.mediaId) }
                save()
                Live.changed()
            }

            override fun onRepeatModeChanged(mode: Int) {
                Live.laps = 1
                Live.changed()
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                main.removeCallbacks(keep)
                if (playing) {
                    errors = 0
                    main.postDelayed(keep, 5000)
                } else save()
            }

            override fun onPlayerError(e: PlaybackException) {
                val name = Store.find(player.currentMediaItem?.mediaId?.let { songOf(it) })?.name ?: "파일"
                Toast.makeText(this@PlayService, "재생 불가: $name", Toast.LENGTH_LONG).show()
                val n = player.mediaItemCount
                if (++errors < n) { // 못 여는 파일은 건너뛴다
                    player.seekToDefaultPosition((player.currentMediaItemIndex + 1) % n)
                    player.prepare()
                    player.play()
                }
            }
        })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player).setSessionActivity(open).setCallback(object : MediaSession.Callback {
            override fun onAddMediaItems(
                s: MediaSession, c: MediaSession.ControllerInfo, list: MutableList<MediaItem>
            ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
                list.mapNotNull { m -> Store.find(songOf(m.mediaId))?.media(m.mediaId) }.toMutableList()
            )
        }).build()
    }

    private fun Item.media(m: String) = MediaItem.Builder().setMediaId(m).setUri(uri).setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setArtist(Store.plist(keyOf(m))?.name ?: "무한재생").build()
    ).build()

    /** 지금 자리를 적어 둔다 (멈출 때, 곡이 바뀔 때, 재생 중 5초마다) */
    private fun save() {
        val m = player.currentMediaItem?.mediaId ?: return
        Store.setPlace(keyOf(m), Place(songOf(m), player.currentPosition, Live.laps))
    }

    /** 꺼짐 예약 (분). 0이면 취소 */
    fun sleepIn(min: Int) {
        main.removeCallbacks(sleep)
        Live.sleepAt = if (min == 0) 0 else System.currentTimeMillis() + min * 60_000L
        if (min > 0) main.postDelayed(sleep, min * 60_000L)
        Live.changed()
    }

    override fun onGetSession(c: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(root: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        save()
        self = null
        main.removeCallbacks(sleep)
        main.removeCallbacks(keep)
        Live.sleepAt = 0
        session?.release()
        player.release()
        session = null
        super.onDestroy()
    }

    companion object {
        var self: PlayService? = null
    }
}
