# OberTV — Android TV to Xbox Controller Bridge

Aplicativo para **Android TV / Google TV** que captura controles **USB**, **dongles 2.4 GHz** e **Bluetooth** conectados à TV e encaminha os inputs para o **Xbox Series S|X** com baixíssima latência, mantendo execução persistente em segundo plano mesmo após a TV alternar para a entrada **HDMI** do console.

Compatível byte a byte com o aplicativo **Oberon** rodando no Xbox ([SamsidParty/OberonRemote](https://github.com/SamsidParty/OberonRemote)).

---

## Download do APK

Baixe a versão mais recente pronta para instalação na Android TV / Google TV diretamente pela aba **Releases**:

- **Download direto (v0.2.0):** [OberTV-v0.2.0.apk](https://github.com/nathatargino/OberTV/releases/latest/download/OberTV-v0.2.0.apk)
- **Página de Releases:** [github.com/nathatargino/OberTV/releases](https://github.com/nathatargino/OberTV/releases/latest)

| Atributo | Valor |
| --- | --- |
| Versão | `v0.2.0` |
| Pacote | `com.obertv.app` |
| Android mínimo / alvo | Android 8.0 (API 26) / Android 15 (API 35) |
| Tamanho | ~9,37 MB |
| SHA-256 | `A99710D6981597E5C415D79CE20EE2A69D3AE85E01147F5998F25322BB6DBCA2` |

### Como instalar na Android TV

**Opção 1 — Via ADB na rede local (recomendado):**
```bash
adb connect <IP_DA_TV>:5555
adb install -r OberTV-v0.2.0.apk
```

**Opção 2 — Via Pen Drive / Sideload:**
1. Copie `OberTV-v0.2.0.apk` para um pen drive ou transfira via app de arquivos na TV.
2. Habilite **Instalar apps desconhecidos** nas configurações da Android TV.
3. Abra o APK pelo gerenciador de arquivos e conclua a instalação. O ícone **OberTV** aparecerá nativamente no launcher da Android TV.

---

## Como Usar (Android TV + Xbox Series S|X)

1. Instale o aplicativo **Oberon** no Xbox Series S|X (Microsoft Store) e conecte a TV e o console na mesma rede local (preferencialmente Ethernet ou Wi-Fi 5 GHz).
2. Abra o **OberTV** na Android TV usando o D-Pad do controle remoto.
3. Clique em **"Desativar economia de bateria"** para evitar que o sistema suspenda o serviço em segundo plano.
4. Se usar controle USB com fio ou dongle 2.4 GHz, clique em **"Verificar e autorizar controles USB / 2.4 GHz"**.
5. Clique em **"Iniciar em segundo plano (Modo HDMI)"** e anote o **IP DA TV** exibido no topo da tela (porta padrão `26401`).
6. No app **Oberon** do Xbox, selecione **Add Remote**, informe o IP da TV (ex.: `192.168.1.50`), conclua o pareamento e clique no remote para conectar.
7. Troque a entrada da TV para o **HDMI do Xbox** e jogue.

---

## Principais Recursos

- **Compatibilidade total com o protocolo OberonRemote:** servidor WebSocket binário RFC 6455 próprio (`:26401`, `TCP_NODELAY`), handshake `0x0A`, polling `0xFA` (com decodificação de rumble para 4 slots) e resposta binária fixa de 100 bytes (`0xFF`, 4 slots × 25 bytes, `Int16 LE`, inversão do eixo Y e bitmasks canônicos).
- **Hot path de baixíssima latência:** captura de controles e I/O de rede totalmente desacoplados da main thread, *ring buffer* lock-free com semântica *latest-wins* (*seqlock*), buffers pré-alocados (zero alocação por frame) e canal UDP dedicado OBTV/UDP v1 (`:26402`) com CRC-16/CCITT-FALSE e heartbeat independente para RTT/jitter/perdas em tempo real.
- **Execução persistente no Modo HDMI:** `ForegroundService` (`START_STICKY`), `PARTIAL_WAKE_LOCK`, `WifiLock` (`WIFI_MODE_FULL_LOW_LATENCY`), monitoramento automático de quedas/retorno de rede (`ConnectivityManager.NetworkCallback`) e reconexão com *backoff* exponencial.
- **Multi-controle (P1–P4) com hot-plug:** suporte a `InputDevice` (Bluetooth / 2.4 GHz / USB) e leitura direta via Android USB Host HID/XInput, calibração de deadzone radial (`5%`, `8%`, `12%`) e afinidade determinística de slots ao reconectar.
- **Interface Android TV (D-Pad First):** tema escuro de alto contraste com acento slate-blue (`#46638A`), foco explícito previsível, ícones vetoriais limpos e leitura confortável à distância de sofá.

---

## Arquitetura do Monorepo

```text
OberTV/
├── core-protocol/                    # Módulo Kotlin JVM puro (normalização, deadzone, ring buffer lock-free,
│   │                                 # framing binário OBTV/UDP v1, CRC-16, métricas RTT/jitter/drops)
│   └── adapter-oberon/               # Adaptador isolado do protocolo SamsidParty/OberonRemote (WS :26401)
├── android-tv-app/                   # App Android TV (MainActivity, Leanback launcher, Manifest, recursos)
│   ├── input/                        # InputDevice (BT / 2.4 GHz / USB), USB Host HID/XInput e slots P1–P4
│   ├── service/                      # ForegroundService, WakeLock, WifiLock, NetworkCallback e backoff
│   └── ui-tv/                        # Interface Jetpack Compose D-Pad first para Android TV
├── tools/
│   └── udp-load-sim/                 # CLI Python 3 (stdlib pura) para simular perda (1%/5%), jitter, bursts e xbox-mock
└── docs/
    ├── architecture.md               # Arquitetura detalhada, modelo de threads e persistência HDMI
    └── protocol-contract.md          # Contrato binário completo (OberonRemote + OBTV/UDP v1)
```

---

## Documentação Técnica

- [Contrato de Protocolo (OberonRemote + OBTV/UDP v1)](docs/protocol-contract.md)
- [Arquitetura do Sistema](docs/architecture.md)
- [Simulador de Carga UDP e Mock Xbox (`tools/udp-load-sim`)](tools/udp-load-sim/README.md)

---

## Build e Testes Locais

### Pré-requisitos
- **JDK 17**
- **Android SDK (API 35)** com `build-tools;35.0.0`
- **Python 3.10+** (opcional, para o simulador `tools/udp-load-sim`)

### Compilar APK e executar testes

```bash
# Testes unitários, testes cross-language (Kotlin <-> Python), Lint e APK debug
./gradlew :core-protocol:test \
          :core-protocol:adapter-oberon:test \
          :android-tv-app:input:testDebugUnitTest \
          :android-tv-app:service:testDebugUnitTest \
          :android-tv-app:ui-tv:testDebugUnitTest \
          :android-tv-app:assembleDebug \
          :android-tv-app:lintDebug
```

O APK gerado fica em `android-tv-app/build/outputs/apk/debug/android-tv-app-debug.apk`.

### Executar simulador de carga UDP e suíte de hardening

```bash
python -m unittest discover -s tools/udp-load-sim -p "test_*.py" -v
python tools/udp-load-sim/run_hardening_suite.py
```

---

## Notas de Compatibilidade em Hardware Real

- **USB com fio e dongles 2.4 GHz (USB Host HID):** continuam sendo lidos pelo `ForegroundService` mesmo quando a TV alterna para a entrada HDMI do Xbox.
- **Controles Bluetooth no Modo HDMI:** em Android TV sem root, alguns fabricantes suspendem a entrega de `KeyEvent`/`MotionEvent` quando a `Activity` perde foco ao trocar para HDMI. Caso isso ocorra na sua TV com Bluetooth, utilize um dongle USB 2.4 GHz / cabo USB.
- **Compatibilidade de jogos no Xbox:** conforme aviso do projeto `OberonRemote`, determinados emuladores ou apps no Xbox podem bloquear entradas sintéticas do `InputInjector`.
