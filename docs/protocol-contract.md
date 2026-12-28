# OberTV — Contrato de Protocolo

Este documento especifica, em nível de byte, o protocolo de rede do projeto de referência **OberonRemote** (`https://github.com/SamsidParty/OberonRemote.git`), validado diretamente a partir do código-fonte upstream, bem como o contrato binário estendido **OBTV/UDP v1** usado pelo `core-protocol` para telemetria (RTT, jitter, perdas), heartbeat independente e validação sob carga com `tools/udp-load-sim`.

---

## 1. Descoberta Crítica sobre a Topologia do OberonRemote

A inspeção do repositório `SamsidParty/OberonRemote` revela uma inversão de papéis fundamental em relação a clientes TCP/UDP convencionais:

| Papel | Dispositivo | Componente Upstream | Função de Rede |
| --- | --- | --- | --- |
| **Input Server ("Remote")** | **Android TV (OberTV)** | `Oberon.Remote` / `Oberon.Remote.Embedded` (`SocketServer.cs`) | **Servidor WebSocket (RFC 6455)** escutando em `ws://0.0.0.0:26401` |
| **Console / Injetor** | **Xbox Series S\|X** | `Oberon` (App UWP na Microsoft Store — `SocketClient.cs`, `InputForwarder.cs`) | **Cliente WebSocket** (`ClientWebSocket`) que conecta de saída ao IP do Remote na porta TCP `26401` |

### Consequências Diretas para o OberTV
1. **Compatibilidade 100% com o app oficial Oberon no Xbox:** o módulo `core-protocol/adapter-oberon` **deve** expor um servidor WebSocket binário na porta TCP `26401` (`TCP_NODELAY = true`, frames binários sem alocação no *hot path*), mantendo estrita aderência aos opcodes `0x0A`, `0xFA` e `0xFF`.
2. **Descoberta no OberonRemote upstream:** o app UWP do Xbox importa `Rssdp` em `App.xaml.cs` / `Oberon.csproj`, mas **não o utiliza** no código atual. O pareamento no Xbox é feito manualmente digitando o endereço IP LAN exibido pelo Remote (`MainPage.xaml.cs` → `AddRemote` → `FinishRemotePairing`).
3. **Sem autenticação criptográfica no upstream:** o modelo de segurança do OberonRemote é baseado em confiança na rede local (LAN). O Xbox persiste até **4 remotes pareados** em `settings.json` (`DisplayName`, `InternalID`, `IPAddress`).
4. **Persistência no lado Xbox:** o app UWP do Xbox reproduz um áudio silencioso em loop (`Data/idle.wav` em `Persistence.cs`) para evitar suspensão em segundo plano enquanto jogos estão ativos, e injeta controles virtuais via `Windows.UI.Input.Preview.Injection.InputInjector`.

---

## 2. Fluxo de Conexão, Pareamento e Sessão (OberonRemote)

### 2.1 Formatação de Endereço (`Oberon/Networking.cs`)
Quando o usuário digita o IP do Android TV no Xbox (ex.: `192.168.1.50`), o Xbox chama `Networking.FormatWebSocketHost(ip)`:
- Adiciona prefixo `ws://` se ausente (nota: há um bug no upstream na linha 16 onde `!StartsWith("ws://") || StartsWith("wss://")` causa prefixo duplicado se o usuário digitar `wss://`; o formato esperado é apenas IPv4 ou `ip:porta`).
- Remove barra final `/` se presente.
- Se não houver porta explícita (`Split(':').Count() < 3`), anexa `:26401`.
- Anexa `/` ao final → resultado canônico: `ws://192.168.1.50:26401/`.

### 2.2 Fluxo de Pareamento (`Oberon/ConnectionTester.cs`)

```mermaid
sequenceDiagram
    participant Xbox as Xbox (Oberon UWP Client)
    participant TV as Android TV (OberTV WS Server :26401)

    Xbox->>TV: TCP SYN + HTTP Upgrade (WebSocket RFC 6455)
    TV-->>Xbox: HTTP 101 Switching Protocols
    TV->>Xbox: Binary Frame [0x0A, UTF-8 MachineName]
    Note over Xbox: Valida MessageType == Binary e buffer[0] == 0x0A
    Note over Xbox: Extrai DisplayName via UTF8(buf).Split('\0')[0].Split('\n')[1]
    Xbox->>TV: WebSocket Close (1000 NormalClosure)
    Note over Xbox: Salva PairedRemote em settings.json
```

