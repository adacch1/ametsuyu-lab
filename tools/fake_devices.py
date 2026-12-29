#!/usr/bin/env python3
"""Runs fake chargers on the virtual Bluetooth network of the Android emulator.

The fakes play the device side of the protocols, so the whole app runs without hardware:
an Anker A2687 charger, an Anker A110A power bank, a CUKTECH AD1204U charger, and a CUKTECH
C2C615U cable. They follow the same notes as the app, so they prove that the app is consistent,
not that a real device behaves this way.

Install Bumble and cryptography, start the emulator, and then run:

    python3 fake_devices.py --netsim localhost:PORT

PORT is the `grpc.port` value in the `netsim.ini` file of the emulator. The CUKTECH fakes accept
the token 0123456789abcdef01234567. To change a fake while it runs, send one line to port 7777:

    charger load 0 20 3.2     sets port 0 to 20 V and 3.2 A
    charger drop              ends the connection
    charger forget            asks for the button again at the next sign-in
    charger refuse 1          refuses every change (0 accepts them again)
    charger silent 1          stops answering changes
    charger fault 1           reports a fault (0 clears it)
    bank percent 80           sets the battery level
"""

import argparse
import asyncio
import hashlib
import hmac
import math
import os
import random
import struct
import sys
import time
import zlib

from bumble.core import UUID, AdvertisingData
from bumble.device import Device
from bumble.gatt import Characteristic, CharacteristicValue, Service
from bumble.hci import Address, OwnAddressType
from bumble.transport import open_transport
from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers.aead import AESCCM, AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

TOKEN = bytes.fromhex("0123456789abcdef01234567")
WRITE = Characteristic.Properties.WRITE | Characteristic.Properties.WRITE_WITHOUT_RESPONSE
NOTIFY = Characteristic.Properties.NOTIFY


def le16(n):
    return struct.pack("<H", int(n) & 0xFFFF)


def le32(n):
    return struct.pack("<I", int(n) & 0xFFFFFFFF)


class Fake:
    """One Bluetooth LE peripheral with its own virtual controller."""

    def __init__(self, key, name):
        self.key, self.name = key, name
        self.connection = None
        self.refuse = self.silent = False
        self.ready = asyncio.Event()

    def log(self, *words):
        print(time.strftime("%H:%M:%S"), self.key, *words, flush=True)

    async def run(self, netsim):
        async with await open_transport(f"android-netsim:{netsim},name={self.key}") as (source, sink):
            self.device = Device.with_hci(self.name, Address("F0:F1:F2:F3:F4:F5"), source, sink)
            self.device.add_service(self.service())
            self.device.on("connection", self.connected)
            await self.device.power_on()
            self.log("address", self.device.public_address)
            data = bytes(AdvertisingData(self.advert()))
            answer = bytes(AdvertisingData([(AdvertisingData.COMPLETE_LOCAL_NAME, self.name.encode())]))
            await self.device.start_advertising(
                advertising_data=data, scan_response_data=answer, auto_restart=True, own_address_type=OwnAddressType.PUBLIC
            )
            self.ready.set()
            while True:
                await asyncio.sleep(1)
                try:
                    await self.tick()
                except Exception as e:
                    self.log("tick failed:", repr(e))

    def connected(self, connection):
        self.connection = connection
        self.reset()
        self.log("connected")

        def gone(reason):
            self.connection = None
            self.log("disconnected", reason)

        connection.on("disconnection", gone)

    def queue(self, handler):
        """Confirms each write at once, and then runs handler."""

        def write(connection, value):
            # Bumble waits for a returned future before it confirms the write. A real device does not.
            asyncio.ensure_future(handler(bytes(value)))

        return CharacteristicValue(write=write)

    async def notify(self, characteristic, data):
        if self.connection:
            await self.device.notify_subscriber(self.connection, characteristic, data, force=True)

    async def control(self, words):
        if words[0] == "drop" and self.connection:
            await self.connection.disconnect()
        elif words[0] == "forget":
            self.known.clear()
        elif words[0] in ("refuse", "silent"):
            setattr(self, words[0], words[1] == "1")
        else:
            await self.change(words)

    async def change(self, words):
        raise ValueError("unknown command")

    async def tick(self):
        pass


