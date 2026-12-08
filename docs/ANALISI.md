# Analisi del progetto — 2 novembre 2026

## Motore audio — 7 novembre 2026: 44,1 kHz che gracchia (H4n, Tascam US-20x20)

Rapporto del 6/11 sera (S24, Android 16). Decisioni e numeri in `DECISIONI.md` §7p.

| Caso (rapporto) | Cosa succedeva | Causa | Intervento |
|---|---|---|---|
| S24 + H4n / Tascam US-20x20, 44,1 kHz | gracchiare forte, con i contatori puliti (0 buchi, 0 tagli, 0 xrun) | la scheda resta a 48 kHz: Android converte l'uscita 44,1 → 48 kHz nel percorso MMAP e Oboe l'ingresso 48 → 44,1 kHz; i contatori dell'app non vedono le conversioni | stream aperti alla frequenza vera della scheda (Android 14+ la riporta); il motore resta a 44,1 kHz e converte da sé (`RateConverter`, ~0,7 ms) |
| stessa sessione | phaser l'8 % più veloce a 44,1 kHz | passo dell'LFO contato dall'inizio di ogni blocco (blocchi da 89) | passo contato a cavallo dei blocchi |
| ingresso e uscita a frequenze diverse | il motore non partiva («frequenze diverse») | il motore voleva la stessa frequenza sui due stream | il motore converte l'ingresso |

**Perché il rapporto sembrava pulito.** Buchi, tagli e xrun misurano quanti campioni arrivano e quando, non come suonano: una conversione di frequenza difettosa a valle dell'app non lascia traccia nei contatori. La traccia c'era nel registro di AAudio (`AAudioFlowGraph` 44100 → 48000 sull'uscita, `FilterAudioStream` 48000 → 44100 sull'ingresso). Ora la pagina Audio e il rapporto dicono a che frequenza lavora la scheda e chi converte.

**Da provare sul telefono**: H4n e Tascam a 44,1 kHz; sotto «Motore» deve comparire «Scheda a 48000 Hz: l'app converte a 44100 Hz».

**Secondo rapporto (7/11, 13:28).** La conversione nel motore si è attivata come previsto (stream a 48 kHz, nessuna conversione di Android, contatori puliti) ma il suono gracchia ancora: la causa non era (solo) la conversione di Android. Sul PC lo stesso percorso, con modelli, IR ed effetti a 44,1 kHz e i blocchi del telefono, è pulito. Il motore ora misura dove nasce il difetto (riga «Segnale»: salti in ingresso, nella chitarra, all'uscita del motore e verso la scheda; CPU; xrun d'ingresso): `DECISIONI.md` §7q.


## Motore audio — 6 novembre 2026: schede non riconosciute, latenza diversa da telefono a telefono

Analisi del core audio (`AudioEngine`, scelta dei dispositivi, avvio) sui rapporti arrivati il 6/11. Decisioni e numeri in `DECISIONI.md` §7o.

| Caso (rapporto) | Cosa succedeva | Causa | Intervento |
|---|---|---|---|
| S24 + H4n, 48 kHz | un buco ogni ~40 s | deriva fra i clock d'ingresso e d'uscita della scheda (stima: ~50 ppm), mai compensata | ponte d'ingresso: deriva misurata dai timestamp e compensata con un interpolatore; copia identica quando non c'è |
| S24 + H4n / Pocket Master, 44,1 kHz | gracchiare, 5 % di callback senza ingresso | blocchi diversi (uscita 89, ingresso 96): la scorta oscilla di un blocco; il cuscinetto era deciso una volta, in blocchi; lo scarto dell'eccesso lasciava meno scorta del cuscinetto | scorta misurata all'avvio (prova di 60 ms) e controllata ogni 250 ms; nessuno scarto a blocchi |
| Xiaomi (Android 16) + EVO8 | avvio di 7 s; 28 ms di latenza; in «Latenza minima» 250 buchi al secondo | esclusivo che fallisce dopo 4 s a ogni avvio; percorso condiviso (uscita 192, ingresso 96, jitter); cuscinetto tolto anche lì | modo d'avvio ricordato per scheda; «Latenza minima» che parte dal minimo e sale da sola; buffer Auto |
| Xiaomi + EVO8 | nessun suono, nessuna registrazione | all'app arrivano solo zeri (registro di HyperOS): Android la silenzia o la scheda non manda audio sui canali aperti | avviso con il motivo (Android che silenzia l'app, segnale su un altro canale, solo zeri, nessun dato); canali IN1…IN8 con meter |
| S24 + Cube Baby | ingresso che non porta segnale | scheda mono a 48 kHz che si apre in 5 s; non si vede dall'app se il segnale manca | stesso avviso; flusso e silenzio digitale nel rapporto |
| H4n, cambio 44,1 → 48 kHz in 2 s | scheda sparita dal bus fino a ricollegarla | riapertura immediata a un'altra frequenza | 1,5 s di pausa sulle schede USB quando cambia la frequenza; scelte ripetute = un solo riavvio |
| Schede presentate da Android come «dock», tipi nuovi | non comparivano nell'elenco | elenco chiuso di tipi | si escludono solo i tipi che non servono mai; il dock è una scheda USB |
| Scheda collegata ma non registrata da Android | «non la vede» | corrente, modalità non class compliant, routing USB disattivato: prima dell'app | diagnosi dai descrittori USB e messaggio con cosa provare |
| Scheda collegata con il motore acceso | suono ancora sul telefono, oppure «scollegato» | la scelta cambiava solo nell'interfaccia | riavvio automatico sulla scheda |

