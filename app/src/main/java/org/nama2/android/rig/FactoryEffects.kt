package org.nama2.android.rig

import org.nama2.android.Block
import org.nama2.android.Param

/**
 * Preset di effetto di serie (delay, phaser, chorus, compressore, tremolo, riverbero, drive, boost, EQ, EQ parametrico, pitch/octaver, wah, gate, rotary, pad).
 * Ogni id si installa una volta sola (vedi MainActivity.installFactoryEffects, che ricorda gli id già offerti): gli id sono
 * fissi, così un aggiornamento può aggiungere preset nuovi senza duplicare né far tornare quelli cancellati. Non contengono l'interruttore on/off.
 * Funzioni pure: provate nei test.
 */
object FactoryEffects {
    private class Fx(val id: String, val name: String, val block: Int, val values: Map<Int, Float>)

    private fun fx(id: String, name: String, block: Int, vararg v: Pair<Int, Float>) =
        Fx("fx-$id", name, block, mapOf(*v))

    // Delay: tempi in ms coerenti con BPM e suddivisione salvati (così il tap/BPM della UI resta allineato).
    // 1/8 puntato a 120 BPM = 375 ms; 1/4 a 100 BPM = 600 ms.
    private val delays = listOf(
        fx("dly-edge", "Edge · 1/8 puntato", Block.DELAY,
            Param.DELAY_MODEL to 0f, Param.DELAY_SUBDIV to 1f, Param.DELAY_BPM to 120f, Param.DELAY_TIME_MS to 375f,
            Param.DELAY_FEEDBACK to 0.38f, Param.DELAY_MIX to 0.32f, Param.DELAY_TONE to 0.62f, Param.DELAY_MOD to 0.05f,
            Param.DELAY_MULTI to 0f, Param.DELAY_PING_PONG to 0f, Param.DELAY_DUCK to 0f),
        fx("dly-edge-stereo", "Edge · ping-pong largo", Block.DELAY,
            Param.DELAY_MODEL to 0f, Param.DELAY_SUBDIV to 1f, Param.DELAY_BPM to 124f, Param.DELAY_TIME_MS to 363f,
            Param.DELAY_FEEDBACK to 0.42f, Param.DELAY_MIX to 0.30f, Param.DELAY_TONE to 0.68f, Param.DELAY_PING_PONG to 1f),
        fx("dly-gilmour", "Gilmour · nastro 1/4", Block.DELAY,
            Param.DELAY_MODEL to 2f, Param.DELAY_SUBDIV to 0f, Param.DELAY_BPM to 100f, Param.DELAY_TIME_MS to 600f,
            Param.DELAY_FEEDBACK to 0.34f, Param.DELAY_MIX to 0.30f, Param.DELAY_TONE to 0.40f, Param.DELAY_MOD to 0.25f),
        fx("dly-gilmour-lungo", "Gilmour · assolo lungo", Block.DELAY,
            Param.DELAY_MODEL to 2f, Param.DELAY_SUBDIV to 0f, Param.DELAY_BPM to 80f, Param.DELAY_TIME_MS to 750f,
            Param.DELAY_FEEDBACK to 0.45f, Param.DELAY_MIX to 0.34f, Param.DELAY_TONE to 0.35f, Param.DELAY_MOD to 0.3f),
        fx("dly-solo-ducked", "Assolo · ducked pulito", Block.DELAY,
            Param.DELAY_MODEL to 0f, Param.DELAY_SUBDIV to 1f, Param.DELAY_BPM to 110f, Param.DELAY_TIME_MS to 409f,
            Param.DELAY_FEEDBACK to 0.40f, Param.DELAY_MIX to 0.45f, Param.DELAY_TONE to 0.55f,
            Param.DELAY_DUCK to 0.75f, Param.DELAY_DUCK_RELEASE to 450f),
        fx("dly-solo-ducked-analog", "Assolo · ducked caldo", Block.DELAY,
            Param.DELAY_MODEL to 1f, Param.DELAY_SUBDIV to 2f, Param.DELAY_BPM to 100f, Param.DELAY_TIME_MS to 300f,
            Param.DELAY_FEEDBACK to 0.45f, Param.DELAY_MIX to 0.42f, Param.DELAY_TONE to 0.40f, Param.DELAY_MOD to 0.15f,
            Param.DELAY_DUCK to 0.6f, Param.DELAY_DUCK_RELEASE to 600f),
        fx("dly-slapback", "Slapback rockabilly", Block.DELAY,
            Param.DELAY_MODEL to 2f, Param.DELAY_TIME_MS to 120f, Param.DELAY_FEEDBACK to 0.08f,
            Param.DELAY_MIX to 0.28f, Param.DELAY_TONE to 0.55f),
        fx("dly-analog-dark", "Analogico scuro", Block.DELAY,
            Param.DELAY_MODEL to 1f, Param.DELAY_TIME_MS to 380f, Param.DELAY_FEEDBACK to 0.5f,
            Param.DELAY_MIX to 0.28f, Param.DELAY_TONE to 0.25f, Param.DELAY_MOD to 0.2f),
        fx("dly-reverse", "Reverse ambient", Block.DELAY,
            Param.DELAY_MODEL to 3f, Param.DELAY_TIME_MS to 700f, Param.DELAY_FEEDBACK to 0.35f,
            Param.DELAY_MIX to 0.4f, Param.DELAY_TONE to 0.5f),
        fx("dly-shimmer", "Ottava nei ritorni", Block.DELAY,
            Param.DELAY_MODEL to 0f, Param.DELAY_TIME_MS to 520f, Param.DELAY_FEEDBACK to 0.55f,
            Param.DELAY_MIX to 0.32f, Param.DELAY_TONE to 0.5f, Param.DELAY_SHIMMER to 0.45f),
        fx("dly-multihead", "Testine multiple", Block.DELAY,
            Param.DELAY_MODEL to 2f, Param.DELAY_TIME_MS to 450f, Param.DELAY_FEEDBACK to 0.4f,
            Param.DELAY_MIX to 0.35f, Param.DELAY_TONE to 0.45f, Param.DELAY_MULTI to 1f, Param.DELAY_PATTERN to 4f,
            Param.DELAY_MOD to 0.2f),
    )

