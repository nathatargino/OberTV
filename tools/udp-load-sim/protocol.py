"""Codificadores/decodificadores binários OBTV/UDP v1 e OberonRemote.

Referência de contrato: docs/protocol-contract.md
Sem dependências externas (apenas biblioteca padrão do Python 3).
"""

from __future__ import annotations

from dataclasses import dataclass
import struct
from typing import Sequence

# --- OBTV/UDP v1 ---
OBTV_MAGIC = b"OB"
OBTV_VERSION = 0x01
OBTV_HEADER_FMT = ">2sBBBBHIq"  # 20 bytes
OBTV_HEADER_SIZE = struct.calcsize(OBTV_HEADER_FMT)
OBTV_CRC_SIZE = 2
OBTV_MIN_PACKET_SIZE = OBTV_HEADER_SIZE + OBTV_CRC_SIZE

TYPE_INPUT_STATE = 0x01
TYPE_RUMBLE_FEEDBACK = 0x02
TYPE_HEARTBEAT_PING = 0x10
TYPE_HEARTBEAT_PONG = 0x11
TYPE_DISCOVERY_PROBE = 0x20
TYPE_DISCOVERY_ANNOUNCE = 0x21

FLAG_ACK_REQUESTED = 0x01
FLAG_HDMI_BACKGROUND_MODE = 0x02

# --- OberonRemote (SamsidParty/OberonRemote) ---
OBERON_WS_PORT = 26401
OBERON_OPCODE_HANDSHAKE = 0x0A
OBERON_OPCODE_POLL_REQUEST = 0xFA
OBERON_OPCODE_CONTROLLER_STATE = 0xFF
OBERON_SLOT_COUNT = 4
OBERON_SLOT_SIZE = 25
OBERON_STATE_PACKET_SIZE = OBERON_SLOT_COUNT * OBERON_SLOT_SIZE  # 100 bytes
OBERON_RUMBLE_PACKET_SIZE = 17
OBERON_AXIS_LIMIT = 32767

# ButtonGroup1 (offset +13)
BG1_A = 1 << 7
BG1_B = 1 << 6
BG1_X = 1 << 5
BG1_Y = 1 << 4
BG1_LB = 1 << 3
BG1_RB = 1 << 2
BG1_MENU = 1 << 1
BG1_VIEW = 1 << 0

# ButtonGroup2 (offset +14)
BG2_LEFT_STICK = 1 << 6
BG2_RIGHT_STICK = 1 << 5
BG2_DPAD_UP = 1 << 4
BG2_DPAD_DOWN = 1 << 3
BG2_DPAD_LEFT = 1 << 2
BG2_DPAD_RIGHT = 1 << 1
BG2_XBOX_GUIDE = 1 << 0


class ProtocolError(ValueError):
    """Erro de validação estrita de pacote binário."""


def crc16_ccitt_false(data: bytes | bytearray | memoryview) -> int:
    """CRC-16/CCITT-FALSE (poly=0x1021, init=0xFFFF, sem reflexão/xorout)."""
    crc = 0xFFFF
    for byte in data:
        crc ^= byte << 8
        for _ in range(8):
            if crc & 0x8000:
                crc = ((crc << 1) ^ 0x1021) & 0xFFFF
            else:
                crc = (crc << 1) & 0xFFFF
    return crc


@dataclass(slots=True)
class ControllerSlotState:
    """Estado normalizado de um slot (eixo Y cartesiano: +1.0 = Cima, -1.0 = Baixo)."""

    connected: bool = False
    left_x: float = 0.0
    left_y: float = 0.0
    right_x: float = 0.0
    right_y: float = 0.0
    left_trigger: float = 0.0
    right_trigger: float = 0.0
    button_group_1: int = 0
    button_group_2: int = 0


def _clamp_axis(value: float) -> int:
    scaled = int(round(value * OBERON_AXIS_LIMIT))
    if scaled > OBERON_AXIS_LIMIT:
        return OBERON_AXIS_LIMIT
    if scaled < -OBERON_AXIS_LIMIT:
        return -OBERON_AXIS_LIMIT
    return scaled


