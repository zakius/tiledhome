package com.zakius.tiledhome

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchTest {
    private fun find(query: String, vararg names: String) = Search.filter(names.toList(), query) { Search.fold(it) }

    @Test fun accentsDoNotMatter() {
        assertEquals(listOf("Zdjęcia"), find("zdjecia", "Zdjęcia", "Aparat"))
        assertEquals(listOf("Łódź"), find("lodz", "Łódź"))
        assertEquals(listOf("Zdjęcia"), find("zdję", "Zdjęcia"))
    }

    @Test fun betterMatchesComeFirst() {
        assertEquals(
            listOf("Maps", "Google Maps", "My App Store", "Bitmaps"),
            find("ma", "Bitmaps", "My App Store", "Google Maps", "Maps"),
        )
    }

    @Test fun everyWordOfTheSearchHasToStartAWord() {
        assertEquals(listOf("Google Maps"), find("go ma", "Google Maps", "Google", "Gmail"))
        assertEquals(listOf("Google Maps"), find("maps go", "Google Maps", "Google", "Gmail"))
    }

    @Test fun anEmptySearchKeepsEverything() {
        assertEquals(listOf("B", "A"), find(" ", "B", "A"))
    }
}
