package com.example.ttalkkakplayer

import android.app.Activity
import android.content.Intent
import android.media.*
import android.media.session.*
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.widget.TextView
import kotlin.math.sin

/** 시험 전용: 영상 앱 흉내 (소리 내고, 이어폰 버튼을 받으면 멈춤·재생). 배포하지 않음 */
class PlayerActivity : Activity() {
    companion object { var s: MediaSession? = null; var t: AudioTrack? = null }
    private fun log(m: String) { Log.i("TestPlayer", m) }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); setContentView(TextView(this).apply { text = "PLAYER"; textSize = 40f })
        if (s == null) {
            s = MediaSession(applicationContext, "player").apply {
                setCallback(object : MediaSession.Callback() {
                    override fun onPlay() { log("key play"); play() }
                    override fun onPause() { log("key pause"); pause() }
                    override fun onSkipToNext() { log("key next") }
                    override fun onSkipToPrevious() { log("key prev") }
                }); isActive = true
            }
            val n = 44100
            t = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(n).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2).build().apply {
                    write(ShortArray(n) { (sin(it * .06) * 3000).toInt().toShort() }, 0, n); setLoopPoints(0, n, -1)
                }
        }
        cmd(intent)
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); cmd(i) }
    private fun cmd(i: Intent) { when (i.getStringExtra("cmd")) { "play" -> play(); "pause" -> pause() } }
    private fun st(x: Int) = s!!.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS).setState(x, 0, 1f).build())
    private fun play() { st(PlaybackState.STATE_PLAYING); t!!.play(); log("state playing") }
    private fun pause() { t!!.pause(); st(PlaybackState.STATE_PAUSED); log("state paused") }
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) log("down ${e.rawX.toInt()} ${e.rawY.toInt()}")
        if (e.actionMasked == MotionEvent.ACTION_UP) log("up ${e.rawX.toInt()} ${e.rawY.toInt()} ${e.eventTime - e.downTime}")
        return true
    }
}
