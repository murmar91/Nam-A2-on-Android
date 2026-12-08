package org.nama2.android

import org.nama2.android.tone.LibCategory
import org.nama2.android.tone.TagCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TagCategoryTest {
    @Test
    fun onlyExplicitTagsCount() {
        assertEquals(setOf(LibCategory.GUITAR), TagCategory.classify(listOf("Guitar", "high gain")))
        assertEquals(setOf(LibCategory.BASS), TagCategory.classify(listOf("#Bass")))
        assertEquals(setOf(LibCategory.OTHER), TagCategory.classify(listOf("keys")))
    }

    @Test
    fun theNameIsNeverUsed() {
        // un Fender Bassman è un ampli per chitarra: senza un tag che lo dica non ha categoria
        assertTrue(TagCategory.classify(listOf("Fender Bassman", "bassman 59", "tweed", "bassist")).isEmpty())
        assertTrue(TagCategory.classify(emptyList()).isEmpty())
        // con il tag giusto va dove dice il tag, qualunque sia il nome
        assertEquals(setOf(LibCategory.GUITAR), TagCategory.classify(listOf("Fender Bassman", "guitar")))
    }

    @Test
    fun severalInstrumentsKeepAll() {
        assertEquals(setOf(LibCategory.GUITAR, LibCategory.BASS), TagCategory.classify(listOf("guitar", "bass-guitar".replace('-', ' '))))
        assertEquals(setOf(LibCategory.BASS), TagCategory.classify(listOf("Electric_Bass")))
    }

    @Test
    fun pedalTagsGoToPedals() {
        assertEquals(setOf(org.nama2.android.tone.LibCategory.PEDAL), org.nama2.android.tone.TagCategory.classify(listOf("Pedals")))
        assertEquals(setOf(org.nama2.android.tone.LibCategory.GUITAR, org.nama2.android.tone.LibCategory.PEDAL), org.nama2.android.tone.TagCategory.classify(listOf("guitar", "stompbox")))
    }
}
