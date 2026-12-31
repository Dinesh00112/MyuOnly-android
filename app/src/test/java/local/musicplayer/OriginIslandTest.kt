package local.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class OriginIslandTest {
    @Test fun shortTitlesStayWhole() = assertEquals("Naatu Naatu", shortTitle("Naatu Naatu"))
    @Test fun notesAreLeftOut() = assertEquals("Chuttamalle", shortTitle("Chuttamalle (From \"Devara\")"))
    @Test fun longTitlesEndAtAWord() = assertEquals("Butta", shortTitle("Butta Bommalaata"))
    @Test fun oneLongWordIsCut() = assertEquals("Samajavarag…", shortTitle("Samajavaragamana"))
    @Test fun aTitleOfNotesOnlyIsKept() = assertEquals("(Intro)", shortTitle("(Intro)"))
    @Test fun aDarkCoverGivesALightWave() = assertEquals(Triple(210f, 0.8f, 0.85f), waveColour(210f, 1f, 0.1f))
    @Test fun aGreyCoverGivesAGreyWave() = assertEquals(Triple(0f, 0.05f, 0.9f), waveColour(0f, 0.05f, 0.9f))
}
