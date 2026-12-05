package com.controlx.router

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TargetedCommandTest {
    @Test fun recognizesSpokenYoutubeExample() {
        assertEquals(TargetedCommand("YouTube", "music", true),
            TargetedCommand.parse("Please open the YouTube and play music."))
    }

    @Test fun supportsOtherInstalledAppsAndPreservesQuery() {
        assertEquals(TargetedCommand("VLC", "Blue Train", true), TargetedCommand.parse("Play Blue Train in VLC"))
        assertEquals(TargetedCommand("Maps", "India Gate", false),
            TargetedCommand.parse("Launch Maps, then search for India Gate"))
    }

    @Test fun leavesOtherCommandsForExistingRouter() {
        assertNull(TargetedCommand.parse("open YouTube"))
        assertNull(TargetedCommand.parse("play music"))
    }
}
