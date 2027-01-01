package com.example.secretai

import java.io.File

/** CPU가 빠른 계산 명령을 아는지 */
object Cpu { external fun fast(): Boolean }

/** C++ 엔진으로 가는 문. 전부 이 PC 안에서만 돎 */
object Native {
    private val win = System.getProperty("os.name").startsWith("Windows")
    private fun lib(n: String) = System.load(File(System.getProperty("secretai.lib", "."), if (win) "$n.dll" else "lib$n.so").absolutePath)
    val quick: Boolean
    init { lib("secretai-cpu"); quick = Cpu.fast(); lib(if (quick) "secretai-fast" else "secretai-base") }
    fun interface Progress { fun on(read: Int, total: Int, letters: Int, text: ByteArray?) }
    external fun load(path: ByteArray, threads: Int, ctx: Int, repack: Boolean): Long
    external fun quitLoad()
    external fun threads(h: Long, n: Int)
    external fun speed(h: Long): Double
    external fun generate(h: Long, roles: Array<ByteArray>, texts: Array<ByteArray>, max: Int, seed: Int, foreign: Boolean, count: Int, wild: Boolean, cb: Progress): Array<ByteArray>?
    external fun warm(h: Long, roles: Array<ByteArray>, texts: Array<ByteArray>): Boolean
    external fun choose(h: Long, k: Int)
    external fun stop(h: Long, on: Boolean)
    external fun reset(h: Long)
    external fun free(h: Long)
    external fun name(h: Long): ByteArray
}