# ---- Anker

ANKER = "8c85%04x-0302-41c5-b46e-cf057c562025"
STATIC = bytes.fromhex("b8ff7422955d4eb6d554a2c470280559"), bytes.fromhex("6ba3e3f2f3a60f2971ce5d1f")
AAD = bytes.fromhex("3322110077665544bbaa9988ffeeddcc")


def tlv(params):
    return b"".join(bytes([tag, len(value)]) + value for tag, value in params.items())


def parse_tlv(data):
    params, at = {}, 0
    while at + 2 <= len(data):
        end = at + 2 + data[at + 1]
        params[data[at]] = data[at + 2 : end]
        at = end
    return params


class FakeAnker(Fake):
    def __init__(self, key, name, kind, code):
        super().__init__(key, name)
        self.kind, self.code = kind, code
        self.known = set()
        self.pictures = {}
        self.reset()

    def reset(self):
        self.keys = STATIC
        self.streaming = False
        self.upload = None

    def advert(self):
        # The same layout as real devices: a version, the address, a flag, the product type, and the code of the variant.
        version = 2 if len(self.code) == 4 else 1
        record = bytes([version]) + bytes(7) + bytes.fromhex(self.kind) + self.code.encode()
        return [
            (AdvertisingData.INCOMPLETE_LIST_OF_16_BIT_SERVICE_CLASS_UUIDS, bytes.fromhex("09ff")),
            (AdvertisingData.MANUFACTURER_SPECIFIC_DATA, b"\xff\xff" + record),
        ]

    def service(self):
        self.write = Characteristic(ANKER % 2, WRITE, Characteristic.WRITEABLE, self.queue(self.received))
        self.events = Characteristic(ANKER % 3, NOTIFY, Characteristic.READABLE, b"")
        return Service(ANKER % 1, [self.write, self.events])

    async def send(self, channel, message, body, response=False, keys=None):
        key, nonce = keys or self.keys
        body = AESGCM(key).encrypt(nonce, body, AAD)
        command = 0x4000 | (0x800 if response else 0) | message
        frame = b"\xff\x09" + le16(len(body) + 10) + bytes([3, 0, channel]) + struct.pack(">H", command) + body
        check = 0
        for b in frame:
            check ^= b
        await self.notify(self.events, frame + bytes([check]))

    async def received(self, raw):
        message = int.from_bytes(raw[7:9], "big") & 0x7FF
        channel = raw[6]
        try:
            body = AESGCM(self.keys[0]).decrypt(self.keys[1], raw[9:-1], AAD)
        except InvalidTag:
            return self.log("cannot decrypt message %03x" % message)
        params = parse_tlv(body)
        if channel == 1:
            return await self.negotiate(message, params)
        if message == 0x200:
            await self.send(0x0F, 0x200, b"\x00" + tlv(self.settings()), response=True)
        elif message == 0x20A:
            self.streaming = True
            await self.send(0x0F, 0x20A, b"\x00", response=True)
        elif message == 0x221:
            await self.chunk(params)
        else:
            self.log("command %03x" % message, " ".join("%02x=%s" % (t, v.hex()) for t, v in params.items() if t != 0xFE))
            if self.silent:
                return
            status = 5 if self.refuse else self.command(message, params)
            await self.send(0x0F, message, bytes([status]), response=True)

    async def negotiate(self, message, params):
        if message == 0x003:
            reply = tlv({0xA2: bytes.fromhex("f000"), 0xA3: b"\x44", 0xA5: b"\x01"})
        elif message == 0x029:
            reply = tlv({0xA2: self.name.encode(), 0xA3: b"v0.0.5.2", 0xA4: b"FAKE" + self.code.encode()})
        elif message == 0x021:
            private = ec.generate_private_key(ec.SECP256R1())
            point = private.public_key().public_bytes(serialization.Encoding.X962, serialization.PublicFormat.UncompressedPoint)
            await self.send(1, 0x021, b"\x00" + tlv({0xA1: point[1:]}), response=True)
            other = ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), b"\x04" + params[0xA1])
            secret = private.exchange(ec.ECDH(), other)
            self.keys = secret[:16], secret[16:28]
            return
        elif message == 0x027 and params[0xA2] not in self.known:
            # A new phone has to wait for the button on the device.
            self.log("press the button")
            await self.send(1, 0x027, b"\x09", response=True)
            await asyncio.sleep(6)
            self.known.add(params[0xA2])
            reply = b""
        else:
            reply = b""
        await self.send(1, message, b"\x00" + reply, response=True)

    def picture(self, params, number):
        """Handles the select and start messages of a picture transfer."""
        self.upload = {"id": number, "size": int.from_bytes(params[0xA5][1:], "little"), "crc": int.from_bytes(params[0xA4][1:], "little"), "data": b"", "next": 0}
        self.upload["chunks"] = int.from_bytes(params[0xA8][1:], "little")

    async def chunk(self, params):
        up = self.upload
        index = int.from_bytes(params[0xA2][1:3], "little")
        if up is None or index != up["next"]:
            self.log("picture chunk out of order", index)
            return await self.send(0x0F, 0x221, b"\x06", response=True)
        up["data"] += params[0xA3][1:]
        up["next"] += 1
        last = up["next"] == up["chunks"]
        if last:
            # The phone fills the last chunk with zeros.
            data = up["data"][: up["size"]]
            ok = len(data) == up["size"] and zlib.crc32(data) == up["crc"]
            self.log("picture", len(data), "bytes, checksum", "ok" if ok else "WRONG")
            if ok:
                self.pictures[up["id"]] = data
                with open(os.path.join(ARGS.out, f"{self.key}-picture.jpg"), "wb") as f:
                    f.write(data)
            await asyncio.sleep(0.4)
            await self.send(0x0F, 0x221, bytes([0x10 if ok else 7]), response=True)
        elif index % 10 == 9:
            await self.send(0x0F, 0x221, b"\x00", response=True)

    async def tick(self):
        self.simulate()
        if self.streaming:
            await self.send(0x0F, 0x300, tlv(self.live()))