    private val phasers = listOf(
        fx("phs-4-soft", "Phaser 4 stadi · morbido", Block.PHASER,
            Param.PHASER_STAGES to 0f, Param.PHASER_RATE_HZ to 0.35f, Param.PHASER_DEPTH to 0.6f,
            Param.PHASER_FEEDBACK to 0.2f, Param.PHASER_MIX to 0.5f),
        fx("phs-6-classic", "Phaser 6 stadi · classico", Block.PHASER,
            Param.PHASER_STAGES to 1f, Param.PHASER_RATE_HZ to 0.5f, Param.PHASER_DEPTH to 0.7f,
            Param.PHASER_FEEDBACK to 0.4f, Param.PHASER_MIX to 0.5f),
        fx("phs-8-van", "Phaser 8 stadi · anni '70", Block.PHASER,
            Param.PHASER_STAGES to 2f, Param.PHASER_RATE_HZ to 0.8f, Param.PHASER_DEPTH to 0.75f,
            Param.PHASER_FEEDBACK to 0.5f, Param.PHASER_MIX to 0.5f),
        fx("phs-12-deep", "Phaser 12 stadi · profondo", Block.PHASER,
            Param.PHASER_STAGES to 3f, Param.PHASER_RATE_HZ to 0.25f, Param.PHASER_DEPTH to 0.9f,
            Param.PHASER_FEEDBACK to 0.65f, Param.PHASER_MIX to 0.55f),
        fx("phs-slow-sweep", "Sweep lentissimo", Block.PHASER,
            Param.PHASER_STAGES to 2f, Param.PHASER_RATE_HZ to 0.08f, Param.PHASER_DEPTH to 0.85f,
            Param.PHASER_FEEDBACK to 0.55f, Param.PHASER_MIX to 0.5f),
        fx("phs-fast", "Rotante veloce", Block.PHASER,
            Param.PHASER_STAGES to 1f, Param.PHASER_RATE_HZ to 4.5f, Param.PHASER_DEPTH to 0.5f,
            Param.PHASER_FEEDBACK to 0.3f, Param.PHASER_MIX to 0.45f),
        fx("phs-subtle", "Sottile · solo movimento", Block.PHASER,
            Param.PHASER_STAGES to 0f, Param.PHASER_RATE_HZ to 0.3f, Param.PHASER_DEPTH to 0.35f,
            Param.PHASER_FEEDBACK to 0.1f, Param.PHASER_MIX to 0.3f),
        fx("phs-jet", "Jet · risonante", Block.PHASER,
            Param.PHASER_STAGES to 3f, Param.PHASER_RATE_HZ to 0.15f, Param.PHASER_DEPTH to 1.0f,
            Param.PHASER_FEEDBACK to 0.85f, Param.PHASER_MIX to 0.6f),
    )

    // CHORUS_MODE: 0 Chorus, 1 Ensemble, 2 Vibrato (nel vibrato il mix è 1 = solo segnale modulato)
    private val choruses = listOf(
        fx("cho-classic", "Chorus classico", Block.CHORUS,
            Param.CHORUS_MODE to 0f, Param.CHORUS_RATE_HZ to 0.8f, Param.CHORUS_DEPTH to 0.5f, Param.CHORUS_MIX to 0.5f),
        fx("cho-lush", "Chorus ampio e lento", Block.CHORUS,
            Param.CHORUS_MODE to 0f, Param.CHORUS_RATE_HZ to 0.35f, Param.CHORUS_DEPTH to 0.75f, Param.CHORUS_MIX to 0.55f),
        fx("cho-shimmer", "Chorus brillante veloce", Block.CHORUS,
            Param.CHORUS_MODE to 0f, Param.CHORUS_RATE_HZ to 2.5f, Param.CHORUS_DEPTH to 0.3f, Param.CHORUS_MIX to 0.4f),
        fx("cho-ensemble", "Ensemble · strings", Block.CHORUS,
            Param.CHORUS_MODE to 1f, Param.CHORUS_RATE_HZ to 0.6f, Param.CHORUS_DEPTH to 0.6f, Param.CHORUS_MIX to 0.6f),
        fx("cho-ensemble-slow", "Ensemble · pad lento", Block.CHORUS,
            Param.CHORUS_MODE to 1f, Param.CHORUS_RATE_HZ to 0.2f, Param.CHORUS_DEPTH to 0.8f, Param.CHORUS_MIX to 0.7f),
        fx("cho-vibrato", "Vibrato morbido", Block.CHORUS,
            Param.CHORUS_MODE to 2f, Param.CHORUS_RATE_HZ to 5.0f, Param.CHORUS_DEPTH to 0.3f, Param.CHORUS_MIX to 1f),
        fx("cho-vibrato-slow", "Vibrato lento · nave", Block.CHORUS,
            Param.CHORUS_MODE to 2f, Param.CHORUS_RATE_HZ to 1.2f, Param.CHORUS_DEPTH to 0.55f, Param.CHORUS_MIX to 1f),
        fx("cho-vibrato-deep", "Vibrato profondo", Block.CHORUS,
            Param.CHORUS_MODE to 2f, Param.CHORUS_RATE_HZ to 6.5f, Param.CHORUS_DEPTH to 0.7f, Param.CHORUS_MIX to 1f),
    )

    // COMP_MODE: 0 semplice (Sustain/Level/Blend), 1 avanzato, 2 dComp
    private val compressors = listOf(
        fx("cmp-sustain", "Sustain country", Block.COMP,
            Param.COMP_MODE to 0f, Param.COMP_SUSTAIN to 0.65f, Param.COMP_LEVEL_DB to 2f, Param.COMP_MIX to 0.85f),
        fx("cmp-squash", "Squash · pulito schiacciato", Block.COMP,
            Param.COMP_MODE to 1f, Param.COMP_THRESHOLD_DB to -32f, Param.COMP_RATIO to 12f, Param.COMP_ATTACK_MS to 8f,
            Param.COMP_RELEASE_MS to 250f, Param.COMP_KNEE_DB to 3f, Param.COMP_MAKEUP_DB to 12f, Param.COMP_MIX to 1f),
        fx("cmp-transparent", "Livellatore trasparente", Block.COMP,
            Param.COMP_MODE to 1f, Param.COMP_THRESHOLD_DB to -22f, Param.COMP_RATIO to 2.5f, Param.COMP_ATTACK_MS to 25f,
            Param.COMP_RELEASE_MS to 400f, Param.COMP_KNEE_DB to 12f, Param.COMP_MAKEUP_DB to 3f, Param.COMP_MIX to 1f),
        fx("cmp-parallel", "Parallelo · corpo e attacco", Block.COMP,
            Param.COMP_MODE to 1f, Param.COMP_THRESHOLD_DB to -36f, Param.COMP_RATIO to 10f, Param.COMP_ATTACK_MS to 15f,
            Param.COMP_RELEASE_MS to 200f, Param.COMP_KNEE_DB to 6f, Param.COMP_MAKEUP_DB to 10f, Param.COMP_MIX to 0.5f),
        fx("cmp-limiter", "Limitatore dei picchi", Block.COMP,
            Param.COMP_MODE to 1f, Param.COMP_THRESHOLD_DB to -14f, Param.COMP_RATIO to 30f, Param.COMP_ATTACK_MS to 0.5f,
            Param.COMP_RELEASE_MS to 120f, Param.COMP_KNEE_DB to 0f, Param.COMP_MAKEUP_DB to 0f, Param.COMP_MIX to 1f),
        fx("cmp-funk", "Funk · scatto", Block.COMP,
            Param.COMP_MODE to 1f, Param.COMP_THRESHOLD_DB to -26f, Param.COMP_RATIO to 6f, Param.COMP_ATTACK_MS to 35f,
            Param.COMP_RELEASE_MS to 90f, Param.COMP_KNEE_DB to 4f, Param.COMP_MAKEUP_DB to 6f, Param.COMP_MIX to 1f,
            Param.COMP_SC_HPF_HZ to 120f),
        fx("cmp-lead", "Lead · sustain lungo", Block.COMP,
            Param.COMP_MODE to 1f, Param.COMP_THRESHOLD_DB to -30f, Param.COMP_RATIO to 8f, Param.COMP_ATTACK_MS to 12f,
            Param.COMP_RELEASE_MS to 700f, Param.COMP_KNEE_DB to 8f, Param.COMP_MAKEUP_DB to 9f, Param.COMP_MIX to 0.9f),
        fx("cmp-dcomp", "dComp · stile studio", Block.COMP,
            Param.COMP_MODE to 2f, Param.COMP_SUSTAIN to 0.5f, Param.COMP_LEVEL_DB to 1f, Param.COMP_MIX to 1f),
    )

