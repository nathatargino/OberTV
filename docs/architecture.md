# OberTV — Arquitetura do Sistema

## 1. Visão Geral

O **OberTV** transforma uma **Android TV / Google TV** em uma ponte de controles de baixíssima latência para o **Xbox Series S|X**, compatível com controles **Bluetooth**, **dongles 2.4 GHz** e **USB**, mantendo operação contínua em segundo plano mesmo após a TV alternar para a entrada **HDMI** do console.

---

## 2. Estrutura do Monorepo

```text
OberonTV/
├── core-protocol/                    # Módulo Kotlin JVM puro (zero dependências Android)
│   ├── src/main/kotlin/...           # Normalização de input, deadzone, curvas, ring buffer lock-free,
│   │                                 # framing binário OBTV/UDP v1, CRC-16 e métricas (RTT/jitter/drops)
│   ├── src/test/kotlin/...           # Testes unitários JVM rápidos
│   └── adapter-oberon/               # Módulo Kotlin JVM isolado (protocolo SamsidParty/OberonRemote)
│       ├── src/main/kotlin/...       # Codec 0x0A / 0xFA / 0xFF e servidor WebSocket RFC 6455 (:26401)
│       └── src/test/kotlin/...       # Testes de conformidade byte-a-byte com o app Xbox Oberon
├── android-tv-app/                   # App Android TV (shell, AndroidManifest, Leanback launcher)
│   ├── input/                        # Captura InputDevice (BT / 2.4 GHz) + USB Host HID + slots P1–P4
│   ├── service/                      # ForegroundService persistente, WakeLock, WifiLock, supervisor de reconexão
│   └── ui-tv/                        # Interface D-Pad first (escuro de alto contraste, acento #46638A)
├── tools/
│   └── udp-load-sim/                 # CLI Python (stdlib pura) para simular perda (1%/5%), jitter, bursts e mock Xbox WS
└── docs/
    ├── architecture.md               # Este documento
    └── protocol-contract.md          # Contrato byte-a-byte (OberonRemote + OBTV/UDP v1)
```

### Princípio de Isolamento do Adaptador
Toda lógica específica do **OberonRemote** (handshake `0x0A`, polling `0xFA`, layout 4×25 bytes `0xFF`, inversão de eixo Y, combo Menu+View e servidor WebSocket na porta `26401`) permanece encapsulada exclusivamente em `:core-protocol:adapter-oberon`. Caso o protocolo do Oberon mude no futuro — ou novos adaptadores sejam adicionados —, nem `:core-protocol`, nem `:android-tv-app:input`, nem `:android-tv-app:ui-tv` precisam ser reescritos.

---

## 3. Modelo de Threads e Hot Path de Baixíssima Latência

```mermaid
flowchart LR
    subgraph Input["Captura de Controles (Input Thread / Callbacks)"]
        BT["InputDevice\n(BT / 2.4 GHz)"]
        USB["USB Host HID\n(Fallback Raw HID)"]
        NORM["Deadzone + Curva\n+ Slots P1..P4"]
        BT --> NORM
        USB --> NORM
    end

    subgraph LockFree["Estado Compartilhado (Zero-Alloc)"]
        RB["Lock-Free Latest-Snapshot\nRing Buffer (4 slots)"]
    end

    subgraph Network["Hot Path de Rede (Dedicated IO Threads)"]
        WS["adapter-oberon\nWS Server :26401\n(TCP_NODELAY)"]
        UDP["OBTV/UDP Dataplane\n+ Heartbeat/Telemetry\n(:26402)"]
    end

    subgraph UI["Main Thread (Android TV UI)"]
        STATE["StateFlow (10-15 Hz)\nStatus, Slots, Ping/Jitter"]
    end

    NORM -->|"writeSlot() sem lock"| RB
    RB -->|"readLatest() pre-allocated buffer"| WS
    RB -->|"readLatest() pre-allocated buffer"| UDP
    WS -.->|"Rumble 0xFA"| NORM
    WS -.->|"Métricas atômicas"| STATE
    UDP -.->|"RTT / Jitter / Drops"| STATE
```

### Garantias de Desempenho no Hot Path
1. **Desacoplamento total da Main Thread:** captura de eixos/botões, serialização binária e I/O de socket nunca executam na UI thread.
2. **Zero alocação por frame:** buffers `ByteArray` de 100 bytes (Oberon), 122 bytes (OBTV/UDP) e 17 bytes (Rumble) são pré-alocados por conexão/canal e reutilizados; o framing usa operações diretas de bits (`ByteArray` + índices fixos), sem JSON e sem boxing de primitivos.
3. **Semântica "Latest-Wins" (Ring Buffer Lock-Free):** em controle de videogame, um input atrasado é pior do que descartar um intermediário. Um *ring buffer* de slots pré-alocados com índice atômico (`AtomicInteger` / *seqlock* ou troca de índice *double/triple-buffered*) garante que o loop de rede sempre leia o snapshot mais recente sem bloqueio (*wait-free* para o leitor), contabilizando sobrescritas apenas como métrica de telemetria.
4. **Canal de Heartbeat/Keepalive Separado:** sondas `HEARTBEAT_PING/PONG` e detecção de *stale connection* operam em ciclo independente com timeouts curtos, isolando o diagnóstico de rede do fluxo de inputs.

---

## 4. Persistência em Segundo Plano (Modo HDMI)

Quando o usuário muda a entrada da TV para o **HDMI do Xbox**, o Android TV envia `onStop()` à Activity do OberTV e pode tentar restringir CPU/Wi-Fi. Para evitar pausas na leitura de controles ou queda dos sockets:

1. **`ForegroundService` resiliente (`START_STICKY`):**
   - Mantém o servidor WebSocket (`:26401`), o canal UDP/heartbeat (`:26402`) e os leitores de controle ativos independentemente do ciclo de vida da Activity.
   - Exibe notificação persistente discreta com status da sessão e contagem de controles P1–P4.
2. **`PowerManager.WakeLock` (`PARTIAL_WAKE_LOCK`):**
   - Impede a CPU da TV de entrar em *deep sleep* enquanto o Modo HDMI estiver ativo (liberado imediatamente ao parar o serviço).
3. **`WifiManager.WifiLock` (`WIFI_MODE_FULL_LOW_LATENCY`):**
   - Reduz *power-save polling* do chip Wi-Fi da TV (principal causador de picos de jitter de 50–200 ms em Android TVs).
4. **Fluxo guiado de otimização de bateria:**
   - Verifica `PowerManager.isIgnoringBatteryOptimizations(packageName)` e oferece atalho D-Pad direto para `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (com fallback para configurações do app caso o fabricante bloqueie o intent direto).
5. **Supervisor de Reconexão e Recuperação de Rede:**
   - Monitora `ConnectivityManager.NetworkCallback` para detectar quedas/retornos de Wi-Fi/Ethernet, rebind automático do listener se o IP mudar e *backoff* exponencial com *jitter* (`250ms → 500ms → 1s → 2s → 4s → max 5s`) em tentativas de reconexão/sondagem.

---

## 5. Captura de Controles e Gerenciamento de Slots (P1–P4)

- **Via `InputManager` / `InputDevice` (padrão Android):** cobre controles Bluetooth (Xbox, DualSense, DualShock 4, 8BitDo, genéricos) e dongles USB 2.4 GHz que expõem HID gamepad padrão ao kernel Linux/Android.
- **Via Android USB Host (`UsbManager` / HID):** suporte complementar para controles USB/dongles que não são mapeados corretamente pelo `InputManager` ou exigem captura direta enquanto a Activity está em background (observação importante: em Android TV, `KeyEvent`/`MotionEvent` na Activity são pausados quando a TV troca para HDMI — por isso a arquitetura prevê validação e estratégia específica de leitura via USB Host HID / `InputDevice` listener e documentação clara das limitações do framework Android sem root, detalhadas para teste em hardware real).
- **Pipeline de Normalização (`core-protocol`):**
  - Deadzone radial escalonada para analógicos esquerdo e direito (evita *drift* sem criar salto brusco ao sair da zona morta).
  - Deadzone linear para gatilhos LT/RT.
  - Curva de resposta configurável (Linear `1.0` padrão; exponencial suave opcional).
- **Atribuição Determinística de Slots (P1–P4):**
  - Cada controle recebe um identificador estável (`descriptor` / `vendorId:productId:serial`).
  - Se o P2 desconectar e reconectar dentro da sessão, recupera preferencialmente o slot P2 sem embaralhar P1, P3 e P4.

---

## 6. Diretrizes de UI/UX (Android TV — D-Pad First)

- **Navegação 100% D-Pad:** foco explícito em todos os elementos interativos, ordem de navegação previsível (`nextFocus*`), zero elementos dependentes de toque ou mouse.
- **Paleta de alto contraste para distância de sofá (3 metros):**
  - Fundo principal: `#0D1117`
  - Superfícies / Cards: `#161D26` (borda sutil `#263242`)
  - Acento controlado (slate-blue): `#46638A` (estado focado/ativo `#5B7CA8`)
  - Texto primário: `#EEF2F7`, secundário: `#9AA7B8`
  - Indicadores semânticos sóbrios: Conectado `#3E8E6E`, Alerta `#C48A3A`, Erro `#B84A4A`
- **Restrições estéticas:** sem gradientes roxos/neon, sem emojis, sem animações pesadas; ícones vetoriais limpos (VectorDrawable) e tipografia sans-serif legível.
- **Tela principal enxuta:** IP da TV (para parear no Xbox) + IP/descoberta do Xbox na LAN, status da conexão/pareamento, slots P1–P4 em tempo real, métricas rápidas (RTT/jitter/drops) e botão principal de destaque **"Iniciar em segundo plano (Modo HDMI)"**.

---

## 7. Estratégia de Validação por Fase

| Fase | Foco | Validação Local |
| --- | --- | --- |
| **Fase 1** | Estudo OberonRemote, contrato, esqueleto e `udp-load-sim` | Auto-teste e simulação CLI do `udp-load-sim` (perda 0%, 1%, 5%, jitter, burst) + validação estrutural do projeto |
| **Fase 2** | `core-protocol` + `adapter-oberon` | Testes unitários JVM (serialização, pacotes inválidos, CRC, deadzone, ring buffer, RTT/jitter, conformidade Oberon) |
| **Fase 3** | Captura de controles (`input`) + `ForegroundService` (`service`) | Testes unitários de slots P1–P4, hot-plug, mapeamento HID/InputDevice e máquina de estados de reconexão |
| **Fase 4** | Interface Android TV (`ui-tv`) + montagem do APK | Build Gradle completo (`assembleDebug`), lint e testes de estado da UI |
| **Fase 5** | Validação & Hardening | Stress test integrado com `udp-load-sim` (perda 1% e 5%, jitter, reconexões), verificação de zero warnings críticos e checklist de hardware real |