class FakeCharger(FakeAnker):
    """The Anker A2687 with three USB-C ports."""

    def __init__(self):
        super().__init__("charger", "ASHDJW00A00000001", "b405", "DJW6")
        self.values = {"timeout": 2, "brightness": 75, "mode": 0, "orientation": 0, "rotate": 1}
        self.on = [1, 1, 1]
        self.load = [(20.1, 3.2), (9.0, 2.1), (0.0, 0.0)]
        self.now = [(0, 0)] * 3
        self.timer = [0, 0, 0]
        self.length = [0, 0, 0]

    def simulate(self):
        for i in range(3):
            volts, amps = self.load[i] if self.on[i] else (0, 0)
            wave = 1 + 0.06 * math.sin(time.time() / 7 + i) + random.uniform(-0.01, 0.01)
            self.now[i] = (volts * random.uniform(0.997, 1.003), amps * wave)
            if self.timer[i]:
                self.timer[i] -= 1
                if self.timer[i] == 0:
                    self.on[i] = 0
                    self.log("timer ended on port", i)

    def ports(self):
        out = {}
        cables, protocols = (2, 1, 3), (1, 0, 0)
        for i, (volts, amps) in enumerate(self.now):
            out[0xA5 + i] = bytes([4, 1 if amps else 0]) + le16(volts * 1000) + le16(amps * 1000) + le16(volts * amps * 100)
            out[0xAC + i] = bytes([4, self.on[i], 1 if self.timer[i] else 0]) + le32(self.length[i]) + le32(self.timer[i]) + bytes([cables[i], protocols[i]])
        return out

    def live(self):
        return self.ports() | {0xB4: b"\x04" + struct.pack("<6H", 0x05AC, 0x7319, 0x04E8, 0x6860, 0, 0)}

    def settings(self):
        v = self.values
        return {0xA8: bytes([1, v["timeout"]]), 0xA9: bytes([1, v["brightness"]]), 0xAA: bytes([1, v["mode"]]), 0xAF: bytes([1, v["orientation"]]), 0xB2: bytes([1, v["rotate"]])}

    def command(self, message, params):
        names = {0x202: "language", 0x203: "timeout", 0x204: "brightness", 0x205: "split", 0x206: "mode", 0x20B: "orientation", 0x20D: "rotate"}
        typed_time = len(params.get(0xFE, b"")) == 5
        if message in (0x21F, 0x220):
            if not typed_time:
                return 4
            number = int.from_bytes((params[0xA4] if message == 0x21F else params[0xA3])[1:], "little")
            if message == 0x21F:
                return 0 if number in self.pictures else 0x11
            self.picture(params, number)
            return 0
        if typed_time:
            return 4
        if message == 0x207:
            port, on = params[0xA2][1], params[0xA3][1]
            self.on[port] = on
        elif message == 0x209:
            port = params[0xA2][1]
            self.timer[port] = self.length[port] = int.from_bytes(params[0xA3][1:], "little")
        elif message in names:
            self.values[names[message]] = params[0xA2][1]
            if message == 0x206 and params[0xA2][1] == 2:
                self.log("limits", list(params[0xA3][3:]))
        else:
            return 3
        return 0

    async def change(self, words):
        if words[0] == "load":
            self.load[int(words[1])] = (float(words[2]), float(words[3]))
        elif words[0] == "fault":
            await self.send(0x0F, 0x301, tlv({0xA2: bytes([1, int(words[1])])}))
        else:
            await super().change(words)


