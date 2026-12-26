package com.filex.app

import com.filex.app.core.update.Updates
import com.filex.app.core.update.Updates.NoteLine.Kind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test
    fun newerVersionsAreRecognised() {
        assertTrue(Updates.isNewer("0.1.191", "0.1.190"))
        assertTrue(Updates.isNewer("v0.2.0", "0.1.999"))
        assertTrue(Updates.isNewer("0.1.200", "0.1.99")) // numbers, not text
        assertFalse(Updates.isNewer("0.1.190", "0.1.190"))
        assertFalse(Updates.isNewer("0.1.189", "0.1.190"))
        assertFalse(Updates.isNewer("0.1", "0.1.0"))
        assertTrue(Updates.isNewer("0.1.1", "0.1"))
    }

    @Test
    fun releaseIsReadFromGitHubsAnswer() {
        val json = JSONObject(
            """{"tag_name":"v0.1.191","html_url":"https://github.com/abdulw2840/filex/releases/tag/v0.1.191",
               "body":"**New**\n- Update reminders\n- [Backup](https://x.y) of settings","published_at":"2026-12-23T10:00:00Z",
               "assets":[{"name":"notes.txt","browser_download_url":"https://github.com/a/b.txt","size":5},
                         {"name":"filex-v0.1.191.apk","browser_download_url":"https://github.com/abdulw2840/filex/releases/download/v0.1.191/filex.apk","size":33554432}]}""",
        )
        val r = Updates.parse(json)!!
        assertEquals("0.1.191", r.version)
        assertEquals("https://github.com/abdulw2840/filex/releases/download/v0.1.191/filex.apk", r.apkUrl)
        // An APK from anywhere but filex's own releases isn't offered.
        for (other in listOf("https://github.com/a/filex.apk", "http://github.com/abdulw2840/filex/releases/download/v1/filex.apk", "https://evil.test/abdulw2840/filex/releases/download/v1/filex.apk")) {
            val x = Updates.parse(JSONObject("""{"tag_name":"v9.9","assets":[{"name":"filex.apk","browser_download_url":"$other","size":1}]}"""))!!
            assertNull(other, x.apkUrl)
        }
        assertEquals(33554432L, r.apkSize)
        assertEquals(
            listOf(Updates.NoteLine("New", Kind.HEADING), Updates.NoteLine("Update reminders", Kind.BULLET), Updates.NoteLine("Backup of settings", Kind.BULLET)),
            Updates.noteLines(r.notes),
        )
        // A plain sentence is text, not a heading.
        assertEquals(Kind.TEXT, Updates.noteLines("Install the APK (updates in place).").single().kind)
    }

    @Test
    fun answersWithoutAVersionOrSafeLinksAreRejected() {
        assertNull(Updates.parse(JSONObject("""{"tag_name":"nightly"}""")))
        val r = Updates.parse(JSONObject("""{"tag_name":"0.1.5","html_url":"http://evil.example","assets":[{"name":"a.apk","browser_download_url":"http://evil.example/a.apk"}]}"""))!!
        assertNull(r.apkUrl)
        assertEquals(Updates.RELEASES_PAGE, r.page)
    }
}
