package com.example.secretai

/** 이 폰에서 빠른 스레드 수 찾기. 켤 때 따로 재지 않고, 대화하면서 번갈아 써 보고 빠른 쪽에 머묾 */
class Pace(cores: Int, private val seen: MutableMap<Int, Double> = HashMap()) {
    private val tries = listOf(4, 2, 3).filter { it <= maxOf(2, cores - 1) }
    fun next() = tries.firstOrNull { it !in seen } ?: tries.maxByOrNull { seen[it]!! }!!
    fun saw(n: Int, speed: Double) { if (speed > 0) seen[n] = seen[n]?.let { it * .7 + speed * .3 } ?: speed }
    fun text() = seen.entries.joinToString(",") { "${it.key}:${it.value}" }
    companion object { fun of(cores: Int, s: String?) = Pace(cores, (s ?: "").split(",").mapNotNull { p -> p.split(":").let { if (it.size == 2) (it[0].toIntOrNull() ?: return@let null) to (it[1].toDoubleOrNull() ?: return@let null) else null } }.toMap(HashMap())) }
}