#### Regras do Pacote de Handshake (`0x0A`)
- **Direção:** Servidor (OberTV) → Cliente (Xbox), enviado **imediatamente** no evento `OnOpen`.
- **Tipo de frame WebSocket:** `Binary` (`opcode = 0x02`).
- **Layout:**

| Offset | Tamanho | Tipo | Valor / Descrição |
| --- | --- | --- | --- |
| `0` | 1 byte | `uint8` | `0x0A` (10 decimal — corresponde a `\n` em ASCII/UTF-8) |
| `1..N` | `1..254` bytes | `UTF-8` | Nome de exibição do dispositivo (ex.: `"OberTV LivingRoom"`) |

- **Restrições críticas descobertas no código do Xbox:**
  1. `ConnectionTester.cs` aloca `new byte[256]`. O frame inteiro **nunca deve exceder 255 bytes** (recomendado `<= 64` bytes para o nome).
  2. Como `MainPage.xaml.cs` extrai o nome fazendo `connectionResult.Split("\n")[1]` sobre `"Success" + Encoding.UTF8.GetString(buffer).Split("\0")[0]`, o `MachineName` **não pode conter** `0x0A` (`\n`), `0x0D` (`\r`) nem `0x00` (`\0`), e **não deve ser vazio**.

### 2.3 Fluxo de Sessão Ativa (`Oberon/SocketClient.cs` ↔ `SocketServer.cs`)

```mermaid
sequenceDiagram
    participant Xbox as Xbox (SocketClient)
    participant TV as Android TV (OberTV adapter-oberon)

    Xbox->>TV: WebSocket Connect (ws://<TV_IP>:26401/)
    TV->>Xbox: Binary Frame [0x0A, MachineName] (OnOpen)
    loop Enquanto WebSocketState == Open
        Xbox->>TV: Binary Frame [0xFA, Rumble P1..P4 (16 bytes)] (17 bytes)
        TV->>TV: Atualiza estado de vibração + lê snapshot lock-free P1..P4
        TV->>Xbox: Binary Frame [0xFF, Slot P1..P4 (100 bytes)]
        Xbox->>Xbox: OnMessage(buf) -> Injeta InputForwarder[0..3]
    end
```

#### Particularidade Crítica de Pipeline (Descoberta na Inspeção)
Em `Oberon/SocketClient.cs` (linhas 38–59), o cliente Xbox entra imediatamente no loop `Send(0xFA) -> Receive()` **sem** descartar previamente o frame `0x0A` enviado no `OnOpen`:
1. No `OnOpen`, o servidor envia o frame `0x0A`.
2. Na iteração 1, o Xbox envia `0xFA #1`, e `ReceiveAsync` lê o frame `0x0A` (ignorado em `OnMessage` pois `data[0] != 0xFF`).
3. Na iteração 2, o Xbox envia `0xFA #2`, e `ReceiveAsync` lê a resposta `0xFF #1` (referente ao `0xFA #1`).

**Implicações obrigatórias para o `adapter-oberon`:**
- **DEVE** enviar o frame `0x0A` no `OnOpen` (sem ele, o pareamento em `ConnectionTester.cs` trava/falha).
- **NUNCA** enviar frames `0xFF` não solicitados (push livre). Toda resposta `0xFF` deve ser estritamente 1:1 para cada `0xFA` recebido, evitando acúmulo de fila no buffer TCP do Xbox e explosão de latência.
- O servidor deve responder ao `0xFA` com o snapshot mais recente do *ring buffer* imediatamente, com `TCP_NODELAY = true`, para manter o tempo de ciclo mínimo.

---

## 3. Formato Binário dos Pacotes OberonRemote

### 3.1 Requisição de Poll + Rumble (`0xFA`) — Xbox → OberTV
- **Frame WebSocket:** `Binary` (`opcode = 0x02`).
- **Tamanho:** **17 bytes** (padrão do Xbox `SocketClient.cs`) ou **1 byte** (legado / `CertificationServer`, sem dados de rumble).
- **Layout:**

