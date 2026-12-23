package inc.`fun`.joyride

import org.junit.Assert.*
import org.junit.Test

class GeminiKeyTest {
    @Test fun aPastedKeyLosesOnlyItsSurroundingSpace() {
        val key = "A".repeat(39)
        assertEquals(key, GeminiKey.clean("  $key\n"))
        assertEquals("AQ.Ab-_~" + key, GeminiKey.clean("AQ.Ab-_~$key"))
    }

    @Test fun textThatCannotBeAKeyIsRefusedBeforeTheNetwork() {
        for (bad in listOf("", "   ", "short", "A".repeat(20) + " " + "B".repeat(20), "A".repeat(30) + "\r\nX-Test: 1",
            "가".repeat(30), "A".repeat(513))) assertNull(bad, GeminiKey.clean(bad))
    }

    @Test fun modelNamesCannotChangeTheAddress() {
        assertEquals("gemini-3.8-live", GeminiKey.cleanModel(" models/gemini-3.8-live "))
        for (bad in listOf("", "x", "../v1/keys", "a/b", "Gemini", "gemini live", "gemini?key=1")) assertNull(bad, GeminiKey.cleanModel(bad))
        assertTrue(GeminiKey.MODELS.all { GeminiKey.cleanModel(it) == it })
    }

    @Test fun refusalsAreReducedToAKnownReason() {
        fun kind(code: Int, reason: String?) = GeminiErrors.category(code, reason)
        assertEquals("key", kind(400, "API key not valid. Please pass a valid API key."))
        assertEquals("key", kind(1007, "API key not valid. Please pass a valid API key."))
        assertEquals("key", kind(1008, "Permission denied: Consumer has been suspended"))
        assertEquals("key", kind(403, null))
        assertEquals("limit", kind(429, ""))
        assertEquals("limit", kind(1011, "You exceeded your current quota, please check your plan and billing details."))
        assertEquals("limit", kind(1011, "Resource has been exhausted (e.g. check quota)."))
        assertEquals("limit", kind(1011, "RESOURCE_EXHAUSTED"))
        assertEquals("billing", kind(402, null))
        assertEquals("billing", kind(1011, "Your Prepay credit balance is depleted."))
        assertEquals("", kind(1008, "Session closed due to client inactivity."))
        assertEquals("model", kind(1008, "models/gemini-9-live is not found for API version v1beta, or is not supported for bidiGenerateContent"))
        assertEquals("model", kind(404, ""))
        assertEquals("invalid", kind(1007, "Request contains an invalid argument."))
        assertEquals("", kind(1011, "Internal error encountered."))
        assertEquals("", kind(1000, null))
    }
}
