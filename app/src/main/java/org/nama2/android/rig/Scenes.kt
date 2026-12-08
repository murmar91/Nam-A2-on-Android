package org.nama2.android.rig

import org.nama2.android.Choices
import org.nama2.android.Param
import kotlin.math.roundToInt

/**
 * Una scena del preset: un suono completo. [values] ha un valore per ogni parametro (indice = id): contano quelli di
 * [SceneSet.SCENE_PARAMS] e, uguali in tutte le scene, quelli di [SceneSet.SHARED].
 * Nome e colore cambiano sullo stesso oggetto: le griglie lo usano come chiave stabile.
 */
class Scene internal constructor(name: String?, color: Int, internal val values: FloatArray) {
    var name: String? = name
        internal set
    var color: Int = color
        internal set

    fun value(id: Int): Float = values[id]
}

/**
 * Le scene del suono attuale: quelle del preset globale caricato, o del suono non ancora salvato (2/12).
 *
 * Ogni scena è un suono completo: qualsiasi parametro di qualsiasi blocco, acceso/spento compreso, il master, il
 * collegamento dei due NAM e i controlli dei modelli parametrici. Restano del preset, uguali in tutte le scene: modelli
 * NAM, IR, ordine della catena e memoria per tipo delle saturazioni (si caricano una volta: cambiare scena non ricarica
 * niente) e i parametri [SHARED]. Un preset si apre sempre sulla prima scena.
 *
 * La scena attiva segue i valori del motore: ogni valore scritto passa da [note], così la scena attiva è sempre uguale al
 * suono che si sente. Le modifiche valgono per la scena attiva; con [editAll] (scelta dell'utente, non salvata) per tutte.
 * Tornando su una scena la si ritrova come la si era lasciata; «Salva preset» scrive tutte le scene ([toData]).
 *
 * Kotlin puro: i valori del motore arrivano da fuori (`live`), per i test.
 */
class SceneSet {
    private val list = ArrayList<Scene>()
    val scenes: List<Scene> get() = list
    val size: Int get() = list.size

    /** Indice della scena attiva (quella che si sente). */
    var active = 0
        private set

    /** Le modifiche dell'utente valgono per tutte le scene (non salvato: all'avvio è spento). */
    var editAll = false

    fun activeScene(): Scene? = list.getOrNull(active)

    /** Una sola scena con i valori di adesso (prima apertura, nessuno stato salvato). */
    fun reset(live: (Int) -> Float) {
        list.clear()
        list.add(Scene(null, 0, FloatArray(Param.COUNT) { live(it) }))
        active = 0
    }

    /** Allinea la scena attiva ai valori del motore (e i parametri condivisi in tutte): dopo aver letto lo stato salvato. */
    fun syncActive(live: (Int) -> Float) {
        if (list.isEmpty()) { reset(live); return }
        val a = list[active].values
        for (id in SCENE_PARAMS) a[id] = live(id)
        for (id in SHARED) { val v = live(id); for (s in list) s.values[id] = v }
    }

    /**
     * Un valore appena scritto nel motore: va nella scena attiva, oppure in tutte se [all] (modifica dell'utente con
     * [editAll]) o se il parametro è condiviso. true se è cambiata anche un'altra scena (l'interfaccia va aggiornata).
     */
    fun note(id: Int, value: Float, all: Boolean = false): Boolean {
        if (id !in 0 until Param.COUNT || list.isEmpty()) return false
        if (!isShared[id] && !isScene[id]) return false
        if (!isShared[id] && !all) {
            list[active].values[id] = value
            return false
        }
        var other = false
        for ((i, s) in list.withIndex()) {
            if (i != active && s.values[id] != value) other = true
            s.values[id] = value
        }
        return other
    }

