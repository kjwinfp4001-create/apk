package com.example.infiniteplay

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import org.junit.After
import org.junit.Assert.assertTrue
import java.io.File

/** 폰 시험에서 같이 쓰는 도구 */
abstract class Phone {
    protected val ins = InstrumentationRegistry.getInstrumentation()
    protected val app = ins.targetContext
    protected val d = UiDevice.getInstance(ins)

    private var act: MainActivity? = null

    protected fun <T> ui(f: () -> T): T {
        var r: Result<T>? = null
        ins.runOnMainSync { r = runCatching(f) }
        return r!!.getOrThrow()
    }

    protected fun sh(c: String) = ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(c)).use { it.readBytes().decodeToString() }

    protected fun shot(n: String) {
        Thread.sleep(900)
        File(app.filesDir, "shot-$n.png").outputStream().use {
            ins.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    protected fun until(sec: Int, what: String, f: () -> Boolean) {
        val end = System.currentTimeMillis() + sec * 1000
        while (System.currentTimeMillis() < end) {
            if (ui(f)) return
            Thread.sleep(100)
        }
        throw AssertionError("시간 초과: $what")
    }

    protected fun file(asset: String, name: String): Item {
        val f = File(app.filesDir, name)
        ins.context.assets.open(asset).use { i -> f.outputStream().use { i.copyTo(it) } }
        return Store.read(app, Uri.fromFile(f))!!
    }

    protected fun open(): MainActivity {
        sh("pm grant ${app.packageName} android.permission.POST_NOTIFICATIONS")
        val a = ins.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        act = a
        until(15, "서비스 연결") { a.ctl != null }
        return a
    }

    @After
    fun close() {
        ui { act?.finish() }
        Thread.sleep(1500)
    }

    /** 파일 창에서 진짜로 골라 넣기 */
    protected fun pick(name: String) {
        assertTrue(tap(By.text("파일 추가"), 15))
        if (tap(By.textStartsWith(name), 10)) return
        tap(By.desc("Show roots"), 8) // '최근'에 없으면 다운로드 폴더로
        Thread.sleep(1500)
        tap(By.text("Downloads"), 8)
        assertTrue("파일 창에 $name 이 안 보임", tap(By.textStartsWith(name), 15))
    }

    protected fun tap(s: BySelector, sec: Int): Boolean {
        val end = System.currentTimeMillis() + sec * 1000
        while (System.currentTimeMillis() < end) {
            try {
                d.findObject(s)?.let { it.click(); return true }
            } catch (e: StaleObjectException) { }
            Thread.sleep(400)
        }
        return false
    }
}
