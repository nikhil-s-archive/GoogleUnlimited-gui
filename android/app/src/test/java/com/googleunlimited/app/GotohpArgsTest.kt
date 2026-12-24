package com.googleunlimited.app

import com.googleunlimited.app.engine.GotohpEngine
import com.googleunlimited.app.model.UploadOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GotohpArgsTest {

    @Test
    fun uploadArgsNeverIncludeSaverOrQuotaFlags() {
        val opts = UploadOptions(
            album = "Vacation",
            account = "user@gmail.com",
            proxy = "http://127.0.0.1:8080",
            threads = 4,
            force = false,
            dateFromFilename = true,
            pairLivePhotos = true,
            excludePattern = "@eaDir"
        )
        val args = GotohpEngine.buildUploadArgs("/storage/DCIM/a.jpg", opts, "/data/gotohp.config")
        assertTrue(args.contains("--no-tui"))
        assertTrue(args.contains("--album"))
        assertTrue(args.contains("Vacation"))
        assertTrue(args.contains("--date-from-filename"))
        assertTrue(args.contains("--pair-live-photos"))
        assertFalse(args.contains("--saver"))
        assertFalse(args.contains("--use-quota"))
    }

    @Test
    fun parseCredsListExtractsActiveAccount() {
        val sample = "Accounts:\n  * user@gmail.com\n    second@example.com\n"
        val parsed = GotohpEngine.parseCredsList(sample)
        assertEquals(2, parsed.size)
        assertEquals("user@gmail.com", parsed[0].email)
        assertTrue(parsed[0].active)
        assertEquals("second@example.com", parsed[1].email)
        assertFalse(parsed[1].active)
    }

    @Test
    fun extractJsonStringReadsMediaKey() {
        val out = """{"success": true, "mediaKey": "AF1QipXYZ"}"""
        assertEquals("AF1QipXYZ", GotohpEngine.extractJsonString(out, "mediaKey"))
    }
}
