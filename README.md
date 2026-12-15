# open-pin

<div align="center">
  <img src="app-v2/ui/src/main/res/drawable-nodpi/pin_v3.png" width="640" alt="Рендер корпуса v3 с красной кнопкой записи, индикатором и решёткой динамика" />
</div>

**0.4.0 · XIAO ESP32S3 · корпус v3 · прототип для стенда**

Пин записывает речь по нажатию кнопки. Телефон хранит WAV, умеет расшифровывать речь, искать по архиву, готовить сводки и отправлять команды выбранным обработчикам. Без телефона доступна запись во флеш-память. Для распознавания нужен настроенный провайдер, которому приложение передаёт аудио.

**[Начать сборку](handbook/build-guide.md)** · [Детали](handbook/bill-of-materials.md) · [Укладка](enclosure/v3/layout.png) · [Пайка](handbook/assembly.md) · [Проверка](handbook/bench-test.md) · [Что исправлено](handbook/review-0.4.md)

В этой версии изменились схема индикатора и подтверждение авторизации BLE. Используйте приложение и прошивку одной версии. Катод LED подключён к базе Q1, коллектор к D7. Перед заказом сверяйте габариты плат, высоту кнопки и допустимые токи аккумулятора. На рисунке показана модель из экспортированных STL. Сборка с реальными модулями и проводами ещё не проходила испытаний.

## Repository guide

| Path | Purpose |
|---|---|
| [handbook](handbook/README.md) | Assembly, parts, first boot and bench checklist in Russian. App setup, protocol and privacy notes in English |
| [enclosure/v3](enclosure/v3/) | Printable shell, tray, lid and button in STL and 3MF, STEP assembly, generator and nominal collision report |
| [firmware-v2](firmware-v2/README.md) | ESP-IDF project for the XIAO ESP32S3, NimBLE, I²S, physical controls and offline audio |
| [app-v2](app-v2/) | Kotlin phone app, [setup](handbook/app-setup.md), [MCP](handbook/mcp.md), [privacy](handbook/privacy-and-threat-model.md) |
| [sim-v2](sim-v2/README.md) | C and Kotlin loopback, RAM flash and local provider stub |
| [DESIGN.md](DESIGN.md) | Visual system. The older screenshot galleries and v2 case renders are historical references |

The protocol still uses v2 wire envelopes. Enclosure v3 replaces the previous 55 mm concept. A protected single cell, antenna, sensing transistor and divider are part of the assembly. The mechanical envelopes exclude cable bends and solder, so dry-fit before installing a battery.

## Reproduce the checks

Use Python 3.12, a host C compiler or ziglang, JDK 17 and the checked-in wrapper. The first group requires no Android SDK.

```bash
python scripts/version.py --check
python firmware-v2/host_tests/run_host_tests.py
(cd app-v2 && ./gradlew -c ci/settings.gradle.kts :protocol:test)
python sim-v2/run_harness.py
python -m pip install numpy-stl pillow
python scripts/check_enclosure.py
python handbook/wiring_diagram.py
```

To regenerate the case, install CadQuery 2.8, trimesh and networkx. Run `python enclosure/v3/build.py`, then `python enclosure/v3/layout.py` with FreeSans installed and `blender -b -t 3 -P enclosure/v3/render.py` with Blender 4.5 for the preview. Slice the four independent meshes locally.

With the ESP-IDF 5.3.2 environment active, build and package the primary target from the repository root.

```bash
python firmware-v2/build_all.py xiao_i2s
python firmware-v2/make_release.py --out dist xiao_i2s
python scripts/package_hardware.py --out dist --dist dist
```

The local package includes an app only if a matching APK exists in dist. For Android builds, see [app setup](handbook/app-setup.md). See [release automation](handbook/releases.md), [contributing](CONTRIBUTING.md) and [MIT license](LICENSE).
