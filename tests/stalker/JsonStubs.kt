package org.json
/** Minimal in-process test doubles. Android uses the real org.json implementation. */
class JSONObject {
    private val values:MutableMap<String,Any>
    constructor() { values=mutableMapOf() }
    constructor(initial:Map<String,Any>) { values=initial.toMutableMap() }
    constructor(encoded:String) {
        values = (saved[encoded] ?: Regex("\"([^\"]+)\"\\s*:\\s*\"([^\"]*)\"")
            .findAll(encoded).associate { it.groupValues[1] to it.groupValues[2] }).toMutableMap()
    }
    fun keys():MutableIterator<String> = values.keys.iterator()
    fun opt(key:String):Any?=values[key]
    fun optJSONObject(key:String):JSONObject?=values[key] as? JSONObject
    fun optJSONArray(key:String):JSONArray?=values[key] as? JSONArray
    fun optString(key:String,default:String=""):String=values[key]?.toString()?:default
    fun optLong(key:String,default:Long=0):Long=values[key]?.toString()?.toLongOrNull()?:default
    fun optInt(key:String,default:Int=0):Int=values[key]?.toString()?.toIntOrNull()?:default
    fun put(key:String,value:Any):JSONObject {values[key]=value;return this}
    override fun toString():String {
        val id="__json_test_stub_${++serial}__"
        saved[id]=values.toMap()
        return id
    }
    companion object {
        val NULL:Any=Any()
        private val saved=mutableMapOf<String,Map<String,Any>>()
        private var serial=0
    }
}
class JSONArray(values:List<Any> = emptyList()) {
    private val values = values.toMutableList()
    constructor(encoded:String):this(encoded.trim().removePrefix("[").removeSuffix("]")
        .split(',').mapNotNull { it.trim().toIntOrNull() })
    fun length():Int=values.size
    fun optJSONObject(index:Int):JSONObject?=values.getOrNull(index) as? JSONObject
    fun opt(index:Int):Any?=values.getOrNull(index)
    fun put(value:Any):JSONArray { values.add(value); return this }
}