**Latenza.** La parte dell'app è: buffer d'uscita + scorta d'ingresso. Con blocchi uguali in MMAP (S24 + H4n) resta come prima (+0,17 ms per l'interpolatore) in modalità normale e scende di ~1,6 ms in «Latenza minima»; con blocchi diversi o percorso condiviso è la minima che quella combinazione permette, misurata invece che stimata. Il resto (percorso USB, mixer di Android nel condiviso, scheda) non dipende dall'app: un telefono senza MMAP per l'USB resta sui 25-30 ms. La pagina Audio e il rapporto dicono ora quale percorso è in uso (esclusivo, condiviso MMAP, condiviso), la latenza stimata con l'ingresso e la deriva.

**Fuori dall'app.** Un `audioserver` che si blocca (H4n, 31/10), una scheda che chiede più corrente di quella del telefono, una scheda in modalità del produttore, l'impostazione «Disattiva routing audio USB», un'altra app che tiene il microfono: l'app ora lo riconosce e lo dice, ma non può ripararlo.

**Da provare sul telefono** (non verificabile qui): S24 + H4n a 48 e 44,1 kHz (deriva stimata e buchi a zero), Pocket Master, Xiaomi + EVO8 (secondo avvio veloce, «Latenza minima»), Cube Baby (avviso), collegamento della scheda a motore acceso, scheda non alimentata.


## In breve

- **Il motore audio è solido.** Il thread audio non usa lock e non alloca memoria. Modelli, IR, brano e sessione arrivano al thread audio senza lock, e il vecchio oggetto si libera solo dopo la conferma. I test sul PC coprono quasi tutto, anche con AddressSanitizer e ThreadSanitizer.
- **Le criticità vere stavano nell'app Android intorno al motore:** un crash a ogni avvio, possibili ANR, l'interfaccia su «acceso» senza suono, il backup che saltava. Le ho corrette (elenco sotto e in `DECISIONI.md` §7f).
- **Per la pubblicazione mancano soprattutto:** i file dei modelli conservati dall'app e l'invio del rapporto. L'inglese c'è dal 2/11 (`DECISIONI.md` §7g). Servono anche testi su privacy e dati e un controllo visivo automatico dell'interfaccia.

## Come l'ho fatta, e i limiti

- Ho letto tutto il codice nostro, circa 20.000 righe: motore C++, app e interfaccia Kotlin. Sono escluse le librerie esterne (NAM Core, Eigen, Signalsmith).
- Verifiche fatte:
  - 7 gruppi di test C++ sul PC, anche con AddressSanitizer e UBSan;
  - 50 test Kotlin;
  - compilazione di tutta l'app contro stub delle API Android.
- **Limiti.** Qui non c'è un telefono e non c'è l'SDK Android:
  - l'interfaccia l'ho valutata leggendo il codice, senza vederla;
  - la build completa la fa la CI;
  - nessuna correzione è stata provata sul telefono.

## Punti di forza

- **Tempo reale.** Niente lock, allocazioni o log nella callback. I parametri sono atomici, i numeri subnormali vanno a zero, c'è una sessione ADPF propria. Il carico CPU è misurato.
- **Diagnosi.** Ci sono il registro del motore e dell'app in un'unica sequenza, il segnalibro dell'operazione in corso e un sorvegliante a 12 s. Il rapporto completo include logcat e `ApplicationExitInfo`.
- **Schede USB.** L'avvio prova più modi in successione. Con una scheda scelta non ripiega in silenzio sul telefono. Una chiamata o la rimozione dell'app dalle recenti liberano la scheda.
- **File.** Le scritture sono atomiche (file temporaneo + rinomina), le take interrotte si recuperano, i file si scelgono senza permessi di archiviazione.
- **Test.** Ci sono test per effetti, player, registrazione, accordatore, latenza, IR e testo JNI, più l'allineamento automatico dei parametri fra C++ e Kotlin.
- **Interfaccia.** 4 skin, modalità Easy ed Esperto, layout verticale e orizzontale, descrizioni per TalkBack sui controlli principali.

