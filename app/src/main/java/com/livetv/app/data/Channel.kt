package com.livetv.app.data

import android.graphics.Color
import org.json.JSONObject
import java.io.Serializable

data class Channel(
    val id: String,
    val name: String,
    val url: String,
    val logo: String = "",
    val category: String = "PAK",
    val quality: String = "",
    val userAgent: String = "",
    val referrer: String = "",
    val isCustom: Boolean = false
) : Serializable {

    fun monogram(): String {
        val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when {
            parts.size >= 2 -> "${parts[0].first()}${parts[1].first()}".uppercase()
            parts.isNotEmpty() -> parts[0].take(2).uppercase()
            else -> "TV"
        }
    }

    fun categoryColor(): Int = when (category.uppercase()) {
        "PAK" -> Color.parseColor("#16A34A")
        "IND" -> Color.parseColor("#F97316")
        "SPORTS" -> Color.parseColor("#0EA5E9")
        "KIDS" -> Color.parseColor("#EC4899")
        "DOCUMENTARY", "DOCS" -> Color.parseColor("#8B5CF6")
        "CUSTOM" -> Color.parseColor("#14B8A6")
        else -> Color.parseColor("#00D4FF")
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("url", url)
        put("logo", logo)
        put("category", category)
        put("quality", quality)
        put("userAgent", userAgent)
        put("referrer", referrer)
        put("isCustom", isCustom)
    }

    companion object {
        fun fromJson(obj: JSONObject): Channel = Channel(
            id = obj.optString("id", obj.optString("url").hashCode().toString()),
            name = obj.optString("name", "Live Channel"),
            url = obj.optString("url", ""),
            logo = obj.optString("logo", ""),
            category = obj.optString("category", "PAK"),
            quality = obj.optString("quality", ""),
            userAgent = obj.optString("userAgent", ""),
            referrer = obj.optString("referrer", ""),
            isCustom = obj.optBoolean("isCustom", false)
        )
    }
}

object Categories {
    const val ALL = "All"
    const val PAK = "PAK"
    const val IND = "IND"
    const val SPORTS = "Sports"
    const val KIDS = "Kids"
    const val DOCUMENTARY = "Documentary"
    const val FAVORITES = "Favorites"
    const val CUSTOM = "Custom"

    val defaultList = listOf(ALL, PAK, IND, SPORTS, KIDS, DOCUMENTARY, FAVORITES, CUSTOM)
}
