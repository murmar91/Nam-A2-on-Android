# Componenti di terze parti / Third-party notices

Il codice di questo repository è distribuito con licenza GPLv3 (vedi [`LICENSE`](LICENSE); fino alla v0.2.0 era MIT, vedi
[`LICENSE.MIT`](LICENSE.MIT)), tranne i file di terze parti elencati qui sotto, che restano sotto la loro licenza.

## Librerie scaricate dalla build (non nel repository)

- **NewPipeExtractor** (TeamNewPipe), GPLv3 — <https://github.com/TeamNewPipe/NewPipeExtractor>. Ottiene l'indirizzo dello stream audio
  di un video YouTube (basi da YouTube nel Player). È la ragione per cui l'app nel suo insieme è GPLv3. Sue dipendenze: nanojson
  (MIT), jsoup (MIT), Rhino (MPL 2.0), protobuf-javalite (BSD 3-Clause).
- **desugar_jdk_libs** (Google), GPLv2 con Classpath Exception — API di Java 17 su Android per NewPipeExtractor.

## File di terze parti presenti nel repository

### `app/src/main/assets/mattfig/` (profili «mattfig pack»)

32 profili NAM A2 di **mattfig** (<https://www.mattfig.com>), a uso gratuito, inclusi nell'app per accordo con l'autore.
Restano suoi: la licenza GPLv3 di questo repository non si applica ai file `.nam`. / 32 NAM A2 profiles by **mattfig**, free to
use, bundled by agreement with the author. They remain his: the repository's GPLv3 license does not apply to the `.nam` files.

### `app/src/main/assets/factory/amp_a2.nam`

Copia identica di `example_models/A2.nam` di [NeuralAmpModelerCore](https://github.com/sdatkinson/NeuralAmpModelerCore)
v0.6.0, usata come modello di serie dell'app.

```
MIT License

Copyright (c) 2023 Steven Atkinson

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

### Gradle Wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar`)

Gradle Wrapper, Apache License 2.0 (<https://www.apache.org/licenses/LICENSE-2.0>), © the original authors.

## Dipendenze scaricate alla compilazione (non nel repository)

Le scaricano `scripts/setup_deps.sh`, `scripts/fetch_fonts.sh`, CMake e Gradle; ognuna porta con sé il testo della sua
licenza e finisce nell'app compilata.

| Componente | Licenza |
|---|---|
| [NeuralAmpModelerCore](https://github.com/sdatkinson/NeuralAmpModelerCore) v0.6.0 (Steven Atkinson) | MIT |
| [Eigen](https://eigen.tuxfamily.org) (dentro NeuralAmpModelerCore) | MPL 2.0 |
| [nlohmann/json](https://github.com/nlohmann/json) (dentro NeuralAmpModelerCore) | MIT |
| [NeuralAudio](https://github.com/DLC86/NeuralAudio), fork per i NAM parametrici (Mike Oliphant), con il suo NeuralAmpModelerCore parametrico | MIT |
| [math_approx](https://github.com/Chowdhury-DSP/math_approx) (dentro NeuralAudio) | BSD 3-Clause |
| [Oboe](https://github.com/google/oboe) (Google) | Apache 2.0 |
| [Signalsmith Stretch](https://github.com/Signalsmith-Audio/signalsmith-stretch) e [Signalsmith Linear](https://github.com/Signalsmith-Audio/linear) | MIT |
| AndroidX, Jetpack Compose, CameraX (Google) | Apache 2.0 |
| Font Big Shoulders, Big Shoulders Stencil, Atkinson Hyperlegible Next | SIL Open Font License 1.1 |

I modelli `.nam` e le IR scaricati dagli utenti (per esempio da TONE3000) restano sotto la licenza dei loro autori.

## PayPal logo

`app/src/main/res/drawable-nodpi/paypal.png`: PayPal and the PayPal logo are trademarks of PayPal, Inc. Used only to mark the
«Support us» link; not covered by the licence of this project.
