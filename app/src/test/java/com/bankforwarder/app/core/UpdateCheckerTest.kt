package com.bankforwarder.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    private val feedJson = """
        {
          "tag_name": "v1.2.0",
          "html_url": "https://github.com/ryanowlops/NoticationBank/releases/tag/v1.2.0",
          "assets": [
            {
              "name": "notes.txt",
              "browser_download_url": "https://github.com/ryanowlops/NoticationBank/releases/download/v1.2.0/notes.txt"
            },
            {
              "name": "BankForwarder-v1.2.0.apk",
              "browser_download_url": "https://github.com/ryanowlops/NoticationBank/releases/download/v1.2.0/BankForwarder-v1.2.0.apk"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `parses version and apk url`() {
        val info = UpdateChecker.parseLatestRelease(feedJson)
        assertEquals("1.2.0", info?.version)
        assertTrue(info!!.apkUrl!!.endsWith("BankForwarder-v1.2.0.apk"))
        assertEquals(
            "https://github.com/ryanowlops/NoticationBank/releases/tag/v1.2.0",
            info.pageUrl,
        )
    }

    @Test
    fun `garbage feed parses to null`() {
        assertNull(UpdateChecker.parseLatestRelease("{}"))
        assertNull(UpdateChecker.parseLatestRelease("not json"))
    }

    @Test
    fun `newer versions detected`() {
        assertTrue(UpdateChecker.isNewer("1.2.0", "1.1.0"))
        assertTrue(UpdateChecker.isNewer("1.10.0", "1.9.0"))
        assertTrue(UpdateChecker.isNewer("v2.0.0", "1.9.9"))
        assertTrue(UpdateChecker.isNewer("1.2.1", "1.2.0"))
    }

    @Test
    fun `same or older versions are not updates`() {
        assertFalse(UpdateChecker.isNewer("1.2.0", "1.2.0"))
        assertFalse(UpdateChecker.isNewer("1.1.0", "1.2.0"))
        assertFalse(UpdateChecker.isNewer("1.2", "1.2.0"))
    }
}
