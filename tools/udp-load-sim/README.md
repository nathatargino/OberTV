# OberTV — `udp-load-sim`

Utilitário CLI em **Python 3 (apenas biblioteca padrão)** para testar o protocolo binário **OBTV/UDP v1** sob condições adversas de rede (perda de pacotes, jitter, reordenação, corrupção de bits, bursts e reconexões) e emular o cliente **Xbox Oberon** via WebSocket RFC 6455 (`:26401`).

## Exemplos de Uso

### 1. Executar a suíte de testes do simulador e contrato
```powershell
python tools\udp-load-sim\test_udp_load_sim.py -v
```

### 2. Loopback local simulando 1% de perda + jitter de 5 ms (250 Hz)
```powershell
python tools\udp-load-sim\udp_load_sim.py loopback --duration-sec 3 --rate-hz 250 --loss-pct 1 --jitter-ms 5
```

### 3. Loopback local simulando 5% de perda + jitter de 10 ms + burst + reconexões
```powershell
python tools\udp-load-sim\udp_load_sim.py loopback --duration-sec 3 --rate-hz 250 --burst-size 2 --loss-pct 5 --base-delay-ms 3 --jitter-ms 10 --reorder-pct 2 --corrupt-pct 1 --reconnect-every-sec 1.0
```

### 4. Emular o cliente Xbox Oberon contra o `adapter-oberon` (`:26401`)
```powershell
python tools\udp-load-sim\udp_load_sim.py xbox-mock --host 127.0.0.1 --port 26401 --polls 200
```
