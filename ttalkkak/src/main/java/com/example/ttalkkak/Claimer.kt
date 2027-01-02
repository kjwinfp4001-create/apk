package com.example.ttalkkak

import android.content.Context
import android.content.Intent
import android.media.*
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent

/**
 * 이어폰 버튼을 이 앱이 받게 함.
 * 안드로이드는 "가장 최근에 소리를 낸 앱"에 이어폰 버튼을 보낸다 →
 * 다른 앱(영상)이 소리를 내기 시작할 때마다 들리지 않는 소리를 0.6초 내서 이 앱이 맨 앞에 서게 한다.
 * 소리 차지(오디오 포커스)는 하지 않으므로 영상은 멈추지 않는다.
 */
class Claimer(private val c: Context, private val store: Store, private val onKey: (Int) -> Unit) {
    private val h = Handler(Looper.getMainLooper())
    private val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var session: MediaSession? = null
    private var track: AudioTrack? = null
    private var before: Set<AudioPlaybackConfiguration> = emptySet()
    private var busy = false
    private val later = Runnable { claim(0) }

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

    private fun media(l: List<AudioPlaybackConfiguration>) = l.filter {
        it.audioAttributes.usage in listOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)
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
        if (store.video || before.isEmpty()) claim(0)
    }

    fun stop() {
        h.removeCallbacksAndMessages(null)
        if (session == null) return
        am.unregisterAudioPlaybackCallback(sounds); am.unregisterAudioDeviceCallback(devices)
        track?.release(); track = null; busy = false
        session?.release(); session = null
    }

    /** "영상 볼 때도 쓰기"를 바꿨을 때 */
    fun refresh() { if (session != null && store.video) soon(0) }

    private fun soon(ms: Long) { h.removeCallbacks(later); h.postDelayed(later, ms) }

    private fun changed(now: Set<AudioPlaybackConfiguration>) {
        if (busy) return
        val r = Logic.claim((now - before).isNotEmpty(), now.isNotEmpty(), before.isNotEmpty(), store.video)
        before = now
        when (r) {
            Logic.Claim.NOW -> soon(250)
            Logic.Claim.LATER -> soon(20_000)   // 이어폰으로 멈춘 걸 이어폰으로 다시 켤 시간
            Logic.Claim.CANCEL -> h.removeCallbacks(later)
            Logic.Claim.NONE -> {}
        }
    }

    private fun state(play: Boolean) {
        session?.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            .setState(if (play) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, 0, if (play) 1f else 0f).build())
    }

    private fun claim(tries: Int) {
        if (session == null || busy) return
        busy = true
        try {
            val n = 44100 * 6 / 10
            track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(44100).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2).build()
                .apply { write(ShortArray(n), 0, n) }
            state(true); track?.play()
        } catch (e: Exception) { Log.w("Ttalkkak", "claim", e) }
        h.postDelayed({
            track?.release(); track = null; state(false)
            h.postDelayed({
                busy = false
                val now = media(am.activePlaybackConfigurations); val fresh = (now - before).isNotEmpty(); before = now
                val who = owner(); Log.i("Ttalkkak", "claim owner=$who")
                if (who != null && who != c.packageName && tries < 3 && (store.video || now.isEmpty())) h.postDelayed({ claim(tries + 1) }, 400)
                else if (fresh && store.video) soon(250)   // 나서는 사이에 새 소리가 시작됨
            }, 300)
        }, 600)
    }

    /** 지금 버튼을 받는 앱 (안드로이드 13부터 알 수 있음) */
    private fun owner(): String? = if (Build.VERSION.SDK_INT < 33) null else
        runCatching { (c.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager).mediaKeyEventSessionPackageName.ifEmpty { null } }.getOrNull()
}
