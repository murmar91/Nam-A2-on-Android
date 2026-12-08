# Libreria condivisa "pnamrt": runtime dei NAM parametrici (fork DLC86/NeuralAudio, MIT) con il suo NAM Core parametrico.
# Inclusa dalla build Android (app/src/main/cpp/CMakeLists.txt) e dai test su PC (tests/host/CMakeLists.txt).
# Dipendenze in third_party/NeuralAudio (scripts/setup_deps.sh; commit fissato).
#
# Isolamento dal NAM Core v0.6.0 dell'app: visibilità nascosta, -Bsymbolic e solo le funzioni di PnamApi.h esportate.
set(PNAM_ROOT "${CMAKE_CURRENT_LIST_DIR}/../third_party/NeuralAudio" CACHE PATH "DLC86/NeuralAudio (commit fissato)")
if(NOT EXISTS "${PNAM_ROOT}/deps/NeuralAmpModelerCore/NAM/hypernet.h" OR
   NOT EXISTS "${PNAM_ROOT}/deps/NeuralAmpModelerCore/Dependencies/eigen/unsupported/Eigen/FFT" OR
   NOT EXISTS "${PNAM_ROOT}/deps/math_approx/include/math_approx/math_approx.hpp")
    message(STATUS "NeuralAudio (NAM parametrici) non trovato in ${PNAM_ROOT}: eseguo scripts/setup_deps.sh")
    execute_process(COMMAND bash "${CMAKE_CURRENT_LIST_DIR}/../../../../../scripts/setup_deps.sh" RESULT_VARIABLE _pnam_rc)
    if(NOT _pnam_rc EQUAL 0)
        message(FATAL_ERROR "scripts/setup_deps.sh non è riuscito a preparare NeuralAudio (NAM parametrici)")
    endif()
endif()

set(PNAM_NAM "${PNAM_ROOT}/deps/NeuralAmpModelerCore")
file(GLOB PNAM_NAM_SOURCES "${PNAM_NAM}/NAM/*.cpp" "${PNAM_NAM}/NAM/*/*.cpp")
set(PNAM_SOURCES
    "${PNAM_ROOT}/NeuralAudio/NeuralModel.cpp"
    "${PNAM_ROOT}/NeuralAudio/ParametricModel.cpp"
    ${PNAM_NAM_SOURCES}
    "${CMAKE_CURRENT_LIST_DIR}/PnamApi.cpp")

add_library(pnamrt SHARED ${PNAM_SOURCES})
set_target_properties(pnamrt PROPERTIES
    CXX_STANDARD 20 CXX_STANDARD_REQUIRED ON CXX_EXTENSIONS OFF
    CXX_VISIBILITY_PRESET hidden VISIBILITY_INLINES_HIDDEN ON POSITION_INDEPENDENT_CODE ON)
target_include_directories(pnamrt PUBLIC "${CMAKE_CURRENT_LIST_DIR}")
target_include_directories(pnamrt SYSTEM PRIVATE
    "${PNAM_ROOT}" "${PNAM_ROOT}/NeuralAudio"
    "${PNAM_NAM}" "${PNAM_NAM}/NAM" "${PNAM_NAM}/Dependencies/eigen" "${PNAM_NAM}/Dependencies/nlohmann"
    "${PNAM_ROOT}/deps/math_approx/include")
# Stesse definizioni di NeuralAudio/CMakeLists.txt del fork (percorso PNAM: NAM Core + A2 veloce, niente RTNeural né modelli interni statici).
target_compile_definitions(pnamrt PRIVATE
    NAM_SAMPLE_FLOAT DSP_SAMPLE_FLOAT BUILD_NAMCORE BUILD_PNAM NAM_ENABLE_A2_FAST NAM_A2_RING_MODE=1
    WAVENET_MATH=FastMath LSTM_MATH=FastMath DEFAULT_QUALITY_SCALE=1.0 DEFAULT_INPUT_DBU=12
    WAVENET_MAX_NUM_FRAMES=64 LAYER_ARRAY_BUFFER_PADDING=24
    EIGEN_MPL2_ONLY=1 EIGEN_NO_DEBUG=1 EIGEN_DONT_PARALLELIZE NDEBUG)
target_compile_options(pnamrt PRIVATE -O3 -ffast-math -fno-finite-math-only -fno-math-errno -fomit-frame-pointer -fexceptions -frtti -w)
target_link_options(pnamrt PRIVATE -Wl,-Bsymbolic -Wl,--exclude-libs,ALL)
if(ANDROID)
    target_link_options(pnamrt PRIVATE "-Wl,-z,max-page-size=16384") # pagine da 16 KB (obbligatorio su Google Play per Android 15+)
endif()