class FakeBank(FakeAnker):
    """The Anker A110A power bank. It charges on C2 and delivers on C1."""

    def __init__(self):
        super().__init__("bank", "AFYDKP00A00000001", "b404", "5YU")
        self.values = {"health": 98, "brightness": 60, "timeout": 1, "always": 0, "language": 0, "mode": 0, "cycles": 41, "saver": 1}
        self.percent = 64.0
        self.limits = [140, 140, 140, 110, 18]
        self.out, self.into = 28.0, 65.0

    def simulate(self):
        custom = self.values["mode"] == 3
        self.watts_out = 0 if custom and self.limits[0] == 0 else self.out * random.uniform(0.97, 1.03)
        self.watts_in = 0 if custom and self.limits[3] == 0 else self.into * random.uniform(0.98, 1.02)
        # A full battery takes only what the ports deliver.
        if self.percent >= 100:
            self.watts_in = min(self.watts_in, self.watts_out)
        self.percent = max(1.0, min(100.0, self.percent + (self.watts_in - self.watts_out) / 99.75 / 36))

    def live(self):
        def port(status, volts, watts):
            return bytes([4, status]) + le16(volts * 10) + le16(watts / volts * 10 if volts else 0) + le16(watts * 10)

        watts = self.watts_in - self.watts_out
        minutes = int((100 - self.percent if watts > 0 else self.percent) * 0.9975 / max(abs(watts), 1) * 60)
        return {
            0xA2: bytes([4, int(self.percent), 0]),
            0xA3: bytes([4, 0, *divmod(minutes, 60)]),
            0xA5: bytes([4, 1]) + le16(self.watts_in * 10),
            0xA6: bytes([4, 1]) + le16(self.watts_out * 10),
            0xA8: port(1, 15, self.watts_out) if self.watts_out else port(0, 0, 0),
            0xA9: port(2, 20, self.watts_in) if self.watts_in else port(0, 0, 0),
            0xAC: port(0, 0, 0),
            0xAF: bytes([1, 34]),
        }

    def settings(self):
        v = self.values
        return {
            0xA9: bytes([1, v["health"]]), 0xAA: bytes([1, v["brightness"]]), 0xAB: bytes([1, v["timeout"] | v["always"] << 7]),
            0xAD: bytes([1, v["language"]]), 0xAF: bytes([1, v["mode"]]), 0xBE: b"\x02" + le16(v["cycles"]), 0xE1: bytes([1, v["saver"] << 7 | 1]),
        }

    def command(self, message, params):
        if message == 0x203:
            if 0xA2 in params:
                self.values["timeout"] = params[0xA2][1]
            if 0xA3 in params:
                self.values["always"] = params[0xA3][1]
        elif message == 0x205:
            self.values["mode"] = params[0xA2][1]
            if 0xA7 in params:
                self.limits = list(params[0xA7][3:])
                self.log("limits", self.limits)
        elif message == 0x207:
            if 0xA4 in params:
                number = int.from_bytes(params[0xA4][1:], "little")
                return 0 if number in self.pictures else 0x11
            self.values["saver"] = params[0xA2][1]
        elif message == 0x220:
            self.picture(params, int.from_bytes(params[0xA3][1:], "little"))
        elif message in (0x202, 0x204):
            self.values["language" if message == 0x202 else "brightness"] = params[0xA2][1]
        elif message != 0x21D:
            return 3
        return 0

    async def change(self, words):
        if words[0] == "percent":
            self.percent = float(words[1])
        elif words[0] in ("out", "into"):
            setattr(self, words[0], float(words[1]))
        else:
            await super().change(words)


