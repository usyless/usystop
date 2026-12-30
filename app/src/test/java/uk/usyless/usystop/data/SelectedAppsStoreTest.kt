package uk.usyless.usystop.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SelectedAppsStoreTest {

    @Test
    fun parseIgnoresBlankLinesAndDeduplicates() {
        val raw = """
            com.example.beta
            
              com.example.alpha  
            com.example.beta
            
        """.trimIndent()

        val parsed = SelectedAppsStore.parse(raw)
        assertEquals(listOf("com.example.beta", "com.example.alpha"), parsed.toList())
    }

    @Test
    fun serializeNormalizesSortsAndDeduplicates() {
        val serialized = SelectedAppsStore.serialize(
            listOf("  com.zeta  ", "", "com.alpha", "com.zeta", "com.beta"),
        )
        assertEquals("com.alpha\ncom.beta\ncom.zeta", serialized)
    }

    @Test
    fun serializeEmptyReturnsEmptyString() {
        assertEquals("", SelectedAppsStore.serialize(emptyList()))
    }

    @Test
    fun roundTripPreservesSortedUniquePackages() {
        val original = listOf("com.example.z", "com.example.a", "com.example.m", "com.example.a")
        val serialized = SelectedAppsStore.serialize(original)
        val parsed = SelectedAppsStore.parse(serialized)
        assertEquals(listOf("com.example.a", "com.example.m", "com.example.z"), parsed.toList())
    }
}
