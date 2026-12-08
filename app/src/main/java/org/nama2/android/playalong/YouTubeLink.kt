package org.nama2.android.playalong

/**
 * Estrae l'identificativo di un video da un link YouTube incollato dall'utente (o dall'ID stesso).
 * Accetta youtu.be/ID, youtube.com/watch?v=ID, /shorts/ID, /live/ID, /embed/ID, /v/ID, music.youtube.com,
 * con o senza https://, con parametri extra (&t=…, ?si=…). Null se non è un link valido.
 */
object YouTubeLink {
    private val ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtube-nocookie.com", "www.youtube-nocookie.com", "youtu.be")

    fun videoId(text: String): String? {
        val s = text.trim()
        if (s.isEmpty()) return null
        if (ID.matches(s)) return s
        val noScheme = s.removePrefix("https://").removePrefix("http://")
        val hostEnd = noScheme.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) noScheme.length else it }
        val host = noScheme.substring(0, hostEnd).lowercase().substringBefore(':')
        if (host !in HOSTS) return null
        val rest = noScheme.substring(hostEnd)
        val path = rest.substringBefore('?').substringBefore('#')
        val query = rest.substringAfter('?', "").substringBefore('#')
        val segments = path.split('/').filter { it.isNotEmpty() }
        val candidate = when {
            host == "youtu.be" -> segments.firstOrNull()
            segments.firstOrNull() in setOf("shorts", "live", "embed", "v") -> segments.getOrNull(1)
            segments.firstOrNull() == "watch" -> query.split('&').firstOrNull { it.startsWith("v=") }?.removePrefix("v=")
            else -> null
        }
        return candidate?.takeIf { ID.matches(it) }
    }

    /** Secondi di partenza indicati nel link (t=1m30s, t=90, start=90); 0 se assenti. */
    fun startSeconds(text: String): Int {
        val q = text.substringAfter('?', "").substringBefore('#')
        val v = q.split('&').firstOrNull { it.startsWith("t=") || it.startsWith("start=") }?.substringAfter('=') ?: return 0
        v.toIntOrNull()?.let { return it.coerceAtLeast(0) }
        val m = Regex("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s?)?$").matchEntire(v) ?: return 0
        val (h, mi, se) = m.destructured
        return (h.toIntOrNull() ?: 0) * 3600 + (mi.toIntOrNull() ?: 0) * 60 + (se.toIntOrNull() ?: 0)
    }
}
