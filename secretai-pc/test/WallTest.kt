package com.example.secretai

import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** 진짜 SecretAI.exe 안에서 방화벽 막기가 통하는지 (시험에만 쓰고 앱에는 안 들어감) */
object WallTest {
    private fun out() = try { Socket().use { it.connect(InetSocketAddress("1.1.1.1", 443), 4000) }; "나감" } catch (e: Exception) { "막힘" }
    @JvmStatic fun main(a: Array<String>) { File(System.getenv("WALL_OUT")).writeText("전: ${Wall.up()} ${out()}\n막기: ${Wall.build()}\n후: ${Wall.up()} ${out()}\n${Wall.log}\n"); Runtime.getRuntime().halt(0) }
}
