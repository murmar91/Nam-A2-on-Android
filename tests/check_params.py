#!/usr/bin/env python3
"""Verifica che i parametri Kotlin (NativeEngine.kt) e C++ (Params.h) coincidano: numero, ordine e default.
Un disallineamento farebbe muovere lo slider sbagliato senza errori di compilazione."""
import re
import sys
from pathlib import Path

root = Path(__file__).resolve().parent.parent
cpp = (root / "app/src/main/cpp/engine/Params.h").read_text()
kt = (root / "app/src/main/java/org/nama2/android/NativeEngine.kt").read_text()


def camel_to_upper(name: str) -> str:
    # kCompThresholdDb -> COMP_THRESHOLD_DB
    return re.sub(r"(?<!^)(?=[A-Z])", "_", name[1:]).upper()


enum_body = re.search(r"enum Param : int \{(.*?)\};", cpp, re.S).group(1)
# split (7z31): dopo i parametri con nome viene kFx2Base, poi kFxParamCount parametri dei secondi esemplari, generati; in coda
# (7z32) i parametri aggiunti dopo, ognuno col suo secondo esemplare subito dopo (kFxExtra)
fx_count = int(re.search(r"constexpr int kFxParamCount = (\d+);", cpp).group(1))
cpp_vals = {}
_v = -1
for _name, _expr in re.findall(r"^\s*(k\w+)\s*(?:=\s*([^,/\n]+))?", enum_body, re.M):
    if _expr and _expr.strip():
        _e = re.sub(r"k\w+", lambda m: str(fx_count) if m.group(0) == "kFxParamCount" else str(cpp_vals[m.group(0)]), _expr.strip())
        _v = int(eval(_e))
    else:
        _v += 1
    cpp_vals[_name] = _v
extra = re.findall(r"\{(k\w+), (k\w+)\}", re.search(r"kFxExtra\[\]\[2\] = \{(.*?)\};", cpp, re.S).group(1))
extra_second = {b for _, b in extra}
cpp_names = [n for n in cpp_vals if n not in ("kNumParams", "kFx2End") and n not in extra_second]
fx2_base = cpp_vals["kFx2Base"]
cpp_count = cpp_vals["kNumParams"]
cpp_defaults_src = re.search(r"kNamedParamDefaults = \{(.*?)\};", cpp, re.S).group(1)
cpp_defaults = [float(v.rstrip("f")) for v in re.findall(r"-?\d+\.?\d*f", re.sub(r"//.*", "", cpp_defaults_src))]

param_obj = re.search(r"object Param \{(.*?)\n\}", kt, re.S).group(1)
kt_consts = dict((n, int(v)) for n, v in re.findall(r"const val (\w+) = (\d+)", param_obj))
kt_count = kt_consts.pop("COUNT")
kt_defaults_src = re.search(r"val NAMED_DEFAULTS = floatArrayOf\((.*?)\n    \)", param_obj, re.S).group(1)
kt_defaults = [float(v.rstrip("f")) for v in re.findall(r"-?\d+\.?\d*f", re.sub(r"//.*", "", kt_defaults_src))]

errors = []
if cpp_count != kt_count:
    errors.append(f"numero parametri: C++ {cpp_count} / Kotlin COUNT {kt_count}")
for n in cpp_names:
    kn = camel_to_upper(n)
    if kt_consts.get(kn) != cpp_vals[n]:
        errors.append(f"{n} (indice {cpp_vals[n]}) -> Kotlin {kn} = {kt_consts.get(kn)}")
if len(cpp_defaults) != fx2_base:
    errors.append(f"C++: {len(cpp_defaults)} default per {fx2_base} parametri con nome")
if len(kt_defaults) != fx2_base:
    errors.append(f"Kotlin: {len(kt_defaults)} default per {fx2_base} parametri con nome")
for i, (a, b) in enumerate(zip(cpp_defaults, kt_defaults)):
    if abs(a - b) > 1e-6:
        errors.append(f"default diverso per {cpp_names[i]}: C++ {a} / Kotlin {b}")

