package org.nama2.android

import android.media.AudioManager

/** Dispositivo audio semplificato per l'interfaccia. id = 0 significa "predefinito di sistema". */
data class AudioDev(
    val id: Int,
    val name: String,
    val isUsb: Boolean,
    val sampleRates: List<Int>,     // vuota = qualsiasi frequenza
    val channelCounts: List<Int>,   // vuota = qualsiasi numero di canali
    val type: Int = 0,              // AudioDeviceInfo.TYPE_* (0 = sconosciuto / predefinito di sistema)
) {
    val maxChannels: Int get() = channelCounts.maxOrNull() ?: 2
}

/**
 * Tipi di dispositivo audio di Android (valori di AudioDeviceInfo.TYPE_*, scritti qui per poter provare le regole su PC).
 * Prima l'elenco era chiuso (solo i tipi noti): una scheda USB che Android presenta come «dock» (uscita dichiarata come
 * digitale esterna, Android 13+) o un tipo nuovo non comparivano affatto. Ora si escludono solo i tipi che non servono mai.
 */
object DeviceTypes {
    const val BUILTIN_EARPIECE = 1
    const val BUILTIN_SPEAKER = 2
    const val WIRED_HEADSET = 3
    const val WIRED_HEADPHONES = 4
    const val LINE_ANALOG = 5
    const val LINE_DIGITAL = 6
    const val BLUETOOTH_SCO = 7
    const val BLUETOOTH_A2DP = 8
    const val HDMI = 9
    const val HDMI_ARC = 10
    const val USB_DEVICE = 11
    const val USB_ACCESSORY = 12
    const val DOCK = 13
    const val FM = 14
    const val BUILTIN_MIC = 15
    const val FM_TUNER = 16
    const val TV_TUNER = 17
    const val TELEPHONY = 18
    const val AUX_LINE = 19
    const val IP = 20
    const val BUS = 21
    const val USB_HEADSET = 22
    const val HEARING_AID = 23
    const val BUILTIN_SPEAKER_SAFE = 24
    const val REMOTE_SUBMIX = 25
    const val BLE_HEADSET = 26
    const val BLE_SPEAKER = 27
    const val ECHO_REFERENCE = 28
    const val HDMI_EARC = 29
    const val BLE_BROADCAST = 30
    const val DOCK_ANALOG = 31

    /** Schede USB. DOCK = dock digitale: Android chiama così una scheda USB con l'uscita dichiarata «digitale esterna». */
    val USB = setOf(USB_DEVICE, USB_HEADSET, USB_ACCESSORY, DOCK)

    /** Mai utili per suonare: telefonia, auricolare, instradamenti interni, sintonizzatori, voce Bluetooth. */
    private val NEVER = setOf(
        BUILTIN_EARPIECE, TELEPHONY, REMOTE_SUBMIX, ECHO_REFERENCE, FM, FM_TUNER, TV_TUNER, BUILTIN_SPEAKER_SAFE,
        BUS, IP, BLUETOOTH_SCO, HEARING_AID, BLE_BROADCAST,
    )

    /** Uscite con 100-300 ms di latenza: si possono scegliere, ma in fondo all'elenco e con l'avviso. */
    val HIGH_LATENCY = setOf(BLUETOOTH_A2DP, BLE_HEADSET, BLE_SPEAKER, HDMI, HDMI_ARC, HDMI_EARC)

    /** Come ingresso: niente microfoni Bluetooth (voce, latenza alta) né HDMI. */
    private val NOT_INPUT = setOf(BLE_HEADSET, BLE_SPEAKER, BLUETOOTH_A2DP, HDMI, HDMI_ARC, HDMI_EARC)

    fun usable(type: Int, input: Boolean): Boolean = type !in NEVER && !(input && type in NOT_INPUT)

    /** Ordine nell'elenco: schede USB, poi cavo/linea/dock, poi il telefono, poi quelle ad alta latenza. */
    fun rank(type: Int): Int = when (type) {
        in USB -> 0
        WIRED_HEADSET, WIRED_HEADPHONES, LINE_ANALOG, LINE_DIGITAL, AUX_LINE, DOCK_ANALOG -> 1
        BUILTIN_MIC, BUILTIN_SPEAKER -> 2
        in HIGH_LATENCY -> 4
        else -> 3
    }
}

object AudioDevices {
    /** «Nessuno»: ingresso scartato. Non è un dispositivo: id fuori dalla numerazione di Android. */
    const val NONE_ID = -7
    val NONE: AudioDev get() = AudioDev(NONE_ID, T.s(R.string.input_none), false, emptyList(), emptyList())
    val SYSTEM_DEFAULT: AudioDev get() = AudioDev(0, T.s(R.string.system_default), false, emptyList(), emptyList())

