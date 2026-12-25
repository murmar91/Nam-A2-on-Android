# Decisioni di progetto

Registro delle scelte fatte durante lo sviluppo, con il perché. Le più recenti in fondo a ogni sezione.

## 1. Motore audio e modelli NAM

- **Oboe 1.11 (AAudio, MMAP esclusivo)**, full-duplex: lo stream di uscita guida la callback, l'ingresso
  si legge senza bloccare (timeout 0). Fasi di "drain" e "cushion" all'avvio per non accumulare latenza;
  `InputPreset::VoicePerformance` (niente AGC); sessione ADPF propria (`engine/PerfHint`, obiettivo = metà del burst, stato visibile: vedi «Latenza minima e ADPF»).
- **NeuralAmpModelerCore v0.6.0 (MIT)** invece di RTNeural: è l'unico che implementa A2
  (head convoluzionale, kernel misti, container "slimmable" con Lite e Full nello stesso `.nam`).
  Compilato con `NAM_SAMPLE_FLOAT` e `NAM_ENABLE_A2_FAST`; come **libreria OBJECT** (da una `.a`
  il linker scarterebbe i registri delle architetture e i modelli A2 non si caricherebbero).
- Default **A2-Lite** (bassa CPU e latenza); due modelli in serie; normalizzazione loudness a −18 dB.
- Real-time: nessun lock/allocazione/log nella callback, parametri atomici letti una volta per blocco,
  scambio dei modelli con puntatore atomico, flush-to-zero dei denormali.

## 2. Licenze: solo permissive

Domanda: con pubblicità o funzioni a pagamento (pedaliera Bluetooth, player audio) si può usare GPL?

- Legalmente sì, la GPL non vieta di vendere né di mettere pubblicità. Però obbliga a pubblicare
  **tutto** il sorgente dell'app: chiunque potrebbe ricompilarla con le funzioni a pagamento sbloccate.
- La GPL è incompatibile con le condizioni dell'App Store di Apple (problema per il porting iOS/macOS).
- **Decisione: solo licenze permissive** (MIT, BSD, Apache, MPL per Eigen, OFL per i font). Esclusi per
  questo Rubber Band (GPL), SoundTouch (LGPL), i plugin GPL (es. molti LV2/Airwindows-derivati GPL).
- Gli effetti sono **scritti da zero** con algoritmi pubblici di letteratura.

## 3. Effetti (codice proprio)

| Effetto | Algoritmo |
|---|---|
| Noise gate | isteresi + hold, inviluppo a doppia costante |
| Compressore | Giannoulis–Massberg–Reiss (ginocchio morbido, detector log). Tre modalità: **Semplice** (Sustain/Level/Blend, ispirato ai pedali OTA), **Avanzato** e **dComp** (stesse tre manopole del semplice, ma con carattere: vedi sotto) (Threshold, Ratio fino a ∞, Attack, Release, Knee, Makeup, Mix parallelo, HPF sul sidechain) |
| Boost | Clean / Treble / Mid / Fat con filtri RBJ |
| Drive | Overdrive (**trasparente**, vedi §7y), Distortion, Fuzz, Tube, Tape; **oversampling 4x** con half-band ellittici polifase (coefficienti calcolati e verificati > 118 dB di attenuazione) |
| EQ | 3 bande RBJ (TDF-II) |
| Chorus | Chorus / Ensemble (3 voci) / Vibrato, interpolazione Hermite, LFO sinusoidale ricorsivo |
| Phaser | 4/6/8/12 stadi all-pass, stereo |
| Delay | Digitale, Analogico (BBD), Nastro (wow/flutter), Reverse; ping-pong; multi-testina (5 schemi); shimmer (+12 nel feedback); **ducking** (§7y); tap tempo con suddivisioni |
| Riverbero | Room/Hall (FDN 8 linee, Householder), Plate (Dattorro), Spring, Shimmer (FDN 8 linee Hadamard con pitch shifter dentro la coda, §7z14) |

Delay e riverberi mantengono le code allo spegnimento. Ogni effetto spento non consuma CPU.

## 4. Interfaccia

- Design neumorfico ("Interfaccia neumorfica generale"), skin Minimal/Notte, tavole in `docs/design/`.
- **Classic M** (tolex nero, oro Plexi, crema) e **Classic F** (tela a griglia, alluminio, spia rossa): stessi componenti e stessi font (tipografia «Palco», §7z30), cambiano i token (`Skin`, `tokensFor`: anche il colore dei titoli, oro o alluminio) più
  quattro adattamenti: trama di fondo ripetuta (`skinTexture`), pannello metallico in alto (`SkinPlate`), pedali smaltati con colore per tipo (stessa tavolozza nelle due skin: gate grigio, compressore arancione, boost rosso, drive verde, NAM oro, chorus turchese, phaser viola, delay bianco crema, riverbero azzurro, EQ grigio chiaro; in Easy il Chorus è viola), spie a gioiello e manopole con scala 0–10.
  Preferenza `skin` (0..3); la vecchia `skin_night` viene convertita al primo avvio. Adattamento dei disegni, non copia pixel per pixel: niente zigrinatura delle manopole né vetro del VU.
- **Board a schede** (da Minimal/Classic M/Classic F "DOPO"): Pre / Amp / Post invece della catena in una riga (che dava righe da 3 e da 4).
  Le schede si ricavano dall'ordine della catena (`Blocks.sections`): Pre = prima del primo NAM, Amp = dal primo
  all'ultimo NAM, Post = dopo l'ultimo; riordinando, i blocchi cambiano scheda. Griglia a 2 colonne con riquadri
  uguali (`BoardTile`): il tocco apre i controlli, il pulsante (`TileSwitch`) accende/spegne (prima il tocco accendeva
  e la pressione lunga apriva). Nella scheda Post il sesto riquadro è «Uscita» (master). Il pot del blend serie
  non c'è; il blend parallelo compare sotto i riquadri della scheda Amp.
- Dalla Board (e da Easy) sono tolti i meter IN/OUT e la riga MMAP/frequenza: stanno in Audio. Restano preset e CPU.
- **Modalità Easy** (preferenza `easy`, default Esperto; si cambia da Audio › Modalità o dal pulsante «Esperto»): suoni = i
  preset globali dell'utente, non preset di fabbrica (senza i suoi modelli NAM non avrebbero senso).
  Le 3 manopole non hanno stato proprio, scrivono parametri veri (`EasyMacros`, testato): Grinta = ingresso di entrambi i
  NAM (−20…+20 dB), Tono = acuti ±12 dB con bassi opposti a metà e EQ acceso, Volume = master (−40…+12 dB); cambiando
  suono si spostano da sole. Effetti: Eco = Delay, Riverbero, Chorus. Barra: Suona, Accordatore, Basi.
- Versione **verticale** (barra in basso) e **orizzontale** (barra laterale, due colonne).
- Implementazione in **Jetpack Compose** senza librerie extra: ombre doppie con `setShadowLayer`,
  manopole con trascinamento verticale e doppio tocco per il default, icone disegnate a codice.
- **Tipografia «Palco»** (§7z30), uguale in tutte le skin: titoli in Big Shoulders (pagine in Big Shoulders Stencil), testi
  in Atkinson Hyperlegible Next, font variabili (OFL) scaricati da `scripts/fetch_fonts.sh`. Gerarchia fissa: titolo di
  pagina (`NeuPageTitle`) › sezione (`NeuSection`) › scheda (`NeuCardTitle`) › sottosezione (`NeuSubTitle`), poi testo e
  righe informative (`NeuMeta`); `NeuLabel` solo per manopole, meter e simili. Un titolo non è mai un'etichetta piccola.
- La rotazione non ricrea l'Activity (`configChanges`): l'audio non si interrompe.
- **Testi che cambiano non spostano niente** (§7z26, §7z28): cifre tabellari in tutta l'app, e ogni numero o scritta che
  cambia mentre si suona ha uno spazio fisso (`Reserve`, parametro `reserve` di `NeuText`/`NeuLabel`/`NeuButton`/`NeuChip`,
  `valueReserve` delle manopole); i chip scelti non si allargano. Regola per le pagine nuove: niente righe che compaiono o
  spariscono mentre si suona (meglio sempre presenti e spente, o sopra un'area di misura fissa), niente
  `SpaceBetween`/`SpaceEvenly` con elementi di larghezza variabile, conferme («tocca di nuovo») al posto di una riga che
  c'è già.

## 5. Player per il play-along

- **Decodifica**: codec di sistema (MediaExtractor + MediaCodec) → nessuna libreria, nessuna licenza;
  copre MP3, AAC/M4A, WAV, FLAC, OGG Vorbis, Opus. PCM 16 bit stereo in RAM a blocchi da 65 536 frame
  (memoria proporzionale al brano, nessuna stima della durata), limite 20 minuti.
- **Riproduzione nella stessa callback** del motore, sommata dopo la catena della chitarra: un solo stream,
  latenza e sincronia invariate.
- **Conversione di frequenza** (es. 44,1 → 48 kHz) con sinc finestrato Kaiser a 48 tap, 256 fasi.
- **Pitch e velocità: Signalsmith Stretch 1.4.0 (MIT)**. Domanda: "il pitch shift è troppo oneroso per
  la CPU?" Risposta misurata: ~2,4 % di un core sul PC di test contro lo 0,2 % della riproduzione normale,
  molto meno di un modello A2-Lite; a valori neutri lo stretcher è escluso. Il calcolo FFT è distribuito
  (`splitComputation`) per non creare picchi nella callback. Il pitch shifter a due testine già usato per
  lo shimmer non era adatto a un mix completo (effetto "ondeggiante").
- **Salti senza picchi di CPU**: si usa `seek()` (copia l'ingresso, nessun calcolo) e si scartano i
  ~90 ms di uscita della latenza dello stretcher, invece di `outputSeek()` che calcola tutto subito.
- **Loop A-B** applicato in lettura (posizione logica periodica) con crossfade di 10 ms prima di B:
  stesso comportamento in modalità normale e con lo stretcher.
- Trasporto: ±1/3/5/10 s, pre-roll 0/1/2/4 s, zoom della forma d'onda (intero, 30 s, 10 s).

## 5b. Basi da YouTube

Il tasto **YouTube** accanto ad «Apri brano» incolla un link (youtu.be, watch?v=, shorts, live, embed, music.youtube.com; anche con `t=`) e lo riproduce con il **lettore incorporato ufficiale** (IFrame Player API in una WebView, origine `https://org.nama2.android/`).

- **Perché non le funzioni del nostro player:** il regolamento di YouTube non consente di scaricare, estrarre o elaborare l'audio dei suoi video; i flussi non sono quindi accessibili al motore. Con YouTube non ci sono tonalità/intonazione, forma d'onda, mix prima del master, né l'uscita scelta dal motore: il video esce dal telefono con il suo audio.
- **Restano quelli dell'API:** play/pausa, posizione, salti ±1/3/5/10 s, velocità (le fasce offerte dal lettore, 25–200 %), volume, **loop A-B** (la pagina invia la posizione ogni 100 ms; al raggiungimento di B l'app chiama seekTo(A): può esserci un piccolo scatto).
- La WebView resta viva se si cambia pagina (la musica continua); «Brani» chiude YouTube e torna ai file locali. Solo https e solo host YouTube nella WebView. Alcuni video non permettono l'incorporamento (errori 101/150): l'app lo dice. Gli errori 152/153 invece sono del lettore, non del video (YouTube non riceve l'origine dell'app): per questo la pagina usa l'host `youtube-nocookie.com`, `referrer` esplicito e i cookie di terze parti attivi nella WebView, parte da sola (`autoplay`) e, se entro 12 s non risponde, mostra cosa è successo (rete, console della pagina, stato) con «Riprova» e «Apri in YouTube». Le stesse righe vanno nel rapporto di diagnosi.
- Non verificato su telefono finché non c'è la build.
- **In questa copia pubblica** questo lettore incorporato non c'è più: il tasto YouTube apre il video nel motore del Player (§7z34).

## 5c. Registrazione (pagina Rec)

Pagina **Rec** nella barra (anche in Easy, quarta voce) e tasto **Registra** nel Player. Tre usi, una sola struttura:
ogni registrazione è una **sessione** con una base facoltativa e una o più **take**; ogni take salva insieme la
**chitarra diretta (DI)** e quella **elaborata** (uscita di NAM + effetti).

1. *Chitarra effettata*: Rec senza brano nel Player → esporta «Solo chitarra».
2. *Base + chitarra*: Rec (o Registra nel Player) con un brano aperto → la prima take registra anche la base, esattamente
   come la si sente (velocità e tonalità di quel momento) → esporta «Mix completo».
3. *Mini-DAW*: le take successive si registrano **ascoltando la sessione** (sovraincisione dalla posizione della testina);
   volume, mute, solo per traccia; **Ampli** fa passare la DI di una take dall'ampli e dagli effetti **attuali** al posto
   della chitarra dal vivo: si cambia suono e si riascolta senza risuonare. Le take possono anche essere esportate separate.

**Motore** (`cpp/rec/`, provato sul PC in `tests/host/rec_tests`, anche ASan/UBSan e TSan):
- `Recorder`: la callback copia DI, chitarra elaborata e base, presi nella stessa callback, in code senza lock (10 s di margine);
  un thread scrive WAV float a 32 bit e aggiorna l'intestazione ogni secondo (app chiusa di colpo = file leggibile; al riavvio
  la take viene recuperata e l'intestazione riparata). Zero allocazioni nel thread audio. In sovraincisione parte solo quando
  la sessione avanza davvero: il primo campione corrisponde alla posizione salvata.
- `SessionPlayer`: le tracce restano su disco; un thread le carica a pezzi da 8192 frame (~2,4 s avanti) in tempo di sessione;
  la callback legge con un seqlock (atomici rilassati, TSan pulito), senza I/O. Se un pezzo manca la testina **si ferma**
  invece di andare fuori sincrono. Dissolvenze di 5 ms su avvio, pausa e salti. Una sessione registrata a un'altra frequenza
  (es. H4n a 44,1 kHz, telefono a 48) non suona e lo dice.
- **Velocità e tonalità bloccate**: dopo la prima take la base è un file registrato, quindi non cambiano più (scelta dell'utente:
  cambiarle dopo manderebbe fuori tempo o fuori tonalità le take). Per cambiarle: nuova sessione.
- **Latenza**: la chitarra arriva tardi di uscita + ingresso rispetto a ciò che si sente. Ogni take salva il ritardo e lo toglie in
  lettura (non distruttivo). Valore stimato dal sistema oppure **misurato** (`LatencyProbe`: 8 clic, soglia sul rumore + massimo
  della correlazione con il clic, mediana; esatto al campione nei test, anche con segnale debole o invertito; misure sparse =
  «non riuscita», nessun numero inventato), salvato per scheda d'uscita e frequenza. Ritocco della sessione ±1 ms.
- **Esportazione** (`Renderer`): su un thread normale con una **copia** della catena (parametri, ordine, modelli NAM: il JSON
  dell'ultimo caricamento resta in memoria), quindi il suono dal vivo non viene toccato; identica alla catena dal vivo nei
  test. WAV 24 bit oppure **M4A (AAC 256 kbit/s)** con il codificatore di Android. **Niente MP3**: i codificatori disponibili
  (LAME, Shine) sono LGPL e non rientrano nelle licenze permissive. Tracce separate = una cartella scelta dall'utente.
- Chiamata, spegnimento, scheda staccata, chiusura dalle recenti: la take viene chiusa e salvata prima che il motore si fermi.
- Le basi di YouTube **non** si possono registrare (audio non accessibile e non consentito).
- Spazio: ~58 MB al minuto con base (WAV float); sotto 300 MB liberi non si parte, sotto 75 MB la registrazione si ferma da sola.

### Video (ripresa insieme alla take)

Richiesta: un video con tutto l'audio (base + chitarra, ciò che si sente in cuffia) e qualità decente, usando la camera.

- **Perché non l'app Fotocamera di sistema:** registra con il suo microfono e non accetta l'audio del nostro motore; con la scheda USB
  collegata sentirebbe al massimo la chitarra pulita. Per questo la ripresa è **dentro l'app con CameraX** (Apache 2.0), senza audio.
- **Il suono è quello del motore.** La take registra già base e chitarra elaborata alla stessa qualità; il video è solo immagine. A fine
  ripresa l'app fa il mix della sessione (Renderer, copia della catena), lo codifica AAC (`M4aEncoder`, ora con salto, limite e silenzio
  iniziale) e lo unisce al video con `MediaMuxer`. **Il video non si ricodifica** (campioni copiati, rotazione ripetuta): niente perdita e
  pochi secondi di lavoro, anche in 4K.
- **Avvio:** parte prima la camera; solo quando conferma (evento Start) parte l'audio. Così si conosce la differenza fra i due avvii e
  il suono arriva sempre dopo l'immagine, mai prima.
- **Sincronia:** il Recorder nativo salva l'orologio monotono (µs) del primo blocco registrato; `System.nanoTime()` dell'evento Start della
  camera è lo stesso orologio (CLOCK_MONOTONIC). Ritardo del suono = (primo campione − avvio camera) + **metà del ritardo della take**
  (uscita) + 80 ms (tempo fra evento Start e primo fotogramma, stima) + ritocco dell'utente. Positivo = silenzio davanti al suono,
  negativo = si toglie l'inizio del suono. Il ritocco (−500…+500 ms) è l'unico dato che dipende dal telefono: si regola una volta
  guardando il video e resta salvato. `VideoSync`, `VideoSettings` e i campi della take sono puri e provati (`VideoSyncTest`).
- **Qualità:** 4K / 1080p / 720p fra quelle offerte dalla camera (altrimenti la più vicina); 24 fps solo con un intervallo fisso 24–24
  nelle `CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES`, 30 sempre; 60 escluso. Codec predefinito di CameraX (H.264: si apre e si condivide
  ovunque). La camera frontale **non è specchiata** nel file: per un chitarrista specchiare scambierebbe mano del manico.
- **Camera accesa solo quando serve:** anteprima della pagina Rec aperta, o durante la ripresa. Durante la ripresa non si cambia mai la
  configurazione (si fermerebbe); se la camera si ferma (app in secondo piano, spazio) si ferma anche l'audio e la take si salva col
  video che c'è. Un video non chiuso entro 15 s lascia la take solo audio. Ripresa rimasta a metà dopo un arresto brusco: scartata.
- **Permessi:** solo `CAMERA` (nessun `RECORD_AUDIO` in più; il video non porta con sé il microfono). Salvataggio con MediaStore in
  `Movies/NAM A2 Jam` (fino al §7z63 `Movies/NamA2OnAndroid`), senza permessi di archiviazione.
- **Da provare sul telefono (non verificabile qui):** compilazione di CameraX in CI, avvio/arresto della camera, sincronia (valore del
  ritocco su S24), 4K con base e overdub a lungo (calore, interruzioni audio), rotazione del telefono, frontale, passaggio ad altra pagina o app durante la ripresa.

### dComp (compressore a pedale con carattere)

Terza modalità del compressore (`kCompMode` = 2; 0 semplice e 1 avanzato restano com'erano, quindi i preset salvati non cambiano).
Nome volutamente generico: è una ricostruzione da principi generali dei compressori a pedale a circuito OTA, **non** la copia di un
prodotto e senza nomi di marchi nell'app. Stesse manopole del semplice (Sustain, Level, Blend), niente soglia né rapporto da regolare.
Cosa la distingue (`dsp/DComp.h`, provata in `tests/host/dsp_tests`):
- rivelatore di picco, riduzione di guadagno con **due velocità in parallelo** (attacco 3,5 e 16 ms; rilascio 55 e 260–680 ms):
  la botta della pennata passa (a 3 ms è applicato il 31 % della riduzione, nel semplice il 55 %), poi la nota si siede; dopo lo stop resta
  il 73 % della riduzione a 50 ms, il 29 % a 400 ms, il 7 % a 1,2 s;
- Sustain: soglia da −8 a −46 dB, rapporto da 4 a 18:1, ginocchio largo (18 dB); volume compensato al 90 %;
- stadio d'uscita che satura in modo dolce e asimmetrico, tanto più quanto più si comprime (armoniche da −44 a −27 dBc fra Sustain 0 e 1,
  a Level 0 dB), con blocco della continua e alti che scendono un poco con la compressione.
Limite: non ho il pedale né registrazioni di riferimento, quindi i numeri vengono da dati generali del circuito e vanno tarati all'orecchio.

## 6. Accordatore

- **Dove gira**: il thread audio copia solo l'ingresso grezzo (prima di guadagno ed effetti) in un ring
  buffer lock-free di store atomici; un thread dedicato, attivo solo con l'accordatore aperto, decima a
  ~24 kHz e analizza ogni 40 ms. Nessun costo quando è chiuso. Mute dell'uscita con rampa di 10 ms.
- **Cromatico**: YIN per la nota, poi frequenza della **fondamentale** misurata nello spettro (DFT a
  frequenza continua, finestra di 8 periodi). Motivo misurato: su una corda reale le armoniche sono
  crescenti (inarmonicità) e YIN da solo leggeva 1-2 cent crescente; con la misura sulla fondamentale
  l'errore resta entro 0,5 cent da B0 a E6.
- **Diagnosi sul telefono**: la pagina mostra livello, frequenza, secondi di audio disponibili, analisi al
  secondo e durata dell'analisi. Un pulsante registra 10 s dell'ingresso grezzo (esattamente ciò che analizza
  l'accordatore) e lo salva come WAV float a 32 bit, con nel commento app, La4, ingresso, frequenza e telefono:
  il file si fa passare nello stesso motore sul PC.
- Riferimento: le cifre di precisione vengono da corde sintetiche; la taratura fine su chitarre reali è
  ancora da fare.

## 7. Pedalboard, preset e MIDI

- **Ordine dei blocchi**: 11 blocchi (9 effetti + 2 NAM) in una permutazione libera, impacchettata in un
  intero a 64 bit (4 bit per blocco) e passata al thread audio con un solo atomico. Un ordine non valido
  viene rifiutato. Il cambio mentre suona fa una dissolvenza di 5 ms in uscita e in entrata (i blocchi
  cambiano posizione fra le due), così non ci sono click. Con l'ordine predefinito l'uscita è identica
  bit per bit alla vecchia catena fissa (verificato confrontando i due motori).
- **Mono/stereo**: i blocchi mono (Gate, Comp, Boost, Drive, NAM, EQ) lavorano su un canale; il primo
  blocco stereo acceso (Chorus, Phaser, Delay, Riverbero) apre lo stereo. Un blocco mono dopo uno stereo
  riceve (L+R)/2: far girare i NAM due volte (L e R) raddoppierebbe la CPU, e un ampli vero è mono.
  Blocchi spenti non fanno passare a mono il segnale.
- **Due NAM**: blocchi separati, spostabili ognuno dove vuoi. Solo quando sono affiancati compare il
  collegamento: *serie* `out = (1−b)·primo + b·(primo→secondo)` (b = 1 predefinito = comportamento
  storico) oppure *parallelo* a potenza costante `cos(bπ/2)·primo + sin(bπ/2)·secondo`. In parallelo un
  NAM spento o vuoto non manda il dry: passa solo l'altro (interpolazione fra i quattro stati, niente salti
  accendendo/spegnendo). Due blend distinti (serie, parallelo) per non ritrovarsi "solo il secondo"
  passando da serie a parallelo.
- **Valori per tipo** (Drive e Boost): cambiando tipo i valori del tipo lasciato vengono messi da parte e
  ripresi quelli del nuovo (predefiniti la prima volta). Salvati nelle preferenze e nei preset.
- **Preset**: tre livelli. *Effetto*: solo i parametri del blocco tranne l'interruttore (caricarlo non
  accende/spegne). *Pedalboard*: tutti i blocchi, collegamento NAM, ordine, memorie per tipo; non tocca
  modelli, ingresso, master, normalizzazione. *Globale*: tutto, con i riferimenti ai file `.nam` (URI con
  permesso persistente) e Lite/Full; un modello già caricato non viene ricaricato (cambio preset veloce).
  I parametri mancanti in un preset vecchio tornano al predefinito. JSON in `files/presets/` (un file per
  tipo, scrittura atomica), con un JSON minimo proprio in Kotlin puro: testabile senza Android.
- **MIDI**: `android.media.midi`. USB e dispositivi già visibili si aprono da soli; i Bluetooth LE si
  cercano senza filtro (il servizio GATT BLE-MIDI `03B80E5A-…` si controlla nei risultati), con in più gli associati
  e i già collegati; un client GATT nostro verifica il servizio, poi `MidiManager.openBluetoothDevice` li apre
  (l'ultimo usato aspetta in autoConnect: all'avvio, dopo una perdita, alla riaccensione del Bluetooth; §7z16). Permessi: `BLUETOOTH_SCAN`
  (neverForLocation) e `BLUETOOTH_CONNECT` da Android 12, posizione su Android 10–11.
  Decodifica propria (running status, real-time intercalati, SysEx ignorati). Tasti: *a ogni pressione*
  (momentanei 127/0), *a ogni messaggio* (levette 127/0 o "sempre 127"), *segue il valore*. Il MIDI learn
  sceglie da solo: se entro 1,5 s arriva il rilascio il tasto è momentaneo, altrimenti a levetta.
  Assegnazioni da CC, note o Program Change (un PC è una pressione, §7z17). Program Change n → n-esimo preset
  globale, se non è assegnato a un'azione. Anti-rimbalzo 60 ms (alcuni controller BT duplicano).
- **Compilazione**: Kotlin non è compilabile qui per Android; tutto il codice Kotlin dell'app è stato
  controllato con il compilatore Kotlin 2.0 contro sagome (stub) delle API Android/Compose usate, e la
  logica pura gira nei test JUnit (`app/src/test`). I controlli specifici di Compose (chiamate
  @Composable fuori contesto) li fa solo la build vera.

### Caricamento da TONE3000
- Pulsante **Da TONE3000** accanto a *Carica .nam*: finestra a tutto schermo con un WebView sul sito
  (solo https; la pagina `Indietro` torna alla navigazione precedente, poi chiude). Nessuna chiave API:
  l'utente naviga e accede come in un browser, e quando parte un download l'app lo intercetta
  (`DownloadListener`), lo scarica con i cookie della sessione e lo carica sullo slot scelto.
- Accettati `.nam` singoli e `.zip` (tutti i `.nam` contenuti; se più d'uno si sceglie). Download `blob:`
  gestiti con un piccolo ponte JavaScript. Limiti: 64 MB per modello, 160 MB per zip, 2000 voci;
  nomi file ripuliti (niente percorsi). Il contenuto deve essere JSON (un `.nam` lo è), il resto è rifiutato.
- I file stanno in `filesDir/tone3000/<hash>/<nome>.nam`: i preset globali che li citano li ritrovano.
- Il permesso **INTERNET** serve solo a questa finestra; l'audio e il resto dell'app non usano la rete.
- Limite noto: Google blocca l'accesso dentro i WebView; con account email/password funziona.
  Alternativa più solida (da fare se serve): API ufficiale TONE3000 (OAuth con PKCE, `select_tone`),
  che richiede un `client_id` registrato e per uso non commerciale è gratuita.

## 7b. Diagnosi automatica dei problemi audio

- **Registro del motore** (`engine/DiagLog`): ogni operazione di controllo (tentativo d'apertura, apertura di
  uscita/ingresso con dispositivo, frequenza, canali, modo esclusivo/condiviso e burst, avvio, arresto, chiusura,
  errori e scollegamenti segnalati dal sistema) con l'ora. Mai dal thread audio. Più la **fase corrente**
  (stringa statica + istante d'inizio, leggibile senza lock): dice dove si è fermata un'operazione bloccata.
- **Registro dell'app** (`diag/AppLog`, file `diagnostica.log` ≤ 300 KB): ciclo di vita, schede collegate e
  scollegate, richieste di avvio/arresto con durata ed esito, crash Kotlin. Sopravvive alla chiusura. Un file
  "operazione in corso" scritto prima di ogni avvio/arresto rivela al riavvio un'operazione rimasta a metà.
- **Watchdog**: avvio/arresto senza risposta per 12 s → finestra "Il motore audio non risponde" con la fase,
  "Salva rapporto" e "Chiudi l'app" (uccide il processo: unico modo di liberare una chiamata bloccata nel sistema).
- Il mutex di controllo del motore è a tempo (4 s): una chiamata bloccata nel sistema audio non blocca per
  sempre le successive, che rispondono con un errore chiaro. L'arresto alla chiusura non gira più sul thread principale.
- **Rapporto** (Audio › Diagnosi, e "Salva rapporto" nella finestra d'errore): versione, telefono, stato e
  statistiche del motore, tutte le periferiche audio con tipo/frequenze/canali, i due registri e il logcat del
  processo (un'app legge i propri log senza permessi). File di testo salvato dove sceglie l'utente.

**Esiti dei primi rapporti sul telefono (28/10):**
- *Scheda USB bloccata dopo la chiusura:* con lo swipe dalle recenti Android uccide il processo senza `onDestroy` (nei rapporti non compare mai «Chiusura dell'Activity»): gli stream restavano aperti e la H4 rispondeva `ErrorDisconnected` a ogni apertura finché non si riavviava il telefono (anche un altro player si bloccava: il guasto è nel sistema audio). `EngineGuardService` (stopWithTask=false) riceve `onTaskRemoved` e ferma il motore (attesa max 3 s). Da verificare sul telefono: nel rapporto deve comparire «App tolta dalle recenti: arresto del motore» e «Motore fermato … in N ms».
- *Swipe dalle recenti:* ora nel registro compaiono «Chiusura dell'Activity (definitiva: true)» e «App tolta dalle recenti: arresto del motore … in 3 ms»: il servizio viene chiamato.
- *Chiamata in arrivo con la H4 aperta (28/10 19:14):* la H4 si presenta come «cuffia USB», quindi Android ci sposta suoneria e conversazione mentre l'app la tiene in esclusiva (MMAP). Dopo la chiamata l'arresto ha impiegato 10,5 s, la scheda è sparita dall'elenco dei dispositivi e torna solo riavviando il telefono. Ora l'app ascolta la **modalità audio del telefono** (`OnModeChangedListener` da API 31, più un controllo ogni 300 ms; nessun permesso): appena esce da «normale» (squillo, chiamata, VoIP) chiude gli stream; alla fine della chiamata riparte da sola (se l'app è in primo piano, altrimenti al ritorno). Durante una chiamata l'avvio è rimandato e i tentativi automatici dopo un distacco sono sospesi. Il rapporto riporta la modalità audio.

## 8. Verifiche

- `tests/host/dsp_tests`: effetti (compreso dComp: botta, rilascio a due velocità, saturazione), catena completa, stabilità, 400 combinazioni casuali di parametri.
- `tests/host/player_tests`: resampler, salti, loop, pitch, velocità, fine brano, decodifica in corso,
  zero allocazioni nel thread audio, scambio brano concorrente, CPU.
- `tests/host/rec_tests`: WAV (float/24/16 bit, letture fuori dai bordi, riparazione), registratore (tre tracce allineate,
  attesa della sessione, zero allocazioni), sessione (allineamento con inizio e latenza, salti, mute, ri-amplificazione,
  fine, frequenza diversa, cambi di layout con l'audio attivo), misura della latenza, esportazione (mix, catena separata).
  Il Recorder espone anche l'istante di partenza (orologio monotono) usato per allineare il video.
- `tests/host/tuner_tests`: precisione cromatica da B0 a E6 a 44,1/48/96 kHz (verificata su 16 semi casuali), silenzio e
  rumore, tenuta della lettura, cambio di nota, registrazione di diagnosi, concorrenza, zero allocazioni nel thread audio, CPU.
- AddressSanitizer + UBSan e ThreadSanitizer in CI; `tests/check_params.py` allinea parametri, blocchi,
  statistiche, stato del player, accordatore e funzioni JNI tra C++ e Kotlin.
- `app/src/test` (JUnit, `./gradlew testDebugUnitTest`): blocchi e spostamenti, memoria per tipo, preset
  di effetto/pedalboard/globali, archivio su disco, JSON, decodifica MIDI, MIDI learn e azioni, sessioni di registrazione,
  sincronia e scelte del video (`VideoSyncTest`), download dei modelli (nomi, zip, reindirizzamenti), nomi dei dispositivi audio.
- `tests/host/ir_tests` (convoluzione, WAV, ricampionamento) e `tests/host/utf_tests` (testo del ponte JNI).

## 7c. Suoni di serie, video e latenza (dalle prove sul telefono)

- **Suoni di serie.** Al primo avvio, se non c'è nessun preset globale e nessun modello caricato, l'app copia in `filesDir/factory/` il modello `A2.nam` di NeuralAmpModelerCore (MIT, incluso in `assets/factory/amp_a2.nam`) e crea tre preset globali che lo usano nello slot 1: «Amp A2 · base», «più grinta» (+8 dB sul drive), «eco e riverbero». Così la modalità Easy suona subito. Si fa una sola volta (`factory_v2`): chi li cancella non li ritrova. Con l'app vuota si caricano subito; se c'è già un preset o un modello (aggiornamento, prove fatte) vengono solo aggiunti all'elenco, senza cambiare il suono attuale (nella v1 in quel caso non succedeva nulla e la modalità Easy restava vuota). Il modello non ha metadati sull'apparecchio: è quello usato per i test del progetto, non una cattura di un ampli noto; si può sostituire caricando un altro `.nam` e risalvando il preset.

- **Rotazione del video (a quarti di giro, senza ricodifica).** «Ruota 90°» prima di riprendere (anteprima, `VideoSettings.turns`, ricordato come le altre scelte) e nella finestra del video dopo la ripresa (`Take.videoTurns`, salvato nella sessione, riletto anche da sessioni vecchie come 0). Il file finale ha `setOrientationHint(rotazione della camera + 90° × quarti)` (`VideoTurn.total`): i campioni video passano intatti, quindi nessuna perdita e nessun riavvio della camera. Nell'anteprima la vista è ruotata (con larghezza e altezza scambiate per i quarti dispari, così sta nel riquadro); nella finestra il file pronto resta mostrato girato della differenza (`videoFileTurns`). **Nessuna elaborazione mentre si ruota** (31/10, dalla prova: 270° erano 3 rielaborazioni): la scelta vale come anteprima e il montaggio si rifà una sola volta quando si preme Salva in Film o Condividi (`saveVideo(share, turns)` + `pendingSave`, parte da solo appena il file è pronto); con Chiudi la rotazione si ricorda nella take senza elaborare. La messa a punto della sincronia invece rifà il montaggio dopo una pausa, perché si giudica guardando il risultato. La rotazione non entra nella chiave della cache del mix né in quella del suono AAC (`aacCache`): ruotando si rifà solo il montaggio, non la codifica. Durante la ripresa il tasto è disattivato (il valore vale alla fine della ripresa). Preferenze: il campo in più si aggiunge alla riga salvata; le righe a 5 campi delle versioni precedenti si leggono ancora. Da provare sul telefono: fedeltà dell'orientamento nelle app che leggono il file (Galleria, WhatsApp, editor), anteprima con camera frontale.

- **Latenza minima e ADPF (dalle prove con l'H4 e dai glitch ogni tanto).** (1) *ADPF c'era già*: `setPerformanceHintEnabled(true)` di Oboe; ma Oboe dà come obiettivo l'intero tempo del burst (la CPU può restare lenta finché la callback non è al limite) e non dice se la sessione si è aperta, quindi non si sapeva se funzionasse. Ora la sessione è nostra (`engine/PerfHint`, `APerformanceHint_*` caricate a runtime da libandroid.so, API 33+, aperta dal thread audio nei blocchi di avvio in silenzio, chiusa dopo la chiusura degli stream) con **obiettivo = metà del burst** (`LatencyPolicy::adpfTargetNanos`, min 200 µs) e durata riportata a un burst intero come fa Oboe; quella di Oboe è spenta (due sessioni sullo stesso thread no). Stato (`Stat.ADPF`: 1 attiva, 0 non aperta, < 0 codice) in pagina Audio, nel rapporto e nel registro all'arresto («Sessione: cuscinetto…, ADPF…, buchi…, xrun…»). La frazione 0,5 è una stima da tarare sul telefono guardando carico CPU e buchi. (2) *Latenza minima* = interruttore accanto al buffer: buffer forzato a 1 burst (la scelta 1-4 dell'utente torna quando si spegne) e **cuscinetto d'ingresso adattivo**: di norma l'uscita lascia accumulare 1 burst d'ingresso dopo lo svuotamento (nessun buco a regime); in Latenza minima si salta solo se l'ingresso ha già un blocco intero pronto (`needCushion`), e se poi compaiono **3 buchi** (`shouldRaiseCushion`) il cuscinetto torna a 1 burst, una volta sola, con circa 4 ms di silenzio. Così all'avvio non è mai peggio di prima e la scelta dipende dalla fase reale dei due stream, non da un valore fisso. Cambiare l'interruttore a motore acceso rifà la scelta (`mReprime`, ~4 ms di silenzio). La disponibilità dell'ingresso in MMAP è a blocchi interi: per questo non c'è un margine in frame, solo prova e ritorno. (3) *Non fatto*: 96 kHz (le schede di fascia media non lo gestiscono), affinità dei core (rischiosa; ci pensa ADPF). Test su PC: `latency_tests` (regole pure, anche con ASan/UBSan in CI). Da provare sul telefono: guadagno reale con «Misura» (atteso fino a ~2 ms), buchi su sessioni lunghe con video e accordatore accesi, effetto di ADPF su carico CPU e glitch.

- **Sincronia video/suono: passo dei tasti − / + a 5 ms** (prima 10, troppo grosso per la messa a punto fine). Costante `VideoSync.NUDGE_STEP_MS`; limiti ±500 ms invariati; i valori già salvati (anche multipli di 10) restano validi.

## 7d. Scheda USB che non si avvia: il sistema audio di Android si blocca (31/10)

**Cosa si è visto.** Due volte, solo con l'H4 (mai con la Tascam): ogni tentativo di avvio finisce in `ErrorDisconnected`, nel logcat compaiono `requestStart ... error = -881/-899 (stream was probably stolen)` e `onServiceDied: media.audio_flinger/audio_policy`. Dopo il riavvio del telefono funziona sempre. Il guasto è nel processo `audioserver` di Android, non nell'app: il nostro logcat non lo vede dall'interno.

**Cosa fa l'app adesso.**
- Con una scheda USB scelta, uno stream aperto su un dispositivo diverso (microfono/altoparlante del telefono, perché la scheda è sparita dall'elenco) è un **fallimento**, non un «riuscito». Con dispositivi del telefono nulla cambia.
- Dopo 2 eventi «di sistema» (ErrorDisconnected o dispositivo diverso) l'avvio si ferma (prima erano 7 tentativi, 17+ s); pausa di 1,5 s tra i tentativi dopo un evento di sistema. Regole pure in `LatencyPolicy.h`, con test.
- Un solo nuovo tentativo automatico: salva il registro del motore e il logcat in `logcat-anomalia.txt`, attende 2,5 s, rilegge la scheda per nome, riprova.
- Se fallisce ancora, finestra chiara: «La scheda USB non risponde», spiega che è il servizio audio di Android, che le app non possono ripararlo e che serve riavviare il telefono (scollega, riavvia, ricollega). I dettagli tecnici restano sotto, con Copia/Salva rapporto.
- Il rapporto contiene ora `ApplicationExitInfo` (come sono finiti i processi precedenti: crash, ANR, chiuso dal sistema; Android 11+) e il logcat salvato alla prima anomalia.

**Limite onesto.** La causa vera sta nel sistema (audio HAL/USB di Android o firmware della scheda). Per scoprirla servono prove fuori dall'app: `adb bugreport` o `adb logcat -b all` subito dopo un guasto (mostra quale componente cade), una prova dell'H4 con un'altra app, la verifica del firmware e della modalità USB dell'H4. Se è un difetto di Samsung/Android l'app può solo evitare ciò che lo provoca, una volta identificato.

## 7e. IR (cabinet) nella pagina del modello NAM (1/11)

**Dove.** Dentro ogni slot NAM, subito dopo il modello (non come blocco a sé nella pedalboard): chi carica la cattura di una testata aggiunge la cassa nello stesso posto e con lo stesso gesto del file. Se un giorno servirà come riverbero a convoluzione si potrà aggiungere un blocco riordinabile. Con i due NAM in serie o in parallelo ognuno ha la sua IR (applicata all'uscita del proprio modello).

**Come.** `dsp/Convolver.h`: convoluzione a partizioni uniformi da 128 campioni (FFT 256 radix-2, overlap-save) con la **prima partizione calcolata nel tempo**: latenza aggiunta zero, perché le partizioni FFT dipendono solo da blocchi di ingresso già completi. Nessuna allocazione né lock in `process()`: tutto si alloca nel thread di controllo (`setIr`). Costo misurato: 1 s di IR a 48 kHz ≈ 1–3 % di un core; un cabinet da 100 ms è trascurabile. `engine/Handoff.h` consegna il filtro al thread audio con lo stesso protocollo lock-free di `NamSlot` (il vecchio si libera solo dopo la conferma dello scambio).

**File.** `dsp/IrLoader.h`: WAV in memoria (PCM 8/16/24/32, float 32/64, extensible; file interrotto letto fin dove arriva) → mono (media dei canali) → ricampionamento sinc Blackman alla frequenza del motore → silenzio iniziale tolto (sotto −60 dB del picco) → **limite 1 s** con dissolvenza coseno sull'ultimo decimo → **energia unitaria** (livello simile all'IR spenta; poi manopola ±12 dB). Il file sorgente resta in memoria: se cambia la frequenza del motore (altra scheda) la IR si rifà da sola in `startAttempt`. Stereo → mono scelto dall'utente (le casse da chitarra sono mono); lo stereo vero si potrà aggiungere dopo.

**Parametri** (in fondo, quindi i preset vecchi restano validi): `AMP1_IR_ON/AMP1_IR_DB/AMP2_IR_ON/AMP2_IR_DB` (75–78, default acceso/0 dB; contano solo con una IR caricata). Entrano nei blocchi NAM (preset di pedalboard); il **file** fa parte del preset globale (`irUri`, `irName` accanto a `uri`): applicando un preset senza IR la IR si toglie. Accensione/spegnimento con dissolvenza; da spenta non consuma CPU e riparte da memoria azzerata. L'esportazione (catena separata) usa le stesse IR (`ChainSpec.ir`).

**Da provare sul telefono:** differenza di livello con e senza IR su casse diverse, IR molto lunghe (carico CPU con due modelli A2-Full), cambio di IR mentre si suona (per ora senza dissolvenza fra le due: un breve scatto è possibile), IR a 44,1/96 kHz contro un motore a 48 kHz.

## 7f. Analisi del progetto e correzioni (2/11)

Analisi completa di motore, app e interfaccia (sul codice: senza telefono né SDK Android qui). Il documento con tutte le osservazioni e le proposte è `docs/ANALISI.md`. Corretto subito:

- **App che si chiudeva a ogni avvio** se il brano del Player non era più leggibile (permesso perso: file spostato, app di origine aggiornata). Il brano salvato si riapre da solo e la `SecurityException` non era gestita → crash in apertura, ogni volta. Ora: messaggio, brano dimenticato. Il decoder non scambia più l'annullamento (nuovo brano scelto) per un errore e non va in crash su buffer nulli del codec.
- **ANR possibili**: buffer/«Latenza minima», dimensione A2 all'apertura e chiusura del brano chiamavano il motore dal thread principale; durante un avvio lento (fino a ~10 s con la scheda che non risponde) l'interfaccia si bloccava. Ora vanno su un thread in background (il buffer legge sempre l'ultima scelta; la chiusura del brano sta nella stessa coda delle aperture, l'ordine resta giusto). Dopo ogni avvio il buffer si riallinea.
- **Interfaccia su «acceso» senza suono**: dopo qualche minuto in secondo piano Android ferma il servizio di guardia, che chiude gli stream. Il controllo periodico ora se ne accorge (stato 0 con motore «acceso»), salva un'eventuale take e riavvia al ritorno nell'app. Se l'Activity viene ricreata con il motore acceso, l'interfaccia si allinea.
- **Scelte perse durante un avvio**: canale/ingresso/uscita cambiati mentre il motore era occupato non venivano applicati; ora il riavvio resta in coda.
- **Backup**: con `allowBackup` le registrazioni (WAV float e video in `files/rec`) superavano subito il limite di 25 MB del backup su Google Drive, e oltre quel limite Android non salva nulla (nemmeno preset e impostazioni). Ora `rec/` e i registri di diagnosi sono esclusi dal backup nel cloud; nel trasferimento diretto a un telefono nuovo le registrazioni passano. Escluso anche il segnalibro «operazione in corso» (sul telefono nuovo farebbe credere a un blocco).
- **CI**: gli artefatti restavano 90 giorni e lo spazio si è esaurito («Artifact storage quota has been hit», 1/11). Ora APK 7 giorni, AAB 14, senza ricompressione. Gli artefatti vecchi occupano ancora spazio finché non scadono o si cancellano.
- **Testo fra C++ e Kotlin**: `NewStringUTF`/`GetStringUTFChars` usano il Modified UTF-8. Un nome di modello con un'emoji faceva abortire l'APK di debug (CheckJNI) e un percorso con un'emoji non corrispondeva al file. Ora conversione a mano UTF-8 ↔ UTF-16 (`jni/Utf.h`, con test).
- **Modello sbagliato**: un file che non è un .nam dava il messaggio tecnico di nlohmann in inglese; ora «Il file non è un modello .nam».
- **Scarico da TONE3000**: i reindirizzamenti si seguono a mano e a ogni passo i cookie sono quelli del browser per quell'indirizzo (prima gli stessi cookie del sito andavano anche agli host di destinazione); il ponte JavaScript accetta dati solo per un download partito dall'app, non da qualsiasi pagina aperta nella finestra.
- **IR senza modello**: si poteva caricare ma non suonava (lo slot vuoto non elabora). Ora il pulsante si attiva solo con un modello e la pagina lo spiega.
- **Dispositivi con lo stesso nome** (due «Microfono interno» sul Galaxy Tab): la scelta, salvata per nome, finiva sempre sul primo. Ora « 2», « 3»… (il primo resta uguale: le scelte salvate valgono ancora).
- **Accessibilità**: manopole e cursori dichiarano l'intervallo (`ProgressBarRangeInfo`), così TalkBack li regola come cursori (20 passi).

## 7g. Inglese e italiano (2/11)

L'interfaccia è in **inglese e italiano**. Tutti i testi stavano scritti nel codice (circa 700 righe in 32 file): ora sono in `res/values/strings.xml` (inglese, lingua di base) e `res/values-it/strings.xml` (italiano), 645 testi.

- **Perché l'inglese è la lingua di base.** Chi ha il telefono in una lingua che non abbiamo vede l'inglese, non l'italiano. Con un telefono in italiano non cambia nulla per chi usa già l'app. Android 13+ permette di scegliere la lingua dell'app anche da Impostazioni › App › NAM A2 Jam › Lingua (`locales_config.xml`).
- **Come si usano nel codice.** `T.s(R.string.chiave, argomenti…)` (`T.kt`) funziona anche fuori da Compose: nei controller, nel motore e nei messaggi. Il contesto è quello dell'applicazione (`NamApplication`), creato prima di qualsiasi schermata.
- **Testi che seguono la lingua.** Elenchi che prima si calcolavano una volta (etichette delle manopole, tipi di effetto, nomi dei tipi di preset) ora si leggono a ogni uso o si rifanno quando cambia la lingua, così un cambio di lingua non lascia metà schermata nella lingua vecchia.
- **Messaggi del motore C++.** Gli errori che l'utente può vedere (modello o IR non valida, file troppo lungo…) nascono in italiano nel C++. `EngineText.kt` li traduce con una tabella; un messaggio che non c'è nella tabella passa com'è. Il testo lungo del fallimento di avvio (i tentativi, con i dati tecnici) resta in italiano: è un dato per la diagnosi.
- **Il rapporto di diagnosi resta in italiano**, come il registro dell'app: serve a me per leggerlo, e tradurlo non aiuta chi lo invia.
- **Nomi che restano.** Termini tecnici uguali nelle due lingue (Boost, Drive, Chorus, Phaser, Delay, Reverb, Hall, Plate, Master, burst, xrun, ADPF) non sono stati spostati. Il file del modello di serie si chiama ancora «Amp A2 (di serie).nam» (è il nome con cui lo ritrovano i preset già salvati); i nomi dei preset inclusi sono sempre in inglese (dal 23/12, §7z54).
- **Cosa si perde cambiando lingua.** L'ingresso e l'uscita scelti si salvano per nome («Microfono interno» / «Built-in microphone»): dopo un cambio di lingua la prima scelta torna a quella predefinita.
- **Controllo automatico** (`tests/check_strings.py`, in CI): stesse chiavi nelle due lingue, stessi segnaposto (`%1$s`…), numero di argomenti passati da ogni `T.s(...)` uguale a quello che il testo chiede (un argomento in meno farebbe chiudere l'app), nessuna chiave inesistente, `%` isolati. Nei test sul PC `T.s` restituisce il nome della risorsa, così i test non dipendono dalla lingua.
- **Non provato sul telefono.** Un testo inglese è spesso più lungo o più corto dell'italiano: etichette di chip, schede e tab (per esempio «Backing», «Mid freq.») vanno guardate a occhio in tutte e due le lingue e nei due layout.

## 7h. Libreria di modelli e IR, «Invia rapporto», privacy (3/11)

- **Libreria.** Ogni modello `.nam` e ogni IR `.wav` caricati vengono **copiati** in `files/library/models` e `files/library/irs` (`tone/Library.kt`). Prima restava un riferimento al file di origine con un permesso di Android: se il file si spostava o il permesso scadeva, il preset non trovava più il modello. Ora il preset punta alla copia. Stesso contenuto = stesso file (niente doppioni); stesso nome ma contenuto diverso = « (2)». Scrittura atomica (file temporaneo + rinomina).
- **Preset già salvati.** Citano ancora il vecchio indirizzo: al primo caricamento si crea la copia e resta un alias (`alias:<vecchio indirizzo>` nelle impostazioni), così lo stesso preset trova da lì in poi la copia, anche a permesso scaduto. Un modello già caricato all'avvio si migra da solo.
- **Libreria nell'interfaccia.** Pulsanti «Libreria» (modelli) e «Libreria IR» nella pagina Amp: l'elenco dei file salvati, il più recente in cima; un tocco carica sullo slot, ✕ due volte elimina (avvisa che i preset che lo usano non lo troveranno più). Compaiono anche i file delle versioni precedenti (scarichi TONE3000 in `files/tone3000`, modello di serie), che restano dove sono perché i preset li citano.
- **TONE3000.** I modelli scaricati finiscono nella libreria (prima in `tone3000/<hash>`). Se il file scaricato è un `.wav` (una IR) si salva nella libreria IR e, se lo slot ha un modello, si carica. Un archivio con IR dentro non è ancora gestito: solo i `.nam`.
- **Backup.** La libreria è fuori dal backup su Google Drive (può superare i 25 MB e allora Android non salva nulla), ma passa nel trasferimento diretto a un telefono nuovo. Dopo un ripristino da Drive i preset che citano un modello non lo trovano: il messaggio lo dice e basta ricaricare il file.
- **Invia rapporto.** In Audio › Diagnosi e nei due avvisi di errore (scheda USB che non risponde, motore bloccato): apre la condivisione di Android (posta o altra app, nessun destinatario predefinito) con oggetto con la versione, un testo da completare e il rapporto allegato. Il file sta in `cache/reports` (si cancellano quelli di più di un giorno) e si allega con un `FileProvider` interno all'app (`<id>.reports`): nessun permesso di archiviazione. Se non c'è un'app di posta, il messaggio rimanda a «Salva rapporto». Lo spedisce l'utente: l'app non invia nulla da sola.
- **Privacy.** Ricavato dal codice: nessuna libreria di statistiche o pubblicità, la rete serve solo a TONE3000 e al lettore YouTube.

## 7i. Un solo thread per i comandi al motore (3/11)

**Problema.** Avvio, arresto, caricamento di modelli e IR, layout della sessione e partenza della registrazione prendono il mutex di controllo del motore (attesa fino a 4 s). Alcuni giravano sul thread principale (pagina Rec) e rischiavano l'ANR; altri su thread diversi, senza un ordine garantito (un modello poteva superare un arresto richiesto prima).

**Scelta.** `EngineQueue` (Kotlin puro, testabile sul PC): un thread daemon «engine-cmd», coda FIFO, risultato riportato sul thread principale. Istanza unica per processo in `EngineCommands.queue`, perché il motore è unico.
- Passano dalla coda: avvio (con latenza minima e schede USB), arresto, carica/svuota modello e IR, info modello/IR, dimensione Lite/Full, buffer, layout e azzeramento della sessione, partenza della registrazione.
- `submit(label, onceKey, …)`: i comandi del tipo «applica la scelta attuale» (buffer) non si accumulano; quello in attesa legge il valore più recente.
- Restano fuori, per scelta: parametri, livelli, seek/play, `recStop`, stato (senza mutex); l'arresto di chiusura dell'app (`onDestroy`) e `EngineGuardService`, che devono poter fermare il motore anche se la coda è bloccata; l'esportazione (thread proprio).
- Rec: la partenza audio è asincrona (`audioStarting`). Uno Stop arrivato mentre è in coda la annulla: la take parte e si chiude subito, salvata come le altre.
- `snapshot()` dice cosa sta facendo la coda (utile alla diagnosi).

**Non provato su telefono:** avvio con scheda USB lenta, Stop subito dopo Rec, cambio rapido di modelli.

## 7j. TONE3000: cartelle di profilo e categorie; pedale IR (4/11)

**Cartelle.** Un download con più file (zip) non fa più scegliere un solo modello: tutto va in `library/{models,irs}/<nome del profilo>/` e il primo modello si carica sullo slot. Il nome viene dal file scaricato (o, per i download «blob», dal titolo della pagina). I file `.wav` dello zip vanno nella libreria delle IR, nella stessa cartella. Stesso nome e stesso contenuto nella stessa cartella = riuso; cartelle diverse non si mescolano. Le cartelle vuote si tolgono.

**Categorie (Chitarra / Basso / Altro).** Fonte: **solo i tag che il sito scrive sulla pagina** (letti dalla WebView al momento del download: collegamenti a pagine di tag). Mai il nome del profilo: un «Fender Bassman» è un ampli per chitarra, un «Jazz Chorus» si usa anche sul basso. Un file con tag di più strumenti sta in tutte le categorie. Indice in `library/categories.txt` (percorso → categorie). Correzione a mano col pulsante 🏷, su file e cartelle. **Limite:** l'estrazione dei tag dipende dalla struttura della pagina di TONE3000, che non ho potuto vedere (i tag sono disegnati dal browser): se il sito cambia o non mostra tag, il profilo resta «Senza categoria» e si assegna a mano. Da verificare sul telefono con profili veri.

**Pedale IR.** Nuovo blocco `kBlkIr` = 11, in coda ai 10 esistenti: gli ordini salvati con 11 blocchi si aggiornano (`Block.upgrade`) aggiungendo l'IR in coda, spenta, quindi il suono non cambia. Parametri 79–81 (acceso, mix, livello). La IR libera è il terzo slot IR (indice 2): limite 2 s invece di 1 s (code di riverbero e casse acustiche), due convolutori (uno per canale) con la stessa risposta. Il blocco non cambia mono/stereo: mono resta mono, stereo resta stereo (nella UI `keepsStereo`). `out = originale + (IR·livello − originale)·quota`, con quota = mix se acceso, in rampa (nessun click); spenta e dissolta = nessuna CPU. Costo misurato sul PC: circa +7 % di un core con tutti gli effetti accesi e IR da 2 s stereo. Salvataggio: fa parte dei preset globali (voce con `slot` 2 e solo la parte IR); non fa parte dei preset di pedalboard né di quelli del singolo pedale (solo parametri). L'esportazione delle sessioni la usa.

**Scelte e limiti.** IR mono (un file stereo si riduce a mono, come per le altre IR); niente «code» a pedale spento (la coda si taglia con una dissolvenza breve). Un vero riverbero stereo a convoluzione richiederebbe di tenere L e R del file: proposta futura. Nessun pulsante TONE3000 nella pagina del pedale: le IR scaricate dal sito per un modello finiscono comunque nella Libreria IR e da lì si caricano sul pedale.

## 7k. Libreria: elenco leggibile

- **Problema:** nomi di file lunghi troncati, finestra stretta, filtri tagliati.
- **Scelta:** finestra a tutto schermo, `LazyColumn` con righe cartella/file, nomi solo di visualizzazione (`LibNames`: pulizia, titolo cartella senza coda «NAM …», prefisso comune tolto per cartella), ricerca senza accenti, filtri in `FlowRow`.
- **Rinomina cartella:** `Library.renameGroup` sposta la cartella, riscrive l'indice delle categorie e lascia un alias `alias:vecchio→nuovo` nelle preferenze, così preset e IR/modelli salvati con il vecchio percorso si ritrovano. Le cartelle «legacy» non si rinominano.
- **Non cambia:** nomi dei file su disco, deduplica per contenuto.
- **Selezione:** caricare un suono dalla Libreria non la chiude (si sfoglia e si prova); chiude Indietro o ✕. Vale per modelli e IR; il ● segue il file in uso.

## 7l. Indicatore di ingresso e procedura guidata

- Usa il picco già misurato dal motore (`INPUT_PEAK`, dopo il gain): nessuna modifica nativa. Logica pura in `InputLevel` (zone, correzione relativa, ascolto 5 s, tenuta di picco e clip), provata nei test.
- Zone: sotto −50 dB nessun segnale, sotto −24 basso, fino a −6 giusto, oltre alto, ≥0,98 clip. Obiettivo consigliato: picco a −12 dB.
- La correzione è **relativa** e limitata a ±24 dB; si propone solo se ≥1,5 dB. Non si applica mai da sola.
- Poco testo: il colore e la tacca dicono lo stato, la procedura guida con 1 frase per passo.

## 7m. Backup completo

- **Formato:** zip con `manifest.json` (formato + versione, si rifiuta una versione più nuova), `settings.json` (preferenze tipizzate e valori degli effetti **per nome**, `ParamNames`, controllato da un test contro `Param`), `presets/*.json`, `library/index.json` (categorie) e i file in `library/models|irs/<cartella>/`. `README.txt` spiega il formato per un futuro porting.
- **Indirizzi:** i file citati da preset e preferenze diventano `lib:<percorso nello zip>`; al ripristino tornano indirizzi della nuova Libreria. Indirizzi esterni (`content://`) non si esportano.
- **Mai esportato:** sessioni registrate (richiesta esplicita), scheda audio, Bluetooth, latenze misurate, alias interni, stato dei suoni di serie.
- **Ripristino:** *Unisci* (file + preset nuovi, a parità di id vince l'app; impostazioni intatte) o *Sostituisci* (anche impostazioni e preset). La Libreria non perde mai file. Letto in streaming, con limiti (128 MB per elemento, 20 000 elementi) e nomi ripuliti da `Library.save`: nessun percorso può uscire dalla Libreria (test).
- **Dopo il ripristino l'app si chiude** (dialogo senza «annulla»): lo stato in memoria è vecchio e `onPause` non deve riscrivere le preferenze (flag `skipSavePrefs`).
- **Licenze:** su indicazione dell'utente i file dei modelli/IR sono inclusi senza testi di licenza; chi esporta è responsabile di non diffonderli.

## 7o. Motore audio: tutte le schede, tutti i telefoni, latenza minima (6/11)

**Cosa dicevano i rapporti del 6/11.** S24 + Zoom H4n a 48 kHz: un buco ogni ~40 s (con un cuscinetto di un burst, è quello che dà una deriva di ~50 ppm fra ingresso e uscita: ipotesi, da confermare con la stima nuova). S24 + Pocket Master / H4n a 44,1 kHz: uscita a 89 frame, ingresso a 96, il 5 % delle callback senza ingresso (gracchiare). Xiaomi (Android 16) + Audient EVO8: l'esclusivo fallisce con ErrorInternal dopo 4 s a ogni avvio, poi condiviso con uscita a 192 e ingresso a 96; in «Latenza minima» 250 buchi al secondo; e il registro di HyperOS indica che all'app arrivavano solo zeri. S24 + Cuvave Cube Baby: ingresso mono che si apre 5 s dopo l'uscita e non porta segnale. H4n: sparita dal bus dopo un cambio di frequenza fatto in 2 s.

**Le cause nel motore** (analisi completa in `ANALISI.md`, sezione del 6/11):
1. Il cuscinetto d'ingresso era deciso una volta all'avvio, in blocchi interi. Con blocchi d'ingresso e d'uscita diversi la scorta oscilla di un blocco e il cuscinetto non bastava.
2. Lo scarto dell'ingresso in eccesso lasciava un solo burst d'ingresso, **sotto** il cuscinetto voluto: dopo ogni scarto i buchi erano più probabili. E scartare un blocco intero è uno scatto.
3. La deriva dei clock non era compensata: buchi periodici (input più lento) o scarti periodici (più veloce).
4. Un buco riempiva di zeri il resto del blocco: scatto secco.
5. «Latenza minima» toglieva il cuscinetto anche nel percorso condiviso, dove il jitter è di millisecondi.
6. Buffer d'uscita fisso: un telefono lento crepita finché l'utente non trova il valore giusto.
7. L'avvio ripeteva ogni volta i tentativi che falliscono su quel telefono.

**Ponte d'ingresso (`engine/InputBridge.h`, solo header, Kotlin non coinvolto).** Ogni callback legge *tutto* l'ingresso disponibile in un anello mono (il canale della chitarra) e produce sempre i frame chiesti dall'uscita.
- *Avvio misurato*: svuotamento, poi 60 ms di «prova» in silenzio consumando come a regime; la scorta minima vista decide dove mettere il punto di lettura (scorta minima = margine). Vale per qualsiasi combinazione di blocchi (anche 10 ms del percorso classico) senza saperla prima.
- *Margine*: in modalità normale copre un «gradino» (il blocco più piccolo fra ingresso e uscita, al massimo 2 ms): a blocchi uguali la scorta è quella del vecchio cuscinetto di un burst più 8 campioni (0,17 ms, per l'interpolatore). In «Latenza minima» parte da zero. A ogni buco vero sale di mezzo blocco (min 24 frame, max 2 ms per passo, fino a 15 ms).
- *Deriva*: stimata dai timestamp dei due stream (`RateTracker`: un campione ogni 0,5 s per 16 s, pendenza sul tratto più lungo; con timestamp precisi a 20 µs l'errore resta sotto i 5 ppm) o, se mancano, contando i frame su almeno 20 s. La lettura va alla stessa velocità dell'ingresso con un interpolatore sinc a 16 tap (Kaiser β = 6; errore sotto −60 dB fino a 14 kHz, misurato nei test). I timestamp oltre 1200 ppm o in disaccordo con il conteggio vengono scartati.
- *Posizione*: la scorta minima si controlla su finestre di 250 ms (minimo delle ultime due); fuori dalla fascia [margine, margine + 0,5 ms] una correzione di velocità di al più 2 per mille (3,5 cent, inudibile) la riporta dentro con costante di tempo di 1 s (il doppio se manca scorta).
- *Copia identica*: senza deriva (sotto 15 ppm, con isteresi a 25) la lettura è una copia dei campioni, bit per bit; il ritorno avviene quando la fase frazionaria è a zero.
- *Buco vero*: si suona quello che c'è con una dissolvenza di 2 ms, poi silenzio, nuova prova breve (10 ms) e dissolvenza in entrata. *Eccesso grande* (sistema fermo per decine di ms): taglio con dissolvenza a coseno rialzato fino al margine.
- Misura anche i picchi di ogni canale (fino a 8), il silenzio digitale sul canale della chitarra e quanto ingresso arriva rispetto all'uscita (flusso).

*Scartato*: tenere il vecchio schema e solo alzare il cuscinetto (più latenza per tutti, e la deriva resta); un controllo PI sulla scorta senza timestamp (provato: con i blocchi interi la deriva si vede solo a gradini e l'integrale oscilla); ricampionatore sempre acceso (latenza e filtro anche quando non serve).

**Buffer d'uscita «Auto»** (predefinito da questa versione; si può ancora fissare 1-4). Parte da 2 burst (o da quanto appreso per quella scheda; da 1 in «Latenza minima») e sale di un burst per ogni grappolo di xrun (pausa minima 300 ms, primo secondo ignorato, massimo 6 burst). Lo applica il thread audio, unico a chiamare `setBufferSizeInFrames` dopo l'avvio (come il LatencyTuner di Oboe); il controllo chiede con un atomico.

**«Latenza minima» ridefinita**: buffer Auto da 1 burst e margine d'ingresso da 0, entrambi salgono da soli. Non può più rompere il suono su un telefono senza MMAP: nella simulazione del caso Xiaomi (condiviso 96/192, jitter 1 ms) al più qualche buco nei primi secondi, poi nessuno.

**Avvio.** I modi d'apertura hanno la condivisione per direzione (nuovo: uscita esclusiva + ingresso condiviso) e indici stabili. L'app ricorda per ogni coppia di schede e frequenza (`audio/StartMemory.kt`) il modo riuscito, i burst del buffer Auto e il margine; la volta dopo il modo ricordato si prova per primo (Xiaomi + EVO8: niente più 4 s di esclusivo che fallisce). Un modo raggiunto dopo eventi «di sistema» (scheda sparita) non si ricorda. Buffer e margine salgono subito se servono e scendono di un gradino dopo 3 sessioni pulite di almeno 60 s; tutto si azzera con un aggiornamento dell'app o di Android. Su Android 16 `AAudio_getPlatformMMapExclusivePolicy` (caricata a runtime) dice se l'esclusivo esiste per quel tipo di scheda: se «mai» non lo si chiede. Si registra se MMAP è usato davvero (`OboeExtensions::isMMapUsed`), anche in condiviso.

**Riconoscimento delle schede.**
- *Tipi*: prima l'elenco era chiuso. Android 13+ presenta come `TYPE_DOCK` una scheda USB con l'uscita dichiarata «digitale esterna»: non compariva, e senza `isUsb` non c'erano né l'ingresso coerente né l'avvio «stretto». Ora `DOCK` è una scheda USB e si escludono solo i tipi che non servono mai (auricolare, telefonia, instradamenti interni, sintonizzatori, voce Bluetooth); un tipo nuovo compare come «Tipo N».
- *Scheda collegata con il motore acceso*: si passa alla scheda (prima l'interfaccia la mostrava scelta ma il suono restava sul telefono, o Android staccava gli stream e diceva «scollegato»); un distacco nei 4 s dopo il collegamento è il passaggio, non un guasto.
- *Diagnosi USB senza permessi* (`audio/UsbAudioCheck.kt`): dai descrittori (classe, sottoclasse, protocollo, endpoint) si sa se è una scheda audio, la versione UAC e se registra o suona. Scheda audio collegata ma assente fra i dispositivi audio di Android dopo 4 s → si dice cosa provare (alimentazione, modalità class compliant, cavo OTG) o che il «routing audio USB» è disattivato nelle Opzioni sviluppatore. Tutto nel rapporto.
- *Cambio di frequenza su scheda USB*: 1,5 s fra chiusura e riapertura; frequenza e canale toccati più volte di fila riavviano una volta sola (dopo 600 ms).
- *Frequenza*: se la scheda non ha 48 kHz né la nativa, prima 44,1 kHz, poi la più vicina a 48 (una scheda solo 96/192 kHz faceva girare i modelli a 2-4 volte la CPU).

**Ingresso.** Canali IN1…IN8 (prima solo IN1/IN2: con una scheda multicanale la chitarra su IN3 non si poteva usare): si chiede alla scheda il numero di canali più piccolo che comprende quello scelto, con ripiego su 2 e 1. Nella pagina Audio un meter per ogni canale. Ingresso muto (`audio/InputCheck.kt`), detto una volta per sessione: nessun dato (flusso sotto il 50 %); Android che silenzia l'app (`AudioRecordingConfiguration.isClientSilenced` sulla nostra sorgente: un'altra app usa il microfono o l'accesso al microfono è spento); segnale su un altro canale («scegli IN3»); solo zeri dalla scheda.

**Verifiche.** `tests/host/bridge_tests` (ponte con schede simulate: MMAP 48 kHz, 44,1 kHz 96/89, condiviso 96/192 con jitter di 1 ms, deriva ±50…±1000 ppm con e senza timestamp, timestamp sbagliati, blocchi da 10 ms, uscita ferma 40 ms, ingresso fermo 20 ms, callback variabili, 4 canali, silenzio, nessun ingresso, 8 semi casuali; nessun buco a regime, nessuno scatto, copia identica, scorta mai sopra il vecchio cuscinetto oltre 0,2 ms) e `tests/host/engine_tests` (il motore vero con una scheda simulata al posto di Oboe: ordine dei tentativi, esclusivo che fallisce e modo ricordato, 44,1 kHz con deriva, buffer Auto con grappoli di xrun e scelta a motore acceso, «Latenza minima» a motore acceso, 4 canali e ripiego, silenzio, scheda staccata, frequenza che la scheda non ha). Anche con ASan/UBSan in CI; Oboe (sorgente, solo per questo test) da `setup_deps.sh`. JUnit: `StartMemoryTest`, `InputCheckTest`, `UsbAudioCheckTest`, `AudioDeviceTypesTest`. `check_params.py` ora controlla ogni statistica per nome; `check_strings.py` anche apostrofi e virgolette non protetti (aapt2 fermerebbe la build).

**Non verificabile qui, da provare sul telefono**: deriva e timestamp veri (S24 + H4n: «Deriva» nella pagina Audio dovrebbe stare attorno a qualche decina di ppm e i buchi a zero); 44,1 kHz con H4n e Pocket Master; Xiaomi + EVO8 (secondo avvio veloce, «Latenza minima» senza rottura; il silenzio va spiegato dall'avviso); il passaggio automatico alla scheda collegata con il motore acceso; i messaggi USB con una scheda non alimentata. L'interfaccia Kotlin la compila solo la CI.

## 7p. 44,1 kHz con schede che restano a 48 kHz (7/11)

**Cosa diceva il rapporto del 6/11 (23:38).** S24 (Android 16) + Zoom H4n, e lo stesso con la Tascam US-20x20: a 48 kHz tutto bene, a 44,1 kHz gracchia forte. I contatori della sessione a 44,1 kHz sono puliti (buchi 0, tagli 0, xrun 0, deriva 6 ppm): il difetto non è nel ponte d'ingresso né nel buffer. Il registro di AAudio dice dove sta: l'uscita chiesta a 44100 viene aperta con `AAudioFlowGraph: configure() source ... sample rate = 44100, sink ... sample rate = 48000` (burst 89 ricavato dal burst hardware di 96): la scheda resta a 48 kHz e Android converte dentro il percorso MMAP (conversione lato client, novità di Android 14). L'ingresso: Oboe apre lo stream vero senza frequenza (`rate = 0` → 48 kHz MMAP) e converte lui 48000 → 44100 (`FilterAudioStream`, qualità Medium), perché l'app chiedeva `SampleRateConversionQuality::Medium`.

**Causa.** Con queste schede su questo telefono i 44,1 kHz non arrivano mai alla scheda: l'audio passa da due convertitori, quello di Android sull'uscita e quello di Oboe sull'ingresso. Il convertitore di Oboe l'ho fatto girare sul PC con gli stessi blocchi (96 → 89/88) ed è pulito; resta quello dell'uscita nel percorso MMAP di Android, che l'app non può né regolare né vedere (i contatori restano a zero). È coerente con il fatto che a 48 kHz, senza conversioni, il suono è pulito.

**Intervento.**
- *Stream sempre alla frequenza vera della scheda.* Da Android 14 (API 34) Oboe riporta la frequenza dell'hardware (`getHardwareSampleRate`). Se è diversa da quella dello stream appena aperto, lo stream si chiude e si riapre alla frequenza della scheda, senza conversioni di Android né di Oboe (`SampleRateConversionQuality::None` anche sull'ingresso). Se la riapertura fallisce si torna allo stream di prima. Sui telefoni che non la riportano (prima di Android 14) non cambia nulla.
- *Motore alla frequenza scelta.* Se l'utente ha fissato 44,1 o 48 kHz (`fixedRate`, nuovo argomento di `nativeStart`), il motore (modelli, effetti, player, registrazione, accordatore) gira a quella frequenza anche se la scheda lavora a un'altra; con «Auto» segue la scheda, come prima. Ingresso e uscita a frequenze diverse fra loro (es. ingresso 44,1, uscita 48): prima l'avvio falliva con «frequenze diverse», ora il motore converte l'ingresso.
- *Convertitore proprio* (`engine/RateConverter.h`, solo header): polifase razionale esatto (rapporto ridotto con il MCD e fase intera: nessun errore che si accumula), 32 tap per fase, sinc con finestra di Kaiser (β = 7,5), taglio a 0,47 della frequenza più bassa. Uno sull'ingresso (solo il canale della chitarra, prima del ponte: `InputBridge::pushMono`, i livelli dei canali si misurano sui dati grezzi) e uno sull'uscita (L/R, dopo la catena; la callback chiede al motore esattamente i campioni che servono, `inputNeeded`). Latenza: 16 campioni per convertitore, ~0,7 ms in totale, contata nella latenza stimata. Il thread audio non alloca: tutto è preparato all'avvio. I blocchi che il ponte usa per il margine sono riportati alla frequenza del motore; la deriva si misura per ogni stream con la sua frequenza nominale. Senza conversione il percorso è quello di prima, bit per bit.
- *Phaser.* Il passo dell'LFO avveniva ogni 32 campioni contati dall'inizio di ogni blocco: con blocchi da 89 (44,1 kHz) l'LFO andava l'8 % più veloce, e la velocità cambiava da telefono a telefono. Ora i 32 campioni si contano a cavallo dei blocchi.
- *Cosa si vede.* Pagina Audio, in fondo al riquadro «Motore»: «Scheda a 48000 Hz: l'app converte a 44100 Hz» quando converte il motore; «Android sta convertendo: scheda a N Hz» se resta una conversione di Android (riapertura non riuscita). Nel rapporto: riga «Frequenze» (motore, stream, hardware secondo Android) e nel registro «la scheda d'uscita lavora a 48000 Hz: riapro l'uscita a 48000 Hz».

*Scartato*: chiedere una conversione di qualità più alta (quella dell'uscita sta nel percorso MMAP di Android: l'app non ne sceglie la qualità); aprire la scheda a 44,1 kHz (la frequenza dell'endpoint MMAP la decide Android, non l'app); dire di usare 48 kHz (44,1 kHz deve funzionare).

**Verifiche.** `engine_tests` (la scheda simulata ora ha una frequenza hardware, come la riporta Android 14+): S24 a 44,1 kHz con scheda a 48 kHz (stream a 48 kHz, motore a 44,1 kHz, una sinusoide di 440 Hz attraversa i due convertitori ed esce a 440,000 Hz con l'ampiezza giusta, nessuno scatto né buco, avvio al primo tentativo); «Auto» segue la scheda; telefono che non riporta la frequenza (come prima); ingresso a 44,1 e uscita a 48 kHz (prima non partiva); conversione con deriva di 80 ppm. `bridge_tests`: il convertitore (inattivo a frequenze uguali; sinusoidi di 440, 5000 e 15000 Hz nei due versi con errore sotto −70/−40 dB e guadagno entro 0,01/0,2 dB; alias di un tono a 23 kHz sotto −25 dB e comunque sopra i 20 kHz; risultato identico con blocchi di qualsiasi dimensione; `inputNeeded` esatto e minimo). `dsp_tests`: phaser identico con blocchi da 96, 89, 1, 37 e 128 campioni. Tutto anche con ASan/UBSan.

**Da provare sul telefono**: S24 + H4n e Tascam US-20x20 a 44,1 kHz (niente gracchiare; la riga sotto «Motore»; la riga «Frequenze» del rapporto). Latenza attesa: ~0,7 ms più che a 48 kHz.

## 7q. 44,1 kHz: gracchia ancora con la conversione nel motore; misure per trovare dove (7/11)

**Rapporto del 7/11 (13:28), versione con §7p.** Il percorso nuovo si è attivato come previsto: uscita aperta a 44,1 kHz (Android avrebbe convertito), riaperta a 48 kHz; ingresso a 48 kHz; motore a 44,1 kHz con la conversione nostra. Nel registro di AAudio nessuna conversione (flowgraph 48000 → 48000 su entrambi gli stream), ritardo massimo del clock 434 µs, DSP mai fermo; buchi 0, tagli 0, xrun 0. Con la H4n l'utente sente comunque gracchiare (sessioni di 3 e 7 s). Scheda e stream sono identici a quelli della sessione a 48 kHz, che suona pulita: la differenza è tutta dentro l'app (le due conversioni e la catena a 44,1 kHz). L'ipotesi di §7p (il gracchiare veniva dalla conversione di Android) era quindi sbagliata o non bastava.

**Verificato sul PC, nessun difetto riprodotto.**
- Motore intero con la scheda simulata come sul telefono (stream a 48 kHz, burst 96, motore a 44,1, ingresso a burst interi o a frame qualsiasi, jitter): una sinusoide esce con un residuo di −97 dB (a 48 kHz −132 dB). Compilato anche con clang come l'NDK: stesso risultato.
- Catena a 44,1 kHz con i blocchi del convertitore (88/89) contro blocchi da 96: con modelli A2 (Lite e Full), A1 e LSTM, IR e ogni effetto da solo, uscita identica bit per bit dopo l'avvio (gli effetti modulati differiscono appena e in modo continuo); con una sinusoide di periodo intero l'uscita si ripete uguale; ASan e UBSan puliti.

Il difetto dipende quindi da qualcosa che c'è solo sul telefono. Invece di un'altra ipotesi, il motore ora misura dove nasce.

**Controllo del segnale** (`engine/SignalCheck.h`, thread audio, nessuna allocazione). Un "salto" è un campione la cui derivata seconda supera 10 volte il suo livello medio degli ultimi 2 ms (e −54 dBFS): scatti, buchi, campioni fuori posto. Si guarda in quattro punti: ingresso grezzo dalla scheda, chitarra alla frequenza del motore (dopo conversione e ponte), uscita del motore (dopo la catena), uscita verso la scheda (dopo la conversione). Più valori non validi (NaN e infiniti, tolti e contati), campioni oltre 0 dBFS, carico CPU medio e massimo, callback oltre il tempo, xrun d'ingresso, dimensione delle callback. A fine sessione la riga «Segnale» nel registro; la sessione in corso nel rapporto (`nativeSignalText`). I primi 250 ms non contano (avvio del ponte). Le pennate danno qualche salto: conta il confronto fra una sessione a 48 kHz e una a 44,1, non il numero assoluto. Il primo punto in cui i salti crescono è quello da guardare; CPU e xrun d'ingresso dicono se è un problema di tempo.

**Verifiche.** `bridge_tests`: nessun salto su sinusoidi pulite (82 Hz – 9 kHz, forti e deboli) e su dati interleaved; corda pizzicata con rumore al più due per attacco; uno scatto di −40 dBFS ogni 100 ms contato esattamente; blocchi saltati visti; NaN e infiniti tolti e contati. `engine_tests`: zero salti nei quattro punti a 48 kHz, a 44,1 con la conversione e con la deriva compensata; scatti iniettati nell'ingresso della scheda contati in tutti e quattro i punti, a 48 e a 44,1 kHz. ASan/UBSan puliti.

**Da fare sul telefono**: sessione a 48 kHz e sessione a 44,1 kHz suonando (15 s ciascuna), poi rapporto.

## 7r. Driver USB dell'app: schede che Android non vede (7/11)

**Perché.** La Tascam US-20x20 è una scheda USB Audio Class 2 che Android non registra: l'app non poteva usarla. Audio Evolution Mobile ci riesce con un driver proprio. Scritto un driver USB Audio Class 1 e 2 in userspace (sviluppato a parte, copiato in `app/src/main/cpp/usbaudio/`), provato sul Galaxy S24 con Tascam e Zoom H4n prima di portarlo qui.

**Come.** Permesso USB → fd e descrittori di `UsbDeviceConnection` → `AudioEngine::usbOpen` (il driver stacca quello di Android dalle interfacce audio: finché la scheda resta aperta, Android e le altre app non la vedono). L'avvio (`EngineConfig::usbDirect`, `nativeStartUsb`) non usa Oboe: il driver chiama `onUsbAudio(in, inCh, out, outCh, frames)` con ingresso e uscita della stessa scheda, sullo stesso clock, e la chitarra va diretta in `processMono` (la stessa elaborazione del percorso Oboe: catena, player, registrazione, sessione, accordatore, controlli del segnale). Niente ponte d'ingresso né conversioni: non c'è deriva da compensare. Dissolvenza d'avvio di 10 ms con la rampa del mute.

**Scelte del driver (dalle prove sul telefono).**
- Ogni pacchetto d'uscita porta i frame di un pacchetto d'ingresso (feedback implicito): il feedback della US-20x20 chiedeva 48011 Hz con l'ingresso a 48000 e, seguito, svuotava la scorta (133 buchi in 4,7 minuti).
- Il ciclo USB gira nel thread della callback di uno stream AAudio silenzioso (`AAudioHost`): Android lo mette in tempo reale (SCHED_FIFO), un thread dell'app no. Con un thread a nice -19 le pause arrivavano a 10 ms; in tempo reale restano sotto i 2-4 ms (raramente 6-7).
- Coda degli URB: 4 ms bastano sull'S24 (1 ms x 4 pulito, 1 ms x 3 e 0,5 ms x 3 con scatti). Dal buffer dell'app: Auto/1/2 → 1 ms x 4, 3 → 1 ms x 8, 4 → 1 ms x 12; «Latenza minima» → 0,5 ms x 8 (stessa coda, ~1,5 ms in meno, da provare). Latenza USB andata e ritorno ~6,5-7,5 ms con 1 ms x 4.
- Cavo USB 2.0 per la Tascam: in USB 3 (SuperSpeed) 15 pacchetti persi in 51 s, in USB 2 nessuno in 5 minuti.

**Nell'app.** La scheda compare in ingresso e uscita come «<nome> · driver dell'app» (`audio/UsbDriver.kt`, id −100). Si usa da sola per una scheda audio che Android non registra entro 4 s dal collegamento; con l'interruttore «Driver USB dell'app per tutte le schede» (pagina Audio) anche per le altre, con il limite che YouTube e le altre app suonano allora dal telefono. Il permesso USB si chiede alla prima occasione. Togliendo l'app dalle recenti la scheda torna ad Android (`EngineGuardService`), altrimenti Android non la rivedrebbe fino al ricollegamento. Statistiche: `kStatUsbDirect`, `kStatUsbRealtime`, `kStatUsbPauses`, `kStatUsbMaxPauseMs`; nel rapporto lo stato del driver e i descrittori; il registro del driver entra in quello del motore (righe «USB: …»). StartMemory non si usa con il driver dell'app (niente modi d'avvio né buffer automatico).

**Verifiche.** `engine_tests` con la Tascam simulata (`tests/host/FakeUsb.h`, dalla repo del driver): nota di 440 Hz identica sulla scheda (picco 0,5), nessun buco né scatto, callback da 48 frame, 20 canali, IN3 a 44,1 kHz, scheda staccata (stato 2, chiusura senza blocchi, poi Oboe come prima). Anche con ASan/UBSan; con TSan nessuna gara (solo i falsi positivi noti di `std::timed_mutex`). JUnit: `UsbDriverTest`.

**Da provare sul telefono**: Tascam collegata con l'app aperta e chiusa (permesso, apertura dopo 4 s, scelta automatica), suonare con un modello A2 (CPU e latenza), registrazione e player, «Latenza minima» col driver dell'app, interruttore per la Zoom H4n, scollegamento a motore acceso, app tolta dalle recenti (la Tascam torna ad Android? Con questo modello Android non la usa comunque).

## 7s. Driver USB: carico CPU alto con la Tascam, Zoom che resta a 44,1 kHz, stream silenzioso sulla scheda (8/11)

**Cosa dicevano i rapporti** (Galaxy S24, 8/11, Tascam US-20x20 e Zoom H4n col driver dell'app, stessa app e stesso preset a pochi minuti di distanza):
- Tascam, ciclo USB sul thread di AAudio in tempo reale: carico medio 22-46 %, istantaneo 82 %, fino a 43 callback al secondo oltre il tempo (1075 su 25 247). Zoom: 16 %, una sola callback oltre il tempo in 78 s. La Zoom però girava sul thread del driver (normale, nice -19), perché il prestito da AAudio era fallito.
- Sul PC la catena (A2 Full + IR di 731 ms) costa l'8 % di un core a blocchi da 48 frame e il 7,5 % a 96: né la callback da 1 ms né l'IR (≈1 punto) spiegano la differenza.
- Lo stream silenzioso che presta il thread finiva sulla scheda USB (`devIds = [781]` con la Tascam, `[831]` con l'H4n): Android crede che la scheda ci sia ancora e ci manda la musica. Con l'H4n il suo avvio faceva cadere audioserver («media.audio_flinger service died»).
- Zoom: callback da 44-45 frame con il motore a 48 kHz. La scheda mandava 44,1 kHz (impostata così dal suo menu) e il driver non se ne accorgeva: suono, IR, delay e accordatore spostati del 9 % (accordatore ~1,5 semitoni crescente).
- Tascam, primo avvio in USB 3: 245 pacchetti d'ingresso e 34 d'uscita con errore in 68 s (il gracchiare dell'inizio), poi molti meno. Il tipo d'errore non era registrato.
- ADPF si apriva nella prima callback del thread USB: una chiamata di sistema di qualche millisecondo con la coda degli URB corta, quindi un buco a ogni avvio («buchi d'uscita 1» in ogni sessione) e la «CPU massima» del 475-944 %.

**Causa del carico (ipotesi forte, da confermare con la riga «Thread USB» del prossimo rapporto).** Il thread in tempo reale (SCHED_FIFO) Android lo mette dove vuole: i numeri dicono un core piccolo (A520, in ordine, circa 3 volte più lento) o un core lento. ADPF non lo sposta, perché il carico restava sotto il suo obiettivo (metà del periodo). Un thread normale con tanto lavoro, invece, il sistema lo porta da sé sui core grandi.

**Cosa cambia.** Driver: 364 controlli nei suoi test. Motore: `startUsb` e `usbStatusText`.
1. **Thread USB fissato sui core veloci** (`CpuCores.h`). Capacità da `/sys/devices/system/cpu/cpuN/cpu_capacity` (in mancanza la frequenza massima); si scelgono i core con almeno metà della capacità massima (S24: 4-9). Si fissa solo se i core veloci sono almeno 2 e almeno un core resta escluso. La richiesta si ripete ogni secondo, perché Android rimette tutti i core quando l'app cambia gruppo. Diversamente da §7c («affinità dei core rischiosa, ci pensa ADPF»): vale solo per il thread del driver USB, dove ADPF non è bastata.
2. **Stream silenzioso sull'altoparlante del telefono** (`AAudioHost(deviceId)`, id da Kotlin, `TYPE_BUILTIN_SPEAKER`). Audioserver non cade più con l'H4n, e anche l'H4n avrà il thread in tempo reale.
3. **Frequenza vera della scheda.** Con l'ingresso, `start()` misura 48 ms di pacchetti dopo i primi 16. Se la misura è un'altra frequenza standard (±0,6 %), rifiuta e `detectedRate()` la dice. `startUsb` riparte una volta a quella, con catena, IR e accordatore preparati per lei. Nel registro: «La scheda manda 44100 Hz … riparto a 44100 Hz». L'avvio dura circa 70 ms in più.
4. **ADPF aperta da `startUsb` dopo l'avvio**, col tid del thread USB (`loopTid()`); la durata riportata è quella di un URB nominale.
5. **Diagnosi** nello stato USB e nel rapporto:
   - frequenza misurata;
   - errori dei pacchetti per tipo: saltati (EXDEV), trasmissione (EPROTO), troppi dati (EOVERFLOW), banda (ECOMM);
   - thread USB: core fissati, dove ha girato, tempo in esecuzione e in attesa di un core, cambi forzati al secondo;
   - core del telefono e stato di ADPF.

**Verifiche.**
- Driver:
  - maschere per Exynos 2400, Snapdragon 8 Gen 3 e Dimensity 9300 (lì nessuna);
  - frequenze standard e tipi d'errore;
  - H4n simulata a 44,1 kHz con 48 chiesti: rifiuto con la frequenza vera, poi pulita a 44,1;
  - resoconto del thread;
  - ASan e TSan puliti.
- `engine_tests`: H4n a 44,1 kHz con 48 chiesti, il motore riparte a 44 100 Hz e la nota di 440 Hz arriva giusta sulla scheda.

**Da provare sul telefono.**
- Tascam con cavo USB 2.0 e buffer Auto: carico CPU, e la riga «Thread USB» del rapporto (core 4-9 fissati, girato su quelli).
- Zoom a 44,1 dal suo menu con l'app a 48: deve ripartire a 44,1.
- Zoom a 48.
- Il buco a ogni avvio non deve più esserci.

## 7t. Driver USB dell'app di default, pagina Audio più sobria (9/11)
- «Driver USB dell'app per tutte le schede» è **acceso di default** (`usb_driver_all`, default true). Spegnendolo si usa il percorso standard di Android (Oboe/AAudio): la scheda non è in esclusiva e YouTube e le altre app continuano a suonare. Le schede che Android non riconosce usano comunque il driver dell'app.
- Il pannello **Diagnosi** è in fondo alla colonna del motore, sotto «Esporta» e sotto lo stato del motore. Il testo è «In caso di problemi inviaci il rapporto».
- Tolti i testi: aiuto sul driver per tutte le schede, «Segnale di ogni ingresso», aiuto «Latenza minima», esempi MIDI. «Nessun controller.» e «Nessuna.» restano da soli.

## 7u. Tablet SM-X205 + Tascam: ENOSPC con la coda da 12 URB (9/11)
- Rapporti del 9/11 (tablet, con e senza hub): l'avvio fallisce in 200-300 ms con «la scheda rifiuta il flusso d'ingresso: -28 (No space left on device)». Buffer scelto: 4 → 1 ms x 12. Il 8/11 la stessa Tascam sul tablet funzionava con la coda da 4 (Auto): il controller USB del tablet (più piccolo di quello dell'S24) non accetta tutti gli URB in volo (banda periodica o anello del controller).
- Causa certa: l'invio del primo URB d'ingresso torna con ENOSPC (il kernel documenta ENOSPC come «sovraccarico della banda periodica»). Perché proprio 12 e non 4 non si può dire dal rapporto (il rapporto non ha il dmesg del kernel).
- Correzione: `UsbAudioDevice::lastSubmitErrno()`; `AudioEngine::startUsb` riprova con 8, poi 6, 4, 3 URB (fino a 6 giri) e ricorda il limite per la scheda aperta (`mUsbQueueLimit`, azzerato in `usbOpen`). Il registro dice «Il controller USB del telefono rifiuta N URB in coda (nessuno spazio): riprovo con M» e il messaggio d'errore dice a quale URB e dopo quanti accettati.
- Test su PC: la scheda simulata ha `maxQueuedUrbs`; Tascam con limite 6 e coda da 12 parte dopo 12 → 8 → 6, il secondo avvio senza tentativi.
- **Non verificato sul tablet.** Se il rapporto dopo questa build dice ancora ENOSPC anche con 3 URB, la causa è un'altra (banda a 1024 B x 2 direzioni su quel controller): allora si prova l'alt 2 (12 canali) e il passaggio al percorso di Android (il tablet vede la Tascam come «USB-Audio - US-20x20», 2/8 canali).

## 7v. Tablet SM-X205 + Tascam, secondo rapporto (9/11, 21:19): ENOSPC anche con 3 URB
- Il rapporto smonta la correzione di 7u: con la coda da 4 e poi da 3 l'errore resta, e il numero «URB 4 dopo 3 accettati» sono i 3 URB di feedback (EP 0x85) già accettati: **il primo URB d'ingresso (EP 0x83, pacchetti da 1024 B) è rifiutato**, quindi non è la lunghezza della coda. La coda ridotta (7u) resta, ma non basta.
- Ipotesi (non verificabile senza il log del kernel): il controller USB del tablet rifiuta i pacchetti da 1024 B richiesti (massimo dell'endpoint) perché non ha spazio (banda periodica, o FIFO degli endpoint come nei controller musb). Il driver chiedeva sempre il massimo; la scheda a 48 kHz ne manda 360 B.
- Scala di tentativi su ENOSPC (`startUsb`): 1) `tightPackets`: pacchetti d'ingresso da (frame nominali + 2) x byte per frame (480 B invece di 1024); 2) `smallerFormat`: l'alt con meno canali (12 invece di 20; stessa dimensione massima, ma cambia l'endpoint context); 3) coda più corta (8, 6, 4, 3). Ciò che funziona si ricorda per la scheda aperta.
- Aggirare subito, senza questa build: spegnere «Driver USB dell'app per tutte le schede» nella pagina Audio. Android vede la Tascam sul tablet (USB-Audio - US-20x20), ma con lui il tablet aveva la latenza ingestibile.
- Test su PC: `maxPacketLen` nella scheda simulata (ENOSPC se un pacchetto d'ingresso supera la soglia).
- **Non verificato sul tablet.** Se anche la scala fallisce: il rapporto dirà quale variante ha provato; servirebbero l'output di `dmesg` del tablet (non raggiungibile da un'app) o provare il percorso Android.

### 7v, esito della prova sul tablet (9/11, 22:24)
- Con la build 4e6cd7a+ i quattro tentativi (pacchetti stretti, 12 canali, coda da 3) falliscono tutti con ENOSPC al primo URB d'ingresso.
- **Anche il percorso di Android fallisce sullo stesso tablet**: con «Driver USB dell'app» spento, la Tascam è vista come «USB-Audio - US-20x20», ma l'apertura dell'ingresso dà `ErrorInvalidState` in tutti gli 8 tentativi (anche a 48 kHz, 1 canale). Quindi il limite non è del driver dell'app: il controller USB / il kernel del tablet non riesce ad avviare l'endpoint isocrono d'ingresso della Tascam (EP 0x83, 1024 B).
- Ultimo tentativo aggiunto: URB più piccoli (500, 250 µs; coda di circa 4 ms). Servirebbe l'esito per escludere la dimensione dell'URB; se fallisce anche questo, sul tablet la Tascam non è utilizzabile (S24 sì).
- Da chiedere: collegamento diretto con adattatore OTG, senza hub (nei rapporti si vede solo «USB 2.0 alta velocità», non la topologia).

### 7v, messaggio (10/11)
Se dopo tutti i tentativi il controller risponde ancora ENOSPC, l'errore mostrato è «Il controller USB di questo dispositivo non riesce ad avviare la scheda. Questo dispositivo potrebbe non essere compatibile.» seguito dal dettaglio tecnico tra parentesi. Il tablet SM-X205 non avvia la Tascam né con il driver dell'app né con quello di Android né con Audio Evolution Mobile (che va in crash).

## 7w. Revisione di driver USB e motore: bug e compatibilità (11/11)
Revisione riga per riga di `usbaudio/` e del percorso USB del motore, più l'uso che ne fa l'app. Tutto provato sul PC con la
scheda simulata (driver: 520 controlli, anche con ASan/UBSan e TSan; motore: `engine_tests`), **niente provato sul telefono**.

**Bug trovati**
- **Riapertura ogni 3 secondi.** Se l'apertura col driver dell'app falliva (formato non gestito, interfaccia occupata), il
  controllo periodico (`checkUsb`) riprovava ogni 3 s: messaggio d'errore a ripetizione e scheda staccata ogni volta dal
  driver di Android. Ora dopo 3 aperture fallite di fila (la prima può fallire per caso, subito dopo il collegamento) la
  scheda è segnata come fallita (`UsbDriver.markFailed`) e resta ad Android finché non la si ricollega o non si riaccende
  «per tutte le schede»; il messaggio compare una volta sola.
- **«Per tutte le schede» prendeva anche microfoni e DAC.** Il driver dell'app lavora con una scheda sola: con un microfono
  USB (o un cavo per chitarra) non c'era uscita, con un DAC per cuffie non c'era la chitarra, mentre col driver di Android si
  combinano col telefono. Ora «per tutte» vale per le schede con ingressi e uscite (`UsbDriver.isDuplex`, dagli endpoint
  isocroni); le altre restano ad Android, a meno che Android non le registri.
- **Cuffie USB col microfono a 16 kHz.** Uscita a 48 kHz e microfono a 16: il driver partiva senza ingresso. Ora
  `sampleRates()` dà solo le frequenze comuni alle due direzioni e, se non ce ne sono, `usbOpen` rifiuta con il motivo
  (la scheda resta ad Android, che converte).
- **Avvio «riuscito» senza flusso.** `startUsb` aveva 12 giri: con una coda lunga e URB grandi i tentativi potevano finire
  i giri e uscire dal ciclo come se l'avvio fosse riuscito. Ora ogni uscita dal ciclo è un errore o un avvio vero.
- **Motore acceso ma fermo.** Se l'ingresso mandava solo pacchetti vuoti (all'avvio o dopo), la callback non partiva mai e
  l'app restava «accesa» e muta. Ora l'avvio aspetta i primi frame (3 s) e, in funzione, 3 s senza frame d'ingresso
  interrompono il flusso (stato 2: l'app lo tratta come una scheda staccata).
- **«Latenza minima» peggiore di «Normale» con le schede a piena velocità** (Zoom H4n): 0,5 ms x 8 diventava 1 ms x 8,
  perché un pacchetto dura 1 ms. Ora il driver tiene la durata della coda chiesta (1 ms x 4).
- **Core veloci non riconosciuti sul tablet.** Soglia «almeno metà della capacità massima»: sul Galaxy Tab A8 gli A55
  (544 su 1024) risultavano veloci e il thread non si fissava. Soglia a 5/8: thread sui due A75.
- **Intervallo dei pacchetti.** Con usbfs lo decide il kernel dal descrittore (2^(bInterval-1), a ogni velocità); il driver
  seguiva la regola di snd-usb-audio (solo 1-4 in alta velocità): una scheda con bInterval 5 o più sarebbe stata contata male.
- **Velocità USB sui kernel vecchi.** Senza `USBDEVFS_GET_SPEED` (kernel < 5.2: telefoni usciti con Android 10 o prima) si
  supponeva «UAC2 = alta velocità, UAC1 = piena»: una scheda UAC1 in alta velocità o UAC2 a piena velocità avrebbe avuto i
  pacchetti contati 8 volte troppo o troppo poco. Ora si deduce da descrittori e «device qualifier».

**Compatibilità**
- **Ripiego sul driver di Android.** Se il driver dell'app non avvia la scheda, l'app la restituisce ad Android, aspetta che
  la registri (fino a 3 s) e prova col suo driver (`usbFallbackToAndroid`). Riuscito: resta ad Android. Non riuscito: resta
  l'errore del driver dell'app, che poi riprende la scheda (una scheda che Android non vede non resta senza driver).
- **ENOSPC.** Arriva anche da SET_INTERFACE (xHCI controlla lì la banda). Scala dei tentativi: formato con l'endpoint più
  piccolo che abbia il canale della chitarra (`smallerFormat` + `captureChannels`), poi coda più corta, poi URB più piccoli.
  Tolto il tentativo «pacchetti stretti» (7v): l'ipotesi era sbagliata, il controller riserva banda e memoria secondo il
  pacchetto massimo dell'endpoint, non secondo quanto chiede l'URB; e restando attivo poteva far perdere dati.
  Gli avvii rifiutati non aprono più lo stream di AAudio (gli URB accettati si raccolgono sul posto).
- **Tascam sul Galaxy Tab A8: spiegazione probabile.** Il T618 ha un controller musb, che assegna a ogni endpoint una
  memoria (FIFO) grande almeno quanto il suo pacchetto massimo e risponde ENOSPC se non ne ha: tutti i formati della Tascam
  hanno endpoint da 1024 byte, la Zoom (piena velocità, 196 byte) passa. Torna con quanto visto: fallisce il primo URB
  d'ingresso qualunque sia la coda, e falliscono anche Android e Audio Evolution Mobile. Non verificabile senza il registro
  del kernel; non c'è rimedio dal software.
- **Clock UAC2** tolleranti come in Linux (lettura stantia o assente non blocca l'avvio; la misura dei primi pacchetti dice
  la frequenza vera).
- **Stream silenzioso**: altoparlante, poi auricolare; se il dispositivo non ha uscite sue il driver usa un thread suo
  (lasciar scegliere Android manderebbe lo stream sulla scheda USB: vedi 7s).

**Lasciato com'è (da valutare dopo le prove)**
- Percorso Oboe (schede col driver di Android): riletto, nessun bug trovato; nessuna modifica. Il thread audio lì non è
  fissato sui core veloci: se sull'S24 la riga «Thread USB» conferma che fissarlo abbassa il carico, vale la pena farlo anche lì.
- L'endpoint di feedback in duplex si interroga solo per le statistiche (un URB completato in più ogni millisecondo).
- Se il motore è occupato per più di 4 s, `usbClose` rinuncia e l'app chiude comunque la connessione USB (il driver resta
  con un file descriptor chiuso fino alla prossima apertura): mai visto succedere.

## 7x. Prove dell'11/11 su S24 e tablet (build 9b58fec): cosa dicono i rapporti
**Galaxy S24 (Android 17).** Tascam (cavo USB 2.0, 1 ms x 4) e Zoom H4n col driver dell'app: funzionano. 0 buchi, 0 pacchetti
persi, 0 callback oltre il tempo, CPU media 10-13 %; thread USB in tempo reale fissato sui core 4-9 (ha girato sui 4-6);
cambio 48 ↔ 44,1 kHz dal menu senza problemi. Un adattatore per cuffie («KM_B2 Digital Audio») si ricollega da solo dopo
4 s come sola uscita: l'app lo lascia ad Android, come deve.
Da capire: **pause del thread USB più lunghe della coda**. Tascam, 228 s: 31 pause oltre 3 ms, la più lunga di 24,3 ms; Zoom,
52 s: 5, la più lunga di 7,2 ms. Non sono nella callback del motore (mai oltre il tempo). Una pausa più lunga della coda
(4 ms) lascia il flusso USB senza dati per la differenza, e «buchi 0» non lo conta (conta la scorta fra ingresso e uscita).
All'ascolto nessun difetto. Il rapporto ora dice dove passano: riga «Thread USB», «pause oltre 2 ms: N (in attesa degli
URB, nell'invio, nell'elaborazione), la più lunga di X ms al secondo S (fase)». Attesa = il kernel non consegna gli URB o
non sveglia il thread; invio = `SUBMITURB` (il kernel alloca a ogni invio); elaborazione = il resto del ciclo, callback
compresa. Secondo la fase: coda più lunga di default, buffer degli URB in mmap, o niente `sched_setaffinity` ogni secondo.

**Galaxy Tab A8 (Android 14).**
- Zoom H4n: bene a 44,1 e 48 kHz. Una volta, al primo avvio, il `SET_INTERFACE` dell'ingresso è andato in stallo (EPIPE) e
  nemmeno Android ha più registrato la scheda finché non è stata ricollegata. Ora il driver riprova due volte (50 e 100 ms)
  sugli stalli e sugli errori di trasmissione; non su ENOSPC ed ENODEV, che non cambiano riprovando.
- Tascam col driver dell'app: ENOSPC, ripiego su Android, `ErrorInvalidState` all'ingresso, messaggio sul controller. Come
  previsto in 7w.
- Tascam col permesso USB negato (quindi driver di Android): l'uscita si apre a 192 kHz (la frequenza a cui Android tiene
  la scheda), l'ingresso si apre ma non manda dati. Motore acceso a 192 kHz e muto, con l'avviso «L'ingresso non manda dati
  audio». Conferma l'ipotesi di 7w: l'endpoint d'uscita da 1024 byte passa, quello d'ingresso no. Il motore resta a 192 kHz
  perché il suo convertitore arriva al rapporto 2 (48 ↔ 96), non a 48 ↔ 192: lasciato com'è, riguarda solo le schede che
  Android tiene oltre i 96 kHz quando il driver dell'app non si usa.
- Dopo un permesso negato il driver dell'app non lo richiedeva più fino a ricollegare la scheda: ora riaccendere «Driver USB
  dell'app per tutte le schede» lo richiede.

**Notato e non toccato (fuori dal motore).** Il 10/11 Android ha chiuso l'app sul tablet per uso di CPU in background (9,6 s
in 5 minuti, motore spento): `NamApp` chiama `host.poll()` dieci volte al secondo anche con l'app in background
(`LaunchedEffect` con `delay`), e le pagine Player, Rec e Accordatore trenta.

## 7y. Effetti: ducking nel delay, overdrive trasparente (11/11)

Lavoro fatto a parte e riportato qui.

- **Delay: ducking** (`dsp/Delay.h`, parametri 82-83). Rivelatore di picco sull'ingresso del delay, finestra −48…−34 dBFS
  fissa; le ripetizioni in uscita scendono fino a **−36 dB** («Ducking» 0-100 %, default spento) e risalgono entro 3 dB nel
  «Recupero ducking» (100-2000 ms, default 400). Agisce solo sull'uscita delle ripetizioni, non sul feedback: il buffer non
  si perde. Vale per tutti i modelli.
- **Overdrive trasparente** (`dsp/Drive.h`, tipo 0). `y = tanh(g·x)·tanh(ref)/tanh(g·ref)`, banda intera, nessun filtro prima
  o dopo la curva; `g` 0…+30 dB; `ref` = −12 dBFS. Gain minimo = guadagno unitario, risposta piatta 50 Hz-16 kHz a ogni
  gain; il tono (shelf 2,5 kHz) è piatto a 0,5. Alzando il gain cresce solo la saturazione. Non è un circuito (riferimento:
  Timmy di Paul Cochrane); il Bass non c'è. I preset che usano l'Overdrive suonano diversi (più aperti).
- **Mix dry/drive.** Il ramo pulito è ritardato di `Oversampler4x::kLatency` = 5 campioni, uguale all'oversampler:
  prima, a Mix 50 %, c'era un pettine (−12 dB a 4 kHz) in tutti i tipi di drive.
- Da provare sul telefono: timbro a gain crescente, soglia del ducking con il proprio ingresso, pagina Delay con 9 manopole.

## 7z. NAM parametrici (.pnam) — ramo `pnam-parametric`

- **Runtime separato.** Il NAM Core del fork NeuralAudio (pNAM) non è un sovrainsieme di NeuralAmpModelerCore 0.6.0 usato
  dall'app. Per non toccare il motore dei NAM normali, il runtime pNAM sta in una libreria condivisa a parte (`pnamrt`:
  visibilità nascosta, `-Bsymbolic`, `--exclude-libs ALL`) con una piccola API C (`pnam/PnamApi.h`). Versioni fissate in
  `scripts/setup_deps.sh` (NeuralAudio, il suo Core, math_approx, Eigen).
- **Come amp.** Gli slot NAM 1 e 2 caricano `.nam` normali e parametrici; il tipo si riconosce dal contenuto, non
  dall'estensione (un `.pnam` scaricato da Tone3000 si conserva come `.nam`). Le manopole del modello stanno nel
  `ParamStore` (12 per istanza, valori nell'unità del modello).
- **Come pedale.** Nuovo blocco `Block.PNAM` (indice 12, in coda; gli ordini salvati si aggiornano da soli). Mono.
- **Lite/Full.** Solo versioni Lite per le catture di prova; Lite/Full si cambia ricostruendo la voce e scambiandola
  senza blocchi (`Handoff`).
- **Manopole e interruttori.** Le manopole scorrono in 20 ms; gli interruttori fanno dissolvenza fuori/dentro in un blocco.
- **Verifica.** Test sul PC (`pnam_tests`, con modelli veri di terzi che non sono nel repository): nessuna allocazione nel
  thread audio, stesso risultato a ogni dimensione di blocco. Misurato (x86, blocchi da 96, 48 kHz): King Of Tone Lite ≈1,5 % di un core, Corn G2 Lite ≈2,8 %,
  Marshall Lite CPU ≈8,2 %. **Non verificato:** build Android, Kotlin, prestazioni sul telefono.
- **Interfaccia (non compilata qui: la compila la CI).** Pagina «NAM Pedal» fra gli effetti, costruita come quella del Drive
  (`PnamPage` in `FxScreens.kt`): carica da file, TONE3000 o libreria (il pedale è lo «slot» 3, `PNAM_FX_SLOT`), Lite/Full,
  ingresso e uscita. Nell'amp (`AmpScreen`) le stesse manopole compaiono sopra Input/Output quando il modello è parametrico.
- **Quanti potenziometri? Lo ricava il sistema.** Il file dichiara i suoi controlli (nome, minimo, massimo, predefinito e, per
  gli interruttori, i nomi delle posizioni): il motore li passa all'app in JSON (`PnamInfo.parse`) e l'interfaccia (`PnamControls`)
  disegna una manopola per ogni potenziometro e una fila di tasti per ogni interruttore, **sempre tutti insieme** (le manopole
  si restringono con il loro numero: 96 dp fino a 3, 64 dp oltre 9; massimo 12). Doppio tocco = valore predefinito del file.
  Ricaricando lo stesso modello si ritrovano i valori di prima.
- **Non fatto.** Categoria «Pedali» nella libreria; pedale nei preset globali (i valori delle manopole sì, il file no).

**Richiesta.** (1) Nel delay mancava il ducking: poter abbassare le ripetizioni mentre si suona. (2) L'overdrive deve essere trasparente: acceso con tutto in posizione neutra (tono compreso) non cambia il timbro; alzando il gain il timbro resta e cresce solo la saturazione. Riferimento: Timmy di Paul Cochrane.

**Delay: ducking** (`dsp/Delay.h`, parametri 82-83 in fondo: i preset vecchi restano validi, ducking spento).
- *Cosa fa.* Un rivelatore guarda l'ingresso del delay (picco di L+R, attacco 1 ms, rilascio 80 ms), lo porta in una finestra -48…-34 dBFS (sotto non abbassa, sopra abbassa del tutto) e ne ricava uno stato 0…1 (attacco 6 ms, rilascio scelto dall'utente). Le ripetizioni in uscita sono moltiplicate per `exp(-4,1447 · quantità · stato)`: fino a **-36 dB** a quantità 100 %, -18 dB a 50 %.
- *Dove agisce.* Solo sull'uscita delle ripetizioni, **non sul feedback**: quello che è già nel buffer non si perde e torna intero appena ci si ferma (verificato: con e senza ducking le code coincidono dopo il recupero, 167 dB sotto). Vale per tutti i modelli (digitale, analogico, nastro, reverse), ping-pong e multi-testina.
- *Manopole.* «Ducking» (0-100 %, default 0) e «Recupero ducking» (100-2000 ms, default 400; attiva solo con ducking > 0). Il recupero è il tempo dopo la fine della nota perché le ripetizioni tornino entro 3 dB a ducking pieno: la costante di tempo interna è il 40 % (2,5 costanti = recupero).
- *Soglia fissa* (-48/-34 dBFS sull'ingresso del delay): con il livello consigliato (picco a -12 dB) una nota sostenuta abbassa del tutto, il fruscio sotto -48 dB no. Non c'è un controllo di soglia: se serve si aggiunge.
- *Delay spento.* Il rivelatore guarda sempre l'ingresso: se si suona mentre le code di un delay appena spento finiscono, restano abbassate anch'esse.
- *Costo.* A ducking 0 un filtro a un polo per campione; acceso, in più un rivelatore e un `exp` per campione.

**Overdrive trasparente** (`dsp/Drive.h`, tipo 0).
- *Prima.* HPF 720 Hz prima della curva (ramo saturato), ramo pulito sommato a 0,6·tanh, LPF 700 Hz…6,3 kHz sul tono (a 0,5 ≈ 2,1 kHz) e LPF fisso a 9 kHz. Misurato a tono centrale e gain minimo: +3,5 dB a 1,6 kHz, -6 dB a 3,2 kHz, -21 dB a 6,4 kHz, -43 dB a 12 kHz; a gain massimo da -7 dB a 50 Hz a +37 dB a 1,6 kHz. Cioè una gobba sulle medie, acuti spenti, e un timbro che cambiava con il gain: l'opposto di trasparente.
- *Ora.* `y = tanh(g·x) · tanh(ref)/tanh(g·ref)`, a banda intera, nessun filtro prima o dopo la curva (resta il 4x). `g` va da 0 a +30 dB con la manopola; `ref` = 0,25 (-12 dBFS, il picco che la procedura guidata dell'ingresso consiglia). Il fattore di compensazione vale 1 al minimo (**guadagno unitario a piccolo segnale**) e dà **la stessa uscita a ingresso di riferimento a qualunque gain**: salgono i suoni deboli (sustain), si comprimono i picchi.
- *Tono.* Un solo controllo: shelf sugli acuti a 2,5 kHz, **0,5 = piatto** (coefficienti identità), sotto taglia fino a -14 dB, sopra alza fino a +8 dB. I bassi non si toccano.
- *Misure* (`dsp_tests`, «Overdrive trasparente»): risposta a piccolo segnale piatta 50 Hz-16 kHz con scarto 0,00 dB a ogni gain (prima: decine di dB); gain minimo = 0,00 dB; livello a -12 dBFS da -0,14 a +1,82 dB su tutta la corsa; 3ª armonica a -45,7 / -31,3 / -19,0 / -12,0 / -10,0 dB sotto la fondamentale a gain 0 / 25 / 50 / 75 / 100 % (cresce a ogni passo); rapporti fra le armoniche di una nota debole invariati (0,02 dB); tono 0 / 1: -13,9 / +7,9 dB a 8 kHz; nessuna continua; aliasing a gain massimo a -137 dB (4x); 200 combinazioni casuali stabili.
- *Mix (dry/drive).* Scoperto lavorando sull'overdrive: il ramo elaborato passa dall'oversampler (ritardo di gruppo **5,0 campioni**, costante fino a 4 kHz) e il ramo pulito no, quindi con Mix 50 % c'era un filtro a pettine (-12 dB a 4 kHz, valeva per tutti i tipi di drive). Ora il pulito è ritardato di `Oversampler4x::kLatency` = 5 campioni (anello da 16): Mix 50 % a gain minimo è piatto entro 0,06 dB fino a 8 kHz (-0,8 dB a 12 kHz, cali oltre 16 kHz perché il ritardo sale con la frequenza). Un test fissa `kLatency` al ritardo misurato.
- *Limiti dichiarati.* (1) Non è un circuito: niente diodi né operazionale, una curva tanh. (2) Il Timmy ha due controlli di tono (Bass e Treble); qui c'è solo «Tono»: se serve il Bass si aggiunge come parametro in fondo. (3) A saturazione forte il bilanciamento cambia di qualche dB, perché la fondamentale comprime le armoniche vicine: su una nota a -14 dBFS a gain massimo, sotto 300 Hz +7,3 dB, 300 Hz-1 kHz +3,8 dB, 1-3 kHz +5,4 dB (livello totale +6,8 dB), cioè le armoniche medie scendono di ~3 dB rispetto al resto. È saturazione, non filtro. (4) A gain massimo i suoni deboli salgono di +17,8 dB (rumore compreso): serve il gate.
- *I preset che usano l'Overdrive suonano diversi* (più aperti, senza gobba): è l'intento. Tipi Distortion, Fuzz, Tube e Tape invariati.

**Verifiche.** `dsp_tests` (nuovi: Overdrive trasparente, Delay ducking, ritardo dell'oversampler), `rec_tests`, `engine_tests`: tutti superati. `check_params.py` (84 parametri) e `check_strings.py`: ok. Kotlin non compilabile qui (niente SDK Android): lo compila la CI.

**Da provare sul telefono**: overdrive a tono centrale con la chitarra pulita e poi a gain crescente (timbro stesso, solo più saturazione?), confronto con il Timmy vero; ducking su una frase con pausa (tempo giusto? soglia giusta con il tuo ingresso?); la pagina Delay con 9 manopole nei due layout.

## 7z. Spring reverb realistico e preset di effetto di serie (12/11)

**Problema.** Lo Spring suonava come un delay di ~33 ms con ripetizioni distinte ("bruttissimo effetto delay").

**Modello nuovo** (`SpringReverb` in `dsp/Reverb.h`). Una molla vera è un mezzo dispersivo: le basse frequenze viaggiano più lente delle alte, quindi un impulso diventa un "chirp" discendente (il *drip*) e le riflessioni alle estremità formano un treno denso, non un eco. Implementazione da letteratura (Abel et al. 2006, Välimäki/Parker/Abel 2010-11): catene di allpass del primo ordine "stirate" (56 stadi × stretch 5, coefficiente a<0) dentro un anello waveguide con perdite (passa-basso di smorzamento + passa-alto 180 Hz), 4 molle con lunghezze/coefficienti diversi in corsie SIMD, uscita stereo decorrelata (L = molle 0+2, R = 1+3). Il guadagno d'anello è calibrato sull'RT60 (0,8–4 s con Decay, compensato per la perdita di coda). Normalizzazione di livello `kNorm[Spring] = 1,30`.

**Misure** (`testSpringRealism`): transito 20–40 ms; baricentro spettrale discendente nel tempo; nessun eco isolato (dip locale −4,4 dB contro −165,7 dB del vecchio); correlazione L/R < 0,3; RT60 monotono con Decay e plausibile; risultato identico con blocchi da 128 e da 89 campioni; Size cambia il transito; stabile per 20 s. CPU ≈ 2,3 % di un core su PC (prima ≈ 0,2 %).

**Limiti onesti.** Tarato da letteratura e misure, non all'orecchio: va provato sul telefono. Una molla vera ha più "twang" nelle medio-alte; se serve si possono aggiungere presenza, modulazione lenta e un "drip" non lineare ai transienti forti.

**Preset di effetto di serie** (`rig/FactoryEffects.kt`, installati una volta per id (vedi §7z3), id fissi `fx-…`, solo id mancanti, non toccano il suono attuale; chi li cancella non li ritrova):
- **Delay (11)**: Edge 1/8 puntato (120 BPM = 375 ms), Edge ping-pong largo, Gilmour nastro 1/4 (100 BPM = 600 ms), Gilmour assolo lungo, **Assolo ducked pulito** (digitale, duck 75 %, recupero 450 ms), Assolo ducked caldo (analogico, 60 %, 600 ms), Slapback, Analogico scuro, Reverse ambient, Ottava nei ritorni (shimmer), Testine multiple. I tempi sono coerenti con BPM e suddivisione salvati.
- **Phaser (8)**: 4/6/8/12 stadi (morbido, classico, '70, profondo), sweep lentissimo, rotante veloce, sottile, jet risonante.
- **Chorus (8)**: Chorus (classico, ampio lento, brillante veloce), Ensemble (strings, pad lento), Vibrato (morbido, lento, profondo; mix 100 %).
- **Compressore (8)**: Sustain country, Squash, livellatore trasparente, parallelo, limitatore dei picchi, funk, lead sustain lungo, dComp studio — tutte e tre le modalità.
- **Riverbero (7)**: 3 Spring (surf, da ampli, lungo), Room, Hall, Plate, Shimmer.
- **Altri (9)**: 3 Overdrive trasparenti (lieve/medio/spinto, tono 50 %), 2 Boost, 2 EQ, 2 Gate.

**Verifiche.** `dsp_tests`, `rec_tests`, `engine_tests` superati; `check_params.py` e `check_strings.py` ok. `FactoryEffectsTest` (JUnit) scritto ma non eseguibile qui (niente SDK): lo esegue la CI.

**Regola**: nulla è stato committato né caricato (solo se lo dici tu).

## 7z2. Gate: regolazione automatica (12/11)

Pulsante **Auto** nella pagina Gate (motore acceso). Popup «stai fermo»: 1 s di attesa (i meter hanno ancora in coda il segnale precedente), poi 3 s di misura del **picco massimo** d'ingresso (stesso punto che vede il gate: dopo il guadagno d'ingresso, prima del gate). Soglia = picco + 5 dB, arrotondata al dB, nei limiti −90…−20; il gate viene acceso. È la procedura manuale («il rumore compare a −80 → gate a −75») resa automatica; il picco massimo, non la media, perché il gate apre sui picchi. Se il picco è sopra −45 dBFS non è rumore (stavi suonando): soglia invariata e avviso. Logica in `rig/GateCalibration.kt`, test `GateCalibrationTest` (CI). Nessuna modifica al motore C++. Da provare sul telefono con un pickup rumoroso (single coil) e con ingresso pulito.

## 7z3. Tremolo: nuovo effetto con 3 modi e 7 forme d'onda (12/11)

**Blocco** `kBlkTremolo` (12), aggiunto **in coda** alla catena come l'IR libera: `Block.COUNT` 13; gli ordini salvati con 11 o 12 blocchi si completano con IR e/o tremolo in coda (`Block.upgrade`), spenti, quindi il suono non cambia. Posizione predefinita: dopo il riverbero (come negli ampli Fender, dove il tremolo viene dopo il riverbero a molla); si sposta come ogni pedale. 8 parametri nuovi (84–91): on, modo, onda, rate 0,1–20 Hz, depth, smooth, pulse width, fase L/R.

**Modi.** *Classic*: modulazione d'ampiezza `g = 1 − depth·(1 − u)`. *Harmonic*: due bande divise a 700 Hz modulate in opposizione di fase (tremolo "brownface"), più vellutato. *Pan*: auto-pan a potenza costante (L²+R² costante nel ciclo, picco mai sopra l'ingresso; il centro scende fino a −3 dB a profondità 1).

**Forme d'onda.** Sine, Triangle, Soft square (tanh), Square, **Slice** (finestra aperta per «pulse width» del ciclo, con decadimento: taglio ritmico pizzicato), **Ramp up** (crescendo che ricade di colpo: swell), **Ramp down** (attacco secco che decade: sega). *Pulse width* sposta il punto d'inversione di seno/triangolo/quadre (asimmetria), la larghezza dell'impulso di Square/Slice e la curvatura delle rampe. *Smooth* addolcisce gli spigoli delle forme con salti (da ~0,4 ms a un quarto del periodo: l'attacco/rilascio dell'onda); su seno e triangolo non ha effetto (manopola spenta). *L/R phase* sfasa il canale destro fino a 180°.

**Dettagli di realizzazione.** LFO per campione (uscita identica con blocchi da 1, 89 o 128 campioni); accensione/spegnimento con rampa della profondità di 8 ms (nessun click, a profondità 0 l'uscita è bit-identica all'ingresso); spento a riposo = nessuna CPU. Il blocco resta mono se il segnale è mono e non serve il secondo canale (Pan, oppure L/R sfasati): così, davanti ai NAM, non forza la somma stereo→mono. Nella pedalboard è `keepsStereo` (come l'IR libera): l'indicatore mono/stereo non lo considera, anche se in Pan rende stereo.

**Tempo.** Nella pagina Tremolo, i chip delle suddivisioni (1/4, 1/8 puntato, 1/8, 1/4 terzina, 1/16) impostano il Rate dal BPM della pagina Delay (tap tempo): `rate = BPM / (60 · fattore)`, stessi fattori del delay. È un setter, non un aggancio continuo: il preset salva i Hz.

**Preset di serie (17)**, in `FactoryEffects`: amp blackface 5 Hz, vibrato channel profondo, surf (triangolo 8 Hz), brownface armonico, armonico lento sognante, ottico morbido (soft square), bias asimmetrico, quadra netta stutter, quadra morbida ritmica, slice 1/8 e 1/16 a 120 BPM, swell (ramp up), pompa (ramp down 1/4 a 90 BPM), auto-pan largo, ping-pong stereo, stereo opposto, respiro lento. Coprono i 3 modi e tutte le 7 onde (verificato da `FactoryEffectsTest`). **Installazione**: ora si ricordano gli **id già offerti** (`factory_fx_ids`) invece di un flag unico: un aggiornamento aggiunge solo i preset nuovi, chi ne ha cancellato uno non lo ritrova (sostituisce il flag `factory_fx_v1` della §7z, mai uscito in una build).

**Verifiche.** `dsp_tests` (nuovi: profondità 0 identica per tutti i modi/onde; seno 0–1 a 5 Hz; triangolo a profondità 0,5; quadra netta/morbida e duty 25/50/75 %; slice; rampe monotone; stereo opposto; pan a potenza costante e picco ≤ 1; armonico in opposizione; blocchi 128/89/1 identici per tutte le 21 combinazioni; accensione/spegnimento; 4 test nella catena completa), `engine_tests`, `rec_tests` superati; `check_params.py` (92 parametri, 13 blocchi) e `check_strings.py` ok. Test JUnit nuovi/aggiornati (`RigLogicTest`, `FactoryEffectsTest`) non eseguibili qui: li esegue la CI.

**Da provare sul telefono**: sensazione delle onde (Square/Slice/Ramp) con la chitarra, soprattutto Smooth e Pulse width; Harmonic vs Classic; Pan con cuffie; tremolo prima dei NAM (mono) e dopo il riverbero.

## 7z4. EQ parametrico, Pitch/Octaver (stile OC-3 e POG), Wah automatico (12/11)

**Blocchi e posizione.** Due blocchi nuovi, `kBlkWah` (13) e `kBlkPitch` (14): `Block.COUNT` 15 (il motore salva l'ordine a 4 bit per blocco: massimo 16). Gli **indici dei blocchi non cambiano**, ma l'**ordine predefinito non è più l'identità**: `Gate Comp Wah Pitch Boost Drive NAM1 NAM2 EQ Chorus Phaser Delay Riverbero IR Tremolo` (wah e pitch davanti ai saturatori, come in una pedaliera). Il motore parte con l'identità e Kotlin invia l'ordine all'avvio (`nativeSetChainOrder`). `Block.upgrade`: gli ordini salvati con 11, 12 o 13 blocchi si completano inserendo ogni blocco mancante subito dopo il suo predecessore dell'ordine predefinito (IR dopo il riverbero, tremolo dopo l'IR, wah dopo il compressore, pitch dopo il wah); i blocchi nuovi sono spenti, quindi il suono non cambia. Parametri nuovi 92–130 (`kNumParams` 131), solo in coda.

**EQ parametrico** (`ParamEq.h`, modo 1 del blocco EQ; il modo 0 «3 bande» è invariato). Sezioni biquad RBJ in serie: low cut (≤ 22 Hz = escluso), shelf bassi, due campane (frequenza, ±15 dB, Q 0,2–12), shelf alti, high cut (≥ 19 kHz = escluso), livello ±12 dB (rampa). Le sezioni piatte (|dB| < 0,05) saltano il calcolo; il filtro si ridisegna solo quando cambia un suo parametro; cambiando modo gli stati si azzerano. Nella pagina EQ, con il parametrico, c'è la **curva di risposta** (`EqResponse.kt`: stesse formule del motore, ±18 dB, 20 Hz–20 kHz, testata in `EqResponseTest`).

**Pitch/Octaver** (`Octaver.h`, `AlignedShifter.h`). Un unico blocco con 5 modi:
- **POG**: 5 voci −2, −1, dry, +1, +2 ottave con livelli indipendenti + Detune (±50 ¢ sulle voci trasposte: effetto 12 corde), Attack (la voce entra lenta, inseguendo l'inviluppo del suono), Filter (passa-basso 250 Hz–16 kHz sulle voci). *Rifatto in §7z13: ora si chiama «Poly» e usa un banco di filtri.*
- **Octave** (OC-3): −1/−2 ottave polifoniche, funziona con gli accordi.
- **Classic** (OC-2): sub-ottave monofoniche a onda quadra (flip-flop con trigger di Schmitt e inviluppo): suona una nota alla volta, suono d'epoca.
- **Drive**: ottave polifoniche + saturazione (tanh).
- **Shifter**: ±24 semitoni + detune, con mix: armonie (quinta, terza, whammy giù…).
La trasposizione è un granulare a doppia testina con **allineamento di fase** (la finestra successiva parte dove la correlazione con la precedente è massima, ricerca grossolana + fine): senza, il crossfade fra testine scorrelate dava battimenti (440 Hz → 420 Hz misurati). Finestre: −2 oct 80 ms, −1 56, +1 36, +2 26, shifter 56. Latenza delle voci trasposte ≈ metà finestra + 7 ms (25–47 ms); il suono pulito non è ritardato. Il blocco è mono (somma stereo→mono davanti), spento = zero CPU, on/off con dissolvenza.

**Wah automatico** (`AutoWah.h`): filtro a variabile di stato TPT, passa-banda/basso/alto, 280 Hz–3,2 kHz esponenziale, Q = 1,5·8^q. Modi: **Envelope** (sensibilità, attack/decay dell'inseguitore, direzione su/giù), **LFO** (rate 0,05–15 Hz), **Manual** (la posizione è «Freq»: si può mappare su un pedale di espressione MIDI, come ogni parametro del `Specs.all`). Mix per la miscela col pulito. Coefficienti aggiornati ogni 4 campioni.

**CPU** (PC, un core): catena completa con tutti gli effetti 3,3 % (era 1,7 %); pitch + wah ≈ 1,6 %. Limiti noti: in Octave con accordi molto fitti le ottave sotto sono un po' meno pulite (le voci sono polifoniche ma non è un vero tracking per nota); il Classic richiede note singole.

**Preset di serie** (`FactoryEffects`): 9 EQ parametrici (scoop, spinta medi, bassi stretti, telefono, aria, caldo, anti-fizz, acustica, wah bloccato), 16 pitch (POG 12 corde/organo/sub/shimmer/completo, OC-3, OC-2, octave fuzz, quinta/quarta/terza/ottava/whammy, doppio detune), 10 wah (funk, quack, giù, yow, passa-alto, Mu-tron, delicato, LFO lento/veloce, manuale).

**Verifiche.** `dsp_tests` (nuovi `testParamEq`, `testOctaver`, `testAutoWah`: risposta in frequenza, blocchi di dimensione diversa identici, frequenze dominanti delle voci, modi, attack, filtro, wah envelope/LFO/manual, catena completa a 15 blocchi), `engine_tests`, `rec_tests` superati; `check_params.py` (131 parametri, 15 blocchi) e `check_strings.py` ok. Test JUnit nuovi/aggiornati (`RigLogicTest` con l'ordine predefinito non identità e gli upgrade da 11/12/13 blocchi, `FactoryEffectsTest`, `EqResponseTest`) e il codice Kotlin delle pagine non compilati qui: li esegue la CI.

**Da provare sul telefono**: Octave su corde singole e su accordi (pulizia, latenza percepita a 25–45 ms, tasto Attack); POG con Detune e Filter; Classic vs Octave; Shifter in armonia; wah Envelope con plettrata dolce/forte e Manual su pedale MIDI; la curva dell'EQ parametrico mentre si girano le manopole.

## 7z5. IR: segnalazione «sdoppiamento» e file «._» di macOS (13/11)

**Segnalazione.** Con le IR «Deluxe Reverb Oxford – Lean» (48 kHz/24 bit extensible e 44,1 kHz/32 bit intero, 731 ms) accese si sente il segnale sdoppiato, una sola ripetizione netta, sia col motore a 48 che a 44,1 kHz. Una terza IR (`._MRSH_1968_4x12…wav`) non viene riconosciuta.

**Analisi dei file.** Le due Deluxe sono pulite: un solo impulso, −60 dB a 50 ms, −100 dB a 200 ms, nessun picco secondario, autocorrelazione senza ritardi significativi (solo le riflessioni interne a ~2,2 ms). Il file MRSH è un *sidecar* AppleDouble (`00 05 16 07`, «Mac OS X», 4 KB): macOS lo crea accanto a ogni file copiato su chiavette e zip e contiene solo metadati. La IR vera è il file omonimo senza «._».

**Analisi del codice (sul PC, con i file veri).** `decodeWav` → `prepareTaps` → `PartitionedConvolver` (275 partizioni a 48 kHz, 252 a 44,1) riproduce la convoluzione diretta con errore 5·10⁻⁹ con blocchi da 89, 96, 128 e 192 campioni, anche compilando con `-O3 -ffast-math` come su Android; un click non produce alcun picco secondario sopra −100 dB; costo 0,8 % di un core. `ampWet`, il blocco `kBlkIr`, `Handoff`, `BypassRamp` e il mix col player non introducono copie ritardate. **Quindi lo sdoppiamento non nasce dalla convoluzione né dal file**: va cercato sul telefono (vedi sotto).

**Cosa cambia.**
- `IrLoader.h`: un file AppleDouble è rifiutato con «File di sistema macOS (._), non è la IR: carica il file con lo stesso nome senza «._»» (tradotto in `EngineText`, chiavi `engine_apple_double`). La Libreria e lo zip di TONE3000 già scartavano i file che iniziano con «.».
- `ir_tests`: caso AppleDouble; IR sintetica da 730 ms (≥ 270 partizioni) con click → nessuna energia sopra −60 dB dopo 100 ms.

**Da verificare sul telefono (ipotesi, in ordine).**
1. Monitor diretto della scheda USB (l'H4 e molte schede mescolano l'ingresso all'uscita): si sente la chitarra secca dalla scheda più quella dell'app con la latenza del motore. Senza IR le due si fondono? Prova con il monitor della scheda a zero.
2. Distanza dell'eco: se è pari alla latenza misurata in Audio › Diagnosi, è il punto 1 o un raddoppio di percorso (stream aperto due volte: controllare nel rapporto i tentativi d'avvio e `EngineGuardService`).
3. Se l'eco compare anche con una IR corta (50–100 ms) o solo con queste da 731 ms; se compare con il pedale IR (slot libero) oltre che con l'IR del NAM.
4. Salvare il rapporto di diagnosi subito dopo averla sentita (carico CPU, xrun, buffer scelto, latenza).

## 7z6. Driver USB: misure d'arrivo degli URB nel rapporto (15/11)

**Perché.** Rapporto del 15/11 dal tablet Teclast P40HD (Android 12, core 6+2 a 1,61 GHz) con la Scarlett 6i6 (UAC2, USB 2.0 alta velocità) col driver dell'app: crepitio continuo a qualsiasi frequenza e buffer. Cosa dicevano i numeri: 1-2 «buchi d'uscita» al secondo (262 in 133 s, 1194 in 518 s, 770 in 760 s; 82 in 83 s a 44,1 kHz), carico CPU 5-14 %, il thread quasi mai in attesa di un core, 0 errori USB, e gli scatti già nell'ingresso grezzo (stesso conteggio nella chitarra dentro il motore, quindi prima dell'elaborazione). I «pacchetti stimati» erano sempre esattamente 16 per buco (4192/262, 19104/1194, 12328/770, 1312/82, 2088/130, 2824/176, 48/3).

**Cosa dice il codice.** In duplex a specchio (`SyncMode::Mirror`) l'uscita copia il numero di frame di ogni pacchetto d'ingresso e legge la scorta (`mFifo`) scritta dalla callback a ogni URB d'ingresso. La scorta è `fPb + max(fPb, fCap)/2 + 4` = 76 frame (1,6 ms) a 48 kHz con URB da 1 ms, e **non dipende dalla coda degli URB**: i buffer 1-4 dell'app (coda da 4, 8 o 12 ms) proteggono dalle pause del thread ma non toccano la scorta. Un buco d'uscita = la scorta si svuota = gli URB d'ingresso arrivano con più di ~1,6 ms di ritardo mentre quelli d'uscita sono puntuali. Un «pacchetto stimato» = un pacchetto d'uscita riempito senza che fosse arrivato il pacchetto d'ingresso da copiare (`mMirrorMisses`): 16 sono due URB d'uscita interi (8 pacchetti l'uno) senza un URB d'ingresso nuovo, quindi ogni buco è un ritardo di almeno 2 URB sul solo ingresso. Le pause del thread (`pause oltre 2 ms`: 42, 82, 241) sono molte meno dei buchi e non lo spiegano: se escono gli URB d'uscita ma non quelli d'ingresso il thread lavora e nessuna pausa risulta.

**Ipotesi (da confermare).** Il controller o il kernel del tablet completano gli URB d'ingresso in ritardo o a gruppi. Sull'S24 lo stesso driver dà 0 buchi. Il Tab A8 (Unisoc T618, musb) già rifiutava gli endpoint d'ingresso da 1024 byte con la Tascam.

**Cosa misura ora il rapporto** (`UsbAudioDevice::arrivalReport`, righe dopo «Thread USB:», anche nel registro all'arresto):
- **Arrivi dell'ingresso e dell'uscita**: intervalli fra due completamenti dello stesso verso, in multipli della durata dell'URB (a gruppi < 0,25, normali < 1,5, in ritardo 1,5-2,5 / 2,5-4 / oltre 4), con il più lungo e il secondo in cui è successo. Il ritardo dei soli URB d'ingresso con l'uscita puntuale è la prova dell'ipotesi.
- **Pacchetti d'ingresso**: totali, vuoti, più corti o più lunghi del nominale, il più grande, la serie di pacchetti vuoti più lunga (il controller li unisce o li perde?).
- **Primi 20 buchi d'uscita**, uno per riga: secondo, scorta prima della lettura / frame mancanti, tempo dall'ultimo URB d'ingresso e dall'ultimo d'uscita, pacchetti senza copia dal buco precedente.
- **Primo URB d'ingresso** (stato e byte dei primi 8 pacchetti) e «primi frame dopo N URB», per il primo avvio che fallisce con tutti i pacchetti saltati (EXDEV): accaduto due volte (14/11 e 15/11), il secondo avvio riesce.
- **Chip e USB** nel rapporto (`chipAndUsbHostInfo`): SoC, hardware, kernel, controller in modo dispositivo (`/sys/class/udc`) e radici USB (`/sys/bus/usb/devices/usb*/product`), con «?» per ciò che Android non lascia leggere.

**Verifiche.** `engine_tests` con la scheda simulata (righe presenti nello stato e nel registro; il tempo del simulatore è virtuale, quindi gli intervalli e l'elenco dei buchi non si possono provare lì); ASan/UBSan puliti. Nessun cambio di comportamento del driver.

**Da fare dopo il prossimo rapporto dal tablet** (con la prova di Audio Evolution Mobile a 48 e 44,1 kHz): se gli URB d'ingresso arrivano in ritardo di oltre 2 URB, scorta adattiva che cresce a ogni buco (come il margine del ponte d'ingresso nel percorso Oboe, fino a 6-8 ms) e indipendente dalla coda; poi capire il primo avvio con EXDEV (riavvio automatico dell'interfaccia).

## 7z7. Debug di compatibilità — punto di ripresa 1: duplex col controller che salta microframe (17/11)

Lavoro su un ramo a parte, qui e nel driver. `docs/DRIVER-USB.md` non esiste: le note del driver stanno qui (§7r-§7z6) e in `ANALISI.md`.

**Fatto (verificato sul PC, da provare sul telefono).**
- Le due copie del driver sono di nuovo identiche (`usbaudio/` qui e nella repo del driver), così come `tests/host/FakeUsb.h`.
  Le misure d'arrivo del 15/11 sono anche nella repo del driver; dopo l'arresto il rapporto diceva «URB da 0.00 ms».
- Simulatore: guasti iniettabili (`fake::Config`): URB d'ingresso o d'uscita consegnati in ritardo e a gruppi
  (`capLateEvery/capLateUf`, `pbLate*`), jitter (`jitterUf`), microframe saltati dal controller con l'audio unito al
  pacchetto dopo o perso (`capSkipEvery`, `capSkipLoses`, `pbSkipEvery`), pacchetti vuoti con i frame nel successivo
  (`capEmptyEvery`), EXDEV su tutte le prime N attivazioni (`capExdevActivations`), ESHUTDOWN (`shutdownAtUf`), errori
  d'invio (`submitFailAtUf/Errno`), cambio di frequenza della scheda (`rateChangeAtUf/To`). Scheda tipo Scarlett 6i6.
- **Teclast + Scarlett riprodotto**: il «16 pacchetti stimati per buco» esce esatto solo con microframe d'ingresso saltati
  (uno ogni ~250 = 2 buchi al secondo, come nel rapporto). Un URB solo in ritardo dà un buco e poi la scorta si rialza.
  Correzione nel driver (generale, nessuna eccezione per scheda): pacchetto doppio e pacchetto stimato si abbinano;
  frame persi senza errore → silenzio della stessa durata (livello basso oltre un URB per 2 finestre di 16 ms); scorta che
  sale di mezzo URB a ogni buco fino a 8 ms. Su una scheda sana non scatta niente (lo controlla `expectClean`).
- Test resi stabili: `engine_tests` «ingresso che si ferma» falliva a caso col PC carico (tempo simulato non fermo).

**Non coperto**: il controller che salta microframe solo in **uscita** (la scheda perde quell'audio; scorta che sale,
eccessi); `SyncMode::Trimmed` (bInterval diversi fra ingresso e uscita) con microframe saltati e pacchetti che non entrano
nell'endpoint: già così prima, l'uscita segue i frame ricevuti e la scheda ne riceve meno.

**Resta** (in ordine): (b) EXDEV al primo avvio; (c) ENOSPC; (d) pause su S24; (e) `host.poll()` in background; audit.

**Rilanciare i test.**
```
bash scripts/setup_deps.sh
cmake -S tests/host -B build-host -DCMAKE_BUILD_TYPE=Release && cmake --build build-host -j4 && ./build-host/engine_tests
cmake -S tests/host -B build-asan -DNAM_TESTS_SANITIZE=ON && cmake --build build-asan -j4 && ./build-asan/engine_tests
# repo del driver
cmake -S tests/host -B build-host -DCMAKE_BUILD_TYPE=RelWithDebInfo && cmake --build build-host -j4 && ./build-host/usbaudio_tests
cmake -S tests/host -B build-asan -DUSBAUDIO_SANITIZE=ON && cmake --build build-asan -j4 && ./build-asan/usbaudio_tests
SRC=usbaudio/src/main/cpp; g++ -std=c++17 -O1 -g -fsanitize=thread -I$SRC -Itests/host tests/host/usbaudio_tests.cpp \
  $SRC/usbaudio/UacDescriptors.cpp $SRC/usbaudio/UsbAudioDevice.cpp $SRC/usbaudio/UsbLog.cpp -o usb_tsan -lpthread && ./usb_tsan
```

## 7z8. Debug di compatibilità — punto di ripresa 2: EXDEV, ENOSPC, pause, background, audit (17/11)

Matrice completa in `docs/COMPATIBILITA-USB.md`. Tutto verificato sul PC (Release, ASan/UBSan, TSan), **niente provato sul
telefono**. Kotlin non compilato qui (manca l'SDK Android): lo compila e lo prova la CI.

| Problema | Causa | Prova che lo riproduce | Correzione |
|---|---|---|---|
| Teclast + Scarlett: 1-2 buchi/s, 16 pacchetti stimati per buco | il controller salta un microframe d'ingresso ogni ~250; l'uscita stimava il pacchetto e poi copiava anche quello doppio | `usbaudio_tests` «Teclast + Scarlett…», `engine_tests` Scarlett con microframe saltati (prima 16 buchi in 8 s, nota a 439,2 Hz) | abbinamento pacchetto doppio/stimato, silenzio al posto dei frame persi, scorta che sale fino a 8 ms (§7z7) |
| EXDEV su tutti i pacchetti al primo avvio (Teclast, 14 e 15/11) | controller che non serve l'endpoint finché non si riattiva l'interfaccia | `capExdevActivations` (prima: 3 s e poi errore) | riconosciuto in 250 ms, interfacce a riposo, 100 ms, un nuovo tentativo |
| Tab A8 + Tascam: ripiego su Android acceso e muto | il controller non serve l'endpoint d'ingresso da 1024 B nemmeno col driver di Android | `engine_tests` ENOSPC: errno nel nuovo `kStatUsbStartErrno` | dopo un ENOSPC, se l'ingresso non manda dati entro 6 s il motore si ferma e resta il messaggio sul controller |
| Pause del thread USB oltre la coda (S24) | non riproducibile qui (kernel e scheduler veri) | — | solo misure: pause ripartite su un altro core e subito dopo la richiesta dei core veloci |
| CPU in background (tablet, 10/11) | `host.poll()` a 10 Hz e pagine a 30 Hz anche con l'app non visibile | — (Kotlin) | `PlayerHost.foreground`: in secondo piano solo col motore acceso |
| URB rifiutato una volta (ENOMEM) | l'URB usciva dalla coda per sempre | «invio di un URB rifiutato una volta» (6 URB invece di 8) | si rimanda ai giri successivi |
| Scheda che cambia frequenza dal pannello a flusso avviato | controllo solo all'avvio: audio al 9 % di velocità sbagliata | «la scheda cambia frequenza da sola», `engine_tests` 48 → 44,1 kHz | finestre di 250 ms: stato 2 con la frequenza nuova, l'app riparte |
| Q16Sizer con pacchetti lunghi ad alta frequenza | shift a 32 bit | `Q16Sizer` con bInterval 11 a 96 kHz (32768 invece di 98304) | 64 bit |
| Rapporto a motore fermo: «URB da 0.00 ms» | durata letta dai flussi già liberati | arrivi dopo l'arresto | durata nella sessione |
| Prove instabili col PC carico | tempo simulato libero | — | `holdAtUf` nella prova «ingresso che si ferma», `pacedUfPerMs` nelle prove senza attesa |

**Audit senza difetti trovati**: AAudioHost (rinuncia, callback in ritardo, chiusura dopo il ciclo), ordine di spegnimento
(thread USB → ADPF → interfacce → fd), distruttore del motore, doppio avvio, uscite anticipate di `start()`/`startUsb()`
(interfacce a riposo, URB raccolti, nessun thread né stream AAudio, motore spento), divisioni per zero, NaN dalle schede float
(il motore li toglie prima della catena), 50 avvii e arresti senza perdite (ASan), descrittori anomali (fuzzing), TSan su
`engine_tests` (solo i falsi positivi noti di `std::timed_mutex`).

**Ipotesi annotate, non corrette alla cieca.**
- `usbClose` che rinuncia dopo 4 s: Kotlin chiude comunque la connessione e il driver resta con un fd chiuso (o riusato da
  un altro file) fino alla prossima apertura; le ioctl fallirebbero con ENOTTY/EBADF. Mai visto. Rimedio possibile: `dup()`
  dell'fd nel driver (ma la scheda resterebbe presa finché il driver non chiude).
- Le pause oltre la coda sull'S24: secondo la fase nel prossimo rapporto, coda più lunga di default (più latenza: scelta
  dell'utente), buffer degli URB in mmap di usbfs (niente allocazioni del kernel a ogni invio) o niente affinità ogni secondo.

**Proposte (cambiano ciò che vede l'utente: non fatte).**
- Ricordare per scheda la scorta del duplex cresciuta (come `StartMemory` per il margine del ponte): la sessione dopo
  partirebbe senza i primi buchi, con qualche ms di latenza in più.
- Con un ENOSPC definitivo (Tab A8 + Tascam), segnare la scheda come incompatibile per quel telefono e non riprovare la
  scala dei tentativi a ogni avvio.

**Rilanciare i test**: comandi in §7z7; in più TSan del motore:
```
cmake -S tests/host -B build-tsan -DCMAKE_BUILD_TYPE=RelWithDebInfo -DCMAKE_CXX_FLAGS="-fsanitize=thread -O1 -g" \
  -DCMAKE_EXE_LINKER_FLAGS="-fsanitize=thread" && cmake --build build-tsan --target engine_tests && ./build-tsan/engine_tests
```

## 7z9. Debug di compatibilità — punto di ripresa 3: ultime correzioni (17/11)

- **Silenzi inventati dopo un eccesso di scorta.** Il taglio della scorta per eccesso la portava sotto il riferimento del
  controllo del livello (§7z7), che lo prendeva per frame d'ingresso persi: con microframe saltati solo in uscita 54
  silenzi in 10 s, il codice di prima nessuno. Ora il controllo riparte dopo il taglio, come dopo un buco
  (`usbaudio_tests` «microframe d'uscita saltati: nessun silenzio inventato», prima rosso).
- **EXDEV che non passa nemmeno riattivando l'interfaccia**: invece di «Scheda USB: la scheda non manda audio…» il motore
  dice «Il controller USB di questo dispositivo non riceve l'audio dalla scheda (pacchetti d'ingresso tutti saltati).
  Ricollega la scheda, possibilmente senza hub; se non basta, questo dispositivo potrebbe non essere compatibile.» e
  `kStatUsbStartErrno` vale 18 (`UsbAudioDevice::lastStartAllMissed()`; `engine_tests`, «EXDEV sempre»). Il ripiego su
  Android resta com'era: il controllo dell'ingresso muto dopo il ripiego (§7z8) vale solo per ENOSPC.

**Fatto tutto quello che si poteva fare sul PC.** Restano le righe scoperte della matrice (`COMPATIBILITA-USB.md`) e le prove
al telefono. Test: comandi in §7z7 e §7z8. Driver: 875 controlli (Release, ASan/UBSan, TSan).

## 7z10. IR: «seconda botta» nei file Fender, selettore di lunghezza, cambio senza click (24/11)

**Correzione di §7z5.** Le due Deluxe Reverb Oxford *non* sono pulite: dopo ~340 ms di silenzio quasi digitale (−110…−137 dB)
a **582 ms** ricomincia una seconda risposta, quasi tutta bassi, di ~150 ms (energia −40 dB rispetto alla IR). Uguale nel file a
44,1 kHz e in quello a 48/24, per questo cambiare frequenza non serviva. Anche *Fender Brownface Deluxe More/Less Mids* (IR Maker)
hanno una botta a **171 ms** (−47/−58 dB). Con il profilo Deluxe Reverb 1965 (A2 Full) nel motore vero, a 48 e 44,1 kHz, dopo una
nota breve l'uscita sta a −46 dB per 150 ms dove senza botta è a −105 dB: è la «ripetizione singola». La V30 4x12 è pulita.
Convolutore e lettura WAV confermati esatti (errore ~1e-7 contro la convoluzione diretta). Il plugin NAM non la fa sentire perché
taglia ogni IR a 8192 campioni (AudioDSPTools, `mMaxLength`); l'app tiene fino a 1 s (2 s il pedale IR).

**Selettore di lunghezza** (pagina Amp, voce IR di ogni modello, e pedale IR): Nat. · 8192 · 4096 · 2048 · 1024. Parametri
170–172 (`kAmp1IrLen`, `kAmp2IrLen`, `kIrFxLen`, 0 = naturale, predefinito), nei blocchi NAM 1/NAM 2/IR, quindi in preset e
backup. I campioni si contano a 48 kHz (8192 = 170,7 ms anche col motore a 44,1). Il taglio usa la dissolvenza che c'era già
(ultimo decimo) e la normalizzazione d'energia: nessun salto di volume. A 8192 la Oxford e le Brownface suonano come ripulite
(coda oltre 150 ms −80 dB). Cambio: `setParamRaw` → coda dei comandi (`onceKey` «ir_len») → `AudioEngine::applyIrLengths()`
rifà dalla IR in memoria le IR con lunghezza diversa (mai nel thread audio); `loadIr`, `rebuildIrs` e l'esportazione
(`Renderer`) usano la lunghezza del parametro.

**Seconda botta tolta da sola** (`dsp::lateBurstStart`, in `prepareTaps`, tutte e tre le IR). RMS su 5 ms misurato ogni ms.
«Ritorno» = risalita di oltre 10 dB sopra il massimo dei 25 ms precedenti. Conta **solo il primo ritorno** della IR; si taglia
(5 ms prima) solo se: è dopo 30 ms, nei 5 ms seguenti risale di oltre 20 dB, i 25 ms prima erano tutti sotto −90 dB dal picco e
dopo c'è meno di 1/3000 (−35 dB) dell'energia di prima. Altrimenti la IR resta identica campione per campione. Perché ogni regola:
- *solo il primo ritorno*: in un'eco voluta le ripetizioni basse sono come la botta; se il primo ritorno ha energia vera
  (pre-delay di un riverbero, prima ripetizione) anche gli altri fanno parte della IR;
- *10 dB per «ritorno», 20 per tagliare*: con code ripide uno spostamento di 1 ms cambia il livello di 4–5 dB; senza margine una
  ripetizione restava sotto soglia e la successiva sopra (trovato con lo stress test);
- *finestre che scorrono di 1 ms* e *massimo dei 5 ms seguenti*: il livello di un attacco non dipende da dove cade;
- *ritorni cercati da 5 ms*: un'eco con la prima ripetizione a 29 ms veniva saltata (stress test);
- *−90 dB*: le IR registrate hanno un fondo più alto e non arrivano mai qui (Brownface −97/−101, Oxford −136);
- *energie sommate direttamente*: come differenza di somme cumulative, a −150 dB c'era solo arrotondamento (stress test).
Risultato sui file: Oxford tagliata a 569 ms, Brownface a 161 ms, V30 intatta. Limite noto: una IR il cui primo ritorno arriva
dopo ≥ 25 ms sotto −90 dB e vale meno di −35 dB (per esempio un riverbero con pre-delay in silenzio digitale tenuto 35 dB sotto
il diretto) ha la stessa forma del difetto e viene tagliata; i riverberi veri stanno fra −25 e +10 dB.

**Prove.** `ir_tests`: selettore (taps e durata a 44,1/48 kHz, file 44,1/48/96 kHz, naturale = come prima); IR difettose (come
Oxford e Brownface) ripulite con la parte tenuta identica; 2400 IR vere (riverberi RT60 0,25–4 s con e senza fondo, pre-delay in
silenzio fino a −32 dB, eco a più ripetizioni, casse rumorose, corpo acustico, fase lineare, casi casuali) **identiche** a
`prepareTaps` di prima. Fuori dalla CI: stress con 300 000 IR vere casuali (tre semi), 0 tagli, e 300 000 difettose, tutte trovate.

**Cambio di IR mentre si suona** (nuova lunghezza o nuovo file al posto di un altro). Prima la nuova IR partiva con memoria vuota:
click (derivata seconda ×1000). Ora `Handoff<IrFilter, true>` tiene viva la precedente finché il thread audio non la restituisce
(`previous()`/`donePrevious()`; `install()` la libera dopo, `mPrevBusy` alzato prima di pubblicare); la nuova gira in parallelo
per riempire la memoria (fino a 100 ms, o la sua lunghezza), poi dissolvenza incrociata di 20 ms. Le IR si adottano a inizio
blocco anche se il loro blocco non suona (modello spento o assente): prima un caricamento col modello spento aspettava 1 s e
falliva. Le precedenti non usate si restituiscono a fine blocco. `dsp_tests`: 3 cambi di lunghezza col thread audio attivo, IR
dopo il modello e pedale, derivata seconda 1,2e-4 contro 1,1e-4 a regime (senza dissolvenza 1,1e-1). `engine_tests`: IR caricate
e cambiate col motore acceso, anche senza modello, nessuno scatto; a motore fermo e dopo il riavvio la lunghezza resta. CI: nuovo
passo ThreadSanitizer per la consegna con la precedente (`IR_ONLY_THREADS=1`). Invariato: la prima IR che compare nel pedale
mentre si suona entra con la rampa breve di prima.

## 7z11. Auto-wah: inviluppo rifatto, voce Basso (24/11)

**Correzione di §7z4.** Segnalazione: col wah in Envelope né col basso né con la chitarra si ottiene un bel suono. Misurato
simulando `AutoWah.h` con riff DI sintetici (corda pizzicata additiva con decadimento a due stadi, pickup, note stoppate) al
livello della calibrazione d'ingresso (picco massimo −12 dBFS, `InputLevel.TARGET_DB`):
- *Sens faceva da interruttore*: inviluppo lineare in ampiezza, posizione `√(env/ref)` saturata a 1 con `ref` fra −10 e
  −40 dBFS. Da Sens 0,5 in su (default compreso) il filtro restava in cima (3,2 kHz) il 30–98 % del tempo sulla chitarra funk
  e l'88–100 % sul basso; sotto 0,5 si muoveva appena. Nessuna posizione dava uno sweep pieno.
- *Poco reattivo*: sedicesimi a 100 bpm, apertura media per nota 0,26–0,82 ottave (chitarra stoppata), 0,16–0,37 (linea
  legata), 0,11–0,47 (basso): il rilascio esponenziale da 250 ms non lasciava richiudere il filtro fra una nota e l'altra.
- *Preset*: Funk, Quack, Mu-tron in cima il 50–64 % del tempo sulla chitarra funk e il 90–95 % sul basso; «Envelope · giù»
  partiva da Freq 0,3 e sbatteva sul fondo.
- *Basso*: gamma da 280 Hz e passa-banda puro: −11 dB(A) sul riff, fondamentale del Mi (41 Hz) a circa −30 dB, e in cima, dove
  restava, −25 dB.
- *Volume col Q*: il passa-banda normalizzato a +6 dB di picco perdeva ~10 dB dal Q minimo al massimo.

**Nuovo inviluppo** (`AutoWah.h`):
- picco del segnale su una finestra scorrevole [L, 2L] (due secchi; L = 16 ms chitarra, 24 ms basso) e discesa di 25/40 ms nei
  dB: sale subito e non ondula. Mi basso tenuto: 0 cent con la voce Basso, 2 cent con Chitarra (prima 29–107 cent con i Decay corti);
- **livello**: lineare nei dB del picco su 30 dB; Sens sposta il tetto (il picco che apre del tutto) da −3 dBFS (0) a −33 dBFS
  (1). A 0,5 è −18 dBFS: con la calibrazione dell'app una plettrata forte apre tutto, una media circa il 70 %, una leggera il 35–55 %;
- **accento sull'attacco**: (picco − livello recente)/8 dB, con il livello recente che non resta mai più di 8 dB sotto il picco;
  vale il 60 % della corsa e si spegne con τ = Decay/3. Moltiplica il livello (la dinamica resta): il filtro si riapre a ogni
  nota anche suonando legato, poi ridiscende al livello (nota forte tenuta: 40 % della corsa);
- **Attack** = costante di tempo della salita (predefinito 5 ms, era 8). **Decay** = tempo in cui il filtro, a suono fermo, torna
  del tutto alla partenza: discesa **lineare in ottave**, come negli envelope filter a fotoresistenza, invece che esponenziale;
- la posizione si leviga in 15 ms in Manual (il pedale MIDI arriva a 128 gradini) e in 1,5 ms negli altri modi (era 4 ms per tutti).

**Voce Chitarra/Basso** (parametro nuovo `kWahVoice` = 173, `kNumParams` 174, in coda e nel blocco Wah, quindi in preset e
backup; predefinito Chitarra, così preset e backup di prima restano sulla gamma di allora). Basso: gamma un'ottava sotto (140 Hz–1,6 kHz),
finestra del picco più lunga e, nel passa-banda, la fondamentale tenuta da un passa-basso fisso **del primo ordine** a 100 Hz
(uno del secondo ordine, in controfase col passa-banda sotto la sua frequenza, scavava buchi di 25–31 dB fra 100 e 180 Hz).
Selettore in testa alla pagina Wah (testi `cat_guitar`/`cat_bass`); sulla pedaliera il riassunto del blocco mostra «Basso ·».

**Volume**: picco del passa-banda 2,4·√(Q/Q medio), cioè +7,6 dB a metà manopola. Girando il Q il volume resta quello (rumore
bianco: entro 0,2 dB; prima ~10 dB da un capo all'altro) e in media il wah suona come il pulito (riff: −1,4…+0,9 dB(A), basso −0,7;
prima fino a −16). Passa-basso e passa-alto invariati (1/√Q).

**Risultati** (stessi segnali, default, Sens 0,25/0,5/0,75): chitarra stoppata 1,6–2,0 ottave per nota, mai inchiodato in cima;
linea legata 0,76–0,90; basso con la voce Basso 0,87–0,94; anche i segnali senza decadimento rapido iniziale (caso peggiore)
0,5–0,7. Dinamica: plettrate da −42 a −18 dBFS → posizione 0,28 → 0,88, crescente.

**Preset di serie.** Gli id vecchi restano (si installano una volta sola: chi li ha non li vede cambiare); col nuovo motore
funzionano, con aperture circa doppie. «wah-down» sostituito da **wah-down-top** «Envelope · giù dall'alto» (Freq 0,85): id
nuovo, così arriva anche a chi aveva l'altro. Nuovi per il basso: **Basso · funk passa-basso**, **Basso · quack passa-banda**,
**Basso · synth lento**. `FactoryEffectsTest` controlla che ci siano le due voci e che i preset «giù» partano dall'alto.

**CPU**: Envelope 0,057 → 0,090 % di un core del PC (LFO e Manual invariati).

**Verifiche.** `testAutoWah` riscritto: frequenza in Manual con le due voci, volume costante col Q, fondamentale tenuta solo dalla
voce Basso, apertura entro 30 ms, nota tenuta al livello atteso, ritorno entro il Decay, dinamica crescente e Sens, legato che si
riapre a ogni nota (minimo 0,12, misurato 0,36), ondulazione sul Mi basso, LFO, mix 0, tutti i modi × tipi × voci finiti e
indipendenti dalla dimensione del blocco. Eseguito qui in un banco autonomo con la stessa funzione presa da `dsp_tests.cpp`, anche
con ASan/UBSan: tutto superato. `dsp_tests` completo ed `EffectChain.cpp` solo controllati nella sintassi (NAM Core non
scaricabile qui): li esegue la CI. `check_params.py` (174 parametri) e `check_strings.py` ok. Kotlin (pagina, preset,
`RigLogicTest`, `FactoryEffectsTest`) non compilato qui.

**Da provare sul telefono**: Envelope con Sens a metà dopo la calibrazione d'ingresso; funk stoppato e linee legate; basso con la
voce Basso in passa-basso e passa-banda; Attack e Decay corti e lunghi; Down col preset «giù dall'alto»; il volume girando il Q.

## 7z12. Rotary (Leslie): nuovo blocco in fondo alla catena (24/11)

**Richiesta.** Una simulazione di Leslie/rotary da mettere a fine catena, con: (1) volume/drive, (2) pulsante Fast · Brake ·
Slow, (3) balance fra horn e drum.

**Blocco e parametri.** `kBlkRotary` (16), `Block.COUNT` 17, ultimo dell'ordine predefinito (dopo il tremolo); si sposta come
ogni pedale. Parametri nuovi in coda, 174–178 (`kNumParams` 179): on, velocità (0 Slow, 1 Brake, 2 Fast), Drive 0…1, Volume
(dB), Balance (0 solo drum, 0,5 entrambi pieni, 1 solo horn); predefiniti spento, Slow, 0,2, 0 dB, 0,5. Gli ordini salvati con
11–16 blocchi ricevono il rotary **in fondo alla catena** anche se il tremolo è stato spostato (`Block.upgrade`, insieme
`ADDED_AT_END`), spento: il suono non cambia. Backup: nomi `ROTARY_*` in `ParamNames`.

**Ordine con 17 blocchi.** Il motore passava l'ordine al thread audio come 16 cifre da 4 bit in un `uint64_t`: al massimo 16
blocchi, già tutti usati. Ora passa l'**indice della permutazione** (codice di Lehmer: per ogni posizione, quanti blocchi non
ancora usati hanno indice minore, in base 17, 16, …, 1): un numero da 0 a 17! − 1 (< 2^49) nello stesso atomico, fino a 20
blocchi. `EffectChain::packOrder`/`unpackOrder`; l'identità vale 0; `AudioEngine::render` (esportazione) e i test leggono
l'ordine con `unpackOrder`. Scoperto passando a 17: in `pnam_tests` l'ordine «pedale dopo un effetto stereo» elencava 13 blocchi
su 16 (il resto a zero), non era una permutazione e `setOrder` lo rifiutava in silenzio; ora è completo e il test controlla che
venga accettato.

**DSP** (`dsp/Rotary.h`, codice nuovo):
- *Ampli del mobile* (`RotaryPreamp`, usabile da solo nei test): tanh con il punto di lavoro spostato (0,25, armoniche pari) a 4x
  con `Oversampler4x`, poi DC blocker. Drive = ingresso della curva da −18 a +24 dB. Uscita compensata sul **valore efficace** di
  un seno di picco −12 dBFS: stesso volume a ogni Drive (la compensazione sul picco faceva salire l'RMS di 4,7 dB a Drive 1); i
  suoni deboli salgono fino a +9 dB a Drive 1, i forti si comprimono. THD a −6 dBFS: −42 dB a Drive 0 (seconda armonica), −34 al
  predefinito 0,2, −22 a 0,5, −8 a 1. `shape(0)` vale 0 esatto (stessa `fastTanh` per l'offset): silenzio in, silenzio out.
- *Crossover* Linkwitz-Riley del 4° ordine a 800 Hz (somma passa-tutto). Tromba: passa-basso 7 kHz (driver); tamburo: passa-alto
  45 Hz.
- *Rotori*: Slow 0,80 / 0,67 Hz, Fast 6,75 / 5,70 Hz (tromba / tamburo), versi opposti. Velocità del primo ordine con costanti
  diverse in salita e in discesa (tromba 0,32 / 0,55 s, tamburo 1,9 / 1,2 s) più un attrito costante (0,6 / 0,25 Hz/s), così
  arrivano, e in Brake si fermano, in un tempo finito. Irregolarità della cinghia: scarto tipico 0,5 % (tromba) e 0,3 % (tamburo),
  rumore filtrato sotto 0,7 Hz con seme fisso. Misure: Slow→Fast tromba al 90 % in 0,66 s, tamburo in 3,3 s; Fast→Slow 1,1 /
  2,3 s; Fast→Brake fermi in 1,7 / 3,6 s.
- *Geometria*: bocca della tromba a 0,14 m dall'asse; apertura equivalente del tamburo a 0,08 m (il woofer è fermo: poco Doppler,
  molta modulazione d'ampiezza); due microfoni a 0,8 m, tromba a ±60°, tamburo a ±35°. Per ogni microfono 4 percorsi della tromba
  (diretto, pannello dietro a −0,25 m, pannello del lato opposto a 0,35 m, pavimento con la tromba a 0,95 m) e 3 del tamburo
  (diretto, dietro, pavimento a 0,35 m): le riflessioni sono immagini allo specchio della sorgente, che girano al contrario, e
  perdono acuti. Ritardo = lunghezza / 343 m/s (il Doppler viene da sé); guadagno = 1/distanza × direttività: tromba in due bande
  (sotto/sopra 2,2 kHz, minimi −10,5 e −22 dB, fascio più stretto sugli acuti), tamburo −8 dB. Normalizzazione: potenza media sul
  giro = 1 per banda e microfono (percorsi sommati in potenza), acuti della tromba −2 dB, poi +1,3 dB fissi perché chitarra e
  organo escano al livello dell'ingresso.
- *Costo*: la prima versione, tutta per campione, costava 1,68 % di un core del PC. Ora la geometria si calcola ogni 16 campioni
  con rampe lineari in mezzo (a 7 giri/s l'errore sul ritardo è sotto 1/1000 di campione), la tromba si legge con Hermite (basse e
  alte affiancate nella stessa linea: pesi calcolati una volta), il tamburo con l'interpolazione lineare (porta solo < 800 Hz):
  0,57 % di un core, circa il doppio di un phaser a 12 stadi (lo stadio valvolare a 4x ne vale ~0,2). Spento = zero CPU.
- *Latenza*: 5 campioni dell'oversampler più il percorso diretto: un impulso esce dopo 0,17 ms, il picco fra 0,2 e 1 ms secondo
  dove guarda la tromba.
- *Bilancio tonale medio* (rumore rosa, L+R): +2,8 dB a 80–125 Hz (tamburo nel mobile), −1 dB a 500–800 Hz, piatto 1–3 kHz,
  −1,7 dB a 5 kHz, −4,8 a 8 kHz, −10,6 a 12,8 kHz. Stereo: correlazione L/R 0,15 sugli accordi di chitarra (tromba), 0,6 sul rumore
  rosa (più bassi, microfoni del tamburo più vicini fra loro).

**Nella catena.** Un solo ingresso, come il mobile vero: un segnale stereo davanti (chorus, delay, riverbero) si somma (L+R)/2;
esce stereo dai due microfoni (`BlockDef.stereo`). Accensione e spegnimento con dissolvenza dal segnale com'era (anche stereo);
spento e dissolto il segnale è identico bit per bit. All'accensione dopo uno spegnimento le linee si azzerano; i rotori ripartono
dalla velocità e dall'angolo in cui erano. All'avvio del motore (e nell'esportazione) i rotori sono già alla velocità del selettore.

**Interfaccia.** Pagina Rotary: tre pulsanti grandi **Fast · Brake · Slow** (Brake in mezzo, come nel selettore a tre posizioni;
valori 2 · 1 · 0) con una riga che spiega la posizione scelta, manopole Drive, Volume (−24…+12 dB) e Horn/Drum («H 100 · D 60»).
Riquadro della Board: velocità e Drive; nelle skin classiche colore noce scuro. MIDI: azione nuova **«Rotary veloce/lento»**: ogni
pressione alterna Fast e Slow (da Brake riparte Fast); col modo «segue il valore» ≥ 64 Fast, < 64 Slow. Velocità, Drive, Volume e
Balance sono anche nell'elenco del pedale d'espressione (la velocità: 0 Slow, metà corsa Brake, 127 Fast). Preset di serie (8):
organo classico, organo con l'ampli spinto, chitarra pulita e larga, chitarra Fast con più tromba, crunch, solo tromba, solo
tamburo, Brake.

**Limiti dichiarati.** (1) Accelerazione, distanza e apertura dei microfoni e velocità di regime sono fisse: se servono si
aggiungono come parametri in coda. (2) In Brake i rotori si fermano dove capita: con la tromba rivolta a un microfono L e R possono
differire di 6–7 dB, come nel mobile vero. (3) Il modello è geometrico, non misurato su un Leslie (nessuna risposta all'impulso
vera). (4) Per chi non ha mai cambiato la Board i blocchi nuovi partono nascosti (come tremolo, wah e pitch): Board › Setup › tocca
Rotary; la pagina è comunque nella barra degli effetti.

**Verifiche.** `dsp_tests`, nuovo `testRotary`: velocità e inerzia, Brake che ferma; spettro di un seno a 3 kHz (fermo = una riga;
Fast: 9,5 % dell'energia entro ±1 Hz e niente oltre lo spostamento massimo r·ω/c); inviluppo della tromba 19 dB e del tamburo 7 dB
con il periodo di un giro; Balance; Drive; Volume; livello con accordi di chitarra entro 0,4 dB; stereo; latenza; blocchi 128/89/1
identici durante l'accelerazione; 44,1/48/96 kHz con parametri casuali; silenzio esatto. Nella catena: mono → stereo, livello,
accensione e spegnimento senza click, spento identico, chorus stereo davanti; ordine come indice di permutazione (2000 ordini
andata e ritorno, estremi). Tutto superato anche con ASan/UBSan; superati anche `engine_tests`, `rec_tests`, `pnam_tests` e gli
altri. `check_params.py` (179 parametri, 17 blocchi) e `check_strings.py` ok. Kotlin: la logica pura (blocchi, preset, MIDI,
backup) compilata qui con il compilatore Kotlin di Gradle e stub di Android al posto dell'SDK: `RigLogicTest` (con i nuovi test
del blocco, dell'aggiornamento degli ordini a 16 blocchi e del tasto MIDI), `FactoryEffectsTest`, `BackupTest`, `FactorySoundsTest`:
35 test superati. Le pagine Compose non sono compilabili qui: le compila la CI.

**Da provare sul telefono.** Organo e chitarra: Slow ↔ Fast (la tromba che arriva subito, il tamburo che ci mette 3–4 s), Brake;
Drive da 0 a 1 con il volume che resta quello; Balance; il Rotary dopo il riverbero (riverbero dentro il mobile) e prima (stanza
intorno al mobile); il tasto MIDI «Rotary veloce/lento».

## 7z13. Pitch: modo «Poly» rifatto da zero con un banco di filtri (25/11)

**Segnalazione.** Il modo «POG» era lontano dall'originale: 12 corde, organo e sub non venivano. Il nome cambia in **Poly**.

**Perché suonava così.** Era il pitch shifter granulare a due testine (`AlignedShifter`) applicato al segnale intero, con finestre
da 26 a 80 ms. Tre difetti:
- le voci arrivavano 25–47 ms dopo il pulito;
- sugli accordi la correlazione che allinea i grani non trova un periodo comune, e le voci sfarfallano al ritmo dei grani (+1 ogni
  36 ms, +2 ogni 9 ms: ronzio);
- sugli accordi (sintetici) l'energia vicino alle righe giuste ma fuori posto (entro ±12 Hz) superava quella giusta: da +2 a
  +15 dB sul +1 e sul +2, cioè più sporco che segnale.

**Motore nuovo** (`dsp/PolyOctave.h`, codice proprio). È la tecnica dei generatori polifonici a bassa latenza (ERB-PS2: Thuillier,
Lähdeoja, Välimäki, «Real-time polyphonic octave doubling for the guitar», 2016). Il progetto MIT terrarium-poly-octave è stato
letto come riferimento, senza copiarne il codice.
- **Decimazione** a ~12 kHz (D = arrotondamento di fs/12000: 4 a 44,1 e 48 kHz, 8 a 96 kHz). FIR a fase lineare (sinc con
  finestra di Kaiser, 8·D e 18·D prese), polifase. Latenza dei due FIR: 1,1 ms.
- **83 passa-banda complessi** (passa-basso Butterworth RBJ traslato con la trasformazione di Noga) da 36 Hz a ~2,4 kHz. Distanza
  fra i centri 13 + 0,0165·f Hz (14 Hz in basso, 50 Hz in alto); larghezza (−3 dB) = 2 × la distanza (27–105 Hz).
- **In ogni banda** l'ampiezza resta quella e la fase si moltiplica o si divide: +1 = z²/|z|, +2 = z⁴/|z|³. Per −1 e −2 si prende
  la radice del fasore e la radice della radice; il segno lo segue ogni banda da sé e cambia a ogni giro di fase. Le voci sono la
  somma delle bande.
- **Aggancio fra bande**, ogni 2 campioni decimati. Una banda che non è un massimo locale prende il segno della vicina più forte
  (per −2 una delle 4 rotazioni), solo se le due hanno la stessa frequenza istantanea (entro 0,12 della distanza fra i centri).
  - *Senza aggancio*, su 28 note di fila il −1 andava da −10 a 0 dB da una nota all'altra (deviazione 2,85 dB): una parziale vista
    da più bande con segni a caso si cancella in parte. *Con l'aggancio*: deviazione 0,2 dB, e 0,7 dB per il −2.
  - *Senza la condizione di stessa frequenza*, sugli accordi due bande vicine con parziali diverse si riagganciavano di continuo, e
    il −1 risultava 4–6 dB più sporco.
- **+1 su una banda ogni due.** Con la fase raddoppiata le bande lontane dalla parziale (fase dei fianchi ±180°, raddoppiata
  ±360°) si sommano in fase fra loro e contro le vicine: con tutte le bande la risposta ondeggiava di ±8 dB. A passo doppio le
  bande si toccano a −3 dB, dove i ±90° raddoppiati coincidono. +2, −1 e −2 usano tutte le bande.
- **Livelli.** Ogni voce è normalizzata con la risposta calcolata del banco (1 = livello della nota). Il +2 si ferma a 0,1·fs
  decimata (~1,2 kHz d'ingresso), il +1 a 0,2·fs decimata (~2,4 kHz), con bordi morbidi: l'uscita resta sotto ~5 kHz, niente
  aliasing. Sulle voci c'è un passa-alto a 20 Hz.
- **Detune**, solo su +1 e +2 come nel POG2. In ogni banda è uno spostamento di 2·f·δ (4·f·δ per il +2), e le bande di una
  parziale seguono la rotazione del picco. Con una rotazione per banda, due bande vicine sulla stessa parziale battevano: il
  livello ondeggiava di 7–13 dB. Ora ondeggia di 0,1–0,3 dB, e l'intonazione è giusta entro ~1 cent.
- **Attack polifonico.** Inviluppo lento per banda (10 ms…1,2 s): la nota nuova entra piano e quelle tenute non cambiano.
- **Filter.** Passa-basso a variabile di stato (TPT) a 2 poli, 250 Hz…16 kHz, con **Q** 0,71…5,7 (parametro nuovo). Il guadagno è
  compensato (−6 dB nel passante col Q al massimo), così il picco sale meno del Q.
- **Percorso del pulito**, come il tasto Dry FX del POG2 (parametro nuovo): diretto, dall'Attack (inviluppo largo), dal filtro, o
  da entrambi. Con «diretto» e voci a zero il pulito esce identico bit per bit.

**Misure** (`dsp_tests` e banco di prova):
- *Risposta.* Ogni voce entro ±1,5 dB da 100 Hz a 1,5 kHz (+2 fino a 800 Hz, −2 da 140 Hz, sotto agisce il passa-alto).
  Sinusoidi: −1 entro ±0,5 dB, +1 entro ±1 dB.
- *Note pizzicate.* Le armoniche delle voci stanno entro ±1,6 dB da quelle dell'ingresso. Fra le righe del −1: da −60 a −95 dB. Il
  +1 tiene la 3ª armonica della nota a −25 dB (due parziali vicine nella stessa banda).
- *Attacco* (sinusoide che si accende, −6 dB del livello finale, dalla nota più bassa alla più alta): −1 da 13 a 6 ms, −2 da 11 a
  6 ms, +1 da 23 a 14 ms, +2 da 29 a 18 ms. Prima: 25–47 ms fissi, più i grani. Per il pedale originale è riportata una latenza di
  15–20 ms (Thuillier 2016). Le ottave sopra partono più tardi di quelle sotto: nei primi ms le bande lontane, raddoppiate di fase, si
  cancellano a vicenda.
- *Accordi* (energia fuori dalle righe, media su 6 accordi): −1 −13,5 dB, −2 −16,6, +1 −11,5, +2 −6,1. Il limite che resta è
  fisico: due note a una terza fra 100 e 200 Hz cadono nella stessa banda. Con bande più strette (106) lo sporco scende di 2–4 dB,
  ma l'attacco perde ~5 ms: scartato.
- *CPU.* ~1,1 % di un core del PC con tutte le voci, Detune, Attack e Filter; i cicli sulle bande sono vettorizzati (niente
  `fmax`, niente salti).
- Blocchi da 128, 89 e 1 campioni danno la stessa uscita; 44,1 kHz ok; silenzio in, silenzio esatto fuori.

**Scartato:**
- *Pesare le bande per «purezza»* (abbassare quelle che non vedono una parziale sola): i pesi si muovevano, e sugli accordi
  peggiorava di 1–5 dB.
- *Sintesi per gruppi* (somma delle bande di una parziale × fase del picco): attacco istantaneo, ma la somma di un banco IIR non è
  piatta (±17 dB).
- *Detune a zone di terzo d'ottava*: batteva ai confini delle zone.

**Parametri.** `kPitchQ` (179) e `kPitchDryFx` (180), `kNumParams` 181, in coda dopo quelli del rotary (§7z12); predefiniti 0
(Q minimo, pulito diretto), così preset e backup di prima suonano come allora. Sono nel blocco Pitch; in `ParamNames` sono
`PITCH_Q` e `PITCH_DRY_FX`.

**Interfaccia.**
- Il modo «POG» diventa «Poly», con un testo d'aiuto nuovo (chiavi `pitch_hint_poly` e `pitch_hint_octave`).
- Sotto il testo d'aiuto c'è la scelta del percorso del pulito.
- Nuova manopola Q, spenta quando il filtro è aperto.

**Preset.**
- I 5 «POG · …» diventano «Poly · …», ritarati: per esempio lo shimmer passa da Filter 0,4 (chiuso per coprire i grani) a 0,78.
- Nuovi: ottava sopra pulita, basso dalla chitarra (solo −1), synth basso risonante, archi a crescere (pulito dall'Attack),
  cattedrale (tutto nel filtro).
- All'avvio, le copie già installate e mai toccate (stesso nome e stessi valori di allora) prendono nome e valori nuovi
  (`FactoryEffects.upgraded`). Quelle modificate restano come sono.

**Verifiche.**
- `dsp_tests` con `testOctaver` riscritto: 36 controlli, 21 sul Poly; Octave, Classic, Drive e Shifter come prima.
- `engine_tests`, `rec_tests`, `ir_tests`, `pnam_tests`, `player_tests`, `tuner_tests`, `bridge_tests`, `latency_tests`,
  `utf_tests`; `dsp_tests` e `engine_tests` anche con ASan/UBSan.
- `check_params.py` (181 parametri, 17 blocchi) e `check_strings.py`.
- JUnit compilati qui col compilatore Kotlin di Gradle e stub di Android: `RigLogicTest`, `FactoryEffectsTest` (anche
  l'aggiornamento dei preset), `BackupTest`, `FactorySoundsTest`, `EqResponseTest`: 39 superati, con quelli del rotary.
- Non compilati qui: la pagina Compose e `MainActivity` (li compila la CI).

**Da provare sul telefono:** 12 corde e organo sugli accordi; sub e basso su riff veloci; shimmer; Attack su accordi tenuti; Q del
filtro; il pulito nel filtro; quanto si sente l'attacco del +1 (14–23 ms).

## 7z14. Shimmer riscritto: pad morbido, senza artefatti (25/11)

**Segnalazione.** «Si sente in maniera eccessiva lo shift pitch e l'attacco delle note»: si vuole un pad morbido, senza artefatti, nello stile di Eventide Space, Strymon e Valhalla.

**Cosa non andava nel vecchio** (Hall FDN + `PitchShifter` sull'uscita, trasposto saturato con `tanh` e re-iniettato uguale in tutte le linee):
- testine udibili: finestre sin² (somma costante solo se le testine sono in fase) su testine scorrelate → buco di −3 dB a ogni incrocio, tremolio fisso a ~28 Hz (misurato: −16 dB di modulazione dell'inviluppo, guadagno −2,2 dB);
- attacco trasposto subito: lo shifter leggeva le prime riflessioni, ancora rade, e l'attacco della pennata tornava un'ottava sopra dopo poche decine di ms (lampo a banda larga a ogni nota nello spettrogramma);
- la `tanh` nel feedback sporcava la coda, e il feedback *sommava* energia: a Decay 75 % la coda durava ~2 volte il valore nominale.

**Fonti studiate** (documentazione pubblica): manuale/blog di ValhallaShimmer (S. Costello: diffusori in cascata con coefficienti 0,5–0,618 = attacco che «sboccia»; modulazione casuale; Low/High Cut *dentro* il feedback; modo scuro contro l'aliasing dello shift; grani invertiti più lisci), guida degli algoritmi Eventide H9/H9000 (Shimmer: due shifter A e B «just above and below 1200c», Pitch Decay = quantità di pitch nella coda, decadimento a bande nel feedback), pagine Strymon BigSky/NightSky/BigSky MX (voci create dal segnale già riverberato, modo «regen» nel nucleo, Bloom, Swell, modulazione per riflessione).

**Algoritmo nuovo** (`dsp/ShimmerReverb.h`, classe `ShimmerReverb`; Room/Hall restano identici):
- ingresso: passa-alto 100 Hz, passa-basso, **Swell** (rilevatore di transitori su potenza media a 10 ms: inviluppo veloce e lento, zona morta 3 dB, così i battimenti di un accordo non abbassano nulla e la pennata sì), 4 diffusori + 2 diffusori «bloom» (coefficiente 0,5–0,65 con lo Swell);
- rete a 8 linee (37–92 ms × Size 0,55–1,5), lettura di Hermite modulata in modo casuale e lento (punti a caso raccordati con smoothstep, niente LFO periodico), un allpass in ogni linea, matrice di Hadamard 8×8, decadimento a tre bande per linea (bassi sotto 250 Hz al 65 %, mensola degli acuti con angolo 6→1,7 kHz e durata 50→12 % secondo Smorzamento: filtri complementari, |H| ≤ g, sempre stabile); RT60 2–30 s;
- **shimmer dentro la rete**: in 4 linee su 8 la banda sopra 220 Hz è in parte *sostituita* (non sommata) dalla sua trasposizione, `basso + c·alto + s·shift(alto)` con c² + s² = 1. Lo shifter conserva la potenza (guadagno automatico lento, 200 ms), la matrice è ortogonale: l'energia per giro non cresce mai, quindi niente saturazione e la coda dura quanto dice Decay; le ottave salgono giro dopo giro. Quantità: 1,6·a³ passaggi al secondo (50 % ≈ 0,2/s: l'ottava cresce piano). Un limitatore lento sull'energia della rete resta solo come protezione;
- **pitch shifter** (`GrainShifter`): 4 testine con finestre di Hann sfasate di ¼ (somma costante sia delle ampiezze sia delle potenze), grani lunghi 89–127 ms diversi per voce, a ogni grano il punto di partenza scelto per correlazione con la testina precedente (ricerca grossolana + fine, «deglitch»), punto casuale se non c'è periodicità; filtro prima (anti-aliasing secondo il rapporto) e passa-basso 2 poli dopo;
- **intervalli**: ottava, ottava + quinta, due ottave, ottava su + giù (organo); le voci gemelle a ±1 cent (±3 cent raddoppiavano il tremolio dell'inviluppo sopra 1 kHz).

**Parametri nuovi** (in coda, 181–183; i preset vecchi prendono i predefiniti): `kReverbSwellMs` (0–2000 ms, 250), `kReverbInterval` (0–3, 0), `kReverbMod` (0–1, 0,3). Interfaccia: nella pagina Riverbero con tipo Shimmer compaiono la scelta dell'intervallo, un suggerimento e le manopole Swell e Modulazione. Preset nuovi: «Shimmer · pad morbido» (Swell 900 ms, Decay 80 %), «Shimmer · ottava + quinta», «Shimmer · organo (su e giù)»; «Shimmer etereo» aggiornato.

**Misure** (`dsp_tests`, `testShimmer`, e banco A/B col vecchio codice):
- shifter da solo, accordo tenuto: modulazione dell'inviluppo 4–60 Hz −48 dB (vecchio −16 dB), rumore −32 dB (vecchio −22); potenza ±0,01 dB (vecchio −2,2); +12/+19/−12: altre righe sotto −110 dB;
- nel riverbero, nota tenuta: tremolio a 660/1320 Hz −33/−23 dB contro −15/−16 del vecchio;
- primi 60 ms del wet dopo una pennata: −46 dB (vecchio −25); Swell 900 ms: attacco nel riverbero −8,5 dB, nota tenuta invariata (±1 dB);
- ottava senza shimmer −56 dB (assente), a 50 % −10 dB e a 100 % −3 dB rispetto alla fondamentale dopo 1,5–2,5 s; RT60 con shimmer al massimo 0,76 volte quello senza (l'energia trasposta sale e viene assorbita dagli acuti);
- livello del test standard −9,6 dB (Hall −10,0); L/R decorrelati; blocchi da 128 e 89 identici; tutti gli intervalli al massimo 30 s stabili; Size/intervallo/Swell mossi mentre suona senza click; stabile a 44,1/48/96 kHz; ASan/UBSan puliti.
- CPU: ≈ 1,2–1,3 % di un core su PC (il vecchio 0,23 %): metà la rete, metà i 4 shifter.

**Limiti onesti.** Tarato con misure e spettrogrammi, non all'orecchio: va provato sul telefono (in particolare la quantità a 50 %, la modulazione predefinita e lo Swell con plettrate forti). Gli esempi audio del confronto (chitarra sintetica) sono stati generati dal banco A/B, non sono nel repository.

## 7z15. Rotary: parametro Mix (27/11)

**Richiesta.** Un Mix sul Leslie, predefinito al 100 %.

**Fatto.** `kRotaryMix` (184), `kNumParams` 185, in coda dopo lo Shimmer (§7z14); predefinito 1 (tutto Leslie: gli stati
salvati e i preset senza il parametro suonano come prima). Nella catena (`EffectChain`, blocco Rotary) il mix si moltiplica
alla dissolvenza di accensione: `uscita = pulito + (Leslie − pulito)·rampa·mix`, con il pulito com'era (mono, o stereo
se davanti c'era un blocco stereo) e il mix portato al nuovo valore lungo il blocco, senza scatti. Con Mix 100 % e rotary
acceso il pulito non si copia (stesso costo di prima). Il Leslie ha un ritardo di pochi campioni e il Doppler: sotto il 100 %
il pulito e la tromba battono fra loro (un po' di «vortice» in più), com'è per un mix parallelo.
**Interfaccia.** Quarta manopola «Mix» della pagina Rotary, in `Blocks` il parametro segue Balance. Backup: nome
`ROTARY_MIX` in `ParamNames`. Test: Mix predefinito 100 %, Mix 0 % identico al segnale senza rotary, 50 % media esatta.

*Storia.* Fatto il 27/11 sopra `develop` 539ff7f (parametro 181, sezione 7z14) e lasciato in un commit locale (5c25ecc) mai
caricato; rifatto su `main` l'1/12 con le stesse modifiche, spostando il parametro dopo quelli dello Shimmer.

## 7z16. MIDI Bluetooth: ricerca senza filtro, associati, collegamento verificato (1/12)

**Segnalazione (S24, Android 17).** La M-Vave Chocolate si associa dalle impostazioni Bluetooth, ma l'app non la vede.
Nei due rapporti dell'1/12 (10:30 e 10:37) ci sono 10 ricerche avviate senza errori e mai interrotte da un «Collega»:
l'elenco è rimasto vuoto. Il rapporto non diceva cosa trovasse la ricerca.

**Cause nel codice.**
1. Ricerca con filtro hardware sul servizio BLE-MIDI: un dispositivo che non mette l'UUID nell'annuncio non compare mai.
   Per la Chocolate è probabile: su iOS va associata nelle impostazioni prima di comparire in CoreMIDI, e i WIDI (che
   cercano per servizio) non la trovano.
2. Dispositivi associati o già collegati ignorati: una periferica collegata (anche a questo telefono) di solito smette di
   annunciarsi. Associarla nelle impostazioni non apre il MIDI: Android 13 lo aveva provato e poi tolto (commit
   e76c98a1, «Don't open device automatically»). Serve sempre `openBluetoothDevice` dall'app.
3. `openBluetoothDevice` risponde appena BluetoothMidiService crea il dispositivo, prima del collegamento GATT. L'app diceva
   «MIDI collegato» anche a pedaliera spenta o senza MIDI. Dopo il timeout GATT il dispositivo spariva, ricollegamento
   dopo 4 s, di nuovo «collegato»: un ciclo di messaggi falsi.
4. L'ultimo controller veniva salvato anche se la porta MIDI non si apriva, senza messaggio.
5. Un Bluetooth aperto da un'altra app era ignorato (`openIfController` scartava tutti i `TYPE_BLUETOOTH`).
6. Nome fisso al primo annuncio, un solo tentativo di ricollegamento, nulla nel rapporto.
7. Il controller MIDI si chiudeva solo alla chiusura definitiva dell'Activity: ricreata (lingua dell'app, carattere) il
   vecchio restava registrato e collegato accanto al nuovo (già vero per l'USB).

**Fatto.**
- *Ricerca* senza filtro (12 s, bassa latenza): il servizio MIDI si controlla nei risultati (`ScanRecord.serviceUuids`,
  annuncio più risposta). Elenco (`midi/BleMidiLogic.kt`, Kotlin puro): prima chi annuncia il MIDI, poi gli associati
  LE o doppi e i collegati GATT (subito, prima dei risultati), poi al massimo 8 altri dispositivi con un nome (prima quelli
  dal nome «da pedaliera»). Ordine d'arrivo, così le righe non saltano sotto il dito; aggiornamento ogni 300 ms. Il limite
  di Android (5 ricerche in 30 s, poi risultati vuoti in silenzio) è contato: «riprova fra N s».
- *Collegamento* in due passi (`BleLink`). Un client GATT nostro (LE, callback sul main thread) collega e legge i servizi:
  servono il servizio `03B80E5A` e la caratteristica `7772E5DB`. Poi `openBluetoothDevice`; il nostro client resta 5 s
  sullo stesso collegamento e si chiude. Messaggi distinti: non risponde (15 s), non ha il MIDI, Android non ha aperto il
  MIDI. Il controller si salva solo se la porta si apre.
- *Ricollegamento* dell'ultimo controller con un client GATT in attesa (autoConnect, niente ricerche): all'avvio, dopo una
  perdita (messaggio «scollegato»), alla riaccensione del Bluetooth (ricevitore di `ACTION_STATE_CHANGED`). Se l'attesa
  cade si riprova dopo 10 s, raddoppiando fino a 2 minuti. La pagina MIDI mostra «In attesa di …»; «Dimentica» la ferma.
- Un Bluetooth aperto da un'altra app si usa anche qui (stesso indirizzo = una sola connessione; quelli che stiamo aprendo
  noi sono esclusi).
- *Rapporto*: sezione «== MIDI ==» (dispositivi MIDI di Android, Bluetooth e permessi, ultimo controller, stato, associati e
  collegati LE, ultima ricerca) e righe «Bluetooth MIDI:» nel registro (ricerca, servizi trovati, esito con il codice GATT
  spiegato, primo messaggio ricevuto). Nomi solo dei dispositivi MIDI o dal nome «da pedaliera»; indirizzi accorciati.
- `MainActivity.onDestroy` chiude sempre il controller MIDI.

**Verifica.** `BleMidiLogicTest` (10 test). Kotlin compilato con il compilatore 2.0.21 contro sagome delle API usate.
Simulazione del controller con un Android finto (coda del main thread con orologio virtuale, GATT, MidiManager, ricerca):
9 scenari, 66 controlli. **Non provato sul telefono.**

**Da provare.** Chocolate associata: compare fra gli associati e si collega toccandola. Dimenticata: compare nella
ricerca, fra i MIDI o fra gli altri dispositivi. Spegnerla e riaccenderla con l'app aperta; Bluetooth spento e riacceso;
sezione MIDI del rapporto.

## 7z17. MIDI: Program Change assegnabili, MIDI learn che si chiude davvero, elenco a scomparsa (1/12)

**Segnalazione (S24, Android 17, rapporto dell'1/12 13:51).** Dopo §7z16 la Chocolate («FootCtrl») si collega e i
messaggi arrivano: nel registro «primo messaggio da FootCtrl: Program Change 1 · canale 1», nella pagina MIDI l'ultimo
messaggio. Ma il MIDI learn non prende i tasti e premerli non cambia niente. Motore spento per tutto il rapporto.

**Cause.**
1. Nel modo di fabbrica (Program Change) la Chocolate manda solo PC: A–D = PC del gruppo (8 gruppi di 4), E (A+B) e
   F (C+D) cambiano gruppo con CC 2 e CC 3 a valore 5. Le assegnazioni conoscevano solo CC e note: l'apprendimento
   scartava i PC e `MidiTrigger.matches` per un PC dava sempre false.
2. Il dialogo «Nuova assegnazione» chiuso con indietro o con un tocco fuori non annullava l'apprendimento
   (`onDismissRequest` chiudeva solo il dialogo). Il mapper restava in ascolto e prendeva ogni messaggio; anche Program
   Change → preset non agiva più. Dopo un MIDI learn non riuscito i tasti non facevano più niente fino alla chiusura
   dell'app.
3. La pagina MIDI non diceva che cosa avesse fatto un messaggio.

**Fatto.**
- `MidiTrigger` ha un tipo (`TriggerKind`: CC, nota, Program Change). Il MIDI learn prende un PC subito, perché non ha
  rilascio. Non lo prende se lo stesso tasto ha già mandato un CC o una nota (vince il primo messaggio) né per il pedale
  d'espressione, che resta un CC: in quel caso il dialogo lo dice. Ogni PC è una pressione: il modo del tasto non conta e
  non si mostra. Anti-rimbalzo 60 ms come per gli altri.
- Un tasto assegnato fa solo la sua azione: un PC assegnato non sceglie anche il preset globale. I PC non assegnati
  scelgono il preset come prima (detto anche nella didascalia di «Program Change → preset globali»).
- JSON: `"pc": true` nelle assegnazioni da Program Change. Le assegnazioni salvate prima si leggono come prima; un PC sul
  pedale d'espressione si scarta.
- Il dialogo, chiuso in qualunque modo, annulla l'apprendimento. Nella modalità Live, uscendo dalla pagina, un pedale o
  una scena toccati smettono di aspettare il tasto. All'inizio dell'ascolto l'ultimo messaggio di prima sparisce.
- Esito di ogni messaggio (`MidiOutcome`), dopo «Ultimo messaggio»: «→ On/off Drive», «→ preset globale 2», «→ Scena 2»,
  «→ non assegnato: usa «Aggiungi assegnazione»», «→ niente: «Program Change → preset globali» è spento». Nella modalità
  Live le scritte dei tasti mostrano «PC 3».
- Elenco dei controller a scomparsa (`ui/MidiDeviceList.kt`, prima `MidiBluetoothList.kt`): in alto il controller in uso
  (LED, nome, USB/Bluetooth/virtuale) e una freccia; chiuso resta visibile solo quello. Si apre con la freccia o con una
  ricerca e si chiude quando riesce il collegamento scelto dall'elenco. Collegamento in corso e attesa dell'ultimo
  controller restano sempre visibili. Con una pedaliera Bluetooth in uso il consiglio «nessun dispositivo annuncia il
  MIDI» non compare più.
- Rapporto: Program Change → preset sì/no, MIDI learn in corso, assegnazioni, ultimi 30 messaggi con ora, controller ed
  esito. Registro: ogni assegnazione appresa.

**Verifica.** `MidiMapperTest` (8 test nuovi), i test MIDI di `RigLogicTest` (CC e note come prima), `BleMidiLogicTest`.
Kotlin (logica, controller, `MidiPanel`, `MidiDeviceList`, righe cambiate di `EasyScreen`) compilato con il compilatore
2.0.21 contro sagome. Simulazione con l'Android finto: 11 scenari, 95 controlli (nuovi: Chocolate nel modo PC con
elenco, apprendimento, esiti e rapporto; USB e virtuale insieme). `check_strings.py` e `check_params.py` ok.
**Non provato sul telefono.**

**Da provare.** Chocolate nel modo Program Change: tasto A → preset globale 1. MIDI learn di un pedale col tasto C →
«Assegnato: PC 3»; poi C accende e spegne quel pedale senza cambiare preset. Dialogo chiuso con indietro, poi i tasti
funzionano. Elenco chiuso dopo il collegamento; la freccia lo apre e lo chiude.

## 7z18. Impostazioni anche in Live, gesti unici, Snapshot = preset, impostazione di partenza (2/12)

**Richieste.** (1) Nella modalità Live la pagina «Audio» deve esserci; il nome diventa «Impostazioni». (2) In Live e in
Setup: tocco = acceso/spento, doppio tocco = controlli del pedale, tocco lungo = il pedale si solleva e si sposta dentro la
sua sezione (Pre, Amp, Post). «Setup» resta, con la vista globale. (3) La prima apertura della nuova app parte dal setup
della schermata di riferimento. (4) Snapshot e preset erano la stessa cosa: Snapshot diventa preset, la funzione «Crea
Snapshot» sparisce. (5) Le frasi sotto le schede («Prima dell'ampli», «Due modelli neurali», «Dopo l'ampli») diventano
PRE, AMP, POST, maiuscolo e grassetto, con il colore della scritta «Setup» del pannello accanto.

**Scelte.**
- `ui/DragGrid.kt`: una sola griglia per Board e Live. Tocco, doppio tocco (il tocco singolo aspetta ~0,3 s per capire se
  ne segue un secondo), tocco lungo + trascinamento. Il trascinamento resta nella sezione del riquadro (`Blocks.moveWithinSection`,
  che non cambia mai a quale sezione appartiene un blocco). Nel MIDI learn niente trascinamento né doppio tocco.
- Live: nuova voce «Impostazioni» (`EasyNav.SETTINGS`) con la pagina Audio e i misuratori. Il nome «Audio» è sostituito
  nei testi che lo citano. Se le 5 voci non entrano, la scritta di quella selezionata si nasconde (`navLabelFits`).
- Snapshot: tolti `create_snapshot`, `assign`, il dialogo di assegnazione. Il salvataggio in Live è «Salva preset» (solo
  nell'Editor). Le scene salvate con un preset continuano a caricarlo.
- Ordine predefinito: Gate, Pitch, Boost, Comp, Wah, Drive, PNAM, NAM 1, EQ, NAM 2, Phaser, Chorus, Tremolo, Delay,
  Reverb, Rotary, IR. Presenti alla prima installazione: Gate, Boost, Comp, Drive, NAM 1, EQ, Chorus, Delay, Reverb; NAM 2
  spento; il suono «Base» accende solo NAM 1. **Ipotesi mia**: lo screenshot non mostra quali blocchi siano presenti o
  accesi. Solo installazioni nuove: chi aggiorna tiene ordine, blocchi tolti e preset.
- Le tre frasi sotto le schede sono sostituite dal nome della sezione (stringhe tolte).

**Verifica.** 61 test JUnit ok, `check_params.py` e `check_strings.py` ok, pagine Compose controllate solo nei tipi con
sagome. **Non compilato con Compose vero e non provato sul telefono.**

**Da provare.** Latenza del doppio tocco; trascinamento in Pre/Amp/Post e in Live; TalkBack; Impostazioni in Live
(a schermo intero e con 5 voci); prima apertura su installazione pulita.

## 7z19. MIDI: pressione lunga dei tasti, tasti scena sempre sulla scena (2/12)

**Richiesta.** Dopo la discussione sulle mini pedaliere a 4 tasti (layout «ibrido»: scene, pedali, preset ±), l'utente
passa la Chocolate al modo a CC per avere la pressione lunga. Secondo una guida sul forum MOD (non il manuale), nel modo a
CC di fabbrica A–D mandano CC 20–23 momentanei: 127 alla pressione, 0 al rilascio; A+B e C+D mandano CC 24 e CC 25 a 0.

**Scelte.**
- *Pressione lunga nell'app*, non nella pedaliera: vale per qualunque controller a tasti momentanei (CC o note), senza
  CubeSuite. Serve il rilascio: un Program Change o un tasto a levetta non possono averla.
- *Un tasto, al massimo una breve e una lunga* (`MidiMapping.hold`, JSON `"hold"`; il modo del tasto non conta). Se il
  tasto ha la lunga: la breve scatta al rilascio prima della soglia, la lunga alla soglia (timer, `MidiMapper.tick`) senza
  aspettare il rilascio; un rilascio dopo la soglia arrivato prima del timer vale come lunga. Se il tasto ha solo la breve
  agisce alla pressione come prima, senza ritardo. Prezzo dichiarato: i tasti con la lunga agiscono al rilascio.
- *Soglia* `holdMs`: 500 ms, scelta fra 300/400/500/700/1000 ms nella pagina MIDI (limiti 250–2000), salvata con le
  assegnazioni (`"holdMs"`), quindi anche nel backup.
- *Annullo*: un messaggio di un altro tasto mentre se ne tiene uno con la lunga lo annulla (niente breve, niente lunga). Il
  pedale d'espressione no. Serve alle combinazioni (A+B: arriva A, poi CC 24, e il rilascio di A può non arrivare: senza
  annullo la lunga di A scatterebbe da sola) e ai tasti premuti per sbaglio.
- *Messaggi doppi dal Bluetooth*: una pressione ripetuta entro 60 ms è la stessa (anche se intanto è stata annullata), un
  rilascio ripetuto non fa niente. Rilascio perso: la pressione dopo ricomincia da capo. Controller scollegato: i tasti
  tenuti non fanno niente (`releaseAll`). Note: qualunque velocity è una pressione, 0 o note off il rilascio.
- *MIDI learn*: scelta Breve / Lunga nel dialogo «Nuova assegnazione» e nella barra del MIDI learn della modalità Live
  (pedali, scene, accordatore; si azzera spegnendo il MIDI learn). Per la lunga si aspetta il rilascio fino a 5 s, così si
  può tenere premuto quanto si vuole; un Program Change o un tasto senza rilascio lo dicono e l'ascolto continua. Una nuova
  breve sostituisce solo la breve, una nuova lunga solo la lunga. Imparata la lunga, una breve presa per «a ogni messaggio»
  diventa «a ogni pressione» (il tasto ha mostrato il rilascio); una breve presa tenendo premuto un tasto che ha già la
  lunga resta «a ogni pressione». Le etichette dei tasti in Live mostrano quelli della pressione scelta.
- *Esiti*: «in attesa: breve al rilascio, lunga se lo tieni premuto», «… (lunga)», «niente: questo tasto ha solo la
  pressione lunga», «niente: mentre era premuto è arrivato un altro tasto». Nelle assegnazioni: «pressione lunga» e, per la
  breve dello stesso tasto, «breve · agisce al rilascio». Rapporto: soglia, assegnazioni con «(lunga)», ogni lunga scattata
  con l'ora.
- *Tasti scena*: un tasto appreso su una scena (`SELECT_SLOT`) nella modalità Live sceglie sempre quella scena
  (`MidiTarget.selectMappedSlot`), anche dalla pagina Rig o con l'accordatore aperto: prima lì caricava il preset con lo
  stesso numero. Nella modalità Setup il preset, come prima. I Program Change non assegnati restano legati alla pagina Scene.

- *Azioni «MIDI hold»* (solo dal dialogo «Aggiungi assegnazione», non in Live): «Pedale on – MIDI hold» (`BLOCK_HOLD`: il
  pedale scelto è acceso finché il tasto è premuto, spento al rilascio), «Leslie fast/slow – MIDI hold» (`ROTARY_HOLD`: Fast
  finché premuto, Slow al rilascio). Come il modo «segue il valore», ma scelte come azioni a sé, senza modo né pressione
  lunga. Vogliono un CC o una nota con rilascio: un Program Change o un tasto a levetta non si imparano e il messaggio lo
  dice. Se il controller si scollega a tasto premuto, `releaseAll` rilascia (niente effetto rimasto acceso). Sullo stesso
  tasto un «hold» e una pressione lunga **non** si combinano (la lunga scatterebbe con il hold già in azione): il MIDI learn
  lo rifiuta e continua ad ascoltare (`learnConflict`), il file con le due cose perde la lunga. Una breve al posto del hold
  lo sostituisce. «Shimmer – MIDI hold» (`SHIMMER_HOLD`) è nel menu, spenta e con «(in arrivo)»:
  `MidiActionKind.ready = false`, non si impara e dal JSON non si legge. «DLY hold – MIDI hold» (`DELAY_HOLD`) è attiva
  con il Delay hold (§7z20). Unendo i rami, «MIDI hold», DLY hold e FREEZE del Pad sono le azioni che seguono il tasto
  (`MidiActionKind.ownsKey`): su quel tasto niente pressione lunga.

**Dopo.** Scene dentro il preset: §7z22. Configurazione della pedaliera, vista Performance e modalità col piede: §7z23.

**Verifica.** `MidiMapperTest` (18 test nuovi, 26 in tutto), compilato ed eseguito qui con Kotlin 2.0.21 e JUnit 4.13.2: 26 su 26.
`RigLogicTest` non rieseguito dopo le azioni «hold». `check_strings.py` (26 testi nuovi, 0 errori) e `check_params.py` ok. Le espressioni nuove
di `MidiPanel` e `MidiController` compilate con la vera `MidiLogic`; le parti Compose e Android solo rilette: **non
compilate qui e non provate sul telefono**.

**Da provare.** Chocolate nel modo a CC: A → «CC 20 · 127» e poi «CC 20 · 0» in «Ultimo messaggio». Breve e lunga sullo
stesso tasto: tocco → breve al rilascio, tenuto → lunga dopo 0,5 s. Un tasto con la sola breve agisce subito. A+B non fa
scattare A. Soglia diversa. Tasto scena dalla pagina Rig e con l'accordatore aperto. Rapporto dopo A, A tenuto, A+B e C+D. A+B e C+D come comandi
propri **non** si fanno: sono solo della Chocolate, si punta alla compatibilità con qualunque pedaliera (decisione del 2/12).

## 7z20. Delay hold: le ripetizioni in loop finché vuoi (2/12)

**Richiesta.** Una funzione hold per il delay: premuto lo switch, le ripetizioni restano in loop all'infinito (azione MIDI
«Delay hold», prevista nel progetto §7z19 della pressione lunga, che non è ancora nella repo: qui si aggiunge al MIDI learn
attuale). Studiare hold/freeze/infinite dei delay in commercio e applicarlo. Risposte: (1) tasto a scelta per assegnazione,
(2) spegnere il delay a mano chiude l'hold, (3) l'hold continua cambiando preset o scena, (4) «Infinity» (ripetizioni oltre
il 100%) più avanti. Riferimenti dell'utente: Kemper ed Eventide TimeFactor. Progetto e ricerca nel documento del
progetto «DECISIONI-7z20-delay-hold».

**Scelte (motore, `dsp/Delay.h`).**
- In hold il delay riscrive nel buffer la **copia esatta** di quello che legge (`a[w] = read(a, d)`; nel ping-pong
  incrociata, `a ← b`, `b ← a`): ingresso chiuso; filtri, saturazione, shimmer e Ripetizioni non toccano il loop.
  A tempo fermo il ritardo è un numero intero di campioni, quindi l'interpolazione restituisce il campione identico e
  ogni giro è uguale al precedente bit per bit. Reverse: copia intera `a[w − L]`, le finestre si riallineano alla
  lunghezza del loop.
- Aggancio e rilascio con dissolvenza lineare di 30 ms (al massimo mezzo loop) tra feedback normale e copia: niente click
  né alla chiusura dell'ingresso né al giunto del loop.
- Lunghezza del loop = tempo del delay alla pressione, arrotondato al campione (reverse: la lunghezza della finestra).
- **Tempo elastico** (predefinito, come TimeFactor e Kemper): girando Tempo (o col tap) durante l'hold il loop si piega
  (il pitch scende o sale) fino alla nuova lunghezza intera, poi torna esatto. Spento: il tempo nuovo vale dal rilascio.
  Reverse sempre fermo. Interruttore nella pagina del Delay, ricordato tra le aperture.
- In hold si possono girare Ripetizioni (decidono la coda al rilascio), Livello (ora con una rampa per blocco, prima saltava),
  modulazione, Tempo se elastico. Ducking sospeso (il loop non si abbassa quando suoni). Modello, ping-pong, multi-testina,
  tono e shimmer valgono dal rilascio.
- Rilascio: la dissolvenza riapre il feedback normale, il loop cala con le Ripetizioni come una coda qualsiasi.
- Trovati per strada: (a) il livellamento a un polo del tempo, in float, si ferma prima del valore (il passo diventa
  più piccolo dell'arrotondamento): in hold il tempo è un valore intero più uno scarto che decade e si azzera sotto
  1e-3; (b) la fase del reverse era float e accumulava un errore di velocità (±0,03%) che faceva «respirare» il loop
  tenuto: ora è double. Cambia di pochissimo anche il reverse normale; la vecchia prova del reverse contava su quella
  deriva, ora misura il wet.

**Catena (`EffectChain`), JNI, stato.** La richiesta (atomica) si legge una volta per blocco. Richiesta con il delay spento
e muto → rifiutata (stato 3) finché non viene tolta; delay spento (da scena o preset) durante l'hold → il loop continua;
al rilascio la coda cala e il blocco si ferma come sempre. `nativeSetDelayHold(on, elastic)`; `Stat.DELAY_HOLD` (46):
0 spento, 1 tenuto, 2 rilascio, 3 rifiutato.

**App.**
- Pagina Delay: pulsante **HOLD** accanto a TAP (tocco breve = resta acceso, pressione oltre 0,5 s = finché tieni premuto),
  «Tempo elastico», avvisi. «∞ HOLD» sul pedale del Delay nel Rig e nella modalità Live.
- MIDI: azione «Delay hold». Su un tasto momentaneo il comportamento si sceglie per assegnazione (nel dialogo e col
  pulsante ⇄ dell'elenco): **Auto** (Kemper: tocco breve accende/spegne, pressione lunga = tieni finché premi),
  **Momentaneo**, **Fisso** (TimeFactor: ogni pressione accende/spegne). Program Change e «ogni messaggio» alternano;
  la levetta segue il valore. Anti-rimbalzo 60 ms. Pedaliera scollegata con il tasto tenuto → rilascio.
- Messaggi «∞ HOLD ON» / «HOLD OFF» (come TimeFactor), «niente da tenere», «motore spento».
- Delay spento a mano (pedale, MIDI, pagina) → fine dell'hold. Preset e scene durante l'hold: il resto cambia subito, i
  parametri del Delay aspettano il rilascio (`DelayParamDeferral`) e poi arrivano nell'ordine; una manopola del Delay
  toccata a mano vale subito. Motore fermo o riavviato → l'interfaccia si allinea.

**Verifica.** `dsp_tests`: «Delay: hold» (60 s per digitale, digitale con modulazione, analogico, nastro, reverse,
ping-pong, 4 testine: livello entro 0,003 dB e acuti oltre 3 kHz entro 0,032 dB; nessun click all'aggancio e al giunto;
giri identici bit per bit; stati 0/1/2/0; rilascio senza scatti e −8,1 dB al primo giro; tempo fermo 20990 campioni,
elastico 437,3 → 300 ms = 14400 campioni esatti e stabili; ducking sospeso; ping-pong acceso in hold arriva al rilascio;
blocchi da 128/89/1 identici; Ripetizioni 95% + shimmer per 30 s stabili) e «Delay: hold nella catena» (rifiuto, delay
spento durante l'hold, rilascio). Tutti gli altri test host ok, anche con ASan/UBSan. JUnit: `DelayHoldTest` (9),
`DelayHoldMidiTest` (11), più `MidiMapperTest` e `RigLogicTest`: 50 ok col compilatore Kotlin 2.0.21 e sagome.
`check_params.py` (47 statistiche) e `check_strings.py` ok. Righe nuove di `FxScreens`, `EasyScreen`, `RigScreen` e la
parte hold di `MainActivity` (testo vero, estratto) compilate contro sagome Compose con `T`, `R`, `Param`, `MidiLogic`,
`Blocks` veri; la parte di `MainActivity` anche eseguita (scena e preset durante l'hold, manopola a mano, rilascio, Delay
spento a mano, motore fermo). Così è venuto fuori uno scontro nel bytecode: la proprietà `delayHold` con setter privato e
`setDelayHold()` di `MidiTarget` avevano la stessa firma JVM; ora `delayHold` è in sola lettura. `MidiPanel` e
`MidiController` controllati a mano. **Non compilato con Android/Compose vero e non provato sul telefono.**

**Da provare.** Loop lunghi e corti su ogni modello; tocco breve e lungo di HOLD; Tempo e tap durante l'hold (elastico e
fermo); preset e scena durante l'hold, poi rilascio; Delay spento a mano; tasto MIDI in Auto/Momentaneo/Fisso e con un
Program Change; pedaliera spenta con il tasto tenuto.

## 7z21. Pad: freeze alla Deep Freeze (2/12)

**Richiesta.** Un pedale nuovo, «Pad», che prende un campione dell'ultima nota (o delle ultime note) degli ultimi istanti e lo
tiene all'infinito togliendo l'attacco, come i Freeze di Electro-Harmonix; riferimento principale il **Deep Freeze**. Studiare
documentazione e pedali analoghi; prima del codice, il progetto. Niente codice cambiato.

### Cosa fanno gli originali (ricerca)

**EHX Deep Freeze** (2023, anche «Pico Deep Freeze»; manuale EHX). Dry, Effect, Speed/Layer, Gliss, tasto Mode (Latch verde,
Moment arancione, Auto rosso), un footswitch. Mono.
- *Latch.* Si suona, si preme e si rilascia: il suono resta all'infinito. Ogni pressione congela quello che c'è all'ingresso;
  doppio tocco = fine e bypass. **Strati**: Speed/Layer, letto **nell'istante della pressione**, fissa il volume degli strati
  precedenti (minimo: niente strati; massimo: restano pieni). Numero massimo non dichiarato.
- *Moment.* Congela finché il footswitch è giù; al rilascio bypass. Speed = velocità della dissolvenza in entrata e in uscita.
- *Auto.* Riconosce ogni nota o accordo nuovo e lo congela da solo. Pressione = acceso, doppio tocco = bypass; **tenendo
  premuto** non accetta note nuove e tiene il congelato per suonarci sopra. Speed = decadimento (al massimo non decade); in
  alternativa (Mode tenuto 2 s) = attacco.
- *Gliss.* Fa passare («morph») un congelato nel successivo come il portamento di un synth; al minimo è spento. Consiglio del
  manuale: Auto, Dry a zero, Gliss e Speed da metà in su.
- Non dichiarati: soglia dell'Auto, tempi, lunghezza del campione, numero di strati.
- SOS: sustain abbastanza liscio, uno sfondo da pad. L'Auto è il modo meno naturale: un pezzo d'attacco finisce nel congelato e
  dà un effetto da riverbero, soprattutto con decadimento corto; negli altri modi il consiglio è premere subito dopo l'attacco.

**EHX Freeze** (2010, progetto di David Cockerell). Fast / Slow / Latch, una manopola di livello; il pulito passa sempre. SOS:
nello Slow tre velocità scelte all'accensione, quella di mezzo 200 ms d'attacco e 1 s di dissolvenza, la più lenta poco più di
3 s; nessun difetto di fine loop; meglio premere un secondo dopo l'accordo. Premier Guitar: suono costante come un violoncello con
l'arco, nessun punto di loop udibile. Cockerell (Premier Guitar): un looper tiene una nota solo se il pezzo contiene un numero
intero di periodi della fondamentale, altrimenti c'è un clic a ogni giro; il loop di un solo periodo degli anni '70 andava col
sax ma non con la chitarra; l'algoritmo del Freeze, nato lavorando allo HOG, **evita di congelare il transitorio della
plettrata**.

**EHX Superego** (2012) e **Superego+** (2017). Stessi tre modi. In Momentary il decadimento è sempre più lento dell'attacco; in
Latch Speed/Layer attenua gli strati vecchi; loop di effetti solo sul bagnato. Gliss: per Premier Guitar un portamento da nota a
nota e da accordo ad accordo. SOS: Freeze e Superego vengono da un algoritmo di «riverbero infinito» (al freeze, quello che c'è
nel riverbero gira dentro un riverbero modificato), niente artefatti granulari, ma a volte un suono insipido e troppo
riverberato. Critiche: in Auto nessuna sensibilità (con i single coil bisogna pizzicare forte, SOS), soglia alta e poco
reattiva, acuti un po' stridenti (Premier Guitar). Il Superego+ separa Attack, Decay, Layer e Gliss e aggiunge **Threshold** e
un modo Sustain (Auto finché tieni premuto).

**TC Electronic Infinite** (2022). Decay, Level, Fade In; latch o momentaneo; doppio tocco svuota. È un loop corto: bisogna
aspettare una frazione di secondo dopo la nota perché non catturi l'attacco (SOS). Dissolvenze fino a circa 1 s (Guitar World).

**Gamechanger Audio Plus** (2018). Tiene sempre in memoria l'ultimo audio; alla pressione il loop nasce dalla coda che risuona
(la «seconda metà» della nota); premendo troppo vicino all'attacco il suono è più sintetico. Fino a 5 strati (il 6° sostituisce
il 1°); tocco a metà corsa = toglie l'ultimo strato, tocco pieno = toglie tutto. Rise, Tail (fino a ∞), Sustain (acuti che
calano come su una corda), Blend.

**Cosa ne ricavo.** (1) Il campione non deve contenere l'attacco: EHX lo evita da sé, TC e Gamechanger chiedono di aspettare.
(2) Nessun loop udibile: EHX non usa un looper. (3) Le funzioni da avere: strati, dissolvenze, Auto con sensibilità, Gliss.

### Scelte

*Motore: congelamento spettrale, non un loop.*
- **Cattura.** Un anello con gli ultimi ~2,7 s dell'ingresso del blocco (2^17 campioni a 48 kHz). Alla cattura: finestra di Hann
  da N = 4096 campioni (85 ms a 44,1/48 kHz; 8192 a 88,2/96), due FFT sfalsate di N/8 per la frequenza istantanea di ogni bin;
  picchi (massimi locali entro 70 dB dal più forte) e loro regioni d'influenza (da un minimo all'altro).
- **Sintesi.** Ogni N/4 campioni (21 ms) un fotogramma: la fase di ogni picco avanza alla sua frequenza e i bin della regione
  lo seguono con lo scarto di fase misurato (*identity phase locking*, Laroche–Dolson): ogni parziale resta una sinusoide
  coerente, senza il suono «di fase» tipico del vocoder. IFFT, finestra di Hann, sovrapposizione 4x. Niente giunti, niente
  periodo: lo stesso suono per ore (fasi in double).
- **Strati.** Ogni strato è un elenco di picchi con le regioni (~16 kB). Gli strati si sommano nello spettro prima dell'unica
  IFFT: uno strato in più costa una moltiplicazione complessa per bin ogni 21 ms. Al massimo 8; sotto −60 dB uno strato si
  libera; con 8 strati il più vecchio sfuma in 100 ms (come il 6° strato del Plus).
- **Avvio immediato.** All'aggancio si calcolano anche i tre fotogrammi precedenti (fasi all'indietro): l'uscita è subito a
  regime e l'attacco lo decide solo la dissolvenza scelta.
- **Deterministico.** Il lavoro della cattura (≈5 FFT; fino a ~50 con la Memoria lunga) si divide su più callback, ma lo strato
  entra a un istante fisso dopo la cattura (+1024 campioni; di più con la Memoria lunga): stessa uscita con blocchi di qualunque
  dimensione e nell'esportazione. Niente thread a parte (il risultato dipenderebbe dai tempi del sistema).
- **Carattere** (parametro): 0 = fasi agganciate, suono fermo «da organo, violoncello con l'arco» (Freeze); salendo ogni bin
  prende una piccola deriva lenta e casuale di frequenza: la parziale si allarga e il suono si fa diffuso, «da riverbero»
  (Superego). Il valore predefinito si sceglie a orecchio.
- **Tono**: pendenza sugli acuti applicata alle ampiezze congelate (costo zero; 0,5 = piatto). Risponde agli acuti stridenti del
  Superego e al Sustain del Plus.
- **Costo stimato**: una IFFT da 4096 ogni 21 ms più le rotazioni, sotto l'1 % di un core del telefono; il pulito non passa dal
  motore (latenza zero). Da misurare al banco.

*Cattura senza attacco (la protezione di Cockerell).*
- Rivelatore d'attacchi sull'**ingresso DI della catena**, non sull'ingresso del blocco: è il segnale più pulito (né
  distorsione, né compressione, né code) e ha il livello calibrato (picco −12 dBFS). Passa-alto ~1,5 kHz, inviluppo veloce
  contro inviluppo lento, 80 ms refrattari. Gira anche con il Pad spento, se il Pad è sulla Board (vedi sotto).
- La finestra comincia almeno ~40 ms dopo l'ultimo attacco. Se premi durante l'attacco la cattura **aspetta** una finestra pulita
  (entro ~130 ms dalla plettrata) e il suono entra con la sua dissolvenza: niente pennata congelata, niente clic. È quello che
  TC e Gamechanger chiedono di fare col piede.
- Se premi in ritardo (corde già stoppate: finestra più di 30 dB sotto la nota appena suonata) la cattura **guarda indietro**
  fino a 0,5 s e prende l'ultima finestra che suonava: «l'ultima nota degli ultimi istanti».
- **Memoria** (parametro, Latch e Moment): dal minimo («ultimo istante», come il Deep Freeze) a 2 s («ultime note»): media in
  potenza delle finestre senza attacco e non silenziose degli ultimi T secondi; per ogni picco la forma della regione viene dalla
  finestra in cui era più forte. Un arpeggio diventa un accordo tenuto.

*Modi e manopole (quelle del Deep Freeze, più quattro).*
- **Dry** (−∞…0 dB, predefinito 0) ed **Effetto** (−∞…+6 dB; 0 dB = il livello della nota catturata; predefinito −9 dB: vedi «Effetto predefinito» qui sotto), separati come
  sul pedale.
- **Velocità/Strati**, una manopola con il significato del modo (l'etichetta cambia):
  - *Latch*: volume degli strati precedenti, letto alla pressione (0 = il nuovo sostituisce, 1 = restano pieni). Lo strato nuovo
    entra in 20 ms (nel Freeze il Latch si comporta come Fast); quello sostituito sfuma in ~50 ms (curva da scegliere al banco,
    come in 7z20).
  - *Moment*: attacco da 5 ms a 2 s; rilascio sempre più lento (≈5×, da 50 ms a 8 s). A metà corsa ~200 ms e 1 s, come lo Slow
    del Freeze misurato da SOS.
  - *Auto*: decadimento (T60 da 0,15 a 20 s, al massimo infinito) oppure attacco (da 5 ms a 3 s, senza decadimento), scelto con
    un interruttore visibile «Velocità: Decadimento / Attacco» invece dei 2 s sul tasto Mode.
- **Gliss** (0 = spento, fino a ~4 s). Ogni parziale del suono vecchio scivola verso la corrispondente del nuovo, in scala
  logaritmica con una curva a S; quelle senza corrispondenza entrano o sfumano. Le coppie si cercano dopo aver stimato
  l'intervallo dominante fra i due spettri (correlazione in scala logaritmica, ±12 semitoni): su una nota singola è un portamento
  vero, su un accordo trasportato scivola tutto insieme, fra accordi diversi è il morph dell'originale. La regione di ogni picco
  si sposta nei bin (spostamento dei picchi di Laroche–Dolson) e la fase segue la frequenza che scivola. In Latch con strati il
  vecchio resta al suo livello e una sua copia scivola nel nuovo; con Strati a 0 e in Auto il vecchio diventa il nuovo.
- **Sensibilità** (solo Auto): soglia d'attacco sul DI calibrato, da −12 dBFS (solo plettrate forti) a −48 dBFS.
- **Memoria**, **Carattere**, **Tono**: sopra. Nella pagina, prima riga = le quattro manopole del pedale; seconda riga
  «avanzate» con valori predefiniti che lo fanno comportare come il Deep Freeze.

*Il footswitch: pulsante FREEZE.*
- Come il footswitch del Deep Freeze: *Latch* pressione = congela, doppio tocco (entro ~350 ms) = svuota e spegne; *Moment*
  tenuto = congela, rilascio = sfuma e spegne; *Auto* pressione = accende, tenuto = non accetta note nuove e tiene, doppio tocco
  = spegne. Come sul pedale, il primo tocco del doppio ha già congelato.
- **L'acceso/spento del blocco è l'«engaged» del pedale**: FREEZE con il Pad spento lo accende. **Deciso (2/12)**: l'ascolto da
  spento dipende dalla Board.
  - *Pad sulla Board*: ascolta anche da spento (scrittura nell'anello e rivelatore d'attacchi, nient'altro: stima 0,01–0,02 % di
    un core, 0,5 MB), come lo «sample ready» del Freeze in bypass. FREEZE congela l'istante appena suonato, senza attacco, con lo
    sguardo indietro e la Memoria.
  - *Pad non sulla Board* (nascosto): da spento non fa niente, zero CPU. FREEZE lo accende e cattura **dalla pressione in poi**:
    salta ~40 ms (un'eventuale plettrata in corso), poi la finestra da 85 ms, quindi il suono entra ~0,13 s dopo la pressione;
    niente sguardo indietro né Memoria; in Moment un tocco più corto della cattura non congela niente.
  - L'Auto è uguale nei due casi: ascolta da quando è acceso.
  - Il motore sa dal Kotlin se il Pad è sulla Board (comando di stato, non parametro). Da nascosto il Pad suonerebbe senza
    riquadro: finché suona, un ❄ nella barra in alto accanto al diapason (tocco = pagina Pad). Proposta, da confermare.
- Dove: pulsante grande nella pagina Pad (LED nel colore del modo, puntini degli strati, «Svuota», «Togli ultimo»); in Live una
  barra FREEZE quando il Pad è sulla Board (sul riquadro tocco, doppio tocco e tocco lungo sono già usati, e il tocco singolo
  aspetta 0,3 s). Sul riquadro: ❄ e numero di strati.
- **MIDI: una sola azione, «PAD freeze», che fa da footswitch** (confermato 2/12). L'assegnazione non sceglie il comportamento:
  pressione, tenuta e doppio tocco seguono il **modo del Pad** (parametro della pagina, salvato nel preset), come il tasto Mode
  del Deep Freeze; lo stesso tasto può fare Latch in un preset e Auto in un altro. Diverso da `DELAY_HOLD` (7z20), dove il
  comportamento si sceglie nel dialogo. **Non serve un'assegnazione on/off**: FREEZE accende il Pad, il doppio tocco (Latch,
  Auto) o il rilascio (Moment) lo spengono; l'azione generica on/off del blocco resta, ma non serve.
  - Tasti: il Latch va con qualunque tasto (anche Program Change o a levetta: ogni messaggio è una pressione); Moment e tenuta in
    Auto vogliono un tasto che mandi il rilascio (CC 127/0 o nota, per esempio la Chocolate nel modo a CC). Con un tasto senza
    rilascio il Moment fa come il Latch e l'esito lo dice.
  - Regole di 7z19: doppioni Bluetooth entro 60 ms ignorati, `releaseAll` vale come rilascio, niente pressione lunga sullo stesso
    tasto (il MIDI learn lo rifiuta).
  - Facoltative: «PAD svuota», «PAD togli ultimo strato» (come il tocco a metà del Plus). Pedale d'espressione su Effetto
    (gonfiare il pad), Gliss, Velocità, Dry.
- La logica dei tocchi in Kotlin puro (`PadLogic`, JUnit), uguale per schermo e MIDI. Al motore arrivano comandi semplici
  (congela, rilascia, svuota, togli ultimo) letti una volta per blocco; lo stato (strati, in attesa della fine dell'attacco,
  congelato, tenuto, in dissolvenza) torna con un indice nuovo di `nativeGetStats`.

*Latenza* (2/12). Il pulito non passa dal Pad: latenza zero. Con il Pad sulla Board FREEZE congela l'istante già in memoria:
il congelato entra ~20 ms dopo la pressione (l'analisi divisa su più callback, poi l'istante fisso di +1024 campioni) con la sua
dissolvenza (20 ms in Latch, la Velocità in Moment). Intanto la nota suona e il pad le entra sotto: non si sente come un ritardo.
Tre ritardi voluti: pressione sulla pennata (la cattura aspetta la fine dell'attacco: fino a ~0,13 s dalla plettrata); Auto
(~0,1 s dopo ogni plettrata, per lo stesso motivo); Memoria al massimo (qualche decina di ms in più: più finestre da analizzare).
Se al banco la cattura costa poco, i 20 ms si accorciano.

*Stato, non parametro* (come l'hold del delay, 7z20). Il congelato non va nei preset né nel backup. Cambio di preset o di scena:
il pad **continua** (spillover: congeli un accordo, passi al preset solista e ci suoni sopra), anche se il preset nuovo ha il Pad
spento, come una coda; si ferma con il doppio tocco, «Svuota» o il MIDI. Spegnere a mano il Pad lo sfuma. Riavvio del motore o
cambio di frequenza: svuotato.

*Nella catena.*
- 18° blocco (`kBlkPad` = 17, `Block.COUNT` 18, salvo blocchi aggiunti nel frattempo: l'ordine come indice di permutazione regge
  fino a 20). Predefinito in POST, **dopo gli ampli e prima delle modulazioni** (…, NAM 2, Pad, Phaser, Chorus, …): congela il
  suono dell'ampli e chorus, delay e riverbero lo animano, come suggeriscono le recensioni. Spostato prima del NAM diventa un
  sustain infinito che entra nell'ampli. Negli ordini salvati entra subito dopo l'ultimo ampli, spento (`Block.upgrade`); per chi
  non ha mai cambiato la Board parte nascosto, come rotary e tremolo.
- Pulito stereo intatto; bagnato mono (da (L+R)/2 se arriva stereo), uguale sui due canali. Spento e dissolto: uscita identica
  bit per bit.
- Parametri in coda (preset e backup di prima invariati): on, modo, Dry, Effetto, Velocità/Strati, Gliss, Auto = attacco,
  Sensibilità, Memoria, Carattere, Tono. Predefiniti: spento, **Moment** (cambiato da Latch il 3/12 su richiesta: un Pad nuovo si accende in Moment), 0 dB, **−9 dB** (dal 3/12, «Effetto predefinito» qui sotto), 0, 0, decadimento, metà, minimo, da tarare,
  piatto. `PAD_*` in `ParamNames`.
- Preset di serie (da tarare): Freeze classico (Latch, niente strati), Strati, Swell (Moment lento), Synth Auto (Dry a zero,
  Gliss e Velocità a metà, il consiglio del manuale), Portamento, Drone diffuso (Carattere alto), Ultime note (Memoria 2 s).

### Scartato
- *Loop di un pezzo del campione* (TC, Gamechanger): clic a ogni giro se il pezzo non contiene un numero intero di periodi, cosa
  impossibile su un accordo; battimenti e decadimento che ripartono a ogni giro; attacco da evitare col piede.
- *Granulare* (grani sovrapposti presi a caso): niente clic, ma i grani si sommano con fasi diverse: chorus e bassi che si
  cancellano. Sugli accordi è il difetto del vecchio «POG» granulare (7z13).
- *Riverbero infinito* (l'origine EHX secondo SOS): costa poco e non ha giunti, ma impasta il timbro («insipido e
  riverberato»), si porta dietro l'attacco e rende difficile il Gliss. La sua diffusione resta disponibile come «Carattere».
- *Pad «da armare»* (FREEZE che a Pad spento non fa niente, come l'hold del delay): zero CPU da spento, ma una pressione persa se
  ci si dimentica di accenderlo. Superato dalla regola della Board.

### Piano
1. **Banco** (fuori dal repo): prototipo di `Pad.h` con le corde sintetiche dei test (parziali inarmoniche, pizzico,
   decadimento a due stadi, rumore) e, se arriva, una take DI vera (pagina Rec, esportazione DI). Le misure qui sotto e **file
   WAV da ascoltare** (loop semplice, spettrale fermo, spettrale diffuso, Gliss, Auto) prima di toccare l'app.
2. Motore: `dsp/Pad.h` (tutto preallocato), `engine/EffectChain` (blocco 18, ascolto da spento solo con il Pad sulla Board,
   cattura dalla pressione da nascosto, istanti d'attacco dal DI), `Params.h`, `AudioEngine`, `jni/JniBridge.cpp`,
   `NativeEngine.kt` (comandi, stato, «Pad sulla Board»).
3. Kotlin: `rig/Blocks.kt` (blocco e `Block.upgrade`), `PadLogic`, `ui/FxScreens.kt` (pagina Pad), barra FREEZE in Live, ❄
   nella barra in alto, `midi/MidiLogic.kt` (azione «PAD freeze» più le due facoltative), preset di serie, testi it/en.
4. README (riga nella tabella degli effetti) e DECISIONI.

### Verifiche previste (`dsp_tests` «Pad», `engine_tests`, JUnit)
- Congelato costante per 60 s (±0,1 dB) e senza periodicità (autocorrelazione dell'inviluppo senza picchi).
- Fedeltà: armoniche entro ±1 dB dalla parte che suona della nota, intonazione entro ±1 cent.
- Attacco escluso: pressione 5 ms dopo la plettrata ≈ pressione 300 ms dopo (energia sopra 4 kHz entro 1–2 dB); lookback con le
  corde stoppate.
- Pad non sulla Board: nessun lavoro da spento; cattura dalla pressione entro ~0,13 s, senza la plettrata.
- Nessun clic all'aggancio, sugli strati, al rilascio e nel Gliss (differenza seconda, come in 7z20).
- Gliss: intonazione dell'uscita (YIN) che va da una nota all'altra nel tempo scelto, senza tornare indietro, e arriva giusta.
- Auto: 28 note e accordi sintetici, attacchi presi e falsi allarmi a tre Sensibilità; la tenuta blocca le note nuove.
- Strati: livelli con Strati 0 / 0,5 / 1; il nono strato toglie il primo.
- Blocchi 128/89/1 identici; 44,1/48/96 kHz; silenzio in, silenzio esatto fuori; zero allocazioni nel thread audio; CPU con la
  cattura compresa.
- JUnit: doppio tocco, tenuta, Moment, Auto, MIDI (doppioni, scollegamento, tasto senza rilascio in Moment, stesso tasto in Latch
  e in Auto con due preset), Pad nascosto, aggiornamento degli ordini salvati.

### Decisioni (2/12)
1. Motore spettrale (non il loop).
2. Tutti gli extra: Sensibilità, Memoria, Carattere, Tono.
3. FREEZE con il Pad spento lo accende; ascolto continuo solo con il Pad sulla Board, altrimenti cattura dalla pressione.
4. Cambio di preset o di scena: il pad continua.
5. Posizione predefinita: POST, dopo gli ampli e prima delle modulazioni.
6. In Live: barra FREEZE dedicata.
7. ❄ nella barra in alto quando il Pad suona da nascosto.

Il 3 e il 5 decisi dall'autore; per gli altri preso il consigliato, all'inizio della scrittura del codice.

**Limiti dichiarati.** L'algoritmo EHX non è pubblico: si imita il comportamento descritto da manuali e recensioni. Congelato
mono. Due parziali più vicine di ~25 Hz (accordi gravi) diventano una sola e il loro battimento si ferma (il Carattere ne
restituisce un po'). In Auto il congelato arriva ~0,1 s dopo la plettrata (attacco escluso più la finestra): con Dry a zero si
sente, con il Gliss si confonde nella scivolata. Con il Pad nascosto la cattura parte dalla pressione: premendo in coda
all'accordo resta poco da congelare. Per il basso serve una finestra doppia (voce «Basso», come nel wah). L'esportazione che
rielabora il DI non conosce le pressioni (come l'hold del delay); la take registrata dal vivo sì.

### Fatto (2/12, verificato sul PC, da provare sul telefono)
**Codice.** Motore: `dsp/RealFft.h` (FFT reale radix-2, senza allocazioni), `dsp/Pad.h` (cattura, analisi a stadi sulla griglia
di N/16 campioni, voci con IFFT e OLA proprie, Gliss, strati, Auto), `engine/EffectChain` (blocco 17, copia del DI solo con il
Pad acceso, sulla Board o ancora al lavoro), `Params.h` (185–195), `AudioEngine` (statistiche `kStatPadLayers` 46 e
`kStatPadFlags` 47), `jni/JniBridge.cpp` (`nativePadCommand`, `nativeSetPadOnBoard`). Kotlin: `pad/PadLogic.kt` (comandi,
modi, bit di stato, scale delle manopole uguali a quelle di `Pad.h`, logica dei tocchi), `NativeEngine.kt` (blocco, parametri,
manopole), `rig/Blocks.kt`, `backup/ParamNames.kt`, `midi/MidiLogic.kt` + `MidiController` (`PAD freeze`, `PAD svuota`,
`PAD togli ultimo strato`, `releaseAll` allo scollegamento), `MainActivity` (PadLogic, Pad sulla Board → motore, spento a
mano → svuota, scene senza svuotare), `ui/PadUi.kt` (FREEZE, barra Live, ❄, pagina sopra tutto), pagina in `ui/FxScreens.kt`,
`ui/RigScreen.kt` (riquadro: modo e «❄ ×n»), `ui/MidiPanel.kt` (avvisi per i tasti senza rilascio), `rig/FactoryEffects.kt`
(sette preset), testi it/en.

**In più rispetto al progetto.**
- Chi ha già cambiato la Board ha un elenco dei blocchi nascosti salvato: senza far niente il Pad sarebbe comparso a tutti
  (con la barra FREEZE in Live e l'ascolto continuo). Adesso l'elenco si salva con il numero dei blocchi che esistevano
  (`hidden_blocks_count`) e quelli nati dopo partono nascosti, come in un'app appena installata.
- `tests/check_params.py` confronta anche comandi, modi e bit di stato fra `Pad.h` e `PadLogic.kt` (un numero sbagliato non dà
  errori: fa un'altra cosa).
- Preset di serie: «Synth · Auto senza pulito» usa la Velocità come attacco (34 ms) e Gliss 0,2 (0,16 s): con Gliss a metà
  (1 s) una melodia scivola troppo; la scivolata lunga è in «Portamento». Tutti da tarare sul telefono.

**Misure** (`dsp_tests` «Pad», `engine_tests` «17. Pad», a 48 kHz salvo dove detto).
- Congelato: livello uguale alla nota (−15,05 dB), intonazione ±0,001 cent, escursione 0,000 dB in 60 s; uguale a 44,1 e 96 kHz
  (N = 8192). Armoniche 1–6 entro 0,01 dB.
- Attacco escluso: pressione 5 ms dopo la plettrata → la cattura aspetta (finestra da 0,544 s), sopra 4 kHz −41,8 dB contro
  −41,7 della nota pulita e −33,9 con la plettrata; il congelato entra 162 ms dopo la plettrata. Corde stoppate: lo sguardo
  indietro prende la nota di prima.
- Pad sulla Board, pressione lontana dalla plettrata: primo suono 12–13 ms dopo la pressione, metà livello a 17–23 ms (misura
  a banco, Latch e Moment veloce). Da nascosto: 154 ms dalla pressione; un tocco Moment di 80 ms non congela niente.
- Strati 0 / 0,5 / 1: a ogni pressione gli strati di prima scendono di −∞ / −6 / 0 dB; il nono toglie il primo; «togli
  ultimo» ridà il livello agli altri.
- Moment a metà corsa: sale in 160 ms, −60 dB in 0,99 s dal rilascio. Gliss a metà: 220 → 330 Hz in 0,88 s, monotono, arriva a
  +0,00 cent, livello entro 0,19 dB, nessun clic.
- Auto: 28 attacchi su 28 alle tre Sensibilità, catture solo sopra soglia; nessun falso attacco su 6 note tenute e su un
  accordo con tremolo a 6 Hz; la tenuta lascia fuori la nota suonata durante la tenuta.
- Blocchi 128 / 89 / 1 identici bit per bit; zero allocazioni in `process()`; spento e svuotato: uscita identica all'ingresso.
- CPU su questo PC: un congelato con Memoria e Gliss 0,3 % del tempo reale, 8 strati con Carattere 1,1 %. Con ASan/UBSan nessun
  errore (lì la CPU è solo misurata, come per gli altri carichi).
- JUnit (174 test: tutti tranne `AudioDevicesTest` e `UsbDriverTest`, che vogliono le API Android; compilati qui con il
  compilatore Kotlin e piccoli stub): `PadLogicTest` (doppio tocco, Moment, Moment senza rilascio, Auto con tenuta, rilascio
  mancante, modo cambiato a tasto giù, spento a mano, scale, MIDI → logica), `MidiMapperTest` (nota, CC che segue il valore,
  Program Change e tasti «a ogni messaggio» senza rilascio, doppioni, scollegamento, svuota e togli ultimo), `RigLogicTest`
  (ordini salvati da 11 a 17 blocchi → Pad dopo l'ultimo ampli, anche con gli ampli lontani e scambiati), `FactoryEffectsTest`,
  `BackupTest`.

**Non verificato qui.** L'interfaccia Compose non si compila in questo ambiente (manca l'SDK Android): la compila la build
Gradle. Da provare sul telefono: CPU vera, una take DI vera, la sensazione di FREEZE (pressione sulla pennata, Auto), la barra
in Live e il ❄.

### Effetto predefinito a −9 dB (3/12)

**Problema.** Con Dry 0 dB ed Effetto 0 dB, alla pressione di FREEZE il congelato entra mentre la nota pulita suona ancora:
per un attimo i due si sommano, poi la nota decade e resta il congelato. Si sente un piccolo picco alla pressione e poi un
calo. Uso tipico: chord melody (accordo, FREEZE, melodia sopra con Dry 0 dB). Ipotesi dell'autore: Effetto giusto fra −6 e −9 dB.

**Perché +6 dB e non +3.** Il congelato ha la stessa frequenza della nota (±0,001 cent) e la fase della sinusoide vera
(sopra): continua la nota **in fase**. Correlazione fra pulito e congelato nei 300 ms dopo la pressione: 0,99–1,00 sulla
nota singola, 0,60–0,89 sull'accordo (il Carattere 0,15 e i battimenti fra le corde la abbassano). Due segnali in fase si
sommano in ampiezza: a parità di livello +6 dB (20·log 2), non i +3 dB della somma in potenza. Il limite di +3 dB vuole
quindi un congelato a circa 0,41 della nota (−7,7 dB) se la nota non decadesse; il decadimento lascia un po' di margine.

**Misura** (programma a banco fuori dal repo, poi fissata in `dsp_tests`). Corde sintetiche di `padtest::pluck`
(parziali appena inarmoniche, decadimento a due stadi, plettrata di rumore) a 48 kHz: un Cmaj7 da chord melody (C3 G3 B3
E4, 12 ms fra le corde) e una nota singola (G3). Pad sulla Board e acceso, Dry 0 dB, gli altri parametri predefiniti
(Strati 0, Memoria 0, Carattere 0,15); FREEZE in Latch e in Moment, a 0,3 / 0,8 / 1,5 s dalla plettrata, tenuto. RMS su
finestre da 50 ms.
- *Picco*: massimo RMS dell'uscita (pulito + congelato) nei 300 ms dopo la pressione, rispetto al solo pulito nella stessa
  finestra.
- *Tappeto*: solo congelato a 2 s dalla pressione, rispetto alla nota alla pressione.
- *Calo*: picco meno l'uscita a 1 s. Non distingue i valori: a −12 dB è 5–8 dB, a 0 dB 3–4 dB, perché è soprattutto il
  decadimento naturale della nota (più il congelato è basso, più l'uscita a 1 s è la nota che si spegne).

| Effetto | Picco, accordo | Picco, nota | Tappeto, accordo | Tappeto, nota |
|---|---|---|---|---|
| 0 dB | +6,1 … +6,9 | +6,3 … +6,9 | −0,1 … +1,0 | +0,2 … +0,8 |
| −3 dB | +4,7 … +5,4 | +4,9 … +5,4 | −3,1 … −2,0 | −2,8 … −2,3 |
| −6 dB | +3,1 … +3,6 | +3,7 … +4,1 | −6,1 … −5,0 | −5,8 … −5,3 |
| −7,5 dB | +2,7 … +3,1 | +3,2 … +3,4 | −7,6 … −6,5 | −7,3 … −6,8 |
| −8 dB | +2,5 … +3,0 | +3,1 … +3,3 | −8,1 … −7,0 | −7,8 … −7,3 |
| **−9 dB** | **+2,3 … +2,7** | **+2,8 … +2,95** | **−9,1 … −8,0** | **−8,8 … −8,3** |
| −10 dB | +2,1 … +2,4 | +2,5 … +2,7 | −10,1 … −9,0 | −9,8 … −9,3 |
| −12 dB | +1,7 … +2,0 | +2,1 … +2,2 | −12,1 … −11,0 | −11,8 … −11,3 |

(Ogni casella: i sei casi, Latch e Moment per tre istanti. Il caso peggiore è la nota singola premuta presto, a 0,3 s,
quando decade più in fretta e la cattura è più forte della nota alla pressione. Latch e Moment differiscono di decimi: il
Moment predefinito entra in 5 ms, il Latch in 20 ms.) Con un decadimento due volte più lento (corda che suona di più, o un
compressore prima) i numeri cambiano di pochi decimi: a −9 dB la nota resta entro +2,9 dB, a −8 dB arriva a +3,2.

**Scelta: −9 dB.** È il valore più vicino a 0 con tutti i dodici casi entro +3 dB (il peggiore +2,95, la nota singola a
0,3 s; l'accordo al massimo +2,69). A −8 dB l'accordo regge (+2,97) ma la nota singola passa i +3 dB in tutti e sei i casi
(+3,08 … +3,25); a −7,5 dB anche l'accordo (+3,06 … +3,13). Il tappeto a −9 dB sta 8–9 dB sotto la nota alla pressione,
lontano dal limite di −12: sotto la melodia suonata con Dry 0 si sente. L'ipotesi −6…−9 regge all'estremo basso: −6 dB dà
ancora +3,1 … +4,1 dB.

**Preset di serie** (`rig/FactoryEffects.kt`; i parametri non citati prendono il predefinito). Misurati con gli stessi
segnali, prima e dopo:
- *Freeze classico* (Latch, Strati 0): eredita −9 dB, come sopra.
- *Ultime note* (Memoria 2 s): eredita −9 dB. Con la Memoria il congelato è la media degli ultimi 2 s, più forte della nota
  quando si preme tardi: a 0 dB il picco arrivava a +12 dB, a −9 dB +2,8 … +6,2 dB (il massimo premendo 1,5 s dopo un solo
  accordo), tappeto da −13,3 a +0,2 dB. Nessun valore sistema tutti i casi senza rendere il tappeto troppo debole; il rimedio
  sarebbe nel motore (livello della media riportato a quello dell'ultima finestra). Lasciato così.
- *Swell* (Moment lento, attacco 0,5 s): **−6 dB** scritto nel preset. L'attacco lento entra quando la nota è già scesa, quindi
  regge più livello: a −6 dB picco al massimo +2,5 dB (anche su un arpeggio), tappeto da −7,1 a −5,4 dB, e il pad sale ancora
  di 1–1,5 dB sopra la nota alla pressione. A −9 dB resterebbe piatto (+0,6 dB al massimo): niente più swell. A 0 dB saliva di
  4,3–4,6 dB.
- *Synth · Auto senza pulito* e *Portamento*: **0 dB** scritto nel preset, cioè come prima. In Auto il congelato è la voce
  principale (Dry −60 o −6 dB): a −9 dB il Synth suonerebbe 7 dB sotto la chitarra senza Pad e nel Portamento il congelato
  finirebbe 3 dB sotto il pulito, coprendo la scivolata. Il Portamento ha già da prima un rigonfio di +3,7 … +4,7 dB a ogni
  nota (Dry −6 più il congelato a 0, ~0,16 s dopo la plettrata).
- *Strati* (era −2 dB): **−9 dB**. A −2 il primo FREEZE dava +5,2 … +5,8 dB. Provata anche la seconda pressione su un
  altro accordo (Fmaj7), con il primo strato che resta a −6 dB: il picco, rispetto all'uscita che c'era già (pulito più
  strato di prima), +2,8 dB sull'accordo e +2,6 sulla nota; i due strati insieme a regime −9,5 dB (accordo) e −8,5 dB (nota)
  sotto la nota alla pressione. Prima pressione come il Freeze classico (≤ +2,95), tappeto −11 … −9,6 dB. A −8 dB la nota
  passa i +3 dB (+3,1 … +3,25) e la seconda pressione sull'accordo +3,06.
- *Drone diffuso* (era −3 dB): **−7,5 dB**. A −3 il primo FREEZE dava +4,6 … +5,3 dB. Il Tono 0,35 (−1,8 dB/ottava sopra i
  500 Hz) e il Carattere 0,8 abbassano il congelato rispetto alla nota, quindi qui i due criteri non si incontrano: a −9 dB
  il picco sta entro +2,9 ma il tappeto scende a −13 dB sull'accordo e −14 sulla nota (media su 0,5 s). A −7,5 dB
  l'accordo li rispetta tutti e due (picco +2,63 … +3,01, seconda pressione +2,97, tappeto −11,7 … −9,6 dB); la nota
  singola sfora di poco (+3,2 … +3,35, tappeto fino a −12,8).
- Riassunto in Latch e Moment col pulito pieno: nessun preset sopra −6 dB (`FactoryEffectsTest`).
- Le copie dei preset già installate restano con i valori di allora (come per gli altri cambi di predefiniti): il Pad non
  è ancora uscito in un APK.

**Codice.** `kPadEffectDb` predefinito −9 in `Params.h` (`kParamDefaults`) e `PAD_EFFECT_DB` −9 in `NativeEngine.kt`
(`Param.DEFAULTS`); `Specs.padEffect` invariato (−60 … +6 dB, «%+.1f dB»: mostra −9,0 dB). `Pad::Settings` resta a 0 dB: è
il livello della nota, su cui misurano le prove di fedeltà di `dsp_tests`. Preset: Strati −9, Swell −6, Drone −7,5, Synth
e Portamento 0. README invariato (la riga del Pad non dice i valori predefiniti).

**Verifica.** `dsp_tests` «Pad» +1: con i predefiniti di `kParamDefaults`, accordo e nota, Latch e Moment, tre istanti,
picco al massimo +2,95 dB (limite +3) e tappeto da −9,1 a −8,0 dB (limite −12); lo stesso caso con Effetto 0 dB dà +6,90.
`engine_tests` «17. Pad»: il congelato del seno esce a 0,178 (nota 0,5 × −9 dB = 0,177). `RigLogicTest` (predefinito −9) e
`FactoryEffectsTest` (+3 controlli: il Latch che sostituisce eredita il predefinito, i preset Auto a 0 dB, in Latch e Moment
col pulito pieno nessuno sopra −6 dB): 127 test JUnit su 127. `check_params.py` (196 parametri e default allineati) e
`check_strings.py` (0 errori) ok. Tutti i binari di `build-host` ok; `dsp_tests` ed `engine_tests` anche con ASan/UBSan.

**Da provare.** Sul telefono, con la chitarra vera dopo l'ampli: accordo, FREEZE, melodia sopra con Dry 0; che il pad non
salti alla pressione e che sotto la melodia si senta. Strati e Drone ai valori nuovi; Swell, Synth e Portamento.

### Fonti
- Deep Freeze, manuale EHX: https://www.ehx.com/wp-content/uploads/2023/09/DeepFreeze_manual_web_v1.pdf · testo:
  https://manuals.plus/ehx/electro-harmonix-deep-freeze-sound-retainer-manual.pdf · SOS:
  https://www.soundonsound.com/reviews/electro-harmonix-pico-deep-freeze
- Freeze: https://www.soundonsound.com/reviews/electro-harmonix-freeze ·
  https://www.premierguitar.com/articles/Electro-Harmonix_Freeze_Sound_Retainer_Pedal_Review · Cockerell:
  https://www.premierguitar.com/pro-advice/the-good-stuff/the-beauty-of-the-ehx-freeze
- Superego: https://www.ehx.com/wp-content/uploads/2021/01/superego-manual.pdf ·
  https://www.soundonsound.com/reviews/electro-harmonix-superego ·
  https://www.premierguitar.com/articles/Electro-Harmonix_Superego_Pedal_Review · Superego+:
  https://www.soundonsound.com/reviews/electro-harmonix-superego-plus
- TC Infinite: https://www.soundonsound.com/reviews/tc-electronic-infinite-sample-sustainer ·
  https://guitarworld.com/reviews/tc-electronic-infinite-sample-sustainer-review ·
  https://r2.gear4music.com/media/80/805410/download_805410.pdf
- Gamechanger Plus: https://vintageking.com/cdn/shop/files/gamechanger_plus_manual.pdf ·
  https://www.soundonsound.com/reviews/gamechanger-audio-plus-pedal?amp
- Tecnica: J. Laroche, M. Dolson, «Improved phase vocoder time-scale modification of audio» (IEEE Trans. Speech and Audio
  Processing, 1999) e «New phase-vocoder techniques for real-time pitch shifting, chorusing, harmonizing and other exotic audio
  modifications» (JAES, 1999).

## 7z22. Scene dentro il preset: qualsiasi parametro (2/12)

**Richiesta.** Le scene stanno dentro il preset e possono salvare qualsiasi parametro. Preset e backup di prima non
importano (fase di sviluppo); restano da esportare e importare i profili NAM e le IR, possibilmente i preset.

**Prima.** Le scene della modalità Live erano fuori dai preset (globali) e ricordavano solo acceso/spento dei blocchi.

**Scelte.**
- *Scena = suono completo* (`rig/Scenes.kt`, `SceneSet`, Kotlin puro): ogni parametro del preset, acceso/spento compreso,
  master, collegamento dei due NAM, controlli dei modelli parametrici. Restano del preset, uguali in tutte le scene: modelli
  NAM, IR, ordine della catena e memoria per tipo delle saturazioni; si caricano una volta e il cambio di scena scrive nel
  motore solo i valori che cambiano, senza ricaricare niente. Uguali in tutte anche ingresso e normalizzazione dei modelli
  (`SceneSet.SHARED`: la taratura dello strumento). Due ampli diversi fra le scene: NAM 1 e NAM 2 nel preset, acceso l'uno
  o l'altro. Fino a 8 scene per preset (come Helix e Fractal).
- *Modifiche*: valgono per la scena che si sente; tornando su una scena la si ritrova come la si era lasciata (come il
  «Recall» di Helix); «Salva preset» scrive tutte le scene. Interruttore «Tutte le scene» (pagina Scene e striscia; non
  salvato, all'avvio spento): le modifiche fatte sullo schermo vanno in tutte. I tasti MIDI agiscono sempre e solo sulla
  scena che si sente (sul palco un tasto non deve riscrivere le altre: `MainActivity.midiTarget`).
- *Sincronia*: ogni valore scritto nel motore passa da `SceneSet.note` (in `setParamRaw`): la scena attiva è sempre uguale
  al suono che si sente, niente da «catturare» al cambio di scena o al salvataggio.
- *Tempo*: se il delay segue il tempo sia nella scena di adesso sia nella nuova, il tempo battuto resta e il tempo del delay
  si ricalcola con la suddivisione della scena nuova (tap una volta per brano, poi si cambia scena). Una scena a tempo
  libero tiene il suo. Formula unica `Choices.delayTimeMs` (la usa anche `applyTempo`).
- *Pedale d'espressione*: i parametri assegnati a un pedale d'espressione non cambiano con la scena, conta la posizione del
  piede.
- *Preset*: «params» = la prima scena, completa (chi legge solo «params» trova la scena di partenza; i preset di serie e
  quelli senza scene ne hanno una); «scenes» = nome, colore e, dalla seconda, solo i valori diversi dalla prima. Il preset
  si apre sempre sulla prima scena: per cambiare quella di partenza la si sposta in testa.
- *Stato di lavoro* («scenes_work» nelle preferenze): scene non ancora salvate e scena attiva; l'app si riapre sulla
  stessa scena. Nel backup le scene viaggiano dentro i preset (`Backup.kt` non le tocca); «scenes_work» va con le
  impostazioni nel ripristino «sostituisci», e una copia che non lo ha lo toglie (si riparte dai valori ripristinati).
  Profili NAM e IR invariati.
- *Interfaccia*. Pagina Scene (Live) = le scene del preset: tocco = la scena; Editor: + (copia della scena che si sente,
  che diventa attiva), trascinamento (ordine e cestino; l'ultima non si toglie), tocco = nome e colore; MIDI learn come
  prima; riga «Solo questa scena / Tutte le scene». Il riquadro mostra i pedali grandi accesi in quella scena. Striscia
  delle scene (`ui/SceneStrip.kt`) nella pagina Rig di Live e sotto i preset globali nella vista Setup: un chip per scena
  (pieno del suo colore = quella che si sente), tocco = sceglie, tocco su quella attiva = nome, colore, elimina; + e «Tutte
  le scene».
- *MIDI*: azioni nuove «Scena successiva / precedente» (`SCENE_NEXT`, `SCENE_PREV`; dopo l'ultima si torna alla prima). Il
  tasto scena (`SELECT_SLOT`, ora «Scena») sceglie la scena in tutte e due le modalità. Program Change non assegnati come
  prima: pagina Scene = scena, altrimenti preset.
- *Tolto*: le scene globali di `LiveSetup` e la scena vuota che al primo tocco ricordava i pedali; quelle salvate prima non
  si leggono più.

**Delay hold e Pad (7z20, 7z21).** Per il motore un cambio di scena è un cambio di parametri, come quello di preset:
l'hold e il pad continuano anche cambiando scena. Durante l'hold i parametri del Delay della scena nuova aspettano il
rilascio come quelli del preset (`applying`, `DelayParamDeferral`). Acceso e spento dati dal FREEZE non entrano nella scena
(`padSwitching`): la scena tiene il Pad come è stato salvato e, cambiando scena, il congelato continua come una coda.

**Prossimi passi discussi (2/12).** Fatti in §7z23.
1. *Configurazione della pedaliera*. Il MIDI non dice quanti tasti ha una pedaliera e il nome Bluetooth non basta: si
   premono i tasti uno alla volta, l'app li conta e impara che cosa manda ognuno (CC, nota o Program Change, con o senza
   rilascio: quindi breve, lunga e momentaneo, oppure solo breve); il pedale d'espressione si riconosce muovendolo; il
   numero a mano resta come alternativa. Poi N riquadri come la pedaliera: ogni tasto Breve / Lunga / Momentaneo (il
   momentaneo esclude le altre due). La stessa schermata sul palco è la vista Performance (che cosa fa ogni tasto adesso,
   acceso come un LED). Prima di 2, perché le modalità usano la configurazione dei tasti.
2. *Modalità col piede*: un tasto scelto, oltre a breve e lunga, tenuto 3 s cambia modalità (gruppo di assegnazioni). Su
   quel tasto la lunga scatta al rilascio fra 0,5 e 3 s, non alla soglia; stesso tasto in tutte le modalità; barra che si
   riempie e nome della modalità in grande; niente MIDI hold su quel tasto.

**Verifica.** `SceneLogicTest` (7 test nuovi: qualsiasi parametro, scena o tutte, tempo, espressione, preset, aggiungere /
togliere / spostare, stato di lavoro), `RigLogicTest`, `MidiMapperTest` (+1: scena successiva/precedente, tasto scena),
`BackupTest` (+1 controllo), `FactorySoundsTest`, `FactoryEffectsTest`: compilati ed eseguiti qui con Kotlin 2.0.21 e JUnit
4.13.2, 74 su 74. Le funzioni delle scene di `MainActivity` e l'oggetto `midiTarget`, estratti così come sono, compilati con
la logica vera e provati. `check_strings.py` (0 errori) e `check_params.py` ok. Compose (pagina Scene, striscia, dialogo,
vista Setup) solo riletto: **non compilato qui e non provato sul telefono**.

**Da provare.** Preset con tre scene (Ritmica; Assolo con Drive acceso e Master più alto; Pulita con l'altro NAM): cambio
senza buchi né click; «Salva preset», cambio di preset, ritorno: si apre sulla prima e le altre sono come salvate. «Tutte
le scene» su un EQ. Tap tempo e cambio di scena con il delay a tempo. Pedale d'espressione e cambio di scena. Tasti scena e
scena ± dalla Chocolate. Riapertura dell'app sulla stessa scena. Backup e ripristino.

## 7z23. Vista Performance: configurazione della pedaliera, modalità col piede (2/12)

**Richiesta.** Punti 1 e 2 di §7z22. Si chiede di premere i 4 o più tasti; da quello che mandano (CC o Program Change, con
o senza rilascio) l'app sa se proporre breve, lunga, momentaneo e la pressione di 3 s. Vale solo nella vista Performance:
lo stesso tasto può fare una cosa lì e un'altra nel resto dell'app. Un tasto a scelta tenuto almeno 3 s cambia modalità.
Poi tutto su develop, unito al Delay hold (7z20) e al FREEZE del Pad (7z21) arrivati nel frattempo.

**Scelte.**
- *Due livelli di assegnazioni.* Le generali (pagina MIDI, MIDI learn di Live) valgono dappertutto tranne che nella
  pagina Performance; con la Performance aperta (anche con l'accordatore aperto da lì) valgono solo le sue: un tasto non
  configurato non fa niente e i Program Change non assegnati non scelgono né scene né preset. Due `MidiMapper` in
  `MidiController` (`mapper`, `perfMapper`). Entrando e uscendo, i tasti tenuti dell'altra parte si rilasciano (nessun
  pedale, Leslie, DLY hold o FREEZE rimasto acceso); uscendo a configurazione in corso la si annulla.
- *Configurazione della pedaliera* (`midi/Performance.kt`, `PedalScan`, Kotlin puro). Il MIDI non dice quanti tasti ha una
  pedaliera: si premono e rilasciano i tasti uno alla volta, da sinistra a destra, e ogni messaggio nuovo è un tasto (A, B,
  C…, fino a 12) nell'ordine d'arrivo. Il messaggio opposto entro 1,5 s dalla pressione (CC 127 e poi 0, nota premuta e
  rilasciata) = tasto con il rilascio: breve, lunga e tasto dedicato. Program Change o tasto a levetta (127 e 0 alternati a
  ogni pressione) = solo breve; dei tasti dedicati solo DLY hold e FREEZE, che lì agiscono a ogni pressione. Un
  CC con almeno 4 valori diversi = pedale d'espressione, anche se il primo messaggio sembrava un tasto. Durante la
  configurazione i messaggi non fanno niente. Pulsanti Annulla, Ricomincia, Fine.
- *Prima volta*: una modalità con le scene 1, 2, 3… sui tasti A, B, C… (breve). Rifatta con la stessa pedaliera, le
  assegnazioni restano (si ritrovano dal messaggio del tasto); si tolgono quelle dei tasti spariti e quelle che il tasto non
  può più avere (lunga o «finché premuto» senza rilascio).
- *Gesti* (`PerformanceSetup`, per tasto e per modalità): **Breve**, **Lunga** (serve il rilascio; soglia della pagina
  MIDI, 0,5 s) oppure **Tasto dedicato**, un'azione che segue il tasto e prende il posto di breve e lunga
  (`MidiActionKind.ownsKey`): pedale acceso finché premuto (`BLOCK_HOLD`, uno per pedale), Leslie fast finché premuto
  (`ROTARY_HOLD`), DLY hold (Auto / Momentaneo / Fisso; senza rilascio solo Fisso), FREEZE del Pad. Per breve e lunga:
  scene 1–8, scena ±, preset ±, pedali on/off, tap, accordatore, Leslie fast/slow, Pad clear e undo. Niente azioni da
  manopola: il pedale d'espressione ha un suo parametro, uguale in tutte le modalità. Le scelte impossibili lo dicono
  («questo tasto non manda il rilascio…», «il tasto della modalità non può essere un tasto dedicato»).
- *Modalità*: fino a 8, con nome (altrimenti «Modalità N»); + ne aggiunge una vuota e la sceglie; si rinominano e si
  eliminano (non l'ultima). *Tasto della modalità*: uno, lo stesso in tutte, con il rilascio e senza tasti dedicati; tenuto
  2, 3 (predefinito) o 4 s passa alla successiva (dopo l'ultima la prima). Sullo stesso tasto breve e lunga restano: breve
  al rilascio prima della soglia, lunga al rilascio fra la soglia e i 3 s (non alla soglia, se no scatterebbe sempre prima
  del cambio), cambio ai 3 s senza aspettare il rilascio (timer, `MidiMapper.tick`). Rilasciato dopo la soglia su un tasto
  senza lunga: niente («per cambiare modalità tieni il tasto fino in fondo», `MidiOutcome.ModeAborted`). Con una modalità
  sola il cambio non c'è e il tasto è come gli altri. Al cambio i tasti tenuti si rilasciano e il nome della modalità
  nuova compare in grande per 1,5 s.
- *Pagina Performance* (Live, fra Scene e Accordatore; `ui/PerformanceScreen.kt`): scena e preset di adesso e «Modifica»;
  le modalità; la barra che si riempie mentre si tiene il tasto della modalità («Continua a tenere: …»); un riquadro per
  tasto (due per riga in verticale, fino a quattro in orizzontale) con la lettera, la breve in grande, la lunga o «finché
  premuto» sotto, il LED acceso se l'azione è attiva (pedale acceso, scena in uso, accordatore, Leslie veloce, DLY hold,
  FREEZE che suona) e un bordo quando il tasto è premuto. I riquadri funzionano anche col dito: tocco = breve, tocco lungo
  = lunga, tasto dedicato = finché si tiene il dito. In «Modifica»: tocco = dialogo del tasto (Breve / Lunga / Tasto
  dedicato, ognuno con l'elenco delle azioni), tasto della modalità e tempo, pedale d'espressione e parametro, «Configura
  di nuovo la pedaliera», «Dimentica la pedaliera» (due tocchi).
- *Salvataggio*: «perf_setup» nelle preferenze (tasti con il rilascio, pedale d'espressione e parametro, tasto e tempo
  della modalità, modalità con le assegnazioni, modalità in uso) e nel backup con le impostazioni. Non sta nei preset: la
  pedaliera è di chi suona, non del suono.
- *Altro MIDI*: `MODE_NEXT` («Cambia modalità») esiste solo nella Performance (`perfOnly`): non compare in «Aggiungi
  assegnazione». Rapporto: «Vista Performance: aperta / chiusa · cambio di modalità dopo N ms · assegnazioni della
  modalità: …» ed esiti dei tasti.

**Unione con develop (7z20, 7z21).** I due rami avevano la stessa idea con nomi diversi: «MIDI hold» (7z19), DLY hold e
FREEZE sono ora le azioni che seguono il tasto (`ownsKey`), senza pressione lunga sullo stesso tasto (il MIDI learn lo
rifiuta). `releaseAll(nowMs)` (controller scollegato) e `releaseMomentary(nowMs)` (cambio di modalità, entrata e uscita
dalla Performance) rilasciano anche i FREEZE tenuti e i DLY hold momentanei. L'hold finito da fuori azzera le pressioni in
corso di tutti e due i mapper (`MidiController.resetHoldKeys`). Scene: §7z22.

**Verifica.** JUnit con Kotlin 2.0.21 sulla logica vera (`rig`, `midi`, `pad`, `backup`): `PerformanceTest` (7 nuovi:
configurazione, prima volta con le scene, regole delle assegnazioni, tasto della modalità con breve, lunga e 3 s,
modalità sola, espressione, salvataggio e nuova configurazione) più `SceneLogicTest`, `RigLogicTest`, `MidiMapperTest`,
`DelayHoldMidiTest`, `DelayHoldTest`, `BackupTest`, `PadLogicTest`, `FactorySoundsTest`, `FactoryEffectsTest`: 121 su
121. `check_strings.py` (973 testi, 0 errori) e `check_params.py` ok. Le parti Compose nuove o cambiate
(`PerformanceScreen`, `SceneStrip`, pagina Scene di `EasyScreen`) compilate contro sagome di Compose e dell'app con le
firme vere: così è venuto fuori uno smart cast non permesso fra moduli in `KeyTile`, corretto. Le funzioni nuove di
`MainActivity` estratte, compilate con la logica vera ed eseguite. `MidiController` e `NamApp` solo riletti. **Non
compilato con Android/Compose vero e non provato sul telefono.** La prima build in CI (solo AAB, 2/12) si è fermata su
uno scontro di firme JVM in `MidiController`, lo stesso tipo di quello di 7z20: i setter privati delle proprietà delegate
`holdMs` e `performance` contro le funzioni `setHoldMs()` e `setPerformance()`; ora sono `chooseHoldMs()` e
`setPerformanceView()`.

**Da provare.** Configurazione con la Chocolate a CC (A–D con il rilascio) e a Program Change (solo breve), poi con un
pedale d'espressione. Prima volta: A–D = scene 1–4. Breve e lunga su A; Drive acceso finché premuto su B; DLY hold Auto su
C; FREEZE su un tasto. Seconda modalità e tasto della modalità su D con breve e lunga: tocco, 1 s, 3 s (barra, nome in
grande), rilascio a 2 s senza lunga. Fuori dalla Performance i tasti fanno quello di prima. Uscire dalla pagina con un
tasto tenuto. Accordatore aperto dalla Performance. Riapertura dell'app, backup e ripristino.

**Dopo.** Pressione molto lunga, tap tempo a tasto, «Modifica» che si aggiorna subito: §7z27.

## 7z24. MIDI learn: tasti che mandano sempre «CC n = 0» (3/12)

**Problema.** Con la Chocolate nel modo a CC il MIDI learn non assegnava niente; con i Program Change sì. Il rapporto di
diagnosi del 3/12 mostra che quella Chocolate manda **un solo messaggio per pressione, sempre a 0**: A–D = CC 0, 1, 2, 3 = 0
(niente 127, niente rilascio; non i CC 20–23 127/0 della guida di §7z19). L'apprendimento prendeva per pressione solo un
valore ≥ 64 e scartava i valori bassi come «rilascio senza pressione»: quei tasti non si imparavano mai. Il messaggio
arrivava («Ultimo messaggio», «→ MIDI learn»), l'assegnazione no.

**Scelte** (`MidiMapper.learnStep`, `learnTick`).
- *Un valore basso è un candidato*, non uno scarto: si aspetta come per la pressione (1,5 s; 5 s per lunga e «finché
  premuto»). Se intanto arriva il valore alto dello stesso tasto, è un tasto a levetta o momentaneo e l'attesa riparte da
  lì; se non arriva niente il tasto scatta **a ogni messaggio** (`SwitchMode.EVERY`), come un Program Change.
- *Un altro tasto*: un valore alto prende sempre il posto di quello in attesa; uno basso solo se anche quello in attesa
  aveva mandato solo valori bassi (il rilascio di un altro tasto non ruba il tasto premuto).
- *Lunga e «finché premuto»*: un tasto «sempre 0» non ha il rilascio, quindi come per i tasti a levetta: «questo tasto
  non manda il rilascio», l'ascolto continua. DLY hold e FREEZE su quel tasto agiscono a ogni pressione, come con un
  Program Change (DLY hold acceso e spento a ogni pressione, cioè Fisso).
- *Rilascio isolato di un tasto già noto come momentaneo* (ha la lunga o una breve «a ogni pressione»; era tenuto quando
  è partito l'ascolto): non diventa «a ogni messaggio», si aspetta la pressione vera. Resta un caso limite: un tasto
  momentaneo mai assegnato, tenuto mentre parte l'ascolto e poi lasciato senza premere altro per 1,5 s, si impara «a ogni
  messaggio»; basta rifare l'apprendimento.
- *Cosa non cambia*: cambiano solo l'apprendimento e il testo d'attesa. Le assegnazioni già fatte, la pressione lunga, i
  MIDI hold, DLY hold, FREEZE, le scene, la Performance (che non usa il MIDI learn) e il formato salvato restano uguali.
  Un tasto a levetta che parte da 0 ora si impara con una pressione invece di due, con lo stesso risultato.
- *Interfaccia*: in attesa dopo un valore basso «CC 0 · un attimo…» al posto di «rilascia il tasto…» (`pendingLow`).
- *Performance* già a posto: la configurazione della pedaliera prende come tasto qualunque messaggio nuovo e un tasto senza
  rilascio scatta a ogni messaggio.

**Verifica.** `MidiMapperTest` +6 (tasto «sempre 0» imparato e usato, cambio di tasto, levetta che parte da 0, momentaneo
come prima con il rilascio di un altro tasto in mezzo, niente lunga né «finché premuto» su «sempre 0», rilascio isolato di
un tasto con la lunga): 127 test JUnit su 127 con quelli di prima. `check_strings.py` (974 testi, 0 errori) e
`check_params.py` ok. `MidiController` (una riga) solo riletto.

**Da provare.** Chocolate a CC: Impostazioni › Aggiungi assegnazione, A → «CC 0 · un attimo…» e dopo 1,5 s l'assegnazione
(«a ogni messaggio»); poi A accende e spegne il pedale. MIDI learn in Live (pedali, scene). Pressione lunga su A: «non
manda il rilascio». Program Change come prima.

## 7z26. Testi e numeri che cambiano senza spostare la grafica (5/12)

**Richiesta.** Quando un testo o un numero cambia, la grafica si sposta: succede un po' in tutte le schermate, e
nell'accordatore i centesimi che cambiano «sballano tutto».

**Cause** (trovate leggendo tutte le pagine).
1. *Cifre proporzionali.* Inter e Barlow hanno le cifre tabellari (`tnum`) ma non erano attive: un «1» è largo il 64 %
   di uno «0». Ogni numero che cambiava cambiava larghezza, e con lui quello che gli stava accanto.
2. *Accordatore cromatico.* «♭ calante · scarto · crescente ♯» in `SpaceBetween`: lo scarto (che diventava anche
   «Intonata · +0,5 cent») si spostava a ogni lettura; la nota si ricentrava a ogni cambio («E» e «F♯» hanno larghezze
   diverse); nella ruota stroboscopica la riga «crescente/calante» compariva e spariva, e la nota saliva e scendeva.
3. *Manopole.* Righe `FlowRow` `SpaceEvenly`: se il valore era più largo della manopola la colonna si allargava e le
   manopole accanto si spostavano (o andavano a capo).
4. *Barra in alto in verticale.* La CPU non aveva larghezza fissa: «9 %» → «10 %» spostava accordatore e ❄.
5. *Altezze che cambiano.* Nome del suono in Live su una o due righe (girando una manopola diventa «Suono modificato»
   e le manopole scendevano sotto il dito); spiegazione del MIDI learn; «Ultimo messaggio» MIDI (compariva al primo
   tasto e andava a capo secondo l'esito); righe del motore in Impostazioni e della diagnosi dell'accordatore che andavano
   a capo secondo le cifre; puntini degli strati del FREEZE; barra del tasto della modalità in Performance (spingeva giù
   i riquadri mentre si tiene il tasto); stato della pagina Rec che poteva schiacciare il tempo e mandarlo a capo.

**Fatto.**
- *Cifre tabellari ovunque*: `fontFeatureSettings = "tnum"` nello stile di base, in `NeuText`, `NeuLabel` e nei testi
  Material (dialoghi). Misurato sui file: con `tnum` le cifre, «+», «−» e «-» di Inter sono tutti larghi 1327/2048 em;
  in Barlow le cifre 495/1000.
- *Font senza cifre tabellari* (Josefin Sans e Jost delle skin Classic: scaricati dalla CI, qui non verificabili):
  `DigitCells` misura una volta per font, corpo e peso le dieci cifre e i segni; se non sono uguali dà a ogni cifra la
  spaziatura che le manca per essere larga come la più larga, metà prima e metà dopo. Con Inter e Barlow non fa niente.
- *Spazio riservato* (`ui/StableText.kt`): `Reserve` misura anche le scritte più lunghe che quel posto può mostrare (non
  le disegna, TalkBack non le legge) e occupa sempre quello spazio, anche su più righe. `NeuText`/`NeuLabel` hanno
  `reserve` (più `grow`, `reserveAlign`, `minLines`, `softWrap`); i numeri stanno allineati a destra, così le unità
  restano ferme. `Modifier.shownIf`: nascosto ma presente.
- *Accordatore*: scarto al centro esatto (le scritte ai lati hanno metà spazio ciascuna), in
  uno spazio fisso; sotto, due righe sempre presenti: stato (SUONA UNA NOTA / INTONATA / ▲ CRESCENTE / ▼ CALANTE, gli
  stessi testi della ruota) e frequenza. `NoteReadout`: la lettera della nota sempre al centro, diesis/bemolle e ottava
  alla sua destra. Ruota: tre righe sempre presenti. Diagnosi: righe con spazio riservato.
- *Manopole*: `valueReserve` di `NeuKnob`; `ParamKnob` la calcola dal formato del parametro (`valueTemplates`: 49 valori
  sull'intera corsa, cifre come «0», le tre scritte più lunghe). Anche Tonalità/Intonazione/Velocità/Volume della base e
  le manopole dei .pnam.
- *Il resto*: CPU larga come «100 %»; Acceso/Spento e ON/OFF dei riquadri e delle intestazioni nello stesso spazio
  (pallino e spia fermi); conteggi «2/4» delle schede; nome e nota della scelta del suono con lo spazio di due righe
  ciascuno; spiegazione del MIDI learn; «Ultimo messaggio» sempre presente («—» finché non arriva niente) con lo spazio
  del messaggio più lungo; finestra di MIDI learn su due righe; righe del motore in Impostazioni; tempo e stato della
  pagina Rec, ritocco della sessione, rotazione e sincronia del video; GR del compressore; finestra della regolazione
  automatica del gate (stessa misura dall'attesa al risultato); riga «entra quando rilasci l'hold» del delay riservata a
  hold acceso; fila dei puntini del FREEZE; barra del tasto della modalità in Performance.
- Tolti i testi rimasti senza uso: `play_note`, `in_tune_0_cents`, `a2_alone_00_0_cents`.

**Verifica.** `StableText.kt`, `Theme.kt`, `Components.kt`, `TunerScreen.kt`, `TunerStrobe.kt` (con il
`TunerController` vero) compilati con Kotlin 2.0.21 contro sagome di Compose con le firme vere: nessun errore. Gli altri
file toccati compilati con le stesse sagome: nessun errore nelle righe cambiate oltre ai simboli che le sagome non hanno;
riletti. `check_strings.py` (971 testi, 0 errori) e `check_params.py` ok. **Non compilato con Android/Compose vero e
non provato sul telefono.**

**Da provare.** Accordatore: nota, scarto e frequenza fermi, scala e ruota.
Manopole del Delay (Tempo da 20 a 2000 ms) e dell'EQ parametrico: le altre non si spostano. Live: girare una manopola su
un suono salvato (diventa «Suono modificato»): le manopole non scendono. Barra in alto con la CPU che passa da 9 a 10 %.
Skin Classic M e F: cifre ferme anche con Josefin Sans e Jost (se non hanno `tnum` lavora `DigitCells`).

## 7z27. Performance: pressione molto lunga, tap tempo a tasto, «Modifica» che si aggiorna subito (5/12)

**Richiesta.** (1) In «Modifica», cambiando il tasto della modalità o «Tienilo per» la schermata non cambiava: si vedeva
solo uscendo e rientrando. (2) Sugli altri tasti, come sul tasto della modalità (breve, lunga, tenuto a lungo), un terzo
comando tenendo oltre 1 s: con 4 tasti 12 comandi. Esempi: cambio scena, accordatore, scena indietro, tap tempo, «magari il
premuto prolungato su quel tasto abilita il tap tempo e la pressione di un altro tasto fa uscire».

**Causa del bug.** `PerformanceScreen` leggeva `perfVersion` solo in cima. La configurazione (`PerformanceSetup`) non è
stato di Compose e con lo «strong skipping» (predefinito da Kotlin 2.0.20, qui 2.4.10) un figlio chiamato con gli stessi
parametri (lo stesso host) non si ricompone: `PerfSettings`, `ModeRow`, `KeyGrid` e i riquadri restavano com'erano fino
alla chiusura di «Modifica», che rifà `PerfSettings` da capo. Lo stesso per la scena nell'intestazione e il LED delle scene
(`scenesVersion` letto solo in `PerfBoard`). Ora ogni composable che legge la configurazione legge anche `perfVersion`, e
`scenesVersion` dove servono le scene.

**Scelte.**
- *Molto lunga* (`PerfGesture.VERY_LONG`; `MidiMapping.veryLong`, sempre con `hold`; JSON «veryLong» scritto solo se
  vero): una per tasto e per modalità, accanto a breve e lunga; serve il rilascio. Non sul tasto della modalità, la cui
  pressione più lunga è il cambio di modalità: assegnazione e scelta del tasto lo rifiutano (`MODE_KEY_VERY_LONG`), un file
  con le due cose perde la molto lunga. Un tasto dedicato la toglie, come breve e lunga. Una lunga nuova non la tocca.
- *Tempi.* «Pressione molto lunga dopo» 1 s (predefinito), 1,5 o 2 s in «Modifica», uguale per tutti i tasti
  (`veryLongMs`, in «perf_setup» e quindi nel backup; un file di prima vale 1 s). La lunga ha sempre almeno 0,5 s di spazio
  (`MidiMapper.veryLongAt`): con la lunga a 0,7 s nella pagina MIDI la molto lunga scatta a 1,2 s, e il testo sotto le
  scelte lo dice.
- *Come scatta*, come sul tasto della modalità: su un tasto con la molto lunga la breve al rilascio prima della soglia
  della lunga, la lunga al rilascio fra le due soglie, la molto lunga alla sua soglia senza aspettare il rilascio (timer;
  un rilascio dopo la soglia arrivato prima del timer vale come molto lunga). Rilasciato fra le due soglie su un tasto
  senza lunga: niente («per la pressione molto lunga tieni il tasto fino in fondo», `VeryLongAborted`). Un altro tasto nel
  frattempo annulla, come per la lunga. I tasti senza molto lunga fanno come prima: la lunga alla soglia.
- *Schermo.* Nei riquadri «Molto lunga: …» sotto la lunga. Nel dialogo del tasto la riga «Molto lunga» (sul tasto della
  modalità spenta, con «Tienilo N s: modalità successiva») e i tempi. Tenendo un tasto con la molto lunga oltre la soglia
  della lunga, la riga della barra (la stessa del tasto della modalità, `HoldBar`) dice «Rilascia: lunga · tieni: molto
  lunga» (o «Continua a tenere: …» se la lunga non c'è) e si riempie fino alla molto lunga; prima della soglia della lunga
  resta invisibile, così un tocco non fa lampeggiare niente. Come vuole §7z26 la riga c'è sempre (invisibile) se c'è un
  tasto della modalità o una molto lunga in una modalità qualsiasi: né tenendo un tasto né cambiando modalità i riquadri
  scendono. Col dito sul riquadro conta quanto lo si tiene, con le stesse soglie.
- *Abilita tap tempo* (`MidiActionKind.TAP_MODE`, solo nella Performance, su breve, lunga o molto lunga): il tasto che l'ha
  fatto scattare batte il tempo del delay a ogni pressione, subito (i rilasci non fanno niente, la sua breve no); la
  pressione di un altro tasto della pedaliera chiude e basta: la sua azione non scatta e il suo rilascio non spegne un
  «finché premuto» (`MidiMapper.tapStep`). Il pedale d'espressione e i messaggi che non vengono dalla pedaliera non
  chiudono (`pedalKeys`). Chiudono anche «Esci», una modifica della configurazione o una modalità scelta sullo schermo,
  l'uscita dalla Performance e il controller scollegato. Nessun tempo massimo: una pausa mentre si batte non deve far
  scattare la breve del tasto. Sullo schermo un riquadro con i BPM del delay, il tasto ed «Esci», in sovrimpressione sopra
  l'intestazione (i riquadri non si spostano, §7z26); il riquadro del tasto dice «Batti qui», gli altri si attenuano;
  toccati, battono o chiudono.
- *12 comandi con 4 tasti*, per esempio: A scena 1 / scena − / accordatore; B scena 2 / preset − / «Abilita tap tempo»;
  C scena 3 / preset + / un pedale; D tasto della modalità: scena 4 / lunga a scelta / tenuto 3 s modalità successiva.
- *Altro.* Il MIDI learn generale non impara la molto lunga. Rapporto: «molto lunga dopo … ms (scelta … ms) · tap tempo a
  tasto: …» e « (molto lunga)» nelle assegnazioni. «Ultimo messaggio»: « (molto lunga)», «niente: per la pressione molto
  lunga…», «fine del tap tempo».

**Unione con develop (7z26).** Fatta sopra «Testi e numeri che cambiano senza spostare la grafica»: la barra della molto
lunga e quella del tasto della modalità sono diventate una riga sola riservata (`HoldBar`, con `shownIf`), il riquadro del
tap tempo è in sovrimpressione, e i due esiti nuovi entrano nello spazio riservato di «Ultimo messaggio»
(`lastMessageReserve`), dove «niente: per la pressione molto lunga…» è ora il più lungo.

**Verifica.** `PerformanceTest` +6 (breve, lunga e molto lunga sullo stesso tasto con timer, timer in ritardo e annullo;
molto lunga senza lunga e soglia spostata dalla lunga a 0,7 s; regole; salvataggio, file vecchio e tasto della modalità;
tap tempo a tasto con un «finché premuto» che chiude; con Program Change, pedale d'espressione e dallo schermo),
`MidiMapperTest` (una lunga nuova lascia la molto lunga): 133 test JUnit su 133. `check_strings.py` (988 testi, 0
errori) e `check_params.py` ok. `PerformanceScreen` e `SceneStrip` compilati contro le sagome di Compose e dell'app,
con le firme vere (anche le nuove di `NeuText`, `NeuLabel` e `shownIf`; `StableText` e `Components` non compilati qui).
`MidiController`, `MidiPanel` e `MainActivity` (poche righe) solo riletti. **Non compilato con Android/Compose vero e non provato sul telefono.**

**Da provare.** In «Modifica» il tasto della modalità e «Tienilo per» si vedono subito; anche un'azione nuova nel riquadro
dopo la chiusura del dialogo. Molto lunga su un tasto: tocco, 0,7 s, 1,5 s (barra, «Rilascia: … · tieni: …»; i riquadri
non si muovono); senza lunga, 0,7 s non fa niente. Tasto della modalità: riga spenta. «Abilita tap tempo» sulla molto lunga: tenuto 1 s, quattro tocchi (BPM),
poi un altro tasto (la sua azione non deve scattare) ed «Esci». Pagina MIDI con la lunga a 700 ms: la molto lunga a 1,2 s.

## 7z28. Testi che si spostano: le altre schermate (6/12)

**Richiesta.** Controllare se il problema di §7z26 (testi e numeri che cambiano e spostano la grafica) è risolto anche
nelle altre schermate e, dove no, correggerlo.

**Trovato** (rilette tutte le pagine e le finestre, anche quelle non toccate in §7z26).
1. *Chip e pulsanti.* Il chip scelto passa in semigrassetto e si allarga di qualche pixel: scegliendo (anche dal MIDI o con
   una scena: modalità della Performance, modi degli effetti) i chip accanto si spostavano, e nelle righe che vanno a capo
   (filtri della Libreria) uno poteva cambiare riga. Pulsanti e chip che cambiano scritta («Carica .nam» → «Caricamento…»,
   «Cerca Bluetooth» → «Ricerca…», Acceso/Spento del video, Normale/Invertito del MIDI) spostavano quelli accanto.
2. *Striscia delle scene.* Il pallino c'era solo sulle scene non attive: cambiando scena (anche col MIDI) i chip
   cambiavano larghezza e la striscia si spostava.
3. *Barra in alto.* Il ❄ (Pad che suona fuori dalla Board) compariva tra accordatore e CPU e spingeva a sinistra
   l'accordatore; in orizzontale spostava titolo e meter.
4. *Studio.* I meter DI/Chitarra comparivano solo registrando: con Rec la pagina sotto scendeva, con Stop risaliva.
   L'avviso della ripresa video e gli errori della camera spingevano giù i comandi. Finestra del video: l'anteprima
   compariva a video pronto e «Preparazione video» compariva a ogni ritocco della sincronia (i −/+ scendevano sotto il
   dito). Misura del ritardo: «Misuro…» e «Ultima misura» comparivano, «Misura»/«Ferma» larghi diversi. Esporta: la
   spiegazione cambiava numero di righe secondo contenuto e formato, e la finestra (centrata) si spostava sotto il dito.
5. *Conferme «tocca di nuovo ✕ per eliminare»* (preset, assegnazioni MIDI, Libreria): la riga si allungava e la ✕ da
   toccare la seconda volta scendeva.
6. *Libreria.* Caricando un file per sentirlo (la Libreria resta aperta) «● » davanti al nome poteva mandarlo a capo e
   «In uso» aggiungeva una riga: l'elenco si spostava a ogni tocco.
7. *Pagina Scene (Live).* I pedali accesi in fondo al riquadro passano da una a due righe accendendo un pedale (anche dal
   MIDI): il nome della scena si spostava.
8. *Effetti.* Spiegazioni di altezza diversa che cambiano da sole: Rotary con la velocità (anche dal MIDI), gate a motore
   acceso o spento, Tremolo col tempo battuto (e la riga delle suddivisioni compariva), Lite/Full; «∞ HOLD»/«HOLD» si
   ricentrava.
9. *Finestre.* Livello d'ingresso guidato: testo, barra e pulsante cambiavano a ogni passo. TONE3000: la barra di
   caricamento compariva e spariva a ogni pagina e lo stato dello scarico spingeva giù il sito.
10. Valore in dB dei meter IN/OUT senza limite di righe.

**Fatto.**
- `NeuChip` e `NeuMiniChoice` (`ChipText`): la scritta ha sempre lo spazio del semigrassetto; `reserve` per i chip che
  cambiano scritta. `NeuButton` ha `reserve`.
- Scene: pallino sempre presente (sulla scena che si sente nel colore della scritta).
- Barra in alto: in verticale il ❄ compare a sinistra dell'accordatore (prende spazio al titolo, accordatore e CPU
  restano fermi); in orizzontale il suo posto resta anche vuoto (`PadTopButton(keepPlace)`).
- Studio: meter sempre presenti, attenuati e a «−∞» finché non si registra; avvisi della ripresa sopra l'anteprima (che
  ha l'altezza fissa). Finestra del video: anteprima sempre al suo posto (nera finché non è pronta), preparazione ed
  errori sopra di lei. Misura del ritardo: le due righe dello stato riservate, «Misura»/«Ferma» nello stesso spazio.
  Esporta: lo spazio della spiegazione più lunga.
- Conferme: «tocca di nuovo» prende il posto di una riga che c'è già: il tasto (assegnazioni MIDI), la riga sotto il nome
  (Libreria), la spiegazione in cima (preset, con il nome del preset da eliminare in rosso).
- Libreria: il pallino del file in uso ha un posto fisso; la riga sotto il nome c'è sempre, con lo spazio della sua
  versione più lunga.
- Scene: i pedali accesi hanno sempre lo spazio di due righe, con il testo in basso.
- Effetti: `Hint` con `reserve` (Rotary, gate, Tremolo, Lite/Full del .pnam e A2-Lite/Full dell'Amp); suddivisioni del
  Tremolo sempre presenti, spente senza tempo; «HOLD» fermo, il «∞» compare alla sua sinistra.
- Finestre: livello d'ingresso con la misura del passo più lungo e il pulsante sempre presente (spento durante l'ascolto);
  TONE3000 con la barra sempre presente e lo stato al posto della spiegazione (due righe).
- Meter: una riga.

**Lasciati così** (cambiano per una scelta di chi usa l'app, non per un valore): la barra di navigazione in basso (la voce
scelta si allarga con il nome); la spiegazione che compare scegliendo «Tutte le scene»; pannelli che si aprono (Editor,
MIDI learn, elenco dei dispositivi Bluetooth che cresce durante la ricerca) e contenuti che cambiano col modo scelto; i
dati del motore in Impostazioni che compaiono accendendolo; nome e informazioni di un modello appena caricato. I valori
al centro delle manopole e dei riquadri Classic restano centrati come in §7z26 (si ricentrano solo quando cambia il
numero di cifre).

**Verifica.** `StableText.kt`, `Theme.kt`, `Components.kt` (con `TunerController` e `InputLevel` veri) compilati con
Kotlin 2.0.21 contro le sagome di Compose: nessun errore. Gli altri dodici file toccati: errori con le sagome confrontati
tra prima e dopo, nessuno nuovo oltre ai simboli dell'app che le sagome non hanno (aggiunte `TextButton`, `AlertDialog`,
`LinearProgressIndicator`). `check_strings.py` (971 testi, 0 errori) e `check_params.py` ok. **Non compilato con
Android/Compose vero e non provato sul telefono.**

**Da provare.** Performance: cambiare modalità col piede, i chip non si muovono. Scene: cambiare scena col MIDI dalla
striscia. Studio: Rec e Stop con una base caricata (meter, anello A-B e manopole fermi); finestra del video con −/+ della
sincronia. Libreria: toccare più file di seguito. Una ✕ da confermare nei preset, nelle assegnazioni MIDI e nella
Libreria. Rotary con il tasto MIDI della velocità.

## 7z29. Solo le skin Classic M e Classic F (7/12)

**Richiesta.** Togliere dalla scelta le skin chiara e scura (Minimal e Notte) ma lasciarle per ora nel codice: restano
Classic M e Classic F.

**Fatto.**
- *Skin.* `Skin.offered`: Minimal e Notte hanno `offered = false` e `Skin.choices` (solo quelle offerte) riempie
  Impostazioni › Aspetto, che mostra Classic M e Classic F. Il resto delle due skin (token, font Inter e Barlow, schema
  Material chiaro) non cambia: per riaverle basta togliere `offered = false`. L'ordine dell'enum resta quello (l'indice
  è quello salvato nelle impostazioni e nel backup). `Skin.fromId`: l'indice di una skin non offerta, o uno sconosciuto,
  dà Classic M (prima uno sconosciuto dava Notte). All'avvio basta `Skin.fromId(prefs.getInt("skin", …))`: il ramo del
  vecchio booleano `skin_night` (Minimal o Notte) non serve più. Chi usava Minimal o Notte parte con Classic M; il valore
  salvato non si riscrive, così rimettendo le due skin nella scelta ognuno ritroverebbe la sua. Un backup con Minimal o
  Notte si ripristina con Classic M.
- *Documenti.* README (skin, albero dei file).

**Verifica.** `SkinTest` nuovo (skin offerte; indici invariati; Minimal, Notte e indici sconosciuti → Classic M):
eseguito con JUnit 4.13.2 sull'enum `Skin` vero (copiato da `Theme.kt`) e sul `T` vero, con sagome di `Context`,
`@StringRes` e `R`: 3 test su 3. `check_strings.py` e `check_params.py` ok. **Non compilato con Android/Compose vero e
non provato sul telefono.**

**Da provare.** Impostazioni › Aspetto: solo Classic M e Classic F; su un telefono che usava Minimal o Notte l'app si
apre in Classic M, scelta in Aspetto.

## 7z30. Titoli «Palco»: Big Shoulders e Atkinson Hyperlegible Next in tutta l'app (7/12)

**Richiesta.** I titoli delle sezioni (Ingresso, Uscita, Canale chitarra, «Motore fermo»…) non sembravano titoli: erano
etichette in maiuscolo spaziato da 11 sp, opache al 55 %, più piccole del testo che introducono, e il font (Josefin Sans in
Classic M) non aiutava. Fra le tre proposte disegnate sul canvas «NAM A2 on Android · interfacce (Classic M)»
(A Pannello, B Studio, C Palco) è stata scelta la **C, su tutta l'app**. Classic M e Classic F devono restare diverse, con i
colori del tema: titoli nel giallo oro in Classic M, nel grigio alluminio in Classic F.

**Fatto.**
- *Font* (`Theme.kt`, `NeuFonts`), uguali in tutte le skin: Atkinson Hyperlegible Next per testi e valori (`sans`, lettere
  disegnate per non confondersi: si legge anche al buio); Big Shoulders variabile a tre corpi ottici, 14 per le etichette
  (`condensed`), 36 per sottotitoli e nomi (`heading`), 72 per i titoli di sezione e delle schede (`display`); Big Shoulders
  Stencil a 72 per i titoli delle pagine e dei dialoghi (`stencil`). Ogni peso è un'istanza del file variabile
  (`FontVariation`: `wght` e, per Big Shoulders, `opsz`). `scripts/fetch_fonts.sh` li scarica da google/fonts (la CI lo
  esegue già); lo stencil non blocca la build: senza, i titoli delle pagine usano Big Shoulders pieno. Josefin Sans e Jost
  non si scaricano più; Inter e Barlow Semi Condensed, rimasti senza uso, tolti dal repository (circa 2,2 MB in meno
  nell'APK). Minimal e Notte, se tornassero nella scelta, avrebbero la stessa tipografia.
- *Colori* (`NeuTokens`): `title` per titoli di pagina e di sezione, nome del suono e del preset, «Uscita» della Board: oro
  `#CAA24F` in Classic M, alluminio `#BCBFBD` (quello della targa) in Classic F; Minimal `#0B7D69` (il primario sul fondo
  chiaro non arriva a 4,5:1), Notte `#3EE0B9`. `tape`/`tapeInk`: nastro della riga di stato (crema in M, alluminio chiaro in
  F). Sulla targa metallica (`SkinPlate`) anche `title` prende l'inchiostro scuro della targa.
- *Componenti* (`Components.kt`): `NeuPageTitle` (stencil 40 sp, 32 in orizzontale), `DialogTitle` (lo stesso a 28 sp, su
  più righe: tutti i 26 dialoghi), `NeuSection` (25 sp, 6 dp d'aria sopra così il titolo sta attaccato a quello che
  introduce; `topGap = 0` se è in una riga con altro), `NeuCardTitle` (21 sp, nei riquadri), `NeuSubTitle` (16 sp,
  crema secondario), `NeuName` (nome del suono, del preset, della scena: Big Shoulders con le minuscole del nome),
  `NeuTileName` (nomi dei pedali e delle schede Pre/Amp/Post: stessa altezza di riga di prima, i riquadri non cambiano
  misura), `NeuMeta` (righe informative come «Preset 1 di 3»: testo normale 13 sp, non più etichette), `NeuStatus` (stato
  del motore su una striscia di nastro, con la spia: spenta e «MOTORE FERMO», accesa con frequenza, buffer, latenza e
  modo). Titoli di pagina, sezione, scheda e sottosezione hanno la semantica di intestazione (TalkBack li elenca). I titoli
  vanno a capo invece di troncarsi; quelli che cambiano (nome della sessione, esportazione, tap tempo) restano su una riga.
  `NeuLabel` resta solo per manopole, meter, CPU, ON/OFF: Big Shoulders 13,5 sp, opacità 82 % (era 11 sp al 55 %).
  Pulsanti in grassetto; voce di navigazione scelta e tasto Live/Setup in Big Shoulders (`navLabelFits` misura con lo stesso
  stile).
- *Schermate.* Impostazioni: Ingresso, Uscita, Canale chitarra, Modalità, Frequenza di campionamento, Buffer di uscita,
  Aspetto come sezioni; Permesso audio, Livelli, Controller MIDI, Backup, Motore, Diagnosi come schede; Azione, Gesto,
  Effetto, Controllo, Comportamento, Assegnazioni, Pressione lunga, Altri dispositivi come sottotitoli. Board: nome del
  preset in Big Shoulders nel colore del tema con «Preset 1 di 3» sopra, schede, sezione e Setup, nomi dei riquadri e dei
  pedali di Riordina, collegamento dei NAM. Effetti: il nome dell'effetto in stencil su una riga sua, sotto Preset a sinistra
  e interruttore a destra (prima il nome si troncava accanto a loro); Suddivisione, Intervallo dello shimmer, Avanzate del
  Pad come sezioni; Curva, «In Auto la manopola Velocità regola», Dimensione del .pnam come sottotitoli. Amp, Studio (nome
  della sessione, compensazione, video, esportazione e i loro dialoghi), YouTube, Accordatore (titolo di pagina,
  Indicatore, Diagnosi), Live (Scegli il suono, nome del suono, scene), Performance, Libreria, TONE3000, scene, .pnam.

**Verifica.** Tutti i sorgenti Kotlin compilati con Kotlin 2.0.21 senza Android e Compose, prima e dopo: gli errori nuovi
sono solo simboli di Compose/Android che mancano (nessun nome sbagliato dei componenti nuovi, nessun parametro inesistente,
nessun errore di sintassi). `NeuFonts` compilato da solo contro sagome di `Font`, `FontFamily`, `FontVariation` e
`FontWeight` con le firme di Compose: nessun errore. `check_strings.py` (985 testi, 0 errori) e `check_params.py` ok. I file
dei font non sono stati scaricati qui (rete chiusa): nomi e assi controllati sulle pagine di Google Fonts e dei pacchetti
Homebrew. **Non compilato con Android/Compose vero e non provato sul telefono.**

**Da provare.** Classic M e Classic F in verticale e in orizzontale: Impostazioni (titoli oro/alluminio, «MOTORE FERMO» su
nastro), una pagina effetto (titolo sopra Preset e interruttore), Board (riquadri della stessa misura di prima), Live (nome
del suono su due righe), un dialogo (titolo stencil), Libreria. Che la CI scarichi i tre font (riga «Font scaricati»).

**Resta da aggiornare.** Tutorial (`docs/tutorial`) e tavole di `docs/design` mostrano ancora i font vecchi.


## 7z31. Split: due lati con effetti indipendenti e un mixer — il motore (10/12)

**Richiesta.** Nata da una domanda di supporto («NAM 1 e NAM 2 in parallelo come arrivano alle uscite? Riverbero e delay
sono stereo su L e R?»): oggi dopo gli ampli il segnale è mono e diventa stereo solo dal primo effetto stereo. Si vuole uno
**split** che divida il segnale in due **lati indipendenti** (sinistro e destro), ognuno con i suoi effetti, e un **mixer**
finale con livello, pan e mono/stereo per lato. Lo split di serie sta subito prima degli ampli (NAM 1 a sinistra, NAM 2 a
destra) ma si sposta in qualsiasi punto; gli effetti possono stare anche dopo il mixer, comuni ai due lati. Nessun lato segue
l'altro (si può solo copiare un effetto sull'altro esemplare); ogni effetto esiste due volte e ogni esemplare risponde alle
sue assegnazioni MIDI. Chorus e Pad (Auto/Moment/Latch) non cambiano. Piano e anteprima delle schermate: canvas «Split A/B:
anteprima delle schermate», lavagna «Split dopo i NAM: due catene post e un mixer».

**Fatto (motore).**
- *Fila* (`EffectChain::Topology`): 34 blocchi (i 18 di prima + 16 secondi esemplari, `kBlk2Base`…, nell'ordine di
  `kFxKinds`: tutti gli effetti, non i due NAM) e 3 segnaposti, sempre in quest'ordine: 40 split, 41 inizio del lato
  destro, 42 mixer (37 voci). Sezioni: comune prima dello split, lato sinistro, lato destro, comune dopo il mixer. Split
  acceso: il lato destro riceve una copia di ciò che entra nello split, il mixer somma i due lati. Split spento: suona tutto
  tranne il lato destro, in fila, come prima. La fila passa al motore con un triplo buffer (l'indice di permutazione in 64
  bit non bastava oltre 20 blocchi) e viene adottata a metà della dissolvenza di 5 ms che c'era già: niente click, nessuna
  allocazione nel thread audio. `nativeSetChainOrder` (18 blocchi) resta: diventa la fila con lo split spento.
- *Secondi esemplari*: 154 parametri da `kFx2Base` = 202, nell'ordine dei primi (`isFxParam`: restano unici ingresso, master,
  ampli NAM con IR e controlli, collegamento dei NAM e mixer). Default come il primo esemplare ma spenti (il Gate 1 è acceso
  di serie, il 2 no). Ogni esemplare ha DSP e stato suoi (`FxSet`): code, hold del Delay (`Stat.DELAY_HOLD2`), Pad
  (`PAD_LAYERS2`, `PAD_FLAGS2`), IR del pedale 2 (slot 3), pedale NAM 2 (istanza 3, controlli nel suo blocco di parametri).
- *Mixer* (`SPLIT_LEVEL_L`…`SPLIT_PAN_R`): per lato livello (dB, ≤ −40 = silenzio), Stereo/Mono, Pan a bilanciamento (il
  canale verso cui si va resta a 0 dB, l'altro scende con cos(|pan|·π/2): −3 dB a metà corsa, zero in fondo). Di serie
  sinistro tutto a L, destro tutto a R, stereo, 0 dB. Coefficienti con rampa a ogni blocco.
- *NAM*: serie e parallelo solo se i due NAM sono vicini nella stessa sezione; uno per lato = due ampli separati.
- *JNI*: `nativeSetChainTopology`, `nativePadCommandAt`, `nativeSetPadOnBoardAt`, `nativeSetDelayHoldAt`,
  `nativeLoadPedalAt`, `nativeClearPedalAt`, `nativePedalInfoAt`, `nativeSetPedalSizeAt`. Render (re-amp): la fila, i due
  pedali NAM e le 4 IR.
- *Kotlin (contratto)*: `Param` (`SPLIT_*`, `FX2_BASE`, `FX_COUNT`, `COUNT` 356, `isFxParam`, `FX_IDS`, `fx2`/`fx`/`fx1`,
  `DEFAULTS` generati), `Block` (`FX_KINDS`, `B2_BASE`, `ALL`, `MARK_*`, `TOPO_SIZE`, `kindOf`/`instOf`/`secondOf`), `Stat`,
  `ParamNames` (i secondi esemplari si chiamano come il primo con «_2»: il backup resta per nome).

**Prove.** `dsp_tests`: fila (2000 file casuali valide, segnaposti scambiati o mancanti, doppioni e lunghezza sbagliata
rifiutati) e 7 casi dello split: due lati uguali col mixer di serie = identico bit per bit a senza split; guadagni del mixer;
EQ 2 solo a destra e lato destro muto a split spento; NAM uno per lato e in serie nello stesso lato; due Delay indipendenti;
hold del Delay 2 separato; split acceso e spento mentre si suona senza click né allocazioni. Tutti i test host verdi, anche
con AddressSanitizer/UBSan. `check_params.py` controlla anche regola dei parametri globali, interruttori spenti, blocchi 2 e
segnaposti; i 356 default Kotlin coincidono con quelli C++.

**Fatto (interfaccia, 11/12).**
- *Fila nell'app* (`rig/Topology.kt`, pura, con `TopologyTest`): validità come in C++, sezioni, riordino dei soli blocchi
  mostrati (gli altri restano fermi), spostamento dei segnaposti, flag mono/stereo per voce come nel motore. Salvata in
  `chain_topo` e `split_on` (anche nel backup); `chain_order` resta l'ordine dei 18 blocchi di prima e, se non coincide con la
  fila (backup di prima ripristinato), vale lui. `MainActivity.chainOrder` = i 18 blocchi in ordine di fila: Easy, preset di
  prima e il resto dell'app continuano a ragionare con quelli.
- *Prima accensione dello split* (`Topology.switchedOn`, segnaposti mai disposti): split subito prima del primo NAM, l'altro
  NAM a destra insieme ai secondi esemplari non usati, il resto com'era (prima del NAM = comune, dopo = sinistra). Lato destro
  senza copie: si aggiungono con i Secondi pedali o con «Copia su…». Le volte dopo l'interruttore non sposta niente.
- *Setup*: interruttore Split; nella griglia anche i segnaposti SPLIT, DESTRA, MIX, che si trascinano come i pedali (spostamento
  rifiutato se l'ordine dei segnaposti si rompe); a split spento la catena in fila senza il lato destro. «Secondi pedali»: un
  tocco mette sulla Board il secondo esemplare (in fondo al lato destro con lo split acceso, subito dopo il primo esemplare
  altrimenti); toccato nella griglia si toglie come gli altri.
- *Board*: split spento = schede Pre/Amp/Post di prima; acceso = Prima, Sinistra, Destra, Mix. La scheda Mix ha i due lati del
  mixer (Livello con «Muto» a −40, Pan S/Centro/D, Stereo/Mono), poi i pedali dopo il mixer e l'uscita. Un pedale si
  trascina dentro la sua scheda.
- *Pagine degli effetti del secondo esemplare*: le stesse pagine con un host che gira gli id dei parametri al secondo
  esemplare (`ui/InstanceHost`: `Param.fx2`, IR e pedale NAM negli slot 3 e 4, FREEZE e hold del secondo esemplare, statistiche
  `PAD_LAYERS2`/`PAD_FLAGS2`/`DELAY_HOLD2`). Titolo con «2». «Copia su …» (anche dal primo, se il secondo è sulla Board):
  impostazioni senza interruttore né MIDI, più il file per IR e pedale NAM (i controlli del pedale entrano dopo il caricamento).
  Preset degli effetti in comune ai due esemplari.
- *Pad 2*: il suo FREEZE (`PadLogic` con `nativePadCommandAt`), sulla Board ascolta come il primo. *Delay 2*: tap e HOLD suoi
  (stesso tasto Auto; i valori di preset e scene entrano subito, senza l'attesa del primo).
- *MIDI e Performance*: accensione dei secondi pedali come per gli altri blocchi; FREEZE, svuota e togli strato del Pad, hold e
  tap del Delay, Leslie veloce: nell'assegnazione si sceglie l'esemplare (bersaglio = blocco del secondo esemplare; le
  assegnazioni di prima, senza bersaglio, restano al primo).
- *CI*: nella build a mano c'è anche «kotlin» (solo compilazione Kotlin e test della logica, in 3 minuti, senza APK né AAB):
  serve a lavorare su develop con commit [skip ci].

**Setup a rami (11/12).** Anteprima nel canvas «Split A/B: anteprima delle schermate», riga «Setup a rami».
- Split acceso: la parte comune prima dello split in griglia, poi SPLIT, da cui partono due rami L e R che scendono
  affiancati (pedali in colonna uniti dalla linea dorata) fino al MIX (con accanto livello e pan dei due lati), poi la parte
  comune dopo il MIX. Nei rami il numero in cima al pedale diventa L o R; prima dello split e dopo il MIX restano i numeri,
  di seguito. SPLIT e MIX stanno fermi e il segnaposto DESTRA non c'è più: il punto di divisione si sposta spostando i pedali
  fra la parte comune e i rami. Una zona vuota mostra «Trascina qui un pedale».
- Split spento: la stessa grafica con la catena divisa in Pre, Amp e Post (come le schede della Board, secondo i NAM); il
  lato destro, che non suona, è elencato a parte in un riquadro tratteggiato.
- Trascinamento: il pedale va nella zona e nella posizione del riquadro più vicino al dito (in griglia davanti o dopo, nei
  rami sopra o sotto). Vicino al bordo alto o basso della pagina (80 dp) la pagina scorre da sola, fino a 1100 dp/s col dito
  sul bordo: dall'ultimo al primo posto basta un gesto. La posizione del dito si ricava dal riquadro di partenza com'è
  dopo lo scorrimento (misure senza ritaglio), così resta giusta anche quando quel riquadro esce dallo schermo.
- Logica pura in `rig/SetupAreas.kt` (zone, scritte, spostamento), provata da `SetupAreasTest`; la pagina in
  `ui/ChainSetup.kt`.

**Ancora da fare.** Pedale d'espressione sui controlli dei secondi esemplari; barra FREEZE della modalità Live per il Pad 2;
preset di serie («Doppio ampli L/R», «Stereo largo», «Pad nel Leslie + lead»); EFFETTI e README.

## 7z32. Pad: SUSTAIN al posto di FREEZE e «Solo pad» (11/12)

**Richiesta.** La scritta FREEZE diventa SUSTAIN, per non usare il nome di un marchio. Nel Pad uno switch che, a Pad acceso,
non fa più passare quello che si suona da quel lato: con lo split, sul lato del Pad resta solo il pad mentre sull'altro si
suona (es. accordo tenuto su L con Rotary e Shimmer, assolo su R). Tolte anche le descrizioni aggiunte per lo split (sotto
l'interruttore Split, nel Setup a rami, nei Secondi pedali, nella scheda Mix e nelle zone vuote).

**Fatto.**
- *SUSTAIN*: pulsante della pagina e barra della modalità Live, azione MIDI «PAD sustain», Performance, spiegazioni, preset di
  serie «Sustain classico · Latch», Read Me (tolto anche il nome del pedale a cui il Pad si ispira). I nomi interni
  (`PAD_FREEZE`, `padfreeze` nelle assegnazioni salvate) non cambiano.
- *Solo pad* (`kPadSolo` 356, il Pad 2 `kPadSolo2` 357): parametri **in coda**, dopo il blocco dei secondi esemplari, per non
  spostare gli id già salvati (preset, scene, impostazioni); `kFxExtra` in Params.h e `Param.FX_EXTRA` in Kotlin dicono qual è
  il secondo esemplare (l'id subito dopo). Nel motore: con lo split acceso, il Pad in un ramo (L o R) e il modo Latch o Moment,
  a Pad acceso il pulito del Pad va a zero (la stessa rampa di 20 ms del Dry): passa solo il pad; a Pad spento il suonato passa.
  Con lo split spento, con il Pad nella parte comune o in Auto lo switch non conta.
- *Auto e Solo pad si escludono*: in Auto lo switch è spento e fermo; scegliendo Auto si spegne. Lo switch si vede solo con lo
  split acceso e il Pad in un ramo.
- Prove: `dsp_tests` [Solo pad] (Latch e Moment tagliano, Auto no, Pad spento passa, split spento e parte comune non contano,
  Pad 2 nel ramo R); `check_params.py` controlla anche i parametri in coda; backup per nome (`PAD_SOLO`, `PAD_SOLO_2`).

## 7z33. Split: i pedali portano la lettera del ramo, e l'elenco dei pedali da aggiungere propone la controparte (11/12)

- **Nomi.** Con lo split acceso un effetto che sta in un ramo si chiama «Reverb L» o «Reverb R», qualunque sia il suo esemplare: il nome segue il ramo, non l'esemplare. Fuori dai rami il primo esemplare resta «Reverb» e il secondo «Reverb 2»; a split spento niente lettere. Solo gli effetti: i NAM non cambiano. Un solo punto decide (`Blocks.suffix` / `Blocks.shownName`), usato da Setup, Board, pagine degli effetti, MIDI e Performance.
- **Pedali da aggiungere** (`Blocks.counterparts`). Per ogni effetto presente in un solo esemplare si offre l'altro, nel ramo opposto: Riverbero nel ramo L → «+ Reverb R» (in fondo al ramo R); Pad nel ramo R → «+ Pad L». Se quello presente non sta in un ramo, il secondo va a destra e il primo a sinistra; se non c'è nessuno dei due, si offre il secondo a destra; con tutti e due presenti, niente. A split spento si offrono solo i secondi esemplari mancanti, dopo il primo.
- **Live.** Un pedale in un ramo porta la sua lettera L o R nell'angolo; aggiungere e spostare i pedali di un ramo resta solo del Setup.
- **Mixer.** Il doppio tocco sul pan del mixer gira: lato di partenza → centro → lato opposto → lato di partenza (da un valore qualsiasi, al centro).
- **Testi.** In italiano Pre, Left, Right e Mix al posto di Prima, Sinistra, Destra.

## 7z34. Basi da YouTube nel motore del Player, solo copia pubblica (11/12)

**Richiesta.** Suonare sulle basi della band che sono su YouTube e di cui non ci sono più i file, con il cantante cambiato: serve
abbassare la tonalità, quindi l'audio del video deve passare dal Player come un brano importato (§5), non dal lettore incorporato (§5b). **Il lettore incorporato (WebView, `YouTubeController`, pagina «YouTube», 22 testi) è stato tolto**: resta un solo percorso.

**Perché solo qui.** Il regolamento di YouTube non consente di scaricarne i contenuti (§5b) e Google Play non ammette app che
lo facilitino: la funzione non va nella versione dello store. Questa copia (repo pubblica) non è mai stata sullo store.

**Come funziona.**
- `YouTubeAudio` (`playalong/`): **NewPipeExtractor v0.27.1** ricava dal link l'elenco degli stream audio; `YouTubeAudioPick.best` sceglie
  solo file progressivi (niente manifest HLS/DASH), la traccia originale, **M4A (AAC) prima di WebM (Opus)** (ogni telefono lo decodifica),
  poi il bitrate più alto. Lo scarico è **a pezzi da 1 MiB** con il parametro `range=` nell'indirizzo (come NewPipe: YouTube rallenta gli
  scarichi in un colpo solo); se il primo pezzo fallisce si riprova con l'intestazione `Range`. Si scrive in `.part` e si rinomina alla fine.
  Il downloader richiesto dalla libreria è su `HttpURLConnection` (nessuna dipendenza in più).
- Poi il file è un file qualsiasi: `PlayerController.openYouTube` lo passa alla stessa decodifica di «Apri brano» (`loadFrom`, il vecchio
  corpo di `open` spostato in una funzione). Tonalità ±12 st + cent, velocità, onda, loop A-B, mix e registrazione della base: invariati.
- **Copia in memoria: la sceglie l'utente a ogni apertura** (casella «Salva una copia nell'app», acceso all'inizio). Salvata: `files/youtube/<id>.m4a`
  + `<id>.title` (si riapre offline e se il video sparisce; elenco nella stessa finestra con «Elimina»). Non salvata: `cache/youtube/`, solo
  l'ultimo. Una base già salvata o in cache non usa la rete. Il brano aperto si ricorda come gli altri (`pl_uri`, `pl_name` per il titolo).
- Gli ID si usano come nome di file solo se sono 11 caratteri `[A-Za-z0-9_-]` (`isSafeId`).

**Licenza.** NewPipeExtractor è GPLv3: la copia pubblica passa da MIT a **GPLv3** (`LICENSE`; il vecchio testo resta in `LICENSE.MIT`, la
release v0.2.0 resta MIT). Dipendenze compatibili (MIT, Apache, MPL 2.0, BSD). Il codice YouTube sta solo in `YouTubeAudio*.kt`, nella
finestra del link e nelle poche righe di `PlayerController` (`openYouTube`): **non va riportato nella versione dello store**.
Per aggiornare la copia pubblica dalla repo privata (metodo di PUBBLICA.md) questi file e la `LICENSE` vanno tenuti.

**Build.** JitPack in `settings.gradle.kts` (solo il gruppo `com.github.TeamNewPipe*`), `desugar_jdk_libs` per le API di Java 17, regole R8 del
progetto NewPipe in `proguard-rules.pro` (Rhino, javax.script, protobuf).

**Fragilità.** YouTube cambia spesso (PO token, SABR): nelle uscite recenti la libreria ha dovuto cambiare client più volte. Se compare
«Non riesco a ottenere l'audio…», si alza `newpipeExtractor` in `gradle/libs.versions.toml` all'ultima versione. Un errore dice la causa
(video privato/con limite d'età/bloccato, richiesta di verifica, rete, estrattore).

**Verifica.** `YouTubeAudioPickTest` (scelta dello stream, `clen`, intervalli, ID); `check_strings.py` ok (13 testi nuovi, en/it).
**Non compilato e non provato**: la sessione non raggiunge JitPack né ha l'SDK Android; la CI pubblica compila Kotlin e fa girare i test.
**Da provare sul telefono:** un video della band (scarico, tonalità −2/−3 st, loop), «Salva copia» sì/no e riapertura offline, il titolo dopo il
riavvio, un video con limite d'età (messaggio), la registrazione di una base da YouTube, il rapporto fra tempo dello scarico e lunghezza.

## 7z35. Video muto con le basi da YouTube (12/12)

**Richiesta.** Vedere il video mantenendo tonalità e velocità del motore (§7z34). Il lettore incorporato (WebView) non si può usare per questo: il suo suono non passa dal motore e non si può metterlo a tempo con precisione; quindi niente WebView.

**Come.** Con la casella «Scarica anche il video», `YouTubeAudio.fetch` scarica, oltre all'audio, uno **stream video senza audio** (`YouTubeAudioPick.bestVideo`: solo file progressivi, MP4 prima di WebM, la risoluzione più alta fino a 360p, altrimenti la più bassa), in `<id>_v.mp4` accanto a `<id>.m4a` (salvato o in cache come l'audio). Se il video non si scarica l'audio resta valido e si avvisa. `PlayerController.videoFile` lo espone; è ricordato fra un avvio e l'altro (`pl_video`).

**Segue il motore, non il contrario.** `VideoFollower` (MediaPlayer + TextureView, volume 0) riceve ogni 100 ms posizione, stato e velocità del motore (`YouTubeVideoView`): parte dalla posizione del motore, usa la stessa velocità (`PlaybackParams`), si riallinea con `seekTo(SEEK_CLOSEST)` se la differenza supera 0,25 s (al massimo ogni 0,8 s), si ferma in pausa e in attesa di dati. Salti, loop A-B e cambi di velocità sono quindi seguiti da soli; la tonalità non tocca le immagini. La forma della vista segue le dimensioni del video.

**Limiti noti.** Il sincronismo è al decimo di secondo (non al fotogramma) e non compensa la latenza di uscita audio (~100 ms con lo stretcher attivo): se serve, un ritocco fisso va in `VideoFollower.sync`. Lo scarico richiede più tempo e spazio (~5 MB/min contro ~1 MB/min dell'audio). Le immagini si mostrano solo nella pagina Player (non nella registrazione video).

**Verifica.** `YouTubeVideoPickTest` (4 casi) e `check_strings.py` ok. **Non compilato né provato** (nessun commit: da fare su richiesta). Da provare: scarico con video, sincronismo a velocità 70 %/100 %/130 %, salto e loop A-B, pausa/ripresa, rotazione, riapertura salvata offline con e senza video.

## 7z36. Forma d'onda del Player più leggibile e maneggevole (12/12)

**Problema.** Alta 80–96 dp; con lo zoom la finestra era sempre centrata sulla testina e il trascinamento spostava la testina: sotto il dito il punto cambiava di continuo, quindi scegliere un istante preciso era macchinoso. Lo zoom era solo il pizzico, sempre attorno alla testina.

**Cosa cambia** (`PlayerScreen.kt`: `WaveformPanel`, `WaveformView`, `WaveformZoomBar`).
- **Più visibile:** altezza 170 dp in verticale e 130 in orizzontale (prima 96 e 80); scala automatica sul picco più alto del brano (guadagno fino a ×8), barre non ancora suonate più contrastate (0,6), righello dei tempi sotto (passo tondo ≥ 64 dp: 0,1 s … 20 min), bandierine «A» e «B» sui marker, maniglia sulla testina.
- **Finestra libera:** `window(total, pos, span, free)`. In «segui» la finestra è centrata sulla testina come prima; appena si tocca o si scorre una vista ingrandita diventa libera e resta dov'è. «Segui» la riporta. Se il brano suona e la testina esce a destra la vista gira pagina da sola (solo quando è la testina ad uscire, non se si scorre altrove).
- **Gesti:** tocco = vai lì (con la vista ferma); trascinamento = scorre la vista, a vista intera sposta la testina; si afferrano (28 dp) marker A, B e testina, il più vicino; **pressione lunga** = menu «Imposta A / Imposta B / Vai a *mm:ss*» nel punto; **pizzico** = zoom che tiene fermo l'istante sotto le dita (`zoomAround`), minimo 1 s (prima 2 s). Pulsanti −, +, Tutto, Segui sotto la forma d'onda (lo zoom dei pulsanti resta attorno alla testina).
- **Ritocco:** A‹ A› B‹ B› spostano i marker di 50 ms (`PlayerController.nudgeA/nudgeB`).

**Verifica.** `WaveformViewMathTest` (finestra libera e centrata, zoom sul punto, minimo 1 s, passo del righello); `check_strings.py` ok (5 testi nuovi, 1 cambiato). **Non compilato né provato** (nessun commit). Da provare: pizzico e scorrimento sul telefono (conflitti fra trascinamento e scorrimento della pagina, che è in una colonna con scroll verticale), il menu a pressione lunga (posizione), righello con testi lunghi, A/B a 1 s di zoom con picchi da 10 ms (barre a blocchi), prestazioni del disegno a 30 Hz.


## 7z37. Player ispirato ad Anytune: tempo e tonalità automatici, schede Tempo / Tonalità / Loop, onda leggibile sui brani forti (14/12)

**Richiesta.** Dagli screenshot di Anytune: stessa vista della forma d'onda ma con la scala calcolata prima (minimo e massimo): sui brani forti era una striscia piatta che sembrava tagliata sopra e sotto. Poi BPM automatico e velocità in BPM, tonalità automatica e intonazione, loop, zoom anche con due tasti. «Non copiare Anytune: ispirarsi e migliorare». Scelte concordate (14/12): tutte e due le copie (pubblica `main`, privata `develop`), schede Tempo / Tonalità / Loop al posto delle manopole del Player, tutti gli extra proposti (accordatura del brano, loop a battute, allenamento progressivo, loop salvati).

**Perché l'onda era piatta.** Ogni barra (3 dp, circa 3,5 s di brano a vista intera) mostrava il picco più alto del suo tratto, scalato sul picco più alto del brano e poi con una radice quadrata: su un brano limitato a −0,3 dBFS ogni barra valeva quasi 1, quindi un blocco pieno.

**Forma d'onda** (`AudioDecoder`: `WaveformBuilder`, `Waveform`, `WaveLevels`; `PlayerScreen.WaveformView`).
- Per ogni blocco di 10 ms: picco e valore efficace (energia media dei due canali).
- Scala calcolata prima sul brano intero (`WaveLevels.of`, istogramma da −100 a 0 dB a mezzo dB): `hi` = 95° percentile del valore efficace (le parti forti) va al 75 % dell'altezza; `lo` = 5° percentile − 6 dB, fra 24 e 48 dB sotto `hi`, va a zero. Ricalcolata a ogni istantanea della decodifica.
- Una colonna per dp. Da lontano solo il valore efficace (si vedono intro, strofe, ritornelli, pause); i picchi, più chiari, solo da vicino, quando una colonna copre al massimo 40 ms: da lontano un brano limitato ha i picchi tutti uguali e tornerebbe a sembrare tagliato.
- Con il tempo trovato: linee dei battiti (se distano almeno 7 dp) e delle battute (una ogni 1, 2, 4… battute, ad almeno 22 dp; numerate da 26 dp); i loop salvati come un filo sotto l'onda.
- Sotto l'onda: tempo trascorso e tempo che manca (20 sp) e «Battuta 12 · 3»; nella riga di stato della pagina il tempo non si ripete quando c'è solo la base. Zoom: pulsanti −, +, Tutto, Segui (§7z36) e pizzico. La pressione lunga offre anche «Battuta da qui».

**Analisi del brano** (`cpp/player/TrackAnalyzer`, C++, test `analyzer_tests`). Riceve lo stesso PCM della decodifica (`nativeAnalyzerAppend`, con una copia del blocco), lo porta a mono a ~11 kHz (filtro triangolare e decimazione intera) e calcola:
- *attacchi*: flusso spettrale positivo su log(1 + 1000·|X|), finestra 512 (46 ms), passo 128 (11,6 ms), confronto con lo spettro di due passi prima preso col massimo su 3 bin (il vibrato non conta); anche solo sotto i 150 Hz (cassa);
- *tempo*: autocorrelazione dell'inviluppo (tolta la media lenta di ±0,5 s) fra 40 e 240 BPM, pesata con una log-normale attorno a 120 BPM (1 ottava), parabola sul picco;
- *battiti*: programmazione dinamica di Ellis (2007), rigidità 100, punteggio locale lisciato a un trentaduesimo del periodo; via i battiti deboli all'inizio e alla fine; posizione fine con una parabola. Tempo finale = media degli intervalli entro ±12 % dalla mediana (regge un brano dal vivo che rallenta o accelera);
- *metà o doppio* (`metricalFactor`): cassa su 1 e 3 e rullante su 2 e 4 spingono l'autocorrelazione verso la metà. Raddoppia se il tempo è sotto 80 e a metà fra due battiti c'è un colpo forte almeno il 18 % di quelli sui battiti; sotto 100 se almeno il 40 % e i battiti sono tutti uguali (≥ 0,8); altrimenti se almeno il 70 %; mai oltre 200. Dimezza se un battito sì e uno no è sotto il 22 % (sono ottavi) e il tempo è almeno 120. Soglie misurate sui casi del test (72–175 BPM, rullante piano e forte);
- *battere*: per 4/4 e 3/4, la fase con più cassa (peso 0,6) e più cambio d'accordo (1 − coseno fra il cromagramma prima e dopo il battito);
- *accordatura*: ogni picco dello spettro (finestra 4096 = 0,37 s, passo 1024, parabola sui logaritmi) fra 150 e 2500 Hz dà il suo scarto dal semitono più vicino del La 440, in un istogramma circolare da 1 cent pesato con la radice dell'ampiezza; moda dopo una lisciatura di 3 cent, poi media entro ±8 cent (le armoniche 5 e 7, a −14 e −31 cent, restano fuori). Fiducia = parte del peso entro ±12 cent;
- *tonalità*: cromagramma fine del brano (10 cent per classe) riportato sulla griglia dell'accordatura, più metà di quello dei bassi (sotto 250 Hz); correlazione con i profili di Krumhansl–Kessler e di Temperley (media delle due); seconda ipotesi e fiducia.
- Costo: 0,35 s per 5 minuti sul PC di prova (0,1 % del tempo reale); memoria di lavoro ~2 MB, liberata alla fine. `finish` gira su `Dispatchers.Default` a decodifica finita; un brano nuovo azzera l'analisi in corso (`nativeAnalyzerBegin`), chiudere il brano la annulla (`nativeAnalyzerCancel`).
- Il risultato arriva a Kotlin come un array (`AnalysisIndex` ↔ `AnalysisField`, controllati da `check_params.py`) seguito dai battiti.

**Schede** (`PlayerScreen.PracticePanel`, nella pagina Studio al posto del pannello del loop e delle 4 manopole). Ogni scheda mostra il suo valore: «131 BPM», «Am», «A–B» (verde col loop acceso).
- *Tempo*: − / + di 1 BPM sul tempo che si sente (tenuti premuti ripetono), cursore 50–150 %, Originale, «Brano: 130,8 BPM»; correzioni ×½ / 1× / 2×, 3 o 4 battiti per battuta, «Battuta da qui». Senza tempo trovato: velocità in %. La velocità ha ora 4 decimali (1 BPM su 131 = 0,76 %).
- *Tonalità*: ♭/♯ di un semitono con il simbolo d'accordo (Am, F♯m) e il nome per esteso nella lingua dell'app (La minore → Sol minore); ♭/♯ di un cent con «Senti La = 440,0 Hz»; «Brano accordato +13 ct (La = 443,3 Hz)» e **Porta a 440** (intonazione = scarto cambiato di segno); «Incerta: Am o C» sotto 0,35 di fiducia.
- *Loop*: A, ✕, B, acceso/spento; durata in battute o in secondi; lunghezza 1/2/4/8/16 battute dalla battuta di A; ‹‹ ÷2 ×2 ›› (sulla griglia se A e B stanno su battiti, altrimenti in secondi); A‹ A› B‹ B› (±50 ms, senza aggancio); Vai ad A; «Aggancia A e B ai battiti» (entro un terzo di battito, anche trascinando i marker); pre-roll 0/1/2/4 s o 1 battuta (2 s senza tempo); loop salvati; allenamento progressivo.
- Volume della base: cursore sotto le schede.

**Memoria per brano e loop salvati** (`SongPrefs`). Chiave = nome del file (minuscolo) + durata al secondo (`pl_song_<hash>`): lo stesso brano aperto da un'altra cartella si ritrova. Dentro: semitoni, cent, velocità, ×½/×2, battiti per battuta, battere scelto, fino a 24 loop con nome (proposto «Battute 9–12» o «Loop N»). Tonalità e velocità tornano nel motore prima che il brano suoni (all'inizio della decodifica). Salvataggio raggruppato (400 ms).

**Allenamento progressivo** (`SpeedTrainer`). Da 50/60/70/75/80/90 % fino a 80/90/100/105/110/120 %, +1/2/5/10 % ogni 1–4 giri del loop. I giri li conta il motore (`kPsLoopCount`, a ogni ritorno da B ad A; con lo stretcher sulla lettura, ~0,1 s prima dell'ascolto). «Avvia» accende il loop, torna ad A col pre-roll e suona. Si ferma toccando la velocità, spegnendo o cancellando il loop o cambiando brano; la sua velocità non diventa quella ricordata per il brano.

**Verifica.** `analyzer_tests`, tutti superati (anche con ASan/UBSan): clic a 131 BPM (131,00, battiti entro 5 ms); gruppi sintetici Sol magg. 128 BPM, La min. 96 BPM +20 cent a 48 kHz, Mi magg. 150 BPM −12 cent a 22 kHz, Fa min. 110 BPM a 432 Hz: BPM entro 0,01, battiti entro 6,2 ms, battere giusto, tonalità giusta, accordatura entro 1 cent; metà/doppio a 72, 96, 131, 150 e 175 BPM, anche col rullante forte; tempo da 118 a 126 BPM (battiti entro 5 ms); rumore e silenzio. `player_tests`: giri del loop contati (4 in 6 s; 3 a velocità 0,8). JUnit: `PracticeTest` (8) e `WaveformViewMathTest` (+3). **Kotlin compilato in locale** (kotlinc 2.4.10 col plugin Compose, contro android.jar 37 e le AAR di Compose 1.12.1, senza Gradle): app e test compilano; dei 289 test JUnit falliscono solo i 3 di `ModelDownloadTest`, che falliscono uguali sul codice di prima in questo ambiente. `check_params.py` e `check_strings.py` ok. **Mai provato sul telefono; nessun commit, nessun APK.**

**Da provare sul telefono.** Brani veri: BPM (rock, ballata, prova dal vivo che deriva), metà/doppio, battere; tonalità di brani noti; accordatura di un brano a 432 Hz o di un vinile; onda di un brano masterizzato forte; tempo dell'analisi (atteso ~1 s per 5 minuti); schede in verticale e in orizzontale; ripetizione dei −/+; allenamento su un loop di 4 battute; loop salvati e tonalità ritrovati dopo il riavvio; una base da YouTube.

## 7z38. Loop della sessione registrata, giri registrati sul loop, overdub continuo — FATTO (14/12), da provare sul telefono

**Richiesta.** «È possibile mettere in loop anche la traccia suonata registrata?». Poi: un giro registrato diventa una take,
e il loop deve ripetersi senza interruzioni né altri pre-roll («4 battute che si ripetono all'infinito finché non
interrompo»); infine registrare in loop più tracce come con un sequencer tipo MPC, con l'overdub continuo delle stesse 4 (o
più) battute, e poter anche solo far girare lo stesso pezzo e suonarci sopra.

**Cosa fa.**
- **Loop della sessione.** Il loop A-B vale anche per la sessione registrata (base e take): stessa scheda Loop del Player
  (A, ✕, B, acceso/spento, 1–16 battute, sposta, ×2, ÷2, ritocchi, aggancio ai battiti, pre-roll, loop salvati nella
  sessione). I marker si trascinano sulla timeline delle tracce, che ha anche zoom − + Tutto Segui, la battuta e i tempi.
  Il pre-roll c'è solo alla partenza: fra un giro e l'altro mai. Tempo e Tonalità non ci sono: dopo la prima take sono
  quelli della registrazione.
- **Battute della sessione.** Per un giro registrato dal Player: i battiti del brano riportati alla velocità del giro. Per
  le altre sessioni con base: analisi della base registrata (una volta, salvata nella sessione).
- **Rec con il loop acceso**, nella scheda Loop: **Un giro** registra da A a B, poi il loop continua e dal giro dopo c'è
  anche la take; **Overdub continuo** registra un giro dopo l'altro finché si preme Stop, e ogni giro diventa uno strato
  che si sente dal giro dopo. I giri in cui non si suona (DI sotto −50 dBFS e chitarra sotto −40 dBFS) non si tengono.
  **Togli l'ultimo strato** funziona anche durante l'overdub. Con il loop acceso Rec aggiunge alla stessa sessione (è il
  looper); senza loop resta com'era: ogni Rec apre una sessione nuova.
- **Dal Player.** Loop di N battute sul brano, Rec: il primo giro registra base e chitarra; alla fine del giro la sessione
  prende il posto del Player esattamente dove si trova, con ~5 ms di dissolvenza incrociata fra due suoni uguali. La base
  del giro e la take continuano in loop senza pause, e con l'overdub continuo i giri seguenti si sommano.
- **Solo loop.** Senza Rec il loop (del brano o della sessione) gira all'infinito e si suona sopra.
- Fino a 24 tracce in una sessione (base e strati). Il video non riprende i giri del loop (si registra solo l'audio).

**Come.**
- `SessionPlayer`: salto da B ad A dentro il blocco, 10 ms di dissolvenza verso ciò che precede A (come il Player; taglio
  netto se A è all'inizio), lettura anticipata fino a B e poi da A. Orologio dei frame suonati e segno «testina su A» per il
  registratore. Tracce che crescono (file in scrittura: lunghezza dal file, solo pezzi scritti per intero, non fermano mai la
  testina), attive da un istante dell'orologio (lo strato suona dal giro dopo), limitate a un tratto del file (gli strati
  dell'overdub sono tratti dello stesso file). Un layout nuovo riusa le tracce uguali con i pezzi già caricati: niente pause
  cambiando le tracce mentre il loop suona.
- `Recorder`: giro del loop (dalla sessione o dal Player). Aspetta il segno su A, scrive anche i 1024 frame prima di A (per la
  dissolvenza), il giro e la coda di latenza della chitarra. Con l'overdub continuo il file è uno solo, con i confini dei giri
  (inizio nel file, orologio, picchi). Scarica sul file ogni 40 ms, così il giro registrato si può già leggere.
- `BackingPlayer`: posizione che si **sente** (anche con lo stretcher: dopo un salto è il punto d'arrivo al primo campione
  udibile, poi avanza della velocità) e segno quando si sente A.
- `AudioEngine`: alla fine del primo giro del Player la sessione parte dal blocco dopo con il loop [pre, pre + giro) e il
  Player sfuma. Dopo il passaggio i giri dell'overdub seguono i segni della sessione.
- App: `LoopControl` (la scheda Loop per il Player e per la sessione), `SessionLoop`, gli strati come take con `segStart`,
  `segLen` e `group` (file condivisi: si cancellano quando nessuna take li usa più).

**Verifiche.** `loop_tests` (Release e ASan/UBSan), nuovo:
- contenuto del loop esatto con la dissolvenza, nessuna pausa ai giri e segni al frame giusto;
- take che cresce attiva dal giro dopo, cambi di layout a sessione in corso senza pause;
- registratore sul giro della sessione e del Player (frame prima di A, coda, base esatta);
- passaggio dal Player alla sessione: la base del giro suona come il Player che continua, take allineata, nessun click;
- overdub continuo: ogni giro suona tutti gli strati dei giri prima, allineati, anche partendo dal Player;
- segni del Player a 48 e 44,1 kHz e a velocità 0,8.

Superati anche `rec_tests`, `player_tests` ed `engine_tests`. Kotlin compilato in locale, con 293 test JUnit (anche il
salvataggio di loop, strati e battute). Mai provato sul telefono.

**Da provare sul telefono.** Loop di 4 battute sul brano + Rec, un giro e overdub continuo; giunzione del loop con chitarra
che suona attraverso A; passaggio dal Player alla sessione (a velocità 1 e diversa, con tonalità cambiata); strati che si
aggiungono senza pause; «Togli l'ultimo strato» durante l'overdub; loop della sessione con marker trascinati; battute di una
sessione registrata prima di questa versione (analisi della base).

## 7z39. Metronomo — FATTO (14/12), da provare sul telefono

**Richiesta.** «Inseriamo anche un metronomo e ci siamo».

**Cosa fa.**
- **Metronomo** nella pagina del brano e della sessione, sotto le schede Tempo/Tonalità/Loop (o sotto il loop della
  sessione): acceso o spento, tempo 30–300 BPM (− / + che ripetono tenendoli premuti, **Tap** sugli ultimi colpi, cursore),
  2–7 battiti per battuta, suono (clic, legno, charleston), volume, accento sul primo battito. Le scelte restano; all'avvio
  il metronomo è spento.
- **Sui battiti del brano.** Mentre il brano suona e se ne conoscono i battiti, il clic cade sui battiti che si **sentono**:
  anche a velocità cambiata, nel loop e dopo un salto; la scheda mostra il tempo del brano alla velocità scelta. Lo stesso
  con la sessione che suona, se ha i battiti. Fermando, il clic continua al suo tempo dal punto in cui era. Con «Segui il
  brano» spento resta sempre al tempo scelto.
- **Loop sul metronomo.** Senza brano e senza niente di registrato si sceglie un loop di 1, 2, 4, 8 o 16 battute e **Un
  giro** o **Overdub continuo**: Rec accende il clic, dà una battuta di conteggio, poi il loop gira all'infinito e si
  registra come in §7z38 (gli strati si sommano, Togli l'ultimo strato, loop della sessione). Se non si suona niente la
  sessione torna vuota e Rec ripartirà dal conteggio.
- **Registrazione libera col clic.** Rec senza brano con il metronomo acceso: i battiti del clic diventano quelli della
  sessione. Riascoltando, il clic è dove era mentre si suonava, e il loop della sessione si aggancia a quelle battute.
- Il clic va solo in uscita: non entra né nelle registrazioni né nelle esportazioni.

**Come.**
- `Metronome` (motore): tre suoni sintetizzati alla frequenza del motore (60 ms, l'accento più forte), 4 voci, nessuna
  allocazione nel thread audio; al suo tempo oppure sui clic trovati da un lettore. Seguendo un lettore senza battiti (o
  oltre l'ultimo) il tempo libero va avanti da solo: tornando liberi nessuna raffica di clic.
- `BeatList`: elenco dei battiti condiviso con il thread audio senza lock. Il `BackingPlayer` lo legge con la posizione che
  si sente (§7z38), campione per campione; la `SessionPlayer` per ogni tratto del blocco, anche al salto da B ad A. Un
  battito va nel frame più vicino: quello che cade su B non si sente insieme a quello su A.
- `AudioEngine`: il metronomo dopo il registratore (il clic non si registra), sui battiti della sessione o del brano che
  suonano. Alla partenza di una registrazione libera annota dove cade il prossimo clic rispetto al primo campione: da lì
  l'app ricava i battiti della sessione.
- App: `Metronome` (scelte e tap), `MetronomeCard`; i battiti del brano e della sessione vanno al motore quando cambiano.
  La sessione del loop sul metronomo ha i battiti sui frame (B cade esattamente su un battito) e i battiti segnati «del
  metronomo»: il clic li segue anche con «Segui il brano» spento. Una sessione con solo il loop non è vuota ma non si
  esporta.

**Verifiche.** `loop_tests` (Release e ASan/UBSan), nuovi:
- clic libero ogni 24 000 frame a 120 BPM, accento ogni 4, nessuna allocazione, spento = silenzio;
- clic esatti al frame sui battiti del brano a 48 e 44,1 kHz, a velocità 0,8 e nel loop;
- sessione in loop: clic regolari anche ai giri; loop sul metronomo senza tracce: conteggio, accenti dopo il salto, nessun
  doppio clic, registrazione che parte in A dopo una battuta;
- nessuna raffica tornando liberi, fase del prossimo clic, «segui» spento.

JUnit: sessione con solo il loop (salvataggio, battiti 2–7, segno del metronomo), battiti del clic libero (295 test).
Superati anche `rec_tests`, `player_tests` ed `engine_tests`. Mai provato sul telefono.

**Da provare sul telefono.** Clic su un brano vero (anche al 70% e nel loop di 4 battute); Tap; loop sul metronomo di 2 e 4
battute con overdub continuo; registrazione libera col clic e riascolto; volume del clic rispetto alla chitarra; il clic
allineato a quello che si sente con la latenza dell'uscita (passa dalla stessa uscita della chitarra).

## 7z40. Studio più ordinato: schede a scomparsa; frequenza, latenza e meter solo in Impostazioni — FATTO (14/12), da provare sul telefono

**Richiesta.** «Loop, metronomo e video sono dei menù a scomparsa: se si tappa sul nome si apre la scheda, oppure si mette la
solita freccia a destra. Studio e Amp: si elimina la scritta che dice la frequenza e la latenza, da vedere solo in
Impostazioni. Si rimuove anche la scheda IN/OUT: resta solo in Impostazioni.»

**Cosa fa.**
- In Studio **Loop della sessione**, **Metronomo** e **Video** sono schede a scomparsa, chiuse quando si apre la pagina: si
  aprono e si chiudono toccando il nome, con la solita freccia ▾/▴ a destra. Chiuse mostrano l'essenziale: il loop (A–B,
  acceso o spento), il tempo del clic (e il loop sul metronomo, se Rec partirebbe da lì), lo stato del video o un avviso
  della camera. L'interruttore del metronomo e Acceso/Spento del video restano sempre a portata di mano; accendendo il video
  la scheda si apre.
- Con un brano le schede **Tempo / Tonalità / Loop** sono chiuse: toccando il nome se ne apre una, toccando quella aperta si
  chiude (freccia sotto il nome). Il volume della base resta sempre visibile.
- La riga di stato (frequenza, buffer, latenza, modo) e i meter IN/OUT della barra in alto si vedono solo in
  **Impostazioni**: Amp, effetti e Studio hanno la barra ridotta, come la Board e le pagine Live. Tolta anche la frequenza
  della sessione dall'intestazione di Studio (se non è quella del motore lo dice comunque la riga di stato di Studio).
- Con la scheda Video chiusa l'anteprima non c'è e la camera resta spenta, ma Rec riprende lo stesso: la camera si accende
  alla partenza, come quando si registra da un'altra pagina.

**Come.** `NeuFoldHeader` (Components): nome, riga di riepilogo, freccia e, a destra, un comando fuori dal tocco.
`PracticePanel` con la scheda −1 = tutte chiuse; `SessionLoopPanel`, `MetronomeCard` e il riquadro Video di `RecScreen` con
lo stato aperto/chiuso in `rememberSaveable`. `NamApp`: `compact = tab != Tab.AUDIO`.

**Verifiche.** Kotlin compilato in locale, `check_strings.py` senza errori, in tutte e due le repo. Mai provato sul telefono.

## 7z41. Studio: onda, barra del loop e Play/Rec fissi in alto; A e B ad angolo; «layer» — FATTO (14/12), da provare sul telefono

**Richiesta.** «I tasti più e meno vicino a play e record hanno dei puntini. Lascia solo − e +.» «Allo stato attuale la Tab
loop è troppo più in basso rispetto a play record. Non permette la gestione in tempo reale del loop e la visione della
traccia audio. Trova una soluzione. Mostramela in un artefatto.» Poi, sul mockup: «In tutta la app strati diventa layer.
Rimuovi il ×2 ÷2. A e B realizzali così: dentro la casella, oltre alla lettera, una linea verticale e una orizzontale che
formano un angolo di novanta gradi; sotto il tetto la lettera. A: la linea orizzontale va verso destra; B: verso sinistra.»

**Cosa fa.**
- Accanto a Play e Rec solo − e + (prima «−5 s» non ci stava e finiva in puntini); il salto resta quello scelto e TalkBack
  lo dice.
- Studio in verticale: in alto restano fermi intestazione, onda (o tracce della sessione), una riga con tempi e zoom
  (trascorso con battuta e battito, − + Tutto Segui, tempo che manca), la **barra del loop** e Play/Rec. Sotto scorre il
  resto: stato, livelli DI e chitarra, Tempo/Tonalità/Loop, Metronomo, Tracce, Video, Esporta, Compensazione. Sugli schermi
  bassi (o con i caratteri molto grandi) scorre tutto insieme come prima, ma con la barra subito sotto l'onda; l'onda si
  accorcia fino a 100 dp per lasciare spazio sotto. In orizzontale a sinistra onda, barra e Play/Rec, a destra intestazione,
  brano e il resto.
- **Barra del loop**: A e B (si toccano mentre suona), loop acceso o spento, ‹‹ ›› (spostano il loop della sua lunghezza);
  sotto, con la scritta «Bars» (in inglese anche in italiano), loop di 1, 2, 4, 8 o 16 battute dalla battuta di A (o da quella in cui sei, se A non
  c'è), con il tempo del brano o della sessione: il numero acceso è la lunghezza del loop, nessuno acceso se A o B non
  stanno su un battere. A destra Un giro / Overdub, cioè cosa fa Rec; se la riga non basta va a capo. Mentre registra sul loop A, B e le battute si bloccano e la seconda riga dice il giro e i
  layer, con «Togli l'ultimo layer».
- **A e B ad angolo**: nei pulsanti una linea verticale e un tetto ad angolo retto con la lettera sotto (A col tetto verso
  destra, B verso sinistra); sull'onda e sulle tracce lo stesso segno, una casella scura col tetto verso l'interno del loop.
- La scheda Loop tiene i ritocchi (A‹ A› B‹ B›, ✕), Vai ad A, l'aggancio ai battiti, il pre-roll, i loop salvati,
  l'allenamento e «Togli l'ultimo layer» a registrazione finita. Tolti ×2 e ÷2.
- Il brano su cui si registra ha un ✕ per chiuderlo accanto al nome (prima Carica ed Elimina sotto l'onda; Carica resta in
  alto).
- «Strati» diventa «layer» in tutta l'app, nel loop e nel Pad (in inglese era già «layer»).

**Come.** `LoopBar.kt`: `LoopBar`, `LoopMarkerIcon`, `drawLoopMarker` (onda del brano e tracce della sessione),
`TimesZoomRow`, `WaveformDeck`; `RecordingController.loopRecording`. `RecScreen`: parte fissa e parte che scorre con
`BoxWithConstraints` (altezza dell'onda e ripiego). Tolti `WaveformPanel`, `TimesRow`, `ZoomBar` e `scaleLoop`; `NeuButton`
ha `textSize` e `hPadding`. Mockup: artefatto «Studio · loop accanto all'onda».

**Verifiche.** Kotlin compilato in locale con i test (295 JUnit), `check_strings.py` senza errori e `check_params.py`, in
tutte e due le repo. Mai provato sul telefono.

**Da provare sul telefono.** A e B al volo mentre suona; 4 battute e ‹‹ ›› sul brano e sulla sessione; overdub continuo con
«Togli l'ultimo layer» dalla barra; quanto spazio resta sotto su telefoni diversi e in orizzontale; trascinare A e B
sull'onda con il segno nuovo.

## 7z42. Le tre righe del loop si aprono con la scheda Loop; trasporto − ■ Rec Play + — FATTO (15/12), da provare sul telefono

**Richiesta.** «Quando si tocca questo pulsante [la scheda Loop A–B] appare o scompare anche la parte di pannello che va dai
numeri, poi Tutto e Segui, passando per A B (con i tetti), fino alla parola Overdub. Sono tre righe tra la forma d'onda e
Play, Record, + e −.» «Inoltre questa riga ora diventa − quadrato Rec Play +.» «Battute: puoi lasciare solo la parola
inglese.»

**Cosa fa.**
- Le tre righe fra l'onda e Play/Rec (tempi e zoom; A e B, ⟳, ‹‹ ››; Bars e Un giro / Overdub) si vedono solo con la scheda
  Loop aperta (con un brano) o con «Loop della sessione» aperto (sessione registrata). Toccando i BPM o la tonalità il Loop
  si chiude e le tre righe spariscono; toccando di nuovo Loop si chiudono. Col Loop chiuso il tempo trascorso passa nella
  riga di stato e la parte fissa è più bassa (più spazio sotto).
- Trasporto: − ■ Rec Play + (il quadrato, ricomincia, fra − e Rec).
- La scritta prima dei numeri è «Bars» anche in italiano.

**Come.** Lo stato della scheda aperta (`practiceTab`) e del loop della sessione (`sessionLoopOpen`) sta in `RecScreen`:
`PracticePanel` e `SessionLoopPanel` lo ricevono; `loopShown` decide `TimesZoomRow` e `LoopBar` (anche in orizzontale).
Mockup aggiornato: scheda Loop aperta e chiusa, overdub col loop della sessione aperto.

**Verifiche.** Kotlin compilato in locale, `check_strings.py` senza errori, in tutte e due le repo. Mai provato sul telefono.

## 7z43. Loop station a pedale — FATTO (15/12), da provare sul telefono

**Richiesta.** «Ora cominciamo a programmare una loop station. Si attiva via MIDI con pulsante dedicato. Si apre una
schermata dedicata dalla quale si possono dedicare delle impostazioni che poi restano fisse e possono essere cambiate solo da
telefono. Attivato il loop con un pulsante si fa partire la registrazione e con lo stesso la si interrompe mandando il loop.
Col pulsante col quale si attiva il loop lo si blocca. Due tap lo cancella. Tap prolungato si torna indietro. Dalle
impostazioni: attivare e disattivare il metronomo, così si può avere la quantizzazione precisa della fine e dell'inizio del
loop; decidere se una nuova pressione fa overdub o sovraincide; se la chiusura con tasto prolungato taglia il playback o lo
lascia suonare; eventuali altre impostazioni.» Risposte alle domande: due pulsanti (LOOP e REC/PLAY); la scelta della nuova
pressione sta nel pannello e resta salvata; chiusura «smart»: se il clic avviene poco dopo la battuta si aggancia a
quest'ultima, altrimenti a fine battuta; in più conteggio di una battuta, annulla l'ultimo overdub, salva il loop come
sessione.

**Cosa fa.**
- **Due switch**: LOOP (azione MIDI «Loop station · LOOP», da MIDI learn, dalla pagina stessa con «Impara» o nella
  Performance come «Tasto dedicato») e REC/PLAY (scelto nella pagina, vedi sotto).
  - LOOP a pagina chiusa apre la loop station sopra qualsiasi pagina. Aperta: tocco = stop, doppio tocco (entro 0,4 s) =
    cancella, tenuto (la pressione lunga del MIDI) = esci. Con «LOOP tenuto: ferma il loop» lo stop è alla pressione; con
    «lascia suonare» al rilascio (la tenuta non deve fermare niente). Tasto senza rilascio (Program Change): tocco = stop, a
    loop fermo o vuoto esci, doppio tocco cancella.
  - REC/PLAY agisce alla pressione: registra → chiude il giro e lo suona → apre un layer → lo chiude → … Da fermo suona
    dall'inizio. Tenuto 1 s (impostazione): cancella l'ultimo overdub; il layer aperto da quella stessa pressione si scarta
    (come sui looper a pedale che agiscono alla pressione). Una seconda tenuta non fa niente (16/12: «La seconda tenuta
    non fa nulla»); il ripristino resta solo al pulsante Annulla/Ripristina della pagina.
  - **Switch di REC/PLAY** (richiesta del 15/12: «in modalità loop l'altro switch smette di avere la sua funzione regolare e
    risponde solo alle modalità di looper. Quale switch viene scelto nella schermata looper. Di default è il primo. Se il
    primo è occupato allora è il secondo»). Non è un'assegnazione MIDI: si sceglie nella pagina fra i tasti della pedaliera
    (A, B, C…, dalla configurazione della Performance) o con «Impara» (il prossimo tasto premuto, col suo rilascio se lo
    manda). Senza scelta è il primo tasto, il secondo se il primo è il tasto LOOP; mai il tasto LOOP. Mentre la loop station
    è aperta i suoi messaggi vanno solo alla loop station, prima delle assegnazioni generali e della Performance; aprendola i
    tasti tenuti si rilasciano (niente momentanei rimasti accesi). Uscendo torna alla sua funzione normale.
  - Il tasto LOOP assegnato col MIDI learn vale anche con la vista Performance aperta (tasto dedicato).
  - Dopo il mockup (16/12): tolti i testi di spiegazione dello switch, del metronomo, del click e del salvataggio (con la
    riga della memoria); «Clic anche mentre il loop suona» diventa «Click durante il loop». I tasti della pedaliera
    hanno l'etichetta «Switch della pedaliera» e dicono il loro ruolo: «A = LOOP» (non selezionabile), «B = REC/PLAY»
    (quello scelto), le altre lettere libere. Il click non entra mai nel loop (la loop station registra l'uscita della
    catena, prima del metronomo), quindi nemmeno nella sessione salvata né nell'esportazione (il Renderer non ha
    metronomo: i battiti della sessione servono solo al click dal vivo in Studio).
  - Ancora dopo il mockup (16/12): tolta la riga sotto «Pressione dopo il primo giro» (Overdub, Un giro, Sostituisci);
    «Lascia suonare» diventa «Loop continuo»; «REC/PLAY tenuto annulla» diventa «REC/PLAY hold 1 s cancella l'ultimo
    overdub», senza descrizione sotto; la seconda tenuta non fa niente. Resta solo la riga sotto «LOOP tenuto per uscire»
    (quando arriva lo stop).
- **Primo giro.** Senza metronomo dura il tempo fra le due pressioni, misurato sugli istanti d'arrivo dei messaggi MIDI (il
  ritardo del thread principale non cambia il giro): il giro comincia dove si è premuto (preso dalla storia dell'ingresso)
  e alla chiusura il loop suona già dal punto in cui sarebbe. Col metronomo parte sul battere (dopo una battuta di conteggio,
  se accesa) e finisce alla battuta più vicina: entro mezza battuta dopo una battuta si torna a quella e il loop suona dal
  punto giusto, altrimenti si registra fino a fine battuta. La chitarra è spostata della latenza andata e ritorno: si
  allinea al clic che si sente.
- **Nuova pressione** (impostazione salvata): Overdub (si somma giro dopo giro finché si ripreme), Un giro (overdub di un
  giro esatto), Sostituisci (il loop tace e quello che si suona prende il suo posto dove si è suonato, al massimo un giro).
  «Sovraincide» poteva voler dire tutte e due le cose: ci sono entrambe.
- **Altre impostazioni**: metronomo (tempo, Tap e battiti per battuta sono quelli del metronomo dell'app, anche suono e
  volume del clic), conteggio di una battuta, click durante il loop, LOOP tenuto per uscire «Ferma il loop» o «Loop continuo»,
  «REC/PLAY hold 1 s cancella l'ultimo overdub». Volume del loop.
- **Pagina**: anello col giro (battute segnate), stato grande (REC, PLAY, Overdub, Un giro, Sostituisci, STOP, il numero del
  conteggio), tempo, battute, BPM, layer e battiti; REC/PLAY grande, Stop, Annulla/Ripristina, Cancella (tenuto premuto).
  Si apre anche dal ⟳ in Studio e dal ⟳ della barra in alto, che compare quando c'è un loop e la pagina è chiusa. Il ✕, il
  tasto indietro e la barra di navigazione escono come LOOP tenuto. Aprendola si chiudono accordatore e pagina del Pad.
- **Salva come sessione di Studio**: il loop come si sente diventa una sessione (una take con la sola chitarra elaborata,
  loop A–B acceso su tutto il giro, battiti del metronomo se era sul clic): la si apre in Studio e si può continuare col
  looper della sessione.

**Come.**
- Motore: `engine/LoopStation` (in memoria, niente disco). Registra l'uscita della catena e suona il loop sopra base e
  sessione: si cambiano preset e scene col loop che gira. Il clic della loop station è un secondo `Metronome` che segue la
  griglia del loop (quello dell'app tace mentre suona). Tre buffer: giro di base (con i layer già sommati) e due per i layer;
  l'ultimo layer resta separato (annulla/ripristina con 10 ms di dissolvenza) finché non se ne chiude un altro, poi si somma
  al giro poco alla volta nel thread audio. I layer entrano ed escono in 5 ms (l'uscita scrive ancora 5 ms che si sommano
  all'inizio sfumato: giunzione continua); il giro di base sfuma verso ciò che precedeva il suo inizio. Memoria a blocchi da
  16384 frame allocati da un thread di servizio (i primi 10 s subito all'apertura), mai nel thread audio; primo giro al
  massimo 3 minuti a 48 kHz; liberata a pagina chiusa e loop vuoto. Salvataggio in WAV col loop congelato. Un loop
  registrato a un'altra frequenza si cancella.
- JNI: `nativeLoopStationOpen/Settings/Command/State/Save/Release`; `LoopStat` e `LoopCmd` controllati da
  `check_params.py`. `MidiController.eventNanos`: istante d'arrivo del messaggio (timestamp del sistema se recente).
- Kotlin: `loop/LoopKeys` (tocchi dei due tasti, scelta dello switch di REC/PLAY `LoopSwitches`, suoi messaggi
  `LoopSwitchRouter`: puri), `loop/LoopStation` (impostazioni salvate, stato, comandi, salvataggio),
  `ui/LoopStationScreen`; `MidiActionKind.LOOP_STATION` (`ownsKey`); `MidiController`: switch di REC/PLAY prima delle
  assegnazioni, «Impara» dello switch, LOOP generale anche nella Performance; `Sessions.loopSession`.

**Verifiche.** `station_tests` (anche in CI, Release e ASan/UBSan; in locale anche TSan): primo giro libero (lunghezza,
contenuto, giunzione senza click), istanti degli eventi, metronomo con conteggio e ritorno alla battuta, senza conteggio con
fine battuta e latenza, clic su ogni battito senza buchi al passaggio, overdub su più giri, annulla e ripristina sfumati,
somma del layer nel thread audio, REC/PLAY tenuto (cancella; la seconda tenuta niente; Ripristina dalla pagina), Un giro, Sostituisci, stop e ripartenza,
cancella, memoria liberata, frequenza cambiata, uscita col loop continuo, salvataggio WAV, nessuna allocazione nel thread
audio. JUnit: `LoopKeysTest` (gesti, tasto LOOP dal MIDI, switch di REC/PLAY predefinito e scelto, suoi messaggi,
sessione). `engine_tests`, `loop_tests`, `rec_tests` ancora verdi.
Mai provato sul telefono.

**Da provare sul telefono.** Lunghezza del primo giro col tasto Bluetooth e USB; aggancio alla battuta premendo un po' in
ritardo; overdub allineato (latenza misurata!); Sostituisci su un pezzo di loop; REC/PLAY tenuto; uscita che lascia
suonare e ⟳ in alto; salvataggio come sessione e riapertura in Studio; memoria con un loop lungo.

## 7z44. Snap alla griglia nella barra del loop — FATTO (16/12), da provare sul telefono

**Richiesta.** «Si aggiunge nuova funzione al Loop snap to the grid e si seleziona valore 1/1 1/2 quarto ottavo o
sedicesimo. Scegli tu se mettere i simboli delle frazioni o le note. Quello che fitta meglio nella riga. Quando si preme il
tasto Loop nella sezione audio appare questa funzione. Subito sotto la riga bars/overdub. Consente di spostare la barra
agganciandola solo a multipli della nota selezionata. Così è più semplice gestirla. I tasti più e meno rispondono a questa
funzione quando è attiva.»

**Cosa fa.**
- In Studio, con la scheda Loop aperta (o il loop della sessione), sotto la riga Bars / Un giro · Overdub c'è la riga
  **Snap**: Off, 1/1, 1/2, 1/4, 1/8, 1/16. Frazioni e non figure musicali: «1/16» sta in un chip stretto, si legge anche
  senza conoscere le note e non dipende dai caratteri del telefono (le figure da 1/1 e 1/16 non ci sono in tutti). «Snap» e
  «Off» restano in inglese anche in italiano, come «Bars». La riga c'è solo col tempo del brano o della sessione (come
  Bars); mentre si registra resta ferma.
- Con lo snap acceso testina, A e B si fermano **solo** sulle linee della nota scelta: tocco e trascinamento sull'onda e
  sulle tracce, A e B premuti mentre suona (vanno sulla linea più vicina, anche se si preme un attimo dopo), A e B
  trascinati, «Imposta A/B qui» e «Vai qui» della pressione lunga (il menu scrive il tempo della linea). «Il battere è qui»
  resta dove si è premuto. I ritocchi ±50 ms della scheda Loop restano fini.
- **− e +** del trasporto vanno alla linea prima o dopo; mentre suona, una linea appena passata o a meno di un attimo
  (al massimo 0,15 s, meno di metà passo) si salta, altrimenti il tasto sembrerebbe non fare niente. Snap spento: i
  secondi scelti, come prima. TalkBack dice «Indietro di 1/4 sulla griglia».
- **1/1 = la battuta** (in 4/4 è la semibreve; in 3/4 la battuta intera, più utile di quattro battiti). Le linee ripartono
  da ogni battere: in 3/4 la metà cade sul primo e sul terzo battito. Fra due battiti le linee dividono lo spazio in parti
  uguali, così seguono anche un tempo che si muove (battiti trovati dall'analisi).
- Sostituisce «Aggancia A e B ai battiti» della scheda Loop (era acceso di serie e agganciava solo A e B, solo se vicini a
  un battito): lo snap parte **spento** e la scelta si salva (`pl_snap_div`, anche nel backup); vale per il brano e per la
  sessione.

**Come.** `GridSnap` in `Practice.kt` (puro, JUnit): `nearest`, `next`, `previous` sulle linee di tre battute attorno al
punto. `PlayerController.snapDiv`/`chooseSnapDiv`/`snapped`/`seekSnapped`, `skip` con la griglia; `SessionLoop.snapped`/
`seekSnapped`/`skip`; `LoopControl.snapDiv`/`chooseSnapDiv` al posto di `snap`/`chooseSnap`; tolto `BeatGrid.snap`.
`LoopBar`: la riga Snap; `RecScreen`: − e + e la stima dell'altezza della parte fissa (40 dp in più con la riga).

**Verifiche.** Kotlin compilato in locale con i test (306 JUnit, nuovo `gridSnapToNoteValues`: 1/1–1/16, prima del primo
battito, tolleranza mentre suona, 3/4, tempo che si muove), `check_strings.py` senza errori e `check_params.py`, in tutte e
due le repo. Mai provato sul telefono.

**Da provare sul telefono.** − e + a 1/1 e a 1/16 mentre suona e da fermo; A e B premuti un po' in ritardo; trascinare la
testina e i marker con lo snap; spazio sotto la parte fissa su un telefono basso.

## 7z45. Latenza che cresce dopo un'interruzione del flusso USB (16/12)

**Cosa è successo.** 15/12, sala prove, S24 + Zoom H4 col driver USB dell'app: a un certo punto la latenza sentita cresce,
con il Pitch acceso o spento, a 44,1 e a 48 kHz, mentre lo schermo dice sempre ~7 ms (o ~11). «Buchi» 0.

**Perché (provato in simulazione, probabile sulla H4).** La coda degli URB regge una pausa del thread USB di un URB più corta
di lei (4 ms di coda = 3 ms di pausa). Se il telefono tiene fermo il thread di più, sul bus non passa più niente per qualche
millisecondo. La scheda intanto continua a prendere audio e a suonare quello che ha; alla ripresa manda l'audio arretrato con
pacchetti più grandi (la H4 arriva a 96 frame per pacchetto, il doppio del normale), l'uscita li copia e l'eccesso finisce nel
suo buffer d'uscita. Da lì è tutto puntuale, ma la latenza dentro la scheda resta più alta finché i flussi non ripartono. Il
driver non vedeva niente: la sua scorta non si muove. Le pause ci sono davvero (11/11, stessa H4: 5 oltre 3 ms in 52 s, fino a
7,2 ms; Tascam: fino a 24,3 ms). I test non potevano accorgersene: `FakeUsb` butta l'audio del buco e non ha il buffer
d'uscita della scheda.

**Anche l'avvio.** Gli URB partivano dal thread di controllo e il thread di AAudio arrivava decine di ms dopo (lo stream va
aperto): a ogni avvio la coda finiva subito e il bus restava fermo. Una scheda che conserva l'audio partiva già in ritardo.

**Cosa fa adesso il driver** (`usbaudio/StreamGap.h` le regole, `UsbAudioDevice::relaunch()` il resto).
1. **Se ne accorge** dai tempi degli URB: ogni URB finisce sul bus a un istante prevedibile (`UrbClock`: base + n × durata, la
   base è l'arrivo più puntuale delle ultime due finestre da 16). Se un URB si rimanda quando anche l'ultimo della coda è già
   finito, il bus è rimasto fermo, e si sa di quanto. Le interruzioni al filo della coda si misurano dagli arrivi, rimasti
   tutti indietro per tre finestre. L'ingresso che scivola da solo (controller che saltano microframe) non conta.
2. **Riallinea la scheda**: non rimanda più gli URB, a coda vuota mette i formati a riposo e li riattiva (stessa sequenza
   dell'avvio, stesso thread), azzera scorta e conti e riparte con una sfumatura di 3 ms. Quando (`RealignPolicy`):
   - interruzioni da 3 ms in su (anche sommate): subito, il buco nel suono c'è già e diventa un po' più lungo (~15-25 ms);
   - più piccole, o arrivate quando non si poteva: al primo silenzio in uscita (60 ms sotto −60 dB); se insieme fanno 3 ms,
     dopo 3 secondi senza silenzio si fa lo stesso, sfumando;
   - mai mentre si registra (take, misura della latenza: `AudioCallback::mayInterrupt`), si fa dopo;
   - al più uno ogni 2 s; con la coda già al massimo ogni 10 s, poi 20, 40, 60 se non basta;
   - una scheda che ci mette più di 150 ms a ripartire: solo nel silenzio.
3. **Allunga la coda** quanto serve per la pausa vista, con 1,5 ms di margine, fino a 12 ms (`queueAfterPause`; vale anche per
   i buffer fissi 1-3 e «Latenza minima»). Pausa di 5,2 ms → coda da 4 a 8 ms; di 7,2 → 10. Una pausa che nemmeno 12 ms
   reggono la allunga solo di 2 ms, un blocco oltre i 30 ms per niente. La coda trovata vale finché la scheda resta aperta
   (riavvii per frequenza o canale) e torna quella scelta quando si sceglie un buffer o si riapre la scheda.
4. **All'avvio**, se il thread di AAudio arriva a coda finita, riattiva i flussi prima di cominciare. Se con una scheda
   l'avvio così non riesce, riprova come prima e con quella scheda non riallinea più.
5. **La latenza mostrata** comprende le interruzioni non ancora riallineate (fino a 30 ms).

**Nell'app.**
- Buffer e «Latenza minima» cambiati a motore acceso **hanno effetto subito** anche col driver dell'app (riavvio dopo 0,6 s,
  come per la frequenza): prima non cambiava niente fino al riavvio seguente (li leggeva solo il percorso di Oboe).
- Riga del motore in Impostazioni: «interruzioni N (max X ms) · coda Y ms» al posto di «pause oltre la coda». Le interruzioni
  entrano negli xrun.
- **Registro salvato** (resta dopo la chiusura dell'app; il 15/12 mancava proprio questo): una riga a ogni interruzione (al più
  una ogni 5 s, dopo le prime sei una al minuto: `UsbFlowLog`) e «Fine sessione USB» all'arresto, alla chiusura dell'app e
  allo swipe dalle recenti, con durata, coda, latenza, interruzioni, riallineamenti, buchi, scorta, pause, CPU e perché il
  flusso si è fermato (`AudioEngine::takeUsbSession`).
- Flusso che si ferma da solo con la scheda ancora collegata: l'app la fa **ripartire da sola**, al più due volte al minuto
  (prima diceva «scollegata» e restava spenta); dal §7z46 anche quando è il collegamento a cedere. Il 15/12 è successo una volta
  pochi secondi prima del distacco: il registro di quella sera non dice perché.
- La **latenza misurata** con «Misura» (allinea take e loop) si ricorda con che coda è stata fatta e segue la coda di adesso
  (`Sessions.measuredNow`): prima, cambiando buffer, restava quella vecchia.

**Verifiche.** `usb_latency_tests` (nuovi, anche in CI): driver vero contro `FakeCard.h`, una scheda simulata in tempo virtuale
coi suoi buffer (audio conservato o buttato, riserva d'uscita, pacchetti fino a 96 frame, descrittore vero della H4); la latenza
si legge dai campioni. Una pausa da 24 ms: prima 7,6 → 30,6 ms per sempre con 7,6 mostrati; adesso 9,6 = 9,6. Quattordici minuti
con le pause dell'11/11 più una da 24 ms ogni 4 minuti, su cinque tipi di scheda: da 68-88 interruzioni e 8-32 ms veri a
4-5 interruzioni e 15,6 ms veri = 15,6 mostrati, ~145 ms di silenzio in tutto. Più: avvio col thread in ritardo, registrazione in
corso, sfumature senza gradini, EPIPE, ENOSPC con la coda lunga, scheda staccata o muta durante il riallineamento, arresto in
ogni momento, dieci minuti di pause entro la coda senza falsi allarmi. Col riallineamento spento gli stessi test falliscono.
`engine_tests`: statistiche, take, coda ai riavvii, riepilogo. Superati anche con ASan/UBSan e TSan. **Mai provato sul telefono.**

**Il prezzo.** In Auto la latenza parte da ~7,6 ms e, se il telefono fa pause, sale da sola (e si vede) fino a ~15,6: prima
restava scritta a 7,6 con gli scatti e, su certe schede, la latenza vera più alta. Chi vuole evitare anche i primi buchi sceglie
buffer 3 o 4. Tutto questo contava sul fatto che la H4 svuoti i suoi buffer alla riattivazione dei formati, e non si sa: con una
scheda che non lo fa la latenza restava più alta di quella mostrata già dall'avvio. Corretto lo stesso giorno (§7z46), che lo
scopre anche da solo.

**Da vedere sul telefono.** Niente prove apposta (§7z46): si suona, e il rapporto dice interruzioni, coda, tempo del
riallineamento («riallineata … in N ms») e cosa fa la scheda. All'orecchio: se il riallineamento fa rumore, se il ritardo torna.

**Possibile seguito.** Ricordare la coda per scheda fra un'apertura e l'altra; coda lunga senza latenza in più scrivendo l'audio
all'ultimo momento negli URB già in coda (buffer di usbfs in mmap).

## 7z46. Scatola nera e prova automatica della scheda (16/12)

**Richiesta.** Niente prove lunghe e mirate: il telefono va in sala prove e ci si suona. La diagnosi deve bastare a se stessa. Il
rapporto del 15/12 non la permetteva: i conti del driver vivevano in memoria e si erano persi alla chiusura dell'app, e nessuno
diceva che cosa succedeva nel telefono quando il flusso si era fermato, né che cosa ne aveva fatto la scheda.

**Scatola nera.** Ogni sessione audio lascia un file in `files/scatola/` (`engine/BlackBox.*`), scritto da un thread a bassa
priorità ogni due secondi: l'app chiusa di colpo perde al più quelli. Non si accende: nasce e finisce col motore. Ogni riga ha i
millisecondi dall'avvio e una lettera.
- Dal thread USB, in una coda senza lock (`usbaudio/Trace.h`): ogni pausa da 2 ms in su con fase, core prima e dopo, **tempo
  passato pronto ma senza un core** (`schedstat`, letto col file sempre aperto) e ritardo dell'URB sul bus; interruzioni, code
  svuotate e perché, riattivazioni e quanto silenzio sono costate, buchi, errori, scorta alzata, perché il flusso è finito.
- Dal motore: il suo registro, i blocchi accesi e spenti, una riga al minuto (CPU media e massima, latenza, coda, scorta, pause per
  durata, interruzioni, salti, livello della chitarra, quanto ha girato e atteso il thread USB).
- Dall'app (`diag/BlackBox.kt`): messaggi del controller MIDI, tocchi, preset, e al minuto calore, batteria, risparmio
  energetico, schermo, pulizie di memoria. Servono a vedere che cosa c'era intorno a una pausa.
- Limiti: 250 KB a sessione (oltre, solo i numeri e gli eventi che contano), 40 sessioni, 1,5 MB. Il rapporto ne prende 600 KB, dalla
  più recente; a quelle che non ci stanno si tolgono prima le pause sotto i 3 ms. Vale anche per le sessioni col driver di Android
  (senza gli eventi USB). I file restano sul telefono, fuori dal backup; cosa contengono è scritto nel README.
- Un pedale d'espressione manda decine di messaggi al secondo: nella scatola ne va uno al secondo, e le note dell'app non possono
  togliere il posto agli eventi del driver.

**Prova automatica della scheda.** A ogni avvio il thread di AAudio arriva decine di ms dopo i primi URB: il bus resta fermo,
proprio come in un'interruzione lunga, e l'uscita tace ancora. Prima di riattivare i flussi (§7z45) il driver continua a
leggere la scheda per qualche ms (al più 60) e conta l'audio che arriva in più: se ce n'è, la scheda conserva quello che
nessuno legge, e un'interruzione mentre si suona le allunga la latenza; se no, no. Poi lo stesso conto dopo la riattivazione dice se
quella la svuota. Nel registro: «Prova della scheda: dopo N ms senza letture…». È la domanda rimasta aperta sulla H4, e la risposta
arriva dalla prima accensione, senza cavi. Se la H4 non conserva niente, la spiegazione del §7z45 per il 15/12 perde il suo pezzo
principale e la ricerca riparte da lì.

**Si comincia quando la scheda è regolare** (`BacklogMeter`). Il §7z45 contava sul fatto che riattivare i formati svuotasse la
scheda. Se non è così, a ogni avvio e a ogni riallineamento l'audio arretrato finiva copiato sull'uscita: nel simulatore, con una
scheda che conserva 10-30 ms e non si svuota mai, 17,6-37,6 ms veri con 7,6 mostrati, come senza la correzione. Adesso
l'ingresso comincia a contare dal primo blocco di 2 ms senza audio in eccesso, e quello arrivato prima si butta: la latenza vera
resta quella mostrata con tutti i tipi di scheda provati. Costa 1-3 ms di silenzio in più a riallineamento (fino a ~35 con una
scheda che non si svuota). Un riallineamento rimandato aspetta anche che l'audio in più sia uscito dalla scheda.

**Collegamento che cede** (rapporto del 16/12, Tascam in USB 3). Dopo 175 s senza un errore, in meno di un secondo 391 pacchetti con
errore di trasmissione, poi `ENODEV`: il telefono ha resettato la scheda e l'ha ridata al suo driver, senza dire che era stata staccata.
L'app ha riprovato subito con la scheda già aperta, ogni comando tornava `EBUSY`, ed è passata al driver di Android. Ora:
- il driver richiede le sue interfacce a ogni avvio (se sono ancora sue il kernel non fa niente);
- il riavvio automatico vale anche quando la scheda è sparita dal bus: dopo un secondo, se Android la dà ancora collegata, si riparte;
  se l'hanno staccata davvero l'avviso è già arrivato e ha chiuso la scheda;
- a schermo: «Il collegamento USB è caduto e si è ripreso. Se ricapita cambia cavo: meglio uno USB 2.0».

**Nello stesso rapporto.** Dopo un paio di minuti l'ingresso è rimasto 14,6 ms senza dati, con 12 ms di coda (buffer 4): è
un'interruzione di 2-3 ms, la prima documentata con la coda più lunga. Nello stesso secondo era stato premuto un tasto del controller
Bluetooth: un caso solo non prova niente, ma è il motivo per cui la scatola nera segna i messaggi MIDI. Per il resto quella sessione di
6 minuti è pulita (0 buchi, CPU 10 %).

**Strumenti.**
- `python3 scripts/scatola_usb.py rapporto.txt`: per ogni sessione la prova della scheda, i minuti, le interruzioni con quello che
  succedeva in quel momento, da cosa dipendono le pause lunghe e se capitano dopo un messaggio MIDI o un tocco più spesso che per caso.
- `usb_replay rapporto.txt [n]` (`tests/host/usb_replay.cpp`): ripete quella sessione sul PC, con le stesse pause negli stessi istanti,
  il driver di adesso e una scheda simulata come quella vera; dice la latenza vera e che cosa cambierebbe con un'altra coda. Una
  correzione si prova sulla serata di ieri, non su un'altra serata.
- «Latenza misurata col cavo: X ms (mostrata Y)» nel registro a ogni «Misura».
- **Che build è**: il rapporto, il registro e ogni sessione della scatola nera dicono «0.3.0 (build N)», col numero dell'esecuzione
  della CI su GitHub. Prima c'era solo la versione, uguale per tutte: se una correzione c'era o no si deduceva.

**Verifiche.** `usb_latency_tests`: prova della scheda su sei tipi di scheda a piena e alta velocità, `BacklogMeter`, formato e ordine
degli eventi, coda piena, schede che non si svuotano in ogni scenario del §7z45, collegamento che cede e riavvio. `engine_tests`: il file
di una sessione vera del motore, scrittura mentre si suona, motore distrutto da acceso, limiti e pulizia. `BlackBoxTest` (JUnit): cosa
entra nel rapporto. `usb_replay` e `scatola_usb.py` girano in CI su `tests/host/scatola_esempio.txt`. ASan/UBSan e
TSan senza corse (GCC 13 dà falsi avvisi su `std::timed_mutex::try_lock_for`). Codice nativo compilato anche per arm64 con l'NDK della
build (r28c), senza avvisi. **Mai provato sul telefono.**

**Da vedere nel prossimo rapporto.** La riga «Prova della scheda» per H4 e Tascam; se le pause lunghe sono «senza un core» o «URB
consegnati in ritardo»; se stanno vicino ai messaggi MIDI.

## 7z47. Loop station: looper a 1 switch e switch di STOP — FATTO (16/12), da provare sul telefono

**Richiesta.** «Loop. È necessario un modo per fermarlo via midi.» Dopo il confronto coi looper in commercio (Boss RC-1,
RC-500, TC Ditto, Line 6, Kemper, Sheeran): «1 switch mode. Si può assegnare via midi dalla pagina impostazioni e non apre
la schermata loop. Quel tasto funzionerà da looper in modalità 1 switch restando nella pagina in cui si trova. Le
impostazioni sono quelle già salvate. Vanno modificate manualmente prima, ma è più comodo se si vogliono usare gli altri 3
pedali. 2. Loop station mode: come è ora ma con un tasto in più per lo stop, o comunque assegnabile ad un terzo switch.»

**Looper a 1 switch.**
- Nuova azione MIDI **«Looper 1 switch»** (MIDI learn nelle impostazioni, «Impara» nella pagina della loop station o un tasto
  della Performance, etichetta LOOPER, acceso mentre registra o suona). Il tasto lavora restando nella pagina in cui si è e
  usa le impostazioni salvate della loop station (metronomo e conteggio, Overdub / Un giro / Sostituisci, clic, volume,
  tenuta che cancella). Come i tasti LOOP, vale anche con la vista Performance aperta: gli altri tasti restano quello che
  sono.
- Gesti come Ditto e Boss RC-1, tutto alla pressione: **tocco** = rec, chiude il giro, apre o chiude l'overdub, dal fermo
  suona; **doppio tocco** (≤ 0,4 s fra le pressioni) = stop, e l'overdub aperto dal primo tocco si scarta (se il primo tocco
  aveva fatto partire il primo giro o il conteggio, si cancella: una pressione doppia per sbaglio non lascia niente);
  **tenuto 1 s** dopo un tocco che ha aperto un overdub = cancella l'ultimo overdub (se la tenuta è accesa nelle
  impostazioni); dopo un tocco a loop fermo = cancella il loop (suona finché si tiene, come sul Ditto); doppio tocco e tenuto
  = ferma e cancella. Program Change e tasti «a ogni messaggio»: solo tocco e doppio tocco.
- A pagina chiusa il motore della loop station si prepara al primo tocco (i primi 10 s di memoria subito) e torna a riposo,
  con la memoria liberata, quando il loop è vuoto da 1,5 s. Lo stato si vede dal ⟳ in alto (rosso, ambra, acceso, spento),
  che apre la pagina; una pagina aperta così non ferma il loop uscendo.
- Motore: `kCmdStopDiscard` (7) scarta l'overdub ancora in registrazione (uno già chiuso dal primo tocco resta, nella sua
  coda) e poi ferma come `kCmdStop`.

**Switch di STOP (loop station).** Terzo switch facoltativo, come REC/PLAY: si sceglie fra i tasti della pedaliera o con
«Impara», vale solo a pagina aperta. Predefinito: il primo tasto libero (né LOOP, né 1 switch, né REC/PLAY; con due soli
tasti nessuno); ✕ = nessuno (`ls_stop_key` = "none"). **Tocco** = stop subito, **tenuto 1 s** = cancella (come il pedale
STOP dei Boss). I tasti A, B, C… della scheda Switch dicono il ruolo («A = LOOP», «B = REC/PLAY», «C = STOP», «D = 1
SWITCH») e un tocco apre la scelta REC/PLAY o STOP (scegliere su un tasto il ruolo dell'altro sposta l'altro al predefinito).

**Come.** `OneSwitchKeys` e lo STOP in `LoopKeys` (puri, JUnit), `LoopSwitches.stopSwitch`; `LoopStation.midiOnePress`
(stato letto al tocco, motore pronto senza pagina), `midiStopPress`; `MidiActionKind.LOOP_ONE`; `MidiController`: secondo
router per lo STOP, i tasti 1 switch valgono nella Performance; pagina: righe STOP e 1 SWITCH, scelta del ruolo sui tasti.

**Verifiche.** `station_tests`: doppio tocco su un overdub appena aperto (scartato, si riparte col solo giro di base), su
uno appena chiuso (resta) e sul primo giro. JUnit 312 (gesti del 1 switch e dello STOP, scelta dello STOP, azione MIDI);
`check_strings`, `check_params`. Mai provato sul telefono.

**Da provare sul telefono.** Doppio tocco col tasto Bluetooth (0,4 s bastano?); tenuta a loop fermo; il ⟳ in alto come
spia; STOP tenuto; looper a 1 switch con la Performance aperta e gli altri tre tasti.

## 7z48. Profili di mattfig, 27 preset, tag «mattfig pack», avviso cassa (18/12)

- 32 profili NAM A2 di mattfig (uso gratuito, accordo con l'autore) in `assets/mattfig/`, cartella per ampli; 27 preset globali,
  uno per profilo con cassa.
- Testata o cassa lo dice il file (`metadata.gear_type`), non il nome. Caricando un profilo con cassa inclusa la IR del blocco
  NAM si spegne da sola, con un avviso.
- Libreria: «categoria» diventa «tag»; nuovo tag «mattfig pack».
- Installazione all'avvio, solo in aggiunta: preset con id fissi in fondo all'elenco; ciò che l'utente cancella non torna e il
  suono attuale non cambia.
- Prove: `NamGearTest`, `MattfigPackTest`.

## 7z49. Crash del 18-19/12 (Tab S6 Lite + UR22mkII): cupola della Board, MIDI USB, Activity ricreata — FATTO (19/12), da provare sul telefono

**Rapporto.** 19/12, Samsung SM-P613 (Galaxy Tab S6 Lite 2022, Android 14) con Steinberg UR22mkII col driver dell'app e
pedale Bluetooth FootCtrlPlus. 7 crash del thread principale in due giorni: tracce rimesse in chiaro con il mapping di R8
della build (stesso `r8-map-id`) e il suo retrace.

**1. Cupola dell'interruttore della Board (5 crash: `IllegalArgumentException: ending radius must be > 0`).**
`ChromeDome` disegna un `Brush.radialGradient` di raggio (lato/2 − 2 dp) × 1,5. Nella Board in orizzontale la cella era alta
120 dp; il riquadro classic (spia e ON/OFF, nome, tipo, valore, interruttore da 44 dp, margini) ne chiede circa 140 con il
testo al 100 %. Nella Column l'interruttore si misura per ultimo e prende quello che resta: circa 25 dp, cupola già più
piccola. Con il carattere di sistema ingrandito (circa 130 % in orizzontale, 170 % in verticale) restava sotto i 4 dp: raggio
≤ 0 e `RadialGradient` lancia l'eccezione a ogni disegno. Nel rapporto: 4 crash di fila all'avvio, poi l'app parte (tablet
girato), poi un crash in uso (la rotazione non ricrea l'Activity: ricompone).
*Fatto.* Guardia sul raggio in `ChromeDome` (sotto 4 dp niente cupola), in `Led` e nella manopola classic di `NeuKnob` (lato
0: niente disegno). `boardTileHeight(landscape)` in `BoardWidgets`: riquadro classic di 148 dp anche in orizzontale, più
69 dp × (fontScale − 1) per le quattro righe di testo; Minimal e Notte come prima (120 / 136 dp).

**2. MIDI della scheda USB (2 crash: `IllegalArgumentException: device does not exist: MidiDeviceInfo[…]`).** La UR22mkII si
staccava e si riattaccava in 1-2 s; quando `onDeviceAdded` arrivava sul thread principale, MidiService aveva già tolto il
dispositivo e `MidiManager.openDevice` lanciava l'eccezione (non passa `null` al callback).
*Fatto.* `openIfController`: `openDevice` dentro `runCatching`, una riga nel registro («MIDI: … non apribile (…): già
scollegato?»); il prossimo `onDeviceAdded` lo riapre. Il ramo Bluetooth (`openBluetoothDevice`) era già protetto.

**3. Activity ricreata dal pedale Bluetooth: 10-16 s senza suono.** FootCtrlPlus espone anche il servizio HID: quando si
collega, Android lo tratta come una tastiera e cambia `keyboard`, che non era in `configChanges`. Nel rapporto l'Activity è
ricreata 4 volte, sempre 4-9 s dopo il collegamento del pedale o l'accensione del Bluetooth. Il motore e la scheda presa dal
driver dell'app restavano vivi, ma la nuova Activity aveva `runningIn`/`runningOut` a 0 e un `UsbDriver` nuovo, senza la
scheda: il primo `onAudioDevicesAdded` (i dispositivi già presenti, che Android ripete alla registrazione del callback)
passava per «Scheda USB collegata con il motore acceso» e il motore ripartiva su USB-Audio di Android, che non vede la
scheda presa dal driver: tre giri di `ErrorInvalidState`, poi di nuovo il driver dell'app.
*Fatto.* `configChanges` con `keyboard|navigation`. Dispositivi, frequenza e tipo dell'avvio in `EngineSession` (oggetto
dentro `MainActivity`) e il driver USB dell'app in `UsbDriver.ofProcess`: tutti e due del processo, come il motore, così
restano quelli veri anche quando l'Activity si ricrea per altri motivi (lingua dell'app, carattere); all'avvio dell'Activity
`updateUsbStatus()`. Togliendo l'app dalle recenti `EngineGuardService` chiude anche il driver del processo
(`UsbDriver.releaseProcess`; `closeNow` sincronizzata, perché la chiama anche l'Activity). `devicesAtStart`: i dispositivi
presenti alla registrazione del callback non contano come schede appena collegate.

**Non toccato.** La UR22mkII che cade dal bus (19 volte; prima 28-32 errori EPROTO sull'ingresso, poi `ENODEV`, anche a
driver chiuso) è il collegamento elettrico: all'utente si consiglia di alimentarla dalla porta 5V DC. Il motore che si ferma
60 s dopo il passaggio in secondo piano (servizio non in primo piano) resta nella roadmap.

**Verifiche.** Kotlin compilato con la sola libreria standard, prima e dopo: nessun errore nuovo oltre a quelli dovuti ad
Android e Compose assenti. `check_strings.py`, `check_params.py`; la CI del push compila il Kotlin con Android vero ed esegue i
JUnit. Mai provato sul telefono.

**Da provare sul telefono.** Board in orizzontale con Classic M e F, carattere al 100 % e al massimo (cupola intera, niente
crash); pedale Bluetooth acceso col motore sul driver dell'app (niente «Chiusura dell'Activity», il suono non si ferma);
lingua dell'app cambiata col motore acceso (Activity ricreata, il motore resta sul driver); scheda staccata e riattaccata più
volte di fila (niente crash del MIDI).

## 7z50. Presa MIDI della scheda letta dal driver USB dell'app — FATTO (19/12), da provare sul telefono

**Problema.** Lo stesso utente del §7z49 (Tab S6 Lite + UR22mkII) ha collegato una pedaliera MIDI Commander alla presa MIDI IN
a 5 poli della scheda: l'app non riceveva niente. Per prendere la scheda il driver dell'app stacca snd-usb-audio
dall'interfaccia di controllo e il kernel chiude tutta la scheda ALSA, MIDI compreso. Android continua a elencare il
dispositivo MIDI della scheda (l'app lo apre e lo mostra come collegato), ma da lì non arriva più niente. Col driver di
Android la stessa presa funziona.

**Scelta.** La presa la legge l'app, con la stessa connessione USB del driver audio. `UsbMidiIn` prende l'interfaccia MIDI
Streaming (classe audio, sottoclasse 3, endpoint IN bulk o interrupt) e la legge da un thread con `bulkTransfer`, con
un'attesa di 200 ms. Il trasferimento sincrono resta fuori dalla coda degli URB che il driver nativo raccoglie con
`REAPURB` sullo stesso file: con `UsbRequest` il driver nativo potrebbe raccogliere i nostri. Il kernel non tiene bloccata
la scheda durante l'attesa, quindi gli URB dell'audio partono come prima. I pacchetti USB-MIDI (4 byte: presa e Code Index
Number, poi fino a 3 byte MIDI) diventano byte MIDI in `UsbMidi.toBytes` (puro, testato) e passano dallo stesso
decodificatore delle porte di Android (`MidiController.Rx`): stesse assegnazioni, stesso registro, «Ultimo messaggio»,
Performance e loop station. Tutte le prese di un endpoint finiscono in un solo flusso.

`UsbDriver` apre la presa dopo l'audio e la chiude prima dell'audio. Restituita per prima (con `releaseInterface`, che
ridà l'interfaccia al kernel), quando il motore restituisce quella di controllo snd-usb-audio rifà la scheda intera, presa
MIDI compresa. Restituita dopo, resterebbe senza driver fino al ricollegamento. Il driver è del processo (§7z49): l'Activity
aggancia il suo `MidiController` con `setMidiSink` (e lo sgancia in `onDestroy`), così con un'Activity ricreata la presa
passa al controller nuovo senza riaprire niente. Nell'elenco dei controller la presa si chiama «<scheda> · driver
dell'app» (USB). Il dispositivo MIDI di Android della stessa scheda, muto, resta aperto ma non si mostra finché la presa è
dell'app. Riconosciuto dal `UsbDevice` nelle proprietà del dispositivo MIDI. Funziona anche sui telefoni senza
`android.software.midi`.

Errori: dopo 10 errori immediati di fila si riprende l'interfaccia una volta (al più 3 volte). Un collegamento che cede può
far resettare la scheda e ridarla al kernel senza che risulti staccata (Tascam in USB 3, 16/12). Dopo 20 la lettura si
ferma con una riga nel registro; la scheda staccata la chiude comunque. Nel rapporto di diagnosi: «Presa MIDI della scheda:
<nome> · interfaccia, endpoint, pacchetti arrivati».

**Non fatto.** Uscita MIDI verso la scheda (l'app non manda MIDI). Una presa sola per scheda (la prima interfaccia MIDI con
un ingresso).

**Verifiche.** `UsbMidiTest` (8 casi, l'ultimo col `MidiParser` vero). Kotlin compilato con la sola libreria standard, prima
e dopo: nessun errore nuovo oltre a quelli dovuti ad Android assente. `check_strings.py`, `check_params.py`; la CI del push
compila il Kotlin con Android vero ed esegue i JUnit. Mai provato sul telefono.

**Da provare sul telefono.** Scheda con presa MIDI (UR22mkII, US-20x20…) sul driver dell'app, pedaliera sulla presa a
5 poli: messaggi in «Ultimo messaggio» e assegnazioni che scattano; suono senza buchi mentre si preme; scheda staccata e
riattaccata; Activity ricreata (lingua dell'app) con la pedaliera che continua a funzionare; scheda restituita ad Android
(driver dell'app spento) e presa MIDI che torna ad Android senza ricollegare la scheda.

## 7z51. Pad: «Mute on bypass» (22/12), da provare sul telefono

**Richiesta.** Un interruttore nelle impostazioni del Pad: l'ingresso resta bloccato finché il pedale non è attivo; il Pad
continua ad ascoltare. Per Latch e Moment.

- A Pad spento il pulito non passa; a Pad acceso tutto come prima (Dry, Effetto, Solo pad). Con «Solo pad»: spento = silenzio,
  acceso = solo il congelato. Rampa di 20 ms, la stessa del Dry: niente clic.
- Le code del congelato suonano anche a ingresso chiuso (rilascio del Moment, doppio tocco, cambio di preset).
- L'ascolto (anello e rivelatore d'attacchi) lavora sul segnale in ingresso: la cattura è identica.
- Parametri in coda `kPadMute` 358 e `kPadMute2` 359 (`PAD_MUTE`), spenti di serie: preset e backup di prima invariati.
- Sempre visibile (non serve lo split). In Auto è spento e fermo, scegliendo Auto si spegne, come «Solo pad».
- Vale solo con il Pad sulla Board: nascosto muterebbe la catena senza niente che lo mostri.
- Prove: `dsp_tests` [Mute on bypass].

## 7z52. Pagina «Global preset» — FATTO (23/12), da provare sul telefono

**Problema.** Nella finestra dei preset i nomi non si leggevano. Ogni riga teneva insieme numero, nome e quattro pulsanti
(↑ ↓ ✎ ✕), dentro un `AlertDialog`: su un telefono largo 360 dp al nome restavano 72 dp, una riga sola a 14 sp. In alto
c'era anche una spiegazione che non serviva.

**Scelta.** Una pagina a tutto schermo come la Libreria, con il nome al centro: 22 sp, circa 223 dp, fino a due righe pari
(`LineBreak.Heading`). I 27 preset del mattfig pack ci stanno tutti senza puntini. Il preset attivo è una targa di metallo
con la spia accesa, come nel resto dell'app, e la pagina si apre già lì. I comandi si vedono solo quando servono:

- tocco = carica (la pagina resta aperta); **⋮** = *Rinomina* ed *Elimina*, che chiede un secondo tocco nello stesso punto;
- tieni premuto = la riga si solleva e si sposta (vibrazione, le altre si fanno largo, i numeri si aggiornano, vicino ai bordi
  l'elenco scorre da solo). Prende il posto delle frecce ↑ ↓: con il mattfig pack volevano decine di tocchi;
- in basso *Salva nuovo* (finestra col nome, si scrive subito) e *Aggiorna attivo*, che risponde «✓ Aggiornato»: il messaggio
  dell'app resta dietro la pagina e non si vedrebbe.

Il numero resta il Program Change, e lo dice già la pagina MIDI. In orizzontale e sui tablet due colonne; sotto 480 dp di
altezza i due pulsanti salgono accanto al titolo. I preset del singolo effetto usano la stessa pagina senza numero, spia né
ordine; lì resta la riga «Non lo accende né lo spegne», che non si indovina guardando.

Il nome nuovo vale ovunque in italiano: barra della Board, pagina MIDI, rapporto di diagnosi. In inglese era già così.

**Dettagli.** `PresetStore.move` sposta di quanti posti si vuole e fa scorrere quelli in mezzo (prima scambiava due preset);
i preset degli altri effetti, che stanno nello stesso file, non si muovono. I conti dei posti sono in `DragSlots` (Kotlin
puro). L'altezza di una riga si calcola dal corpo del nome e non dall'interlinea: con i caratteri ingranditi Android fa
crescere di meno le misure grandi, e due righe di nome non ci sarebbero più state. Con un lettore di schermo il
trascinamento diventa due azioni, «Sposta su» e «Sposta giù».

**Verifiche.** App intera compilata con Compose, AndroidX e `android.jar` veri. La pagina è stata provata con Robolectric
e i font dell'app, guardando le immagini: 27 prove su tocco, menu, eliminazione in due tocchi, rinomina, salvataggio,
aggiornamento, trascinamento con scorrimento automatico, orizzontale, tablet, inglese su 320 dp, caratteri a 0,85, 1,3 e 1,5.
Con i caratteri ingranditi sono usciti due difetti, corretti prima del commit: riga troppo bassa per due righe di nome,
«Aggiorna attivo» tagliato. JUnit: 351 superati, 5 nuovi (`DragSlotsTest`, `presetSpostatoDiPiuPosti`). `check_strings.py`,
`check_params.py`. Mai provato sul telefono.

**Da provare sul telefono.** Tieni premuto e trascina, anche fino in fondo all'elenco; tastiera che si apre da sola con *Salva
nuovo* e *Rinomina*; un Program Change dalla pedaliera dopo aver spostato un preset; orizzontale.

## 7z53. Preset del mattfig pack: il profilo nudo — FATTO (23/12), da provare sul telefono

**Richiesta.** Ricontrollare profili e preset del mattfig pack, con piccole modifiche o preset nuovi se stanno meglio.
Sistemare «Edge» e la ritmica dei Pink Floyd, che erano brutti. In tutti i preset non lavorare sul Drive, cioè sul gain del
profilo NAM: «Devono essere profili nudi e crudi così come sono stati progettati».

Cambia due cose del §7z48: i preset e la regola «lo dice il file», che ora ha due eccezioni.

**Regola.** Il profilo suona com'è stato catturato: Drive e Volume del NAM a 0 dB, Boost e Drive spenti, IR del modello spenta
(la cassa è nella cattura), davanti all'ampli solo il Gate. EQ, compressore e ambiente stanno dopo l'ampli e solo dove servono.
L'Ingresso non è nel preset: è la taratura dello strumento. `MattfigPackTest` controlla tutto questo sull'indice vero.

**Cosa non andava** (misurato con il motore dell'app su PC, con frasi di chitarra registrata in diretta).

- 25 preset su 27 cambiavano il gain della cattura: Drive del NAM diverso da 0 in sette (da −8 a +3 dB), Boost davanti
  all'ampli in venti, compressore davanti in otto, pedale Drive nel basso. Nudi solo «Surf» e «Anni '80».
- «Pink Floyd · ritmica e arpeggi»: l'Hiwatt «HW DR Hot» a −8 dB di Drive usciva scuro e circa 7 dB più piano degli altri. A
  gain di serie si sporca sugli accordi forti: non è un profilo da ritmica pulita.
- «Edge»: la cattura «Acey30 TB MG» dell'AC30 è già satura e gli accordi si impastano. Fra le note e i prodotti di
  intermodulazione ci sono 8 dB; nelle catture di un Vox AC15 pulito usate come confronto sono 17-22.
- «JCM800 · hard rock più sporco» usava «RMonster MG DI»: il file si dice `amp_cab`, ma è una testata senza cassa. «Stealth
  Ch2 MG 412-2» si dice `amp` e la cassa ce l'ha. Gli altri 30 file dicono il vero.
- Caricare un preset riportava l'Ingresso a 0 dB. Riverberi «room» quasi muti, 23-27 dB sotto il suono diretto. «Shiva» con il
  delay a 420 ms invece di 409 (croma puntata a 110 BPM).

**Preset.** Ora sono 29, uno almeno per ogni profilo con la cassa; senza preset restano le cinque testate (DI).

- **2, «Pink Floyd · clean rhythm»**: passa a Sir Hedgie MG 212, il profilo più pulito del pacchetto. EQ, compressore
  leggero, chorus, nastro in croma puntata, plate.
- **6, «Edge · chime and dotted delay»**: passa a Royalish 1967 Low Gain 212, pulito e brillante (fra le note e i prodotti di
  intermodulazione circa 20 dB). Meno bassi, compressore leggero, delay digitale in croma puntata a 120 BPM ben in vista, hall.
- **28, «Edge · pushed AC30 and delay»** (nuovo): l'Acey30 di prima, nudo, per chi vuole il suono più sporco.
- **29, «Pink Floyd · arpeggios and phaser (HW 212)»** (nuovo): l'HW DR Hot a gain di serie, un po' di acuti, phaser lento.
- **4, «JCM800 hot-rod · dirtier hard rock»**: passa a Stealth Ch2 MG 412-2, la JCM800 modificata da Lee Jackson.
- EQ e compressore ci sono solo in 2, 6 e 29. Gli altri hanno solo ambiente, phaser o tremolo; 18, 21, 22 e 27 solo il gate.
- Nomi cambiati perché il boost non c'è più: 7 «Queen · May-style solo», 15 «Wizard · solo (amp lead boost)», 26 «Orange
  OR120 · warm '70s crunch». Sono tutti in inglese (§7z54) e stanno su due righe nella pagina «Global preset».
- Volume: su nove frasi la media di ogni preset resta entro 0,6 dB dalla mediana di tutti.

**Preset già installati.** Una copia mai toccata prende i valori nuovi con l'aggiornamento dell'app, al suo posto nell'elenco
(stesso Program Change). Una ritoccata e salvata, rinominata o cancellata resta com'è. Per riconoscere quelle intatte l'indice
porta i valori della versione di prima (`previous`). 28 e 29 si aggiungono in fondo.

**Codice.** `scripts/mattfig_pack.py` (nuovo) contiene i preset e riscrive `index.json`. `MattfigPack.PackPreset.renews` e
`MainActivity.installMattfigPack` rinnovano le copie intatte. `NamGear.CORRECTED` corregge i due file, riconosciuti dall'id
TONE3000. `Rig.apply`: un global preset senza l'Ingresso lo lascia com'è, scene comprese; quelli salvati dall'utente ce l'hanno
e lo portano con sé, come prima.

**Non toccato.** I suoni di fabbrica (`FactorySounds`) hanno ancora l'Ingresso a 0 dB. I profili restano in versione Lite: la Full
suona quasi uguale (scarti di 1-3 dB nello spettro) e costa circa quattro volte la CPU.

**Verifiche.** Spenti gli effetti dopo l'ampli, ogni preset dà gli stessi identici campioni del profilo caricato da solo;
prima succedeva in 2 casi su 27. App intera compilata con Kotlin, Compose e AndroidX veri; 357 JUnit, 6 nuovi.
Aggiornamento simulato su PC con il codice dell'app: preset intatti rinnovati, uno ritoccato, uno rinominato, uno
risalvato e uno cancellato rispettati. `check_params.py`, `check_strings.py`. Mai provato sul telefono né giudicato a
orecchio con una chitarra vera.

**Da provare sul telefono.** I due Edge e i tre Pink Floyd con la propria chitarra: quantità di delay, acuti, volume fra un preset
e l'altro. Aggiornamento sopra una versione con i preset vecchi: i nomi nuovi al posto giusto, i preset ritoccati uguali a prima.
Ingresso regolato, poi un preset del pacchetto: la regolazione resta.

## 7z54. Nomi dei preset sempre in inglese — FATTO (23/12), da provare sul telefono

**Richiesta.** «I nomi devono essere ovviamente tutti in inglese […] a prescindere dalla versione […] deve essere sempre tutto in
inglese per quanto riguarda i [preset].»

**Regola.** Ogni preset incluso nell'app ha un nome solo, in inglese, uguale in tutte le lingue: i 29 del mattfig pack, i 129 degli
effetti, i 3 suoni di serie. Il nome sta nel codice o in `scripts/mattfig_pack.py`, mai in `strings.xml`. Vale anche per i preset
che si aggiungeranno: `PresetNamesTest` ferma lettere accentate e parole italiane. I termini sono quelli delle pagine degli effetti
in inglese (dotted, tape, ramp up, dry, horn e drum). Un preset salvato senza scrivere il nome si chiama «Unnamed».

**Chi li ha già.** All'avvio un preset dell'app che porta ancora il nome italiano prende quello inglese; valori, posto nell'elenco e
Program Change non cambiano, anche se è stato ritoccato. Uno rinominato dall'utente resta com'è. Vale anche dopo il ripristino di
un backup vecchio.

**Codice.** `rig/PresetNames.kt` (nuovo): dal nome italiano a quello inglese, solo per gli id dell'app (`fx-`, `factory-`,
`mattfig-`). `PresetStore.renameAll` cambia tutti i nomi con una scrittura sola. In `MainActivity.installMattfigPack` il cambio
arriva dopo il rinnovo delle copie intatte, che si riconoscono dal nome di allora.

**Restano tradotti** i testi dell'interfaccia attorno ai preset (pulsanti, messaggi, «Scena 1»). Il file del modello incluso si chiama
ancora «Amp A2 (di serie).nam»: non è un preset, e i preset già salvati lo ritrovano con quel nome.

**Verifiche.** `check_strings.py`, `check_params.py`; confronto automatico fra nomi vecchi e nuovi (156 coppie, nessun doppione,
nessuna parola italiana, al massimo due righe nella pagina «Global preset»). Compilazione e JUnit nella CI. Mai provato sul
telefono.

**Da provare sul telefono.** Aggiornamento sopra una versione con i nomi italiani: elenco dei global preset e dei preset di un
effetto in inglese, numeri invariati, un preset rinominato a mano uguale a prima.

## 7z55. Manopole in un pannello del colore del pedale — FATTO (23/12), da provare sul telefono

**Richiesta.** «Vorrei che i potenziometri fossero contenuti all'interno di una tab che sia dello stesso colore del pedale di
quell'effetto. Per esempio, se il distorsore è verde, allora la tab dove sono contenuti i potenziometri sarà verde.»

**Com'è.** In ogni pagina di effetto le manopole, con valori ed etichette, stanno in un pannello smaltato dello stesso colore del
riquadro della Board: bordo nero, raggio del pedale (12 in Classic M, 8 in Classic F). Titolo, Preset, interruttore, tipi e
spiegazioni restano fuori. La pagina Amp non cambia. Aperta dalla Live, la pagina prende il colore che il pedale ha lì (il Chorus è
viola). EQ, Pad, IR e NAM parametrico hanno lo stesso grigio, come sulla Board.

**Scritte.** Scure (`#15110A`) su Comp, Chorus, Delay, Riverbero, EQ, Pad, IR e NAM parametrico; bianche sugli altri. Sempre piene,
contrasto almeno 4,5:1 (`KnobPanelTest`). Le miscele sono sui valori sRGB: il `lerp` di Compose scurisce di più.

**Spento.** Lo smalto si scurisce del 58 % e le manopole restano piene ma a luce bassa: con la trasparenza lo smalto ci passava
attraverso. Restano accese quelle che lavorano sempre: «Ingresso» del Gate e quelle del Pad. Una manopola esclusa da sola a pedale
acceso resta trasparente (45 %).

**Righe fisse.** Fino a 4 su una riga, poi 3+2, 3+3, 4+3, 4+4, 3+3+3; EQ parametrico 4+3+3+3; Pad 4, «Avanzate», 4. Se una scritta
non entra nella sua colonna la riga si ridivide secondo il bisogno e le scritte non si accavallano. Manopole da 104, 96, 80 o 72 dp
in verticale, 96, 92, 80 o 72 in orizzontale.

**NAM parametrico.** Le manopole del file e Ingresso/Uscita sono nello stesso pannello; gli interruttori a posizioni sono tasti e
stanno sopra, fuori dal pannello.

**Sistemati intanto.** Con «Copia su…» l'interruttore si schiacciava sui telefoni larghi 360 dp: tasti un po' più stretti; in
orizzontale, in quel caso, non c'è la scritta Acceso/Spento. «Drive / Saturazione» a 39 sp invece di 40, così entra.

**Codice.** `ui/KnobPanel.kt` (nuovo): `KnobPanel`, `KnobGrid`, `knobRows`, `knobSlots`, `panelColors`; `FxFrame` avvolge le
manopole; `NeuKnob` legge `LocalKnobPanel`. Le skin non più offerte (Minimal, Notte) non hanno il pannello.

**Non toccato.** I riquadri spenti della Board (scuriti del 28 %).

**Verifiche.** `check_strings.py`, `check_params.py`, conti di contrasto e posti rifatti a parte. Compilazione e JUnit nella CI. Mai
provato sul telefono.

**Da provare sul telefono.** Le 16 pagine accese e spente, in verticale e orizzontale; EQ parametrico e Delay con le etichette
lunghe; un effetto doppio con «Copia su…»; il Chorus aperto dalla Live.

## 7z56. Interfaccia orizzontale rifatta sui disegni di telefono e tablet — FATTO (23/12), da provare sul telefono

**Richiesta.** «Parte dal minimo, sale da sola è una descrizione da togliere da qualsiasi app. Per il resto scrivi il codice di tutto
e importalo nelle due repo.» I disegni sono le due tele aperte prima: telefono 780×360 e tablet 1280×800 (con la variante 960×600).

**Frase tolta.** «Parte dal minimo, sale da sola» non c'è più da nessuna parte. Non rimetterla, nemmeno dietro la «i».

**Verticale.** Resta com'era. Cambia solo il codice sotto: i pezzi che servono anche in orizzontale sono usciti dalle pagine.

**Orizzontale.** Interfaccia a parte, i file `ui/Wide*.kt`:

| Schermo | Disegno | Quando |
|---|---|---|
| Telefono | 780×360 | tutti gli altri casi |
| Tablet piccolo | 960×600 | altezza da 480 dp in su |
| Tablet | 1280×800 | se il disegno grande entra almeno all'84 % |

Il disegno scelto si ingrandisce in proporzione allo schermo vero (`WideFit`, `LocalDensity`), quindi nel codice ci sono le misure dei
disegni. Le barre di Android spariscono e tornano con uno strappo dal bordo; con due app affiancate restano.

**Cornice.** Barra laterale con le voci (Setup o Live) e targa di metallo in alto: accensione, accordatore, preset, modalità, CPU. La
targa cambia con la pagina: in Studio porta la sessione, nell'accordatore e nella loop station i loro comandi.

**Setup.** La Board è una fila sola che scorre di lato, con l'uscita ferma a destra. Tocco sul pedale = controlli, sulla cupola =
acceso o spento, tenuto premuto = si sposta. Telefono: i controlli prendono il posto della Board e la catena si stringe in alto.
Tablet: i controlli stanno sempre sotto. L'ordine della catena va da sinistra a destra e con lo split i due rami corrono uno sopra
l'altro. Preset: tutto lo schermo sul telefono, il corpo della pagina sul tablet. Amp: i due NAM affiancati (tablet) o a schede
(telefono); la Libreria resta aperta mentre si provano i file.

**Studio.** Con un brano: onda, loop, trasporto e i pannelli Tempo, Tonalità e Loop. Con una sessione: le tracce coi comandi di fianco
alle onde. Le immagini mute della base da YouTube stanno di fianco all'onda, «Video» le nasconde.

**Live.** Rig, Scene, Performance e Loop station. Sul telefono Editor e MIDI learn stanno nel ⋯ della targa.

**Accordatore.** Cromatico come in verticale. Telefono: la nota a sinistra e la scala in cent a destra, coi comandi (La4, Scala o
Strobo, muto) nella targa. Tablet: nota e scala a sinistra, comandi a destra. La diagnosi si apre toccando il titolo (telefono) o la
sua riga (tablet).

**Impostazioni.** Telefono e tablet piccolo: elenco delle sezioni a sinistra e una alla volta a destra. Tablet: tutte insieme su tre
colonne.

**Quello che nei disegni non c'era** è rimasto raggiungibile: video, metronomo, volume della base, compensazione del ritardo, chiudi
base e loop della sessione stanno nel ⋯ di Studio e si aprono in un riquadro a destra; le spiegazioni lunghe stanno dietro la «i».

**Differenze dai disegni.** Il buffer resta Auto e 1–4 burst: i valori 32–512 del disegno sono quelli del Mac, Android non li ha.

**Nuovo: «Accendi l'audio all'apertura dell'app»** (Impostazioni, c'è nei disegni). Spento di serie, entra nel backup (`auto_start`).
Parte 0,9 s dopo l'apertura, solo col permesso del microfono già dato e non dopo un'esecuzione finita male. Non parte se
ingresso e uscita sono microfono e cassa del telefono: fischierebbe.

**Codice.** `WideKit` misure e mattoni, `WideFrame` cornice e targa, `WideApp` quale pagina si vede; poi `WideBoard`, `WideFx`,
`WideChain`, `WideAmp`, `WideStudio`, `WideSettings`, `WideLive`, `WidePerform`, `WideLoop`, `WideTuner`. `LocalWide` è null in
verticale: i componenti comuni (`Neu*`) prendono da lì le misure. Tolto il parametro `landscape` dalle pagine. Testi nuovi:
35, in italiano e inglese.

**Verifiche.** Solo sintassi, `check_strings.py` e `check_params.py`. La compilazione la fa GitHub. Nessun APK. Mai provato su
un telefono o un tablet.

**Da provare.** Rotazione con l'audio acceso; le pagine sul telefono e sul tablet nelle due skin; trascinare pedali e scene; Studio con
una sessione di più tracce; la Performance coi tasti tenuti premuti; le finestre di dialogo (le barre di Android tornano un attimo).

## 7z57. Tutorial dentro l'app — FATTO (24/12), da provare sul telefono

**Richiesta.** Il tutorial dentro l'app e, nelle impostazioni, la possibilità di rivederlo: si apre, si sceglie la parte che si vuole
vedere e lo si chiude.

**Com'è.** Impostazioni › Tutorial › «Rivedi il tutorial» (in orizzontale sta in «Modalità e aspetto»). Si apre l'indice con gli 11
capitoli; un tocco apre il capitolo, la X torna all'indice e da lì chiude. Il tasto Indietro fa lo stesso. L'audio non si ferma.

**Da solo** si apre al primo accesso, anche a chi aggiorna, finché non lo si chiude o salta una volta (`tutorial_seen`). In quel caso
c'è «Salta» nell'indice e in ogni pagina: un tocco e si chiude. Aperto da Impostazioni «Salta» non c'è, resta la X.

**Codice.** `ui/TutorialScreen.kt`: una WebView sopra l'app con `assets/tutorial/it.html` o `en.html` (stringa `tutorial_page`).
Pagine e font arrivano dagli assets con `shouldInterceptRequest`; ogni altra richiesta prende 404, quindi niente rete. Se manca il
componente WebView di Android o il suo processo muore, il tutorial si chiude e l'app resta aperta. Le pagine le scrive
`docs/tutorial/generator/app.py`, che prende il posto delle tavole vecchie.

**Schermi.** Le pagine sono 390×844, quelle «In orizzontale» 780×360. Se lo schermo è nell'altro verso la schermata si rimpicciolisce
e il riquadro col testo le va accanto o sotto, a grandezza leggibile.

**Accordatore.** Le sue due pagine mostrano quello cromatico: la scala dei cent in «Accorda», La4 e «Silenzia l'uscita» in «Opzioni».

**Testi corretti.** «da left a right» in `perf_scan_hint` e `tremolo_hint_pan`; «La4» era fisso nell'accordatore, ora in inglese è
«A4» (`a4_name`).

**Verifiche.** Pagine rigenerate e controllate con `controlla.py` nelle due lingue, guardate in Chromium; `check_strings.py`,
`check_params.py`. Compilazione e JUnit nella CI.

**Da provare.** La comparsa dopo un aggiornamento, «Salta», la seconda apertura dell'app (non deve tornare), la rotazione a tutorial
aperto, il tasto Indietro, l'audio acceso mentre è aperto.

## 7z58. Pagina Amp in oro e argento, con le scritte intere — FATTO (24/12), da provare sul telefono

**Richiesta.** «La scritta Rimuovi non è perfettamente leggibile e in realtà non lo è nemmeno il nome del titolo del preset. Cerca di
rendere tutto più leggibile e più ordinato, ed inoltre, come abbiamo fatto per i pedali, anche questa tab deve avere il suo colore: in
Classic M dello stesso colore giallo oro, in Classic F dello stesso colore argento.» (screenshot della pagina Amp in orizzontale)

**Colore.** In orizzontale modello e IR stanno ognuno in un pannello di metallo, gli stessi toni dei pedali NAM della Board e delle targhe
della Live: oro in Classic M, alluminio in Classic F. Ogni pannello segue il suo interruttore: spento è scurito del 58 %, con le scritte
crema e le manopole a luce bassa. Senza IR il suo pannello è spento. Anche Collegamento e Normalizza sono pannelli di metallo. I comandi
sopra restano scuri. Contrasto delle scritte almeno 5,4:1 in ogni punto della sfumatura (`KnobPanelTest`).

**Scritte intere.** I quattro pulsanti sono larghi uguali, due per riga, in fila fra i due pannelli. Il nome del file è come nella
Libreria (`LibNames.clean`: senza estensione e trattini bassi): grande su una riga, i più lunghi su due o tre, più piccoli. Durante il
caricamento il pulsante dice «Attendi…», che ci sta. Non c'è più Acceso/Spento accanto all'interruttore: lo dice il colore.

**Ordine.** Le scelte (A2-Lite/Full, lunghezza della IR, serie/parallelo) sono su un binario come le schede, con la voce scelta in
metallo. La scheda del NAM aperto non ripete il nome del file: sta intero nel pannello; quella dell'altro lo mostra anche su due righe.
Nella riga dei dati il nome scritto nel modello compare solo se dice qualcosa in più del nome del file (`LibNames.repeats`), e la IR
ricampionata è «44,1 → 48,0 kHz» invece di «file 44,1 kHz → 48,0 kHz».

**Nome del preset.** Nella targa del telefono prende tutto lo spazio libero: da 22 a 26 sp, con «33 di 35» di fianco invece che sotto.
Un nome lungo si restringe e poi va su due righe. Prima le due righe erano più alte della casella: in Compose una riga di testo non è
mai più bassa del suo font (1,3 em Atkinson, 1,2 em Big Shoulders), anche con un'interlinea minore. Vale per i prossimi conti.

**Tablet.** Per ogni NAM due pannelli, modello sopra e IR sotto. Collegamento e Normalizza stanno in fondo anche sul tablet piccolo, che
non ha più la loro scheda.

**Libreria.** A sinistra il NAM che riceve i file è lo stesso pannello di metallo; l'altro resta scuro. Sul tablet i pulsanti non si
tagliano più e le manopole stanno sotto.

**Verticale.** Tutte le manopole del NAM (quelle del file parametrico, Drive, Volume e livello della IR) stanno in un solo `KnobPanel`
oro o argento, come nei pedali. Il resto della pagina non cambia.

**Codice.** `WideAmp.kt` rifatto (`AmpPanel`, `AmpHead`, `AmpKeys`, `AmpControls`, `LinkRow`, `SidePanel`, `TwinPanel`); in `WideKit.kt`
`fitLines`, `PageInk`, `WSegments`, e `WAmpPlate` con margini a scelta; `PlatePreset` in `WideFrame.kt`; `AmpScreen.kt`.

**Verifiche.** Sintassi, importazioni, tipi contro le firme di Compose riscritte a mano, `check_strings.py`, `check_params.py`,
contrasti. Disegnata nel browser coi font veri e le misure del codice, dopo aver controllato che la pagina vecchia disegnata così
coincidesse con lo screenshot. Compilazione e JUnit nella CI. Mai provata sul telefono.

**Da provare.** Le due skin; NAM 2 vuoto; IR spenta e tolta; un NAM parametrico; nomi lunghi; la Libreria; la pagina in verticale.

## 7z61. Preset: via i nomi di band e musicisti, via i tre «Amp A2», nuovo «Super Clean · shimmer» (24/12)

- I tre preset globali «Amp A2» non si creano più. Il modello A2 incluso si copia e si carica come prima ad app appena installata (`FactorySounds.start`).
- Pink Floyd → Pinky Fluid, Queen/May → Queentarist, Santana → San Tana, Mayer → Clean Pop Blues, Edge → Edge of Pop; tolti «Gilmour» e «Slash style».
- Gli id dei preset non cambiano; chi li ha già prende il nome nuovo (`PresetNames`). Chi ha già gli «Amp A2» li tiene: l'app non cancella preset installati.
- Nuovo `mattfig-30` «Super Clean · shimmer»: Royalish Ch2 1967 Low Gain 212, compressore leggero e riverbero Shimmer.
- Compilazione e test nella CI; mai provato su un telefono.

## 7z62. Tutorial: ultimo capitolo «Segnala un errore», e pulsante «Salva rapporto» — FATTO (24/12), da provare sul telefono

**Richiesta.** Come ultima parte del tutorial, un invito a mandare un rapporto in caso di errori e un grazie caldo a chi lo fa, perché
contribuisce a migliorare l'app.

**Com'è.** Capitolo 11, sempre l'ultimo; nell'indice sta in «Quando ti serve», nel colore del Reverb, e chiude la riga. Due pagine:
- «Qualcosa non va?»: Impostazioni, in fondo; «Salva rapporto» e la cartella; poi si allega a una segnalazione su GitHub. In questa copia
  «Invia rapporto» non ha un destinatario, quindi si segue la strada del README.
- «Grazie di cuore!»: il cavo «Il tuo rapporto» entra nell'INPUT di un ampli a valvole con sei manopole sopra le lettere di GRAZIE
  (THANKS in inglese: sei anche lì). All'apertura le valvole si scaldano e le manopole salgono a 10, una volta sola; con «riduci
  movimento» sono già ferme così.

**Pulsante.** In Impostazioni › Diagnosi «Salva rapporto di diagnosi» non ci stava accanto a «Invia rapporto» sotto i 392 dp circa e
finiva coi puntini. Ora è «Salva rapporto» (`save_report`), come negli avvisi d'errore; tolto `save_diagnostic_report`.

**Esempi.** Con i nomi del §7z61 nelle schermate del tutorial capitavano preset tagliati o su tre righe: ora si vedono «Clean Pop Blues»
e «JCM800 · classic rock».

**Verifiche.** `controlla.py` nelle due lingue; pagine guardate in Chromium in verticale e in orizzontale; `check_strings.py`,
`check_params.py`. Compilazione e JUnit nella CI.

**Da provare.** Le due pagine sul telefono, anche girato; il pulsante in italiano su uno schermo stretto.

## 7z63. Nome dell'app: NAM A2 Jam — FATTO (25/12)

**Cambiato.** L'app si chiamava «NAM A2 on Android». Nome nuovo sotto l'icona, nella barra in alto e nella targa in orizzontale, nel
percorso delle autorizzazioni, nel rapporto di diagnosi, nel commento delle registrazioni dell'accordatore, nel backup, nel tutorial
(rigenerato) e nei README. I video vanno in `Film/NAM A2 Jam`; quelli già salvati restano in `Film/NamA2OnAndroid`. L'APK della CI si
chiama `NamA2Jam-<versione>.apk`.

**Resta com'era.** Pacchetto `org.nama2.android`, quindi l'aggiornamento si installa sopra; progetto Gradle; numero di versione; note
delle release già uscite. I backup di prima si leggono ancora: il ripristino guarda solo `format` e `version`.

**Verifiche.** `check_strings.py`, `check_params.py`. Non compilato.
