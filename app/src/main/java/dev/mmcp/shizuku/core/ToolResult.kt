package dev.mmcp.shizuku.core

import org.json.JSONArray
import org.json.JSONObject

sealed class Content {
    data class Text(val text: String) : Content()
    data class Image(val base64: String, val mimeType: String) : Content()
}

class ToolResult(
    val content: List<Content>,
    val isError: Boolean = false,
) {
    fun toJson(): JSONObject {
        val arr = JSONArray()
        for (item in content) {
            when (item) {
                is Content.Text -> arr.put(JSONObject().put("type", "text").put("text", item.text))
                is Content.Image -> arr.put(
                    JSONObject()
                        .put("type", "image")
                        .put("data", item.base64)
                        .put("mimeType", item.mimeType)
                )
            }
        }
        return JSONObject().put("content", arr).put("isError", isError)
    }

    companion object {
        fun text(value: String, isError: Boolean = false): ToolResult =
            ToolResult(listOf(Content.Text(value)), isError)

        fun json(value: JSONObject): ToolResult = text(value.toString(2))

        fun error(message: String): ToolResult = text(message, isError = true)
    }
}
