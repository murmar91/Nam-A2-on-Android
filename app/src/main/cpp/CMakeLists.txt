cmake_minimum_required(VERSION 3.22.1)
project(namplayer LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
if(POLICY CMP0169)
    cmake_policy(SET CMP0169 OLD) # FetchContent_Populate() senza add_subdirectory
endif()

# ------------------------------------------------------------------------------------------------
# NeuralAmpModelerCore (motore di inferenza ufficiale NAM, MIT) — v0.6.0, supporto A2 + fast-path.
# Preferito come submodule git in third_party/; in mancanza viene scaricato automaticamente.
# ------------------------------------------------------------------------------------------------
set(NAM_CORE_TAG "v0.6.0")
set(NAM_CORE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/NeuralAmpModelerCore")

if(NOT EXISTS "${NAM_CORE_DIR}/NAM/dsp.h" OR NOT EXISTS "${NAM_CORE_DIR}/Dependencies/eigen/Eigen/Core")
    message(STATUS "NeuralAmpModelerCore non trovato in third_party/: download ${NAM_CORE_TAG}")
    if(POLICY CMP0169)
        cmake_policy(SET CMP0169 OLD) # consente FetchContent_Populate() senza add_subdirectory
    endif()
    include(FetchContent)
    FetchContent_Declare(namcore
        GIT_REPOSITORY https://github.com/sdatkinson/NeuralAmpModelerCore.git
        GIT_TAG        ${NAM_CORE_TAG}
        GIT_SHALLOW    TRUE
        GIT_SUBMODULES "Dependencies/eigen")
    FetchContent_GetProperties(namcore)
    if(NOT namcore_POPULATED)
        # Non usiamo FetchContent_MakeAvailable: il CMakeLists di NAM non supporta Android.
        FetchContent_Populate(namcore)
    endif()
    set(NAM_CORE_DIR "${namcore_SOURCE_DIR}")
endif()

file(GLOB NAM_SOURCES
    "${NAM_CORE_DIR}/NAM/*.cpp"
    "${NAM_CORE_DIR}/NAM/*/*.cpp")

# Flag di ottimizzazione applicati SEMPRE (anche nelle build Debug dell'APK):
# un modello NAM compilato a -O0 non gira in tempo reale.
set(NAM_OPT_FLAGS -O3 -ffast-math -fno-finite-math-only -fno-math-errno -fomit-frame-pointer -fexceptions -frtti)

# OBJECT library (non STATIC): i registri delle architetture NAM (A2 = SlimmableContainer) sono oggetti
# statici che si auto-registrano; da una .a il linker li scarterebbe e i modelli A2 non si caricherebbero.
add_library(nam_core OBJECT ${NAM_SOURCES})
set_target_properties(nam_core PROPERTIES POSITION_INDEPENDENT_CODE ON) # linkata dentro una .so
target_include_directories(nam_core SYSTEM PUBLIC
    "${NAM_CORE_DIR}"
    "${NAM_CORE_DIR}/NAM"
    "${NAM_CORE_DIR}/Dependencies/eigen"
    "${NAM_CORE_DIR}/Dependencies/nlohmann")
target_compile_definitions(nam_core PUBLIC
    NAM_SAMPLE_FLOAT          # inferenza in float32 (NEON 4 lane), niente double
    NAM_ENABLE_A2_FAST        # kernel A2 scritti a mano (Lite/Full) invece del percorso Eigen generico
    EIGEN_NO_DEBUG
    EIGEN_DONT_PARALLELIZE
    NDEBUG)
target_compile_options(nam_core PRIVATE ${NAM_OPT_FLAGS} -w -fvisibility=hidden -fvisibility-inlines-hidden)

# ------------------------------------------------------------------------------------------------
# NAM parametrici (.pnam): libreria condivisa a parte (fork DLC86/NeuralAudio, MIT, con il suo NAM Core parametrico).
# Vedi pnam/CMakeLists.txt: simboli nascosti, nessun conflitto con NeuralAmpModelerCore v0.6.0 qui sopra.
# ------------------------------------------------------------------------------------------------
add_subdirectory(pnam)

# ------------------------------------------------------------------------------------------------
# Oboe (prefab AAR da Google Maven, vedi app/build.gradle.kts)
# ------------------------------------------------------------------------------------------------
find_package(oboe REQUIRED CONFIG)

# ------------------------------------------------------------------------------------------------
# Signalsmith Stretch 1.4.0 + Signalsmith Linear 0.6.4 (MIT, header-only): pitch/velocità del player.
# In third_party/ tramite scripts/setup_deps.sh; in mancanza vengono scaricati automaticamente.
# ------------------------------------------------------------------------------------------------
set(SS_STRETCH_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/signalsmith-stretch")
set(SS_LINEAR_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/signalsmith-linear")
if(NOT EXISTS "${SS_STRETCH_DIR}/signalsmith-stretch.h" OR NOT EXISTS "${SS_LINEAR_DIR}/include/signalsmith-linear/stft.h")
    include(FetchContent)
    FetchContent_Declare(ssstretch GIT_REPOSITORY https://github.com/Signalsmith-Audio/signalsmith-stretch.git
        GIT_TAG 1.4.0 GIT_SHALLOW TRUE)
    FetchContent_Declare(sslinear GIT_REPOSITORY https://github.com/Signalsmith-Audio/linear.git
        GIT_TAG 0.6.4 GIT_SHALLOW TRUE)
    FetchContent_GetProperties(ssstretch)
    if(NOT ssstretch_POPULATED)
        FetchContent_Populate(ssstretch)
    endif()
    FetchContent_GetProperties(sslinear)
    if(NOT sslinear_POPULATED)
        FetchContent_Populate(sslinear)
    endif()
    set(SS_STRETCH_DIR "${ssstretch_SOURCE_DIR}")
    set(SS_LINEAR_DIR "${sslinear_SOURCE_DIR}")
endif()


add_library(namplayer SHARED
    engine/AudioEngine.cpp
    engine/LoopStation.cpp
    engine/Metronome.cpp
    engine/BlackBox.cpp
    engine/DiagLog.cpp
    engine/EffectChain.cpp
    engine/NamSlot.cpp
    engine/PnamVoice.cpp
    engine/PerfHint.cpp
    engine/MmapPolicy.cpp
    player/BackingPlayer.cpp
    player/TrackAnalyzer.cpp
    rec/Recorder.cpp
    rec/Renderer.cpp
    rec/SessionPlayer.cpp
    rec/WavFile.cpp
    tuner/Tuner.cpp
    usbaudio/AAudioHost.cpp
    usbaudio/UacDescriptors.cpp
    usbaudio/UsbAudioDevice.cpp
    usbaudio/UsbfsTransport.cpp
    usbaudio/UsbLog.cpp
    jni/JniBridge.cpp)

target_include_directories(namplayer PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}")
target_include_directories(namplayer SYSTEM PRIVATE "${SS_STRETCH_DIR}" "${SS_LINEAR_DIR}/include")
target_compile_options(namplayer PRIVATE ${NAM_OPT_FLAGS} -Wall -Wextra -Wno-unused-parameter -fvisibility=hidden)
# dl: il driver USB carica AAudio a runtime (AAudioHost)
target_link_libraries(namplayer PRIVATE nam_core pnamrt oboe::oboe log android dl)
target_link_options(namplayer PRIVATE
    "-Wl,--gc-sections"
    "-Wl,-z,max-page-size=16384") # pagine da 16 KB (obbligatorio su Google Play per Android 15+)
