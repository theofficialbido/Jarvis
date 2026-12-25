package app.jarvis.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTest {
    @Test fun comparesNumerically() {
        assertTrue(Versions.isNewer("1.23", "1.22"))
        assertTrue(Versions.isNewer("1.10", "1.9"))
        assertFalse(Versions.isNewer("1.9", "1.10"))
        assertFalse(Versions.isNewer("1.0.0", "1.0"))
        assertEquals(0, Versions.compare("1.0.0", "1.0"))
        assertTrue(Versions.isNewer("1.0.1", "1.0"))
    }

    @Test fun stripsPrefixAndSuffix() {
        assertEquals("0.2", Versions.clean("v0.2-debug"))
        assertFalse(Versions.isNewer("v0.2", "0.2-debug"))
        assertTrue(Versions.isNewer("v0.3", "0.2-debug"))
    }

    private val sample = """{"tag_name":"v0.3","name":"Jarvis 0.3","body":"- faster\n- fixes","html_url":"https://github.com/o/r/releases/tag/v0.3",
        "draft":false,"prerelease":false,"assets":[{"name":"notes.txt","browser_download_url":"https://x/notes.txt","size":5},
        {"name":"Jarvis-0.3.apk","browser_download_url":"https://x/Jarvis-0.3.apk","size":12345}]}"""

    @Test fun parsesRelease() {
        val r = Release.parse(sample)!!
        assertEquals("0.3", r.version)
        assertEquals("Jarvis 0.3", r.name)
        assertEquals("https://x/Jarvis-0.3.apk", r.apkUrl)
        assertEquals(12345L, r.apkSize)
        assertTrue(r.notes.contains("faster"))
        assertEquals(r, Release.fromJson(r.toJson()))
    }

    @Test fun rejectsUnsafeReleases() {
        assertNull(Release.parse(sample.replace("v0.3\",\"name", "9/../../x\",\"name")))
        assertNull(Release.parse(sample.replace("https://x/Jarvis-0.3.apk", "http://x/Jarvis-0.3.apk")))
        assertNull(Release.parse(sample.replace("12345", "0")))
        assertNull(Release.parse(sample.replace("12345", "99999999999")))
        assertEquals("0.3-1", Release.parse(sample.replace("v0.3\",\"name", "v0.3-1\",\"name"))!!.version)
    }

    @Test fun rejectsUnusableReleases() {
        assertNull(Release.parse(sample.replace("\"draft\":false", "\"draft\":true")))
        assertNull(Release.parse(sample.replace("\"prerelease\":false", "\"prerelease\":true")))
        assertNull(Release.parse("""{"tag_name":"v1","assets":[]}"""))
        assertNull(Release.parse("not json"))
        assertNotNull(Release.parse(sample))
    }
}