# ---- secondi esemplari degli effetti: stessa regola (isFxParam), stessi interruttori spenti, stesso numero ----
if kt_consts.get("FX_COUNT") != fx_count:
    errors.append(f"Param.FX_COUNT {kt_consts.get('FX_COUNT')} / C++ kFxParamCount {fx_count}")
if kt_consts.get("FX2_END") != cpp_vals["kFx2End"]:
    errors.append(f"Param.FX2_END {kt_consts.get('FX2_END')} / C++ kFx2End {cpp_vals['kFx2End']}")
if kt_count != kt_consts.get("FX2_BASE", -1) + kt_consts.get("FX_COUNT", 0) + 2 * len(extra):
    errors.append("Param.COUNT deve essere FX2_BASE + FX_COUNT + 2 per ogni parametro in coda")
for a, b in extra:
    if cpp_vals[b] != cpp_vals[a] + 1 or cpp_vals[a] < cpp_vals["kFx2End"]:
        errors.append(f"kFxExtra: {b} deve seguire {a}, dopo kFx2End")
kt_extra = re.findall(r"[A-Z][A-Z0-9_]+", re.search(r"val FX_EXTRA: IntArray = intArrayOf\((.*?)\)", param_obj, re.S).group(1))
if kt_extra != [camel_to_upper(a) for a, _ in extra]:
    errors.append(f"parametri in coda: C++ {[a for a, _ in extra]} / Kotlin FX_EXTRA {kt_extra}")
cpp_rule = re.search(r"inline constexpr bool isFxParam\(int id\) noexcept \{(.*?)\n\}", cpp, re.S).group(1)
cpp_global = {camel_to_upper(n) for n in re.findall(r"case (k\w+):", cpp_rule)}
cpp_range = tuple(camel_to_upper(n) for n in re.search(r"id >= (k\w+) && id <= (k\w+)", cpp_rule).groups())
kt_rule = re.search(r"fun isFxParam\(id: Int\): Boolean \{(.*?)\n    \}", param_obj, re.S).group(1)
kt_global = set(re.findall(r"\b([A-Z][A-Z0-9_]+)\b", re.search(r"when \(id\) \{(.*?)-> false", kt_rule, re.S).group(1)))
kt_range = re.search(r"id in (\w+)\.\.(\w+)", kt_rule).groups()
if cpp_global != kt_global:
    errors.append(f"parametri globali (senza secondo esemplare): solo C++ {sorted(cpp_global - kt_global)}, solo Kotlin {sorted(kt_global - cpp_global)}")
if cpp_range != kt_range:
    errors.append(f"controlli NAM globali: C++ {cpp_range} / Kotlin {kt_range}")
upper = [camel_to_upper(n) for n in cpp_names]
lo, hi = upper.index(cpp_range[0]), upper.index(cpp_range[1])
n_fx = sum(1 for i in range(cpp_vals["kSplitLevelL"]) if upper[i] not in cpp_global and not lo <= i <= hi)
if n_fx != fx_count:
    errors.append(f"parametri di effetto secondo la regola: {n_fx}, kFxParamCount {fx_count}")
cpp_on = [camel_to_upper(n) for n in re.findall(r"k\w+", re.search(r"kFxOnParams\[\] = \{(.*?)\};", cpp, re.S).group(1))]
kt_on = re.findall(r"[A-Z][A-Z0-9_]+", re.search(r"val FX_ON_IDS: IntArray = intArrayOf\((.*?)\)", param_obj, re.S).group(1))
if cpp_on != kt_on:
    errors.append(f"interruttori dei secondi esemplari: C++ {cpp_on} / Kotlin {kt_on}")

# ---- indici delle statistiche e dello stato del player (array passati via JNI) ----
engine_h = (root / "app/src/main/cpp/engine/AudioEngine.h").read_text()
player_h = (root / "app/src/main/cpp/player/BackingPlayer.h").read_text()


def enum_names(src: str, enum: str, last: str) -> list:
    body = re.search(r"enum " + enum + r" : int \{(.*?)\};", src, re.S).group(1)
    names = re.findall(r"^\s*(k\w+)", body, re.M)
    return names[: names.index(last)]


