package com.foreverjukebox.app.data

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BaseUrlPreferenceTest {
    private val urlKey = stringPreferencesKey("base_url")
    private val configKey = stringPreferencesKey("app_config")
    private val prefs = mutablePreferencesOf(urlKey to "http://old.example", configKey to "{}")

    @Test
    fun anotherServerDropsTheCachedConfigInTheSameWrite() {
        writeBaseUrl(prefs, "http://new.example", serverChanged = true)

        assertEquals("http://new.example", prefs[urlKey])
        assertNull(prefs[configKey])
    }

    @Test
    fun theSameServerKeepsTheCachedConfig() {
        writeBaseUrl(prefs, "http://old.example/", serverChanged = false)

        assertEquals("http://old.example/", prefs[urlKey])
        assertEquals("{}", prefs[configKey])
    }
}