    // TREMOLO_MODE: 0 Classic, 1 Harmonic, 2 Pan · TREMOLO_WAVE: 0 sine, 1 triangle, 2 soft square, 3 square, 4 slice, 5 ramp up, 6 ramp down
    // Le frequenze "a tempo" valgono per il BPM indicato nel nome (rate = BPM / 60 / fattore della suddivisione).
    private val tremolos = listOf(
        fx("trm-amp", "Tremolo da ampli · blackface", Block.TREMOLO,
            Param.TREMOLO_MODE to 0f, Param.TREMOLO_WAVE to 0f, Param.TREMOLO_RATE_HZ to 5.0f, Param.TREMOLO_DEPTH to 0.55f,
            Param.TREMOLO_SMOOTH to 0.3f, Param.TREMOLO_DUTY to 0.5f, Param.TREMOLO_STEREO to 0f),
        fx("trm-vibrato-ch", "Vibrato channel · profondo", Block.TREMOLO,
            Param.TREMOLO_MODE to 0f, Param.TREMOLO_WAVE to 0f, Param.TREMOLO_RATE_HZ to 6.2f, Param.TREMOLO_DEPTH to 0.8f),
        fx("trm-surf", "Surf · triangolo veloce", Block.TREMOLO,
            Param.TREMOLO_MODE to 0f, Param.TREMOLO_WAVE to 1f, Param.TREMOLO_RATE_HZ to 8.0f, Param.TREMOLO_DEPTH to 0.9f),
        fx("trm-brownface", "Brownface · armonico", Block.TREMOLO,
            Param.TREMOLO_MODE to 1f, Param.TREMOLO_WAVE to 0f, Param.TREMOLO_RATE_HZ to 3.8f, Param.TREMOLO_DEPTH to 0.65f),
        fx("trm-harmonic-dream", "Armonico lento · sognante", Block.TREMOLO,
            Param.TREMOLO_MODE to 1f, Param.TREMOLO_WAVE to 0f, Param.TREMOLO_RATE_HZ to 1.6f, Param.TREMOLO_DEPTH to 0.85f),
        fx("trm-optical", "Ottico morbido · onda quadra tonda", Block.TREMOLO,
            Param.TREMOLO_MODE to 0f, Param.TREMOLO_WAVE to 2f, Param.TREMOLO_RATE_HZ to 4.2f, Param.TREMOLO_DEPTH to 0.6f,
            Param.TREMOLO_SMOOTH to 0.5f),
        fx("trm-bias", "Bias · pulsante asimmetrico", Block.TREMOLO,
            Param.TREMOLO_MODE to 0f, Param.TREMOLO_WAVE to 1f, Param.TREMOLO_RATE_HZ to 5.5f, Param.TREMOLO_DEPTH to 0.7f,
            Param.TREMOLO_DUTY to 0.35f),
        fx("trm-square-hard", "Quadra netta · stutter", Block.TREMOLO,
            Param.TREMOLO_MODE to 0f, Param.TREMOLO_WAVE to 3f, Param.TREMOLO_RATE_HZ to 6.0f, Param.TREMOLO_DEPTH to 1.0f,
            Param.TREMOLO_SMOOTH to 0.1f),
        fx("trm-square-soft", "Quadra morbida · ritmica", Block.TREMOLO,
            Param.TREMOLO_MODE to 0f, Param.TREMOLO_WAVE to 3f, Param.TREMOLO_RATE_HZ to 4.0f, Param.TREMOLO_DEPTH to 0.85f,
            Param.TREMOLO_SMOOTH to 0.6f),
        fx("trm-slice-8", "Slice · tagli 1/8 (120 BPM)", Block.TREMOLO,
            Param.TREMOLO_MODE to 0f, Param.TREMOLO_WAVE to 4f, Param.TREMOLO_RATE_HZ to 4.0f, Param.TREMOLO_DEPTH to 1.0f,
            Param.TREMOLO_SMOOTH to 0.1f, Param.TREMOLO_DUTY to 0.35f),
        fx("trm-slice-16", "Slice · tecno 1/16 (120 BPM)", Block.TREMOLO,
            Param.TREMOLO_MODE to 0f, Param.TREMOLO_WAVE to 4f, Param.TREMOLO_RATE_HZ to 8.0f, Param.TREMOLO_DEPTH to 1.0f,
            Param.TREMOLO_SMOOTH to 0.1f, Param.TREMOLO_DUTY to 0.3f),
        fx("trm-swell", "Swell · crescendo ritmico", Block.TREMOLO,
            Param.TREMOLO_MODE to 0f, Param.TREMOLO_WAVE to 5f, Param.TREMOLO_RATE_HZ to 1.0f, Param.TREMOLO_DEPTH to 1.0f,
            Param.TREMOLO_SMOOTH to 0.25f, Param.TREMOLO_DUTY to 0.3f),
        fx("trm-pump", "Pompa · sega discendente 1/4 (90 BPM)", Block.TREMOLO,
            Param.TREMOLO_MODE to 0f, Param.TREMOLO_WAVE to 6f, Param.TREMOLO_RATE_HZ to 1.5f, Param.TREMOLO_DEPTH to 0.9f,
            Param.TREMOLO_SMOOTH to 0.1f),
        fx("trm-pan-wide", "Auto-pan largo", Block.TREMOLO,
            Param.TREMOLO_MODE to 2f, Param.TREMOLO_WAVE to 0f, Param.TREMOLO_RATE_HZ to 0.8f, Param.TREMOLO_DEPTH to 0.7f),
        fx("trm-pan-pingpong", "Ping-pong stereo", Block.TREMOLO,
            Param.TREMOLO_MODE to 2f, Param.TREMOLO_WAVE to 3f, Param.TREMOLO_RATE_HZ to 2.0f, Param.TREMOLO_DEPTH to 1.0f,
            Param.TREMOLO_SMOOTH to 0.5f),
        fx("trm-stereo-opposite", "Stereo opposto · wurlitzer", Block.TREMOLO,
            Param.TREMOLO_MODE to 0f, Param.TREMOLO_WAVE to 0f, Param.TREMOLO_RATE_HZ to 4.0f, Param.TREMOLO_DEPTH to 0.7f,
            Param.TREMOLO_STEREO to 1.0f),
        fx("trm-breath", "Respiro lento", Block.TREMOLO,
            Param.TREMOLO_MODE to 0f, Param.TREMOLO_WAVE to 0f, Param.TREMOLO_RATE_HZ to 1.2f, Param.TREMOLO_DEPTH to 0.5f,
            Param.TREMOLO_STEREO to 0.5f),
    )

