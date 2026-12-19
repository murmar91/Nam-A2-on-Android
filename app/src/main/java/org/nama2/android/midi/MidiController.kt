package org.nama2.android.midi

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.nama2.android.R
import org.nama2.android.T
import org.nama2.android.audio.UsbMidiSink
import org.nama2.android.diag.AppLog
import org.nama2.android.diag.BlackBox
import org.nama2.android.rig.HoldMode
import java.util.Locale

/** Un controller in uso. [address] solo per i Bluetooth. */
data class ActiveMidi(val name: String, val kind: Kind, val address: String? = null) {
    enum class Kind { USB, BLUETOOTH, VIRTUAL }
}

/**
 * Controller MIDI: pedaliere Bluetooth LE (BLE-MIDI) e USB.
 *  * USB e dispositivi già aperti in Android (anche un Bluetooth aperto da un'altra app): aperti automaticamente.
 *  * Ricerca Bluetooth LE **senza filtro**: il servizio MIDI si controlla nei risultati. Con il filtro sul servizio una
 *    pedaliera che non lo mette nell'annuncio non compariva mai. In cima all'elenco vanno anche i dispositivi associati
 *    al telefono e quelli già collegati, che di solito non si annunciano.
 *  * Collegamento in due passi. Un client GATT nostro collega il dispositivo e controlla che abbia il servizio BLE-MIDI,
 *    poi MidiManager.openBluetoothDevice lo apre come dispositivo MIDI. Da solo openBluetoothDevice risponde subito,
 *    anche a dispositivo spento o senza MIDI: «collegato» non voleva dire niente.
 *  * L'ultimo controller usato si ricollega da solo (all'avvio, dopo una perdita, alla riaccensione del Bluetooth) con un
 *    collegamento GATT in attesa (autoConnect): niente ricerche ripetute e niente messaggi finché non torna.
 * Ricerca, GATT e MidiManager rispondono sul main thread. I messaggi MIDI arrivano su un thread di sistema, vengono
 * decodificati lì e passati al main thread. Ricerca e collegamenti finiscono nel registro dell'app (rapporto di diagnosi).
 */
