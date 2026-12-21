package com.wincheng.fourdresults

data class JackpotLine(
    val label: String,
    val amount: String,
)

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
    val jackpots: List<JackpotLine> = emptyList(),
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

    fun topPairs(): List<Pair<String, String>> {
        val top = listOf(first, second, third)
        return listOf(
            top[0] to top[1],
            top[1] to top[0],
            top[0] to top[2],
            top[2] to top[0],
            top[1] to top[2],
            top[2] to top[1],
        )
    }

    fun isComplete(): Boolean =
        listOf(first, second, third).all { it.matches(FOUR) } &&
            special.isNotEmpty() && consolation.isNotEmpty() &&
            special.all { it.matches(FOUR) } && consolation.all { it.matches(FOUR) }

    companion object {
        private val FOUR = Regex("\\d{4}")
    }
}

data class JackpotBoard(
    val operator: String,
    val operatorName: String,
    val date: String,
    val drawNo: String,
    val numbers: List<String>,
    val extra: String,
    val prizes: List<JackpotLine>,
    val sourceNote: String,
)

data class OperatorState(
    val operator: String,
    val operatorName: String,
    val draw: Draw?,
    val error: String?,
)

data class FavoriteCombo(
    val id: String,
    val numbers: List<String>,
)

object Operators {
    const val MAGNUM = "magnum"
    const val DAMACAI = "damacai"
    const val TOTO = "toto"
    const val SINGAPORE = "singapore"
    const val SABAH = "sabah"
    const val STC = "stc"
    const val CASHSWEEP = "cashsweep"
    const val GD = "gd"
    const val SG_TOTO = "sgtoto"

    val ORDER = listOf(SINGAPORE, MAGNUM, DAMACAI, TOTO, SABAH, STC, CASHSWEEP, GD)

    fun nameOf(id: String): String = when (id) {
        MAGNUM -> "Magnum 4D"
        DAMACAI -> "Da Ma Cai"
        TOTO -> "Sports Toto"
        SINGAPORE -> "Singapore 4D"
        SABAH -> "Sabah 88"
        STC -> "Sandakan STC"
        CASHSWEEP -> "Cash Sweep"
        GD -> "豪龙 Grand Dragon"
        SG_TOTO -> "Singapore Toto"
        else -> id
    }
}