    private val reverbs = listOf(
        fx("rev-spring-surf", "Spring · surf", Block.REVERB,
            Param.REVERB_TYPE to 3f, Param.REVERB_SIZE to 0.55f, Param.REVERB_DECAY to 0.5f, Param.REVERB_DAMP to 0.35f,
            Param.REVERB_MIX to 0.4f),
        fx("rev-spring-amp", "Spring · da ampli", Block.REVERB,
            Param.REVERB_TYPE to 3f, Param.REVERB_SIZE to 0.35f, Param.REVERB_DECAY to 0.3f, Param.REVERB_DAMP to 0.4f,
            Param.REVERB_MIX to 0.25f),
        fx("rev-spring-long", "Spring · lungo e vasto", Block.REVERB,
            Param.REVERB_TYPE to 3f, Param.REVERB_SIZE to 0.9f, Param.REVERB_DECAY to 0.8f, Param.REVERB_DAMP to 0.5f,
            Param.REVERB_MIX to 0.35f),
        fx("rev-room", "Stanza piccola", Block.REVERB,
            Param.REVERB_TYPE to 0f, Param.REVERB_SIZE to 0.3f, Param.REVERB_DECAY to 0.25f, Param.REVERB_DAMP to 0.5f,
            Param.REVERB_MIX to 0.18f),
        fx("rev-hall", "Sala da concerto", Block.REVERB,
            Param.REVERB_TYPE to 1f, Param.REVERB_SIZE to 0.7f, Param.REVERB_DECAY to 0.6f, Param.REVERB_DAMP to 0.45f,
            Param.REVERB_PREDELAY_MS to 25f, Param.REVERB_MIX to 0.3f),
        fx("rev-plate", "Plate vintage", Block.REVERB,
            Param.REVERB_TYPE to 2f, Param.REVERB_SIZE to 0.5f, Param.REVERB_DECAY to 0.45f, Param.REVERB_DAMP to 0.3f,
            Param.REVERB_PREDELAY_MS to 15f, Param.REVERB_MIX to 0.28f),
        fx("rev-shimmer", "Shimmer etereo", Block.REVERB,
            Param.REVERB_TYPE to 4f, Param.REVERB_SIZE to 0.8f, Param.REVERB_DECAY to 0.75f, Param.REVERB_DAMP to 0.4f,
            Param.REVERB_SHIMMER to 0.5f, Param.REVERB_MIX to 0.4f, Param.REVERB_SWELL_MS to 250f, Param.REVERB_MOD to 0.3f),
        // Pad: attacco che entra piano (Swell), coda lunga e scura, ottava che cresce piano, un po' più di movimento
        fx("rev-shimmer-pad", "Shimmer · pad morbido", Block.REVERB,
            Param.REVERB_TYPE to 4f, Param.REVERB_SIZE to 0.85f, Param.REVERB_DECAY to 0.8f, Param.REVERB_DAMP to 0.5f,
            Param.REVERB_PREDELAY_MS to 30f, Param.REVERB_SHIMMER to 0.55f, Param.REVERB_MIX to 0.5f,
            Param.REVERB_SWELL_MS to 900f, Param.REVERB_MOD to 0.45f),
        fx("rev-shimmer-fifth", "Shimmer · ottava + quinta", Block.REVERB,
            Param.REVERB_TYPE to 4f, Param.REVERB_SIZE to 0.8f, Param.REVERB_DECAY to 0.75f, Param.REVERB_DAMP to 0.45f,
            Param.REVERB_SHIMMER to 0.45f, Param.REVERB_MIX to 0.4f, Param.REVERB_SWELL_MS to 400f,
            Param.REVERB_INTERVAL to 1f, Param.REVERB_MOD to 0.3f),
        fx("rev-shimmer-organ", "Shimmer · organo (su e giù)", Block.REVERB,
            Param.REVERB_TYPE to 4f, Param.REVERB_SIZE to 0.75f, Param.REVERB_DECAY to 0.7f, Param.REVERB_DAMP to 0.5f,
            Param.REVERB_SHIMMER to 0.5f, Param.REVERB_MIX to 0.4f, Param.REVERB_SWELL_MS to 600f,
            Param.REVERB_INTERVAL to 3f, Param.REVERB_MOD to 0.25f),
    )

    private val others = listOf(
        // Overdrive trasparente: tono 0,5 = neutro; cambia solo la quantità di saturazione.
        fx("drv-transp-lo", "Overdrive trasparente · lieve", Block.DRIVE,
            Param.DRIVE_TYPE to 0f, Param.DRIVE_GAIN to 0.25f, Param.DRIVE_TONE to 0.5f, Param.DRIVE_LEVEL_DB to 0f, Param.DRIVE_MIX to 1f),
        fx("drv-transp-mid", "Overdrive trasparente · medio", Block.DRIVE,
            Param.DRIVE_TYPE to 0f, Param.DRIVE_GAIN to 0.5f, Param.DRIVE_TONE to 0.5f, Param.DRIVE_LEVEL_DB to 0f, Param.DRIVE_MIX to 1f),
        fx("drv-transp-hi", "Overdrive trasparente · spinto", Block.DRIVE,
            Param.DRIVE_TYPE to 0f, Param.DRIVE_GAIN to 0.8f, Param.DRIVE_TONE to 0.5f, Param.DRIVE_LEVEL_DB to -2f, Param.DRIVE_MIX to 1f),
        fx("bst-clean", "Boost pulito +6 dB", Block.BOOST, Param.BOOST_TYPE to 0f, Param.BOOST_GAIN_DB to 6f),
        fx("bst-lead", "Boost medio per assoli", Block.BOOST, Param.BOOST_TYPE to 2f, Param.BOOST_GAIN_DB to 9f),
        fx("eq-scoop", "EQ · mid scavati", Block.EQ,
            Param.EQ_BASS_DB to 3f, Param.EQ_MID_DB to -5f, Param.EQ_MID_HZ to 600f, Param.EQ_TREBLE_DB to 3f),
        fx("eq-lead", "EQ · presenza per assolo", Block.EQ,
            Param.EQ_BASS_DB to -2f, Param.EQ_MID_DB to 4f, Param.EQ_MID_HZ to 1200f, Param.EQ_TREBLE_DB to 1f),
        fx("gate-tight", "Gate stretto (high gain)", Block.GATE,
            Param.GATE_THRESHOLD_DB to -55f, Param.GATE_RELEASE_MS to 60f),
        fx("gate-soft", "Gate morbido (clean)", Block.GATE,
            Param.GATE_THRESHOLD_DB to -70f, Param.GATE_RELEASE_MS to 250f),
    )

