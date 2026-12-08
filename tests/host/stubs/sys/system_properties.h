// Sostituto di <sys/system_properties.h> per compilare su PC le parti comuni di Oboe (tests/host/engine_tests).
#pragma once
#define PROP_VALUE_MAX 92
extern "C" inline int __system_property_get(const char*, char* value) { value[0] = 0; return 0; }
