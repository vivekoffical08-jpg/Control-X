package com.controlx.router

import org.junit.Assert.assertEquals
import org.junit.Test

class AppRequestTest {
    @Test fun recognizesExplicitPaymentDraft() {
        assertEquals(AppRequest.Payment("12.50", "sam@bank", "Example Pay"),
            AppRequest.parse("pay 12.50 to sam@bank using Example Pay"))
    }

    @Test fun malformedPaymentsStayLocal() {
        for (amount in listOf("0.00", "-1", "999999999", "1.123")) {
            assertEquals(AppRequest.PaymentUsage, AppRequest.parse("pay $amount to sam@bank via Example"))
        }
        assertEquals(AppRequest.PaymentUsage, AppRequest.parse("pay 10 to sam@bank&am=20 via Example"))
    }

    @Test fun keepsSharedTextAndAppName() {
        assertEquals(AppRequest.Share("Meet at Six", "Chat"), AppRequest.parse("Share Meet at Six via Chat"))
        assertEquals(AppRequest.Help("Maps"), AppRequest.parse("What can I do in Maps?"))
    }
}
