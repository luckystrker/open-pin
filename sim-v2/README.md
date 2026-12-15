# sim-v2 — BLE loopback harness

A fake phone speaks the firmware's real wire format against **both**
implementations — the firmware core (`firmware-v2/core`, C) and the Android
protocol layer (`app-v2/protocol`, Kotlin) — plus a local OpenAI-compatible
stub for the speech / LLM / TTS path.

```
sim-v2/
  driver_fw.c        C driver over the firmware core: wire ops + a core session
                     with a capturing transport and a RAM flash ring
  driver_app/        Kotlin driver over app-v2/protocol.jar (own Gradle project)
  stub_cloud.py      local OpenAI-compatible stub: chat, speech, transcribe, webhook
  run_harness.py     builds both drivers, runs the cross-check and the scenarios
  out/report.json    the recorded verdicts and their evidence
```

Both drivers speak the same line protocol — `<op> <arg> <arg> …` answered with
`ok <fields…>` or `err <code>`, binary values as hex — so the harness can send
identical inputs to both and compare the answers.

## Run

```
python sim-v2/run_harness.py
```

It builds `driver_fw.exe` with the same host compiler the firmware host tests
use (`cc`/`gcc`/`clang`, else `python -m ziglang cc`), builds the Kotlin driver
with Gradle and JDK 17, starts the stub on an ephemeral loopback port, runs every check and
writes `sim-v2/out/report.json`.

## What it does not do

No BLE radio, no phone, no real cloud provider, no real NOR flash: the
transport is a capturing stub, the flash is a RAM model with NOR semantics,
and the provider is the local stub.
