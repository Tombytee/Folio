package com.docviewer.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Recent(val uri: String, val name: String, val time: Long)

class RecentStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("recents", Context.MODE_PRIVATE)

    fun load(): List<Recent> {
        return try {
            val arr = JSONArray(prefs.getString("list", "[]"))
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                Recent(o.getString("uri"), o.getString("name"), o.getLong("time"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun save(list: List<Recent>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("uri", it.uri).put("name", it.name).put("time", it.time))
        }
        prefs.edit().putString("list", arr.toString()).apply()
    }

    fun add(uri: String, name: String): List<Recent> {
        val list = (listOf(Recent(uri, name, System.currentTimeMillis())) + load().filter { it.uri != uri }).take(20)
        save(list)
        return list
    }

    fun remove(uri: String): List<Recent> {
        val list = load().filter { it.uri != uri }
        save(list)
        return list
    }
}
