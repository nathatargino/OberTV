"""Testes unitários e de loopback para tools/udp-load-sim."""

from __future__ import annotations

import struct
import unittest

from metrics import NetworkMetrics
from protocol import (
    BG1_A,
    BG1_MENU,
    BG1_VIEW,
    BG2_DPAD_UP,
    BG2_XBOX_GUIDE,
    ControllerSlotState,
    OBERON_OPCODE_CONTROLLER_STATE,
    OBERON_OPCODE_POLL_REQUEST,
    ProtocolError,
    TYPE_HEARTBEAT_PING,
    TYPE_INPUT_STATE,
    crc16_ccitt_false,
    decode_oberon_state,
    decode_obtv_packet,
    encode_oberon_poll_request,
    encode_oberon_state,
    encode_obtv_packet,
)
from udp_load_sim import ImpairmentConfig, ImpairedUdpServer, run_udp_client


class ProtocolContractTests(unittest.TestCase):
    def test_crc16_ccitt_false_standard_vector(self) -> None:
        # Vetor padrão "123456789" -> 0x29B1 para CRC-16/CCITT-FALSE
        self.assertEqual(crc16_ccitt_false(b"123456789"), 0x29B1)

    def test_oberon_state_roundtrip_and_y_axis_inversion(self) -> None:
        slots = [
            ControllerSlotState(
                connected=True,
                left_x=1.0,
                left_y=1.0,  # Cima (+1.0 interno -> -32767 no fio)
                right_x=-1.0,
                right_y=-1.0,  # Baixo (-1.0 interno -> +32767 no fio)
                left_trigger=0.5,
                right_trigger=1.0,
                button_group_1=BG1_A | BG1_MENU | BG1_VIEW,
                button_group_2=BG2_DPAD_UP | BG2_XBOX_GUIDE,
            ),
            ControllerSlotState(connected=False),
            ControllerSlotState(connected=True, left_x=0.25, left_y=-0.5),
            ControllerSlotState(connected=False),
        ]

        raw = encode_oberon_state(slots)
        self.assertEqual(len(raw), 100)
        self.assertEqual(raw[0], OBERON_OPCODE_CONTROLLER_STATE)
        self.assertEqual(raw[25], 0x00)
        self.assertEqual(raw[50], OBERON_OPCODE_CONTROLLER_STATE)
        self.assertEqual(raw[75], 0x00)

        # Verifica diretamente os inteiros Int16 LE no fio
        lx, ly, rx, ry, lt, rt = struct.unpack_from("<hhhhhh", raw, 1)
        self.assertEqual(lx, 32767)
        self.assertEqual(ly, -32767)  # Invertido no fio Oberon!
        self.assertEqual(rx, -32767)
        self.assertEqual(ry, 32767)  # Invertido no fio Oberon!
        self.assertAlmostEqual(lt / 32767.0, 0.5, places=3)
        self.assertEqual(rt, 32767)

        decoded = decode_oberon_state(raw)
        self.assertTrue(decoded[0].connected)
        self.assertFalse(decoded[1].connected)
        self.assertTrue(decoded[2].connected)
        self.assertFalse(decoded[3].connected)
        self.assertAlmostEqual(decoded[0].left_y, 1.0, places=4)
        self.assertAlmostEqual(decoded[0].right_y, -1.0, places=4)
        self.assertEqual(decoded[0].button_group_1, BG1_A | BG1_MENU | BG1_VIEW)
        self.assertEqual(decoded[0].button_group_2, BG2_DPAD_UP | BG2_XBOX_GUIDE)

    def test_oberon_slot0_always_has_0xff_magic_even_when_disconnected(self) -> None:
        raw = encode_oberon_state([ControllerSlotState(connected=False) for _ in range(4)])
        self.assertEqual(raw[0], 0xFF)
        self.assertEqual(raw[1:25], bytes(24))
        self.assertEqual(raw[25:], bytes(75))

    def test_oberon_poll_request_17_bytes(self) -> None:
        pkt = encode_oberon_poll_request([(255, 128, 64, 32), (0, 0, 0, 0)])
        self.assertEqual(len(pkt), 17)
        self.assertEqual(pkt[0], OBERON_OPCODE_POLL_REQUEST)
        self.assertEqual(list(pkt[1:5]), [255, 128, 64, 32])

    def test_obtv_packet_validation_rejects_corrupted_or_malformed(self) -> None:
        payload = encode_oberon_state([ControllerSlotState(connected=True)] + [ControllerSlotState()] * 3)
        pkt = encode_obtv_packet(TYPE_INPUT_STATE, sequence=7, timestamp_ns=123456, payload=payload, slot_mask=0x01)
        self.assertEqual(len(pkt), 122)

        decoded = decode_obtv_packet(pkt)
        self.assertEqual(decoded.sequence, 7)
        self.assertEqual(decoded.payload, payload)

        # Corrompe 1 bit no payload -> falha CRC
        bad_crc = bytearray(pkt)
        bad_crc[40] ^= 0x01
        with self.assertRaises(ProtocolError):
            decode_obtv_packet(bytes(bad_crc))

        # Magic inválido
        bad_magic = b"XX" + pkt[2:]
        with self.assertRaises(ProtocolError):
            decode_obtv_packet(bad_magic)

        # Truncado
        with self.assertRaises(ProtocolError):
            decode_obtv_packet(pkt[:15])

        # PayloadLength incompatível com tipo
        with self.assertRaises(ProtocolError):
            encode_obtv_packet(TYPE_HEARTBEAT_PING, sequence=1, timestamp_ns=1, payload=b"123")