    fun list(am: AudioManager, inputs: Boolean): List<AudioDev> {
        val flag = if (inputs) AudioManager.GET_DEVICES_INPUTS else AudioManager.GET_DEVICES_OUTPUTS
        val devices = am.getDevices(flag)
            .filter { DeviceTypes.usable(it.type, inputs) }
            .map { d ->
                val label = buildString {
                    append(d.productName?.toString()?.takeIf { it.isNotBlank() } ?: typeName(d.type))
                    append(" · ").append(typeName(d.type))
                }
                AudioDev(d.id, label, d.type in DeviceTypes.USB, d.sampleRates.toList(), d.channelCounts.toList(), d.type)
            }
            .sortedBy { DeviceTypes.rank(it.type) } // stabile: a parità di tipo resta l'ordine di Android
        return listOf(SYSTEM_DEFAULT) + uniqueNames(devices)
    }

    /**
     * Nomi distinti: alcuni telefoni elencano due «Microfono interno» uguali (es. Galaxy Tab, rapporto dell'1/11) e la
     * scelta, salvata per nome, finiva sempre sul primo. Il primo resta com'è (le scelte salvate valgono ancora), gli
     * altri prendono « 2», « 3»…
     */
    fun uniqueNames(devices: List<AudioDev>): List<AudioDev> {
        val seen = HashMap<String, Int>()
        return devices.map { d ->
            val n = (seen[d.name] ?: 0) + 1
            seen[d.name] = n
            if (n == 1) d else d.copy(name = "${d.name} $n")
        }
    }

    /** Canali fra cui scegliere quello della chitarra (IN1…IN8). */
    fun selectableChannels(dev: AudioDev): Int = dev.maxChannels.coerceIn(1, 8)

    /**
     * Canali da chiedere alla scheda perché ci sia il canale [channel] (0 = IN1). IN1/IN2: 2 (1 se la scheda è mono), come
     * prima. Oltre (chitarra su IN3, IN4… di una scheda multicanale): il più piccolo numero di canali elencato dalla scheda
     * che lo comprende, altrimenti channel + 1; massimo 8. Se la scheda li rifiuta il motore ripiega su 2 e poi 1.
     */
    fun channelsToOpen(dev: AudioDev, channel: Int): Int {
        val max = selectableChannels(dev)
        if (channel < 2) return if (max >= 2) 2 else 1
        val need = (channel + 1).coerceAtMost(8)
        return dev.channelCounts.filter { it in need..8 }.minOrNull() ?: need
    }

    /**
     * Preferisce 48 kHz (frequenza dei modelli NAM) se il dispositivo la supporta. [preferred] (0 = automatico) è la scelta
     * dell'utente: serve quando la scheda elenca 44,1 e 48 kHz ma gira davvero a una sola (es. registratori in modalità USB).
     */
    fun chooseSampleRate(am: AudioManager, input: AudioDev, output: AudioDev, preferred: Int = 0): Int =
        pickRate(am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000, input, output, preferred)

    /** Parte pura di [chooseSampleRate] (provata su PC). */
    fun pickRate(native: Int, input: AudioDev, output: AudioDev, preferred: Int = 0): Int {
        fun ok(rate: Int) = (output.sampleRates.isEmpty() || rate in output.sampleRates) &&
            (input.sampleRates.isEmpty() || rate in input.sampleRates)
        // Ultima scelta: fra le frequenze elencate, la più vicina a 48 kHz (una scheda solo 96/192 kHz farebbe girare i
        // modelli a 2-4 volte la CPU e con il timbro spostato: meglio la più bassa possibile).
        val listed = (output.sampleRates.ifEmpty { input.sampleRates }).filter { ok(it) }
        return when {
            preferred > 0 && ok(preferred) -> preferred
            ok(48000) -> 48000
            ok(native) -> native
            ok(44100) -> 44100
            listed.isNotEmpty() -> listed.minBy { kotlin.math.abs(it - 48000) }
            output.sampleRates.isNotEmpty() -> output.sampleRates.minBy { kotlin.math.abs(it - 48000) }
            else -> native
        }
    }

    fun typeName(type: Int): String = when (type) {
        DeviceTypes.USB_DEVICE -> "USB"
        DeviceTypes.USB_HEADSET -> "USB headset"
        DeviceTypes.USB_ACCESSORY -> "USB accessory"
        DeviceTypes.DOCK -> "USB dock"
        DeviceTypes.BUILTIN_MIC -> T.s(R.string.built_in_microphone)
        DeviceTypes.BUILTIN_SPEAKER -> T.s(R.string.speaker)
        DeviceTypes.WIRED_HEADSET -> T.s(R.string.headset_with_microphone)
        DeviceTypes.WIRED_HEADPHONES -> T.s(R.string.headphones)
        DeviceTypes.LINE_ANALOG -> T.s(R.string.analog_line)
        DeviceTypes.LINE_DIGITAL -> T.s(R.string.digital_line)
        DeviceTypes.AUX_LINE -> T.s(R.string.analog_line)
        DeviceTypes.DOCK_ANALOG -> T.s(R.string.analog_line)
        DeviceTypes.BLUETOOTH_A2DP -> T.s(R.string.bluetooth_high_latency)
        DeviceTypes.BLE_HEADSET, DeviceTypes.BLE_SPEAKER -> T.s(R.string.bluetooth_high_latency)
        DeviceTypes.HDMI, DeviceTypes.HDMI_ARC, DeviceTypes.HDMI_EARC -> T.s(R.string.hdmi_high_latency)
        else -> T.s(R.string.type_0, type)
    }
}
