"""Métricas de latência (EWMA RTT), jitter RFC 3550, perdas e out-of-order."""

from __future__ import annotations

from dataclasses import dataclass, field


@dataclass
class NetworkMetrics:
    """Acumulador de telemetria em tempo real para simulações e diagnóstico."""

    sent_packets: int = 0
    received_packets: int = 0
    lost_packets: int = 0
    out_of_order_packets: int = 0
    duplicate_packets: int = 0
    crc_or_format_errors: int = 0
    reconnect_count: int = 0

    srtt_ms: float = 0.0
    jitter_ms: float = 0.0
    min_rtt_ms: float = float("inf")
    max_rtt_ms: float = 0.0

    _has_rtt: bool = False
    _last_rtt_ms: float | None = None
    _highest_seq: int | None = None
    _seen_recent: set[int] = field(default_factory=set)
    _rtt_samples_ms: list[float] = field(default_factory=list)

    def record_rtt_ns(self, rtt_ns: int) -> None:
        rtt_ms = max(0.0, rtt_ns / 1_000_000.0)
        self._rtt_samples_ms.append(rtt_ms)
        if rtt_ms < self.min_rtt_ms:
            self.min_rtt_ms = rtt_ms
        if rtt_ms > self.max_rtt_ms:
            self.max_rtt_ms = rtt_ms

        if not self._has_rtt:
            self.srtt_ms = rtt_ms
            self.jitter_ms = 0.0
            self._has_rtt = True
        else:
            # EWMA (alpha = 1/8)
            self.srtt_ms = 0.875 * self.srtt_ms + 0.125 * rtt_ms
            # Jitter suavizado estilo RFC 3550 (J = J + (|D| - J) / 16)
            assert self._last_rtt_ms is not None
            diff = abs(rtt_ms - self._last_rtt_ms)
            self.jitter_ms = self.jitter_ms + (diff - self.jitter_ms) / 16.0

        self._last_rtt_ms = rtt_ms

    def record_sequence(self, seq: int) -> None:
        self.received_packets += 1

        if seq in self._seen_recent:
            self.duplicate_packets += 1
            return

        self._seen_recent.add(seq)
        if len(self._seen_recent) > 4096:
            cutoff = seq - 2048
            self._seen_recent = {s for s in self._seen_recent if s >= cutoff}

        if self._highest_seq is None:
            self._highest_seq = seq
            return

        if seq > self._highest_seq:
            gap = seq - self._highest_seq - 1
            if gap > 0:
                self.lost_packets += gap
            self._highest_seq = seq
        else:
            # Chegou atrasado (reordenado): desconta da estimativa de perdidos
            self.out_of_order_packets += 1
            if self.lost_packets > 0:
                self.lost_packets -= 1

    def percentile_ms(self, p: float) -> float:
        if not self._rtt_samples_ms:
            return 0.0
        ordered = sorted(self._rtt_samples_ms)
        idx = int(round((p / 100.0) * (len(ordered) - 1)))
        idx = max(0, min(len(ordered) - 1, idx))
        return ordered[idx]

    @property
    def loss_rate_pct(self) -> float:
        total = self.received_packets + self.lost_packets
        if total == 0:
            return 0.0
        return (self.lost_packets / float(total)) * 100.0

    def summary(self) -> dict[str, float | int]:
        return {
            "sent_packets": self.sent_packets,
            "received_packets": self.received_packets,
            "lost_packets": self.lost_packets,
            "loss_rate_pct": round(self.loss_rate_pct, 3),
            "out_of_order_packets": self.out_of_order_packets,
            "duplicate_packets": self.duplicate_packets,
            "crc_or_format_errors": self.crc_or_format_errors,
            "reconnect_count": self.reconnect_count,
            "srtt_ms": round(self.srtt_ms, 3),
            "jitter_ms": round(self.jitter_ms, 3),
            "min_rtt_ms": round(self.min_rtt_ms if self._has_rtt else 0.0, 3),
            "p50_rtt_ms": round(self.percentile_ms(50), 3),
            "p95_rtt_ms": round(self.percentile_ms(95), 3),
            "p99_rtt_ms": round(self.percentile_ms(99), 3),
            "max_rtt_ms": round(self.max_rtt_ms, 3),
        }
