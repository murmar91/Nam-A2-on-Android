package org.nama2.android.rig

import org.nama2.android.Block
import org.nama2.android.Param
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt
import org.nama2.android.R
import org.nama2.android.T

/** Lettura/scrittura dei parametri del motore senza passare dalle regole di [Rig.setParam]. */
interface ParamAccess {
    fun param(id: Int): Float
    fun setParamRaw(id: Int, value: Float)
}

/** Ciò che [Rig] chiede all'app: ordine della pedalboard e modelli NAM caricati. */
interface RigHost : ParamAccess {
    fun currentOrder(): List<Int>
    fun applyOrder(order: List<Int>)
    /** Split (7z31): la fila completa con i secondi esemplari e i segnaposti. Di serie (host che conoscono solo l'ordine) la
     *  ricava dall'ordine e la applica come ordine. */
    fun currentTopology(): Topology = Topology.fromOrder(currentOrder())
    fun applyTopology(t: Topology) = applyOrder(t.order18)
    /** Modelli caricati: [{slot, uri, name, full}]. */
    fun modelsSnapshot(): List<Map<String, Any?>>
    fun applyModels(models: List<Map<String, Any?>>)
}

/**
 * Valori separati per ogni "tipo" di un effetto (Overdrive, Fuzz, … / Clean, Treble, …):
 * cambiando tipo i valori del precedente vengono messi da parte e quelli del nuovo ripristinati
 * (predefiniti se il tipo non è mai stato usato). I valori del tipo attivo stanno nei parametri.
 */
class TypeMemory(val typeParam: Int, val valueParams: List<Int>) {
    private val saved = HashMap<Int, FloatArray>()

    fun currentType(p: ParamAccess) = p.param(typeParam).roundToInt()

    fun switchType(p: ParamAccess, newType: Int) {
        val old = currentType(p)
        if (old == newType) return
        saved[old] = FloatArray(valueParams.size) { p.param(valueParams[it]) }
        p.setParamRaw(typeParam, newType.toFloat())
        val v = saved[newType]
        valueParams.forEachIndexed { i, id -> p.setParamRaw(id, v?.getOrNull(i) ?: Param.DEFAULTS[id]) }
    }

    /** Tutti i tipi, compreso quello attivo (letto dai parametri). */
    fun snapshot(p: ParamAccess): Map<String, Any?> {
        val all = HashMap(saved)
        all[currentType(p)] = FloatArray(valueParams.size) { p.param(valueParams[it]) }
        return all.entries.sortedBy { it.key }.associate { (t, v) ->
            t.toString() to valueParams.indices.associate { i -> valueParams[i].toString() to v[i].toDouble() }
        }
    }

    /** Sostituisce la memoria; i valori del tipo attivo NON vengono toccati (li porta il preset). */
    fun restore(json: Map<String, Any?>?) {
        saved.clear()
        json ?: return
        for ((k, v) in json) {
            val t = k.toIntOrNull() ?: continue
            @Suppress("UNCHECKED_CAST")
            val m = v as? Map<String, Any?> ?: continue
            saved[t] = FloatArray(valueParams.size) { i -> m.float(valueParams[i].toString(), Param.DEFAULTS[valueParams[i]]) }
        }
    }

    fun clear() = saved.clear()
}

enum class PresetKind(val key: String, private val labelRes: Int) {
    GLOBAL("global", R.string.global_preset),
    EFFECT("effect", R.string.effect_preset);

    /** Nome nella lingua corrente (letto a ogni uso: non si congela all'avvio). */
    val label: String get() = T.s(labelRes)

    companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } }
}

/** Un preset salvato. [block] vale solo per i preset di effetto (altrimenti -1). */
class Preset(
    val id: String,
    val kind: PresetKind,
    val name: String,
    val block: Int,
    val data: Map<String, Any?>,
) {
    fun renamed(newName: String) = Preset(id, kind, newName, block, data)
    fun withData(newData: Map<String, Any?>) = Preset(id, kind, name, block, newData)

    fun toJson(): Map<String, Any?> = linkedMapOf(
        "id" to id, "kind" to kind.key, "name" to name, "block" to block, "version" to VERSION, "data" to data,
    )

    companion object {
        const val VERSION = 1

        /** Nome di un preset salvato senza scriverne uno: in inglese in ogni lingua, come tutti (§7z54). */
        const val UNNAMED = "Unnamed"

        fun fromJson(m: Map<String, Any?>): Preset? {
            val kind = PresetKind.of(m.str("kind")) ?: return null
            val name = m.str("name") ?: return null
            return Preset(m.str("id") ?: UUID.randomUUID().toString(), kind, name, m.int("block", -1), m.obj("data") ?: emptyMap())
        }
    }
}

/**
 * Regole della pedalboard: memoria per tipo delle saturazioni, cattura e applicazione dei preset.
 * Tutte le chiamate dal main thread.
 */
