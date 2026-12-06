package android.content

open class Context {
    val applicationContext: Context get() = this
    @Suppress("UNUSED_PARAMETER")
    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = stores.getOrPut(name) { MemoryPreferences() }

    companion object {
        const val MODE_PRIVATE: Int = 0
        private val stores = mutableMapOf<String, SharedPreferences>()
    }
}

interface SharedPreferences {
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun edit(): Editor
    interface Editor {
        fun putBoolean(key: String, value: Boolean): Editor
        fun remove(key: String): Editor
        fun apply()
    }
}

private class MemoryPreferences : SharedPreferences {
    private val values = mutableMapOf<String, Boolean>()
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = values[key] ?: defaultValue
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val updates = mutableMapOf<String, Boolean?>()
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { updates[key] = value }
        override fun remove(key: String): SharedPreferences.Editor = apply { updates[key] = null }
        override fun apply() { updates.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value } }
    }
}