| Offset | Tamanho | Campo | Faixa | Descrição |
| --- | --- | --- | --- | --- |
| `0` | 1 byte | `Magic` | `0xFA` | Identifica requisição de estado dos controles |
| `1` | 1 byte | `P1.LeftMotor` | `0..255` | Motor de baixa frequência (pesado) do slot P1 |
| `2` | 1 byte | `P1.RightMotor` | `0..255` | Motor de alta frequência (leve) do slot P1 |
| `3` | 1 byte | `P1.LeftTrigger` | `0..255` | Motor do gatilho esquerdo (Impulse Trigger) P1 |
| `4` | 1 byte | `P1.RightTrigger` | `0..255` | Motor do gatilho direito (Impulse Trigger) P1 |
| `5..8` | 4 bytes | `P2.Rumble` | `0..255` | Mesmo layout `[Left, Right, LT, RT]` para P2 |
| `9..12` | 4 bytes | `P3.Rumble` | `0..255` | Mesmo layout `[Left, Right, LT, RT]` para P3 |
| `13..16` | 4 bytes | `P4.Rumble` | `0..255` | Mesmo layout `[Left, Right, LT, RT]` para P4 |

> **Nota upstream:** atualmente o app UWP no Xbox só pulsa `RumbleValues = 255` por 50 ms quando o botão Xbox/Guide é acionado (`InputForwarder.cs`), mas o protocolo transporta os 4 motores por slot e o `adapter-oberon` deve decodificá-los integralmente.

### 3.2 Estado dos Controles (`0xFF`) — OberTV → Xbox
- **Frame WebSocket:** `Binary` (`opcode = 0x02`).
- **Tamanho fixo:** **100 bytes** = **4 slots × 25 bytes** (`slot ∈ {0, 1, 2, 3}`, `offset = slot * 25`).
- **Endianness:** **Little-Endian** (`Int16` com sinal em complemento de 2).

#### Semântica de Presença de Slot (Byte `offset + 0`)
- **Slot 0 (`offset = 0`, P1):** `data[0]` **DEVE ser sempre `0xFF`** (mesmo sem controle físico conectado, com eixos e botões zerados), porque o Xbox valida o pacote inteiro com `if (data[0] == 0xFF)` e sempre mantém `InputInjectors[0]` ativo enquanto conectado.
- **Slots 1, 2, 3 (`offset = 25, 50, 75`, P2..P4):**
  - `data[offset] == 0xFF`: slot conectado — Xbox instancia `InputForwarder` (se nulo) e injeta o estado.
  - `data[offset] == 0x00` (qualquer valor `!= 0xFF`): slot desconectado — Xbox chama `Reset()`, desregistra o controle virtual e anula `InputInjectors[i]`. O OberTV zera todos os 25 bytes (`offset..offset+24`) para slots vazios.

#### Layout de Cada Slot (25 bytes a partir de `offset = slot * 25`)

| Offset Relativo | Tamanho | Tipo | Campo | Faixa na Rede | Conversão no Xbox (`InputForwarder.cs`) |
| --- | --- | --- | --- | --- | --- |
| `+0` | 1 byte | `uint8` | `SlotMagic` | `0xFF` ou `0x00` | Presença do controle (`0xFF` = ativo) |
| `+1..+2` | 2 bytes | `int16 LE` | `LeftThumbstickX` | `-32767..+32767` | `val / +32767.0` (`-1.0` Esq → `+1.0` Dir) |
| `+3..+4` | 2 bytes | `int16 LE` | `LeftThumbstickY` | `-32767..+32767` | **`val / -32767.0`** (**INVERTIDO**: `-32767` = Cima, `+32767` = Baixo) |
| `+5..+6` | 2 bytes | `int16 LE` | `RightThumbstickX` | `-32767..+32767` | `val / +32767.0` (`-1.0` Esq → `+1.0` Dir) |
| `+7..+8` | 2 bytes | `int16 LE` | `RightThumbstickY` | `-32767..+32767` | **`val / -32767.0`** (**INVERTIDO**: `-32767` = Cima, `+32767` = Baixo) |
| `+9..+10` | 2 bytes | `int16 LE` | `LeftTrigger` | `0..+32767` | `val / +32767.0` (`0.0` → `+1.0`) |
| `+11..+12` | 2 bytes | `int16 LE` | `RightTrigger` | `0..+32767` | `val / +32767.0` (`0.0` → `+1.0`) |
| `+13` | 1 byte | `uint8` | `ButtonGroup1` | bitmask | Ver tabela abaixo |
| `+14` | 1 byte | `uint8` | `ButtonGroup2` | bitmask | Ver tabela abaixo |
| `+15..+24` | 10 bytes | `uint8[10]` | `Reserved` | `0x00` | Preenchido com zeros |