# ---- Xiaomi


class FakeXiaomi(Fake):
    """The device side of the token login and of the encrypted property messages."""

    def __init__(self, key, name, product, firmware):
        super().__init__(key, name)
        self.product, self.firmware = product, firmware
        self.sending = asyncio.Lock()
        self.reset()

    def reset(self):
        self.greeting = 0
        self.expected = {}
        self.parcels = {}
        self.session = None
        self.counter = 0
        self.waits = {}

    def advert(self):
        data = bytes.fromhex("95fe") + bytes.fromhex("1058") + le16(self.product) + bytes([1]) + bytes(6)
        return [(AdvertisingData.SERVICE_DATA_16_BIT_UUID, data)]

    def service(self):
        def channel(number, handler):
            return Characteristic(UUID.from_16_bits(number), WRITE | NOTIFY, Characteristic.WRITEABLE | Characteristic.READABLE, self.queue(handler))

        version = Characteristic(UUID.from_16_bits(4), Characteristic.Properties.READ, Characteristic.READABLE, self.firmware.encode())
        self.command_channel = channel(0x10, self.on_command)
        self.auth = channel(0x19, lambda data: self.on_upload(self.auth, data))
        self.requests = channel(0x1A, lambda data: self.on_upload(self.requests, data))
        self.answers = channel(0x1B, self.on_answer)
        return Service(UUID.from_16_bits(0xFE95), [version, self.command_channel, self.auth, self.requests, self.answers])

    async def on_command(self, data):
        if data == b"\xa4":
            self.greeting = 1
            await self.notify(self.auth, bytes.fromhex("00000401"))
        # The login command needs no answer. The random value of the app follows it.

    async def on_upload(self, channel, data):
        """Collects numbered frames after their announcement."""
        if channel is self.auth and self.greeting == 1 and data[2] == 5:
            self.greeting = 2
            return await self.notify(self.auth, bytes.fromhex("00000402") + bytes(16))
        if data[:3] == b"\x00\x00\x03":
            return self.confirm("ack")
        if data[:3] == b"\x00\x00\x00" and len(data) == 6:
            self.expected[channel] = data[3], int.from_bytes(data[4:6], "little")
            self.parcels[channel] = []
            return await self.notify(channel, bytes.fromhex("00000101"))
        if channel not in self.expected or data[:2] == b"\x00\x00":
            return
        self.parcels[channel].append(data[2:])
        code, count = self.expected[channel]
        if len(self.parcels[channel]) == count:
            del self.expected[channel]
            await self.notify(channel, bytes.fromhex("00000100"))
            if channel is self.auth:
                await self.login(code, b"".join(self.parcels[channel]))
            else:
                counter = self.parcels[channel][0][:2]
                sealed = b"".join(p[2:] for p in self.parcels[channel])
                plain = AESCCM(self.app_key, tag_length=4).decrypt(self.nonce(self.app_iv, int.from_bytes(counter, "little")), sealed, None)
                await self.request(plain)

    def confirm(self, name):
        waiting = self.waits.pop(name, None)
        if waiting and not waiting.done():
            waiting.set_result(True)

    def expect(self, name):
        self.waits[name] = asyncio.get_running_loop().create_future()
        return self.waits[name]

    @staticmethod
    def nonce(iv, counter):
        return iv + bytes(4) + le32(counter)

    async def login(self, code, data):
        if code == 0x0B:
            self.app_random, self.own_random = data, os.urandom(16)
            keys = HKDF(algorithm=hashes.SHA256(), length=64, salt=data + self.own_random, info=b"mible-login-info").derive(TOKEN)
            self.own_key, self.app_key, self.own_iv, self.app_iv = keys[:16], keys[16:32], keys[32:36], keys[36:40]
            ack = self.expect("ack")
            await self.notify(self.auth, bytes.fromhex("0000020d") + self.own_random)
            await asyncio.wait_for(ack, 5)
            proof = hmac.new(self.own_key, self.own_random + data, hashlib.sha256).digest()
            await self.notify(self.auth, bytes.fromhex("0000020c") + proof)
        elif code == 0x0A:
            ok = hmac.compare_digest(data, hmac.new(self.app_key, self.app_random + self.own_random, hashlib.sha256).digest())
            self.log("login", "ok" if ok else "refused")
            await self.notify(self.command_channel, bytes([0x21 if ok else 0x23, 0, 0, 0]))
            self.session = ok

    async def on_answer(self, data):
        self.confirm({b"\x00\x00\x01\x01": "ready", b"\x00\x00\x01\x00": "done", b"\x00\x00\x03\x00": "ack"}.get(data, ""))

    async def push(self, plain):
        """Sends one encrypted message, in one frame when it fits."""
        async with self.sending:
            counter = self.counter
            self.counter += 1
            sealed = le16(counter) + AESCCM(self.own_key, tag_length=4).encrypt(self.nonce(self.own_iv, counter), plain, None)
            room = self.connection.att_mtu - 3
            if len(sealed) + 4 <= room:
                ack = self.expect("ack")
                await self.notify(self.answers, bytes.fromhex("00000200") + sealed)
                await asyncio.wait_for(ack, 5)
                return
            size = room - 2
            parts = [sealed[i : i + size] for i in range(0, len(sealed), size)]
            ready, done = self.expect("ready"), self.expect("done")
            await self.notify(self.answers, bytes(4) + le16(len(parts)))
            await asyncio.wait_for(ready, 5)
            for i, part in enumerate(parts):
                await self.notify(self.answers, le16(i + 1) + part)
            await asyncio.wait_for(done, 5)


