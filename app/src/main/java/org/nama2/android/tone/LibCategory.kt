package org.nama2.android.tone

/** Per quale strumento è pensato un profilo della libreria. Un profilo senza indicazione non ha categoria. */
enum class LibCategory(val id: String) {
    GUITAR("guitar"), BASS("bass"), OTHER("other"), PEDAL("pedal"), MATTFIG("mattfig");

    companion object {
        fun fromId(id: String): LibCategory? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Dai tag del profilo (letti dalla pagina di TONE3000) alla categoria. Conta solo l'indicazione ESPLICITA, a parola intera:
 * il nome non dice nulla (un «Fender Bassman» è un ampli per chitarra, un «Jazz Chorus» anche per il basso...).
 * Un profilo con tag sia di chitarra sia di basso compare in entrambe le categorie.
 */
object TagCategory {
    private val guitar = setOf("guitar", "guitars", "electric guitar", "acoustic guitar", "guitar amp", "gtr", "chitarra", "chitarra elettrica", "chitarra acustica")
    private val bass = setOf("bass", "bass guitar", "electric bass", "upright bass", "double bass", "bass amp", "basso", "basso elettrico")
    private val pedal = setOf("pedal", "pedals", "stompbox", "stomp box", "stompboxes", "pedale", "pedali")
    private val other = setOf(
        "keys", "keyboard", "keyboards", "piano", "organ", "synth", "synthesizer", "vocal", "vocals", "voice", "drums", "drum",
        "harmonica", "mic", "microphone", "podcast", "violin", "brass", "horn", "trumpet", "saxophone", "strings",
    )

    fun normalize(tag: String): String = tag.trim().lowercase().trimStart('#').replace('_', ' ').replace('-', ' ').replace(Regex("\\s+"), " ")

    fun classify(tags: Collection<String>): Set<LibCategory> {
        val out = LinkedHashSet<LibCategory>()
        for (raw in tags) {
            val t = normalize(raw)
            if (t in guitar) out += LibCategory.GUITAR
            if (t in bass) out += LibCategory.BASS
            if (t in other) out += LibCategory.OTHER
            if (t in pedal) out += LibCategory.PEDAL
        }
        return out
    }
}
