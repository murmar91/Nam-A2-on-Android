# Driver USB dell'app — matrice di compatibilità (17/11/2026)

Che cosa gestisce il driver USB dell'app (`app/src/main/cpp/usbaudio/`), che cosa
prova il simulatore sul PC (`tests/host/FakeUsb.h`: prove del driver e `engine_tests`
qui; `FakeCard.h`, con i buffer interni della scheda, in `usb_latency_tests`) e che cosa è stato visto su un telefono vero. Le prove
sul PC non sostituiscono il telefono: il tempo del simulatore è virtuale e il kernel non c'è.

Legenda: **sì** = gestito e provato; **parziale** = gestito, ma provato solo in parte; **no** = non gestito o non provato.

## Schede

| Caratteristica | Driver | Simulatore (prova) | Telefono | Note |
|---|---|---|---|---|
| UAC1 piena velocità | sì | sì: H4n (ingresso sincrono o asincrono, 44,1/48 kHz, frequenza fissata dal pannello) | sì: S24, Tab A8 (Zoom H4n) | |
| UAC2 alta velocità | sì | sì: Tascam (20 canali, 1024 B), Scarlett 6i6 | sì: S24 (Tascam) | Tab A8: ENOSPC, limite del controller (vedi sotto) |
| UAC2 piena velocità | sì | sì: Scarlett a 12 Mbit/s | no | |
| UAC1 alta velocità | sì | parziale: solo la velocità dedotta dai descrittori | no | |
| UAC3 | no | — | — | messaggio «USB Audio Class 3 non gestita»; resta al driver di Android |
| Sincronizzazione asincrona | sì | sì (derive da −120 a +150 ppm) | sì | |
| Adattiva (uscita) e sincrona (ingresso) | sì | sì: H4n | sì | |
| Feedback esplicito | sì | sì: Tascam 0x85, valore sbagliato di +240 ppm, formati 16.16, per frame e 10.14 | sì | in duplex non si usa: l'uscita copia i pacchetti d'ingresso |
| Feedback implicito | sì | sì: Scarlett (nessun endpoint di feedback) | no | |
| Solo uscita, asincrona senza feedback | parziale | sì | no | frequenza nominale |
| Più altsetting, formato più piccolo | sì | sì: alt con 20/12/2 canali; scelta del formato col canale della chitarra | sì (Tascam) | |
| Endpoint da 1024 byte | sì | sì | sì: S24; no: Tab A8 (musb) | |
| Più transazioni per microframe (high-bandwidth) | sì | sì: 2 × 520 B | no | |
| Pacchetti ogni 2^n (bInterval 2-11) | sì | sì: ingresso a bInterval 2 e 5 (`Trimmed`), Q16 a 64 bit fino a bInterval 11 | no | |
| Schede mono, canali dispari | sì | sì: 1, 3, 5 canali | parziale: Cube Baby (percorso di Android) | |
| 16 bit, 24 bit in 3 o 4 byte, float a 32 bit | sì | sì | 24/3 sì (Tascam), 16 sì (H4n) | |
| Microfono a 16 kHz con uscita a 48 | sì (rifiuto) | sì: cuffia USB | no | resta al driver di Android, che converte |
| Clock multipli e selettore, feature unit | sì | sì: selettore interno/esterno | no | si segue il selettore; se la lettura fallisce, la prima sorgente |
| Clock che riporta la frequenza vecchia, clock non leggibile | sì | sì | no | la misura dei primi pacchetti dice quella vera |
| Frequenza diversa da quella chiesta (pannello) | sì | sì: all'avvio e, dal 17/11, a flusso avviato | sì: H4n all'avvio | a flusso avviato: stato 2, l'app riparte alla frequenza nuova |
| Frequenze 22,05 / 32 / 88,2 / 96 / 176,4 / 192 kHz | sì | sì | 44,1/48 sì | |
| Descrittori troncati o anomali | sì | sì: troncati ogni 7 byte, 3000 varianti con byte cambiati a caso (ASan/UBSan) | — | |
| Ingresso che parte muto, poi manda | sì | sì: 20 ms di pacchetti vuoti | sì | |
| Ingresso che non manda mai frame | sì | sì: errore dopo 3 s | no | |
| Ingresso che si ferma a flusso avviato | sì | sì: stato 2 dopo 3 s | no | |
| Pacchetti d'ingresso persi con errore | sì | sì: uno ogni 1000 e uno ogni 3 | sì (USB 3) | silenzio della durata attesa |
| Pacchetti vuoti con i frame nel successivo | sì | sì | no | copiati com'erano |

## Telefoni, tablet e controller