def _clamp_trigger(value: float) -> int:
    scaled = int(round(value * OBERON_AXIS_LIMIT))
    if scaled > OBERON_AXIS_LIMIT:
        return OBERON_AXIS_LIMIT
    if scaled < 0:
        return 0
    return scaled


def encode_oberon_state(slots: Sequence[ControllerSlotState]) -> bytes:
    """Codifica 4 slots no formato binário canônico Oberon (100 bytes, Int16 LE, Y invertido)."""
    if len(slots) != OBERON_SLOT_COUNT:
        raise ProtocolError(f"Esperados {OBERON_SLOT_COUNT} slots, recebidos {len(slots)}")

    buf = bytearray(OBERON_STATE_PACKET_SIZE)
    for idx, slot in enumerate(slots):
        offset = idx * OBERON_SLOT_SIZE
        if not slot.connected:
            # Slot 0 mantém 0xFF na posição 0 conforme SocketClient.cs do Xbox
            if idx == 0:
                buf[0] = OBERON_OPCODE_CONTROLLER_STATE
            continue

        buf[offset] = OBERON_OPCODE_CONTROLLER_STATE
        lx = _clamp_axis(slot.left_x)
        ly = _clamp_axis(-slot.left_y)  # Inversão de eixo Y no fio Oberon
        rx = _clamp_axis(slot.right_x)
        ry = _clamp_axis(-slot.right_y)  # Inversão de eixo Y no fio Oberon
        lt = _clamp_trigger(slot.left_trigger)
        rt = _clamp_trigger(slot.right_trigger)

        struct.pack_into("<hhhhhhBB", buf, offset + 1, lx, ly, rx, ry, lt, rt, slot.button_group_1 & 0xFF, slot.button_group_2 & 0x7F)

    buf[0] = OBERON_OPCODE_CONTROLLER_STATE
    return bytes(buf)


def decode_oberon_state(data: bytes) -> list[ControllerSlotState]:
    """Decodifica pacote de 100 bytes do Oberon (retorna Y normalizado: +1.0 = Cima)."""
    if len(data) != OBERON_STATE_PACKET_SIZE:
        raise ProtocolError(f"Pacote Oberon deve ter 100 bytes, recebidos {len(data)}")
    if data[0] != OBERON_OPCODE_CONTROLLER_STATE:
        raise ProtocolError(f"Magic byte inválido no slot 0: 0x{data[0]:02X}")

    slots: list[ControllerSlotState] = []
    for idx in range(OBERON_SLOT_COUNT):
        offset = idx * OBERON_SLOT_SIZE
        connected = data[offset] == OBERON_OPCODE_CONTROLLER_STATE
        if not connected:
            slots.append(ControllerSlotState(connected=False))
            continue

        lx, ly, rx, ry, lt, rt, bg1, bg2 = struct.unpack_from("<hhhhhhBB", data, offset + 1)
        slots.append(
            ControllerSlotState(
                connected=True,
                left_x=lx / float(OBERON_AXIS_LIMIT),
                left_y=ly / float(-OBERON_AXIS_LIMIT),
                right_x=rx / float(OBERON_AXIS_LIMIT),
                right_y=ry / float(-OBERON_AXIS_LIMIT),
                left_trigger=lt / float(OBERON_AXIS_LIMIT),
                right_trigger=rt / float(OBERON_AXIS_LIMIT),
                button_group_1=bg1,
                button_group_2=bg2,
            )
        )
    return slots


def encode_oberon_poll_request(rumble_slots: Sequence[tuple[int, int, int, int]] | None = None) -> bytes:
    """Codifica pacote 0xFA (17 bytes) enviado pelo Xbox."""
    buf = bytearray(OBERON_RUMBLE_PACKET_SIZE)
    buf[0] = OBERON_OPCODE_POLL_REQUEST
    if rumble_slots:
        for i, motors in enumerate(rumble_slots[:OBERON_SLOT_COUNT]):
            base = 1 + (i * 4)
            for j in range(4):
                buf[base + j] = max(0, min(255, int(motors[j])))
    return bytes(buf)


@dataclass(slots=True)
class ObtvPacket:
    packet_type: int
    flags: int
    slot_mask: int
    sequence: int
    timestamp_ns: int
    payload: bytes