    /**
     * Sceglie la scena [index] e restituisce i valori da scrivere nel motore (solo quelli che cambiano); null se la scena
     * non c'è. [keep]: parametri che restano come sono, quelli mossi da un pedale d'espressione (conta la posizione del
     * piede). Tempo: se il delay segue il tempo sia adesso sia nella scena nuova, il tempo battuto resta e il tempo del
     * delay si ricalcola con la suddivisione della scena nuova (tap tempo una volta per brano, poi si cambia scena).
     */
    fun select(index: Int, live: (Int) -> Float, keep: Set<Int> = emptySet()): List<Pair<Int, Float>>? {
        val target = list.getOrNull(index) ?: return null
        active = index
        return changesTo(target, live, keep)
    }

    /** Valori da scrivere per passare dal suono di adesso a [target]; [target] diventa uguale a ciò che resterà nel motore. */
    private fun changesTo(target: Scene, live: (Int) -> Float, keep: Set<Int>): List<Pair<Int, Float>> {
        val v = target.values
        val bpm = live(Param.DELAY_BPM)
        if (bpm > 0f && v[Param.DELAY_BPM] > 0f) {
            v[Param.DELAY_BPM] = bpm
            v[Param.DELAY_TIME_MS] = Choices.delayTimeMs(bpm, v[Param.DELAY_SUBDIV].roundToInt())
        }
        for (id in keep) if (id in 0 until Param.COUNT && isScene[id]) v[id] = live(id)
        val out = ArrayList<Pair<Int, Float>>()
        for (id in SCENE_PARAMS) if (v[id] != live(id)) out.add(id to v[id])
        return out
    }

    /**
     * Aggiunge in fondo una copia della scena attiva e la sceglie. -1 se sono già [MAX]. La copia è quella della scena, non
     * dei valori di adesso: uno stato da esibizione (il Pad acceso dal FREEZE) non ci entra.
     */
    fun add(live: (Int) -> Float): Int {
        if (list.size >= MAX) return -1
        val used = list.map { it.color % COLORS }.toSet()
        val c = (0 until COLORS).firstOrNull { it !in used } ?: (list.size % COLORS)
        list.add(Scene(null, c, list.getOrNull(active)?.values?.copyOf() ?: FloatArray(Param.COUNT) { live(it) }))
        active = list.lastIndex
        return active
    }

    /**
     * Toglie la scena [index]; null se non c'è o è l'ultima rimasta. Se era quella attiva diventa attiva quella che ne
     * prende il posto: si restituiscono i valori da scrivere (come [select]); altrimenti un elenco vuoto.
     */
    fun remove(index: Int, live: (Int) -> Float, keep: Set<Int> = emptySet()): List<Pair<Int, Float>>? {
        if (index !in list.indices || list.size <= 1) return null
        list.removeAt(index)
        return when {
            index < active -> { active--; emptyList() }
            index == active -> { active = index.coerceAtMost(list.lastIndex); changesTo(list[active], live, keep) }
            else -> emptyList()
        }
    }

    /** Sposta una scena (la scena attiva resta la stessa, magari con un altro numero). */
    fun move(from: Int, to: Int) {
        if (from !in list.indices) return
        val act = list[active]
        val s = list.removeAt(from)
        list.add(to.coerceIn(0, list.size), s)
        active = list.indexOf(act)
    }

    /** Nome (vuoto = solo il numero) e colore. */
    fun edit(index: Int, name: String?, color: Int) {
        val s = list.getOrNull(index) ?: return
        s.name = cleanName(name)
        s.color = Math.floorMod(color, COLORS)
    }

    // ------------------------------------------------------------------ salvataggio

