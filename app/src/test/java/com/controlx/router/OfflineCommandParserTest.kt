package com.controlx.router

import com.controlx.domain.ScrollDirection
import com.controlx.platform.CatalogContact
import com.controlx.platform.CommandApiClient
import com.controlx.platform.ContactCatalogManager
import com.controlx.platform.LocalCatalogMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCommandParserTest {
    @Test
    fun parsesNaturalCallingPhrases() {
        assertEquals(OfflineCommand.Call("Mom"), OfflineCommandParser.parse("Call Mom"))
        assertEquals(OfflineCommand.Call("Rahul"), OfflineCommandParser.parse("Please call to Rahul."))
        assertEquals(
            OfflineCommand.Call("98765 43210"),
            OfflineCommandParser.parse("Hey Control X, make a call to 98765 43210"),
        )
        assertEquals(OfflineCommand.Call("Dad"), OfflineCommandParser.parse("Phone Dad"))
        assertEquals(OfflineCommand.Call("Rahul"), OfflineCommandParser.parse("Rahul ko call karo"))
    }

    @Test
    fun parsesWhatsappAndCompoundMessagingPhrases() {
        assertEquals(
            OfflineCommand.WhatsAppMessage(null, "hello there"),
            OfflineCommandParser.parse("Open WhatsApp and type hello there"),
        )
        assertEquals(
            OfflineCommand.WhatsAppMessage(null, null),
            OfflineCommandParser.parse("Open WhatsApp and type some message"),
        )
        assertEquals(
            OfflineCommand.WhatsAppMessage("Rahul", "I reached home"),
            OfflineCommandParser.parse("Open WhatsApp and message Rahul saying I reached home"),
        )
        assertEquals(
            OfflineCommand.WhatsAppMessage("Mom", "On my way"),
            OfflineCommandParser.parse("Send On my way to Mom on WhatsApp"),
        )
        assertEquals(
            OfflineCommand.WhatsAppMessage("Rahul", null),
            OfflineCommandParser.parse("Open WhatsApp and message Rahul"),
        )
    }

    @Test
    fun parsesSmsEmailMapsCameraCalendarAndCompoundTasks() {
        assertEquals(
            OfflineCommand.DraftSms("Mom", "Call you in 10 minutes"),
            OfflineCommandParser.parse("Send SMS to Mom saying Call you in 10 minutes"),
        )
        assertEquals(
            OfflineCommand.DraftEmail("team@example.com", "Daily status", "All done"),
            OfflineCommandParser.parse("Send email to team@example.com about Daily status saying All done"),
        )
        assertEquals(
            OfflineCommand.MapsAction("India Gate", true),
            OfflineCommandParser.parse("Navigate to India Gate"),
        )
        assertEquals(
            OfflineCommand.OpenCamera(false),
            OfflineCommandParser.parse("Open camera and take a photo"),
        )
        assertEquals(
            OfflineCommand.OpenCamera(true),
            OfflineCommandParser.parse("Record a video"),
        )
        assertEquals(
            OfflineCommand.CreateCalendarEvent("dentist at 5 pm"),
            OfflineCommandParser.parse("Remind me to dentist at 5 pm"),
        )
        assertEquals(
            OfflineCommand.OpenAppAndType("Notes", "buy milk"),
            OfflineCommandParser.parse("Open Notes and type buy milk"),
        )
        assertEquals(
            OfflineCommand.OpenAppAndScroll("YouTube", ScrollDirection.DOWN),
            OfflineCommandParser.parse("Open YouTube and scroll down"),
        )
    }

    @Test
    fun deduplicatesSyncedNumbersAndMatchesUniqueContactSafely() {
        val raw = listOf(
            CatalogContact("Mom", "9876543210", isPrimary = false),
            CatalogContact("Mom", "+91 98765 43210", isPrimary = true),
            CatalogContact("Rahul Sharma", "9999911111"),
            CatalogContact("Rahul Verma", "8888822222"),
        )
        val deduped = ContactCatalogManager.deduplicateContacts(raw)
        assertEquals(3, deduped.size)
        assertEquals("+91 98765 43210", deduped.first { it.displayName == "Mom" }.phoneNumber)

        val matchedMom = LocalCatalogMatcher.uniqueBestMatch("mom", deduped, CatalogContact::displayName)
        assertEquals("Mom", matchedMom?.displayName)

        val sameLabelDuplicates = listOf(
            CatalogContact("Mom", "+91 98765 43210"),
            CatalogContact("Mom", "022-23456789"),
        )
        assertEquals(
            "Mom",
            LocalCatalogMatcher.uniqueBestMatch("Mom", sameLabelDuplicates, CatalogContact::displayName)?.displayName,
        )

        assertNull(LocalCatalogMatcher.uniqueBestMatch("Rahul", deduped, CatalogContact::displayName))
        assertEquals(2, LocalCatalogMatcher.topMatches("Rahul", deduped, CatalogContact::displayName).size)
    }

    @Test
    fun cleansPhoneNumbersAndNormalizesServerUrls() {
        assertEquals("+919876543210", ContactCaller.cleanDialableNumber("+91 98765-43210"))
        assertEquals("*123#", ContactCaller.cleanDialableNumber("*123#"))
        assertNull(ContactCaller.cleanDialableNumber("abc"))

        assertEquals("http://192.168.1.20:8080", CommandApiClient.normalizeServerUrl("192.168.1.20:8080"))
        assertEquals("https://controlx.example.com", CommandApiClient.normalizeServerUrl("controlx.example.com/health"))
        assertEquals("", CommandApiClient.normalizeServerUrl("   "))
        assertNull(CommandApiClient.normalizeServerUrl("not a valid url"))
    }

    @Test
    fun offlineChatbotAnswersGreetingsAndMathAndLeavesOpenQaForCloudAi() {
        assertTrue(OfflineChatbot.reply("Hi") != null)
        assertTrue(OfflineChatbot.reply("How are you?") != null)
        assertEquals("The answer is 40.", OfflineChatbot.reply("what is 25 plus 15"))
        assertEquals("The answer is 96.", OfflineChatbot.reply("12 times 8"))
        assertEquals("The answer is 25.", OfflineChatbot.reply("100 divided by 4"))
        assertNull(OfflineChatbot.reply("Explain general relativity simply"))
    }
}
