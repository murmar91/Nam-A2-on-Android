# Design dell'interfaccia

Sorgente del design neumorfico ("Interfaccia neumorfica generale", skin **Minimal** e **Notte**) da cui è
stata scritta l'interfaccia Compose in `app/src/main/java/org/nama2/android/ui/`.

| Schermata | Verticale (390×844) | Orizzontale (844×390) |
|---|---|---|
| Rig – catena effetti | `Main.dc.html` | `landscape/RigLand.dc.html` |
| Modello NAM | `Amp.dc.html` | `landscape/AmpLand.dc.html` |
| Delay (skin Notte) | `Delay.dc.html` | `landscape/DelayLand.dc.html` |
| Compressore | `Comp.dc.html` | `landscape/CompLand.dc.html` |

`canvas.json` descrive la disposizione delle tavole. I file `.dc.html` sono tavole di un canvas di design in
HTML: qui servono come riferimento per misure, colori e testi.

## Token principali

| Token | Minimal | Notte |
|---|---|---|
| Sfondo | `#E6E9EF` | `#14161A` |
| Superficie | `#F1F3F8` | `#1B1E24` |
| Superficie variante | `#DDE2EA` | `#242830` |
| Accento (primary) | `#12A58A` | `#3EE0B9` |
| Testo (ink) | `#2B3138` | `#E6E1E5` |
| LED acceso (flash) | `#9FF2DB` | `#1FD1A5` |
| Ombra in rilievo | `5px 5px 12px #A3B1C680, -5px -5px 12px #FFF` | `5px 5px 12px #000000E6, -5px -5px 12px #FFFFFF2E` |

Font: **Inter** (testi) e **Barlow Semi Condensed** (etichette maiuscole, spaziatura 1,4), inclusi in
`app/src/main/assets/fonts/`. Raggi: pannelli 26, pedali 22, chip/pillole 18, manopole circolari.

## Differenze volute nell'app
- Navigazione a 5 voci (Rig, Ampli, Effetti, Player, Audio): Gate, Boost, Drive, EQ, Chorus, Phaser e
  Riverbero non avevano una pagina nel design; Delay e Compressore stanno nella pagina Effetti con il
  layout disegnato.
- Pedali: tocco = acceso/spento, pressione lunga = apre i controlli.
- Manopole logaritmiche per tempi e frequenze.
- La pagina **Player** (play-along) è stata progettata direttamente in codice con gli stessi componenti.