## Criticità corrette oggi

| # | Problema | Effetto per chi usa l'app | Correzione |
|---|---|---|---|
| 1 | Brano del Player non più leggibile (permesso perso) | **L'app si chiudeva a ogni avvio**, perché il brano salvato si riapre da solo | Errore gestito, messaggio, brano dimenticato; il decoder non scambia più l'annullamento per un errore |
| 2 | Chiamate al motore dal thread principale (buffer, «Latenza minima», dimensione A2, chiusura del brano) | ANR («l'app non risponde») se si tocca durante un avvio lento: fino a ~10 s con la scheda che non risponde | Le chiamate vanno in background; il buffer legge l'ultima scelta e si riallinea dopo ogni avvio |
| 3 | Dopo qualche minuto in secondo piano Android ferma il servizio di guardia, che chiude l'audio | Al ritorno l'interfaccia diceva «acceso» ma non c'era suono | Il controllo periodico se ne accorge, salva un'eventuale take e riavvia al ritorno nell'app |
| 4 | Activity ricreata con il motore acceso | Pulsante su «spento» mentre l'audio suona | All'apertura l'interfaccia legge lo stato del motore |
| 5 | Canale, ingresso o uscita cambiati durante un avvio | La scelta restava solo nell'interfaccia | Il riavvio resta in coda e parte appena il motore è libero |
| 6 | Backup su Google Drive con le registrazioni (limite di 25 MB) | Oltre il limite Android non salva nulla, nemmeno preset e impostazioni | `files/rec` e i registri esclusi dal backup nel cloud; nel passaggio diretto a un telefono nuovo le registrazioni passano |
| 7 | Artefatti della CI conservati 90 giorni | Spazio esaurito: l'APK non si caricava più (1/11) | APK conservati 7 giorni, AAB 14 |
| 8 | Testo C++ → Kotlin in «Modified UTF-8» | Un modello con un'emoji nel nome faceva chiudere l'APK di debug; un percorso con un'emoji indicava il file sbagliato | Conversione UTF-8 ↔ UTF-16 fatta a mano (`jni/Utf.h`, con test) |
| 9 | File sbagliato scelto come modello | Messaggio tecnico in inglese | «Il file non è un modello .nam» |
| 10 | Scarico da TONE3000 | I cookie del sito andavano anche agli host di destinazione; qualsiasi pagina aperta nella finestra poteva consegnare un file | Reindirizzamenti seguiti a mano con i cookie giusti per ogni host; il ponte JavaScript accetta solo download partiti dall'app |
| 11 | IR caricata in uno slot senza modello | Non suonava, senza spiegazione | Pulsante attivo solo con un modello, testo che lo spiega |
| 12 | Due dispositivi con lo stesso nome (Galaxy Tab: due «Microfono interno») | La scelta finiva sempre sul primo | Nomi distinti « 2», « 3»…; il primo resta uguale |
| 13 | Manopole e cursori con TalkBack | Non si potevano regolare | Dichiarano l'intervallo: TalkBack li tratta come cursori (20 passi) |

## Criticità ancora aperte

- **Pagina Rec.** Avvio della registrazione e aggiornamento della sessione chiamano il motore dal thread principale. L'attesa massima è di 4 s se il motore è occupato, al limite dell'ANR. **Risolto (3/11, proposta 4):** i comandi al motore passano da una coda con un solo thread (`EngineQueue`); da provare sul telefono.
- **Cambio di IR mentre si suona.** Non c'è dissolvenza fra la vecchia e la nuova, quindi è possibile un breve scatto.
- **Modelli e IR da cartelle esterne.** Restano collegati con un permesso di Android. Se il permesso si perde (file spostato, cambio di telefono), il preset non li trova. Oggi c'è un messaggio, nessun crash.
- **Activity ricreata.** Ricarica modelli e IR anche se il motore li ha già: è uno spreco di qualche secondo, non un errore.
- **Lettura dello stato ogni 100 ms anche in secondo piano.** Consuma un po' di batteria.
- **Messaggi a comparsa.** Lo stesso messaggio due volte di fila non ricompare.
- **Bersagli di tocco piccoli.** Chip 36 dp, interruttori 30 dp, contro i 48 dp consigliati da Android. Va deciso insieme all'aspetto (proposta 9).
- **Artefatti vecchi della CI.** Occupano ancora lo spazio finché non scadono. Si possono cancellare subito (serve il tuo ok).

## Proposte

Fatica stimata: S = poche ore, M = uno o due giorni, L = più giorni.

### Alta priorità — prima della pubblicazione

1. ~~**Inglese, e struttura per altre lingue**~~ **Fatto il 2/11** (§7g): 645 testi in `values/` (inglese) e `values-it/`, scelta lingua dell'app in Android 13+. Resta da fare a mano: guardare sul telefono che le etichette inglesi (più lunghe o più corte) stiano nei chip e nelle schede; tradurre i testi di presentazione e le immagini; altre lingue si aggiungono con un `values-xx/strings.xml` e una riga in `locales_config.xml`.
2. ~~**Copiare modelli e IR nella memoria dell'app al caricamento**~~ Fatto il 3/11 (§7h): copia nella libreria dell'app, elenco per ricaricare, alias per i preset già salvati. Resta da provare sul telefono: preset vecchi con file spostato, archivi con IR da TONE3000.
3. ~~**«Invia rapporto»**~~ Fatto il 3/11 (§7h).
4. ~~**Un unico thread per i comandi al motore** (M).~~ **Fatto (3/11).** Toglie gli ANR rimasti, mette in fila avvio, arresto, modelli e sessione, e alleggerisce `MainActivity`.
5. ~~**Testi su privacy e dati**~~ Fatto il 3/11 (non inclusi in questa copia).
6. **Nome definitivo e icona.**

### Media priorità — esperienza d'uso

7. **Latenza reale misurata** (giro completo) nella pagina Audio, con un consiglio automatico sul buffer, e una prova di compatibilità al primo avvio (M). Il Galaxy Tab ha mostrato quanto cambia da un dispositivo all'altro. **In parte fatto il 6/11** (§7o): buffer automatico ricordato per scheda, latenza stimata con l'ingresso, percorso in uso nella pagina Audio; resta la misura del giro completo fuori dalla pagina Rec.
8. **Primo avvio guidato** (S–M): collega la scheda → permesso → Avvia → scegli un suono. Easy come modalità iniziale per chi non conosce NAM.
9. **Bersagli di tocco da almeno 48 dp** senza cambiare il disegno, cioè con un'area di tocco più grande del controllo (S). Utile sul palco.
10. **Manopole più precise** (S–M):
    - regolazione fine tenendo premuto;
    - valore da digitare;
    - leggera vibrazione a 0 dB e al centro.
11. **Tablet** (M): due colonne sugli schermi grandi, con la Board accanto alla pagina dell'effetto.
12. **IR** (S–M): dissolvenza al cambio, elenco delle IR recenti, IR stereo in seguito.
13. **Esportare e importare un suono** (M): un solo file con preset, modelli e IR, da condividere.
14. **Suonare a schermo spento** (M), con un servizio in primo piano di tipo «microfono». Molti lo chiedono, ma Google vuole una giustificazione nella scheda dell'app.

### Bassa priorità — qualità del codice e della CI

15. **Dividere `MainActivity` (1.250 righe) e `RecordingController` (900)** in motore, dispositivi, preset e file, con un ViewModel che sopravvive alla ricreazione (M–L).
16. **Fotografie automatiche dell'interfaccia in CI** (Roborazzi o Paparazzi) per le 4 skin, in verticale e orizzontale (M). Oggi l'interfaccia la vedi solo tu sul telefono.
17. **Android Lint in CI** per accessibilità, risorse e API, più un controllo di stile Kotlin (S).
18. **CI: caricare solo l'APK di release**, la debug a richiesta (S).
19. **Lettura dello stato più lenta in secondo piano** (2 al secondo) (S).

## Da provare sul telefono

- Chiudere il brano del Player e aprirne subito un altro: la nuova coda deve mantenere l'ordine.
- Lasciare l'app in secondo piano più di qualche minuto col motore acceso e tornare: messaggio e riavvio automatico.
- Cambiare buffer e «Latenza minima» mentre l'audio parte: nessun blocco, valore giusto alla fine.
- Cambiare il canale IN1/IN2 durante un avvio: riavvio in coda.
- Modello con un'emoji nel nome (APK di debug).
- Scarico da TONE3000 con accesso al sito, sia file singolo sia zip.
- TalkBack sulle manopole.
- La build della CI, perché i file XML del backup e le API usate li controlla solo la CI.
