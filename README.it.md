# NAM A2 on Android

[English](README.md) · **Italiano**

**Il tuo telefono o tablet Android diventa un rig completo per chitarra e basso.**

Dentro ci sono ampli e pedali catturati con **Neural Amp Modeler (NAM)**, una pedaliera di effetti, l'accordatore, basi con controllo di velocità e tonalità, un registratore multitraccia (che ti salva anche la chitarra pulita) e i video con l'audio diretto dell'app. Ti servono solo una scheda audio USB e un paio di cuffie.

È gratis, open source, senza account, senza pubblicità e senza nessuno che spia quello che fai. Perfetto per suonare in cuffia la sera, provare un assolo rallentato, buttare giù un'idea al volo o portarti dietro un rig tascabile.

**Scarica l'app:** [ultima versione (APK)](https://github.com/murmar91/Nam-A2-on-Android/releases/latest) · Android 10 o successivo

<p align="center">
  <img src="docs/screenshots/board.jpg" width="300" alt="Pagina Board: i 18 blocchi della pedaliera, preset e scene">
  &nbsp;&nbsp;
  <img src="docs/screenshots/live.jpg" width="300" alt="Modalità Live: manopole del modello NAM e pedali grandi">
</p>
<p align="center"><em>Board: pedaliera a blocchi, preset e scene · Live: manopole del NAM e pedali grandi da suonare</em></p>

## Ampli e casse

Un modello NAM è un ampli o un pedale vero «ricopiato» da una rete neurale: suona e reagisce al tocco come l'originale. Ne trovi tantissimi, gratis, su TONE3000, e li scarichi direttamente dall'app.

L'app legge i modelli A2, quelli di nuova generazione, e anche i precedenti (A1). Un modello A2 ha una versione **Lite**, leggera, che è quella di partenza, e una **Full**, più fedele ma più pesante per il telefono.

Puoi usare due modelli insieme. Se nella catena sono vicini, li colleghi in serie (il primo entra nel secondo) o in parallelo. In parallelo una manopola decide quanto sentire dell'uno e dell'altro.

Ogni modello può avere la sua cassa (IR): nella pagina del modello premi **Carica IR** e scegli un file .wav, oppure scaricane una da TONE3000. Va bene quasi qualsiasi file, mono o stereo, a qualsiasi frequenza: l'app lo converte da sola. La cassa non aggiunge ritardo, ha il suo interruttore e il suo volume, e quando la accendi il livello resta più o meno quello di prima.

Se una IR è lunga puoi accorciarla con il selettore di lunghezza, anche mentre suoni. Alcuni file hanno un difetto che si sente come una piccola eco dopo il colpo: l'app lo toglie da sola e te lo segnala con «eco tolta». La IR va caricata dopo il modello, e l'app la salva nei global preset.

L'app include il **mattfig pack**: 32 profili NAM A2 gratuiti di [mattfig](https://www.mattfig.com) e 30 global preset pronti,
aggiunti alla Libreria all'avvio senza toccare i tuoi (vedi le [note di terze parti](THIRD_PARTY_NOTICES.md)).

## La pedaliera

Gli effetti e i due NAM sono blocchi che metti nell'ordine che vuoi. Li sposti, li togli e li rimetti anche mentre suoni, senza click. Come si fa è spiegato più sotto, in [Uso](#uso).

Questo è l'ordine di partenza, dalla chitarra all'uscita:

Gate → Pitch → Boost → Comp → Wah → Drive → Pedale NAM → **NAM 1** → EQ → **NAM 2** → Pad → Phaser → Chorus → Tremolo → Delay → Riverbero → Rotary → IR

Appena installata, però, l'app mostra solo Gate, Boost, Comp, Drive, NAM 1, EQ, Chorus, Delay e Riverbero, con acceso solo NAM 1. Gli altri blocchi li aggiungi da **Board › Setup**.

Gli effetti sono tutti scritti da zero per questa app.

| Effetto | Cosa fa |
|---|---|
| **Gate** | Toglie il ronzio quando non suoni. Con *Auto* la soglia la trova l'app. |
| **Pitch** | Ottave sopra e sotto anche sugli accordi, sub-ottava vintage per le note singole, ottave saturate, oppure sposta tutto il suono fino a due ottave per fare le armonie. |
| **Boost** | Clean, Treble, Mid o Fat, fino a 20 dB. |
| **Compressore** | Semplice (Sustain, Level, Blend), Avanzato con tutti i controlli da studio, oppure dComp, che si comporta come un pedale e ha più carattere. |
| **Wah** | Si apre con la forza della pennata, si muove da solo o lo comandi con il pedale d'espressione. |
| **Drive** | Overdrive, Distortion, Fuzz, Tube e Tape. L'overdrive è trasparente: alzando il gain cresce la saturazione, ma il timbro resta il tuo. |
| **Pedale NAM** | Un pedale catturato con NAM «parametrico», con le sue manopole vere. |
| **EQ** | Tre bande, oppure parametrico con la curva disegnata sullo schermo. |
| **Pad** | Tiene la nota che stai suonando, senza l'attacco, e la tiene come un tappeto sotto quello che suoni dopo. Puoi sovrapporre fino a 8 layer, tenerla solo finché premi o farla tenere da sola a ogni nota nuova. |
| **Phaser** | 4, 6, 8 o 12 stadi, stereo. |
| **Chorus** | Chorus stereo, Ensemble a tre voci e Vibrato. |
| **Tremolo** | Classic, Harmonic (più morbido, vintage) e Pan, con sette forme d'onda e la velocità a tempo con il tap. |
| **Delay** | Digitale, analogico, a nastro o reverse, con tap tempo e suddivisioni. In più ping-pong, testine multiple, shimmer, il ducking (le ripetizioni si abbassano mentre suoni) e l'hold (le ripetizioni girano in loop finché vuoi). |
| **Riverbero** | Room, Hall, Plate, Spring e Shimmer, dove le ottave nascono dentro la coda. |
| **Rotary** | Il Leslie, con Fast, Slow e Brake. Come in quello vero, la tromba ci mette circa un secondo a cambiare velocità e il tamburo tre o quattro. |
| **IR** | Una IR libera da mettere dove vuoi: una seconda cassa, il corpo di un'acustica o un riverbero a convoluzione. |

Delay e riverbero hanno le code: quando li spegni, le ripetizioni sfumano invece di interrompersi di colpo.

## Preset

I preset sono di due tipi. I **global preset** salvano tutto il suono, modelli NAM compresi. La loro pagina è a tutto schermo e i nomi si leggono per intero: tocco = carica, tieni premuto e trascina = sposta, **⋮** = rinomina o elimina; in basso ci sono **Salva nuovo** e **Aggiorna attivo**. Il numero accanto al nome è il Program Change che richiama il preset da una pedaliera MIDI. Poi ogni effetto ha i suoi, dal pulsante **Preset** nella sua pagina: cambiano solo le regolazioni, senza accendere o spegnere l'effetto.

Drive e Boost si ricordano le regolazioni di ogni tipo. Se ritocchi l'Overdrive, il Fuzz resta com'era.

## Pedaliere MIDI

Puoi comandare l'app con una pedaliera Bluetooth (M-Vave Chocolate, iRig BlueBoard, AirStep e simili) o USB, da **Impostazioni › Controller MIDI**. Funziona anche una pedaliera collegata alla **presa MIDI IN a 5 poli della scheda audio** quando la scheda usa il driver USB dell'app: quella presa la legge l'app, perché Android la perde insieme all'audio. La ricerca trova anche quelle già associate al telefono, e l'ultima che hai usato si ricollega da sola quando la riaccendi.

Con il **MIDI learn** premi un tasto e scegli cosa deve fare:

- accendere o spegnere un blocco
- battere il tempo del delay, o tenerne le ripetizioni in loop (hold)
- cambiare preset o scena
- aprire l'accordatore
- muovere una manopola con il pedale d'espressione (volume, mix, drive, wah…)

