package org.nama2.android

import org.nama2.android.rig.MattfigPack
import org.nama2.android.rig.PresetKind
import org.nama2.android.tone.LibCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MattfigPackTest {
    private val json = """{"version":1,
      "profiles":[{"path":"HW/HW C50 MG 412 - mattfig.nam","folder":"HW","name":"HW C50 MG 412 - mattfig.nam","categories":["guitar","mattfig"]},
                  {"path":"OR120/OR120 Bass LG 810 - mattfig.nam","folder":"OR120","name":"OR120 Bass LG 810 - mattfig.nam","categories":["bass","mattfig"]}],
      "presets":[{"id":"mattfig-01","name":"Pink Floyd","model":"HW/HW C50 MG 412 - mattfig.nam","order":[0,15,2],"params":{"4":1.0,"75":0.0}}]}"""

    @Test fun leggeProfiliETag() {
        val i = MattfigPack.parse(json)!!
        assertEquals(2, i.profiles.size)
        assertEquals(setOf(LibCategory.GUITAR, LibCategory.MATTFIG), i.profiles[0].categories)
        assertEquals(setOf(LibCategory.BASS, LibCategory.MATTFIG), i.profiles[1].categories)
        assertEquals("f:HW/HW C50 MG 412 - mattfig.nam", i.profiles[0].key)
    }

    @Test fun presetGlobaleConIlProfiloNelloSlot1() {
        val i = MattfigPack.parse(json)!!
        val p = MattfigPack.toPreset(i.presets[0], "file:///x.nam", "x.nam")
        assertEquals(PresetKind.GLOBAL, p.kind)
        assertEquals("mattfig-01", p.id)
        assertEquals("p:mattfig-01", i.presets[0].key)
        @Suppress("UNCHECKED_CAST")
        val m = (p.data["models"] as List<Map<String, Any?>>)[0]
        assertEquals(0, m["slot"])
        assertEquals("file:///x.nam", m["uri"])
        assertTrue(p.data.containsKey("params"))
    }

    @Test fun testoNonValidoNonInstallaNulla() {
        assertNull(MattfigPack.parse("non json"))
        assertNull(MattfigPack.parse("""{"presets":[]}"""))
    }
}
