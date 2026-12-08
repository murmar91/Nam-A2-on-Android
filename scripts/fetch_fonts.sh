#!/usr/bin/env bash
# Scarica da google/fonts (SIL OFL 1.1) in app/src/main/assets/fonts i font della tipografia «Palco» (DECISIONI §7z30),
# uguale in tutte le skin: Big Shoulders (titoli ed etichette), Big Shoulders Stencil (titoli delle pagine) e
# Atkinson Hyperlegible Next (testi). Sono font variabili. La CI lo esegue prima della build; se un file manca l'app usa
# il font di sistema più vicino.
set -euo pipefail
cd "$(dirname "$0")/.."
DEST=app/src/main/assets/fonts
G=https://raw.githubusercontent.com/google/fonts/main/ofl
mkdir -p "$DEST"
[ -s "$DEST/BigShoulders-Variable.ttf" ] || curl -fsSL "$G/bigshoulders/BigShoulders%5Bopsz,wght%5D.ttf" -o "$DEST/BigShoulders-Variable.ttf"
[ -s "$DEST/BigShoulders-OFL.txt" ] || curl -fsSL "$G/bigshoulders/OFL.txt" -o "$DEST/BigShoulders-OFL.txt"
[ -s "$DEST/AtkinsonHyperlegibleNext-Variable.ttf" ] || curl -fsSL "$G/atkinsonhyperlegiblenext/AtkinsonHyperlegibleNext%5Bwght%5D.ttf" -o "$DEST/AtkinsonHyperlegibleNext-Variable.ttf"
[ -s "$DEST/AtkinsonHyperlegibleNext-OFL.txt" ] || curl -fsSL "$G/atkinsonhyperlegiblenext/OFL.txt" -o "$DEST/AtkinsonHyperlegibleNext-OFL.txt"
# lo stencil non blocca la build: senza, i titoli delle pagine usano Big Shoulders pieno
if [ ! -s "$DEST/BigShouldersStencil-Variable.ttf" ]; then
  curl -fsSL "$G/bigshouldersstencil/BigShouldersStencil%5Bopsz,wght%5D.ttf" -o "$DEST/BigShouldersStencil-Variable.ttf" \
    || { rm -f "$DEST/BigShouldersStencil-Variable.ttf"; echo "Big Shoulders Stencil non scaricato: titoli in Big Shoulders"; }
fi
echo "Font scaricati in $DEST"
