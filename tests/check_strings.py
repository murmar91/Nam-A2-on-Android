#!/usr/bin/env python3
"""Controlla i testi dell'interfaccia (res/values = inglese, res/values-it = italiano).

 1. le due lingue hanno le stesse chiavi (tranne quelle con translatable="false");
 2. i segnaposto %1$s, %2$s… sono gli stessi in entrambe;
 3. ogni T.s(R.string.chiave, argomenti…) nel codice passa tanti argomenti quanti ne chiede il testo
    (un argomento in meno farebbe chiudere l'app con MissingFormatArgumentException);
 4. ogni chiave usata nel codice esiste; le chiavi mai usate vengono segnalate (solo avviso).
Esce con 1 se trova un errore."""
import re, sys, pathlib, xml.etree.ElementTree as ET

root = pathlib.Path(__file__).resolve().parent.parent
res = root / "app/src/main/res"
code = root / "app/src/main/java"

def load(path):
    out, nontr = {}, set()
    for e in ET.parse(path).getroot():
        if e.tag != "string": continue
        n = e.get("name")
        if e.get("translatable") == "false": nontr.add(n)
        out[n] = "".join(e.itertext())
    return out, nontr

en, en_nt = load(res / "values/strings.xml")
it, it_nt = load(res / "values-it/strings.xml")
errors, warns = [], []

for k in sorted((set(en) - en_nt) - set(it)): errors.append(f"manca in values-it: {k}")
for k in sorted(set(it) - set(en)): errors.append(f"manca in values: {k}")

# Nomi di risorsa vietati da aapt (parole riservate di Java): la build Gradle fallisce, il resto dei controlli non se ne accorge
RESERVED = set("abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for goto if implements import instanceof int interface long native new package private protected public return short static strictfp super switch synchronized this throw throws transient try void volatile while true false null".split())
for k in sorted(set(en) | set(it)):
    if k in RESERVED: errors.append(f"nome di risorsa riservato (Java): {k}")

# Apostrofi e virgolette non protetti: aapt2 si ferma con «unescaped apostrophe» (la build Gradle fallisce)
for path, table in ((res / "values/strings.xml", en), (res / "values-it/strings.xml", it)):
    for k, v in table.items():
        raw = v
        if raw.startswith('"') and raw.endswith('"'): raw = raw[1:-1]
        if re.search(r"(?<!\\)'", raw): errors.append(f"apostrofo non protetto (usa \\') in {path.parent.name}: {k}")
        if re.search(r'(?<!\\)"', raw): errors.append(f"virgolette non protette (usa \\\") in {path.parent.name}: {k}")

PH = re.compile(r"%(\d+)\$s")
def phs(s): return sorted(set(int(m) for m in PH.findall(s)))
nargs = {}
for k in en:
    if k in en_nt: continue
    a, b = phs(en[k]), phs(it.get(k, ""))
    if a != b: errors.append(f"segnaposto diversi in '{k}': en {a} it {b}")
    if a and a != list(range(1, len(a) + 1)): errors.append(f"segnaposto non consecutivi in '{k}': {a}")
    # '%' ammessi: %n$s, %%, e (nei testi senza argomenti, passati poi a format) %d %f %.Nf %+.Nf
    for lang, s in (("en", en[k]), ("it", it.get(k, ""))):
        rest = PH.sub("", s).replace("%%", "")
        if a and "%" in rest: errors.append(f"'%' isolato in '{k}' ({lang}): va scritto %%")
    nargs[k] = len(a)

def split_args(src, i):
    """src[i] è subito dopo 'T.s('. Restituisce (lista argomenti, indice dopo la parentesi)."""
    depth, args, cur, j = 0, [], "", i
    while j < len(src):
        c = src[j]
        if c == '"':
            k = j + 1
            while src[k] != '"':
                if src[k] == "\\": k += 1
                k += 1
            cur += src[j:k + 1]; j = k + 1; continue
        if c in "([{": depth += 1
        elif c in ")]}":
            if depth == 0:
                if cur.strip(): args.append(cur)
                return args, j + 1
            depth -= 1
        elif c == "," and depth == 0:
            args.append(cur); cur = ""; j += 1; continue
        cur += c; j += 1
    return args, j

used = set()
for p in sorted(code.rglob("*.kt")):
    src = p.read_text(encoding="utf8")
    for m in re.finditer(r"\bT\.s\(\s*R\.string\.(\w+)", src):
        key = m.group(1); used.add(key)
        line = src.count("\n", 0, m.start()) + 1
        if key not in en: errors.append(f"{p.name}:{line} chiave inesistente '{key}'"); continue
        args, _ = split_args(src, m.end())
        n = len([a for a in args if a.strip()])  # il primo pezzo è vuoto: sta prima della virgola dopo la chiave
        if n != nargs.get(key, 0): errors.append(f"{p.name}:{line} '{key}' vuole {nargs.get(key, 0)} argomenti, ne passa {n}")
for k in sorted(set(en) - used - en_nt - {"app_name"}):
    # altre forme d'uso: R.string.chiave passato come Int (es. tabelle di risorse)
    if not any(f"R.string.{k}" in p.read_text(encoding="utf8") for p in code.rglob("*.kt")): warns.append(f"chiave mai usata: {k}")

for w in warns: print("avviso:", w)
for e in errors: print("ERRORE:", e)
print(f"{len(en)} testi, {len(used)} usati nel codice, {len(errors)} errori, {len(warns)} avvisi")
sys.exit(1 if errors else 0)