L'app riconosce da sola che tipo di tasto stai usando, e funziona anche con le pedaliere che mandano solo Program Change, come la Chocolate di fabbrica: in quel caso i tasti si assegnano uno per uno. I Program Change che non assegni richiamano i global preset. Se un tasto non fa quello che ti aspetti, la riga «Ultimo messaggio» ti dice cosa è arrivato e cosa ha fatto.

Con i tasti momentanei, ogni tasto può fare due cose: una con la pressione breve, che parte quando lo lasci, e una con quella lunga, dopo mezzo secondo (si regola da 0,3 a 1 s). Ci sono anche comandi che durano finché tieni premuto, come un pedale acceso solo mentre premi o il Leslie veloce (c'è anche «Shimmer», ma non funziona ancora).

Sul palco c'è la **vista Performance** (Live › Performance). Premi i tasti della pedaliera uno alla volta e l'app impara com'è fatta, pedale d'espressione compreso. Poi a ogni tasto dai fino a tre comandi (pressione breve, lunga e molto lunga) e prepari fino a 8 modalità, che cambi tenendo premuto un tasto per qualche secondo. Finché la pagina è aperta i tasti fanno solo quello che vedi nei riquadri, che puoi toccare anche col dito.

## Player per il play-along

| Funzione | Dettagli |
|---|---|
| **Formati** | Decoder di sistema (MediaExtractor + MediaCodec): MP3, AAC/M4A, WAV (8/16/24/32 bit, float), FLAC, OGG Vorbis, Opus; ALAC/AMR se il telefono li supporta. Fino a 20 minuti. |
| **Trasporto** | Play/pausa, slider di posizione, salti di **5 s** con − e + (con lo Snap, di linea in linea della griglia). Dissolvenza di 6 ms su salti e pausa: niente click. |
| **Forma d'onda** | Picco e valore efficace ogni 10 ms, calcolati durante la decodifica. La scala si calcola prima sul brano intero (livello tipico delle parti forti e delle parti piano): le parti forti arrivano al 75 % dell'altezza, così un brano masterizzato forte non è più una striscia piatta che sembra tagliata, e uno registrato piano si vede lo stesso. Da lontano il valore efficace (la forma del brano), da vicino anche i picchi; con il tempo trovato, linee delle battute numerate e dei battiti. Sotto: tempo trascorso, battuta e battito, tempo che manca. Tocco = vai lì; trascinamento = scorre la vista (a vista intera sposta la testina); pressione lunga = «Imposta A / Imposta B / Vai a / Battuta da qui»; i marker A e B e la testina si trascinano dalle loro maniglie. Zoom con due dita sul punto che guardi o con i pulsanti − / + (fino a 1 s); **Tutto**; la vista resta dove l'hai messa finché non tocchi **Segui**. |
| **Tempo e tonalità del brano** | Analisi automatica a ogni apertura, mentre il brano si decodifica: **BPM** e battiti (autocorrelazione degli attacchi e programmazione dinamica di Ellis, con un controllo di metà/doppio), primo tempo della battuta (cassa e cambi d'accordo), **tonalità** (cromagramma e profili di Krumhansl e Temperley) e **accordatura** del brano rispetto al La 440. Correzioni a mano: tempo ×½ / ×2, 3 o 4 battiti per battuta, «Battuta da qui». |
| **Schede Tempo · Tonalità · Loop** | Sotto il trasporto, tre schede con il valore in vista (131 BPM, Am, A–B). **Tempo**: −/+ di 1 BPM (tenuti premuti ripetono), cursore 50–150 %, «Originale». **Tonalità**: ♭/♯ di un semitono con il nome della tonalità che ne risulta (La minore → Sol minore), ♭/♯ di un cent, **Porta a 440** che compensa da solo l'accordatura trovata. **Loop**: A, ✕, B, acceso/spento; lunghezza 1/2/4/8/16 battute; sposta avanti/indietro della sua lunghezza; ritocco ±50 ms; **Snap** alla griglia nella barra del loop (Off, 1/1 = la battuta, 1/2, 1/4, 1/8, 1/16: testina, A e B si fermano solo sulle linee, − e + saltano di linea in linea); pre-roll 0/1/2/4 s o **1 battuta**. Volume della base sotto le schede. |
| **Loop A-B** | Giunzione precisa al campione con **crossfade di 10 ms**. **Loop salvati** con il brano (nome proposto «Battute 9–12»): tocco = richiama; menu per rinominare, prendere l'A–B attuale, eliminare. **Allenamento progressivo**: velocità da 50–90 % fino a 80–120 %, +1/2/5/10 % ogni 1–4 giri del loop (contati dal motore). |
| **Memoria per brano** | Tonalità, intonazione, velocità, correzioni del tempo e loop salvati restano legati al brano (nome e durata del file) e tornano alla prossima apertura. |
| **Tonalità e velocità** | **Signalsmith Stretch** (MIT): ±12 semitoni + intonazione fine ±50 cent, velocità 50–150 % senza cambiare intonazione. A valori neutri lo stretcher è escluso. |
| **Mix** | La base si somma all'uscita dopo la catena della chitarra (non passa da ampli ed effetti), con volume proprio e meter. |

Il brano viene decodificato in RAM (16 bit stereo, ~10 MB/minuto) e può suonare mentre la decodifica prosegue. Se la frequenza del file è diversa da quella del motore (es. 44,1 → 48 kHz) un interpolatore sinc a 48 tap la converte (SNR ~90 dB).

**CPU misurata** (1 core x86 del PC di test, blocchi da 192 campioni): riproduzione normale 0,03 % (stessa frequenza) / 0,2 % (44,1 → 48 kHz); con tonalità o velocità modificate ~2,4 %, cioè molto meno di un modello A2-Lite. Il calcolo FFT è distribuito su più callback (`splitComputation`): nessun picco che disturbi la chitarra. Dopo play o salto con pitch/velocità attivi c'è un silenzio di ~90 ms (latenza dello stretcher), poi l'audio riparte esattamente dal punto scelto.

## Registrazione (pagina Studio)

| Funzione | Dettagli |
|---|---|
| **Cosa registra** | Per ogni take: chitarra **diretta (DI)** e **elaborata** (NAM + effetti); nella prima take di una sessione anche la **base** del Player, come la si sente. WAV float 32 bit, scrittura su un thread separato. |
| **Sessioni** | Base + più take; le take successive si registrano ascoltando la sessione. Volume, mute, solo, rinomina, elimina; timeline con forme d'onda, tocco = salto. |
| **Loop e overdub** | Il loop A-B vale anche per la sessione registrata (base e take), con la stessa scheda Loop e i marker da trascinare sulla timeline delle tracce; le battute vengono dal brano o dall'analisi della base registrata. Con il loop acceso **Rec** registra **un giro** (poi il loop continua con la take dentro) oppure, con **Overdub continuo**, un giro dopo l'altro: ogni giro diventa un layer che si sente dal giro dopo, come con il sequencer di una groove box. I giri in cui non si suona non si tengono; **Togli l'ultimo layer** funziona anche durante l'overdub. Partendo dal loop del brano nel Player il primo giro registra anche la base e la sessione ne prende il posto senza pause. Fino a 24 tracce. In Studio onda, barra del loop (A e B ad angolo, acceso/spento, ‹‹ ››, 1–16 battute, Un giro / Overdub, Snap) e Play/Rec restano fissi in alto; il resto scorre sotto. |
| **Metronomo** | Sotto le schede del brano o il loop della sessione: tempo 30–300 BPM (− / + che ripetono, **Tap**, cursore), 2–7 battiti per battuta, suono clic, legno o charleston, volume e accento sul primo battito. Mentre il brano o la sessione suonano il clic cade sui loro battiti (anche rallentati e nel loop); si può anche tenerlo sempre al suo tempo. Senza brano, **Loop sul metronomo** fa partire Rec con una battuta di conteggio e un loop di 1–16 battute (un giro o overdub continuo). Registrando senza brano con il clic acceso, i battiti del clic restano alla sessione. Il clic non entra nelle registrazioni. |
| **Loop station** | Un looper a pedale sopra qualsiasi pagina: tasto MIDI **LOOP** (apre; poi tocco = stop, doppio tocco = cancella, tenuto = esci) e uno switch **REC/PLAY** scelto nella pagina (di predefinito il primo della pedaliera, il secondo se il primo è LOOP), che a loop station aperta fa solo REC/PLAY (registra → suona → overdub; tenuto 1 s = cancella l'ultimo overdub), più uno switch **STOP** facoltativo (tocco = stop, tenuto = cancella). Il **Looper 1 switch** (MIDI learn) fa tutto con un tasto senza aprire la pagina, con le stesse impostazioni: tocco = rec / play / overdub, doppio tocco = stop, tenuto = cancella l'ultimo overdub (a loop fermo, il loop); gli altri tasti restano quello che sono. Primo giro libero, misurato sugli istanti dei messaggi MIDI, oppure sul **metronomo** (battuta di conteggio facoltativa, fine alla battuta più vicina). La pressione dopo il primo giro fa **Overdub**, **Un giro** o **Sostituisci** (scelta salvata); LOOP tenuto ferma il loop o lo lascia suonare. Il loop sta in memoria (fino a 3 minuti), suona sopra la chitarra mentre cambi preset e scene e si salva come sessione di Studio. |
| **Ri-amplificazione** | «Ampli» su una take: la sua chitarra pulita passa dall'ampli e dagli effetti attuali; si cambia suono e si riascolta. |
| **Latenza** | Ritardo uscita + ingresso tolto da ogni take; stimato o **misurato** con 8 clic (cavo dall'uscita all'ingresso), ritocco ±1 ms. |
| **Esportazione** | Mix completo, solo chitarra, solo base, DI, tracce separate; **WAV 24 bit** o **M4A (AAC)**. La catena usata è una copia: il suono dal vivo non si ferma. |

Velocità e tonalità della base restano quelle della prima take (la base è registrata). I brani aperti dal Player (anche quelli da YouTube) si registrano come un file qualsiasi. MP3 no: i codificatori sono LGPL.

### Video con l'audio dell'app

| Funzione | Dettagli |
|---|---|
| **Cosa riprende** | La camera del telefono (CameraX), **senza microfono**: il suono del video è quello che senti in cuffia (base + chitarra), registrato dal motore con la stessa qualità della take. |
| **Scelte** | Camera posteriore o frontale, qualità **4K / 1080p / 720p** (solo quelle che la camera offre), **24 o 30 fps** (24 solo se la camera ha un 24 fisso; 60 non serve alla musica). La frontale non è specchiata nel file. |
| **Come funziona** | Rec avvia prima la camera e, quando conferma, la registrazione audio. Dopo Stop il video passa **senza ricodificarsi** in un MP4 con il mix della sessione (AAC 256 kbit/s): lavoro di pochi secondi, qualità della ripresa intatta. |
| **Sincronia** | I due flussi si allineano con l'orologio monotono (primo campione audio ↔ avvio della camera) più metà ritardo di uscita; ritocco fra −500 e +500 ms dalla finestra del video, ricordato per il telefono. |
| **Rotazione** | «Ruota 90°» gira l'immagine a quarti di giro (orari), sia nell'anteprima **prima di riprendere** sia nella finestra del video **dopo**, quando controlli la sincronia. Il file esce con la rotazione scelta (la ripresa si somma a quella della camera). Il video non si ricodifica: cambia solo l'orientamento nel file, quindi nessuna perdita di qualità e il video si prepara **una volta sola**, quando premi Salva in Film o Condividi (puoi ruotare quante volte vuoi senza attese; il suono non si rifà). La rotazione si ricorda nella take. |
| **Salvataggio** | Film/NamA2OnAndroid (si vede nella Galleria, nessun permesso di archiviazione) e Condividi. La take conserva il suo video: «Video» sulla scheda della take lo rigenera con il mix attuale. |

## Accordatore

Si apre con il diapason nella barra in alto (accanto all'accensione); mentre è aperto l'uscita può essere silenziata.
Accordatore **cromatico**: una nota alla volta, per chitarra, basso o qualsiasi strumento.

| Analisi | Come funziona | Precisione misurata (corde sintetiche con inarmonicità, decadimento e rumore) |
|---|---|---|
| **Cromatico** | YIN (de Cheveigné & Kawahara) per riconoscere la nota, poi misura spettrale della **fondamentale** (la periodicità YIN risente delle armoniche, che su una corda reale sono crescenti) | ≤ 0,5 cent da B0 (basso a 5 corde) a E6; corde a vuoto della chitarra ≤ 0,05 cent; nuova nota in ~0,25 s |

Indicatore a **scala** (±50 cent, verde entro ±2 cent) o **stroboscopio** (una ruota che gira nel verso dello scarto e si ferma quando la nota è intonata). La4 regolabile 415–466 Hz.

**CPU** (thread separato, attivo solo con l'accordatore aperto, mai nella callback audio): circa 1 ms ogni 40 ms (1 core del PC di test).

> I numeri vengono da segnali sintetici. Una chitarra vera ha attacco più crescente, risonanze del corpo e rumore dei pickup: la taratura definitiva va fatta suonando.

## Scelte tecniche

| Componente | Scelta | Perché |
|---|---|---|
| Audio I/O | **Google Oboe 1.11** (AAudio, MMAP esclusivo quando disponibile) | Libreria ufficiale Google per l'audio a bassa latenza; full-duplex con lettura input non bloccante nella callback di output. |
| Inferenza neurale | **NeuralAmpModelerCore v0.6.0** (motore ufficiale NAM, MIT) | È il motore di riferimento per A2: carica i file `.nam` A2 nativamente, include il *fast-path* A2 (`NAM_ENABLE_A2_FAST`) con kernel scritti a mano, e gestisce Lite/Full dallo stesso file (modello "slimmable"). RTNeural non implementa l'architettura A2 (head convoluzionale, kernel misti, container slimmable). |
| Precisione | **float32 ovunque** (`NAM_SAMPLE_FLOAT`) | Su ARM64 NEON elabora 4 campioni per istruzione; la precisione double non serve all'audio. |
| Pitch/velocità player | **Signalsmith Stretch 1.4.0** (MIT) | Alta qualità, header-only, già usato da Qt Multimedia; Rubber Band (GPL) e SoundTouch (LGPL) esclusi per la politica di licenze. |
| Effetti | **Codice proprio** (come il resto dell'app) | Nessun codice di terzi negli effetti; portabile su iOS/macOS. Algoritmi di letteratura: filtri RBJ, compressore Giannoulis-Massberg-Reiss, plate di Dattorro, FDN con matrice di Householder, half-band ellittici polifase. |
| UI | Kotlin + Jetpack Compose | Interfaccia disegnata in Compose con 2 skin, Classic M e Classic F (Minimal e Notte restano nel codice ma non si scelgono, `docs/DECISIONI.md` §7z29), senza layout XML né librerie extra: manopole, pedali e rilievi sono componenti riutilizzabili. Tipografia «Palco» uguale in tutte le skin (`docs/DECISIONI.md` §7z30): titoli e etichette in Big Shoulders e Big Shoulders Stencil (titoli delle pagine), testi in Atkinson Hyperlegible Next; fra Classic M e Classic F cambiano i colori (titoli oro / alluminio). Font variabili in `assets/fonts` (SIL OFL 1.1), scaricati da `scripts/fetch_fonts.sh` (la CI lo fa da sola; se mancano si usa il font di sistema). Layout dedicato in verticale (barra in basso) e in orizzontale (barra laterale, due colonne). |
| Build | AGP 9.4 (Kotlin integrato), Gradle 9.6, CMake, prefab | Configurazione attuale raccomandata da Google. |

### Ottimizzazioni real-time
- Callback audio **senza lock, senza allocazioni, senza log**. Parametri via `std::atomic`, letti una volta per blocco.
- Caricamento modello (parse JSON, costruzione rete, prewarm) **fuori dal thread audio**; scambio con puntatore atomico, il vecchio modello viene liberato solo dopo la conferma del thread audio. Verificato con AddressSanitizer e ThreadSanitizer.
- Cambio **A2-Lite ↔ A2-Full** al volo, thread-safe (gestito da NAM Core).
- **Flush-to-zero** dei denormali sul thread audio (code di riverbero/delay non rallentano la CPU).
- Frequenza: «Auto» segue la scheda (48 kHz, rate dei modelli NAM, se la supporta). Gli stream si aprono sempre alla frequenza vera della scheda (da Android 14 il sistema la riporta): se scegli 44,1 kHz e la scheda lavora a 48 kHz, il motore gira a 44,1 kHz e converte da sé (`RateConverter`: polifase a 32 tap, ~0,7 ms in tutto) invece di lasciare due conversioni ad Android e Oboe.
- Hint di prestazioni **ADPF** attivi (il sistema alza la frequenza della CPU in base al carico della callback).
- Codice nativo sempre a `-O3` (anche nelle build Debug), solo ABI `arm64-v8a` e `x86_64`, pagine da 16 KB (Android 15+).
- Ogni effetto spento non consuma CPU; accensione/spegnimento con dissolvenza senza click.

### Carico misurato (test offline, 1 core x86 del server di build, blocchi da 96 campioni a 48 kHz)

| Configurazione | Carico su 1 core |
|---|---|
| Tutti gli effetti accesi, senza NAM | ~2 % |
| **Tutti gli effetti + 2× A2-Lite** | ~5 % |
| Tutti gli effetti + 2× A2-Full | ~22 % |

(Misurato con delay nastro + multi-testina + ping-pong + shimmer, riverbero shimmer, ensemble, phaser 12 stadi, drive 4x.)

Su un telefono i valori sono più alti (dipende molto dal SoC). **A2-Lite è il default**; due modelli Full sono realistici solo su telefoni di fascia alta. Il carico reale è mostrato nell'app ("CPU audio").

## Struttura del progetto

```
Nam-A2-on-Android/
├── .github/workflows/android.yml     CI: test su PC e della logica Kotlin; APK di debug solo su richiesta
├── scripts/setup_deps.sh             scarica NAM Core v0.6.0 + Eigen + Signalsmith Stretch/Linear
├── scripts/fetch_fonts.sh            scarica i font dell'interfaccia (Big Shoulders, Atkinson Hyperlegible Next)
├── scripts/mattfig_pack.py           scrive i preset del mattfig pack (app/src/main/assets/mattfig/index.json)
├── docs/                             decisioni tecniche e design dell'interfaccia
├── docs/tutorial/                    testi e generatore del tutorial dell'app (scrive app/src/main/assets/tutorial, §7z57)
├── LICENSE / THIRD_PARTY_NOTICES.md  licenza del progetto (GPLv3; MIT fino alla v0.2.0, in `LICENSE.MIT`) e componenti di terze parti
├── tests/check_strings.py            verifica i testi: stesse chiavi e segnaposto in inglese e italiano, argomenti di ogni T.s(...)
├── tests/check_params.py             verifica parametri, blocchi, statistiche, stato player, accordatore e funzioni JNI Kotlin <-> C++
├── tests/host/                       test numerici del motore e del player (PC, anche con sanitizer)
├── gradle/libs.versions.toml         versioni delle dipendenze
├── build.gradle.kts / settings.gradle.kts / gradle.properties
└── app/
    ├── build.gradle.kts               NDK, CMake, prefab Oboe, Compose
    └── src/main/
        ├── AndroidManifest.xml        permessi RECORD_AUDIO, Bluetooth (MIDI), INTERNET (solo finestra TONE3000), funzionalità opzionali
        ├── java/org/nama2/android/
        │   ├── MainActivity.kt        stato, motore, permessi, caricamento .nam (implementa PlayerHost)
        │   ├── tone/ModelDownload.kt  scarico e riconoscimento .nam/.zip dal browser integrato (puro)
        │   ├── ui/Tone3000Dialog.kt   finestra a tutto schermo con TONE3000
        │   ├── tuner/TunerController.kt accordatore cromatico: preferenze, letture
        │   ├── rig/                   pedalboard e manopole Easy (Kotlin puro, testato con JUnit)
        │   │   ├── Blocks.kt          blocchi, parametri di ognuno, spostamenti, mono/stereo
        │   │   ├── Rig.kt             memoria per tipo (Drive/Boost), preset, archivio dei preset
        │   │   ├── DragSlots.kt       elenco riordinato col dito: i conti dei posti
        │   │   ├── Scenes.kt          scene dentro il preset: valori, scelta, tempo tenuto, formato compatto
        │   │   └── MiniJson.kt        JSON minimo per preset e assegnazioni
        │   ├── midi/
        │   │   ├── MidiLogic.kt       decodifica MIDI, assegnazioni, pressione lunga, MIDI learn (Kotlin puro, testato)
        │   │   ├── BleMidiLogic.kt    elenco dei dispositivi Bluetooth, testi del registro, limite delle ricerche (puro, testato)
        │   │   ├── Performance.kt     vista Performance: configurazione della pedaliera, modalità, tasti (puro, testato)
        │   │   └── MidiController.kt  MidiManager: USB; Bluetooth LE: ricerca, collegamento verificato, ricollegamento
        │   ├── rec/                   registrazione: sessioni e take (Session.kt, puro e testato), RecordingController, SessionLoop (loop della sessione e giri registrati sul loop), M4aEncoder; video: VideoRecorder (CameraX), VideoMuxer, VideoSync/VideoSettings (puri e testati)
        │   ├── playalong/             player per il play-along, Metronome (metronomo)
        │   ├── loop/                  loop station (§7z43): LoopStation (impostazioni, stato, salvataggio), LoopKeys (tasti LOOP, REC/PLAY e STOP, looper a 1 switch)
        │   │   ├── AudioDecoder.kt    decodifica (MediaCodec) + picchi e valore efficace della forma d'onda, scala del disegno
│   │   ├── Practice.kt        analisi del brano, tonalità, griglia dei battiti, loop a battute, allenamento, memoria per brano (puro, testato)
        │   │   └── PlayerController.kt stato e comandi del player (trasporto, loop, pitch, velocità, BPM, loop salvati)
        │   ├── ui/                    interfaccia Compose
        │   │   ├── Theme.kt           token delle skin (si scelgono Classic M e F) e font «Palco»
        │   │   ├── NeuDraw.kt         ombre in rilievo/incavate
        │   │   ├── Components.kt      manopola, pedale, chip, interruttore, meter, icone, titoli (pagina, sezione, scheda)
        │   │   ├── StableText.kt      testi che cambiano senza spostare niente: cifre a larghezza fissa, spazio riservato
        │   │   ├── NamApp.kt          guscio: barra superiore, navigazione, dialoghi
        │   │   ├── TutorialScreen.kt  tutorial sopra l'app: indice, capitoli, X per chiudere (Impostazioni › Tutorial, §7z57)
        │   │   ├── Wide*.kt           interfaccia orizzontale per telefono e tablet (§7z56, pagina Amp §7z58): WideKit misure e mattoni, WideFrame cornice e targa, WideApp quale pagina si vede, poi un file per pagina
        │   │   ├── RigScreen.kt       Board a schede Pre / Amp / Post, vista Setup (tutta la catena), serie/parallelo
        │   │   ├── BoardWidgets.kt    riquadri uguali (solo disegno), schede, tile Uscita
        │   │   ├── DragGrid.kt        griglia dei pedali: tocco, doppio tocco, tieni premuto e sposta nella sezione
        │   │   ├── EasyScreen.kt      modalità Live: suono, manopole dei NAM, pedali grandi, scene
        │   │   ├── SceneStrip.kt      striscia delle scene del preset (Live e Setup) e dialogo nome/colore
        │   │   ├── PerformanceScreen.kt vista Performance: riquadri dei tasti, modalità, configurazione
        │   │   ├── PresetDialog.kt    pagina dei preset (global preset e singolo effetto): elenco, menu ⋮, spostamento col dito
        │   │   ├── MidiPanel.kt       controller MIDI: collegamento, Program Change, assegnazioni
        │   │   ├── MidiDeviceList.kt  controller in uso con la freccia, elenco a scomparsa della ricerca Bluetooth
        │   │   ├── AmpScreen.kt       modelli NAM, Lite/Full, drive/volume
        │   │   ├── FxScreens.kt       tutti gli effetti (Delay con TAP, Compressore Semplice/Avanzato/dComp con curva)
        │   │   ├── PlayerScreen.kt    player: forma d'onda, tempi, zoom, schede Tempo / Tonalità / Loop
        │   │   ├── RecScreen.kt       pagina Rec: timeline, take, ri-amplificazione, latenza, esportazione
        │   │   ├── TunerScreen.kt     accordatore cromatico: scala ±50 cent o stroboscopio (TunerStrobe.kt)
        │   │   ├── AudioScreen.kt     pagina Impostazioni: scheda USB, canale, buffer, skin, MIDI, backup
        │   │   └── PlayerHost.kt      contratto UI <-> logica
        │   ├── NativeEngine.kt        funzioni JNI + ID parametri
        │   ├── AudioDevices.kt        elenco dei dispositivi (tutti i tipi utili, dock USB compresi), frequenza, canali da aprire
        │   └── audio/                 memoria per scheda (StartMemory), ingresso muto (InputCheck), schede USB non registrate (UsbAudioCheck), pacchetti USB-MIDI (UsbMidi): Kotlin puro, testato; UsbDriver (driver USB dell'app) e UsbMidiIn (presa MIDI della scheda)
        └── cpp/
            ├── CMakeLists.txt
            ├── engine/AudioEngine.*   Oboe full-duplex, callback ad alta priorità, buffer automatico, tentativi d'avvio
            ├── engine/InputBridge.h   ponte d'ingresso: scorta misurata, deriva compensata, buchi senza scatti, livelli per canale
            ├── engine/RateConverter.h conversione di frequenza (polifase esatto) quando la scheda lavora a un'altra frequenza del motore
            ├── engine/SignalCheck.h   controllo del segnale per la diagnosi: salti, valori non validi, oltre 0 dBFS
            ├── engine/BlackBox.*      scatola nera: un file per sessione audio, scritto mentre si suona (la legge scripts/scatola_usb.py)
            ├── engine/LatencyPolicy.h regole pure (buffer Auto, ADPF, ordine dei tentativi); MmapPolicy: politica MMAP di Android 16
            ├── engine/EffectChain.*   catena effetti (indipendente da Android)
            ├── engine/Metronome.*     metronomo (§7z39): clic sintetizzati, libero o sui battiti (BeatList.h) del brano e della sessione
            ├── engine/LoopStation.*   loop station (§7z43): looper in memoria, primo giro libero o sul metronomo, layer annullabili
            ├── engine/NamSlot.*       caricamento A2 e scambio lock-free
            ├── engine/Params.h        parametri condivisi con Kotlin
            ├── dsp/                   NoiseGate, Compressor, Boost, Drive (+Oversampler), Equalizer,
            │                          Chorus, Phaser, PitchShifter, Octaver + PolyOctave (banco di filtri del modo Poly),
            │                          Delay, Reverb, Convolver + IrLoader (IR), Rotary (Leslie),
            │                          Pad (sustain spettrale) + RealFft
            ├── player/                BackingPlayer (trasporto, loop, stretch), TrackBuffer, SincResampler, TrackAnalyzer (BPM, battiti, tonalità, accordatura)
            ├── tuner/Tuner.*          accordatore cromatico: ring buffer lock-free, YIN, fondamentale nello spettro
            ├── rec/                   Recorder (code lock-free + WAV), SessionPlayer (tracce da disco), LatencyProbe, Renderer
            ├── jni/JniBridge.cpp
            └── third_party/           NeuralAmpModelerCore, signalsmith-stretch, signalsmith-linear (scaricati, non nel repo)
```

## Compilare

### Opzione A — GitHub Actions (nessuna installazione)
1. Fai un fork del repository.
2. Push e pull request eseguono solo i test (nessun APK). Per l'APK: **Actions › CI › Run workflow**; dopo i test compila
   l'APK di debug: **Artifacts › NamA2OnAndroid-debug-apk**.
3. Installa l'APK (firmato con la chiave di debug del runner: per aggiornarlo sopra una versione precedente serve la stessa
   chiave, vedi *Firma dell'APK* più sotto).

### Opzione B — Android Studio
1. `./scripts/setup_deps.sh` (scarica NAM Core, Eigen e Signalsmith nelle versioni fissate; se lo salti, CMake li scarica da solo alla prima build).
2. Apri la cartella in Android Studio (versione recente con supporto AGP 9.4) e premi Run. L'SDK installa automaticamente NDK e CMake.

Da riga di comando: `./gradlew assembleRelease` → `app/build/outputs/apk/release/`.

### Test del motore su PC
```
./scripts/setup_deps.sh
cmake -S tests/host -B build-host && cmake --build build-host -j
./build-host/dsp_tests app/src/main/cpp/third_party/NeuralAmpModelerCore/example_models/A2.nam
./build-host/player_tests
./build-host/analyzer_tests
./build-host/loop_tests
./build-host/station_tests
./build-host/tuner_tests
./build-host/ir_tests
./build-host/utf_tests
./build-host/bridge_tests
./build-host/usb_latency_tests
./build-host/engine_tests
```
`bridge_tests` prova il ponte d'ingresso con schede simulate (MMAP 48 kHz, 44,1 kHz con blocchi 96/89, condiviso 96/192 con jitter, deriva fino a ±1000 ppm con e senza timestamp, timestamp sbagliati, blocchi da 10 ms, fermi di ingresso e uscita, 4 canali, silenzio; `BRIDGE_SEED=n` cambia i casi) il convertitore di frequenza (precisione, alias, blocchi di ogni dimensione) e il controllo del segnale (salti, valori non validi). `engine_tests` fa girare il motore vero con una scheda simulata al posto di Oboe/AAudio: ordine e memoria dei tentativi d'avvio, esclusivo che fallisce, buffer automatico con gli xrun, «Latenza minima» a motore acceso, canali, silenzio, scheda staccata, 44,1 kHz con la scheda ferma a 48 kHz (anche con deriva) e ingresso e uscita a frequenze diverse, controllo del segnale nei quattro punti del percorso (serve il sorgente di Oboe, scaricato da `setup_deps.sh`).
`usb_latency_tests` misura la latenza vera del driver USB dell'app con una scheda simulata coi suoi buffer interni: avvio, interruzioni del flusso, riallineamento della scheda, coda che si allunga, guasti (`docs/DECISIONI.md` §7z45).
`ir_tests` verifica la convoluzione a partizioni contro quella diretta (lunghezze da 1 a 9000 tap, blocchi di dimensione casuale, sul posto, dopo reset), il ritardo esatto, la lettura WAV (PCM 8/16/24/32, float 32/64, extensible, file interrotto), il ricampionamento (sinusoide, anti-alias), la preparazione (silenzio iniziale, taglio con dissolvenza, energia unitaria) e il costo. `utf_tests` verifica le conversioni di testo del ponte JNI (UTF-8 standard e Modified UTF-8 ↔ UTF-16: emoji, zero, byte non validi).
`tuner_tests` (corde sintetiche: parziali inarmoniche, pizzico, decadimento, rumore; `TUNER_SEED=n` cambia i casi casuali) verifica: cromatico da B0 a E6 a 44,1/48/96 kHz, silenzio e rumore, tenuta della lettura, cambio di nota, registrazione di diagnosi; zero allocazioni nel thread audio, concorrenza audio/analisi/UI, CPU.
`pnam_tests` (NAM parametrici) usa modelli parametrici di terzi che non sono nel repository: vedi l'intestazione di `tests/host/pnam_tests.cpp`.
`player_tests` verifica: copia bit-exact a frequenza uguale, qualità del resampler (SNR ~90 dB, aliasing < −80 dB da 96 kHz), salti/pausa senza click, periodo esatto del loop A-B e giunzione continua, intonazione di ±12 semitoni, velocità 0.75x senza cambio d'intonazione, allineamento dopo un salto, fine brano, riproduzione durante la decodifica, **zero allocazioni nel thread audio**, scambio del brano con il thread audio attivo, CPU. `analyzer_tests` verifica su brani sintetici (clic, gruppo con cassa, rullante, charleston, basso e accordi; 22–48 kHz): BPM entro 0,6, battiti entro 25 ms, battere in 4/4, tonalità maggiori e minori, accordatura entro 3 cent (anche a 432 Hz), metà/doppio fra 72 e 175 BPM, tempo che deriva, rumore e silenzio; e il contatore dei giri del loop in `player_tests`. `loop_tests` verifica il loop della sessione (contenuto esatto con la dissolvenza di 10 ms, nessuna pausa, segni su A), le take che crescono mentre si registrano e suonano dal giro dopo, i cambi di tracce senza pause, la registrazione di un giro dalla sessione e dal Player, il passaggio dal Player alla sessione senza click, i layer dell'overdub continuo, i segni del Player a 48/44,1 kHz e a velocità 0,8, e il metronomo (clic libero con l'accento, clic esatti sui battiti del brano anche rallentato e nel loop, sessione in loop senza doppi clic al salto, conteggio del loop sul metronomo, nessuna raffica tornando liberi). `station_tests` verifica la loop station: primo giro libero (lunghezza fra le pressioni, giunzione senza click) e sugli istanti degli eventi, metronomo con conteggio, ritorno alla battuta appena passata e fine a fine battuta con la latenza, clic senza buchi, overdub su più giri, Un giro, Sostituisci, annulla e ripristina sfumati, cancellazione col tasto tenuto, somma dei layer nel thread audio, stop, cancella, salvataggio in WAV, memoria liberata, **zero allocazioni nel thread audio**.

`dsp_tests` verifica tra l'altro: ordine predefinito identico bit per bit alla catena fissa precedente, NAM in serie/parallelo con blend (modelli lineari di prova), NAM non affiancati sempre in serie, riordino mentre suona senza click, 60 ordini casuali, curva del compressore (errore < 0.6 dB), attacco, riduzione dell'aliasing del drive, tempi esatti di eco/multi-testina/ping-pong, intonazione dello shimmer, pitch shifter dello Shimmer senza tremolio a ritmo di grano e a potenza costante, Swell, ottave che crescono nella coda, stabilità di delay e riverberi ai valori estremi (30 s), livelli allineati tra i tipi di riverbero, 400 combinazioni casuali di parametri, code dopo lo spegnimento, velocità del phaser uguale con blocchi di ogni dimensione, carico CPU della catena completa.

Logica Kotlin (pedalboard, memoria per tipo, preset, MIDI): `./gradlew testDebugUnitTest` (anche in CI).

> Se Gradle non trova `com.google.oboe:oboe:1.11.0`, imposta `oboe = "1.10.0"` in `gradle/libs.versions.toml`: l'API usata è la stessa.

## Uso
La prima volta che apri l'app parte un breve tutorial: scorrilo o tocca **Salta**. Lo riapri, capitolo per capitolo, da **Impostazioni › Tutorial**.

1. Collega la scheda audio USB con adattatore OTG (meglio se alimentata), chitarra in un ingresso qualsiasi: in Impostazioni › **Canale chitarra** si sceglie fra IN1…IN8 e un meter per canale mostra dove arriva il segnale. Se colleghi la scheda con l'audio già acceso, l'app ci passa da sola.
2. Concedi il permesso **Registrazione audio**: Android tratta l'ingresso USB come un microfono. L'audio non viene salvato.
3. Scegli ingresso/uscita (la scheda USB viene selezionata da sola), **Avvia**.
4. Carica un file `.nam` con **Carica .nam**, oppure tocca **TONE3000**: si apre il sito a tutto schermo; trova un profilo e tocca *Download* (anche uno `.zip`: se contiene più modelli, o modelli e IR, l'**intera cartella** va nella Libreria col nome del profilo e il primo modello si carica sullo slot) e il file va direttamente su NAM 1 o NAM 2. Scegli **A2-Lite** o **A2-Full**.
5. La **Board** ha tre schede: **Pre** (prima dei NAM), **Amp** (i due NAM e il collegamento serie/parallelo), **Post** (dopo i NAM, più il livello di **Uscita**), con riquadri tutti uguali su due colonne. Tocco = acceso/spento, doppio tocco = controlli, tieni premuto = il riquadro si solleva e lo sposti dentro la sua scheda (cambia l'ordine della catena). **Setup** mostra tutta la catena: tocco = togli o rimetti un blocco, tieni premuto e trascina = spostalo anche in un'altra scheda (le schede seguono la posizione dei NAM); i NAM sono evidenziati. In alto i global preset: ◀ ▶ per scorrerli, *Preset* per aprire la loro pagina. Le manopole si regolano trascinando in verticale; doppio tocco = valore predefinito. Regola il gate finché il ronzio a riposo sparisce, poi drive/volume del modello e gli effetti.
6. **Tap tempo** (Effetti › Delay): batti TAP almeno due volte a tempo; il delay segue la suddivisione scelta. Muovendo a mano la manopola del tempo si torna a "tempo libero".
7. **Basi**: in **Studio** tocca **Carica › Traccia audio**, poi ▶. Salti con ±N s (passo 1/3/5/10 s), tocca l'onda per spostarti; con lo **Snap** acceso (barra del loop) − e + vanno di linea in linea della griglia e la testina si ferma solo sulle linee; − e + ingrandiscono l'onda (anche con due dita), *Tutto* la mostra intera, *Segui* tiene in vista il punto d'ascolto. Premi **A** e **B** durante l'ascolto per creare il loop (si attiva da solo), trascina i marker sull'onda per ritoccarli, *Vai ad A* riparte con il pre-roll scelto. Sotto il trasporto le schede **Tempo** (±1 BPM, velocità), **Tonalità** (semitoni, cent, *Porta a 440*) e **Loop** (battute, loop salvati, allenamento), poi il volume della base.
8. **Accordatore**: tocca il diapason in alto e suona una corda alla volta: il pallino va al centro (verde = entro ±2 cent); con lo stroboscopio la ruota si ferma quando la nota è intonata. "Silenzia l'uscita" spegne chitarra e base mentre accordi.
9. **Problemi audio** (non parte, si blocca, la scheda non risponde più): Impostazioni › Diagnosi › **Salva rapporto di diagnosi** e allega il file. Se il motore non risponde per 12 s compare una finestra con il punto esatto del blocco. Il rapporto comprende la **scatola nera** delle ultime sessioni audio (`docs/DECISIONI.md` §7z46): si registra da sola mentre suoni (pause del telefono, interruzioni, messaggi MIDI, istanti dei tocchi sullo schermo, temperatura e batteria; niente audio) e resta sul telefono anche dopo la chiusura dell'app, quindi va bene salvarlo il giorno dopo.
10. **Modalità Live / Setup** (tasto sotto il titolo, o Impostazioni › Modalità): Live mostra la scelta del suono (i global preset, ◀ ▶), tre manopole per ogni NAM, i pedali grandi (tocco = acceso/spento, doppio tocco = modifica, tieni premuto = sposta dentro la sua sezione Pre / Amp / Post) e le scene; in basso Rig, Scene, Performance, Accordatore, Studio, Impostazioni. **Editor** aggiunge ed elimina pedali e scene e salva il preset (gli snapshot non ci sono più: un preset è tutto il suono). **Scene dentro il preset** (fino a 8): ogni scena è un suono completo, cioè ogni manopola e ogni pedale acceso o spento; modelli NAM, IR e ordine dei pedali sono del preset, quindi cambiare scena non ricarica niente. Le modifiche valgono per la scena che si sente, o per tutte con «Tutte le scene»; il tempo battuto resta cambiando scena; il preset si apre sulla prima scena. La striscia delle scene c'è anche nella pagina Rig e nella vista Setup (tocco sulla scena attiva = nome, colore, elimina; + = copia della scena che si sente). Skin **Classic M / Classic F** in Impostazioni › Aspetto (alla prima installazione parte **Classic M**; chi usava Minimal o Notte, tolte dalla scelta, passa a Classic M). Ruotando il telefono si passa all'**interfaccia orizzontale** senza fermare l'audio: barra laterale, targa in alto e pagine disegnate apposta per telefono e tablet (DECISIONI §7z56).
11. **Base da YouTube**: **Studio › Carica › YouTube**, incolla il link (o «Incolla dagli appunti») e tocca **Apri nel Player**. L'app scarica l'audio del video (NewPipeExtractor) e il Player lo tratta come un brano importato: tonalità (semitoni e cent), velocità, forma d'onda, loop A-B, mix con la chitarra. Una casella chiede se **scaricare anche il video**: solo immagini (al massimo 360p, circa 5 MB al minuto), mostrate mute sopra la forma d'onda e tenute a tempo con il Player: seguono velocità, salti e loop A-B, mentre il suono è l'audio elaborato. Una casella chiede se **salvare una copia nell'app** (circa 1 MB al minuto; le basi salvate sono elencate nella stessa finestra, con «Elimina», e si riaprono anche offline); senza, resta in cache solo l'ultimo scarico. Serve per materiale tuo (per esempio le registrazioni della tua band): il regolamento di YouTube non consente di scaricarne i contenuti, e YouTube cambia spesso, quindi se un errore dice che non riesce a ottenere l'audio, aggiorna l'app. «Brani» torna ai file locali.
12. **Registrare**: in **Studio** premi **Registra** (chitarra e, se c'è un brano, base). In una sessione nuova la prima take registra anche la base; in una sessione con tracce la nuova take va sopra quelle esistenti, dalla posizione della testina. «Ampli» su una take la fa passare dall'ampli e dagli effetti attuali. **Misura** (Compensazione del ritardo) con un cavo dall'uscita cuffie all'ingresso della scheda rende le take precise al campione. **Esporta…** salva WAV o M4A dove vuoi. **Video** (in Studio): attiva l'interruttore, concedi la fotocamera, scegli camera, qualità e fps e controlla l'inquadratura nell'anteprima (se è girata, **Ruota 90°**); la registrazione riprende anche l'immagine. Dopo Stop tocca **Guarda**: il video ha già il suono dell'app; se il suono sembra anticipato o in ritardo regola la sincronia con − / + (una volta sola per telefono), se l'immagine non è dritta premi **Ruota 90°** quante volte serve e poi **Salva in Film**. Con un loop acceso (sul brano o sulla sessione) **Rec** registra sul loop: **Un giro** o **Overdub continuo** si scelgono nella barra del loop, sotto l'onda. Il **Metronomo** dà il clic, libero o sui battiti del brano e della sessione; senza brano, con **Loop sul metronomo**, Rec parte da una battuta di conteggio e registra su un loop di battute.
13. **Loop station** (dal vivo, coi piedi): assegna un tasto del controller a **Loop station · LOOP** (MIDI learn, «Impara» nella pagina stessa o «Tasto dedicato» nella Performance). LOOP apre la loop station da qualsiasi pagina (si apre anche dal ⟳ in Studio). Nella pagina scegli lo switch di **REC/PLAY** fra i tasti della pedaliera (predefinito: il primo, il secondo se il primo è LOOP) o con «Impara»: finché la loop station è aperta fa solo REC/PLAY, uscendo torna alla sua funzione. REC/PLAY: registra il primo giro, ripremi per chiuderlo e sentirlo suonare, poi ogni pressione apre e chiude un layer. LOOP: tocco = stop, doppio tocco = cancella, tenuto = esci. Uno switch di **STOP** facoltativo (predefinito: il primo tasto libero; ✕ = nessuno): tocco = stop, tenuto = cancella. Il ruolo dei tasti A, B, C… si sceglie toccandoli. **Looper 1 switch**: assegna un tasto a «Looper 1 switch» (MIDI learn nelle impostazioni, «Impara» nella pagina o un tasto della Performance) e lavora restando nella pagina in cui sei, con le impostazioni già salvate nella loop station: tocco = rec, play, overdub; doppio tocco = stop (l'overdub appena aperto si scarta; un primo giro appena partito si cancella); tenuto 1 s = cancella l'ultimo overdub, a loop fermo cancella il loop; il ⟳ in alto ne mostra lo stato. Nelle impostazioni della pagina (restano salvate): metronomo con conteggio, Overdub / Un giro / Sostituisci, uscita che ferma il loop o lo lascia continuo (Loop continuo), REC/PLAY hold 1 s che cancella l'ultimo overdub. **Salva come sessione** porta il loop in Studio.
14. Il **Buffer** d'uscita è **Auto**: parte basso e sale da solo di un burst se compaiono crepitii (xrun), poi lo ricorda per quella scheda. Puoi fissarlo a 1-4 burst. Se "CPU audio" supera l'80 %, passa ad A2-Lite o riduci gli effetti.

**Latenza minima** (pagina Impostazioni, accanto al buffer): buffer da 1 burst e scorta d'ingresso a zero; entrambi salgono da soli, a piccoli passi, se compaiono crepitii o buchi. Va bene anche sui telefoni senza percorso esclusivo (lì la latenza resta più alta, ma il suono non si rompe).

**Ingresso e deriva.** Fra l'ingresso e l'uscita c'è un ponte (`engine/InputBridge.h`) che misura all'avvio la scorta che serve davvero con quei blocchi, compensa la deriva fra i clock (misurata dai timestamp dei due stream, pochi ppm) con correzioni di velocità inudibili, e nei buchi fa una dissolvenza invece dello scatto. Senza deriva i campioni passano identici. Nella pagina Impostazioni, sotto «Motore»: percorso (esclusivo/condiviso, MMAP), latenza stimata, margine d'ingresso, deriva e buchi; il rapporto di diagnosi riporta tutto, comprese le schede USB collegate.

**44,1 kHz.** Molte schede USB sui telefoni recenti restano a 48 kHz anche se chiedi 44,1 (Galaxy S24 con Zoom H4n o Tascam US-20x20): Android convertirebbe l'uscita e Oboe l'ingresso, e il suono gracchia. L'app apre la scheda alla sua frequenza vera e converte da sé (~0,7 ms in più); sotto «Motore» compare «Scheda a 48000 Hz: l'app converte a 44100 Hz». Se resta una conversione di Android lo dice «Android sta convertendo».

**Memoria per scheda.** Per ogni coppia ingresso/uscita l'app ricorda il modo di avvio che funziona, il buffer e il margine che servono: la volta dopo parte subito giusta (si azzera dopo un aggiornamento dell'app o di Android).

**Se l'ingresso è muto** l'app dice perché: Android che silenzia l'app (un'altra app usa il microfono, accesso al microfono spento), segnale su un altro canale, scheda che manda solo silenzio, nessun dato. **Se la scheda non compare**: collegata via USB ma non offerta da Android come scheda audio (alimentazione, modalità «class compliant», «Disattiva routing audio USB» nelle Opzioni sviluppatore): l'app lo riconosce dai descrittori USB e lo dice.

Consigli: cuffie o monitor collegati alla scheda (non Bluetooth: 150–300 ms di latenza); modalità "esclusivo (MMAP)" indicata in alto = percorso a latenza minima.

## Indicatore di ingresso e regolazione guidata
Il meter **IN** (in alto, nella pagina Impostazioni) cambia colore: barra spenta = troppo basso, normale = giusto, arancione = alto, rossa = clip. Una tacca segna il picco massimo (1,5 s) e un LED resta acceso 2 s dopo un clip. **Toccando il meter** parte la procedura guidata: suoni forte per 5 secondi, l'app misura il picco e propone «Applica (±N dB)» sul gain di ingresso (obiettivo −12 dB di picco). Il picco è misurato dopo il gain di ingresso: se la scheda satura prima, l'app non può vederlo e lo dice.

## Backup
Nella pagina **Impostazioni**, scheda **Backup**: **Esporta** salva un file `.zip` (lo scegli tu dove) con impostazioni, valori degli effetti, preset (global preset e singoli effetti), ordine della catena, mappa MIDI, accordatore, **modelli e IR della Libreria con cartelle e categorie**. **Ripristina…** legge un file di backup: **Unisci** aggiunge file e preset senza toccare i tuoi (a parità di id vince il tuo); **Sostituisci** usa anche impostazioni e preset del backup. Non cancella mai file della Libreria. Dopo il ripristino l'app si chiude: riaprila.

Non è incluso, di proposito: le **sessioni registrate**, la scheda audio scelta, i dispositivi Bluetooth e le latenze misurate (legati a questo telefono). Il formato è documentato nel `README.txt` dentro lo zip (impostazioni per nome, preset JSON, file originali `.nam`/`.wav`), pensato per leggerlo anche da un'altra piattaforma. I modelli di terzi (per esempio da TONE3000) finiscono nel tuo backup come file: tienili per te, rispettandone la licenza.

## Libreria di modelli e IR
Ogni modello `.nam` e ogni IR `.wav` che carichi (da file o da TONE3000) viene copiato nella memoria dell'app, nella «Libreria» (pulsanti nella pagina Amp): i preset li ritrovano sempre e puoi ricaricarli da lì senza cercare il file.

**Cartelle e categorie.** Un download con più file (zip di TONE3000) diventa una cartella col nome del profilo: si apre e si chiude nell'elenco e si elimina in un colpo solo. Ogni file o cartella può avere una **categoria** (Chitarra, Basso, Altro; più di una se serve) e la Libreria si filtra per categoria. La categoria viene dai **tag della pagina TONE3000** al momento del download; non viene mai dedotta dal nome (un «Bassman» è un ampli per chitarra). Senza tag resta «Senza categoria» e la si assegna a mano col pulsante 🏷.

**Elenco leggibile.** La Libreria si apre a tutto schermo. I nomi sono mostrati puliti (senza `.nam`/`.wav` e senza trattini bassi), nelle cartelle si toglie la parte iniziale uguale per tutti i file, c'è la **ricerca** (senza maiuscole né accenti, tutte le parole) e i filtri per categoria vanno a capo invece di tagliarsi. Il file in uso è segnato con ●; una cartella si può **rinominare** (✎) e i preset che la usano continuano a funzionare. I nomi sui file non cambiano: è solo la visualizzazione. Toccando un suono lo carichi **senza chiudere la Libreria**, così puoi provarne altri uno dopo l'altro; per tornare alla home premi Indietro (o ✕).

## Pedale IR
Un blocco della pedalboard con una **IR libera** (file `.wav`, fino a 2 s) che sposti dove vuoi nella catena. Subito dopo il modello è una cassa o il corpo di uno strumento acustico (**Mix 100 %**); in fondo alla catena è un **riverbero a convoluzione** (**Mix 20–40 %**). Ha interruttore, **Mix** (originale ↔ IR), **Livello** (−24…+12 dB) e lo stesso selettore di lunghezza delle IR dei modelli. Il segnale resta mono o stereo com'è; se è stereo i due canali passano nella stessa IR. L'IR si ricorda e fa parte dei global preset; la esportazione delle sessioni la usa. A pedale spento non costa CPU. Limiti: l'IR è mono (un file stereo si riduce a mono) e l'uscita di un riverbero a convoluzione è quindi mono se il segnale era mono.

## Privacy
Nessun dato lascia il telefono se non lo spedisci tu (rapporto di diagnosi condiviso da te, condivisione di una take). Niente account, pubblicità, statistiche d'uso o servizi di segnalazione errori; la rete serve solo alla finestra TONE3000 e allo scarico dell'audio da YouTube, entrambi avviati da te.

## Lingue
L'interfaccia è in **inglese** (lingua di base) e **italiano**. I testi stanno in `app/src/main/res/values/strings.xml` e `values-it/strings.xml` e nel codice si leggono con `T.s(R.string.chiave, argomenti…)`. Per aggiungere una lingua: una cartella `values-xx/strings.xml` con le stesse chiavi e una riga in `res/xml/locales_config.xml`. `python3 tests/check_strings.py` (anche in CI) controlla chiavi, segnaposto e argomenti. Il rapporto di diagnosi resta in italiano. Dettagli in `docs/DECISIONI.md` §7g.

## Se la scheda USB non si avvia

A volte il servizio audio di Android si blocca mentre apre una scheda USB (visto con l'H4): le app non possono ripararlo e di solito serve riavviare il telefono. L'app lo riconosce, riprova una volta, poi lo spiega (scollega la scheda, riavvia, ricollega) e non parte in silenzio sul microfono del telefono. Il rapporto di diagnosi include il motivo dell'uscita precedente e il registro salvato al primo guasto.

## Roadmap
- Foreground service per suonare a schermo spento.
- Accordatore: taratura su registrazioni reali di chitarra e basso.
- Player: loop salvati per brano, playlist, conteggio d'ingresso (count-in).
- Rec: punch-in (sostituire un pezzo di take), metronomo, velocità/tonalità applicate anche alle take.
- Video: ripresa a schermo spento (servizio in primo piano di tipo camera), HEVC opzionale, tocco per mettere a fuoco.
- Calibrazione del livello d’ingresso (dBu) usando i metadati di livello inclusi nei file A2.
- Ricampionamento dedicato per dispositivi che non supportano 48 kHz.
- **iOS / macOS**: `EffectChain`, `NamSlot` e `dsp/` sono C++ portabile senza dipendenze Android. Basta sostituire `AudioEngine` con una render callback Core Audio (`AVAudioEngine` / AudioUnit) e scrivere la UI in SwiftUI; in alternativa Compose Multiplatform per condividere anche l'interfaccia.

## Documentazione

- [`docs/DECISIONI.md`](docs/DECISIONI.md): le scelte tecniche e le licenze, con il perché
- [`docs/ANALISI.md`](docs/ANALISI.md): analisi del progetto, criticità e proposte
- [`docs/COMPATIBILITA-USB.md`](docs/COMPATIBILITA-USB.md): schede, telefoni e prove del driver USB
- [`docs/design/`](docs/design/) e [`docs/tutorial/`](docs/tutorial/): design dell'interfaccia e generatore del tutorial dell'app

## Licenza
L'app è distribuita con licenza **GNU GPL v3**: vedi [`LICENSE`](LICENSE). Include NewPipeExtractor (GPLv3) per la funzione YouTube, quindi l'app nel suo insieme è GPLv3. Fino alla v0.2.0 il codice era sotto licenza MIT (testo in [`LICENSE.MIT`](LICENSE.MIT)); quelle versioni restano MIT. I file e le librerie di terze parti
restano sotto la loro licenza: elenco e testi in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

## Licenze di terze parti
NewPipeExtractor — GPLv3 (con nanojson — MIT, jsoup — MIT, Rhino — MPL 2.0, protobuf-javalite — BSD 3-Clause e desugar_jdk_libs — GPLv2 con Classpath Exception) · NeuralAmpModelerCore — MIT (include il modello `A2.nam` di serie, MIT, in `app/src/main/assets/factory/`) · Eigen — MPL 2.0 · Oboe — Apache 2.0 · Signalsmith Stretch e Signalsmith Linear — MIT · NeuralAudio (NAM parametrici) — MIT, con math_approx — BSD 3-Clause · Big Shoulders, Big Shoulders Stencil e Atkinson Hyperlegible Next — SIL Open Font License 1.1 (scaricati con le licenze in `app/src/main/assets/fonts/`). Gli effetti sono codice originale del progetto (i coefficienti half-band sono calcolati con l'algoritmo pubblico di Valenzuela–Constantinides, lo stesso di HIIR, WTFPL).

## Firma dell'APK

Nel repository non c'è nessuna chiave. Senza configurazione le build sono firmate con la chiave di debug. Per firmare con
una chiave tua (così ogni nuova build si installa sopra la precedente, senza perdere preset e impostazioni) imposta
`NAM_KEYSTORE_FILE`, `NAM_KEYSTORE_PASSWORD`, `NAM_KEY_ALIAS` e `NAM_KEY_PASSWORD` come variabili d'ambiente o nel tuo
`~/.gradle/gradle.properties`. Tieni il keystore fuori dal repository (`*.jks` e `*.keystore` sono nel `.gitignore`).
Il `versionCode` segue il numero di esecuzione della CI.
