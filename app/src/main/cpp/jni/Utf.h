// Utf.h — conversioni di testo fra il motore (UTF-8 standard) e Java (UTF-16), senza passare dal "Modified UTF-8".
//
// NewStringUTF/GetStringUTFChars usano il Modified UTF-8 di Java: i caratteri fuori dal piano base (emoji, alcuni
// ideogrammi) diventano coppie di surrogati da 3 byte ciascuno e lo zero diventa C0 80. Un nome di modello .nam con
// un'emoji (UTF-8 a 4 byte) passato a NewStringUTF fa abortire l'app quando CheckJNI è attivo (APK di debug), e un
// percorso con un'emoji letto con GetStringUTFChars non corrisponde al file vero. Qui si converte a mano.
// Nessuna dipendenza da JNI: provato anche sul PC (tests/host/ir_tests.cpp).
#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace jniutf {

/// UTF-8 (anche con surrogati codificati a 3 byte, come nel Modified UTF-8) → UTF-16. Byte non validi → U+FFFD.
inline std::u16string toUtf16(const std::string& s) {
    std::u16string out;
    out.reserve(s.size());
    const auto* p = reinterpret_cast<const unsigned char*>(s.data());
    const size_t n = s.size();
    size_t i = 0;
    auto cont = [&](size_t k) { return k < n && (p[k] & 0xC0) == 0x80; };
    while (i < n) {
        const unsigned char c = p[i];
        uint32_t cp;
        size_t len;
        if (c < 0x80) { cp = c; len = 1; }
        else if ((c & 0xE0) == 0xC0 && cont(i + 1)) { cp = ((c & 0x1Fu) << 6) | (p[i + 1] & 0x3Fu); len = 2; if (cp < 0x80 && cp != 0) cp = 0xFFFD; }
        else if ((c & 0xF0) == 0xE0 && cont(i + 1) && cont(i + 2)) {
            cp = ((c & 0x0Fu) << 12) | ((p[i + 1] & 0x3Fu) << 6) | (p[i + 2] & 0x3Fu); len = 3;
            if (cp < 0x800) cp = 0xFFFD; // forma troppo lunga
        } else if ((c & 0xF8) == 0xF0 && cont(i + 1) && cont(i + 2) && cont(i + 3)) {
            cp = ((c & 0x07u) << 18) | ((p[i + 1] & 0x3Fu) << 12) | ((p[i + 2] & 0x3Fu) << 6) | (p[i + 3] & 0x3Fu); len = 4;
            if (cp < 0x10000 || cp > 0x10FFFF) cp = 0xFFFD;
        } else { cp = 0xFFFD; len = 1; }
        if (cp >= 0x10000) {
            cp -= 0x10000;
            out.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
            out.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
        } else {
            out.push_back(static_cast<char16_t>(cp)); // un surrogato da 3 byte (Modified UTF-8) passa com'è: la coppia si ricompone
        }
        i += len;
    }
    return out;
}

/// UTF-16 → UTF-8 standard (coppie di surrogati ricomposte; surrogati spaiati → U+FFFD).
inline std::string toUtf8(const char16_t* s, size_t n) {
    std::string out;
    out.reserve(n);
    for (size_t i = 0; i < n; ++i) {
        uint32_t cp = s[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < n && s[i + 1] >= 0xDC00 && s[i + 1] <= 0xDFFF) {
            cp = 0x10000 + ((cp - 0xD800) << 10) + (s[i + 1] - 0xDC00);
            ++i;
        } else if (cp >= 0xD800 && cp <= 0xDFFF) {
            cp = 0xFFFD;
        }
        if (cp < 0x80) out.push_back(static_cast<char>(cp));
        else if (cp < 0x800) { out.push_back(static_cast<char>(0xC0 | (cp >> 6))); out.push_back(static_cast<char>(0x80 | (cp & 0x3F))); }
        else if (cp < 0x10000) {
            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    }
    return out;
}

} // namespace jniutf
