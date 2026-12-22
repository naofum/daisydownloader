package com.github.naofum.daisydownloader

import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressTest {

    @Test
    fun overallProgressCoversEachPhase() {
        assertEquals(0f, ConversionState.Scanning(fraction = 0f).overallProgress(), 0.0001f)
        assertEquals(0.125f, ConversionState.Scanning(fraction = 0.5f).overallProgress(), 0.0001f)
        assertEquals(0.25f, ConversionState.Downloading(0, 1, 0f).overallProgress(), 0.0001f)
        assertEquals(0.55f, ConversionState.Downloading(1, 2, 0.5f).overallProgress(), 0.0001f)
        assertEquals(0.85f, ConversionState.Building(EpubFormat.MULTIMEDIA).overallProgress(), 0.0001f)
        assertEquals(0.95f, ConversionState.Saving(EpubFormat.TEXT_ONLY).overallProgress(), 0.0001f)
    }

    @Test
    fun overallPercentIsRoundedAndClamped() {
        assertEquals(0, ConversionState.Scanning(fraction = 0f).overallPercent())
        assertEquals(25, ConversionState.Scanning(fraction = 0.99f).overallPercent())
        assertEquals(55, ConversionState.Downloading(1, 2, 0.5f).overallPercent())
        assertEquals(85, ConversionState.Building(EpubFormat.TEXT_ONLY).overallPercent())
        assertEquals(95, ConversionState.Saving(EpubFormat.MULTIMEDIA).overallPercent())
        assertEquals(85, ConversionState.Downloading(0, 1, 2f).overallPercent())
    }
}