    // EQ parametrico (EQ_MODE = 1): low cut / shelf bassi / due campane (Hz, dB, Q) / shelf alti / high cut
    private val parametricEqs = listOf(
        fx("eqp-scoop", "EQ param · scoop metal", Block.EQ,
            Param.EQ_MODE to 1f, Param.EQ_HPF_HZ to 60f, Param.EQ_LS_HZ to 100f, Param.EQ_LS_DB to 3f,
            Param.EQ_P1_HZ to 450f, Param.EQ_P1_DB to -7f, Param.EQ_P1_Q to 1f, Param.EQ_HS_HZ to 4000f, Param.EQ_HS_DB to 3f),
        fx("eqp-mid-push", "EQ param · spinta dei medi per assolo", Block.EQ,
            Param.EQ_MODE to 1f, Param.EQ_HPF_HZ to 80f, Param.EQ_P1_HZ to 800f, Param.EQ_P1_DB to 4f, Param.EQ_P1_Q to 0.9f,
            Param.EQ_P2_HZ to 2500f, Param.EQ_P2_DB to 2f, Param.EQ_P2_Q to 1.2f),
        fx("eqp-tight", "EQ param · bassi stretti", Block.EQ,
            Param.EQ_MODE to 1f, Param.EQ_HPF_HZ to 120f, Param.EQ_LS_HZ to 200f, Param.EQ_LS_DB to -3f,
            Param.EQ_P1_HZ to 250f, Param.EQ_P1_DB to -2f, Param.EQ_P1_Q to 0.8f),
        fx("eqp-phone", "EQ param · telefono", Block.EQ,
            Param.EQ_MODE to 1f, Param.EQ_HPF_HZ to 400f, Param.EQ_LPF_HZ to 3500f,
            Param.EQ_P1_HZ to 1000f, Param.EQ_P1_DB to 6f, Param.EQ_P1_Q to 1.5f),
        fx("eqp-bright", "EQ param · aria e brillantezza", Block.EQ,
            Param.EQ_MODE to 1f, Param.EQ_HPF_HZ to 70f, Param.EQ_P2_HZ to 3500f, Param.EQ_P2_DB to 2f, Param.EQ_P2_Q to 0.8f,
            Param.EQ_HS_HZ to 8000f, Param.EQ_HS_DB to 5f),
        fx("eqp-dark", "EQ param · caldo e scuro", Block.EQ,
            Param.EQ_MODE to 1f, Param.EQ_LPF_HZ to 5500f, Param.EQ_LS_HZ to 150f, Param.EQ_LS_DB to 2f,
            Param.EQ_P1_HZ to 250f, Param.EQ_P1_DB to 2f, Param.EQ_P1_Q to 0.8f, Param.EQ_HS_HZ to 4000f, Param.EQ_HS_DB to -4f),
        fx("eqp-antifizz", "EQ param · anti-fizz high gain", Block.EQ,
            Param.EQ_MODE to 1f, Param.EQ_HPF_HZ to 90f, Param.EQ_LPF_HZ to 6500f, Param.EQ_P1_HZ to 500f, Param.EQ_P1_DB to 1f,
            Param.EQ_P2_HZ to 3200f, Param.EQ_P2_DB to -3f, Param.EQ_P2_Q to 2f),
        fx("eqp-acoustic", "EQ param · corpo acustica", Block.EQ,
            Param.EQ_MODE to 1f, Param.EQ_HPF_HZ to 70f, Param.EQ_LS_HZ to 100f, Param.EQ_LS_DB to 2f,
            Param.EQ_P1_HZ to 200f, Param.EQ_P1_DB to -3f, Param.EQ_P1_Q to 1.2f, Param.EQ_P2_HZ to 3000f, Param.EQ_P2_DB to 2f,
            Param.EQ_HS_HZ to 10000f, Param.EQ_HS_DB to 3f),
        fx("eqp-cocked", "EQ param · wah bloccato (vocale)", Block.EQ,
            Param.EQ_MODE to 1f, Param.EQ_HPF_HZ to 100f, Param.EQ_P1_HZ to 700f, Param.EQ_P1_DB to 9f, Param.EQ_P1_Q to 3f,
            Param.EQ_P2_HZ to 1800f, Param.EQ_P2_DB to 4f, Param.EQ_P2_Q to 2f, Param.EQ_LEVEL_DB to -3f),
    )

