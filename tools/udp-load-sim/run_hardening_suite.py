#!/usr/bin/env python3
"""Suíte automatizada da Fase 5 (Validação & Hardening Local) do OberTV.

Executa cenários padronizados de rede adversa (1% e 5% de perda, jitter, reordenação,
corrupção de bits, bursts de input e reconexões) e valida invariantes de protocolo.
"""

from __future__ import annotations

import json
import sys
import time

from udp_load_sim import ImpairmentConfig, ImpairedUdpServer, run_udp_client


def run_scenario(
    name: str,
    impairment: ImpairmentConfig,
    *,
    duration_sec: float = 2.0,
    rate_hz: int = 250,
    burst_size: int = 1,
    reconnect_every_sec: float = 0.0,
) -> dict[str, object]:
    srv = ImpairedUdpServer("127.0.0.1", 0, impairment)
    srv.start()
    try:
        cli = run_udp_client(
            "127.0.0.1",
            srv.bound_port,
            duration_sec=duration_sec,
            rate_hz=rate_hz,
            active_slots=4,
            burst_size=burst_size,
            heartbeat_hz=25.0,
            reconnect_every_sec=reconnect_every_sec,
        )
        time.sleep(0.12)
    finally:
        srv.stop()

    return {
        "scenario": name,
        "client": cli.summary(),
        "server": srv.metrics.summary(),
    }


def main() -> int:
    results = [
        run_scenario(
            "baseline_0pct_loss_250hz",
            ImpairmentConfig(loss_pct=0.0, base_delay_ms=0.0, jitter_ms=0.0, seed=101),
            duration_sec=1.5,
            rate_hz=250,
        ),
        run_scenario(
            "wifi_1pct_loss_5ms_jitter_250hz",
            ImpairmentConfig(loss_pct=1.0, base_delay_ms=1.5, jitter_ms=5.0, seed=202),
            duration_sec=2.0,
            rate_hz=250,
        ),
        run_scenario(
            "degraded_5pct_loss_10ms_jitter_burst_reconnect",
            ImpairmentConfig(
                loss_pct=5.0,
                base_delay_ms=2.5,
                jitter_ms=10.0,
                reorder_pct=2.0,
                corrupt_pct=1.0,
                seed=303,
            ),
            duration_sec=2.5,
            rate_hz=250,
            burst_size=2,
            reconnect_every_sec=0.8,
        ),
    ]

    # Asserções de hardening
    base = results[0]
    assert base["server"]["crc_or_format_errors"] == 0, f"Erro inesperado no baseline: {base}"
    assert base["server"]["received_packets"] > 250, f"Throughput baixo no baseline: {base}"

    loss1 = results[1]
    assert loss1["server"]["crc_or_format_errors"] == 0, f"CRC falhou sem corrupção: {loss1}"
    assert loss1["client"]["srtt_ms"] > 0.0, f"RTT não medido em 1% loss: {loss1}"

    loss5 = results[2]
    assert loss5["client"]["reconnect_count"] >= 2, f"Reconexões não executadas: {loss5}"
    assert loss5["server"]["lost_packets"] > 0, f"Perda 5% não observada: {loss5}"
    assert loss5["server"]["crc_or_format_errors"] > 0, f"Corrupção 1% não detectada pelo CRC: {loss5}"
    assert loss5["client"]["jitter_ms"] > 0.0, f"Jitter não medido em 5% loss: {loss5}"

    print(json.dumps({"status": "PASS", "scenarios": results}, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
