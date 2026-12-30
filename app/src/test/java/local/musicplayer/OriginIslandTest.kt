package local.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class OriginIslandTest {
    @Test fun shortTitlesStayWhole() = assertEquals("Naatu Naatu", shortTitle("Naatu Naatu"))
    @Test fun notesAreLeftOut() = assertEquals("Chuttamalle", shortTitle("Chuttamalle (From \"Devara\")"))
    @Test fun longTitlesEndAtAWord() = assertEquals("Butta", shortTitle("Butta Bommalaata"))
    @Test fun oneLongWordIsCut() = assertEquals("Samajavarag…", shortTitle("Samajavaragamana"))
    @Test fun aTitleOfNotesOnlyIsKept() = assertEquals("(Intro)", shortTitle("(Intro)"))
}
