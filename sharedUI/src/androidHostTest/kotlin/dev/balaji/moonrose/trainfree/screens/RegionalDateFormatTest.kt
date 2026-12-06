package dev.balaji.moonrose.trainfree.screens

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class RegionalDateFormatTest {

    @Test
    fun formatRegionalMediumDateFollowsDefaultLocaleRegion() {
        val millis = 1_764_763_200_000L // 2025-12-03T12:00:00Z
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val us = formatRegionalMediumDate(millis)

            Locale.setDefault(Locale.UK)
            val uk = formatRegionalMediumDate(millis)

            Locale.setDefault(Locale.GERMANY)
            val de = formatRegionalMediumDate(millis)

            assertTrue(us.contains("2025"), "Expected US date to contain year: $us")
            assertTrue(uk.contains("2025"), "Expected UK date to contain year: $uk")
            assertTrue(de.contains("2025"), "Expected DE date to contain year: $de")
            assertNotEquals(us, uk)
            assertNotEquals(us, de)
            assertNotEquals(uk, de)
        } finally {
            Locale.setDefault(previous)
        }
    }
}