class FakeBrick(FakeXiaomi):
    """The CUKTECH AD1204U with the ports C1, C2, C3, and A."""

    BOOLS, WORDS, LONGS = {0x0F, 0x13, 0x14}, {9, 10, 11, 12}, {1, 2, 3, 4, 0x11, 0x12, 0x15}

    def __init__(self):
        super().__init__("brick", "njcuk.fitting.ad1204", 0x660E, "2.1.2_0073")
        self.values = {5: 1, 6: 1, 7: 0, 9: 0, 10: 0, 11: 0, 12: 0, 0x0D: 0, 0x0F: 0, 0x10: 0x0F, 0x11: 0x075A0864, 0x12: 0x06000200, 0x13: 1, 0x14: 0, 0x15: 0x03030F0F}
        self.load = [(20.0, 3.2), (15.0, 1.7), (9.0, 1.2), (5.0, 0.9)]
        self.minute = time.time()

    async def tick(self):
        if time.time() - self.minute >= 60:
            self.minute = time.time()
            for i in range(4):
                if self.values[9 + i]:
                    self.values[9 + i] -= 1
                    if self.values[9 + i] == 0:
                        self.values[0x10] &= ~(1 << i)
        for i, (volts, amps) in enumerate(self.load):
            on = self.values[0x10] >> i & 1
            amps = amps * random.uniform(0.93, 1.07) if on else 0
            volts = volts if on else 0
            self.values[1 + i] = int(bool(amps)) | (0x0A if i < 2 else 0x50) << 8 | round(amps * 10) << 16 | round(volts * 10) << 24
        if self.session:
            entries = b"".join(self.entry(p, status=False) for p in (1, 2, 3, 4))
            await self.push(bytes([0x0F, 0x20, 0, 0, 4, 4]) + entries)

    def entry(self, piid, status=True):
        if piid in self.LONGS:
            kind, value = b"\x04\x50", le32(self.values[piid])
        elif piid in self.WORDS:
            kind, value = b"\x02\x30", le16(self.values[piid])
        else:
            kind, value = (b"\x01\x00" if piid in self.BOOLS else b"\x01\x10"), bytes([self.values[piid]])
        return b"\x02" + le16(piid) + (b"\x00\x00" if status else b"") + kind + value

    async def request(self, plain):
        seq = plain[2:4]
        if plain[0] == 0x05:
            await self.push(plain)
        elif plain[0] == 0x33:
            wanted = [int.from_bytes(plain[7 + i * 3 : 9 + i * 3], "little") for i in range(plain[5])]
            await self.push(bytes([0x1C, 0x20]) + seq + bytes([3, len(wanted)]) + b"".join(map(self.entry, wanted)))
        elif plain[0] == 0x0C:
            piid = int.from_bytes(plain[7:9], "little")
            self.log("set 2.%d = %s" % (piid, plain[11:].hex()))
            if self.silent:
                return
            if not self.refuse:
                self.values[piid] = int.from_bytes(plain[11:], "little")
            await self.push(bytes([0x0B, 0x20]) + seq + bytes([1, 1]) + plain[6:9] + le16(0xF000 if self.refuse else 0))

    async def change(self, words):
        if words[0] != "load":
            return await super().change(words)
        self.load[int(words[1])] = (float(words[2]), float(words[3]))


