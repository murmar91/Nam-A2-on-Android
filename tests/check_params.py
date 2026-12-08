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
cpp_names = [m for m in re.findall(r"^\s*(k\w+)", enum_body, re.M) if m != "kNumParams"]
cpp_defaults_src = re.search(r"kParamDefaults = \{(.*?)\};", cpp, re.S).group(1)
cpp_defaults = [float(v.rstrip("f")) for v in re.findall(r"-?\d+\.?\d*f", re.sub(r"//.*", "", cpp_defaults_src))]

param_obj = re.search(r"object Param \{(.*?)\n\}", kt, re.S).group(1)
kt_consts = dict((n, int(v)) for n, v in re.findall(r"const val (\w+) = (\d+)", param_obj))
kt_count = kt_consts.pop("COUNT")
kt_defaults_src = re.search(r"val DEFAULTS = floatArrayOf\((.*?)\n    \)", param_obj, re.S).group(1)
kt_defaults = [float(v.rstrip("f")) for v in re.findall(r"-?\d+\.?\d*f", re.sub(r"//.*", "", kt_defaults_src))]

errors = []
if len(cpp_names) != kt_count:
    errors.append(f"numero parametri: C++ {len(cpp_names)} / Kotlin COUNT {kt_count}")
for i, n in enumerate(cpp_names):
    kn = camel_to_upper(n)
    if kt_consts.get(kn) != i:
        errors.append(f"{n} (indice {i}) -> Kotlin {kn} = {kt_consts.get(kn)}")
if len(cpp_defaults) != len(cpp_names):
    errors.append(f"C++: {len(cpp_defaults)} default per {len(cpp_names)} parametri")
if len(kt_defaults) != kt_count:
    errors.append(f"Kotlin: {len(kt_defaults)} default per {kt_count} parametri")
for i, (a, b) in enumerate(zip(cpp_defaults, kt_defaults)):
    if abs(a - b) > 1e-6:
        errors.append(f"default diverso per {cpp_names[i]}: C++ {a} / Kotlin {b}")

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
for src, enum, last, obj, prefix in [(rec_h, "RecorderStateIndex", "kNumRecorderState", "RecStat", 3),
                                     (ses_h, "SessionStateIndex", "kNumSessionState", "SessionStat", 3)]:
    names = enum_names(src, enum, last)
    ko = kt_object(obj)
    if ko.get("COUNT") != len(names):
        errors.append(f"{obj}.COUNT {ko.get('COUNT')} / C++ {len(names)}")
    for i, n in enumerate(names):
        kn = camel_to_upper("k" + n[prefix:])  # kRsStartFrame -> START_FRAME
        if ko.get(kn) != i:
            errors.append(f"{n} (indice {i}) -> Kotlin {obj}.{kn} = {ko.get(kn)}")

if errors:
    print("ERRORE parametri non allineati:\n  " + "\n  ".join(errors))
    sys.exit(1)
print(f"OK: {len(cpp_names)} parametri allineati fra C++ e Kotlin (nomi, indici, default)")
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

# ---- funzioni JNI: ogni "external fun" di NativeEngine deve esistere in JniBridge.cpp e viceversa ----
jni_src = (root / "app/src/main/cpp/jni/JniBridge.cpp").read_text()
ext = set(re.findall(r"external fun (\w+)", kt))
jni = set(re.findall(r"Java_org_nama2_android_NativeEngine_(\w+)", jni_src))
if ext != jni:
    print("ERRORE JNI: solo Kotlin", sorted(ext - jni), "solo C++", sorted(jni - ext))
    sys.exit(1)
print(f"OK: {len(ext)} funzioni JNI allineate")
