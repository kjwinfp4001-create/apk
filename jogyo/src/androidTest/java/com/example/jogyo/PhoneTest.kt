package com.example.jogyo

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PhoneTest {
    @Test fun song() {
        val ins = InstrumentationRegistry.getInstrumentation(); val c = ins.targetContext
        for (n in listOf("song.mp3", "me.mp3")) ins.context.assets.open(n).use { i -> File(c.filesDir, n).outputStream().use { i.copyTo(it) } }
        val a = ins.startActivitySync(android.content.Intent(c, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val v = Media.mono22(Media.decode(c, Uri.fromFile(File(c.filesDir, "me.mp3")), 600) {}); Dsp.writeWav(File(c.filesDir, "me.wav"), listOf(v), Engine.SR)
        val out = File(c.filesDir, "song.wav"); val t = System.currentTimeMillis()
        a.makeSong(Uri.fromFile(File(c.filesDir, "song.mp3")), JSONObject("{}"), out) { _, _ -> }
        val r = Dsp.readWav(out); val rms = Dsp.rms(r.first[0], 4410).maxOf { it }
        println("PHONE ${r.first[0].size / r.second}초 노래 ${(System.currentTimeMillis() - t) / 1000}초 걸림, 크기 $rms"); android.util.Log.i("PHONE", "${r.first[0].size / r.second}s song took ${(System.currentTimeMillis() - t) / 1000}s rms $rms")
        check(r.first[0].size > 44100 * 5 && rms > .02f)
        a.runOnUiThread { a.web.reload() }; Thread.sleep(2500)
    }
}