class MetricsAndLoopbackTests(unittest.TestCase):
    def test_metrics_rtt_jitter_and_sequence_loss(self) -> None:
        m = NetworkMetrics()
        m.record_rtt_ns(10_000_000)  # 10 ms
        m.record_rtt_ns(14_000_000)  # 14 ms
        m.record_rtt_ns(12_000_000)  # 12 ms
        self.assertGreater(m.srtt_ms, 10.0)
        self.assertGreater(m.jitter_ms, 0.0)

        for seq in (1, 2, 4, 5, 3):  # seq 3 chegou atrasado (reordenado)
            m.record_sequence(seq)
        self.assertEqual(m.received_packets, 5)
        self.assertEqual(m.out_of_order_packets, 1)
        self.assertEqual(m.lost_packets, 0)

    def test_loopback_clean_and_impaired_loss_jitter(self) -> None:
        # Cenário 1: limpo (0% perda)
        srv = ImpairedUdpServer("127.0.0.1", 0, ImpairmentConfig(loss_pct=0.0, jitter_ms=0.0))
        srv.start()
        try:
            cli = run_udp_client("127.0.0.1", srv.bound_port, duration_sec=0.4, rate_hz=100, heartbeat_hz=25.0)
        finally:
            srv.stop()

        self.assertGreater(cli.sent_packets, 20)
        self.assertEqual(srv.metrics.crc_or_format_errors, 0)
        self.assertGreater(srv.metrics.received_packets, 20)
        self.assertGreater(cli.srtt_ms, 0.0)

        # Cenário 2: 5% perda + jitter + 2% corrupção + reconexão
        srv2 = ImpairedUdpServer(
            "127.0.0.1",
            0,
            ImpairmentConfig(loss_pct=5.0, base_delay_ms=2.0, jitter_ms=4.0, corrupt_pct=2.0, seed=123),
        )
        srv2.start()
        try:
            cli2 = run_udp_client(
                "127.0.0.1",
                srv2.bound_port,
                duration_sec=0.6,
                rate_hz=150,
                burst_size=2,
                heartbeat_hz=25.0,
                reconnect_every_sec=0.25,
            )
        finally:
            srv2.stop()

        self.assertGreater(cli2.reconnect_count, 0)
        self.assertGreater(srv2.metrics.lost_packets, 0)
        self.assertGreater(srv2.metrics.crc_or_format_errors, 0)
        self.assertGreater(cli2.jitter_ms, 0.0)


if __name__ == "__main__":
    unittest.main()
