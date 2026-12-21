package com.wincheng.fourdresults

data class Draw(
    val operator: String,
    val operatorName: String,
    val date: String,
    val drawNo: String,
    val first: String,
    val second: String,
    val third: String,
    val special: List<String>,
    val consolation: List<String>,
    val sourceNote: String,
    val verified: Boolean,
) {
    fun key(): String = "$operator|$date|$drawNo"

    fun allNumbers(): List<String> = listOf(first, second, third) + special + consolation

    fun prizeOf(number: String): String? = when (number) {
        first -> "头奖"
        second -> "二奖"
        third -> "三奖"
        in special -> "特别奖"
        in consolation -> "安慰奖"
        else -> null
    }

    fun isComplete(): Boolean {
        val numbers = allNumbers()
        return first.matches(FOUR) && second.matches(FOUR) && third.matches(FOUR) &&
            special.size == 10 && consolation.size == 10 &&
            special.all { it.matches(FOUR) } && consolation.all { it.matches(FOUR) } &&
            numbers.size == 23
    }

    companion object {
        private val FOUR = Regex("\\d{4}")
    }
}

data class OperatorState(
    val operator: String,
    val operatorName: String,
    val draw: Draw?,
    val error: String?,
)

object Operators {
    const val MAGNUM = "magnum"
    const val DAMACAI = "damacai"
    const val TOTO = "toto"
    const val SINGAPORE = "singapore"

    val ORDER = listOf(SINGAPORE, MAGNUM, DAMACAI, TOTO)

    fun nameOf(id: String): String = when (id) {
        MAGNUM -> "Magnum 4D"
        DAMACAI -> "Da Ma Cai"
        TOTO -> "Sports Toto"
        SINGAPORE -> "Singapore Pools"
        else -> id
    }
}
