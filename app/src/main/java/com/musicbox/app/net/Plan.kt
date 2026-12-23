package com.musicbox.app.net

import org.json.JSONArray
import org.json.JSONObject

/**
 * Завдання «багато файлів»: імпорт плейлиста YouTube (kind = import) або аудіокнига (kind = book).
 * Відео завантажуються по черзі в порядку entries — він і є порядком у добірці.
 */
class Plan(val name: String, val author: String, val kind: String, val entries: List<Entry>, val warn: String = "") {
    fun toJson(): String {
        val o = JSONObject()
        o.put("name", name)
        o.put("author", author)
        o.put("kind", kind)
        o.put("warn", warn)
        val a = JSONArray()
        for (e in entries) {
            a.put(JSONObject().put("id", e.id).put("title", e.title).put("ch", e.channel).put("dur", e.durationSec))
        }
        o.put("entries", a)
        return o.toString()
    }

    companion object {
        fun fromJson(text: String): Plan {
            val o = JSONObject(text)
            val a = o.getJSONArray("entries")
            val list = ArrayList<Entry>()
            for (i in 0 until a.length()) {
                val e = a.getJSONObject(i)
                list.add(Entry(e.getString("id"), e.optString("title"), e.optString("ch"), e.optLong("dur")))
            }
            return Plan(o.getString("name"), o.optString("author"), o.getString("kind"), list, o.optString("warn"))
        }
    }
}