> **Regra de Clamping:** nunca emitir `-32768` (`Int16.MinValue`), pois `-32768 / 32767.0 = -1.0000305`, podendo violar o intervalo `[-1.0, 1.0]` da API do Windows. Todos os eixos devem ser limitados estritamente a `[-32767, +32767]` e gatilhos a `[0, +32767]`.

#### Convenção de Eixo Y (Interno vs Android vs Oberon Wire)
- **Espaço Normalizado Interno (`core-protocol`):** cartesiano padrão — `X: -1.0 (Esquerda) .. +1.0 (Direita)`, `Y: +1.0 (Cima) .. -1.0 (Baixo)`.
- **Android `MotionEvent` (`AXIS_Y`, `AXIS_RZ`):** fornece `-1.0` para Cima e `+1.0` para Baixo → a camada `input` nega o eixo Y ao normalizar (`normalizedY = -androidAxisY`).
- **Serialização `adapter-oberon`:** multiplica `normalizedY` por `-32767`, restaurando `-32767` para Cima e `+32767` para Baixo conforme esperado pelo `InputForwarder.cs` do Xbox.

#### Mapa de Bits — `ButtonGroup1` (`offset + 13`)

| Bit | Máscara | Botão Xbox | Observação |
| --- | --- | --- | --- |
| `7` (MSB) | `0x80` (`1 << 7`) | `A` (South) | — |
| `6` | `0x40` (`1 << 6`) | `B` (East) | — |
| `5` | `0x20` (`1 << 5`) | `X` (West) | — |
| `4` | `0x10` (`1 << 4`) | `Y` (North) | — |
| `3` | `0x08` (`1 << 3`) | `LB` (LeftShoulder) | — |
| `2` | `0x04` (`1 << 2`) | `RB` (RightShoulder) | — |
| `1` | `0x02` (`1 << 1`) | `Menu` (Start) | Se pressionado junto com `View`, dispara Guide |
| `0` (LSB) | `0x01` (`1 << 0`) | `View` (Back/Select) | Se pressionado junto com `Menu`, dispara Guide |

#### Mapa de Bits — `ButtonGroup2` (`offset + 14`)

| Bit | Máscara | Botão Xbox | Observação |
| --- | --- | --- | --- |
| `7` (MSB) | `0x80` (`1 << 7`) | Reservado (`0`) | Sempre `0` |
| `6` | `0x40` (`1 << 6`) | `LS` (LeftThumbstick) | Clique do analógico esquerdo |
| `5` | `0x20` (`1 << 5`) | `RS` (RightThumbstick) | Clique do analógico direito |
| `4` | `0x10` (`1 << 4`) | `DPadUp` | — |
| `3` | `0x08` (`1 << 3`) | `DPadDown` | — |
| `2` | `0x04` (`1 << 2`) | `DPadLeft` | — |
| `1` | `0x02` (`1 << 1`) | `DPadRight` | — |
| `0` (LSB) | `0x01` (`1 << 0`) | `Xbox / Guide` | Edge-triggered no Xbox (`InjectedInputShortcut.Start`) |

---

## 4. Contrato Binário Estendido OBTV/UDP v1 (Telemetria, Heartbeat e Simulador de Carga)

Para atender aos requisitos de *hot path* UDP de baixíssima latência, heartbeat/keepalive em canal separado, métricas locais em tempo real (RTT, jitter RFC 3550, perdas/drops) e validação automatizada com `tools/udp-load-sim`, o `core-protocol` define o envelope binário **OBTV v1** (compacto, alinhado em 20 bytes de cabeçalho, **Big-Endian / Network Byte Order** no cabeçalho e payload binário puro, zero JSON):

### 4.1 Cabeçalho OBTV v1 (20 bytes fixos)