def kt_object(name: str) -> dict:
    body = re.search(r"object " + name + r" \{(.*?)\n\}", kt, re.S).group(1)
    return dict((n, int(v)) for n, v in re.findall(r"const val (\w+) = (\d+)", body))


stats = enum_names(engine_h, "StatIndex", "kNumStats")
kt_stat = kt_object("Stat")
if kt_stat.get("COUNT") != len(stats):
    errors.append(f"statistiche: C++ {len(stats)} / Kotlin Stat.COUNT {kt_stat.get('COUNT')}")
# ogni statistica, per nome: kStatBridgeDrift -> BRIDGE_DRIFT (con pochi alias storici)
stat_alias = {"X_RUNS": "XRUNS", "COMP_GAIN_REDUCTION": "COMP_GR"}
for i, n in enumerate(stats):
    kn = camel_to_upper("k" + n[5:])  # kStatInputZeroMs -> INPUT_ZERO_MS
    kn = stat_alias.get(kn, kn)
    if kt_stat.get(kn) != i:
        errors.append(f"{n} (indice {i}) -> Kotlin Stat.{kn} = {kt_stat.get(kn)}")

ps = enum_names(player_h, "PlayerStateIndex", "kNumPlayerState")
kt_ps = kt_object("PlayerStat")
if kt_ps.get("COUNT") != len(ps):
    errors.append(f"stato player: C++ {len(ps)} / Kotlin PlayerStat.COUNT {kt_ps.get('COUNT')}")
for i, n in enumerate(ps):
    kn = camel_to_upper("k" + n[3:])  # kPsPosition -> POSITION
    alias = {"STRETCH_ACTIVE": "STRETCH"}.get(kn, kn)
    if kt_ps.get(alias) != i:
        errors.append(f"{n} (indice {i}) -> Kotlin PlayerStat.{alias} = {kt_ps.get(alias)}")

# ---- blocchi della pedalboard ----
blk_body = re.search(r"enum Block : int \{(.*?)\};", cpp, re.S).group(1)
blk_cpp = [m for m in re.findall(r"^\s*(kBlk\w+)", blk_body, re.M)]
kt_blk = kt_object("Block")
if kt_blk.get("COUNT") != len(blk_cpp):
    errors.append(f"blocchi: C++ {len(blk_cpp)} / Kotlin Block.COUNT {kt_blk.get('COUNT')}")
for i, n in enumerate(blk_cpp):
    kn = n[4:].upper()  # kBlkNam1 -> NAM1
    if kt_blk.get(kn) != i:
        errors.append(f"{n} (indice {i}) -> Kotlin Block.{kn} = {kt_blk.get(kn)}")
# split (7z31): effetti con un secondo esemplare, blocchi 2 e segnaposti della fila
blk_obj = re.search(r"object Block \{(.*?)\n\}", kt, re.S).group(1)
cpp_kinds = [n[4:].upper() for n in re.findall(r"kBlk\w+", re.search(r"kFxKinds\[kNumFxKinds\] = \{(.*?)\};", cpp, re.S).group(1))]
kt_kinds = re.findall(r"[A-Z][A-Z0-9_]+", re.search(r"val FX_KINDS: List<Int> = listOf\((.*?)\)", blk_obj, re.S).group(1))
if cpp_kinds != kt_kinds:
    errors.append(f"effetti con secondo esemplare: C++ {cpp_kinds} / Kotlin {kt_kinds}")
if kt_blk.get("B2_BASE") != len(blk_cpp) or kt_blk.get("ALL") != len(blk_cpp) + len(cpp_kinds) or kt_blk.get("TOPO_SIZE") != kt_blk.get("ALL", 0) + 3:
    errors.append(f"Block.B2_BASE/ALL/TOPO_SIZE {kt_blk.get('B2_BASE')}/{kt_blk.get('ALL')}/{kt_blk.get('TOPO_SIZE')}")
