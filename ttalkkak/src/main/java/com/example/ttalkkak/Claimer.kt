package com.example.ttalkkak

import android.content.Context
import android.content.Intent
import android.media.*
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent

/**
 * 이어폰 버튼을 이 앱이 받게 함.
 * 안드로이드는 "가장 최근에 소리를 내기 시작한 앱"에 이어폰 버튼을 보낸다 →
 * 다른 앱(영상)이 소리를 내기 시작할 때마다 들리지 않는 소리를 새로 틀어 이 앱이 맨 앞에 선다.
 * 먼저 멈추면 영상 앱이 다시 맨 앞이 되므로, 다른 소리가 나는 동안은 계속 틀어 둔다.
 * 소리 차지(오디오 포커스)는 하지 않으므로 영상은 멈추지 않는다.
 */
class Claimer(private val c: Context, private val store: Store, private val onKey: (Int) -> Unit) {
    private val h = Handler(Looper.getMainLooper())
    private val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var session: MediaSession? = null
    private var track: AudioTrack? = null
    private var before: Set<AudioPlaybackConfiguration> = emptySet()
    private val later = Runnable { claim() }
    private val quiet = Runnable { if (before.isEmpty()) hush() }

    private val sounds = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(l: MutableList<AudioPlaybackConfiguration>) { changed(media(l)) }
    }
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(a: Array<out AudioDeviceInfo>) {
            // 이어폰이 새로 연결되면 다시 맨 앞으로
            if (a.any { it.isSink && it.type in listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, 26) } &&
                (store.video || before.isEmpty())) soon(2000)
        }
    }

    /** 다른 앱이 내는 영상·음악·게임 소리. 이 앱 소리는 종류를 SONIFICATION으로 달아서 구별함 */
    private fun media(l: List<AudioPlaybackConfiguration>) = l.filter {
        it.audioAttributes.usage in listOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN) &&
            it.audioAttributes.contentType != AudioAttributes.CONTENT_TYPE_SONIFICATION
    }.toSet()

    fun start() {
        if (session != null) return
        session = MediaSession(c, "ttalkkak").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onMediaButtonEvent(i: Intent): Boolean {
                    @Suppress("DEPRECATION") val e = i.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
                    val p = Logic.presses(e.keyCode); if (p == 0) return false
                    if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) onKey(p)
                    return true
                }
            }, h)
            isActive = true
        }
        state(false)
        before = media(am.activePlaybackConfigurations)
        am.registerAudioPlaybackCallback(sounds, h); am.registerAudioDeviceCallback(devices, h)
        if (store.video || before.isEmpty()) claim()
    }

    fun stop() {
        h.removeCallbacksAndMessages(null)
        if (session == null) return
        am.unregisterAudioPlaybackCallback(sounds); am.unregisterAudioDeviceCallback(devices)
        hush(); session?.release(); session = null
    }

    /** "영상 볼 때도 쓰기"를 바꿨을 때 */
    fun refresh() { if (session != null) { if (store.video) soon(0) else if (before.isNotEmpty()) { h.removeCallbacks(later); hush() } } }

    private fun soon(ms: Long) { h.removeCallbacks(later); h.postDelayed(later, ms) }

    private fun changed(now: Set<AudioPlaybackConfiguration>) {
        val r = Logic.claim((now - before).isNotEmpty(), now.isNotEmpty(), before.isNotEmpty(), store.video)
        before = now
        if (now.isEmpty()) { h.removeCallbacks(quiet); h.postDelayed(quiet, 1000) }
        when (r) {
            Logic.Claim.NOW -> soon(250)
            Logic.Claim.LATER -> soon(20_000)   // 이어폰으로 멈춘 걸 이어폰으로 다시 켤 시간
            Logic.Claim.CANCEL -> { h.removeCallbacks(later); hush() }
            Logic.Claim.NONE -> {}
        }
    }

    private fun state(play: Boolean) {
        session?.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            .setState(if (play) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, 0, if (play) 1f else 0f).build())
    }

    private fun hush() { track?.release(); track = null; state(false) }

    private fun claim() {
        if (session == null) return
        h.removeCallbacks(later); h.removeCallbacks(quiet); track?.release(); track = null
        try {
            val n = 44100
            track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(n).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2).build()
                .apply { write(ShortArray(n), 0, n); setLoopPoints(0, n, -1) }
            state(true); track?.play(); Log.i("Ttalkkak", "claim others=${before.size}")
        } catch (e: Exception) { Log.w("Ttalkkak", "claim", e) }
        h.postDelayed(quiet, 800)   // 다른 소리가 없으면 바로 쉼
    }
}