class Rig(private val host: RigHost) {
    val driveMemory = TypeMemory(Param.DRIVE_TYPE, Blocks.def(Block.DRIVE).params - Param.DRIVE_ON - Param.DRIVE_TYPE)
    val boostMemory = TypeMemory(Param.BOOST_TYPE, Blocks.def(Block.BOOST).params - Param.BOOST_ON - Param.BOOST_TYPE)

    fun memoryFor(block: Int): TypeMemory? = when (block) {
        Block.DRIVE -> driveMemory
        Block.BOOST -> boostMemory
        else -> null
    }

    /**
     * Da usare per ogni modifica dell'utente: il cambio di tipo di una saturazione passa dalla
     * memoria per tipo, tutto il resto va diretto al motore.
     */
    fun setParam(id: Int, value: Float) {
        when (id) {
            Param.DRIVE_TYPE -> driveMemory.switchType(host, value.roundToInt())
            Param.BOOST_TYPE -> boostMemory.switchType(host, value.roundToInt())
            else -> host.setParamRaw(id, value)
        }
    }

    // ------------------------------------------------------------------ memorie (persistenza)

    fun memoriesJson(): Map<String, Any?> = linkedMapOf(
        Block.DRIVE.toString() to driveMemory.snapshot(host),
        Block.BOOST.toString() to boostMemory.snapshot(host),
    )

    fun restoreMemories(m: Map<String, Any?>?) {
        driveMemory.restore(m?.obj(Block.DRIVE.toString()))
        boostMemory.restore(m?.obj(Block.BOOST.toString()))
    }

    // ------------------------------------------------------------------ preset

    private fun paramsJson(ids: List<Int>): Map<String, Any?> = ids.associate { it.toString() to host.param(it).toDouble() }

    /**
     * Fotografia dello stato attuale come preset del tipo richiesto. Preset globale con [scenes]: tutte le scene, la prima
     * in «params» (vedi [SceneSet.toData]), anche se adesso se ne sente un'altra.
     */
    fun capture(
        kind: PresetKind, name: String, block: Int = -1, id: String = UUID.randomUUID().toString(), scenes: SceneSet? = null,
        inst: Int = 0,
    ): Preset {
        val data = LinkedHashMap<String, Any?>()
        when (kind) {
            PresetKind.EFFECT -> {
                val d = Blocks.def(block)
                // l'interruttore non fa parte del suono salvato: caricare un preset non accende/spegne l'effetto
                if (inst == 0) {
                    data["params"] = paramsJson(d.params - d.onParam)
                    memoryFor(block)?.let { data["typeMem"] = it.snapshot(host) }
                } else {
                    // secondo esemplare (split): gli stessi nomi del primo, così un preset vale per tutti e due
                    data["params"] = (d.params - d.onParam).associate { it.toString() to host.param(Param.fx(it, inst)).toDouble() }
                }
            }
            PresetKind.GLOBAL -> {
                if (scenes != null && scenes.size > 0) data.putAll(scenes.toData())
                else data["params"] = paramsJson(Blocks.BOARD_PARAMS + Blocks.GLOBAL_ONLY)
                data["order"] = host.currentOrder()
                host.currentTopology().let { t -> data["topo"] = t.items; data["split"] = t.split }
                data["typeMem"] = memoriesJson()
                data["models"] = host.modelsSnapshot()
            }
        }
        return Preset(id, kind, name.trim().ifEmpty { Preset.UNNAMED }, if (kind == PresetKind.EFFECT) block else -1, data)
    }

    /**
     * Applica un preset: i parametri mancanti (preset vecchi) tornano ai valori predefiniti, tranne l'ingresso, che resta
     * com'è. Preset globale: [scenes] prende le sue scene prima dei valori, così i valori scritti (quelli della prima scena)
     * finiscono nella scena giusta.
     */
    fun apply(p: Preset, scenes: SceneSet? = null, inst: Int = 0) {
        val params = p.data.obj("params") ?: emptyMap()
        fun setAll(ids: List<Int>) = ids.forEach { id -> host.setParamRaw(id, params.float(id.toString(), Param.DEFAULTS[id])) }
        when (p.kind) {
            PresetKind.EFFECT -> {
                if (p.block !in Block.DEFAULT_ORDER) return
                val d = Blocks.def(p.block)
                if (inst == 0) {
                    setAll(d.params - d.onParam)
                    memoryFor(p.block)?.restore(p.data.obj("typeMem"))
                } else {
                    // secondo esemplare (split): valori salvati coi nomi del primo
                    for (id in d.params - d.onParam) host.setParamRaw(Param.fx(id, inst), params.float(id.toString(), Param.DEFAULTS[id]))
                }
            }
            PresetKind.GLOBAL -> {
                scenes?.loadPreset(p.data)
                setAll(Blocks.BOARD_PARAMS)
                setAll(Blocks.GLOBAL_ONLY - Param.INPUT_GAIN_DB)
                // l'ingresso è la taratura dello strumento: un preset che non lo dice (mattfig pack, 7z53) lo lascia com'è;
                // si riscrive comunque, così entra anche nelle scene appena caricate
                host.setParamRaw(Param.INPUT_GAIN_DB, params.float(Param.INPUT_GAIN_DB.toString(), host.param(Param.INPUT_GAIN_DB)))
                val order = (p.data.list("order"))?.mapNotNull { (it as? Number)?.toInt() }
                // split (7z31): la fila salvata; i preset di prima hanno solo l'ordine e tornano senza split
                val topo = p.data.list("topo")?.mapNotNull { (it as? Number)?.toInt() }?.let { Topology.of(it, p.data["split"] == true) }
                host.applyTopology(topo ?: Topology.fromOrder(order?.let { Block.upgrade(it) } ?: Block.DEFAULT_ORDER))
                restoreMemories(p.data.obj("typeMem"))
                @Suppress("UNCHECKED_CAST")
                val models = p.data.list("models")?.mapNotNull { it as? Map<String, Any?> } ?: emptyList()
                host.applyModels(models)
            }
        }
    }
}

