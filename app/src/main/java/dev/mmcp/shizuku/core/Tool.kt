package dev.mmcp.shizuku.core

import org.json.JSONArray
import org.json.JSONObject

class Tool(
    val name: String,
    val description: String,
    val inputSchema: JSONObject,
    val handler: (JSONObject) -> ToolResult,
)

class ToolRegistry(tools: List<Tool>) {
    private val byName: Map<String, Tool> = tools.associateBy { it.name }

    init {
        require(byName.size == tools.size) { "duplicate tool names" }
    }

    fun all(): List<Tool> = byName.values.toList()

    fun get(name: String): Tool? = byName[name]

    fun asJson(): JSONArray {
        val arr = JSONArray()
        for (tool in byName.values) {
            arr.put(
                JSONObject()
                    .put("name", tool.name)
                    .put("description", tool.description)
                    .put("inputSchema", tool.inputSchema)
            )
        }
        return arr
    }

    companion object {
        /** Small helper so every schema stays a valid JSON Schema object. */
        fun schema(
            properties: JSONObject,
            required: List<String> = emptyList(),
            additionalProperties: Boolean = false,
        ): JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", properties)
            .put("required", JSONArray(required))
            .put("additionalProperties", additionalProperties)

        fun string(description: String, default: String? = null, enum: List<String>? = null): JSONObject {
            val obj = JSONObject().put("type", "string").put("description", description)
            if (default != null) obj.put("default", default)
            if (enum != null) obj.put("enum", JSONArray(enum))
            return obj
        }

        fun integer(description: String, default: Int? = null, minimum: Int? = null, maximum: Int? = null): JSONObject {
            val obj = JSONObject().put("type", "integer").put("description", description)
            if (default != null) obj.put("default", default)
            if (minimum != null) obj.put("minimum", minimum)
            if (maximum != null) obj.put("maximum", maximum)
            return obj
        }

        fun boolean(description: String, default: Boolean? = null): JSONObject {
            val obj = JSONObject().put("type", "boolean").put("description", description)
            if (default != null) obj.put("default", default)
            return obj
        }
    }
}
