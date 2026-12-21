package com.wincheng.fourdresults

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class JackpotStore(context: Context) {
    private val file = File(context.filesDir, "jackpots.json")

    fun load(): List<JackpotBoard> {
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val prizes = obj.optJSONArray("prizes") ?: JSONArray()
                    add(
                        JackpotBoard(
                            operator = obj.getString("operator"),
                            operatorName = obj.getString("operatorName"),
                            date = obj.getString("date"),
                            drawNo = obj.optString("drawNo"),
                            numbers = obj.getJSONArray("numbers").toStringList(),
                            extra = obj.optString("extra"),
                            prizes = buildList {
                                for (j in 0 until prizes.length()) {
                                    val line = prizes.getJSONObject(j)
                                    add(JackpotLine(line.optString("label"), line.optString("amount")))
                                }
                            },
                            sourceNote = obj.optString("sourceNote"),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(boards: List<JackpotBoard>) {
        val array = JSONArray()
        boards.forEach { board ->
            val prizes = JSONArray()
            board.prizes.forEach { prizes.put(JSONObject().put("label", it.label).put("amount", it.amount)) }
            array.put(
                JSONObject()
                    .put("operator", board.operator)
                    .put("operatorName", board.operatorName)
                    .put("date", board.date)
                    .put("drawNo", board.drawNo)
                    .put("numbers", JSONArray(board.numbers))
                    .put("extra", board.extra)
                    .put("prizes", prizes)
                    .put("sourceNote", board.sourceNote),
            )
        }
        file.writeText(array.toString())
    }
}
