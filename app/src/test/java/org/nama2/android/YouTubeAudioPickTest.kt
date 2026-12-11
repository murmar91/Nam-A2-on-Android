package org.nama2.android

import org.nama2.android.playalong.YouTubeAudioPick
import org.nama2.android.playalong.YouTubeAudioPick.Candidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeAudioPickTest {
    private fun c(i: Int, kbps: Int, suffix: String?, progressive: Boolean = true, original: Boolean = true) =
        Candidate(i, kbps, suffix, progressive, original)

    @Test fun prefersM4aOverHigherBitrateWebm() {
        assertEquals(1, YouTubeAudioPick.best(listOf(c(0, 160, "webm"), c(1, 128, "m4a"), c(2, 48, "m4a"))))
    }

    @Test fun picksHighestBitrateAmongM4a() {
        assertEquals(2, YouTubeAudioPick.best(listOf(c(0, 48, "m4a"), c(1, 160, "webm"), c(2, 128, "m4a"))))
    }

    @Test fun ignoresManifestsAndFallsBackToWebm() {
        assertEquals(1, YouTubeAudioPick.best(listOf(c(0, 128, "m4a", progressive = false), c(1, 130, "webm"))))
        assertNull(YouTubeAudioPick.best(listOf(c(0, 128, "m4a", progressive = false))))
        assertNull(YouTubeAudioPick.best(emptyList()))
    }

    @Test fun prefersOriginalTrackButUsesDubbedIfNothingElse() {
        assertEquals(1, YouTubeAudioPick.best(listOf(c(0, 128, "m4a", original = false), c(1, 48, "m4a"))))
        assertEquals(0, YouTubeAudioPick.best(listOf(c(0, 128, "m4a", original = false))))
    }

    @Test fun contentLengthFromUrl() {
        assertEquals(3456789L, YouTubeAudioPick.contentLength("https://x.googlevideo.com/videoplayback?itag=140&clen=3456789&dur=200"))
        assertNull(YouTubeAudioPick.contentLength("https://x.googlevideo.com/videoplayback?itag=140"))
        assertNull(YouTubeAudioPick.contentLength("https://x.googlevideo.com/videoplayback?clen=abc"))
    }

    @Test fun rangesStayInsideTheFile() {
        assertEquals(1_048_575L, YouTubeAudioPick.rangeEnd(0, 1_048_576, 10_000_000))
        assertEquals(9_999_999L, YouTubeAudioPick.rangeEnd(9_437_184, 1_048_576, 10_000_000))
        assertEquals(1_048_575L, YouTubeAudioPick.rangeEnd(0, 1_048_576, -1))
    }

    @Test fun onlyPlainIdsAreUsedAsFileNames() {
        assertTrue(YouTubeAudioPick.isSafeId("dQw4w9WgXcQ"))
        assertTrue(YouTubeAudioPick.isSafeId("a_b-c_d-e_f"))
        assertFalse(YouTubeAudioPick.isSafeId("../etc/pass"))
        assertFalse(YouTubeAudioPick.isSafeId("short"))
        assertFalse(YouTubeAudioPick.isSafeId("dQw4w9WgXc/"))
    }
}