class FakeCable(FakeXiaomi):
    """The CUKTECH C2C615U cable with two outputs."""

    def __init__(self):
        super().__init__("cable", "njcuk.cable.c2c615", 0x76CF, "1.0.0_0010")
        self.load = [(9.0, 2.1), (5.0, 1.0)]
        self.percent = [71, 0xFF]

    async def tick(self):
        if not self.session:
            return
        loads = [(v, a * random.uniform(0.95, 1.05)) for v, a in self.load]
        total = sum(v * a for v, a in loads) / 0.97
        outputs = bytes([1]) + b"".join(struct.pack(">HH", int(v * 1000), int(a * 1000)) for v, a in loads) + b"\x00"
        flags = sum((a > 0) << i for i, (_, a) in enumerate(loads))
        status = bytes([1, flags, 0, *self.percent]) + struct.pack(">HH", 20000, int(total / 20 * 1000)) + b"\x00"
        for piid, record in ((12, outputs), (5, status)):
            text = (record + bytes([sum(record) & 0xFF])).hex().encode()
            await self.push(bytes([0x0F, 0x20, 0, 0, 4, 1, 2]) + le16(piid) + bytes([len(text), 0xA0]) + text)

    async def request(self, plain):
        pass

    async def change(self, words):
        if words[0] == "percent":
            self.percent[int(words[1])] = int(words[2])
        elif words[0] == "load":
            self.load[int(words[1])] = (float(words[2]), float(words[3]))
        else:
            await super().change(words)


async def main():
    fakes = {f.key: f for f in (FakeCharger(), FakeBank(), FakeBrick(), FakeCable()) if f.key in ARGS.only.split(",")}

    async def commands(reader, writer):
        async for line in reader:
            words = line.decode().split()
            try:
                await fakes[words[0]].control(words[1:])
                writer.write(b"ok\n")
            except Exception as e:
                writer.write(f"error: {e!r}\n".encode())
            await writer.drain()
        writer.close()

    server = await asyncio.start_server(commands, "127.0.0.1", 7777)
    async with server:
        tasks = []
        for fake in fakes.values():
            # The emulator gives out the addresses in the order of arrival.
            tasks.append(asyncio.create_task(fake.run(ARGS.netsim)))
            await asyncio.wait_for(fake.ready.wait(), 10)
        await asyncio.gather(*tasks)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Runs fake chargers for the Android emulator.")
    parser.add_argument("--netsim", required=True, help="host and gRPC port of netsim, such as localhost:44507")
    parser.add_argument("--only", default="charger,bank,brick,cable", help="the fakes to run, separated by commas")
    parser.add_argument("--out", default=".", help="folder for the pictures that the app sends")
    ARGS = parser.parse_args()
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        sys.exit(0)
