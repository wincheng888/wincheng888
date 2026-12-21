package com.wincheng.fourdresults

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale

object ResultSources {
    private val iso = DateTimeFormatter.ISO_LOCAL_DATE
    private val dmy = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    private val sgDate = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale.ENGLISH)

    fun refreshLatest(): List<OperatorState> = Operators.ORDER.map { operator ->
        try {
            val draw = when (operator) {
                Operators.MAGNUM -> magnumHistory(1).firstOrNull()
                Operators.DAMACAI -> damacaiHistory(1).firstOrNull()
                Operators.SINGAPORE -> singaporeHistory(1).firstOrNull()
                Operators.TOTO -> totoLatest()
                else -> null
            } ?: throw IllegalStateException("没有读到完整成绩")
            if (!draw.isComplete()) throw IllegalStateException("成绩不完整")
            OperatorState(operator, Operators.nameOf(operator), draw, null)
        } catch (error: Exception) {
            OperatorState(operator, Operators.nameOf(operator), null, friendly(error))
        }
    }

    fun refreshHistory(): List<Draw> {
        val draws = mutableListOf<Draw>()
        draws += runCatching { magnumHistory(20) }.getOrDefault(emptyList())
        draws += runCatching { damacaiHistory(16) }.getOrDefault(emptyList())
        draws += runCatching { singaporeHistory(16) }.getOrDefault(emptyList())
        draws += runCatching { totoHistory(12) }.getOrDefault(emptyList())
        return draws.filter { it.isComplete() }
    }

    private fun magnumHistory(limit: Int): List<Draw> {
        val end = LocalDate.now(java.time.ZoneId.of("Asia/Kuala_Lumpur")).plusDays(1).format(iso)
        val body = Http.get("https://www.magnum4d.my/results/past/between-dates/null/$end/$limit")
        val array = JSONArray(body)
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
        val datesJson = JSONObject(Http.get("https://www.damacai.com.my/ListPastResult"))
        val dates = datesJson.getString("drawdate").trim().split(Regex("\\s+")).filter { it.length == 8 }
        val recent = dates.takeLast(limit).reversed()
        return recent.mapNotNull { ymd ->
            runCatching { damacaiDraw(ymd, session) }.getOrNull()
        }
    }

    private fun damacaiDraw(ymd: String, session: String): Draw {
        val linkJson = JSONObject(
            Http.get(
                "https://www.damacai.com.my/callpassresult?pastdate=$ymd",
                mapOf("cookiesession" to session),
            ),
        )
        val draw = JSONObject(Http.get(linkJson.getString("link")))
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
        )
    }

    private fun singaporeHistory(limit: Int): List<Draw> {
        val listHtml = Http.get("https://www.singaporepools.com.sg/DataFileArchive/Lottery/Output/fourd_result_draw_list_en.html")
        val options = Regex("""<option value='(\d+)'[^>]*>([^<]+)</option>""").findAll(listHtml).take(limit)
        return options.mapNotNull { match ->
            val drawNo = match.groupValues[1]
            runCatching { singaporeDraw(drawNo) }.getOrNull()
        }.toList()
    }

    private fun singaporeDraw(drawNo: String): Draw {
        val token = Base64.getEncoder().encodeToString("DrawNumber=$drawNo".toByteArray(StandardCharsets.UTF_8))
        val encoded = URLEncoder.encode(token, StandardCharsets.UTF_8.name())
        val html = Http.get("https://www.singaporepools.com.sg/en/product/pages/4d_results.aspx?sppl=$encoded")
        val dateText = Regex("""class='drawDate'>([^<]+)<""").find(html)?.groupValues?.get(1)?.trim()
            ?: throw IllegalStateException("Singapore 日期缺失")
        val parsedNo = Regex("""Draw No\.\s*(\d+)""").find(html)?.groupValues?.get(1) ?: drawNo
        return Draw(
            operator = Operators.SINGAPORE,
            operatorName = Operators.nameOf(Operators.SINGAPORE),
            date = LocalDate.parse(dateText, sgDate).format(iso),
            drawNo = parsedNo,
            first = pad4(capture(html, "tdFirstPrize")),
            second = pad4(capture(html, "tdSecondPrize")),
            third = pad4(capture(html, "tdThirdPrize")),
            special = numbersIn(html, "tbodyStarterPrizes"),
            consolation = numbersIn(html, "tbodyConsolationPrizes"),
            sourceNote = "来源：Singapore Pools 官网。最终以官方公布为准。",
            verified = true,
        )
    }

    private fun totoLatest(): Draw {
        val agreed = totoHistory(1).firstOrNull()
        if (agreed != null) return agreed
        throw IllegalStateException("Sports Toto 官网目前拒绝自动读取，且两个公开来源尚未核对一致")
    }

    private fun totoHistory(limit: Int): List<Draw> {
        val history = JSONObject(Http.get("https://4dlivetoday.com/api/v1/operators/toto?limit=$limit"))
        val rows = history.getJSONObject("data").getJSONArray("results")
        return buildList {
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val candidate = fromLiveToday(row)
                val other = runCatching { lottoToto(candidate.date) }.getOrNull()
                if (other != null && sameNumbers(candidate, other) && candidate.isComplete()) {
                    add(
                        candidate.copy(
                            sourceNote = "Sports Toto 官网目前拒绝自动读取。本期号码由两个公开来源交叉核对，请再以 sportstoto.com.my 官方公布为准。",
                            verified = true,
                        ),
                    )
                }
            }
        }
    }

    private fun lottoToto(date: String): Draw {
        val body = JSONObject(Http.get("https://lotto4ds.com/api/v1/results?date=$date&game=toto-4d"))
        val draw = body.getJSONArray("draws").getJSONObject(0)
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

    private fun friendly(error: Exception): String {
        val message = error.message.orEmpty()
        return if (message.contains("HTTP 403") || message.contains("HTTP 401")) {
            "来源暂时拒绝读取"
        } else {
            message.ifBlank { "读取失败" }
        }
    }
}
