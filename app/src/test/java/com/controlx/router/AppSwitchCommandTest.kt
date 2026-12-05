package com.controlx.router

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppSwitchCommandTest {
    @Test fun conversationalRequestsPreserveAppNames() {
        assertEquals("YouTube", AppSwitchCommand.target("Hey, can you go to the YouTube?"))
        assertEquals("WhatsApp", AppSwitchCommand.target("Now WhatsApp"))
        assertEquals("TED", AppSwitchCommand.target("Open TED"))
        assertEquals("TED", AppSwitchCommand.target("TED ko kholo"))
        assertEquals("TED", AppSwitchCommand.target("अब TED को खोलो।"))
    }

    @Test fun doesNotConsumeCompoundTasks() {
        assertNull(AppSwitchCommand.target("open YouTube and play music"))
        assertNull(AppSwitchCommand.target("open Maps, then find my school"))
        assertNull(AppSwitchCommand.target("send hello to Rahul"))
    }
}
