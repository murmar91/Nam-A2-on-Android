package org.nama2.android

import org.nama2.android.playalong.YouTubeLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Riconoscimento dei link YouTube incollati dall'utente. */
class YouTubeLinkTest {
    private val id = "dQw4w9WgXcQ"

    @Test
    fun formeComuniDiLink() {
        listOf(
            "https://www.youtube.com/watch?v=$id",
            "https://youtube.com/watch?v=$id&t=1m30s",
            "http://m.youtube.com/watch?feature=share&v=$id",
            "https://music.youtube.com/watch?v=$id&si=abc",
            "https://youtu.be/$id",
            "https://youtu.be/$id?si=xyz&t=42",
            "youtu.be/$id",
            "www.youtube.com/shorts/$id",
            "https://www.youtube.com/live/$id?feature=share",
            "https://www.youtube.com/embed/$id",
            "https://www.youtube-nocookie.com/embed/$id",
            "  $id  ",
        ).forEach { assertEquals(it, id, YouTubeLink.videoId(it)) }
    }

    @Test
    fun linkNonValidi() {
        listOf(
            "", "ciao", "https://example.com/watch?v=$id", "https://www.youtube.com/", "https://www.youtube.com/watch?v=corto",
            "https://evil.com/youtube.com/watch?v=$id", "https://youtube.com.evil.com/watch?v=$id", "javascript:alert(1)",
        ).forEach { assertNull(it, YouTubeLink.videoId(it)) }
    }

    @Test
    fun istanteDiPartenza() {
        assertEquals(90, YouTubeLink.startSeconds("https://youtu.be/$id?t=90"))
        assertEquals(90, YouTubeLink.startSeconds("https://www.youtube.com/watch?v=$id&t=1m30s"))
        assertEquals(3723, YouTubeLink.startSeconds("https://youtu.be/$id?t=1h2m3s"))
        assertEquals(30, YouTubeLink.startSeconds("https://www.youtube.com/watch?v=$id&start=30"))
        assertEquals(0, YouTubeLink.startSeconds("https://youtu.be/$id"))
        assertEquals(0, YouTubeLink.startSeconds("https://youtu.be/$id?t=boh"))
    }
}