    // Pitch · PITCH_MODE: 0 Poly (banco di filtri), 1 Octave (OC-3), 2 Classic (OC-2), 3 Drive, 4 Shifter.
    // Poly: livelli lineari (1 = la voce al livello della nota), Filter 0…1 = 250 Hz…16 kHz, Q 0…1 = 0,71…5,7,
    // PITCH_DRY_FX: 0 pulito diretto · 1 dall'Attack · 2 dal filtro · 3 da entrambi.
    private val pitches = listOf(
        fx("pit-pog-12", "Poly · 12 corde (+1 ottava)", Block.PITCH,
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 1f, Param.PITCH_P1 to 0.55f, Param.PITCH_DETUNE to 7f, Param.PITCH_FILTER to 0.85f),
        fx("pit-pog-organ", "Poly · organo (−1 +1 +2)", Block.PITCH,
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 0.7f, Param.PITCH_M1 to 0.6f, Param.PITCH_P1 to 0.6f, Param.PITCH_P2 to 0.35f,
            Param.PITCH_ATTACK to 0.25f, Param.PITCH_FILTER to 0.62f, Param.PITCH_Q to 0.15f),
        fx("pit-pog-sub", "Poly · sub basso (−1 −2)", Block.PITCH,
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 0.75f, Param.PITCH_M1 to 0.85f, Param.PITCH_M2 to 0.45f, Param.PITCH_FILTER to 0.55f),
        fx("pit-pog-shimmer", "Poly · shimmer (+2 ottave)", Block.PITCH,
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 0.9f, Param.PITCH_P1 to 0.3f, Param.PITCH_P2 to 0.55f, Param.PITCH_DETUNE to 9f,
            Param.PITCH_ATTACK to 0.45f, Param.PITCH_FILTER to 0.78f),
        fx("pit-pog-full", "Poly · completo (±2 ottave)", Block.PITCH,
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 0.7f, Param.PITCH_M1 to 0.5f, Param.PITCH_M2 to 0.35f, Param.PITCH_P1 to 0.5f,
            Param.PITCH_P2 to 0.35f, Param.PITCH_FILTER to 0.7f),
        fx("pit-poly-up", "Poly · ottava sopra pulita", Block.PITCH,
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 0.8f, Param.PITCH_P1 to 0.75f),
        fx("pit-poly-bass", "Poly · basso dalla chitarra (solo −1)", Block.PITCH,
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 0f, Param.PITCH_M1 to 1f, Param.PITCH_FILTER to 0.45f),
        fx("pit-poly-synthbass", "Poly · synth basso risonante", Block.PITCH,
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 0f, Param.PITCH_M1 to 0.9f, Param.PITCH_M2 to 0.4f,
            Param.PITCH_FILTER to 0.3f, Param.PITCH_Q to 0.75f),
        fx("pit-poly-swell", "Poly · archi a crescere", Block.PITCH,
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 0.8f, Param.PITCH_M1 to 0.5f, Param.PITCH_P1 to 0.6f,
            Param.PITCH_ATTACK to 0.6f, Param.PITCH_DRY_FX to 1f),
        fx("pit-poly-cathedral", "Poly · cattedrale (tutto nel filtro)", Block.PITCH,
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 0.6f, Param.PITCH_M1 to 0.7f, Param.PITCH_P1 to 0.55f, Param.PITCH_P2 to 0.4f,
            Param.PITCH_ATTACK to 0.3f, Param.PITCH_FILTER to 0.5f, Param.PITCH_Q to 0.35f, Param.PITCH_DRY_FX to 3f),
        fx("pit-oc3-poly", "OC-3 · polifonico −1 −2", Block.PITCH,
            Param.PITCH_MODE to 1f, Param.PITCH_DRY to 0.7f, Param.PITCH_M1 to 0.6f, Param.PITCH_M2 to 0.5f, Param.PITCH_FILTER to 0.6f),
        fx("pit-oc3-one", "OC-3 · solo −1 (accordi)", Block.PITCH,
            Param.PITCH_MODE to 1f, Param.PITCH_DRY to 0.8f, Param.PITCH_M1 to 0.7f, Param.PITCH_FILTER to 0.7f),
        fx("pit-oc2", "OC-2 · classico monofonico", Block.PITCH,
            Param.PITCH_MODE to 2f, Param.PITCH_DRY to 0.6f, Param.PITCH_M1 to 0.7f, Param.PITCH_M2 to 0.6f, Param.PITCH_FILTER to 0.35f),
        fx("pit-oc2-sub", "OC-2 · solo sub", Block.PITCH,
            Param.PITCH_MODE to 2f, Param.PITCH_DRY to 0f, Param.PITCH_M1 to 0.9f, Param.PITCH_M2 to 0.7f, Param.PITCH_FILTER to 0.3f),
        fx("pit-octave-fuzz", "Octave fuzz", Block.PITCH,
            Param.PITCH_MODE to 3f, Param.PITCH_DRY to 0.6f, Param.PITCH_M1 to 0.7f, Param.PITCH_M2 to 0.4f, Param.PITCH_DRIVE to 0.7f,
            Param.PITCH_FILTER to 0.5f),
        fx("pit-fifth-up", "Shifter · quinta su (+7)", Block.PITCH,
            Param.PITCH_MODE to 4f, Param.PITCH_SHIFT to 7f, Param.PITCH_SHIFT_MIX to 0.5f, Param.PITCH_FILTER to 0.8f),
        fx("pit-fourth-down", "Shifter · quarta giù (−5)", Block.PITCH,
            Param.PITCH_MODE to 4f, Param.PITCH_SHIFT to -5f, Param.PITCH_SHIFT_MIX to 0.5f, Param.PITCH_FILTER to 0.8f),
        fx("pit-third-up", "Shifter · terza maggiore su (+4)", Block.PITCH,
            Param.PITCH_MODE to 4f, Param.PITCH_SHIFT to 4f, Param.PITCH_SHIFT_MIX to 0.45f, Param.PITCH_FILTER to 0.9f),
        fx("pit-octave-up", "Shifter · ottava su", Block.PITCH,
            Param.PITCH_MODE to 4f, Param.PITCH_SHIFT to 12f, Param.PITCH_SHIFT_MIX to 0.5f, Param.PITCH_FILTER to 0.7f),
        fx("pit-whammy-down", "Shifter · whammy giù (−12)", Block.PITCH,
            Param.PITCH_MODE to 4f, Param.PITCH_SHIFT to -12f, Param.PITCH_SHIFT_MIX to 1f, Param.PITCH_FILTER to 0.8f),
        fx("pit-double", "Shifter · doppio detune", Block.PITCH,
            Param.PITCH_MODE to 4f, Param.PITCH_SHIFT to 0f, Param.PITCH_DETUNE to 14f, Param.PITCH_SHIFT_MIX to 0.5f),
    )

