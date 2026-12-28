#!/usr/bin/env python3
"""OberTV UDP Load Simulator & Xbox Oberon Mock Client.

Modos:
  - server   : Receptor OBTV/UDP v1 com injeção opcional de perda, jitter, atraso, reordenação e corrupção.
  - client   : Gerador de carga OBTV/UDP v1 (bursts de input + heartbeat independente + reconexões).
  - loopback : Executa servidor + cliente em loopback local em um único comando para validação rápida.
  - xbox-mock: Cliente WebSocket RFC 6455 (stdlib pura) que emula o app Xbox Oberon (0x0A / 0xFA -> 0xFF).
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import heapq
import json
import math
import os
import random
import socket
import struct
import sys
import threading
import time
from dataclasses import dataclass

from metrics import NetworkMetrics
from protocol import (
    BG1_A,
    BG1_B,
    BG2_DPAD_UP,
    ControllerSlotState,
    FLAG_HDMI_BACKGROUND_MODE,
    OBERON_OPCODE_CONTROLLER_STATE,
    OBERON_OPCODE_HANDSHAKE,
    OBERON_STATE_PACKET_SIZE,
    OBERON_WS_PORT,
    ProtocolError,
    TYPE_HEARTBEAT_PING,
    TYPE_HEARTBEAT_PONG,
    TYPE_INPUT_STATE,
    decode_oberon_state,
    decode_obtv_packet,
    encode_oberon_poll_request,
    encode_oberon_state,
    encode_obtv_packet,
)


@dataclass(slots=True)
class ImpairmentConfig:
    loss_pct: float = 0.0
    base_delay_ms: float = 0.0
    jitter_ms: float = 0.0
    reorder_pct: float = 0.0
    corrupt_pct: float = 0.0
    seed: int = 42


class ImpairedUdpServer:
    """Servidor OBTV/UDP v1 com fila de entrega temporizada para simular rede real."""

    def __init__(self, host: str, port: int, impairment: ImpairmentConfig) -> None:
        self.impairment = impairment
        self.rng = random.Random(impairment.seed)
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.sock.bind((host, port))
        self.sock.settimeout(0.05)
        self.bound_port = self.sock.getsockname()[1]
        self.metrics = NetworkMetrics()
        self._stop = threading.Event()
        self._queue: list[tuple[float, int, bytes, tuple[str, int]]] = []
        self._queue_seq = 0
        self._lock = threading.Lock()
        self._rx_thread: threading.Thread | None = None
        self._tx_thread: threading.Thread | None = None

    def start(self) -> None:
        self._rx_thread = threading.Thread(target=self._rx_loop, name="obtv-sim-rx", daemon=True)
        self._tx_thread = threading.Thread(target=self._tx_loop, name="obtv-sim-tx", daemon=True)
        self._rx_thread.start()
        self._tx_thread.start()

    def stop(self) -> None:
        self._stop.set()
        if self._rx_thread:
            self._rx_thread.join(timeout=1.0)
        if self._tx_thread:
            self._tx_thread.join(timeout=1.0)
        self.sock.close()

    def _schedule_delivery(self, raw: bytes, addr: tuple[str, int]) -> None:
        if self.impairment.loss_pct > 0.0 and self.rng.random() * 100.0 < self.impairment.loss_pct:
            return

        payload = bytearray(raw)
        if self.impairment.corrupt_pct > 0.0 and self.rng.random() * 100.0 < self.impairment.corrupt_pct:
            idx = self.rng.randrange(len(payload))
            payload[idx] ^= 0xFF

        delay_ms = self.impairment.base_delay_ms
        if self.impairment.jitter_ms > 0.0:
            delay_ms += self.rng.uniform(0.0, self.impairment.jitter_ms)
        if self.impairment.reorder_pct > 0.0 and self.rng.random() * 100.0 < self.impairment.reorder_pct:
            delay_ms += max(5.0, self.impairment.jitter_ms * 2.0)

        deliver_at = time.monotonic() + (delay_ms / 1000.0)
        with self._lock:
            self._queue_seq += 1
            heapq.heappush(self._queue, (deliver_at, self._queue_seq, bytes(payload), addr))

    def _rx_loop(self) -> None:
        while not self._stop.is_set():
            try:
                raw, addr = self.sock.recvfrom(2048)
            except TimeoutError:
                continue
            except OSError:
                break
            self._schedule_delivery(raw, addr)

    def _tx_loop(self) -> None:
        while not self._stop.is_set():
            item = None
            with self._lock:
                if self._queue and self._queue[0][0] <= time.monotonic():
                    item = heapq.heappop(self._queue)
            if item is None:
                time.sleep(0.0005)
                continue

            _, _, raw, addr = item
            self._process_packet(raw, addr)

    def _process_packet(self, raw: bytes, addr: tuple[str, int]) -> None:
        try:
            pkt = decode_obtv_packet(raw)
        except ProtocolError:
            self.metrics.crc_or_format_errors += 1
            return

        if pkt.packet_type == TYPE_INPUT_STATE:
            self.metrics.record_sequence(pkt.sequence)
            # Valida também o payload Oberon de 100 bytes
            try:
                decode_oberon_state(pkt.payload)
            except ProtocolError:
                self.metrics.crc_or_format_errors += 1
        elif pkt.packet_type == TYPE_HEARTBEAT_PING:
            pong = encode_obtv_packet(
                packet_type=TYPE_HEARTBEAT_PONG,
                sequence=pkt.sequence,
                timestamp_ns=time.monotonic_ns(),
                payload=pkt.payload,
                flags=pkt.flags,
                slot_mask=pkt.slot_mask,
            )
            try:
                self.sock.sendto(pong, addr)
            except OSError:
                pass


def _synthetic_slots(step: int, active_slots: int) -> list[ControllerSlotState]:
    angle = step * 0.08
    slots: list[ControllerSlotState] = []
    for i in range(4):
        if i < active_slots:
            slots.append(
                ControllerSlotState(
                    connected=True,
                    left_x=math.sin(angle + i),
                    left_y=math.cos(angle + i),
                    right_x=math.cos(angle * 0.5),
                    right_y=math.sin(angle * 0.5),
                    left_trigger=0.5 + 0.5 * math.sin(angle),
                    right_trigger=0.5 + 0.5 * math.cos(angle),
                    button_group_1=BG1_A if (step % 4 == 0) else BG1_B,
                    button_group_2=BG2_DPAD_UP if (step % 10 == 0) else 0,
                )
            )
        else:
            slots.append(ControllerSlotState(connected=False))
    return slots


def run_udp_client(
    host: str,
    port: int,
    *,
    duration_sec: float,
    rate_hz: int,
    active_slots: int = 2,
    burst_size: int = 1,
    heartbeat_hz: float = 20.0,
    reconnect_every_sec: float = 0.0,
) -> NetworkMetrics:
    metrics = NetworkMetrics()
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.settimeout(0.01)
    target = (host, port)

    stop = threading.Event()

    def pong_reader() -> None:
        while not stop.is_set():
            try:
                raw, _ = sock.recvfrom(2048)
            except TimeoutError:
                continue
            except OSError:
                break
            try:
                pkt = decode_obtv_packet(raw)
            except ProtocolError:
                metrics.crc_or_format_errors += 1
                continue
            if pkt.packet_type == TYPE_HEARTBEAT_PONG and len(pkt.payload) == 8:
                origin_ns = struct.unpack(">q", pkt.payload)[0]
                metrics.record_rtt_ns(time.monotonic_ns() - origin_ns)

    reader = threading.Thread(target=pong_reader, name="obtv-sim-pong", daemon=True)
    reader.start()

    interval_sec = 1.0 / max(1, rate_hz)
    hb_interval_sec = 1.0 / max(1.0, heartbeat_hz)
    start_t = time.monotonic()
    next_send = start_t
    next_hb = start_t
    next_reconnect = start_t + reconnect_every_sec if reconnect_every_sec > 0.0 else float("inf")
    seq = 0
    hb_seq = 0
    slot_mask = (1 << active_slots) - 1

    try:
        while True:
            now = time.monotonic()
            if now - start_t >= duration_sec:
                break

            if now >= next_reconnect:
                old_sock = sock
                sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                sock.settimeout(0.01)
                old_sock.close()
                metrics.reconnect_count += 1
                next_reconnect = now + reconnect_every_sec

            if now >= next_hb:
                hb_seq += 1
                now_ns = time.monotonic_ns()
                ping = encode_obtv_packet(
                    packet_type=TYPE_HEARTBEAT_PING,
                    sequence=hb_seq,
                    timestamp_ns=now_ns,
                    payload=struct.pack(">q", now_ns),
                    flags=FLAG_HDMI_BACKGROUND_MODE,
                    slot_mask=slot_mask,
                )
                try:
                    sock.sendto(ping, target)
                except OSError:
                    pass
                next_hb += hb_interval_sec

            if now >= next_send:
                for _ in range(max(1, burst_size)):
                    seq += 1
                    payload = encode_oberon_state(_synthetic_slots(seq, active_slots))
                    pkt = encode_obtv_packet(
                        packet_type=TYPE_INPUT_STATE,
                        sequence=seq,
                        timestamp_ns=time.monotonic_ns(),
                        payload=payload,
                        flags=FLAG_HDMI_BACKGROUND_MODE,
                        slot_mask=slot_mask,
                    )
                    try:
                        sock.sendto(pkt, target)
                        metrics.sent_packets += 1
                    except OSError:
                        pass
                next_send += interval_sec
            else:
                time.sleep(min(0.001, max(0.0, next_send - now)))
    finally:
        # Pequena janela para drenar pongs em trânsito
        time.sleep(0.08)
        stop.set()
        reader.join(timeout=1.0)
        sock.close()

    return metrics


# --- Pure-Python RFC 6455 WebSocket Mock Xbox Client ---

def _ws_send_binary(sock: socket.socket, payload: bytes) -> None:
    """Envia frame binário mascarado (obrigatório cliente->servidor pela RFC 6455)."""
    mask_key = os.urandom(4)
    length = len(payload)
    header = bytearray([0x82])  # FIN=1, opcode=0x2 (binary)
    if length < 126:
        header.append(0x80 | length)
    elif length < 65536:
        header.append(0x80 | 126)
        header.extend(struct.pack(">H", length))
    else:
        header.append(0x80 | 127)
        header.extend(struct.pack(">Q", length))
    header.extend(mask_key)
    masked = bytes(b ^ mask_key[i & 3] for i, b in enumerate(payload))
    sock.sendall(bytes(header) + masked)


def _recv_exact(sock: socket.socket, n: int) -> bytes:
    buf = bytearray()
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise EOFError("Conexão WebSocket encerrada pelo servidor")
        buf.extend(chunk)
    return bytes(buf)


def _ws_recv_frame(sock: socket.socket) -> tuple[int, bytes]:
    b1, b2 = _recv_exact(sock, 2)
    opcode = b1 & 0x0F
    masked = (b2 & 0x80) != 0
    length = b2 & 0x7F
    if length == 126:
        length = struct.unpack(">H", _recv_exact(sock, 2))[0]
    elif length == 127:
        length = struct.unpack(">Q", _recv_exact(sock, 8))[0]
    mask_key = _recv_exact(sock, 4) if masked else b""
    data = _recv_exact(sock, length)
    if masked:
        data = bytes(b ^ mask_key[i & 3] for i, b in enumerate(data))
    return opcode, data


def run_xbox_mock_client(host: str, port: int, polls: int, timeout_sec: float = 3.0) -> dict[str, object]:
    """Emula o cliente Xbox Oberon (ConnectionTester + SocketClient)."""
    key = base64.b64encode(os.urandom(16)).decode("ascii")
    expected_accept = base64.b64encode(
        hashlib.sha1((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode("ascii")).digest()
    ).decode("ascii")

    sock = socket.create_connection((host, port), timeout=timeout_sec)
    sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)

    req = (
        f"GET / HTTP/1.1\r\n"
        f"Host: {host}:{port}\r\n"
        f"Upgrade: websocket\r\n"
        f"Connection: Upgrade\r\n"
        f"Sec-WebSocket-Key: {key}\r\n"
        f"Sec-WebSocket-Version: 13\r\n\r\n"
    ).encode("ascii")
    sock.sendall(req)

    response = b""
    while b"\r\n\r\n" not in response:
        chunk = sock.recv(1024)
        if not chunk:
            raise RuntimeError("Servidor fechou antes do HTTP 101")
        response += chunk

    if b"101" not in response.splitlines()[0] or expected_accept.encode("ascii") not in response:
        raise RuntimeError(f"Upgrade WebSocket inválido: {response!r}")

    # 1. Lê handshake 0x0A enviado no OnOpen
    opcode, handshake = _ws_recv_frame(sock)
    if opcode != 0x2 or not handshake or handshake[0] != OBERON_OPCODE_HANDSHAKE:
        raise ProtocolError(f"Handshake 0x0A inválido: opcode={opcode}, data={handshake!r}")
    device_name = handshake[1:].split(b"\x00", 1)[0].decode("utf-8", errors="replace")

    metrics = NetworkMetrics()
    poll_pkt = encode_oberon_poll_request()
    last_slots: list[ControllerSlotState] = []

    for _ in range(polls):
        t0 = time.monotonic_ns()
        _ws_send_binary(sock, poll_pkt)
        metrics.sent_packets += 1
        rx_op, rx_data = _ws_recv_frame(sock)
        dt_ns = time.monotonic_ns() - t0
        if rx_op == 0x2 and len(rx_data) == OBERON_STATE_PACKET_SIZE and rx_data[0] == OBERON_OPCODE_CONTROLLER_STATE:
            last_slots = decode_oberon_state(rx_data)
            metrics.received_packets += 1
            metrics.record_rtt_ns(dt_ns)
        else:
            metrics.crc_or_format_errors += 1

    sock.close()
    return {
        "device_name": device_name,
        "connected_slots": sum(1 for s in last_slots if s.connected),
        "metrics": metrics.summary(),
    }


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="OberTV UDP Load Simulator & Xbox Mock Client")
    sub = parser.add_subparsers(dest="command", required=True)

    p_srv = sub.add_parser("server", help="Executa servidor OBTV/UDP v1 com simulação de rede")
    p_srv.add_argument("--host", default="127.0.0.1")
    p_srv.add_argument("--port", type=int, default=26402)
    p_srv.add_argument("--loss-pct", type=float, default=0.0)
    p_srv.add_argument("--base-delay-ms", type=float, default=0.0)
    p_srv.add_argument("--jitter-ms", type=float, default=0.0)
    p_srv.add_argument("--reorder-pct", type=float, default=0.0)
    p_srv.add_argument("--corrupt-pct", type=float, default=0.0)
    p_srv.add_argument("--seed", type=int, default=42)

    p_cli = sub.add_parser("client", help="Envia carga OBTV/UDP v1 contra um servidor")
    p_cli.add_argument("--host", default="127.0.0.1")
    p_cli.add_argument("--port", type=int, default=26402)
    p_cli.add_argument("--duration-sec", type=float, default=2.0)
    p_cli.add_argument("--rate-hz", type=int, default=250)
    p_cli.add_argument("--slots", type=int, default=2)
    p_cli.add_argument("--burst-size", type=int, default=1)
    p_cli.add_argument("--heartbeat-hz", type=float, default=20.0)
    p_cli.add_argument("--reconnect-every-sec", type=float, default=0.0)

    p_loop = sub.add_parser("loopback", help="Executa servidor + cliente em loopback local")
    p_loop.add_argument("--duration-sec", type=float, default=2.0)
    p_loop.add_argument("--rate-hz", type=int, default=250)
    p_loop.add_argument("--slots", type=int, default=2)
    p_loop.add_argument("--burst-size", type=int, default=1)
    p_loop.add_argument("--heartbeat-hz", type=float, default=20.0)
    p_loop.add_argument("--reconnect-every-sec", type=float, default=0.0)
    p_loop.add_argument("--loss-pct", type=float, default=0.0)
    p_loop.add_argument("--base-delay-ms", type=float, default=0.0)
    p_loop.add_argument("--jitter-ms", type=float, default=0.0)
    p_loop.add_argument("--reorder-pct", type=float, default=0.0)
    p_loop.add_argument("--corrupt-pct", type=float, default=0.0)
    p_loop.add_argument("--seed", type=int, default=42)

    p_xbox = sub.add_parser("xbox-mock", help="Emula cliente Xbox Oberon WebSocket (:26401)")
    p_xbox.add_argument("--host", default="127.0.0.1")
    p_xbox.add_argument("--port", type=int, default=OBERON_WS_PORT)
    p_xbox.add_argument("--polls", type=int, default=100)
    p_xbox.add_argument("--timeout-sec", type=float, default=3.0)

    return parser


def main(argv: list[str] | None = None) -> int:
    args = _build_parser().parse_args(argv)

    if args.command == "server":
        imp = ImpairmentConfig(
            loss_pct=args.loss_pct,
            base_delay_ms=args.base_delay_ms,
            jitter_ms=args.jitter_ms,
            reorder_pct=args.reorder_pct,
            corrupt_pct=args.corrupt_pct,
            seed=args.seed,
        )
        srv = ImpairedUdpServer(args.host, args.port, imp)
        srv.start()
        print(f"[udp-load-sim] OBTV/UDP v1 server escutando em {args.host}:{srv.bound_port}", flush=True)
        try:
            while True:
                time.sleep(0.5)
        except KeyboardInterrupt:
            pass
        finally:
            srv.stop()
            print(json.dumps({"server_metrics": srv.metrics.summary()}, indent=2))
        return 0

    if args.command == "client":
        m = run_udp_client(
            args.host,
            args.port,
            duration_sec=args.duration_sec,
            rate_hz=args.rate_hz,
            active_slots=args.slots,
            burst_size=args.burst_size,
            heartbeat_hz=args.heartbeat_hz,
            reconnect_every_sec=args.reconnect_every_sec,
        )
        print(json.dumps({"client_metrics": m.summary()}, indent=2))
        return 0

    if args.command == "loopback":
        imp = ImpairmentConfig(
            loss_pct=args.loss_pct,
            base_delay_ms=args.base_delay_ms,
            jitter_ms=args.jitter_ms,
            reorder_pct=args.reorder_pct,
            corrupt_pct=args.corrupt_pct,
            seed=args.seed,
        )
        srv = ImpairedUdpServer("127.0.0.1", 0, imp)
        srv.start()
        try:
            cli_metrics = run_udp_client(
                "127.0.0.1",
                srv.bound_port,
                duration_sec=args.duration_sec,
                rate_hz=args.rate_hz,
                active_slots=args.slots,
                burst_size=args.burst_size,
                heartbeat_hz=args.heartbeat_hz,
                reconnect_every_sec=args.reconnect_every_sec,
            )
            time.sleep(0.1)
        finally:
            srv.stop()

        report = {
            "impairment": {
                "loss_pct": args.loss_pct,
                "base_delay_ms": args.base_delay_ms,
                "jitter_ms": args.jitter_ms,
                "reorder_pct": args.reorder_pct,
                "corrupt_pct": args.corrupt_pct,
            },
            "client_metrics": cli_metrics.summary(),
            "server_metrics": srv.metrics.summary(),
        }
        print(json.dumps(report, indent=2))
        return 0

    if args.command == "xbox-mock":
        result = run_xbox_mock_client(args.host, args.port, args.polls, args.timeout_sec)
        print(json.dumps(result, indent=2))
        return 0

    return 2


if __name__ == "__main__":
    sys.exit(main())
