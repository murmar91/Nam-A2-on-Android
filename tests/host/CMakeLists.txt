# Test su PC del motore audio (senza Android/Oboe).
#   cmake -S tests/host -B build-host -DCMAKE_BUILD_TYPE=Release && cmake --build build-host -j
#   ./build-host/dsp_tests app/src/main/cpp/third_party/NeuralAmpModelerCore/example_models/A2.nam
cmake_minimum_required(VERSION 3.22)
project(nam_player_host_tests LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

set(SRC_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../app/src/main/cpp")
set(NAM_CORE_DIR "${SRC_DIR}/third_party/NeuralAmpModelerCore" CACHE PATH "NeuralAmpModelerCore")
if(NOT EXISTS "${NAM_CORE_DIR}/NAM/dsp.h")
    message(FATAL_ERROR "Esegui prima scripts/setup_deps.sh (NeuralAmpModelerCore mancante)")
endif()

option(NAM_TESTS_SANITIZE "Compila con AddressSanitizer + UBSan" OFF)

file(GLOB NAM_SOURCES "${NAM_CORE_DIR}/NAM/*.cpp" "${NAM_CORE_DIR}/NAM/*/*.cpp")
# OBJECT library (non STATIC): i registri delle architetture NAM (A2 = SlimmableContainer) sono oggetti
# statici che si auto-registrano; da una .a il linker li scarterebbe e i modelli A2 non si caricherebbero.
add_library(nam_core OBJECT ${NAM_SOURCES})
target_include_directories(nam_core SYSTEM PUBLIC
    "${NAM_CORE_DIR}" "${NAM_CORE_DIR}/NAM" "${NAM_CORE_DIR}/Dependencies/eigen" "${NAM_CORE_DIR}/Dependencies/nlohmann")
target_compile_definitions(nam_core PUBLIC NAM_SAMPLE_FLOAT NAM_ENABLE_A2_FAST EIGEN_NO_DEBUG EIGEN_DONT_PARALLELIZE)
target_compile_options(nam_core PRIVATE -w)

# NAM parametrici: libreria condivisa a parte (fork DLC86/NeuralAudio), la stessa dell'APK
add_subdirectory("${SRC_DIR}/pnam" pnamrt_build)

add_executable(dsp_tests
    dsp_tests.cpp
    "${SRC_DIR}/engine/EffectChain.cpp"
    "${SRC_DIR}/engine/NamSlot.cpp"
    "${SRC_DIR}/engine/PnamVoice.cpp")
target_include_directories(dsp_tests PRIVATE "${SRC_DIR}")
target_link_libraries(dsp_tests PRIVATE nam_core pnamrt)
target_compile_options(dsp_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)

# ---- NAM parametrici: modelli veri di terzi (non nel repository: vedi pnam_tests.cpp), controlli, rampe, pedale, Lite/Full ----
add_executable(pnam_tests
    pnam_tests.cpp
    "${SRC_DIR}/engine/EffectChain.cpp"
    "${SRC_DIR}/engine/NamSlot.cpp"
    "${SRC_DIR}/engine/PnamVoice.cpp")
target_include_directories(pnam_tests PRIVATE "${SRC_DIR}")
target_link_libraries(pnam_tests PRIVATE nam_core pnamrt)
target_compile_options(pnam_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)

# ---- player play-along (non richiede NAM) ----
set(SS_STRETCH_DIR "${SRC_DIR}/third_party/signalsmith-stretch" CACHE PATH "Signalsmith Stretch")
set(SS_LINEAR_DIR "${SRC_DIR}/third_party/signalsmith-linear" CACHE PATH "Signalsmith Linear")
add_executable(player_tests player_tests.cpp "${SRC_DIR}/player/BackingPlayer.cpp")
target_include_directories(player_tests PRIVATE "${SRC_DIR}")
target_include_directories(player_tests SYSTEM PRIVATE "${SS_STRETCH_DIR}" "${SS_LINEAR_DIR}/include")
target_compile_options(player_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)
find_package(Threads REQUIRED)
target_link_libraries(player_tests PRIVATE Threads::Threads)

# ---- analisi del brano del Player: BPM, battiti, battere, tonalità, accordatura (non richiede NAM) ----
add_executable(analyzer_tests analyzer_tests.cpp "${SRC_DIR}/player/TrackAnalyzer.cpp")
target_include_directories(analyzer_tests PRIVATE "${SRC_DIR}")
target_compile_options(analyzer_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)

# ---- accordatore (non richiede NAM) ----
add_executable(tuner_tests tuner_tests.cpp "${SRC_DIR}/tuner/Tuner.cpp")
target_include_directories(tuner_tests PRIVATE "${SRC_DIR}")
target_include_directories(tuner_tests SYSTEM PRIVATE "${SS_LINEAR_DIR}/include")
target_compile_options(tuner_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)
target_link_libraries(tuner_tests PRIVATE Threads::Threads)

# ---- registrazione (WAV, registratore, sessione, latenza, esportazione con catena separata) ----
add_executable(rec_tests rec_tests.cpp
    "${SRC_DIR}/rec/WavFile.cpp" "${SRC_DIR}/rec/Recorder.cpp" "${SRC_DIR}/rec/SessionPlayer.cpp" "${SRC_DIR}/rec/Renderer.cpp"
    "${SRC_DIR}/engine/EffectChain.cpp" "${SRC_DIR}/engine/NamSlot.cpp" "${SRC_DIR}/engine/PnamVoice.cpp")
target_include_directories(rec_tests PRIVATE "${SRC_DIR}")
target_compile_options(rec_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)
target_link_libraries(rec_tests PRIVATE nam_core pnamrt Threads::Threads)

# ---- loop della sessione e giri registrati, passaggio dal Player alla sessione (§7z38; non richiede NAM) ----
add_executable(loop_tests loop_tests.cpp
    "${SRC_DIR}/rec/WavFile.cpp" "${SRC_DIR}/rec/Recorder.cpp" "${SRC_DIR}/rec/SessionPlayer.cpp" "${SRC_DIR}/player/BackingPlayer.cpp"
    "${SRC_DIR}/engine/Metronome.cpp")
target_include_directories(loop_tests PRIVATE "${SRC_DIR}")
target_include_directories(loop_tests SYSTEM PRIVATE "${SS_STRETCH_DIR}" "${SS_LINEAR_DIR}/include")
target_compile_options(loop_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)
target_link_libraries(loop_tests PRIVATE Threads::Threads)

# ---- loop station in memoria (§7z43; non richiede NAM) ----
add_executable(station_tests station_tests.cpp "${SRC_DIR}/engine/LoopStation.cpp" "${SRC_DIR}/rec/WavFile.cpp")
target_include_directories(station_tests PRIVATE "${SRC_DIR}")
target_compile_options(station_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)
target_link_libraries(station_tests PRIVATE Threads::Threads)

# ---- ponte d'ingresso con schede simulate (solo header) ----
add_executable(bridge_tests bridge_tests.cpp)
target_include_directories(bridge_tests PRIVATE "${SRC_DIR}")
target_compile_options(bridge_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)

# ---- latenza vera del driver USB dell'app dopo un'interruzione del flusso: driver vero, scheda simulata coi suoi buffer
#      interni (FakeCard.h, §7z45; non richiede NAM né Oboe) ----
add_executable(usb_latency_tests usb_latency_tests.cpp
    "${SRC_DIR}/usbaudio/UacDescriptors.cpp" "${SRC_DIR}/usbaudio/UsbAudioDevice.cpp" "${SRC_DIR}/usbaudio/UsbLog.cpp")
target_include_directories(usb_latency_tests PRIVATE "${SRC_DIR}")
target_compile_options(usb_latency_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)
target_link_libraries(usb_latency_tests PRIVATE Threads::Threads)

# ---- una sessione della scatola nera di un rapporto, ripetuta contro la scheda simulata (strumento di diagnosi, §7z46) ----
add_executable(usb_replay usb_replay.cpp
    "${SRC_DIR}/usbaudio/UacDescriptors.cpp" "${SRC_DIR}/usbaudio/UsbAudioDevice.cpp" "${SRC_DIR}/usbaudio/UsbLog.cpp")
target_include_directories(usb_replay PRIVATE "${SRC_DIR}")
target_compile_options(usb_replay PRIVATE -Wall -Wextra -Wno-unused-parameter)
target_link_libraries(usb_replay PRIVATE Threads::Threads)

# ---- motore completo con una scheda simulata al posto di Oboe/AAudio (serve il sorgente di Oboe: setup_deps.sh) ----
set(OBOE_DIR "${SRC_DIR}/third_party/oboe" CACHE PATH "Oboe (sorgente)")
if(EXISTS "${OBOE_DIR}/include/oboe/Oboe.h")
    add_executable(engine_tests engine_tests.cpp
        "${SRC_DIR}/engine/AudioEngine.cpp" "${SRC_DIR}/engine/BlackBox.cpp" "${SRC_DIR}/engine/DiagLog.cpp" "${SRC_DIR}/engine/EffectChain.cpp" "${SRC_DIR}/engine/LoopStation.cpp" "${SRC_DIR}/engine/Metronome.cpp"
        "${SRC_DIR}/engine/NamSlot.cpp" "${SRC_DIR}/engine/PnamVoice.cpp" "${SRC_DIR}/engine/PerfHint.cpp" "${SRC_DIR}/engine/MmapPolicy.cpp"
        "${SRC_DIR}/player/BackingPlayer.cpp" "${SRC_DIR}/rec/Recorder.cpp" "${SRC_DIR}/rec/Renderer.cpp"
        "${SRC_DIR}/rec/SessionPlayer.cpp" "${SRC_DIR}/rec/WavFile.cpp" "${SRC_DIR}/tuner/Tuner.cpp"
        "${SRC_DIR}/usbaudio/UacDescriptors.cpp" "${SRC_DIR}/usbaudio/UsbAudioDevice.cpp" "${SRC_DIR}/usbaudio/UsbLog.cpp"
        "${OBOE_DIR}/src/common/AudioStream.cpp" "${OBOE_DIR}/src/common/Utilities.cpp")
    target_include_directories(engine_tests PRIVATE "${SRC_DIR}" "${OBOE_DIR}/src" "${CMAKE_CURRENT_SOURCE_DIR}/stubs")
    target_include_directories(engine_tests SYSTEM PRIVATE "${OBOE_DIR}/include" "${SS_STRETCH_DIR}" "${SS_LINEAR_DIR}/include")
    target_compile_options(engine_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)
    set_source_files_properties("${OBOE_DIR}/src/common/AudioStream.cpp" "${OBOE_DIR}/src/common/Utilities.cpp"
        PROPERTIES COMPILE_OPTIONS "-w")
    target_link_libraries(engine_tests PRIVATE nam_core pnamrt Threads::Threads ${CMAKE_DL_LIBS})
    set(NAM_ENGINE_TARGET engine_tests)
else()
    message(STATUS "Oboe non trovato in ${OBOE_DIR}: engine_tests non compilato (scripts/setup_deps.sh)")
endif()

if(NAM_TESTS_SANITIZE)
    foreach(t nam_core dsp_tests pnam_tests player_tests tuner_tests rec_tests loop_tests station_tests bridge_tests usb_latency_tests usb_replay ${NAM_ENGINE_TARGET})
        target_compile_options(${t} PRIVATE -fsanitize=address,undefined -fno-omit-frame-pointer -O1 -g)
        target_link_options(${t} PRIVATE -fsanitize=address,undefined)
    endforeach()
else()
    # stessi flag di ottimizzazione dell'APK
    foreach(t nam_core dsp_tests pnam_tests player_tests tuner_tests rec_tests loop_tests station_tests bridge_tests usb_latency_tests usb_replay ${NAM_ENGINE_TARGET})
        target_compile_options(${t} PRIVATE -O3 -ffast-math -fno-finite-math-only -fno-math-errno)
    endforeach()
endif()

# ---- decisioni pure del motore: buffer automatico, ADPF, tentativi d'avvio (solo header) ----
add_executable(latency_tests latency_tests.cpp)
target_include_directories(latency_tests PRIVATE "${SRC_DIR}")
target_compile_options(latency_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)

# ---- convoluzione delle IR, lettura WAV, ricampionamento (solo header) ----
add_executable(ir_tests ir_tests.cpp)
target_include_directories(ir_tests PRIVATE "${SRC_DIR}")
target_compile_options(ir_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)

# ---- testo del ponte JNI: UTF-8 / Modified UTF-8 <-> UTF-16 (solo header) ----
add_executable(utf_tests utf_tests.cpp)
target_include_directories(utf_tests PRIVATE "${SRC_DIR}")
target_compile_options(utf_tests PRIVATE -Wall -Wextra -Wno-unused-parameter)