    // Wah · WAH_MODE: 0 Envelope, 1 LFO, 2 Manual · WAH_TYPE: 0 passa-banda, 1 passa-basso, 2 passa-alto · WAH_DIRECTION: 0 su, 1 giù
    // · WAH_VOICE: 0 chitarra, 1 basso. I preset non citati qui (Attack…) prendono il valore predefinito.
    private val wahs = listOf(
        fx("wah-funk", "Funk · envelope", Block.WAH,
            Param.WAH_MODE to 0f, Param.WAH_TYPE to 0f, Param.WAH_FREQ to 0.25f, Param.WAH_RANGE to 0.75f, Param.WAH_SENS to 0.6f,
            Param.WAH_Q to 0.55f, Param.WAH_ATTACK_MS to 6f, Param.WAH_DECAY_MS to 180f),
        fx("wah-quack", "Quack · rapido", Block.WAH,
            Param.WAH_MODE to 0f, Param.WAH_TYPE to 0f, Param.WAH_FREQ to 0.3f, Param.WAH_RANGE to 0.8f, Param.WAH_SENS to 0.75f,
            Param.WAH_Q to 0.7f, Param.WAH_ATTACK_MS to 3f, Param.WAH_DECAY_MS to 90f),
        // giù: parte in alto (il vecchio «wah-down» partiva da Freq 0,3 e sbatteva sul fondo; id nuovo, così arriva a tutti)
        fx("wah-down-top", "Envelope · giù dall'alto", Block.WAH,
            Param.WAH_MODE to 0f, Param.WAH_TYPE to 0f, Param.WAH_FREQ to 0.85f, Param.WAH_RANGE to 0.75f, Param.WAH_SENS to 0.5f,
            Param.WAH_Q to 0.55f, Param.WAH_ATTACK_MS to 4f, Param.WAH_DECAY_MS to 300f, Param.WAH_DIRECTION to 1f),
        fx("wah-yow", "Yow · passa-basso", Block.WAH,
            Param.WAH_MODE to 0f, Param.WAH_TYPE to 1f, Param.WAH_FREQ to 0.2f, Param.WAH_RANGE to 0.8f, Param.WAH_SENS to 0.6f,
            Param.WAH_Q to 0.7f, Param.WAH_DECAY_MS to 220f),
        fx("wah-hp", "Sweep passa-alto", Block.WAH,
            Param.WAH_MODE to 0f, Param.WAH_TYPE to 2f, Param.WAH_FREQ to 0.3f, Param.WAH_RANGE to 0.7f, Param.WAH_SENS to 0.5f,
            Param.WAH_Q to 0.6f, Param.WAH_DECAY_MS to 250f),
        fx("wah-mutron", "Mu-tron · lungo", Block.WAH,
            Param.WAH_MODE to 0f, Param.WAH_TYPE to 0f, Param.WAH_FREQ to 0.2f, Param.WAH_RANGE to 0.85f, Param.WAH_SENS to 0.55f,
            Param.WAH_Q to 0.75f, Param.WAH_ATTACK_MS to 15f, Param.WAH_DECAY_MS to 400f),
        fx("wah-soft", "Delicato · 50%", Block.WAH,
            Param.WAH_MODE to 0f, Param.WAH_TYPE to 0f, Param.WAH_FREQ to 0.35f, Param.WAH_RANGE to 0.5f, Param.WAH_SENS to 0.4f,
            Param.WAH_Q to 0.35f, Param.WAH_DECAY_MS to 250f, Param.WAH_MIX to 0.5f),
        fx("wah-lfo-slow", "LFO · lento", Block.WAH,
            Param.WAH_MODE to 1f, Param.WAH_TYPE to 0f, Param.WAH_FREQ to 0.3f, Param.WAH_RANGE to 0.8f, Param.WAH_Q to 0.5f, Param.WAH_RATE_HZ to 0.4f),
        fx("wah-lfo-fast", "LFO · 4 Hz", Block.WAH,
            Param.WAH_MODE to 1f, Param.WAH_TYPE to 0f, Param.WAH_FREQ to 0.3f, Param.WAH_RANGE to 0.7f, Param.WAH_Q to 0.6f, Param.WAH_RATE_HZ to 4f),
        fx("wah-manual", "Manuale · per pedale di espressione", Block.WAH,
            Param.WAH_MODE to 2f, Param.WAH_TYPE to 0f, Param.WAH_FREQ to 0.45f, Param.WAH_Q to 0.6f),
        // basso (voce Basso: gamma un'ottava sotto, il passa-banda tiene la fondamentale)
        fx("wah-bass-lp", "Basso · funk passa-basso", Block.WAH,
            Param.WAH_VOICE to 1f, Param.WAH_MODE to 0f, Param.WAH_TYPE to 1f, Param.WAH_FREQ to 0.15f, Param.WAH_RANGE to 0.8f,
            Param.WAH_SENS to 0.5f, Param.WAH_Q to 0.65f, Param.WAH_ATTACK_MS to 4f, Param.WAH_DECAY_MS to 200f),
        fx("wah-bass-bp", "Basso · quack passa-banda", Block.WAH,
            Param.WAH_VOICE to 1f, Param.WAH_MODE to 0f, Param.WAH_TYPE to 0f, Param.WAH_FREQ to 0.2f, Param.WAH_RANGE to 0.75f,
            Param.WAH_SENS to 0.55f, Param.WAH_Q to 0.55f, Param.WAH_ATTACK_MS to 3f, Param.WAH_DECAY_MS to 150f),
        fx("wah-bass-synth", "Basso · synth lento", Block.WAH,
            Param.WAH_VOICE to 1f, Param.WAH_MODE to 0f, Param.WAH_TYPE to 1f, Param.WAH_FREQ to 0.1f, Param.WAH_RANGE to 0.85f,
            Param.WAH_SENS to 0.5f, Param.WAH_Q to 0.8f, Param.WAH_ATTACK_MS to 15f, Param.WAH_DECAY_MS to 500f),
    )

    // Rotary · ROTARY_SPEED: 0 Slow, 1 Brake, 2 Fast · ROTARY_BALANCE: 0 solo tamburo, 0,5 entrambi, 1 solo tromba
    private val rotaries = listOf(
        fx("rot-organ", "Organo · Leslie classico", Block.ROTARY,
            Param.ROTARY_SPEED to 0f, Param.ROTARY_DRIVE to 0.3f, Param.ROTARY_BALANCE to 0.5f),
        fx("rot-organ-dirty", "Organo · ampli spinto (rock)", Block.ROTARY,
            Param.ROTARY_SPEED to 0f, Param.ROTARY_DRIVE to 0.75f, Param.ROTARY_BALANCE to 0.55f, Param.ROTARY_VOLUME_DB to -1f),
        fx("rot-guitar-clean", "Chitarra · pulito e largo", Block.ROTARY,
            Param.ROTARY_SPEED to 0f, Param.ROTARY_DRIVE to 0.1f, Param.ROTARY_BALANCE to 0.6f),
        fx("rot-guitar-fast", "Chitarra · Fast con più tromba", Block.ROTARY,
            Param.ROTARY_SPEED to 2f, Param.ROTARY_DRIVE to 0.25f, Param.ROTARY_BALANCE to 0.7f),
        fx("rot-crunch", "Chitarra · crunch che gira", Block.ROTARY,
            Param.ROTARY_SPEED to 2f, Param.ROTARY_DRIVE to 0.55f, Param.ROTARY_BALANCE to 0.6f),
        fx("rot-horn", "Solo tromba · acuti che girano", Block.ROTARY,
            Param.ROTARY_SPEED to 0f, Param.ROTARY_DRIVE to 0.2f, Param.ROTARY_BALANCE to 1f),
        fx("rot-drum", "Solo tamburo · bassi che pulsano", Block.ROTARY,
            Param.ROTARY_SPEED to 2f, Param.ROTARY_DRIVE to 0.2f, Param.ROTARY_BALANCE to 0f),
        fx("rot-brake", "Brake · mobile fermo", Block.ROTARY,
            Param.ROTARY_SPEED to 1f, Param.ROTARY_DRIVE to 0.2f, Param.ROTARY_BALANCE to 0.5f),
    )

