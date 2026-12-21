package com.wincheng.fourdresults

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class FavoriteStore(context: Context) {
    private val file = File(context.filesDir, "favorites.json")

    fun load(): List<FavoriteCombo> {
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(FavoriteCombo(obj.getString("id"), obj.getJSONArray("numbers").toStringList()))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(items: List<FavoriteCombo>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject().put("id", item.id).put("numbers", JSONArray(item.numbers)))
        }
        file.writeText(array.toString())
    }

    fun add(numbers: List<String>): List<FavoriteCombo> {
        val next = load() + FavoriteCombo(UUID.randomUUID().toString(), numbers)
        save(next)
        return next
    }

    fun remove(id: String): List<FavoriteCombo> {
        val next = load().filterNot { it.id == id }
        save(next)
        return next
    }
}
