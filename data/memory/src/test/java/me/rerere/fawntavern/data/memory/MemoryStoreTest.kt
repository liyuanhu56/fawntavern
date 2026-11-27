package me.rerere.fawntavern.data.memory

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class MemorySettingsStoreTest {

    private class FakePrefs : SharedPreferences {
        val values = mutableMapOf<String, Any>()
        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String?, defValue: String?): String? =
            values[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String, value: String?) = apply { values[key] = value ?: "" }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply {
                this@FakePrefs.values[key] = values ?: emptySet<String>()
            }
            override fun putInt(key: String, value: Int) = apply { values[key] = value }
            override fun putLong(key: String, value: Long) = apply { values[key] = value }
            override fun putFloat(key: String, value: Float) = apply { values[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { values[key] = value }
            override fun remove(key: String) = apply { values.remove(key) }
            override fun clear() = apply { values.clear() }
            override fun commit(): Boolean = true
            override fun apply() = Unit
        }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }

    @Test
    fun `defaults are rikkahub aligned`() {
        val settings = MemorySettingsStore.get(FakePrefs())
        assert(settings.enabled)
        assertEquals(6, settings.ragLimit)
        assertEquals(0.2f, settings.similarityThreshold, 1e-6f)
        assertEquals(800, settings.tokenBudget)
        assert(settings.autoExtract)
        assert(!settings.embeddingEnabled)
    }

    @Test
    fun `round trips through preferences`() {
        val prefs = FakePrefs()
        val target = MemorySettings(
            enabled = false,
            ragLimit = 12,
            similarityThreshold = 0.55f,
            tokenBudget = 1500,
            episodicHalfLifeDays = 7f,
            autoExtract = false,
            embeddingEnabled = true,
            embeddingModel = "text-embedding-3-large",
            charScoped = false,
            logging = true,
        )
        MemorySettingsStore.set(prefs, target)
        assertEquals(target, MemorySettingsStore.get(prefs))
    }

    @Test
    fun `absurd values get clamped`() {
        val prefs = FakePrefs()
        MemorySettingsStore.set(
            prefs,
            MemorySettings(ragLimit = 999, tokenBudget = 999_999, similarityThreshold = 1f, episodicHalfLifeDays = 9999f),
        )
        val loaded = MemorySettingsStore.get(prefs)
        assertEquals(20, loaded.ragLimit)
        assertEquals(8000, loaded.tokenBudget)
        assertEquals(0.95f, loaded.similarityThreshold, 1e-6f)
        assertEquals(365f, loaded.episodicHalfLifeDays, 1e-6f)
    }
}