    // Pad (freeze) · PAD_MODE: 0 Latch, 1 Moment, 2 Auto · PAD_SPEED: Strati (Latch, 0 = sostituisce, 0,5 = −6 dB), velocità
    // (Moment), decadimento o attacco (Auto) · Dry −60 = niente pulito. Il congelato non è nel preset: solo il suono del Pad.
    // Effetto: chi non lo dice eredita il predefinito, −9 dB (7z21: con Dry 0 il picco alla pressione resta entro +3 dB).
    // Swell a −6 dB: l'attacco lento (0,5 s) entra quando la nota è già scesa; a −9 dB il pad non salirebbe più sopra la nota.
    // Strati a −9 dB (anche la seconda pressione, con lo strato di prima, resta entro +3 dB); Drone a −7,5 dB: il Tono scuro
    // abbassa il congelato, quindi regge 1,5 dB in più.
    // I due Auto a 0 dB: lì il congelato è la voce principale (senza pulito o col pulito a −6 dB), a −9 dB sparirebbe.
    private val pads = listOf(
        fx("pad-classic", "Sustain classico · Latch", Block.PAD,
            Param.PAD_MODE to 0f, Param.PAD_SPEED to 0f),
        fx("pad-layers", "Strati · accordi uno sull'altro", Block.PAD,
            Param.PAD_MODE to 0f, Param.PAD_SPEED to 0.5f, Param.PAD_EFFECT_DB to -9f, Param.PAD_CHARACTER to 0.25f),
        fx("pad-swell", "Swell · Moment lento", Block.PAD,
            Param.PAD_MODE to 1f, Param.PAD_SPEED to 0.7f, Param.PAD_EFFECT_DB to -6f, Param.PAD_CHARACTER to 0.2f),
        fx("pad-synth", "Synth · Auto senza pulito", Block.PAD,
            Param.PAD_MODE to 2f, Param.PAD_DRY_DB to -60f, Param.PAD_EFFECT_DB to 0f, Param.PAD_AUTO_ATTACK to 1f,
            Param.PAD_SPEED to 0.3f, Param.PAD_GLISS to 0.2f, Param.PAD_CHARACTER to 0.1f),
        fx("pad-portamento", "Portamento · note che scivolano", Block.PAD,
            Param.PAD_MODE to 2f, Param.PAD_DRY_DB to -6f, Param.PAD_EFFECT_DB to 0f, Param.PAD_SPEED to 0.6f, Param.PAD_GLISS to 0.5f),
        fx("pad-drone", "Drone diffuso · scuro e mosso", Block.PAD,
            Param.PAD_MODE to 0f, Param.PAD_SPEED to 0.7f, Param.PAD_EFFECT_DB to -7.5f, Param.PAD_CHARACTER to 0.8f, Param.PAD_TONE to 0.35f),
        fx("pad-memory", "Ultime note · memoria 2 s", Block.PAD,
            Param.PAD_MODE to 0f, Param.PAD_SPEED to 0f, Param.PAD_MEMORY to 1f, Param.PAD_CHARACTER to 0.3f),
    )

    private val all = delays + phasers + choruses + compressors + tremolos + reverbs + others + parametricEqs + pitches + wahs + rotaries + pads

    /** Tutti i preset di effetto di serie. I parametri non citati hanno il valore predefinito. */
    fun presets(): List<Preset> = all.map { f ->
        val d = Blocks.def(f.block)
        val params = LinkedHashMap<String, Any?>()
        for (id in d.params - d.onParam) params[id.toString()] = (f.values[id] ?: Param.DEFAULTS[id]).toDouble()
        Preset(f.id, PresetKind.EFFECT, f.name, f.block, linkedMapOf("params" to params))
    }

    /** Id dei preset di serie (per i test e per non reinstallare quelli già presenti). */
    val ids: List<String> get() = all.map { it.id }

    /**
     * Preset di serie cambiati da un aggiornamento: id → nome e valori di prima. Una copia installata e mai toccata
     * (stesso nome, stessi parametri di allora) prende nome e valori nuovi ([upgraded]); una modificata resta com'è.
     * 24/11: i cinque «POG · …» diventano «Poly · …», tarati sul motore nuovo a banco di filtri.
     */
    private class Previous(val name: String, val values: Map<Int, Float>, val params: List<Int>)

    private val pitchV1 = (Param.PITCH_ON + 1..Param.PITCH_SHIFT_MIX).toList()   // i parametri del Pitch di allora
    private val previous = mapOf(
        "fx-pit-pog-12" to Previous("POG · 12 corde (+1 ottava)", mapOf(
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 1f, Param.PITCH_P1 to 0.5f, Param.PITCH_DETUNE to 8f, Param.PITCH_FILTER to 0.8f), pitchV1),
        "fx-pit-pog-organ" to Previous("POG · organo (−1 +1 +2)", mapOf(
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 0.6f, Param.PITCH_M1 to 0.5f, Param.PITCH_P1 to 0.6f, Param.PITCH_P2 to 0.4f,
            Param.PITCH_ATTACK to 0.4f, Param.PITCH_FILTER to 0.5f), pitchV1),
        "fx-pit-pog-sub" to Previous("POG · sub basso (−1 −2)", mapOf(
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 0.8f, Param.PITCH_M1 to 0.8f, Param.PITCH_M2 to 0.5f, Param.PITCH_FILTER to 0.6f), pitchV1),
        "fx-pit-pog-shimmer" to Previous("POG · shimmer (+2 ottave)", mapOf(
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 0.9f, Param.PITCH_P1 to 0.3f, Param.PITCH_P2 to 0.6f, Param.PITCH_DETUNE to 10f,
            Param.PITCH_ATTACK to 0.6f, Param.PITCH_FILTER to 0.4f), pitchV1),
        "fx-pit-pog-full" to Previous("POG · completo (±2 ottave)", mapOf(
            Param.PITCH_MODE to 0f, Param.PITCH_DRY to 0.7f, Param.PITCH_M1 to 0.5f, Param.PITCH_M2 to 0.4f, Param.PITCH_P1 to 0.5f,
            Param.PITCH_P2 to 0.4f, Param.PITCH_FILTER to 0.7f), pitchV1),
    )

    /** Id dei preset di serie che un aggiornamento può rinnovare. */
    val upgradableIds: Set<String> get() = previous.keys

    /** La versione nuova di [stored], se è la copia intatta di un preset di serie cambiato; altrimenti null. */
    fun upgraded(stored: Preset): Preset? {
        val old = previous[stored.id] ?: return null
        if (stored.kind != PresetKind.EFFECT || stored.name != old.name) return null
        val params = stored.data["params"] as? Map<*, *> ?: return null
        if (params.keys.map { it.toString() }.toSet() != old.params.map { it.toString() }.toSet()) return null
        for (id in old.params) {
            val have = (params[id.toString()] as? Number)?.toDouble() ?: return null
            if (kotlin.math.abs(have - (old.values[id] ?: Param.DEFAULTS[id]).toDouble()) > 1e-6) return null
        }
        return presets().firstOrNull { it.id == stored.id }
    }
}
