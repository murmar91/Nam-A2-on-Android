package org.nama2.android.audio

import org.junit.Assert.assertEquals
import org.junit.Test

/** Ingresso muto: cosa dire all'utente (Xiaomi + EVO8 con solo zeri, chitarra sull'altro canale, scheda che non trasmette). */
class InputCheckTest {
    private fun peaks(vararg p: Float) = p

    @Test
    fun primaDellAssestamentoNonSiGiudica() {
        assertEquals(InputProblem.NONE, InputCheck.diagnose(2000, 5000f, 0f, true, peaks(0f, 0f), 0).problem)
    }

    @Test
    fun ingressoNormale() {
        assertEquals(InputProblem.NONE, InputCheck.diagnose(10_000, 0f, 100f, false, peaks(0.2f, 0f), 0).problem)
        // rumore di fondo (mai zero digitale): non è un problema dell'ingresso
        assertEquals(InputProblem.NONE, InputCheck.diagnose(10_000, 2f, 100f, false, peaks(0.0004f, 0f), 0).problem)
    }

    @Test
    fun nessunDato() {
        assertEquals(InputProblem.NO_DATA, InputCheck.diagnose(10_000, 0f, 3f, false, peaks(0f), 0).problem)
    }

    @Test
    fun silenziatoDaAndroid() {
        assertEquals(InputProblem.SILENCED_BY_SYSTEM, InputCheck.diagnose(10_000, 8000f, 100f, true, peaks(0f, 0f), 0).problem)
    }

    @Test
    fun chitarraSullAltroCanale() {
        val d = InputCheck.diagnose(10_000, 8000f, 100f, false, peaks(0f, 0.001f, 0.3f, 0.02f), 0)
        assertEquals(InputProblem.OTHER_CHANNEL, d.problem)
        assertEquals(2, d.channel) // il più forte
    }

    @Test
    fun soloZeriOvunque() {
        assertEquals(InputProblem.ALL_ZERO, InputCheck.diagnose(10_000, 8000f, 100f, false, peaks(0f, 0.0001f), 0).problem)
    }
}
