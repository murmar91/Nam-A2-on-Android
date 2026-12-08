// PnamApi.h — interfaccia C della libreria condivisa "pnamrt" (NAM parametrici: .pnam e .nam parametrici).
//
// Perché una libreria a parte: il NAM Core del fork DLC86/NeuralAudio (parametrico) non è un superset del v0.6.0 che usa
// il resto dell'app (manca parte di v0.6.0), ma definisce gli stessi simboli `nam::`. Dentro una libreria condivisa con
// visibilità nascosta e -Bsymbolic i due motori non si vedono: qui passano solo queste funzioni.
//
// Concorrenza: ogni PnamModel è usato da un solo thread alla volta. pnam_create/pnam_destroy/pnam_prepare/pnam_metadata_json
// girano sul thread di controllo; pnam_set_controls e pnam_process sul thread audio (nessuna allocazione se i valori sono validi).
#pragma once

#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

#if defined(__GNUC__)
#define PNAM_API __attribute__((visibility("default")))
#else
#define PNAM_API
#endif

typedef struct PnamModel PnamModel;

/// 1 se il testo JSON di un file è un modello parametrico (dall'architettura), 0 altrimenti. Veloce, nessun modello costruito.
PNAM_API int pnam_sniff(const char* json, size_t len);

/// Costruisce il modello (thread di controllo). lite=1: rete Lite se il file la contiene (altrimenti l'unica). maxBlock: frame
/// per chiamata di process (blocchi più lunghi vengono spezzati). Ritorna NULL e scrive il motivo in err.
PNAM_API PnamModel* pnam_create(const char* json, size_t len, int lite, int maxBlock, char* err, size_t errCap);
PNAM_API void pnam_destroy(PnamModel* m);

/// Reset della storia + riscaldamento della rete (thread di controllo, mai a stream aperto).
PNAM_API void pnam_prepare(PnamModel* m);

PNAM_API double pnam_model_rate(const PnamModel* m);
PNAM_API int pnam_has_lite(const PnamModel* m);
PNAM_API int pnam_is_lite(const PnamModel* m);

PNAM_API int pnam_control_count(const PnamModel* m);
/// Scheda di un controllo: nome (UTF-8), minimo, massimo, valore predefinito, posizioni (0 = manopola continua, >0 = interruttore).
PNAM_API int pnam_control_info(const PnamModel* m, int index, char* name, size_t nameCap, float* minimum, float* maximum,
                               float* defaultValue, int* positions);
PNAM_API int pnam_position_name(const PnamModel* m, int index, int position, char* out, size_t cap);

/// Metadati originali del file come JSON. Ritorna i byte necessari compreso il NUL; con buf=NULL/cap=0 li chiede soltanto.
PNAM_API size_t pnam_metadata_json(const PnamModel* m, char* buf, size_t cap);

/// Thread audio. Ritorna 1 se applicati, 0 se rifiutati (conteggio o valore fuori intervallo: nessun controllo cambia).
PNAM_API int pnam_set_controls(PnamModel* m, const float* values, int count);
/// Thread audio. Mono, in-place consentito (in == out). Il guadagno d'uscita del fork è Raw (1.0): lo gestisce l'app.
PNAM_API void pnam_process(PnamModel* m, const float* in, float* out, int frames);

#ifdef __cplusplus
}
#endif