/**
 * Archivio dei preset: un file JSON per tipo (global.json, effect.json) nella cartella
 * privata dell'app. L'ordine della lista è quello mostrato e, per i globali, il numero MIDI
 * Program Change (PC 0 = primo preset).
 */
class PresetStore(private val dir: File) {
    private val lists = HashMap<PresetKind, MutableList<Preset>>()

    init {
        dir.mkdirs()
        File(dir, "board.json").delete() // preset pedalboard: funzione eliminata
        for (k in PresetKind.entries) lists[k] = load(k)
    }

    private fun file(k: PresetKind) = File(dir, "${k.key}.json")

    private fun load(k: PresetKind): MutableList<Preset> {
        val f = file(k)
        if (!f.exists()) return ArrayList()
        @Suppress("UNCHECKED_CAST")
        val root = MiniJson.parse(runCatching { f.readText() }.getOrDefault("")) as? Map<String, Any?> ?: return ArrayList()
        @Suppress("UNCHECKED_CAST")
        return root.list("presets")?.mapNotNull { (it as? Map<String, Any?>)?.let(Preset::fromJson) }
            ?.filter { it.kind == k }?.toMutableList() ?: ArrayList()
    }

    private fun persist(k: PresetKind) {
        val f = file(k)
        val tmp = File(dir, "${k.key}.json.tmp")
        tmp.writeText(MiniJson.write(mapOf("version" to Preset.VERSION, "presets" to lists[k]!!.map { it.toJson() })))
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) } // scrittura atomica: niente file a metà
    }

    fun list(k: PresetKind, block: Int = -1): List<Preset> =
        lists[k]!!.filter { k != PresetKind.EFFECT || it.block == block }

    fun get(k: PresetKind, id: String): Preset? = lists[k]!!.firstOrNull { it.id == id }

    /** Aggiunge in fondo, o sostituisce il preset con lo stesso id (sovrascrittura). */
    fun save(p: Preset) {
        val l = lists[p.kind]!!
        val i = l.indexOfFirst { it.id == p.id }
        if (i >= 0) l[i] = p else l.add(p)
        persist(p.kind)
    }

    fun rename(k: PresetKind, id: String, name: String) {
        val l = lists[k]!!
        val i = l.indexOfFirst { it.id == id }
        if (i < 0) return
        l[i] = l[i].renamed(name.trim().ifEmpty { l[i].name })
        persist(k)
    }

    /** Cambia nome ai preset per cui [name] ne dà uno nuovo, con una scrittura sola. True se ne ha cambiato almeno uno. */
    fun renameAll(k: PresetKind, name: (Preset) -> String?): Boolean {
        val l = lists[k]!!
        var changed = false
        for (i in l.indices) {
            val new = name(l[i]) ?: continue
            l[i] = l[i].renamed(new)
            changed = true
        }
        if (changed) persist(k)
        return changed
    }

    fun delete(k: PresetKind, id: String) {
        if (lists[k]!!.removeAll { it.id == id }) persist(k)
    }

    /** Sposta di [delta] posti fra i preset visibili (stesso blocco per gli effetti): quelli in mezzo scorrono di uno. */
    fun move(k: PresetKind, id: String, delta: Int) {
        val l = lists[k]!!
        val p = l.firstOrNull { it.id == id } ?: return
        val visible = list(k, p.block)
        val from = visible.indexOf(p)
        val to = (from + delta).coerceIn(0, visible.lastIndex)
        if (from == to) return
        val places = visible.map { l.indexOf(it) } // i preset degli altri effetti restano dove sono
        val order = visible.toMutableList().apply { add(to, removeAt(from)) }
        places.forEachIndexed { i, at -> l[at] = order[i] }
        persist(k)
    }
}