| Offset | Tamanho | Tipo | Campo | Descrição |
| --- | --- | --- | --- | --- |
| `0..1` | 2 bytes | `uint8[2]` | `Magic` | `0x4F, 0x42` (`"OB"`) |
| `2` | 1 byte | `uint8` | `Version` | `0x01` |
| `3` | 1 byte | `uint8` | `PacketType` | Ver enum abaixo |
| `4` | 1 byte | `uint8` | `Flags` | Bit 0: `ACK_REQ`, Bit 1: `HDMI_BG_MODE`, demais `0` |
| `5` | 1 byte | `uint8` | `SlotMask` | Bitmask `0..3` dos slots P1..P4 conectados |
| `6..7` | 2 bytes | `uint16 BE` | `PayloadLength` | Tamanho em bytes do payload (`0..1024`) |
| `8..11` | 4 bytes | `uint32 BE` | `Sequence` | Sequência monotônica por sessão (detecção de perda/reordenação) |
| `12..19` | 8 bytes | `int64 BE` | `TimestampNs` | Timestamp monotônico do emissor em nanossegundos (`System.nanoTime()`) |
| `20..20+L-1` | `L` bytes | `bytes` | `Payload` | Conteúdo dependente de `PacketType` |
| `20+L..21+L` | 2 bytes | `uint16 BE` | `Crc16` | CRC-16/CCITT-FALSE sobre bytes `0..(20+L-1)` |

- **Tamanho total do datagrama:** `22 + PayloadLength` bytes (para estado completo de 4 controles: `22 + 100 = 122` bytes — muito abaixo do MTU Ethernet de 1500 bytes, sem fragmentação IP).

### 4.2 Tipos de Pacote (`PacketType`)

| Valor | Nome | Payload | Uso |
| --- | --- | --- | --- |
| `0x01` | `INPUT_STATE` | 100 bytes (formato canônico Oberon 4×25B) | Transporte UDP de estado dos controles / relay / benchmark |
| `0x02` | `RUMBLE_FEEDBACK` | 17 bytes (`0xFA` + 4×4B rumble) | Retorno de vibração |
| `0x10` | `HEARTBEAT_PING` | 8 bytes (`echoTimestampNs` ou `0`) | Keepalive e medição de RTT/jitter |
| `0x11` | `HEARTBEAT_PONG` | 8 bytes (`originTimestampNs` ecoado) | Resposta imediata de RTT/jitter |
| `0x20` | `DISCOVERY_PROBE` | 0 bytes | Descoberta local LAN (broadcast/multicast na porta UDP `26402`) |
| `0x21` | `DISCOVERY_ANNOUNCE` | `UTF-8` (`deviceName|wsPort|udpPort`) | Anúncio de serviço OberTV na LAN |

### 4.3 Validação Estrita de Pacotes Inválidos
O parser de `core-protocol` rejeita sem lançar exceções alocadas no *hot path* qualquer pacote que viole:
1. Tamanho mínimo `< 22` bytes ou `buffer.size < 22 + payloadLength`.
2. `Magic != 0x4F42` ou `Version != 0x01`.
3. `PacketType` desconhecido ou `PayloadLength` incompatível com o tipo (ex.: `INPUT_STATE` != 100 bytes; `HEARTBEAT_PING`/`PONG` != 8 bytes).
4. `CRC-16/CCITT-FALSE` divergente (corrupção em trânsito).
5. Sequência duplicada ou muito antiga fora da janela deslizante (contabilizada como *out-of-order / drop* nas métricas).

### 4.4 Cálculo de Métricas (RTT, Jitter e Drops)
- **RTT instantâneo:** `rttNs = nowNs - originTimestampNs` (em `HEARTBEAT_PONG` ou em ciclos `0xFA -> 0xFF` do WebSocket).
- **RTT suavizado (EWMA):** `srtt = 0.875 * srtt + 0.125 * rtt`.
- **Jitter (RFC 3550):** `D = |transit_i - transit_{i-1}|`; `J = J + (|D| - J) / 16`.
- **Taxa de perda / drops:** rastreada por lacunas no `Sequence` (`expectedSeq` vs `receivedSeq`) em janela móvel e contador de descartes do *ring buffer* quando o produtor sobrescreve snapshots não enviados.
