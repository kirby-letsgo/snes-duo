package com.kirbyletsgo.snesduo.player.companion

/** What may cross into Lua: strings, numbers (as Long/Double) and booleans; anything else becomes nil. */
object LuaValues {
    fun scalar(value: Any?): Any? = when (value) {
        is String, is Long, is Double, is Boolean -> value
        is Int -> value.toLong()
        is Short -> value.toLong()
        is Byte -> value.toLong()
        is Float -> value.toDouble()
        else -> null
    }
}