_EXPECTED_PAYLOAD_SIZES: dict[int, int | None] = {
    TYPE_INPUT_STATE: OBERON_STATE_PACKET_SIZE,
    TYPE_RUMBLE_FEEDBACK: OBERON_RUMBLE_PACKET_SIZE,
    TYPE_HEARTBEAT_PING: 8,
    TYPE_HEARTBEAT_PONG: 8,
    TYPE_DISCOVERY_PROBE: 0,
    TYPE_DISCOVERY_ANNOUNCE: None,  # variável (UTF-8)
}


def encode_obtv_packet(
    packet_type: int,
    sequence: int,
    timestamp_ns: int,
    payload: bytes = b"",
    *,
    flags: int = 0,
    slot_mask: int = 0,
) -> bytes:
    """Serializa envelope binário OBTV/UDP v1 com CRC-16/CCITT-FALSE."""
    if packet_type not in _EXPECTED_PAYLOAD_SIZES:
        raise ProtocolError(f"Tipo de pacote desconhecido: 0x{packet_type:02X}")

    expected_len = _EXPECTED_PAYLOAD_SIZES[packet_type]
    if expected_len is not None and len(payload) != expected_len:
        raise ProtocolError(
            f"Payload inválido para tipo 0x{packet_type:02X}: esperado {expected_len}, recebido {len(payload)}"
        )
    if len(payload) > 1024:
        raise ProtocolError(f"Payload excede máximo de 1024 bytes: {len(payload)}")

    header = struct.pack(
        OBTV_HEADER_FMT,
        OBTV_MAGIC,
        OBTV_VERSION,
        packet_type,
        flags & 0xFF,
        slot_mask & 0x0F,
        len(payload),
        sequence & 0xFFFFFFFF,
        timestamp_ns,
    )
    body = header + payload
    crc = crc16_ccitt_false(body)
    return body + struct.pack(">H", crc)


def decode_obtv_packet(raw: bytes) -> ObtvPacket:
    """Valida e decodifica um datagrama OBTV/UDP v1, rejeitando qualquer corrupção."""
    if len(raw) < OBTV_MIN_PACKET_SIZE:
        raise ProtocolError(f"Pacote truncado: {len(raw)} bytes (mínimo {OBTV_MIN_PACKET_SIZE})")

    magic, version, packet_type, flags, slot_mask, payload_len, sequence, timestamp_ns = struct.unpack_from(
        OBTV_HEADER_FMT, raw, 0
    )

    if magic != OBTV_MAGIC:
        raise ProtocolError(f"Magic inválido: {magic!r}")
    if version != OBTV_VERSION:
        raise ProtocolError(f"Versão não suportada: {version}")
    if packet_type not in _EXPECTED_PAYLOAD_SIZES:
        raise ProtocolError(f"PacketType desconhecido: 0x{packet_type:02X}")

    expected_total = OBTV_HEADER_SIZE + payload_len + OBTV_CRC_SIZE
    if len(raw) != expected_total:
        raise ProtocolError(f"Tamanho inconsistente: pacote={len(raw)}, esperado={expected_total}")

    expected_payload = _EXPECTED_PAYLOAD_SIZES[packet_type]
    if expected_payload is not None and payload_len != expected_payload:
        raise ProtocolError(
            f"PayloadLength incompatível com tipo 0x{packet_type:02X}: {payload_len} != {expected_payload}"
        )

    body = raw[: OBTV_HEADER_SIZE + payload_len]
    received_crc = struct.unpack_from(">H", raw, OBTV_HEADER_SIZE + payload_len)[0]
    computed_crc = crc16_ccitt_false(body)
    if received_crc != computed_crc:
        raise ProtocolError(f"Falha de CRC-16: recebido=0x{received_crc:04X}, calculado=0x{computed_crc:04X}")

    payload = raw[OBTV_HEADER_SIZE : OBTV_HEADER_SIZE + payload_len]
    return ObtvPacket(
        packet_type=packet_type,
        flags=flags,
        slot_mask=slot_mask,
        sequence=sequence,
        timestamp_ns=timestamp_ns,
        payload=payload,
    )