for cn, kn in (("kMarkSplit", "MARK_SPLIT"), ("kMarkRight", "MARK_RIGHT"), ("kMarkMix", "MARK_MIX")):
    v = int(re.search(cn + r" = (\d+)", cpp).group(1))
    if kt_blk.get(kn) != v:
        errors.append(f"{cn} = {v} / Kotlin Block.{kn} = {kt_blk.get(kn)}")

# ---- accordatore (cromatico) ----
tuner_h = (root / "app/src/main/cpp/tuner/Tuner.h").read_text()
tf = enum_names(tuner_h, "TunerField", "kTfCount")
kt_tf = kt_object("TunerField")
for i, n in enumerate(tf):
    kn = camel_to_upper("k" + n[3:])  # kTfMonoFreq -> MONO_FREQ
    if kt_tf.get(kn) != i:
        errors.append(f"{n} (indice {i}) -> Kotlin TunerField.{kn} = {kt_tf.get(kn)}")
if kt_tf.get("DIAG_BASE") != len(tf):
    errors.append(f"TunerField.DIAG_BASE {kt_tf.get('DIAG_BASE')} / C++ {len(tf)}")
tdf = enum_names(tuner_h, "TunerDiagField", "kTdCount")
for i, n in enumerate(tdf):
    kn = "D_" + camel_to_upper("k" + n[3:])  # kTdBufferSec -> D_BUFFER_SEC
    if kt_tf.get(kn) != i:
        errors.append(f"{n} (indice {i}) -> Kotlin TunerField.{kn} = {kt_tf.get(kn)}")
if kt_tf.get("D_COUNT") != len(tdf):
    errors.append(f"TunerField.D_COUNT {kt_tf.get('D_COUNT')} / C++ {len(tdf)}")
if "kTfDiagBase = kTfCount" not in tuner_h or "kNumTunerFields = kTfDiagBase + kTdCount" not in tuner_h:
    errors.append("kTfDiagBase/kNumTunerFields non sono kTfCount (+ kTdCount)")

# ---- registrazione ----
rec_h = (root / "app/src/main/cpp/rec/Recorder.h").read_text()
ses_h = (root / "app/src/main/cpp/rec/SessionPlayer.h").read_text()
ls_h = (root / "app/src/main/cpp/engine/LoopStation.h").read_text()
for src, enum, last, obj, prefix in [(rec_h, "RecorderStateIndex", "kNumRecorderState", "RecStat", 3),
                                     (ses_h, "SessionStateIndex", "kNumSessionState", "SessionStat", 3),
                                     (ls_h, "LoopStationStateIndex", "kNumLoopStationState", "LoopStat", 3)]:
    names = enum_names(src, enum, last)
    ko = kt_object(obj)
    if ko.get("COUNT") != len(names):
        errors.append(f"{obj}.COUNT {ko.get('COUNT')} / C++ {len(names)}")
    for i, n in enumerate(names):
        kn = camel_to_upper("k" + n[prefix:])  # kRsStartFrame -> START_FRAME
        if ko.get(kn) != i:
            errors.append(f"{n} (indice {i}) -> Kotlin {obj}.{kn} = {ko.get(kn)}")

# comandi della loop station (LoopStation::Cmd <-> LoopCmd): un numero sbagliato fa un'altra cosa
ls_cmd = re.search(r"enum Cmd : int \{(.*?)\};", ls_h, re.S).group(1)
ls_cpp = dict((n, int(v)) for n, v in re.findall(r"\b(kCmd\w+) = (\d+)", ls_cmd))
ls_kt = kt_object("LoopCmd")
if len(ls_cpp) != len(ls_kt):
    errors.append(f"comandi della loop station: C++ {sorted(ls_cpp)} / LoopCmd {sorted(ls_kt)}")
for kn, v in ls_kt.items():
    cn = "kCmd" + "".join(w.capitalize() for w in kn.split("_"))  # REC_PLAY -> kCmdRecPlay
    if ls_cpp.get(cn) != v:
        errors.append(f"LoopCmd.{kn} = {v} / LoopStation.h {cn} = {ls_cpp.get(cn)}")

if errors:
    print("ERRORE parametri non allineati:\n  " + "\n  ".join(errors))
    sys.exit(1)
