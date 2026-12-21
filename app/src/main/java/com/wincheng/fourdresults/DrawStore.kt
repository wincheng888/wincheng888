package com.wincheng.fourdresults

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class DrawStore(context: Context) {
    private val file = File(context.filesDir, "draws.json")

    fun load(): List<Draw> {
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            buildList {
                for (i in 0 until array.length()) {
                    add(fromJson(array.getJSONObject(i)))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(draws: List<Draw>) {
        val array = JSONArray()
        draws.forEach { array.put(toJson(it)) }
        file.writeText(array.toString())
    }

    private fun toJson(draw: Draw): JSONObject = JSONObject()
        .put("operator", draw.operator)
        .put("operatorName", draw.operatorName)
        .put("date", draw.date)
        .put("drawNo", draw.drawNo)
        .put("first", draw.first)
        .put("second", draw.second)
        .put("third", draw.third)
        .put("special", JSONArray(draw.special))
        .put("consolation", JSONArray(draw.consolation))
        .put("sourceNote", draw.sourceNote)
        .put("verified", draw.verified)
        .put("jackpots", JSONArray().also { array ->
            draw.jackpots.forEach { line ->
                array.put(JSONObject().put("label", line.label).put("amount", line.amount))
            }
        })

    private fun fromJson(obj: JSONObject): Draw = Draw(
        operator = obj.getString("operator"),
        operatorName = obj.getString("operatorName"),
        date = obj.getString("date"),
        drawNo = obj.optString("drawNo"),
        first = obj.getString("first"),
        second = obj.getString("second"),
        third = obj.getString("third"),
        special = obj.getJSONArray("special").toStringList(),
        consolation = obj.getJSONArray("consolation").toStringList(),
        sourceNote = obj.optString("sourceNote"),
        verified = obj.optBoolean("verified", true),
        jackpots = obj.optJSONArray("jackpots")?.let { array ->
            buildList {
                for (i in 0 until array.length()) {
                    val line = array.getJSONObject(i)
                    add(JackpotLine(line.optString("label"), line.optString("amount")))
                }
            }
        } ?: emptyList(),
    )
}

fun JSONArray.toStringList(): List<String> = buildList {
    for (i in 0 until length()) add(getString(i))
}

fun pad4(raw: String): String {
    val digits = raw.trim()
    if (digits.matches(Regex("\\d{1,4}"))) return digits.padStart(4, '0')
    throw IllegalArgumentException("invalid number")
}
