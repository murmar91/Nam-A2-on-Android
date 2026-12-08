#!/usr/bin/env bash
# Scarica NeuralAmpModelerCore (motore A2) + Eigen in app/src/main/cpp/third_party/.
# Uso:  ./scripts/setup_deps.sh   (clona le versioni fissate in app/src/main/cpp/third_party/, ignorata da git)
# Se la cartella manca, CMake scarica le stesse versioni da solo alla prima build.
set -euo pipefail
cd "$(dirname "$0")/.."

# Rete di GitHub: ogni passo di rete si ripete fino a 6 volte, con attese crescenti (a volte un clone fallisce per un errore passeggero).
retry() {
  local n=1
  until "$@"; do
    if [ "$n" -ge 6 ]; then echo "Fallito dopo $n tentativi: $*" >&2; return 1; fi
    echo "Tentativo $n fallito, riprovo fra $((n * 10)) s…" >&2
    sleep $((n * 10)); n=$((n + 1))
  done
}
# clone che ripulisce la cartella se il tentativo precedente è rimasto a metà
clone() { # url tag dir
  rm -rf "$3"
  git clone --depth 1 --branch "$2" "$1" "$3"
}

URL="https://github.com/sdatkinson/NeuralAmpModelerCore.git"
TAG="v0.6.0"
DIR="app/src/main/cpp/third_party/NeuralAmpModelerCore"

if [ -f "$DIR/NAM/dsp.h" ]; then
  echo "NeuralAmpModelerCore già presente in $DIR"
else
  echo "Clono NeuralAmpModelerCore $TAG…"
  retry clone "$URL" "$TAG" "$DIR"
fi

echo "Inizializzo Eigen (submodule di NAM Core)…"
# gitlab.com (sede ufficiale di Eigen) dai server di GitHub a volte si blocca per 15 minuti e poi fallisce (28/10):
# si prova una volta sola lì, con un limite di tempo, poi si passa al mirror su GitHub (stesso identico commit).
EIGEN_MIRROR="https://github.com/eigen-mirror/eigen.git"
eigen_from_gitlab() {
  timeout 180 git -C "$DIR" submodule update --init --depth 1 Dependencies/eigen \
    || timeout 180 git -C "$DIR" submodule update --init Dependencies/eigen
}
eigen_from_mirror() {
  local sha
  sha=$(git -C "$DIR" ls-tree HEAD Dependencies/eigen | awk '{print $3}')
  [ -n "$sha" ] || return 1
  rm -rf "$DIR/Dependencies/eigen" && mkdir -p "$DIR/Dependencies/eigen"
  git -C "$DIR/Dependencies/eigen" init -q
  git -C "$DIR/Dependencies/eigen" remote add origin "$EIGEN_MIRROR"
  git -C "$DIR/Dependencies/eigen" fetch --depth 1 origin "$sha"
  git -C "$DIR/Dependencies/eigen" checkout -q FETCH_HEAD
}
if [ -f "$DIR/Dependencies/eigen/Eigen/Dense" ]; then
  echo "Eigen già presente"
else
  eigen_from_gitlab || { echo "gitlab.com non risponde: uso il mirror su GitHub…" >&2; retry eigen_from_mirror; }
fi
echo "Fatto."

# ---- Signalsmith Stretch + Linear (MIT): pitch shift e velocità del player ----
TP="app/src/main/cpp/third_party"
clone_tag() { # url tag dir
  if [ -d "$3/.git" ] || [ -f "$3/LICENSE.txt" ]; then echo "$3 già presente"; return; fi
  retry clone "$1" "$2" "$3"
}
clone_tag https://github.com/Signalsmith-Audio/signalsmith-stretch.git 1.4.0 "$TP/signalsmith-stretch"
clone_tag https://github.com/Signalsmith-Audio/linear.git 0.6.4 "$TP/signalsmith-linear"

# ---- Oboe (Apache 2.0): solo per i test su PC del motore (tests/host/engine_tests, con una scheda simulata). ----
# L'app usa Oboe come prefab di Gradle (gradle/libs.versions.toml): stessa versione.
if [ -f "$TP/oboe/include/oboe/Oboe.h" ]; then echo "$TP/oboe già presente"
else retry clone https://github.com/google/oboe.git 1.11.0 "$TP/oboe"; fi

# ---- NAM parametrici (.pnam e .nam parametrici): fork DLC86/NeuralAudio (MIT), commit fissato, con il suo NAM Core parametrico ----
# Il NAM Core del fork NON è un superset di v0.6.0 (manca parte del nostro): vive in una libreria condivisa a parte
# (app/src/main/cpp/pnam/), con simboli nascosti, così i due motori non si toccano.
PNAM_URL="https://github.com/DLC86/NeuralAudio.git"
PNAM_SHA="baf468ccc6864ea3e710cfd13194db4cdc65504d"
PNAM_DIR="$TP/NeuralAudio"
if [ -f "$PNAM_DIR/deps/NeuralAmpModelerCore/NAM/hypernet.h" ] && [ -f "$PNAM_DIR/deps/NeuralAmpModelerCore/Dependencies/eigen/unsupported/Eigen/FFT" ] && [ -f "$PNAM_DIR/deps/math_approx/include/math_approx/math_approx.hpp" ]; then
  echo "$PNAM_DIR già presente"
else
  fetch_pnam() {
    rm -rf "$PNAM_DIR" && mkdir -p "$PNAM_DIR"
    git -C "$PNAM_DIR" init -q
    git -C "$PNAM_DIR" remote add origin "$PNAM_URL"
    git -C "$PNAM_DIR" fetch --depth 1 origin "$PNAM_SHA" &&
    git -C "$PNAM_DIR" checkout -q FETCH_HEAD &&
    git -C "$PNAM_DIR" submodule update --init --depth 1 deps/NeuralAmpModelerCore deps/math_approx
  }
  retry fetch_pnam
  # Eigen del NAM Core parametrico: stesso commit di v0.6.0, dal mirror su GitHub (gitlab.com a volte si blocca)
  PNAM_NAM="$PNAM_DIR/deps/NeuralAmpModelerCore"
  esha=$(git -C "$PNAM_NAM" ls-tree HEAD Dependencies/eigen | awk '{print $3}')
  fetch_pnam_eigen() {
    rm -rf "$PNAM_NAM/Dependencies/eigen" && mkdir -p "$PNAM_NAM/Dependencies/eigen"
    git -C "$PNAM_NAM/Dependencies/eigen" init -q
    git -C "$PNAM_NAM/Dependencies/eigen" remote add origin "$EIGEN_MIRROR"
    git -C "$PNAM_NAM/Dependencies/eigen" fetch --depth 1 origin "$esha" &&
    git -C "$PNAM_NAM/Dependencies/eigen" checkout -q FETCH_HEAD
  }
  [ -n "$esha" ] && retry fetch_pnam_eigen
fi
echo "Dipendenze pronte."
