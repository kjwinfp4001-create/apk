package com.example.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** 한국어로 말하기 */
class Speaker(ctx: Context) : TextToSpeech.OnInitListener {
    private val prefs = Prefs(ctx)
    private var ready = false
    private val queue = mutableListOf<String>()
    private val tts = TextToSpeech(ctx.applicationContext, this)

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        tts.language = Locale.KOREAN
        ready = true
        queue.forEach { speak(it) }
        queue.clear()
    }

    fun speak(text: String) {
        if (!prefs.voice || text.isBlank()) return
        if (!ready) { queue.clear(); queue.add(text); return }
        tts.setSpeechRate(prefs.rate)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u" + System.nanoTime())
    }

    fun stop() { if (ready) tts.stop() }

    fun shutdown() { tts.stop(); tts.shutdown() }
}
