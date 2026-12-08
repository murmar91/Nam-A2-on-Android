package org.nama2.android

import org.nama2.android.rig.GateCalibration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GateCalibrationTest {
    private fun lin(db: Float) = Math.pow(10.0, db / 20.0).toFloat()

    @Test fun rumoreA80PortaLaSogliaA75() {
        assertEquals(-75f, GateCalibration.threshold(lin(-80f)), 0f)
    }

    @Test fun limitiDellaManopola() {
        assertEquals(-90f, GateCalibration.threshold(0f), 0f)          // silenzio assoluto
        assertEquals(-90f, GateCalibration.threshold(lin(-100f)), 0f)
        assertEquals(-20f, GateCalibration.threshold(lin(-10f)), 0f)
    }

    @Test fun arrotondaAlDecibel() {
        assertEquals(-73f, GateCalibration.threshold(lin(-77.6f)), 0f)
    }

    @Test fun suonareNonERumore() {
        assertTrue(GateCalibration.isNoise(lin(-60f)))
        assertFalse(GateCalibration.isNoise(lin(-30f)))
    }
}
