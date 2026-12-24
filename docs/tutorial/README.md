# Tutorial dell'app

11 capitoli e 33 pagine, in italiano e in inglese. Nell'app: `app/src/main/assets/tutorial/it.html` ed `en.html`, aperti da
`ui/TutorialScreen.kt` (DECISIONI §7z57). Sono file generati: si cambia qui, non lì.

| Che cosa | Dove |
| --- | --- |
| Testi, ordine, comandi evidenziati | `generator/pagine.py` (ogni frase ha italiano e inglese affiancati) |
| Schermate in verticale e in orizzontale | `generator/schermate.py`, `generator/largo.py` |
| Pedali, manopole, targa, menu, colori | `generator/kit.py` |
| Indice e adattamento allo schermo nell'app | `generator/app.py` |

```
pip install playwright && playwright install chromium
bash scripts/fetch_fonts.sh          # i font servono per misurare
cd docs/tutorial/generator
python3 app.py                       # rifà le due pagine dell'app
python3 build.py                     # rifà le tavole del canvas in ../it e ../en (non stanno nel repo)
python3 controlla.py                 # sulle tavole: collegamenti, scritte tagliate, comandi coperti
```

Le scritte dentro le schermate arrivano da `res/values*/strings.xml`. Se cambia una schermata, un gesto o il nome di un comando,
va aggiornata la pagina che lo mostra e rilanciato `app.py`.

Regole: titolo di 1–3 parole, al massimo 3 passi, il numero del passo è quello segnato sullo schermo, «Avanti» sempre nello stesso
punto, la X torna all'indice.