print(f"OK: {cpp_count} parametri allineati fra C++ e Kotlin ({fx2_base} con nome + {fx_count} dei secondi esemplari + {2 * len(extra)} in coda: nomi, indici, default, regola)")
print(f"OK: {len(stats)} statistiche e {len(ps)} campi di stato del player allineati")
print(f"OK: {len(tf)} campi dell'accordatore + {len(tdf)} di diagnosi allineati")
print(f"OK: {len(blk_cpp)} blocchi della pedalboard allineati")

# ---- Pad: comandi, modi e bit di stato fra dsp/Pad.h e pad/PadLogic.kt (un numero sbagliato non dà errori: fa un'altra cosa) ----
pad_h = (root / "app/src/main/cpp/dsp/Pad.h").read_text()
pad_kt = (root / "app/src/main/java/org/nama2/android/pad/PadLogic.kt").read_text()
def pad_obj(name):
    body = re.search(r"object " + name + r" \{(.*?)\n\}", pad_kt, re.S).group(1)
    return dict((n, int(v)) for n, v in re.findall(r"const val (\w+) = (\d+)", body))
pad_errors = []
for obj, cpp_prefix in (("PadCmd", "kCmd"), ("PadFlag", "kFlag"), ("PadMode", "k")):
    ko = pad_obj(obj)
    for kn, v in ko.items():
        cn = cpp_prefix + "".join(w.capitalize() for w in kn.split("_"))  # HOLD_ON -> kCmdHoldOn, CAPTURING -> kFlagCapturing
        m = re.search(r"\b" + cn + r" = (\d+)", pad_h)
        if m is None or int(m.group(1)) != v:
            pad_errors.append(f"{obj}.{kn} = {v} / Pad.h {cn} = {m.group(1) if m else 'manca'}")
cmd_enum = re.search(r"enum Command[^{]*\{(.*?)\};", pad_h, re.S).group(1)
cpp_cmds = set(re.findall(r"\b(kCmd[A-Z]\w*) = \d+", cmd_enum)) - {"kCmdNone"}
if len(cpp_cmds) != len(pad_obj("PadCmd")):
    pad_errors.append(f"comandi: Pad.h {sorted(cpp_cmds)} / PadCmd {sorted(pad_obj('PadCmd'))}")
if pad_errors:
    print("ERRORE Pad non allineato:\n  " + "\n  ".join(pad_errors))
    sys.exit(1)
print(f"OK: {len(cpp_cmds)} comandi, 3 modi e {len(pad_obj('PadFlag'))} bit di stato del Pad allineati")

# ---- risultato dell'analisi del brano (AnalysisIndex in TrackAnalyzer.h <-> AnalysisField in NativeEngine.kt) ----
an_h = (root / "app/src/main/cpp/player/TrackAnalyzer.h").read_text()
an = enum_names(an_h, "AnalysisIndex", "kAnHeader")
kt_an = kt_object("AnalysisField")
if kt_an.get("HEADER") != len(an):
    errors.append(f"analisi del brano: C++ {len(an)} / Kotlin AnalysisField.HEADER {kt_an.get('HEADER')}")
for i, n in enumerate(an):
    alias = camel_to_upper("k" + n[3:])  # kAnBpmConfidence -> BPM_CONFIDENCE
    if kt_an.get(alias) != i:
        errors.append(f"{n} (indice {i}) -> Kotlin AnalysisField.{alias} = {kt_an.get(alias)}")

# ---- funzioni JNI: ogni "external fun" di NativeEngine deve esistere in JniBridge.cpp e viceversa ----
jni_src = (root / "app/src/main/cpp/jni/JniBridge.cpp").read_text()
ext = set(re.findall(r"external fun (\w+)", kt))
jni = set(re.findall(r"Java_org_nama2_android_NativeEngine_(\w+)", jni_src))
if ext != jni:
    print("ERRORE JNI: solo Kotlin", sorted(ext - jni), "solo C++", sorted(jni - ext))
    sys.exit(1)
print(f"OK: {len(ext)} funzioni JNI allineate")