class MidiController(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val target: MidiTarget,
    private val onMessage: (String) -> Unit,
) : UsbMidiSink {
    val mapper = MidiMapper(target)
    /**
     * Tasti della vista Performance (2/12): assegnazioni a parte, quelle della modalità in uso ([PerformanceSetup.mappings]).
     * Con la Performance aperta valgono solo queste; un Program Change non assegnato lì non sceglie niente.
     */
    val perfMapper = MidiMapper(target).apply { programChangeEnabled = false }
    /** Tasti della Performance che mandano il rilascio: gli altri (Program Change, levette) si illuminano per un attimo. */
    private var perfReleaseKeys: Set<MidiTrigger> = emptySet()
    private val main = Handler(Looper.getMainLooper())
    private val manager: MidiManager? =
        if (context.packageManager.hasSystemFeature("android.software.midi")) context.getSystemService(Context.MIDI_SERVICE) as? MidiManager else null

    /** [usb]: nome USB della scheda di un dispositivo USB ([UsbDevice.getDeviceName]), per riconoscerne la presa (§7z50). */
    private class Conn(val name: String, val kind: ActiveMidi.Kind, val device: MidiDevice, val port: MidiOutputPort, val usb: String?) {
        val bluetooth: Boolean get() = kind == ActiveMidi.Kind.BLUETOOTH
    }
    /** Chiave: "id:<id MIDI>" per USB e virtuali, "bt:<indirizzo>" per i Bluetooth (uno solo per dispositivo). */
    private val conns = LinkedHashMap<String, Conn>()
    /**
     * Prese MIDI delle schede col driver USB dell'app, lette fuori da Android (§7z50, [usbMidiOpened]): nome → nome USB della
     * scheda. Solo main thread.
     */
    private val driverPorts = LinkedHashMap<String, String>()
    /** Bluetooth che stiamo aprendo noi con openBluetoothDevice: il loro onDeviceAdded non va aperto una seconda volta. */
    private val opening = HashSet<String>()

    /** Nomi dei controller collegati. */
    var connected by mutableStateOf<List<String>>(emptyList()); private set
    /** Controller collegati (USB, Bluetooth, virtuali), nell'ordine di collegamento. */
    var active by mutableStateOf<List<ActiveMidi>>(emptyList()); private set
    /** Indirizzi dei controller Bluetooth collegati. */
    var connectedBt by mutableStateOf<Set<String>>(emptySet()); private set
    /** Elenco della pagina MIDI (vedi [BleMidiLogic.sorted]). */
    var found by mutableStateOf<List<BleMidiDevice>>(emptyList()); private set
    /**
     * Elenco dei dispositivi aperto (freccia nella pagina MIDI); chiuso resta visibile solo il controller in uso.
     * Si apre con una ricerca e si chiude quando riesce il collegamento scelto dall'elenco.
     */
    var listOpen by mutableStateOf(false)
    var scanning by mutableStateOf(false); private set
    /** Ricerca finita senza nessun dispositivo che annunci il MIDI. */
    var scanFoundNoMidi by mutableStateOf(false); private set
    /** Dispositivo che l'utente sta collegando e passo: 0 collegamento, 1 verifica e apertura del MIDI. */
    var connecting by mutableStateOf<String?>(null); private set
    var connectingStep by mutableStateOf(0); private set
    /** Ultimo controller Bluetooth in attesa di tornare (spento o lontano): si collega da solo. */
    var waitingFor by mutableStateOf<String?>(null); private set
    var lastEvent by mutableStateOf<String?>(null); private set
    /** Che cosa ha fatto [lastEvent]. */
    var lastOutcome by mutableStateOf<MidiOutcome?>(null); private set
    var mappings by mutableStateOf<List<MidiMapping>>(emptyList()); private set
    var learning by mutableStateOf<MidiMapper.Learn?>(null); private set
    var learnHeard by mutableStateOf<String?>(null); private set
    var programChange by mutableStateOf(true); private set
    /** Soglia della pressione lunga (ms), vedi [MidiMapper.holdMs]. */
    var holdMs by mutableStateOf(MidiMapper.HOLD_DEFAULT_MS); private set
    /** Ultimo controller Bluetooth usato (ricollegato all'avvio). */
    var savedBle by mutableStateOf<BleMidiDevice?>(null); private set
    /** La vista Performance è aperta (anche con l'accordatore aperto da lì): i tasti usano [perfMapper]. */
    var performance by mutableStateOf(false); private set
    /** Configurazione della pedaliera in corso: i messaggi riconoscono i tasti e non fanno niente. */
    var pedalScan by mutableStateOf<PedalScan?>(null); private set

    // ------------------------------------------------------------------ loop station (§7z43)
    /**
     * Lo switch di REC/PLAY se la loop station è aperta (null = chiusa o nessuno switch): i suoi messaggi vanno solo alla
     * loop station, prima di qualsiasi assegnazione (generale o della Performance). Lo imposta l'attività.
     */
    var loopRecSwitch: () -> PedalKey? = { null }
    private val loopRouter = org.nama2.android.loop.LoopSwitchRouter()
    /** Lo switch di STOP se la loop station è aperta (§7z47), come [loopRecSwitch]. */
    var loopStopSwitch: () -> PedalKey? = { null }
    private val loopStopRouter = org.nama2.android.loop.LoopSwitchRouter()
    /** «Impara» dello switch di REC/PLAY in corso: il prossimo tasto premuto, col suo rilascio se lo manda. */
    var switchCapture by mutableStateOf(false); private set
    private var captureScan: PedalScan? = null
    private var captureDone: ((PedalKey) -> Unit)? = null
    /** Cambia a ogni messaggio della configurazione (per ricomporre l'elenco dei tasti). */
    var pedalScanVersion by mutableIntStateOf(0); private set
    /** Tasti della Performance premuti adesso, per illuminarli. */
    var perfDown by mutableStateOf<Set<MidiTrigger>>(emptySet()); private set
    /** Tasto della modalità tenuto premuto da (uptimeMillis), per la barra dei 3 s; null = no. */
    var modeHoldStart by mutableStateOf<Long?>(null); private set
    /** Tasto con la molto lunga tenuto premuto e da quando (uptimeMillis), per la sua barra; null = no. */
    var veryLongHold by mutableStateOf<Pair<MidiTrigger, Long>?>(null); private set
    /** Tap tempo a tasto acceso nella Performance: il tasto che batte il tempo; null = spento. */
    var perfTapKey by mutableStateOf<MidiTrigger?>(null); private set

    val available: Boolean get() = manager != null

    init {
        mapper.loadJson(prefs.getString(KEY_MAP, null))
        mapper.onLearned = { m ->
            learnHeard = null
            AppLog.log("MIDI: assegnato ${m.trigger.label()} → ${actionForLog(m)} (${m.mode.key})")
            onMessage(T.s(R.string.assigned_0, m.trigger.label()))
            persist()
        }
        programChange = mapper.programChangeEnabled
        val addr = prefs.getString(KEY_BT_ADDR, null)
        if (addr != null) savedBle = BleMidiDevice(prefs.getString(KEY_BT_NAME, null) ?: addr, addr)
        refresh()
    }

    // ------------------------------------------------------------------ ciclo di vita

    private val deviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(device: MidiDeviceInfo) = openIfController(device)
        override fun onDeviceRemoved(device: MidiDeviceInfo) {
            val lost = conns.entries.filter { it.value.device.info.id == device.id }.map { it.key }
            lost.forEach { k ->
                conns.remove(k)?.let { c ->
                    closeConn(c)
                    AppLog.log("MIDI: scollegato ${c.name}" + if (c.bluetooth) " (Bluetooth)" else "")
                }
            }
            updateConnected()
            // un tasto «PAD freeze» tenuto giù al momento dello scollegamento vale come rilasciato
            if (lost.isNotEmpty()) onMain { val now = SystemClock.uptimeMillis(); mapper.releaseAll(now); perfMapper.releaseAll(now) }
            // un tasto dell'hold del delay tenuto premuto mentre il controller spariva vale come rilasciato
            if (lost.isNotEmpty()) { val now = SystemClock.uptimeMillis(); mapper.releaseHeld(now); perfMapper.releaseHeld(now) }
            // l'ultimo controller Bluetooth si è spento o è fuori portata: si aspetta che torni
            val addr = lost.firstOrNull { it.startsWith(BT) }?.removePrefix(BT) ?: return
            val s = savedBle?.takeIf { it.address == addr } ?: return
            onMessage(T.s(R.string.ble_lost_0, s.name))
            rewatchDelay = REWATCH_MIN_MS
            main.removeCallbacks(rewatch)
            main.postDelayed(rewatch, 1500) // il tempo che Android chiuda il vecchio collegamento
        }
    }

    private var started = false
    /** Bluetooth usabile (permessi concessi): ricollegamento automatico e ascolto di acceso/spento. */
    private var bluetoothOn = false
    private var receiverOn = false

    /** Accensione e spegnimento del Bluetooth: un collegamento in attesa muore con il Bluetooth, si riparte quando torna. */
    private val btStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    if (state == BluetoothAdapter.STATE_TURNING_OFF) AppLog.log("Bluetooth: in spegnimento")
                    stopScan()
                    link?.cancel("Bluetooth spento")
                    main.removeCallbacks(rewatch)
                }
                BluetoothAdapter.STATE_ON -> {
                    AppLog.log("Bluetooth: acceso")
                    if (bluetoothOn && savedBle != null) {
                        rewatchDelay = REWATCH_MIN_MS
                        main.removeCallbacks(rewatch)
                        main.postDelayed(rewatch, 1000)
                    }
                }
            }
        }
    }

    /** Apre i controller già collegati e ricollega l'ultimo Bluetooth (se c'è il permesso). */
    @Suppress("DEPRECATION")
    fun start(canUseBluetooth: Boolean) {
        val m = manager ?: return
        if (!started) {
            started = true
            m.registerDeviceCallback(deviceCallback, main)
            for (info in m.devices) openIfController(info)
        }
        if (!canUseBluetooth) return
        bluetoothOn = true
        if (!receiverOn) {
            val f = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
            receiverOn = runCatching {
                if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(btStateReceiver, f, Context.RECEIVER_NOT_EXPORTED)
                else context.registerReceiver(btStateReceiver, f)
            }.isSuccess
        }
        savedBle?.let { watch(it) }
    }

    fun stop() {
        stopScan()
        main.removeCallbacks(rewatch)
        link?.cancel("app chiusa")
        probes.toList().forEach { closeGatt(it) }
        probes.clear()
        if (receiverOn) { runCatching { context.unregisterReceiver(btStateReceiver) }; receiverOn = false }
        bluetoothOn = false
        if (started) runCatching { manager?.unregisterDeviceCallback(deviceCallback) }
        started = false
        conns.values.forEach { closeConn(it) }
        conns.clear()
        driverPorts.clear()
        opening.clear()
        updateConnected()
    }

    private fun openIfController(info: MidiDeviceInfo) {
        if (info.outputPortCount == 0) return            // non invia nulla: non è un controller
        val m = manager ?: return
        val bt = info.type == MidiDeviceInfo.TYPE_BLUETOOTH
        val key = if (bt) {
            // di solito l'abbiamo aperto noi (già collegato o in apertura); se no l'ha aperto un'altra app e lo usiamo anche noi
            val addr = bluetoothAddress(info) ?: return
            if (addr in opening) return
            BT + addr
        } else "id:${info.id}"
        if (conns.containsKey(key)) return
        val name = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME)
            ?: info.properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT) ?: T.s(R.string.midi_controller)
        // Un dispositivo può sparire fra l'avviso e l'apertura (scheda USB che si stacca e si riattacca in un secondo):
        // openDevice allora lancia un'eccezione («device does not exist»), non passa null al callback. Senza questa guardia
        // l'app si chiudeva (19/12, §7z49); il prossimo onDeviceAdded lo riapre.
        runCatching {
            m.openDevice(info, { device ->
                if (device == null) { AppLog.log("MIDI: $name non aperto da Android"); return@openDevice }
                if (conns.containsKey(key)) { runCatching { device.close() }; return@openDevice } // aperto nel frattempo da noi
                if (attach(key, name, bluetooth = bt, device) && bt) {
                    AppLog.log("Bluetooth MIDI: «$name» era già aperto da un'altra app: lo usiamo anche noi")
                    val addr = key.removePrefix(BT)
                    link?.takeIf { it.wait && it.address == addr }?.cancel("aperto da un'altra app")
                }
            }, main)
        }.onFailure { AppLog.log("MIDI: $name non apribile (${it.javaClass.simpleName}): già scollegato?") }
    }

    /** Indirizzo di un dispositivo MIDI Bluetooth (proprietà messa da Android). */
    @Suppress("DEPRECATION")
    private fun bluetoothAddress(info: MidiDeviceInfo): String? = runCatching {
        val p = info.properties
        val d: BluetoothDevice? =
            if (Build.VERSION.SDK_INT >= 33) p.getParcelable(MidiDeviceInfo.PROPERTY_BLUETOOTH_DEVICE, BluetoothDevice::class.java)
            else p.getParcelable<BluetoothDevice>(MidiDeviceInfo.PROPERTY_BLUETOOTH_DEVICE)
        d?.address
    }.getOrNull()

    /** Nome USB della scheda di un dispositivo MIDI USB (proprietà messa da Android). */
    @Suppress("DEPRECATION")
    private fun usbDeviceName(info: MidiDeviceInfo): String? = runCatching {
        val p = info.properties
        val d: UsbDevice? =
            if (Build.VERSION.SDK_INT >= 33) p.getParcelable(MidiDeviceInfo.PROPERTY_USB_DEVICE, UsbDevice::class.java)
            else p.getParcelable<UsbDevice>(MidiDeviceInfo.PROPERTY_USB_DEVICE)
        d?.deviceName
    }.getOrNull()

    /** Collega la porta d'uscita del dispositivo al decodificatore. false se la porta non si apre (il dispositivo viene chiuso). */
    private fun attach(key: String, name: String, bluetooth: Boolean, device: MidiDevice): Boolean {
        val port = runCatching { device.openOutputPort(0) }.getOrNull()
        if (port == null) {
            AppLog.log("MIDI: $name senza porta d'uscita apribile")
            runCatching { device.close() }
            return false
        }
        port.connect(Rx(name))
        conns.remove(key)?.let { closeConn(it) }
        val kind = when {
            bluetooth -> ActiveMidi.Kind.BLUETOOTH
            device.info.type == MidiDeviceInfo.TYPE_USB -> ActiveMidi.Kind.USB
            else -> ActiveMidi.Kind.VIRTUAL
        }
        conns[key] = Conn(name, kind, device, port, if (kind == ActiveMidi.Kind.USB) usbDeviceName(device.info) else null)
        updateConnected()
        AppLog.log("MIDI: collegato $name (${kindForLog(kind)})")
        onMessage(T.s(R.string.midi_connected_0, name))
        return true
    }

    private fun closeConn(c: Conn) {
        runCatching { c.port.close() }
        runCatching { c.device.close() }
        releaseHeld()
    }

    /** Un tasto tenuto non manderà più il rilascio: la sua pressione lunga non deve scattare da sola. */
    private fun releaseHeld() {
        val now = SystemClock.uptimeMillis()
        mapper.releaseAll(now)
        perfMapper.releaseAll(now)
        perfDown = emptySet()
        syncPerf()
    }

    private fun updateConnected() {
        // la porta di Android di una scheda presa dal driver è muta: al suo posto la presa letta dal driver (§7z50)
        val shown = conns.filterValues { it.usb == null || it.usb !in driverPorts.values }
        connected = shown.values.map { if (it.bluetooth) "${it.name} (Bluetooth)" else it.name } + driverPorts.keys
        active = shown.map { (k, c) -> ActiveMidi(c.name, c.kind, if (k.startsWith(BT)) k.removePrefix(BT) else null) } +
            driverPorts.keys.map { ActiveMidi(it, ActiveMidi.Kind.USB) }
        connectedBt = conns.keys.filter { it.startsWith(BT) }.map { it.removePrefix(BT) }.toSet()
    }

    // ------------------------------------------------------------------ presa MIDI della scheda col driver dell'app (§7z50)

    /**
     * Il driver USB dell'app ha aperto la presa MIDI della sua scheda (Android l'ha persa insieme all'audio): i messaggi
     * passano dallo stesso decodificatore delle porte di Android ([Rx]), con gli stessi registri e le stesse assegnazioni.
     */
    override fun usbMidiOpened(name: String, usbDevice: String): MidiReceiver {
        main.post {
            if (driverPorts.put(name, usbDevice) == null) {
                updateConnected()
                AppLog.log("MIDI: collegato $name (presa della scheda, driver dell'app)")
                onMessage(T.s(R.string.midi_connected_0, name))
            }
        }
        return Rx(name)
    }

    override fun usbMidiClosed(name: String) {
        main.post {
            if (driverPorts.remove(name) != null) {
                releaseHeld()
                updateConnected()
                AppLog.log("MIDI: scollegato $name (presa della scheda)")
            }
        }
    }

    private fun kindForLog(k: ActiveMidi.Kind) = when (k) {
        ActiveMidi.Kind.USB -> "USB"
        ActiveMidi.Kind.BLUETOOTH -> "Bluetooth"
        ActiveMidi.Kind.VIRTUAL -> "virtuale"
    }

    // ------------------------------------------------------------------ ricezione

    private inner class Rx(private val name: String) : MidiReceiver() {
        private val parser = MidiParser() // uno per porta: usato solo dal thread di questa porta
        private var heard = false        // letto e scritto solo sul main thread
        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            val events = ArrayList<MidiEvent>(2)
            parser.feed(msg, offset, count) { events.add(it) }
            // istante d'arrivo (orologio di System.nanoTime): la loop station misura i giri sugli eventi, non sul thread
            // principale. Il timestamp del sistema vale se è recente e non nel futuro
            val nowNs = System.nanoTime()
            val rx = if (timestamp in (nowNs - RX_TRUST_NS)..nowNs) timestamp else nowNs
            if (events.isNotEmpty()) main.post {
                if (!heard) {
                    heard = true
                    AppLog.log("MIDI: primo messaggio da $name: ${events.first().describe()}")
                }
                events.forEach { dispatch(it, name, rx) }
            }
        }
    }

    /**
     * Istante d'arrivo (System.nanoTime) del messaggio che si sta eseguendo, 0 fuori da un messaggio: le azioni che
     * misurano il tempo (loop station, §7z43) lo leggono durante l'azione.
     */
    var eventNanos: Long = 0L; private set

    private fun dispatch(e: MidiEvent, source: String, rxNanos: Long = 0L) {
        eventNanos = rxNanos
        try { dispatchNow(e, source) } finally { eventNanos = 0L }
    }

    private fun dispatchNow(e: MidiEvent, source: String) {
        val text = e.describe()
        val now = SystemClock.uptimeMillis()
        // «Impara» dello switch di REC/PLAY della loop station: il messaggio sceglie il tasto, non fa niente
        captureScan?.let { cs ->
            cs.feed(e, now)
            lastEvent = text
            lastOutcome = MidiOutcome.Learn
            noteRecent(source, text, MidiOutcome.Learn)
            val k = cs.keys.firstOrNull()
            if (k != null && (k.release || k.trigger.isProgram)) finishCapture()
            else if (k != null) main.postDelayed({ if (captureScan === cs) finishCapture() }, PedalScan.RELEASE_MS + 50)
            return
        }
        // loop station aperta: lo switch di REC/PLAY fa solo REC/PLAY (la sua funzione normale torna uscendo)
        loopRecSwitch()?.let { k ->
            val out = loopRouter.route(e, k, now)
            if (out != null) {
                when (out) {
                    is org.nama2.android.loop.LoopSwitchRouter.Out.Press -> target.loopRecPress(now, out.hasRelease)
                    org.nama2.android.loop.LoopSwitchRouter.Out.Release -> target.loopRecRelease(now)
                    org.nama2.android.loop.LoopSwitchRouter.Out.Ignored -> {}
                }
                val o = MidiOutcome.LoopSwitch(k.trigger)
                lastEvent = text
                lastOutcome = o
                noteRecent(source, text, o)
                return
            }
        }
        // e lo switch di STOP (§7z47) fa solo STOP
        loopStopSwitch()?.let { k ->
            val out = loopStopRouter.route(e, k, now)
            if (out != null) {
                when (out) {
                    is org.nama2.android.loop.LoopSwitchRouter.Out.Press -> target.loopStopPress(now, out.hasRelease)
                    org.nama2.android.loop.LoopSwitchRouter.Out.Release -> target.loopStopRelease(now)
                    org.nama2.android.loop.LoopSwitchRouter.Out.Ignored -> {}
                }
                val o = MidiOutcome.LoopSwitch(k.trigger, stop = true)
                lastEvent = text
                lastOutcome = o
                noteRecent(source, text, o)
                return
            }
        }
        // i tasti LOOP e del looper a 1 switch assegnati fuori dalla Performance valgono anche nella Performance: sono dedicati
        if (performance && pedalScan == null && mapper.learning == null &&
            mapper.mappings.any { (it.action == MidiActionKind.LOOP_STATION || it.action == MidiActionKind.LOOP_ONE) && it.trigger.matches(e) }) {
            val outcome = mapper.handle(e, now)
            lastEvent = text
            lastOutcome = outcome
            noteRecent(source, text, outcome)
            return
        }
        val sc = pedalScan
        if (sc != null) {
            // configurazione della pedaliera: il messaggio serve a riconoscere il tasto, non fa niente
            if (sc.feed(e, now)) pedalScanVersion++
            lastEvent = text
            lastOutcome = MidiOutcome.Learn
            noteRecent(source, text, MidiOutcome.Learn)
            return
        }
        // vista Performance aperta: i tasti fanno solo quello che mostra; altrimenti le assegnazioni generali
        val m = if (performance) perfMapper else mapper
        val wasLearning = mapper.learning
        val outcome = m.handle(e, now)
        lastEvent = text
        lastOutcome = outcome
        noteRecent(source, text, outcome)
        // tasto con la pressione lunga: alla soglia scatta la lunga, se intanto non è arrivato il rilascio; tasto della
        // modalità: ai 3 s cambia modalità; tasto con la molto lunga: alla sua soglia
        if (outcome is MidiOutcome.Held) {
            main.postDelayed({ tick(source) }, m.holdMs + 10)
            if (performance) {
                main.postDelayed({ tick(source) }, m.modeHoldMs + 10)
                main.postDelayed({ tick(source) }, m.veryLongAt + 10)
            }
        }
        if (performance) {
            notePerfKey(e)
            syncPerf()
        }
        if (wasLearning != null) {
            val l = mapper.learning
            val pending = mapper.pendingTrigger
            val conflict = mapper.learnConflict
            if (conflict != null && l != null) {
                learnHeard = T.s(if (l.action.ownsKey) R.string.midi_key_has_long_0 else R.string.midi_key_has_hold_0, conflict.label())
            } else if (pending != null) {
                // solo un valore basso (pedaliere che mandano «CC n = 0»): non c'è niente da rilasciare, si aspetta
                learnHeard = pending.label() + T.s(if (mapper.pendingLow) R.string.learn_key_wait else R.string.release_key)
                main.postDelayed({ tick(source) }, mapper.learnWaitMs + 30)
            } else if (l != null && l.action.continuous && e !is MidiEvent.Control) {
                learnHeard = T.s(R.string.midi_expr_needs_cc_0, text) // un Program Change o una nota non muovono una manopola
            } else if (l != null && l.needsRelease && e is MidiEvent.Program) {
                learnHeard = T.s(if (l.action.momentary) R.string.midi_momentary_no_release_0 else R.string.midi_hold_needs_release_0, text) // il Program Change non ha il rilascio
            }
            refresh()
        }
    }

    /** Timer della pressione lunga e dell'apprendimento: la lunga scattata va in «Ultimo messaggio» e nel rapporto. */
    private fun tick(source: String) {
        val wasLearning = mapper.learning != null
        val now = SystemClock.uptimeMillis()
        // tutti e due: ognuno ha solo le sue pressioni
        val general = mapper.tick(now)
        val o = perfMapper.tick(now) ?: general
        if (performance) syncPerf()
        if (o is MidiOutcome.Assigned) {
            val text = T.s(R.string.midi_key_held_0, o.mapping.trigger.label())
            lastEvent = text
            lastOutcome = o
            noteRecent(source, text, o)
        }
        if (wasLearning) {
            // pressione lunga da imparare su un tasto che non manda il rilascio (a levetta): l'ascolto continua
            mapper.learnNoRelease?.let { learnHeard = T.s(if (mapper.learning?.action?.momentary == true) R.string.midi_momentary_no_release_0 else R.string.midi_hold_no_release_0, it.label()) }
            refresh()
        }
    }

    /** Tasti premuti nella Performance, per illuminarli; quelli senza rilascio per un attimo. */
    private fun notePerfKey(e: MidiEvent) {
        val t: MidiTrigger
        val down: Boolean
        when (e) {
            is MidiEvent.Control -> { t = MidiTrigger(TriggerKind.CC, e.number, e.channel); down = e.value >= 64 }
            is MidiEvent.Note -> { t = MidiTrigger(TriggerKind.NOTE, e.note, e.channel); down = e.velocity > 0 }
            is MidiEvent.Program -> { t = MidiTrigger(TriggerKind.PROGRAM, e.program, e.channel); down = true }
        }
        if (t !in perfReleaseKeys) {
            perfDown = perfDown + t
            main.postDelayed({ perfDown = perfDown - t }, FLASH_MS)
            return
        }
        perfDown = if (down) perfDown + t else perfDown - t
    }

    // ------------------------------------------------------------------ loop station (§7z43)

    /**
     * La loop station si apre o si chiude: i tasti tenuti delle assegnazioni si rilasciano (lo switch di REC/PLAY non deve
     * lasciare acceso un momentaneo della sua funzione normale) e lo switch riparte da capo.
     */
    fun loopStationOpenChanged(open: Boolean) {
        val now = SystemClock.uptimeMillis()
        val m = if (performance) perfMapper else mapper
        if (open) { m.releaseAll(now); m.releaseHeld(now) }
        loopRouter.reset()
        loopStopRouter.reset()
        if (!open) cancelSwitchCapture()
    }

    /** «Impara» dello switch di REC/PLAY: il prossimo tasto premuto (con il suo rilascio, se lo manda) va a [onDone]. */
    fun startSwitchCapture(onDone: (PedalKey) -> Unit) {
        mapper.cancelLearn()
        captureScan = PedalScan()
        captureDone = onDone
        switchCapture = true
    }

    fun cancelSwitchCapture() {
        captureScan = null
        captureDone = null
        switchCapture = false
    }

    private fun finishCapture() {
        val k = captureScan?.result()?.firstOrNull()
        val done = captureDone
        cancelSwitchCapture()
        if (k != null) done?.invoke(k)
    }

    // ------------------------------------------------------------------ vista Performance

    /** Stato della Performance per lo schermo: barre del tasto della modalità e della molto lunga, tap tempo a tasto. */
    private fun syncPerf() {
        modeHoldStart = if (performance) perfMapper.modeKeyHeldSince() else null
        veryLongHold = if (performance) perfMapper.veryLongHeld() else null
        perfTapKey = if (performance) perfMapper.tapKey else null
    }

    /**
     * Entrando nella Performance (o uscendo) i tasti tenuti dell'altra parte si rilasciano: niente effetti rimasti accesi.
     * Non «setPerformance»: stessa firma JVM del setter privato di [performance].
     */
    fun setPerformanceView(on: Boolean) {
        if (on == performance) return
        val now = SystemClock.uptimeMillis()
        val leaving = if (on) mapper else perfMapper
        if (on) mapper.cancelLearn()
        leaving.releaseAll(now)
        leaving.releaseHeld(now)
        // uscendo a configurazione in corso la si annulla: altrimenti la pedaliera resterebbe muta anche fuori
        if (!on && pedalScan != null) { pedalScan = null; pedalScanVersion++ }
        performance = on
        perfDown = emptySet()
        syncPerf()
        AppLog.log("MIDI: vista Performance " + if (on) "aperta" else "chiusa")
        refresh()
    }

    /**
     * Assegnazioni della Performance (modalità in uso), da rifare a ogni modifica e a ogni cambio di modalità; [keys] = i tasti
     * della pedaliera, con o senza rilascio.
     */
    fun setPerformanceMappings(maps: List<MidiMapping>, modeHoldMs: Long, veryLongMs: Long, keys: List<PedalKey>) {
        // un tasto tenuto durante il cambio di modalità: il suo rilascio non troverà più l'assegnazione
        val now = SystemClock.uptimeMillis()
        perfMapper.releaseMomentary(now)
        perfMapper.releaseHeld(now)
        // una modifica (o una modalità scelta sullo schermo) chiude il tap tempo a tasto
        perfMapper.endTapMode()
        perfMapper.mappings.clear()
        perfMapper.mappings.addAll(maps)
        perfMapper.modeHoldMs = modeHoldMs
        perfMapper.veryLongMs = veryLongMs
        perfMapper.holdMs = mapper.holdMs
        perfMapper.pedalKeys.clear()
        keys.forEach { perfMapper.pedalKeys[it.trigger] = it.release }
        perfReleaseKeys = keys.filter { it.release }.map { it.trigger }.toSet()
        syncPerf()
    }

    /** Un riquadro della Performance toccato sullo schermo: la stessa azione del tasto (anche il tap tempo a tasto). */
    fun performTouch(m: MidiMapping) {
        perfMapper.perform(m, SystemClock.uptimeMillis())
        syncPerf()
    }

    /** Riquadro della Performance tenuto premuto sullo schermo per un «tenuto premuto»: pressione e rilascio. */
    fun touchOwn(m: MidiMapping, down: Boolean) = perfMapper.touchOwn(m, down, SystemClock.uptimeMillis())

    /** Tap tempo a tasto, riquadro toccato: quello del tasto batte il tempo, un altro lo chiude. */
    fun touchTapMode(t: MidiTrigger) {
        perfMapper.touchTap(t, SystemClock.uptimeMillis())
        syncPerf()
    }

    /** Tap tempo a tasto: «Esci» sullo schermo. */
    fun endTapMode() {
        perfMapper.endTapMode()
        syncPerf()
    }

    /** Configurazione della pedaliera: da qui i messaggi riconoscono i tasti (vedi [PedalScan]). */
    fun startPedalScan() {
        mapper.cancelLearn()
        pedalScan = PedalScan()
        pedalScanVersion++
        refresh()
    }

    /** Fine della configurazione: ciò che ha trovato (null se non era in corso). */
    fun stopPedalScan(): PedalScan? {
        val s = pedalScan
        pedalScan = null
        return s
    }

    /** Hold del delay finito da fuori: le pressioni in corso (generali e della Performance) non contano più. */
    fun resetHoldKeys() {
        mapper.resetHoldKeys()
        perfMapper.resetHoldKeys()
    }

    /** Ultimi messaggi ricevuti (ora, controller, messaggio, esito), per il rapporto. Scritti sul main thread. */
    private val recent = ArrayDeque<String>()

    private fun noteRecent(source: String, text: String, o: MidiOutcome) {
        val line = "%1\$tH:%1\$tM:%1\$tS.%1\$tL %2\$s: %3\$s → %4\$s".format(Locale.ROOT, System.currentTimeMillis(), source, text, outcomeForLog(o))
        noteInBox(text, o)
        synchronized(recent) {
            recent.addLast(line)
            while (recent.size > RECENT_MAX) recent.removeFirst()
        }
    }

    private var flowNotedAt = 0L

    /**
     * A motore acceso i messaggi restano anche nella scatola nera, e lì non solo gli ultimi. Un pedale d'espressione ne manda
     * decine al secondo: basta sapere che si muoveva, quindi uno al secondo (lo stesso per i messaggi che non fanno niente).
     */
    private fun noteInBox(text: String, o: MidiOutcome) {
        if (o == MidiOutcome.Unassigned || (o is MidiOutcome.Assigned && o.mapping.action.continuous)) {
            val now = SystemClock.elapsedRealtime()
            if (now - flowNotedAt < 1000) return
            flowNotedAt = now
        }
        BlackBox.note("midi $text → ${outcomeForLog(o)}")
    }

    private fun outcomeForLog(o: MidiOutcome): String = when (o) {
        MidiOutcome.Learn -> "MIDI learn"
        is MidiOutcome.Assigned -> actionForLog(o.mapping)
        is MidiOutcome.Held -> "in attesa: breve al rilascio o lunga a ${mapper.holdMs} ms"
        is MidiOutcome.NoShort -> "niente (solo pressione lunga)"
        is MidiOutcome.Cancelled -> "niente (annullato da un altro tasto)"
        is MidiOutcome.ModeAborted -> "niente (tasto della modalità rilasciato prima di ${perfMapper.modeHoldMs} ms)"
        is MidiOutcome.VeryLongAborted -> "niente (rilasciato fra la lunga e la molto lunga, ${perfMapper.veryLongAt} ms)"
        is MidiOutcome.TapEnded -> "fine del tap tempo a tasto"
        is MidiOutcome.Slot -> if (o.scene) "scena ${o.index + 1}" else "preset globale ${o.index + 1}"
        MidiOutcome.ProgramOff -> "niente (Program Change → preset spento)"
        MidiOutcome.Unassigned -> "niente (non assegnato)"
        is MidiOutcome.LoopSwitch -> if (o.stop) "loop station: STOP" else "loop station: REC/PLAY"
    }

    private fun actionForLog(m: MidiMapping): String = m.action.key + when (m.action) {
        MidiActionKind.TOGGLE_BLOCK, MidiActionKind.BLOCK_HOLD -> " blocco ${m.target}"
        MidiActionKind.EXPRESSION -> " parametro ${m.target}"
        MidiActionKind.SELECT_SLOT -> " ${m.target + 1}"
        MidiActionKind.DELAY_HOLD -> " ${m.holdMode.key}"
        else -> ""
    } + if (m.veryLong) " (molto lunga)" else if (m.hold) " (lunga)" else ""

    // ------------------------------------------------------------------ Bluetooth LE: ricerca

    private val btManager: BluetoothManager?
        get() = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private val adapter: BluetoothAdapter?
        get() = btManager?.adapter

    /** Avvistamenti della ricerca in corso (per indirizzo) e indirizzi senza nome né MIDI (contati, non mostrati). */
    private val seen = LinkedHashMap<String, BleMidiDevice>()
    private val unnamed = HashSet<String>()
    private var nextOrder = 0
    private var scanStartedAt = 0L
    private val throttle = BleMidiLogic.ScanThrottle()
    private var publishQueued = false
    private val publish = Runnable { publishQueued = false; found = BleMidiLogic.sorted(seen.values) }
    private val scanTimeout = Runnable { stopScan() }
    /** Riassunto dell'ultima ricerca, per il rapporto. */
    @Volatile private var lastScan: String? = null

    private fun put(d: BleMidiDevice) {
        val old = seen[d.address]
        seen[d.address] = BleMidiLogic.merge(old, if (old == null) d.copy(order = nextOrder++) else d)
    }

    /** L'elenco si aggiorna al più ogni 300 ms: una ricerca senza filtro riceve molti annunci al secondo. */
    private fun publishSoon() {
        if (publishQueued) return
        publishQueued = true
        main.postDelayed(publish, 300)
    }

    private fun publishNow() {
        main.removeCallbacks(publish)
        publishQueued = false
        found = BleMidiLogic.sorted(seen.values)
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = onMain { handleScan(result) }
        override fun onBatchScanResults(results: MutableList<ScanResult>) = onMain { results.forEach { handleScan(it) } }
        override fun onScanFailed(errorCode: Int) = onMain {
            if (!scanning) return@onMain
            scanning = false
            main.removeCallbacks(scanTimeout)
            lastScan = "non riuscita: ${BleMidiLogic.scanErrorText(errorCode)}"
            AppLog.log("Bluetooth MIDI: ricerca non riuscita: ${BleMidiLogic.scanErrorText(errorCode)}")
            onMessage(
                if (errorCode == ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED) T.s(R.string.ble_scan_failed_restart_0, errorCode)
                else T.s(R.string.bluetooth_scan_failed_error_0, errorCode)
            )
        }
    }

    private inline fun onMain(crossinline f: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) f() else main.post { f() }
    }

    @SuppressLint("MissingPermission")
    private fun handleScan(result: ScanResult) {
        if (!scanning) return
        val d = result.device ?: return
        val address = d.address ?: return
        val record = result.scanRecord
        val midi = record?.serviceUuids?.any { it.uuid == BleMidiLogic.MIDI_SERVICE } == true
        val name = record?.deviceName?.takeIf { it.isNotBlank() }
            ?: runCatching { d.name }.getOrNull()?.takeIf { it.isNotBlank() }
        val old = seen[address]
        if (old == null) {
            if (!midi && name == null) { if (unnamed.size < MAX_SEEN) unnamed.add(address); return }
            if (!midi && seen.size >= MAX_SEEN) return
        }
        put(BleMidiDevice(name ?: address, address, midi = midi, rssi = result.rssi))
        if (midi && old?.midi != true) {
            AppLog.log("Bluetooth MIDI: trovato " + BleMidiLogic.describeForLog(seen.getValue(address)))
            publishNow()
        } else publishSoon()
    }

    /** Da chiamare con i permessi Bluetooth concessi. */
    @SuppressLint("MissingPermission")
    fun startScan() {
        val a = adapter
        if (a == null) { onMessage(T.s(R.string.this_phone_has_no_bluetooth)); return }
        if (!a.isEnabled) { onMessage(T.s(R.string.turn_on_bluetooth_try_again)); return }
        val scanner = a.bluetoothLeScanner
        if (scanner == null) { onMessage(T.s(R.string.bluetooth_le_not_available)); return }
        if (scanning) return
        val now = SystemClock.elapsedRealtime()
        val wait = throttle.waitMs(now)
        if (wait > 0) {
            val s = (wait + 999) / 1000
            AppLog.log("Bluetooth MIDI: ricerca rimandata di $s s (troppe in 30 s: Android non darebbe risultati)")
            onMessage(T.s(R.string.ble_scan_wait_0, s))
            return
        }
        seen.clear()
        unnamed.clear()
        nextOrder = 0
        val known = knownDevices()
        known.forEach { put(it) }
        publishNow()
        scanFoundNoMidi = false
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        // Nessun filtro: il servizio MIDI si controlla in handleScan (vedi l'intestazione della classe).
        val res = runCatching { scanner.startScan(emptyList<ScanFilter>(), settings, scanCallback) }
        if (res.isFailure) {
            AppLog.log("Bluetooth MIDI: ricerca non avviata: ${res.exceptionOrNull()}")
            onMessage(T.s(R.string.bluetooth_permission_missing))
            return
        }
        throttle.record(now)
        scanning = true
        listOpen = true // i risultati si vedono mentre arrivano
        scanStartedAt = now
        AppLog.log("Bluetooth MIDI: ricerca avviata (senza filtro, ${SCAN_MS / 1000} s) · associati o collegati: " +
            known.joinToString(", ") { BleMidiLogic.describeForLog(it) }.ifEmpty { "nessuno" })
        main.removeCallbacks(scanTimeout)
        main.postDelayed(scanTimeout, SCAN_MS)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        main.removeCallbacks(scanTimeout)
        if (!scanning) return
        scanning = false
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
        publishNow()
        scanFoundNoMidi = seen.values.none { it.midi }
        val secs = (SystemClock.elapsedRealtime() - scanStartedAt + 500) / 1000
        val summary = BleMidiLogic.scanSummary(seen.values, unnamed.size, secs)
        lastScan = summary
        AppLog.log("Bluetooth MIDI: $summary")
    }

    /** Dispositivi associati al telefono (LE o doppi) e quelli già collegati: non si annunciano, ma si possono collegare. */
    @SuppressLint("MissingPermission")
    private fun knownDevices(): List<BleMidiDevice> {
        val a = adapter ?: return emptyList()
        val out = LinkedHashMap<String, BleMidiDevice>()
        runCatching { a.bondedDevices }.getOrNull().orEmpty().forEach { d ->
            val type = runCatching { d.type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_UNKNOWN)
            if (type == BluetoothDevice.DEVICE_TYPE_CLASSIC) return@forEach // cuffie, auto…: niente Bluetooth LE
            out[d.address] = BleMidiDevice(nameOf(d), d.address, midi = hasMidiUuid(d), bonded = true)
        }
        runCatching { btManager?.getConnectedDevices(BluetoothProfile.GATT) }.getOrNull().orEmpty().forEach { d ->
            out[d.address] = BleMidiLogic.merge(out[d.address], BleMidiDevice(nameOf(d), d.address, midi = hasMidiUuid(d), linked = true))
        }
        return out.values.toList()
    }

    @SuppressLint("MissingPermission")
    private fun nameOf(d: BluetoothDevice): String = runCatching { d.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: d.address

    /** Servizi che Android ricorda per un dispositivo associato. Può non saperli: «no» non esclude il MIDI. */
    @SuppressLint("MissingPermission")
    private fun hasMidiUuid(d: BluetoothDevice): Boolean =
        runCatching { d.uuids }.getOrNull()?.any { it.uuid == BleMidiLogic.MIDI_SERVICE } == true

    @SuppressLint("MissingPermission")
    private fun isBonded(d: BluetoothDevice): Boolean = runCatching { d.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)

    // ------------------------------------------------------------------ Bluetooth LE: collegamento

    /** Collegamento in corso (uno alla volta): chiesto dall'utente o in attesa dell'ultimo controller. */
    private var link: BleLink? = null
    /** Client GATT di verifica rimasti aperti qualche secondo dopo l'apertura del MIDI (vedi [BleLink.opened]). */
    private val probes = HashSet<BluetoothGatt>()
    private var rewatchDelay = REWATCH_MIN_MS
    private val rewatch = Runnable { savedBle?.let { watch(it) } }

    /** Collega un controller scelto dall'elenco (anche mai associato: se serve, Android chiede l'associazione). */
    @SuppressLint("MissingPermission")
    fun connectBle(address: String) {
        val a = adapter ?: return
        if (manager == null) return
        if (!a.isEnabled) { onMessage(T.s(R.string.turn_on_bluetooth_try_again)); return }
        val name = seen[address]?.name?.takeIf { it != address }
            ?: savedBle?.takeIf { it.address == address }?.name ?: BleMidiLogic.mask(address)
        if (conns.containsKey(BT + address)) { onMessage(T.s(R.string.ble_already_connected_0, name)); return }
        stopScan()
        val dev = runCatching { a.getRemoteDevice(address) }.getOrNull() ?: return
        startLink(dev, name, wait = false)
    }

    /** Aspetta l'ultimo controller: Android lo collega appena si fa vedere (autoConnect), senza ricerche nostre. */
    @SuppressLint("MissingPermission")
    private fun watch(s: BleMidiDevice) {
        main.removeCallbacks(rewatch)
        if (!started || !bluetoothOn || manager == null || link != null || conns.containsKey(BT + s.address)) return
        val a = adapter ?: return
        if (!a.isEnabled) return // riparte da btStateReceiver quando il Bluetooth torna acceso
        val dev = runCatching { a.getRemoteDevice(s.address) }.getOrNull() ?: return
        startLink(dev, s.name, wait = true)
    }

    private fun scheduleRewatch() {
        main.removeCallbacks(rewatch)
        main.postDelayed(rewatch, rewatchDelay)
        rewatchDelay = (rewatchDelay * 2).coerceAtMost(REWATCH_MAX_MS)
    }

    private fun startLink(dev: BluetoothDevice, name: String, wait: Boolean) {
        link?.cancel(if (wait) "nuova attesa" else "scelto un altro dispositivo")
        main.removeCallbacks(rewatch)
        val l = BleLink(dev, name, wait)
        link = l
        if (wait) { waitingFor = name; connecting = null } else { connecting = name; connectingStep = 0; waitingFor = null }
        l.begin()
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt(g: BluetoothGatt) {
        runCatching { g.disconnect() }
        runCatching { g.close() }
    }

    /**
     * Un tentativo di collegamento: client GATT nostro (collega e controlla il servizio MIDI), poi apertura con MidiManager.
     * Con [wait] il client aspetta che il dispositivo torni (autoConnect: niente limite di tempo, niente messaggi d'errore).
     * Le callback GATT arrivano sul main thread (Handler passato a connectGatt).
     */
    @SuppressLint("MissingPermission")
    private inner class BleLink(val device: BluetoothDevice, val name: String, val wait: Boolean) : BluetoothGattCallback() {
        val address: String = device.address
        private var gatt: BluetoothGatt? = null
        private var done = false
        private var t0 = SystemClock.elapsedRealtime()
        private val timeout = Runnable { fail(BleMidiLogic.ERR_TIMEOUT) }
        private val ms: Long get() = SystemClock.elapsedRealtime() - t0

        fun begin() {
            AppLog.log("Bluetooth MIDI: ${if (wait) "attesa di" else "collegamento a"} «$name» ${BleMidiLogic.mask(address)}, " +
                if (isBonded(device)) "associato" else "non associato")
            gatt = runCatching {
                device.connectGatt(context, wait, this, BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, main)
            }.getOrNull()
            if (gatt == null) { fail(BleMidiLogic.ERR_NO_GATT); return }
            if (!wait) main.postDelayed(timeout, BleMidiLogic.LINK_TIMEOUT_MS)
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (done) return
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                AppLog.log("Bluetooth MIDI: «$name» raggiunto in $ms ms, controllo il servizio MIDI")
                if (wait) t0 = SystemClock.elapsedRealtime() // da qui conta come un collegamento normale
                main.removeCallbacks(timeout)
                main.postDelayed(timeout, BleMidiLogic.LINK_TIMEOUT_MS)
                if (link === this) { connecting = name; connectingStep = 1; waitingFor = null }
                if (!runCatching { g.discoverServices() }.getOrDefault(false)) fail(BleMidiLogic.ERR_DISCOVERY)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                fail(status)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (done) return
            if (status != BluetoothGatt.GATT_SUCCESS) { fail(status); return }
            val services = runCatching { g.services }.getOrNull().orEmpty()
            AppLog.log("Bluetooth MIDI: servizi di «$name»: " +
                services.joinToString(", ") { BleMidiLogic.shortUuid(it.uuid) }.ifEmpty { "nessuno" })
            val midi = services.firstOrNull { it.uuid == BleMidiLogic.MIDI_SERVICE }
            when {
                midi == null -> notMidi("senza servizio BLE-MIDI")
                midi.getCharacteristic(BleMidiLogic.MIDI_IO) == null -> notMidi("servizio BLE-MIDI senza la caratteristica dati")
                else -> open()
            }
        }

        private fun open() {
            val m = manager ?: return fail(BleMidiLogic.ERR_API)
            opening.add(address)
            val ok = runCatching { m.openBluetoothDevice(device, { md -> opened(md) }, main) }.isSuccess
            if (!ok) { opening.remove(address); fail(BleMidiLogic.ERR_API) }
        }

        private fun opened(md: MidiDevice?) {
            opening.remove(address)
            if (done) { runCatching { md?.close() }; return } // annullato nel frattempo
            if (md == null) { fail(BleMidiLogic.ERR_OPEN); return }
            if (!attach(BT + address, name, bluetooth = true, md)) { fail(BleMidiLogic.ERR_PORT); return }
            AppLog.log("Bluetooth MIDI: «$name» aperto come dispositivo MIDI in $ms ms")
            savedBle = BleMidiDevice(name, address)
            prefs.edit().putString(KEY_BT_ADDR, address).putString(KEY_BT_NAME, name).apply()
            rewatchDelay = REWATCH_MIN_MS
            if (!wait) listOpen = false // scelto dall'elenco e collegato: resta visibile solo quello in uso
            // Il nostro client resta qualche secondo: intanto quello di Android (BluetoothMidiService) usa lo stesso collegamento.
            finish(keepGattMs = KEEP_PROBE_MS)
        }

        private fun notMidi(why: String) {
            if (done) return
            AppLog.log("Bluetooth MIDI: «$name» $why")
            finish()
            if (!wait) onMessage(T.s(R.string.ble_not_midi_0, name))
        }

        fun fail(status: Int) {
            if (done) return
            AppLog.log("Bluetooth MIDI: «$name» ${if (wait) "attesa interrotta" else "non collegato"} dopo $ms ms: ${BleMidiLogic.gattStatusText(status)}")
            finish()
            when {
                wait -> scheduleRewatch()
                status == BleMidiLogic.ERR_OPEN || status == BleMidiLogic.ERR_PORT || status == BleMidiLogic.ERR_API ->
                    onMessage(T.s(R.string.ble_midi_open_failed_0, name))
                else -> onMessage(T.s(R.string.ble_no_answer_0, name))
            }
        }

        fun cancel(reason: String) {
            if (done) return
            AppLog.log("Bluetooth MIDI: ${if (wait) "attesa di" else "collegamento a"} «$name» annullato ($reason)")
            finish()
        }

        private fun finish(keepGattMs: Long = 0L) {
            done = true
            main.removeCallbacks(timeout)
            val g = gatt
            gatt = null
            if (g != null) {
                if (keepGattMs > 0) {
                    probes.add(g)
                    main.postDelayed({ if (probes.remove(g)) closeGatt(g) }, keepGattMs)
                } else closeGatt(g)
            }
            if (link === this) {
                link = null
                connecting = null
                connectingStep = 0
                waitingFor = null
            }
        }
    }

    /** Scollega e dimentica il controller Bluetooth salvato. */
    fun forgetBle() {
        val s = savedBle
        main.removeCallbacks(rewatch)
        link?.cancel("dimenticato")
        conns.entries.filter { it.value.bluetooth }.map { it.key }.forEach { k -> conns.remove(k)?.let { closeConn(it) } }
        prefs.edit().remove(KEY_BT_ADDR).remove(KEY_BT_NAME).apply()
        savedBle = null
        updateConnected()
        if (s != null) AppLog.log("Bluetooth MIDI: dimenticato «${s.name}» ${BleMidiLogic.mask(s.address)}")
    }

    // ------------------------------------------------------------------ rapporto di diagnosi

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun yesNo(b: Boolean) = if (b) "sì" else "no"

    @Suppress("DEPRECATION")
    private fun midiDevices(m: MidiManager): List<MidiDeviceInfo> =
        if (Build.VERSION.SDK_INT >= 33) m.getDevicesForTransport(MidiManager.TRANSPORT_MIDI_BYTE_STREAM).toList() else m.devices.toList()

    private fun describeMidi(info: MidiDeviceInfo): String {
        val type = when (info.type) {
            MidiDeviceInfo.TYPE_USB -> "USB"
            MidiDeviceInfo.TYPE_BLUETOOTH -> "Bluetooth"
            else -> "virtuale"
        }
        val name = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: info.properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT) ?: "?"
        return "$name [$type, ingressi ${info.inputPortCount}, uscite ${info.outputPortCount}]"
    }

    /** Sezione MIDI del rapporto di diagnosi. Si può chiamare da un thread qualsiasi. */
    fun diagnosticText(): String = buildString {
        appendLine("== MIDI ==")
        val m = manager
        appendLine("MIDI di Android: ${yesNo(m != null)} · collegati: " + connected.joinToString(", ").ifEmpty { "nessuno" })
        if (m != null) appendLine("Dispositivi MIDI in Android: " +
            runCatching { midiDevices(m).joinToString(", ") { describeMidi(it) } }.getOrElse { "errore: $it" }.ifEmpty { "nessuno" })
        val a = adapter
        val state = when {
            a == null -> "assente"
            runCatching { a.isEnabled }.getOrDefault(false) -> "acceso"
            else -> "spento"
        }
        val perms = if (Build.VERSION.SDK_INT >= 31)
            "ricerca ${yesNo(granted(Manifest.permission.BLUETOOTH_SCAN))}, collegamento ${yesNo(granted(Manifest.permission.BLUETOOTH_CONNECT))}"
        else "posizione ${yesNo(granted(Manifest.permission.ACCESS_FINE_LOCATION))}"
        appendLine("Bluetooth: $state · permessi: $perms")
        appendLine("Ultimo controller Bluetooth: " + (savedBle?.let { "«${it.name}» ${BleMidiLogic.mask(it.address)}" } ?: "nessuno"))
        appendLine("Stato: " + listOfNotNull(
            if (scanning) "ricerca in corso" else null,
            connecting?.let { "collegamento a «$it»" },
            waitingFor?.let { "in attesa di «$it»" },
        ).joinToString(", ").ifEmpty { "fermo" })
        if (a != null) appendLine("Associati o collegati al telefono (Bluetooth LE): " +
            runCatching { knownDevices().joinToString(", ") { BleMidiLogic.describeForLog(it) } }.getOrElse { "errore: $it" }.ifEmpty { "nessuno" })
        appendLine("Ultima ricerca: " + (lastScan ?: "nessuna in questa esecuzione"))
        appendLine("Program Change → preset globali: ${yesNo(programChange)} · MIDI learn: " +
            (learning?.let { "in ascolto per ${it.action.key} ${it.target}" } ?: "no"))
        appendLine("Assegnazioni: " +
            mappings.joinToString(", ") { "${it.trigger.label()} → ${actionForLog(it)} (${it.mode.key})" }.ifEmpty { "nessuna" })
        appendLine("Pressione lunga dopo: ${mapper.holdMs} ms")
        appendLine("Vista Performance: " + (if (performance) "aperta" else "chiusa") + " · cambio di modalità dopo ${perfMapper.modeHoldMs} ms · " +
            "molto lunga dopo ${perfMapper.veryLongAt} ms (scelta ${perfMapper.veryLongMs} ms) · tap tempo a tasto: " +
            (perfMapper.tapKey?.label() ?: "no") + " · " +
            "assegnazioni della modalità: " + perfMapper.mappings.joinToString(", ") { "${it.trigger.label()} → ${actionForLog(it)}" }.ifEmpty { "nessuna" })
        val lines = synchronized(recent) { recent.toList() }
        appendLine("Ultimi messaggi MIDI (${lines.size}):" + if (lines.isEmpty()) " nessuno" else "")
        lines.forEach { appendLine("  $it") }
    }

    // ------------------------------------------------------------------ assegnazioni

    /**
     * [hold]: si impara la pressione lunga del tasto (solo tasti momentanei a CC o note). [holdMode]: comportamento del tasto
     * per l'hold del delay.
     */
    fun startLearn(action: MidiActionKind, target: Int, hold: Boolean = false, holdMode: HoldMode = HoldMode.AUTO) {
        mapper.startLearn(action, target, hold, holdMode)
        learnHeard = null
        // un messaggio arrivato prima non c'entra con il tasto che si sta per premere
        lastEvent = null
        lastOutcome = null
        refresh()
    }

    fun cancelLearn() { mapper.cancelLearn(); learnHeard = null; refresh() }

    fun remove(m: MidiMapping) { mapper.mappings.remove(m); persist() }

    fun update(old: MidiMapping, new: MidiMapping) {
        val i = mapper.mappings.indexOf(old)
        if (i >= 0) mapper.mappings[i] = new
        persist()
    }

    fun enableProgramChange(on: Boolean) { mapper.programChangeEnabled = on; persist() }

    /** Soglia della pressione lunga (ms). Non «setHoldMs»: stessa firma JVM del setter privato di [holdMs]. */
    fun chooseHoldMs(ms: Long) { mapper.holdMs = ms; perfMapper.holdMs = mapper.holdMs; persist() }

    private fun persist() {
        prefs.edit().putString(KEY_MAP, mapper.toJson()).apply()
        refresh()
    }

    private fun refresh() {
        mappings = mapper.mappings.toList()
        learning = mapper.learning
        programChange = mapper.programChangeEnabled
        holdMs = mapper.holdMs
    }

    companion object {
        private const val BT = "bt:"
        /** Tasto senza rilascio nella Performance: illuminato per un attimo. */
        private const val FLASH_MS = 250L
        private const val SCAN_MS = 12_000L
        /** Timestamp del sistema su un messaggio ricevuto: buono se non più vecchio di così (BLE ricostruisce gli istanti). */
        private const val RX_TRUST_NS = 200_000_000L
        /** Avvistamenti tenuti per ricerca (un posto affollato ne ha centinaia). */
        private const val MAX_SEEN = 200
        /** Quanto resta aperto il nostro client GATT dopo l'apertura del MIDI. */
        private const val KEEP_PROBE_MS = 5_000L
        /** Attesa prima di riprovare un ricollegamento automatico interrotto (raddoppia fino al massimo). */
        private const val REWATCH_MIN_MS = 10_000L
        private const val REWATCH_MAX_MS = 120_000L
        /** Messaggi tenuti per il rapporto. */
        private const val RECENT_MAX = 30
        private const val KEY_MAP = "midi_map"
        private const val KEY_BT_ADDR = "midi_bt_addr"
        private const val KEY_BT_NAME = "midi_bt_name"
    }
}