    /**
     * Le scene per il preset: «params» = tutti i parametri della prima scena (come i preset senza scene, così chi legge
     * solo «params» trova la scena di partenza), «scenes» = nome e colore di ognuna e, dalla seconda, solo i valori
     * diversi dalla prima («p»). Un preset con 4 scene simili resta piccolo.
     */
    fun toData(): Map<String, Any?> {
        val first = list.firstOrNull()?.values ?: FloatArray(Param.COUNT) { Param.DEFAULTS[it] }
        val params = LinkedHashMap<String, Any?>()
        for (id in PRESET_PARAMS) params[id.toString()] = first[id].toDouble()
        val sc = list.mapIndexed { i, s ->
            val m = linkedMapOf<String, Any?>("n" to s.name, "c" to s.color)
            if (i > 0) {
                val p = LinkedHashMap<String, Any?>()
                for (id in SCENE_PARAMS) if (s.values[id] != first[id]) p[id.toString()] = s.values[id].toDouble()
                m["p"] = p
            }
            m
        }
        return linkedMapOf("params" to params, "scenes" to sc)
    }

    /** Le scene di un preset ([Preset.data]): si parte dalla prima. Un preset senza «scenes» ha una scena sola. */
    fun loadPreset(data: Map<String, Any?>) {
        load(data)
        active = 0
    }

    /** Stato di lavoro (scene non ancora salvate nel preset e scena attiva): l'app si riapre dove la si era lasciata. */
    fun workJson(): String = MiniJson.write(LinkedHashMap(toData()).also { it["a"] = active })

    /** false se il testo non è uno stato di lavoro (le scene non cambiano). */
    fun loadWork(text: String?): Boolean {
        @Suppress("UNCHECKED_CAST")
        val m = text?.let { runCatching { MiniJson.parse(it) }.getOrNull() } as? Map<String, Any?> ?: return false
        if (m.obj("params") == null) return false
        load(m)
        active = m.int("a", 0).coerceIn(0, list.lastIndex)
        return true
    }

    private fun load(data: Map<String, Any?>) {
        val params = data.obj("params") ?: emptyMap()
        val base = FloatArray(Param.COUNT) { id -> params.float(id.toString(), Param.DEFAULTS[id]) }
        list.clear()
        val sl = data.list("scenes")
        if (sl.isNullOrEmpty()) list.add(Scene(null, 0, base))
        else for ((i, e) in sl.take(MAX).withIndex()) {
            @Suppress("UNCHECKED_CAST")
            val m = e as? Map<String, Any?> ?: emptyMap()
            val v = base.copyOf()
            if (i > 0) m.obj("p")?.forEach { (k, x) ->
                val id = k.toIntOrNull()
                if (id != null && id in 0 until Param.COUNT && isScene[id] && x is Number) v[id] = x.toFloat()
            }
            list.add(Scene(cleanName(m.str("n")), Math.floorMod(m.int("c", i), COLORS), v))
        }
    }

    companion object {
        /** Scene per preset: come Helix e Fractal; con 4 tasti bastano anche breve e lunga. */
        const val MAX = 8
        /** Colori delle scene (la tavolozza della pagina Scene). */
        const val COLORS = 8
        const val NAME_MAX = 24

        /** I parametri che un preset globale salva (come [Rig.capture]). */
        val PRESET_PARAMS: List<Int> = Blocks.BOARD_PARAMS + Blocks.GLOBAL_ONLY

        /** Uguali in tutte le scene: livello d'ingresso e normalizzazione dei modelli, cioè la taratura dello strumento. */
        val SHARED: Set<Int> = setOf(Param.INPUT_GAIN_DB, Param.AMP_NORMALIZE)

        /** Ciò che una scena ricorda: tutti i parametri del preset tranne [SHARED]. */
        val SCENE_PARAMS: List<Int> = PRESET_PARAMS.filter { it !in SHARED }

        private val isScene = BooleanArray(Param.COUNT).also { a -> SCENE_PARAMS.forEach { a[it] = true } }
        private val isShared = BooleanArray(Param.COUNT).also { a -> SHARED.forEach { a[it] = true } }

        private fun cleanName(n: String?): String? = n?.trim()?.take(NAME_MAX)?.ifEmpty { null }
    }
}
