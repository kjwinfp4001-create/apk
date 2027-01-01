package com.example.secretai

/** C++ 엔진으로 가는 문. 전부 폰 안에서만 돎 */
object Native {
    init { System.loadLibrary("secretai") }
    fun interface Progress { fun on(read: Int, total: Int, letters: Int, text: ByteArray?) }
    external fun supported(): Boolean
    external fun load(path: ByteArray, threads: Int): Long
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
