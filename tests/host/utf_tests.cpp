// Conversioni di testo del ponte JNI (jni/Utf.h): UTF-8 standard e Modified UTF-8 <-> UTF-16.
#include <cstdio>
#include <string>

#include "jni/Utf.h"

static int fails = 0;
#define CHECK(c) do { if (!(c)) { std::printf("  FAIL %s:%d  %s\n", __FILE__, __LINE__, #c); ++fails; } } while (0)

int main() {
    using jniutf::toUtf16;
    using jniutf::toUtf8;
    // ASCII e italiano (2 byte)
    CHECK(toUtf16("Plexi") == u"Plexi");
    CHECK(toUtf16("Modalità è già") == u"Modalità è già");
    // 3 byte (simboli del piano base)
    CHECK(toUtf16("→ €") == u"→ €");
    // 4 byte: emoji = coppia di surrogati (qui NewStringUTF faceva abortire l'app con CheckJNI)
    const std::u16string fire = toUtf16("\xF0\x9F\x94\xA5 Amp");
    CHECK(fire.size() == 6 && fire[0] == 0xD83D && fire[1] == 0xDD25 && fire[2] == u' ');
    // Modified UTF-8: la stessa emoji come due surrogati da 3 byte (testi arrivati da GetStringUTFChars)
    const std::u16string cesu = toUtf16("\xED\xA0\xBD\xED\xB4\xA5");
    CHECK(cesu.size() == 2 && cesu[0] == 0xD83D && cesu[1] == 0xDD25);
    // zero del Modified UTF-8 (C0 80)
    const std::u16string z = toUtf16(std::string("a\xC0\x80" "b"));
    CHECK(z.size() == 3 && z[1] == 0);
    // byte non validi: sostituiti, mai fuori dai limiti
    CHECK(toUtf16("\xFF") == u"�");
    CHECK(toUtf16("ab\xE2\x82") == u"ab��"); // sequenza troncata in fondo
    CHECK(toUtf16("\xC1\xBF") == u"�");          // forma troppo lunga
    CHECK(toUtf16("\xF4\x90\x80\x80") == u"�");   // oltre U+10FFFF

    // UTF-16 -> UTF-8 standard (percorsi, JSON)
    const std::u16string p = u"/data/rec/\U0001F525/take è.wav";
    CHECK(toUtf8(p.data(), p.size()) == "/data/rec/\xF0\x9F\x94\xA5/take \xC3\xA8.wav");
    const char16_t lone[] = {u'a', 0xD800, u'b'};
    CHECK(toUtf8(lone, 3) == "a\xEF\xBF\xBD" "b");
    // andata e ritorno
    const std::string s = "NAM \xF0\x9F\x8E\xB8 A2 · Lite ✓";
    const std::u16string u = toUtf16(s);
    CHECK(toUtf8(u.data(), u.size()) == s);

    std::printf(fails ? "utf_tests: %d errori\n" : "utf_tests: tutti superati\n", fails);
    return fails ? 1 : 0;
}