| Caratteristica | Driver | Simulatore (prova) | Telefono | Note |
|---|---|---|---|---|
| Controller con poca memoria per gli endpoint (musb, Tab A8) | parziale | sì: `maxEndpointPacket`, `maxAltPacket`, `maxQueuedUrbs` | sì: Tab A8 + Tascam = **incompatibile** | limite hardware: formato più piccolo, coda più corta, URB più piccoli, poi messaggio. Dal 17/11 il ripiego su Android non lascia il motore acceso e muto |
| Controller che salta microframe d'ingresso, audio unito al pacchetto dopo (Teclast + Scarlett) | sì (17/11) | sì: uno ogni 50-1000, 44,1/48/96 kHz, URB da 0,5-2 ms | **da provare** | pacchetto doppio abbinato a quello stimato |
| ...audio del microframe saltato perso | sì (17/11) | sì | **da provare** | silenzio al posto dei frame persi; al più 1-6 buchi all'inizio, poi la scorta sale |
| Controller che salta microframe d'uscita | **no** | sì (`pbSkipEvery`): eccessi di scorta | no | la scheda perde quell'audio; serve un rapporto per capire se capita. Dal 17/11 almeno nessun silenzio inventato dopo gli eccessi |
| Microframe saltati con `SyncMode::Trimmed` (bInterval diversi) | **no** | sì: l'uscita segue i frame ricevuti | no | già così prima del 17/11 |
| URB consegnati in ritardo o a gruppi, jitter | sì | sì: 1,5-5 URB di ritardo, jitter 0-12 microframe | parziale (misure d'arrivo nel rapporto) | scorta adattiva fino a 8 ms |
| EXDEV su tutti i pacchetti al primo avvio | sì (17/11) | sì | **da provare** (Teclast) | riconosciuto in 250 ms, interfaccia riattivata una volta; se non basta, messaggio «Il controller USB di questo dispositivo non riceve l'audio dalla scheda…» |
| ENOSPC a SET_INTERFACE (xHCI) o all'invio (musb, EHCI) | sì | sì | sì (Tab A8) | |
| EPIPE (stallo) a SET_INTERFACE | sì | sì: 1, 2, 3 stalli | sì (H4n su Tab A8) | due nuovi tentativi |
| Controller spento a flusso avviato (ESHUTDOWN) | sì | sì (17/11) | no | stato 2; il nuovo avvio fallisce subito col motivo |
| Invio di URB rifiutato per un attimo (ENOMEM) | sì (17/11) | sì | no | prima l'URB usciva dalla coda per sempre |
| Invii rifiutati per sempre (EPIPE) | sì | sì | no | stato 2 col motivo |
| Scheda staccata a flusso avviato e durante l'avvio | sì | sì | sì (S24) | |
| Pause del thread USB oltre la coda (S24: fino a 24 ms) | sì (16/12) | sì: `usb_latency_tests`, scheda simulata coi suoi buffer | **da provare** (S24 + H4: latenza cresciuta il 15/12) | il flusso si interrompe e la latenza dentro la scheda cambia: il driver riattiva i flussi e allunga la coda fino a 12 ms (DECISIONI §7z45) |
| Thread di AAudio che parte a coda già finita | sì (16/12) | sì: 2, 60 e 250 ms | **da provare** | flussi riattivati prima di cominciare; se la scheda non lo sopporta, avvio come prima |
| SoC con core diversi | sì | sì: maschere per Exynos 2400, Snapdragon 8 Gen 3, Dimensity 9300, Unisoc T618 | sì: S24, Tab A8 | thread sui core veloci |
| Kernel senza USBDEVFS_GET_SPEED (< 5.2) | sì | sì: Tascam, scheda con pacchetti piccoli, H4n | no | velocità dai descrittori e dal device qualifier |
| Thread in tempo reale da AAudio | sì | sì: LoopHost di prova e ripiego | sì: S24 | Android 8+ (AAudio caricato a runtime) |
| Android 12 / 14 / 16-17 | — | — | 12 (Teclast), 14 (Tab A8), 16-17 (S24) | Kotlin e AAudio non simulati |
| Hub USB | — | no | parziale (Tab A8 con e senza hub) | il rapporto non vede la topologia |
| Cavo USB 3 | — | parziale (pacchetti con errore) | sì: S24 + Tascam, errori EPROTO; il 16/12 collegamento caduto dopo 175 s | consiglio del cavo USB 2.0 nel registro e, se il collegamento cade, a schermo |
| Collegamento che cede e scheda resettata dal telefono, senza avviso di distacco | sì (16/12) | sì: `FakeCard::resetAtS` | **da provare** (S24 + Tascam in USB 3: ENODEV, poi EBUSY a ogni comando) | le interfacce si richiedono a ogni avvio; l'app riparte da sola dopo un secondo (DECISIONI §7z46) |
| Audio conservato dalla scheda mentre nessuno la legge, scheda che non si svuota alla riattivazione | sì (16/12) | sì: `BacklogMeter`, sei tipi di scheda | **da provare**: ogni avvio lo scrive nel rapporto | si comincia quando l'ingresso è tornato regolare (DECISIONI §7z46) |
| Molti avvii e arresti | sì | sì: 50 di fila col LoopHost, ASan senza perdite | no | |
| App in secondo piano | sì | — | parziale | dal 17/11 nessuna lettura del motore a motore spento |

## Righe ancora scoperte (da fare quando arrivano i rapporti)

1. Microframe d'uscita saltati dal controller: il simulatore lo mostra (eccessi), il driver non lo compensa. Rimedio
   possibile: con la coda dello specchio che cresce, unire due pacchetti d'ingresso in uno d'uscita.
2. `SyncMode::Trimmed` con pacchetti persi senza errore: l'uscita rallenta con l'ingresso e la scheda ne riceve meno.
3. Pause del thread USB sull'S24: dal 16/12 il driver ne corregge gli effetti (§7z45). La causa resta da capire: riga «Thread
   USB» con le fasi (attesa, invio, elaborazione), i cambi di core e le pause dopo la richiesta di affinità.
4. Hub, adattatori OTG e topologia: il rapporto non li vede; servirebbe `lsusb -t` o il registro del kernel.
5. UAC3 e schede in modalità del produttore (non class compliant): non gestite.
