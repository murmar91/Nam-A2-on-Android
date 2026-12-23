package org.nama2.android.backup

/**
 * Nomi dei parametri, nell'ordine degli indici di [org.nama2.android.Param]. Il backup salva i valori per NOME, così
 * un backup resta leggibile se in futuro si aggiungono parametri o si cambia l'ordine, e da un'altra piattaforma.
 * Un test confronta questo elenco con `Param` (nome e indice): se si aggiunge un parametro va aggiunto anche qui.
 * I secondi esemplari degli effetti (split, 7z31) hanno il nome del primo con «_2» (GATE_ON_2…), nell'ordine di Param.FX_IDS.
 */
object ParamNames {
    /** Nomi dei parametri con nome proprio (0 until Param.FX2_BASE). */
    val NAMED: List<String> = listOf(
        "INPUT_GAIN_DB", "GATE_ON", "GATE_THRESHOLD_DB", "GATE_RELEASE_MS",
        "AMP1_ON", "AMP1_IN_DB", "AMP1_OUT_DB", "AMP2_ON",
        "AMP2_IN_DB", "AMP2_OUT_DB", "AMP_NORMALIZE", "EQ_ON",
        "EQ_BASS_DB", "EQ_MID_DB", "EQ_MID_HZ", "EQ_TREBLE_DB",
        "DELAY_ON", "DELAY_TIME_MS", "DELAY_FEEDBACK", "DELAY_MIX",
        "REVERB_ON", "REVERB_SIZE", "REVERB_DAMP", "REVERB_MIX",
        "MASTER_DB", "COMP_ON", "COMP_MODE", "COMP_SUSTAIN",
        "COMP_LEVEL_DB", "COMP_THRESHOLD_DB", "COMP_RATIO", "COMP_ATTACK_MS",
        "COMP_RELEASE_MS", "COMP_KNEE_DB", "COMP_MAKEUP_DB", "COMP_MIX",
        "COMP_SC_HPF_HZ", "BOOST_ON", "BOOST_TYPE", "BOOST_GAIN_DB",
        "DRIVE_ON", "DRIVE_TYPE", "DRIVE_GAIN", "DRIVE_TONE",
        "DRIVE_LEVEL_DB", "DRIVE_MIX", "CHORUS_ON", "CHORUS_MODE",
        "CHORUS_RATE_HZ", "CHORUS_DEPTH", "CHORUS_MIX", "PHASER_ON",
        "PHASER_STAGES", "PHASER_RATE_HZ", "PHASER_DEPTH", "PHASER_FEEDBACK",
        "PHASER_MIX", "DELAY_MODEL", "DELAY_TONE", "DELAY_MOD",
        "DELAY_PING_PONG", "DELAY_MULTI", "DELAY_PATTERN", "DELAY_SHIMMER",
        "DELAY_SUBDIV", "DELAY_BPM", "REVERB_TYPE", "REVERB_DECAY",
        "REVERB_PREDELAY_MS", "REVERB_SHIMMER", "DELAY_BLEND", "REVERB_BLEND",
        "AMP_ROUTING", "AMP_SERIAL_BLEND", "AMP_PARALLEL_BLEND", "AMP1_IR_ON",
        "AMP1_IR_DB", "AMP2_IR_ON", "AMP2_IR_DB", "IR_FX_ON",
        "IR_FX_MIX", "IR_FX_LEVEL_DB", "DELAY_DUCK", "DELAY_DUCK_RELEASE",
        "PNAM_FX_ON", "PNAM_FX_IN_DB", "PNAM_FX_OUT_DB", "PNAM_AMP1_C0", "PNAM_AMP1_C1", "PNAM_AMP1_C2", "PNAM_AMP1_C3", "PNAM_AMP1_C4", "PNAM_AMP1_C5", "PNAM_AMP1_C6", "PNAM_AMP1_C7", "PNAM_AMP1_C8", "PNAM_AMP1_C9", "PNAM_AMP1_C10", "PNAM_AMP1_C11", "PNAM_AMP2_C0", "PNAM_AMP2_C1", "PNAM_AMP2_C2", "PNAM_AMP2_C3", "PNAM_AMP2_C4", "PNAM_AMP2_C5", "PNAM_AMP2_C6", "PNAM_AMP2_C7", "PNAM_AMP2_C8", "PNAM_AMP2_C9", "PNAM_AMP2_C10", "PNAM_AMP2_C11", "PNAM_FX_C0", "PNAM_FX_C1", "PNAM_FX_C2", "PNAM_FX_C3", "PNAM_FX_C4", "PNAM_FX_C5", "PNAM_FX_C6", "PNAM_FX_C7", "PNAM_FX_C8", "PNAM_FX_C9", "PNAM_FX_C10", "PNAM_FX_C11",
        "TREMOLO_ON", "TREMOLO_MODE", "TREMOLO_WAVE", "TREMOLO_RATE_HZ",
        "TREMOLO_DEPTH", "TREMOLO_SMOOTH", "TREMOLO_DUTY", "TREMOLO_STEREO",
        "EQ_MODE", "EQ_HPF_HZ", "EQ_LPF_HZ", "EQ_LS_HZ",
        "EQ_LS_DB", "EQ_P1_HZ", "EQ_P1_DB", "EQ_P1_Q",
        "EQ_P2_HZ", "EQ_P2_DB", "EQ_P2_Q", "EQ_HS_HZ",
        "EQ_HS_DB", "EQ_LEVEL_DB", "PITCH_ON", "PITCH_MODE",
        "PITCH_DRY", "PITCH_M1", "PITCH_M2", "PITCH_P1",
        "PITCH_P2", "PITCH_DETUNE", "PITCH_ATTACK", "PITCH_FILTER",
        "PITCH_DRIVE", "PITCH_SHIFT", "PITCH_SHIFT_MIX", "WAH_ON",
        "WAH_MODE", "WAH_TYPE", "WAH_FREQ", "WAH_RANGE",
        "WAH_SENS", "WAH_Q", "WAH_RATE_HZ", "WAH_ATTACK_MS",
        "WAH_DECAY_MS", "WAH_DIRECTION", "WAH_MIX", "AMP1_IR_LEN",
        "AMP2_IR_LEN", "IR_FX_LEN", "WAH_VOICE", "ROTARY_ON",
        "ROTARY_SPEED", "ROTARY_DRIVE", "ROTARY_VOLUME_DB", "ROTARY_BALANCE",
        "PITCH_Q", "PITCH_DRY_FX", "REVERB_SWELL_MS", "REVERB_INTERVAL",
        "REVERB_MOD", "ROTARY_MIX", "PAD_ON", "PAD_MODE",
        "PAD_DRY_DB", "PAD_EFFECT_DB", "PAD_SPEED", "PAD_GLISS",
        "PAD_AUTO_ATTACK", "PAD_SENS", "PAD_MEMORY", "PAD_CHARACTER",
        "PAD_TONE", "SPLIT_LEVEL_L", "SPLIT_STEREO_L", "SPLIT_PAN_L",
        "SPLIT_LEVEL_R", "SPLIT_STEREO_R", "SPLIT_PAN_R"
    )

    /** Aggiunti in coda dopo lo split (Param.FX_EXTRA), ognuno seguito dal suo secondo esemplare («…_2»). */
    val EXTRA: List<String> = listOf("PAD_SOLO", "PAD_MUTE")

    /** Tutti i nomi, nell'ordine degli indici di Param: quelli con nome proprio, i secondi esemplari («…_2»), quelli in coda. */
    val ALL: List<String> = NAMED + org.nama2.android.Param.FX_IDS.map { NAMED[it] + "_2" } + EXTRA.flatMap { listOf(it, it + "_2") }

    private val index: Map<String, Int> = ALL.withIndex().associate { it.value to it.index }

    fun indexOf(name: String): Int? = index[name]
}
