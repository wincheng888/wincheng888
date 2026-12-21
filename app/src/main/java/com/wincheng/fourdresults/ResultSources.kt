package com.wincheng.fourdresults

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale

data class RefreshBundle(
    val states: List<OperatorState>,
    val draws: List<Draw>,
    val boards: List<JackpotBoard>,
)

object ResultSources {
    private val iso = DateTimeFormatter.ISO_LOCAL_DATE
    private val dmy = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    private val sgDate = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale.ENGLISH)
    private val stcDate = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)

    fun refreshLatest(): RefreshBundle {
        val draws = mutableListOf<Draw>()
        val states = Operators.ORDER.map { operator ->
            try {
                val draw = latestOf(operator) ?: throw IllegalStateException("没有读到完整成绩")
                if (!draw.isComplete()) throw IllegalStateException("成绩不完整")
                draws += draw
                OperatorState(operator, Operators.nameOf(operator), draw, null)
            } catch (error: Exception) {
                OperatorState(operator, Operators.nameOf(operator), null, friendly(error))
            }
        }
        val boards = runCatching { listOf(singaporeToto()) }.getOrDefault(emptyList())
        return RefreshBundle(states, draws, boards)
    }

    fun refreshHistory(): List<Draw> {
        val draws = mutableListOf<Draw>()
        draws += runCatching { magnumHistory(20) }.getOrDefault(emptyList())
        draws += runCatching { damacaiHistory(12) }.getOrDefault(emptyList())
        draws += runCatching { singaporeHistory(12) }.getOrDefault(emptyList())
        draws += runCatching { totoHistory(8) }.getOrDefault(emptyList())
        draws += runCatching { stcHistory() }.getOrDefault(emptyList())
        draws += runCatching { sabahHistory(8) }.getOrDefault(emptyList())
        return draws.filter { it.isComplete() }
    }

    private fun latestOf(operator: String): Draw? = when (operator) {
        Operators.MAGNUM -> magnumHistory(1).firstOrNull()
        Operators.DAMACAI -> damacaiHistory(1).firstOrNull()
        Operators.SINGAPORE -> singaporeHistory(1).firstOrNull()
        Operators.TOTO -> totoLatest()
        Operators.SABAH -> sabahLatest()
        Operators.STC -> stcHistory().firstOrNull()
        Operators.CASHSWEEP -> cashSweepLatest()
        Operators.GD -> grandDragonLatest()
        else -> null
    }

    private fun magnumHistory(limit: Int): List<Draw> {
        val end = LocalDate.now(java.time.ZoneId.of("Asia/Kuala_Lumpur")).plusDays(1).format(iso)
        val array = JSONArray(Http.get("https://www.magnum4d.my/results/past/between-dates/null/$end/$limit"))
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                add(
                    Draw(
                        operator = Operators.MAGNUM,
                        operatorName = Operators.nameOf(Operators.MAGNUM),
                        date = LocalDate.parse(item.getString("DrawDate"), dmy).format(iso),
                        drawNo = item.getString("DrawID"),
                        first = pad4(item.getString("FirstPrize")),
                        second = pad4(item.getString("SecondPrize")),
                        third = pad4(item.getString("ThirdPrize")),
                        special = (1..10).map { pad4(item.getString("Special$it")) },
                        consolation = (1..10).map { pad4(item.getString("Console$it")) },
                        sourceNote = "来源：Magnum 官网。最终以官方公布为准。",
                        verified = item.optBoolean("Official", true),
                        jackpots = listOf(
                            JackpotLine("4D Jackpot 1", rm(item.optString("Jackpot1Amount"))),
                            JackpotLine("4D Jackpot 2", rm(item.optString("Jackpot2Amount"))),
                            JackpotLine("Jackpot Gold 1", rm(item.optString("GoldJackpot1Amount"))),
                            JackpotLine("Jackpot Gold 2", rm(item.optString("GoldJackpot2Amount"))),
                        ).filter { it.amount.isNotBlank() },
                    ),
                )
            }
        }
    }

    private fun damacaiHistory(limit: Int): List<Draw> {
        val home = Http.get("https://www.damacai.com.my/")
        val session = Regex("""cookiesession["']?\s*[:=]\s*["']?(\d+)""")
            .find(home)?.groupValues?.get(1)
            ?: throw IllegalStateException("Da Ma Cai 页面结构已变化")
        val dates = JSONObject(Http.get("https://www.damacai.com.my/ListPastResult"))
            .getString("drawdate").trim().split(Regex("\\s+")).filter { it.length == 8 }
        return dates.takeLast(limit).reversed().mapNotNull { ymd ->
            runCatching { damacaiDraw(ymd, session) }.getOrNull()
        }
    }

    private fun damacaiDraw(ymd: String, session: String): Draw {
        val link = JSONObject(
            Http.get(
                "https://www.damacai.com.my/callpassresult?pastdate=$ymd",
                mapOf("cookiesession" to session),
            ),
        ).getString("link")
        val draw = JSONObject(Http.get(link))
        return Draw(
            operator = Operators.DAMACAI,
            operatorName = Operators.nameOf(Operators.DAMACAI),
            date = LocalDate.parse(draw.getString("drawDate"), dmy).format(iso),
            drawNo = draw.getString("drawNo"),
            first = pad4(draw.getString("p1")),
            second = pad4(draw.getString("p2")),
            third = pad4(draw.getString("p3")),
            special = draw.getJSONArray("starterList").toStringList().map(::pad4),
            consolation = draw.getJSONArray("consolidateList").toStringList().map(::pad4),
            sourceNote = "来源：Da Ma Cai 官网。最终以官方公布为准。",
            verified = true,
            jackpots = listOf(
                JackpotLine("1+3D Jackpot 1", rm(draw.optString("1+3DJackpot1"))),
                JackpotLine("1+3D Jackpot 2", rm(draw.optString("1+3DJackpot2"))),
                JackpotLine("3D Jackpot", rm(draw.optString("3DJackpot"))),
            ).filter { it.amount.isNotBlank() },
        )
    }

    private fun singaporeHistory(limit: Int): List<Draw> {
        val listHtml = Http.get("https://www.singaporepools.com.sg/DataFileArchive/Lottery/Output/fourd_result_draw_list_en.html")
        return Regex("""<option value='(\d+)'[^>]*>([^<]+)</option>""").findAll(listHtml).take(limit).mapNotNull { match ->
            runCatching { singaporeDraw(match.groupValues[1]) }.getOrNull()
        }.toList()
    }

    private fun singaporeDraw(drawNo: String): Draw {
        val token = Base64.getEncoder().encodeToString("DrawNumber=$drawNo".toByteArray(StandardCharsets.UTF_8))
        val html = Http.get(
            "https://www.singaporepools.com.sg/en/product/pages/4d_results.aspx?sppl=" +
                URLEncoder.encode(token, StandardCharsets.UTF_8.name()),
        )
        val dateText = Regex("""class='drawDate'>([^<]+)<""").find(html)?.groupValues?.get(1)?.trim()
            ?: throw IllegalStateException("Singapore 日期缺失")
        return Draw(
            operator = Operators.SINGAPORE,
            operatorName = Operators.nameOf(Operators.SINGAPORE),
            date = LocalDate.parse(dateText, sgDate).format(iso),
            drawNo = Regex("""Draw No\.\s*(\d+)""").find(html)?.groupValues?.get(1) ?: drawNo,
            first = pad4(capture(html, "tdFirstPrize")),
            second = pad4(capture(html, "tdSecondPrize")),
            third = pad4(capture(html, "tdThirdPrize")),
            special = numbersIn(html, "tbodyStarterPrizes"),
            consolation = numbersIn(html, "tbodyConsolationPrizes"),
            sourceNote = "来源：Singapore Pools 官网。Singapore 4D 没有积宝奖金。最终以官方公布为准。",
            verified = true,
        )
    }

    private fun singaporeToto(): JackpotBoard {
        val html = Http.get("https://www.singaporepools.com.sg/DataFileArchive/Lottery/Output/toto_result_top_draws_en.html")
        val text = html.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ")
        val dateText = Regex("""([A-Za-z]{3}, \d{2} [A-Za-z]{3} \d{4}) Draw No\. (\d+)""").find(text)
            ?: throw IllegalStateException("Singapore Toto 日期缺失")
        val numbers = Regex("""Winning Numbers ((?:\d{1,2} ){6})Additional Number (\d{1,2})""")
            .find(text) ?: throw IllegalStateException("Singapore Toto 号码缺失")
        val prize = Regex("""Group 1 Prize \$([0-9,]+)""").find(text)?.groupValues?.get(1).orEmpty()
        return JackpotBoard(
            operator = Operators.SG_TOTO,
            operatorName = Operators.nameOf(Operators.SG_TOTO),
            date = LocalDate.parse(dateText.groupValues[1], sgDate).format(iso),
            drawNo = dateText.groupValues[2],
            numbers = numbers.groupValues[1].trim().split(" ").map { it.padStart(2, '0') },
            extra = numbers.groupValues[2].padStart(2, '0'),
            prizes = listOf(JackpotLine("Group 1 积宝", if (prize.isBlank()) "" else "S$ $prize")).filter { it.amount.isNotBlank() },
            sourceNote = "来源：Singapore Pools 官网。最终以官方公布为准。",
        )
    }

    private fun totoLatest(): Draw = totoHistory(1).firstOrNull()
        ?: throw IllegalStateException("Sports Toto 成绩暂时无法核对")

    private fun totoHistory(limit: Int): List<Draw> {
        val official = runCatching { officialToto() }.getOrNull()
        if (official != null) return listOf(official)
        val history = JSONObject(Http.get("https://4dlivetoday.com/api/v1/operators/toto?limit=$limit"))
        val rows = history.getJSONObject("data").getJSONArray("results")
        return buildList {
            for (i in 0 until rows.length()) {
                val candidate = fromLiveToday(rows.getJSONObject(i))
                val other = runCatching { lottoToto(candidate.date) }.getOrNull()
                if (other != null && sameNumbers(candidate, other) && candidate.isComplete()) {
                    add(
                        candidate.copy(
                            sourceNote = "Sports Toto 官网目前拒绝自动读取。号码由两个公开来源交叉核对，积宝金额未能从官网读取。请以 sportstoto.com.my 为准。",
                        ),
                    )
                }
            }
        }
    }

    private fun officialToto(): Draw {
        val html = Http.get("https://www.sportstoto.com.my/")
        if (html.contains("Access Denied")) throw IllegalStateException("HTTP 403")
        throw IllegalStateException("Sports Toto 官网页面结构待核对")
    }

    private fun sabahLatest(): Draw {
        val html = Http.get("https://www.diriwan88.com/cms/default.asp")
        return parseSabah(html)
    }

    private fun sabahHistory(limit: Int): List<Draw> {
        val home = Http.get("https://www.diriwan88.com/cms/default.asp")
        val dates = Regex("""DrawDate=(\d{8})""").findAll(home).map { it.groupValues[1] }.distinct().toList().takeLast(limit).reversed()
        val latest = parseSabah(home)
        val older = dates.filter { it != latest.date.replace("-", "") }.mapNotNull { ymd ->
            runCatching {
                parseSabah(Http.get("https://www.diriwan88.com/App88/Result/Result.asp?Show=Yes&DataAction=Apply&DrawDate=$ymd"))
            }.getOrNull()
        }
        return (listOf(latest) + older).distinctBy { it.date }
    }

    private fun parseSabah(html: String): Draw {
        val dateText = Regex("""(\d{1,2}-[A-Za-z]{3}-\d{4})""").find(html)?.groupValues?.get(1)
            ?: throw IllegalStateException("Sabah 88 日期缺失")
        val drawNo = Regex("""DRAW NO\.\s*:\s*</span>\s*<span[^>]*>\s*([^<]+)""").find(html)?.groupValues?.get(1)?.trim()
            ?: Regex("""(\d{3,5}/\d{2})""").find(html)?.groupValues?.get(1).orEmpty()
        val top = Regex("""DrawType=L4&Number=(\d{4})""").findAll(html).map { it.groupValues[1] }.toList()
        if (top.size < 23) throw IllegalStateException("Sabah 88 号码不完整")
        val jackpotBlock = html.substringAfter("SABAH 4D JACKPOT").substringBefore("SABAH 3D")
        val jackpotAmounts = Regex("""RM\s*[0-9,]+\.\d{2}""").findAll(jackpotBlock).map { it.value }.toList()
        val jackpot1 = jackpotAmounts.getOrNull(0)
        val jackpot2 = jackpotAmounts.getOrNull(1)
        return Draw(
            operator = Operators.SABAH,
            operatorName = Operators.nameOf(Operators.SABAH),
            date = LocalDate.parse(dateText, DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH)).format(iso),
            drawNo = drawNo,
            first = top[0],
            second = top[1],
            third = top[2],
            special = top.subList(3, 13),
            consolation = top.subList(13, 23),
            sourceNote = "来源：Sabah 88 官网。最终以官方公布为准。",
            verified = true,
            jackpots = listOfNotNull(
                jackpot1?.let { JackpotLine("4D Jackpot 1", it) },
                jackpot2?.let { JackpotLine("4D Jackpot 2", it) },
            ),
        )
    }

    private fun stcHistory(): List<Draw> {
        val home = Http.get("https://stc4d.com/")
        val jackpot1 = Regex("""4D Jackpot 1</div>\s*<div[^>]*>\s*(RM\s*[0-9,]+\.\d{2})""").find(home)?.groupValues?.get(1)
        val jackpot2 = Regex("""Jackpot 2 Pool</span>\s*<strong>(RM\s*[0-9,]+\.\d{2})</strong>""").find(home)?.groupValues?.get(1)
        val html = Http.get("https://stc4d.com/results")
        return Regex("""openResult\((\{.*?\})\)""").findAll(html).mapNotNull { match ->
            val obj = JSONObject(match.groupValues[1].replace("\\/", "/"))
            val first = obj.optString("first")
            if (!first.matches(Regex("\\d{4}"))) return@mapNotNull null
            val dateText = obj.getString("date").substringBefore(" (").trim()
            Draw(
                operator = Operators.STC,
                operatorName = Operators.nameOf(Operators.STC),
                date = LocalDate.parse(dateText, stcDate).format(iso),
                drawNo = obj.getString("draw_no"),
                first = pad4(first),
                second = pad4(obj.getString("second")),
                third = pad4(obj.getString("third")),
                special = obj.getJSONArray("special").toStringList().map(::pad4),
                consolation = obj.getJSONArray("consolation").toStringList().map(::pad4),
                sourceNote = "来源：STC 官网。最终以官方公布为准。",
                verified = true,
                jackpots = listOfNotNull(
                    jackpot1?.let { JackpotLine("4D Jackpot 1", it) },
                    jackpot2?.let { JackpotLine("4D Jackpot 2", it) },
                ),
            )
        }.toList()
    }

    private fun cashSweepLatest(): Draw {
        val obj = JSONObject(Http.get("https://www.cashsweep.my/api/results/draw"))
        val numbers = obj.getJSONObject("n")
        fun n(key: String) = pad4(numbers.get(key).toString())
        return Draw(
            operator = Operators.CASHSWEEP,
            operatorName = Operators.nameOf(Operators.CASHSWEEP),
            date = obj.getString("d").take(10),
            drawNo = obj.get("dn").toString(),
            first = n("1"),
            second = n("2"),
            third = n("3"),
            special = (9..18).map { n(it.toString()) },
            consolation = (19..28).map { n(it.toString()) },
            sourceNote = "来源：Cash Sweep 官网。最终以官方公布为准。",
            verified = true,
            jackpots = listOf(
                JackpotLine("1+3D Jackpot 1", rm(obj.opt("j1v")?.toString().orEmpty())),
                JackpotLine("1+3D Jackpot 2", rm(obj.opt("j2v")?.toString().orEmpty())),
            ).filter { it.amount.isNotBlank() },
        )
    }

    private fun grandDragonLatest(): Draw {
        val html = Http.get(
            "https://gdlotto.com/results/ajax/_result.aspx",
            mapOf("Referer" to "https://gdlotto.com/", "X-Requested-With" to "XMLHttpRequest"),
        )
        val text = html.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ")
        val dateText = Regex("""Date\s*:\s*(\d{2}/\d{2}/\d{4})""").find(text)?.groupValues?.get(1)
            ?: throw IllegalStateException("豪龙日期缺失")
        val first = Regex("""1st Prize\s*\([^)]*\)\s*(\d{4})""").find(text)?.groupValues?.get(1)
            ?: throw IllegalStateException("豪龙头奖缺失")
        val second = Regex("""2nd Prize\s*\([^)]*\)\s*(\d{4})""").find(text)?.groupValues?.get(1) ?: ""
        val third = Regex("""3rd Prize\s*\([^)]*\)\s*(\d{4})""").find(text)?.groupValues?.get(1) ?: ""
        val special = Regex("""\b[A-M]\s+(\d{4})\b""").findAll(text).map { it.groupValues[1] }.toList()
        val consolation = Regex("""\b[N-W]\s+(\d{4})\b""").findAll(text).map { it.groupValues[1] }.toList()
        val jackpot4d = Regex("""W\s+\d{4}\s+(USD[0-9,]+\.\d{2})""").find(text)?.groupValues?.get(1)
        val jackpot6d = Regex("""5th Prize[\s\S]*?(USD[0-9,]+\.\d{2})""").find(text)?.groupValues?.get(1)
        return Draw(
            operator = Operators.GD,
            operatorName = Operators.nameOf(Operators.GD),
            date = LocalDate.parse(dateText, dmy).format(iso),
            drawNo = "",
            first = first,
            second = second,
            third = third,
            special = special,
            consolation = consolation,
            sourceNote = "来源：豪龙官网 gdlotto.com。豪龙并非马来西亚财政部持牌彩票。最终以官方公布为准。",
            verified = true,
            jackpots = listOfNotNull(
                jackpot4d?.let { JackpotLine("4D Jackpot", it) },
                jackpot6d?.let { JackpotLine("6D Jackpot", it) },
            ),
        )
    }

    private fun lottoToto(date: String): Draw {
        val draw = JSONObject(Http.get("https://lotto4ds.com/api/v1/results?date=$date&game=toto-4d"))
            .getJSONArray("draws").getJSONObject(0)
        val numbers = draw.getJSONArray("numbers").toStringList()
        return Draw(
            operator = Operators.TOTO,
            operatorName = Operators.nameOf(Operators.TOTO),
            date = draw.getString("date"),
            drawNo = "",
            first = pad4(numbers[0]),
            second = pad4(numbers[1]),
            third = pad4(numbers[2]),
            special = draw.getJSONArray("special").toStringList().map(::pad4),
            consolation = draw.getJSONArray("consolation").toStringList().map(::pad4),
            sourceNote = "",
            verified = draw.optString("status") == "verified",
        )
    }

    private fun fromLiveToday(row: JSONObject): Draw = Draw(
        operator = Operators.TOTO,
        operatorName = Operators.nameOf(Operators.TOTO),
        date = row.getString("date"),
        drawNo = row.optString("draw_no"),
        first = pad4(row.getString("first")),
        second = pad4(row.getString("second")),
        third = pad4(row.getString("third")),
        special = row.getJSONArray("special").toStringList().map(::pad4),
        consolation = row.getJSONArray("consolation").toStringList().map(::pad4),
        sourceNote = "",
        verified = row.optString("status") == "checked",
    )

    private fun sameNumbers(a: Draw, b: Draw): Boolean =
        a.date == b.date && a.first == b.first && a.second == b.second && a.third == b.third &&
            a.special.toSet() == b.special.toSet() && a.consolation.toSet() == b.consolation.toSet()

    private fun capture(html: String, cssClass: String): String {
        val match = Regex("""class='$cssClass'>\s*(\d{4})\s*<""").find(html)
            ?: throw IllegalStateException("缺少数值 $cssClass")
        return match.groupValues[1]
    }

    private fun numbersIn(html: String, tbodyClass: String): List<String> {
        val block = Regex("""<tbody class='$tbodyClass'>([\s\S]*?)</tbody>""").find(html)?.groupValues?.get(1)
            ?: throw IllegalStateException("缺少 $tbodyClass")
        val numbers = Regex("""<td>\s*(\d{4})\s*</td>""").findAll(block).map { it.groupValues[1] }.toList()
        if (numbers.size != 10) throw IllegalStateException("$tbodyClass 数量不是 10")
        return numbers
    }

    private fun rm(raw: String): String {
        val cleaned = raw.replace(",", "").replace("RM", "").trim()
        val value = cleaned.toDoubleOrNull() ?: return ""
        return "RM " + "%,.2f".format(Locale.US, value)
    }

    private fun friendly(error: Exception): String {
        val message = error.message.orEmpty()
        return if (message.contains("HTTP 403") || message.contains("HTTP 401")) "来源暂时拒绝读取" else message.ifBlank { "读取失败" }
    }
}
