#!/usr/bin/env python3
"""Plays a client's first steps against a running hub and game server, as docker compose starts them.

With pinned TLS certificates it uses the public test player's key on a disposable local hub,
waits until REGIONS lists the game server and signs a separate challenge there. Without certificates
it exercises the original password and token path on a legacy deployment.

Usage:
    scripts/smoke_test.py [--hub localhost:7177] [--server-host localhost] [--wait 90]
"""

import argparse
import hashlib
import hmac
from pathlib import Path
import secrets
import socket
import ssl
import struct
import subprocess
import tempfile
import sys
import time

# Packet ids and opcodes: ordinals of Packets and Opcodes in :common.
HELLO, ERROR, UDP, REGIONS, ACCOUNT = 0, 4, 6, 8, 13
LOGIN, LOGGED_IN, TOKEN = 0, 1, 2
BEGIN, CHALLENGE, PROOF, IDENTITY, REPLY = 4, 5, 6, 8, 9

ERRORS = ["PARTY_NOT_FOUND", "PARTY_FULL", "ALREADY_IN_PARTY", "NOT_IN_PARTY", "NOT_HOST", "RESUME_REFUSED", "OTHER_GAME", "REGION_KEY",
          "HUB_FULL", "WRONG_PASSWORD", "INVALID_ACCOUNT", "SESSION_INVALID", "TRY_LATER", "NOT_LOGGED_IN"]


class Reader:
    """Reads the fields of one packet's payload."""

    def __init__(self, data):
        self.data = data
        self.offset = 0

    def take(self, size):
        """The next bytes of the payload."""
        chunk = self.data[self.offset:self.offset + size]

        if len(chunk) != size: raise ValueError(f"packet ended {size - len(chunk)} bytes early")

        self.offset += size

        return chunk

    def byte(self):
        """An unsigned byte."""
        return self.take(1)[0]

    def int(self):
        """A big-endian int."""
        return struct.unpack(">i", self.take(4))[0]

    def long(self):
        """A big-endian long."""
        return struct.unpack(">q", self.take(8))[0]

    def string(self):
        """A 2-byte length, then UTF-8; -1 is the empty string."""
        length = struct.unpack(">h", self.take(2))[0]

        return "" if length < 0 else self.take(length).decode("utf-8")

    def remaining(self):
        """Bytes left in the payload."""
        return len(self.data) - self.offset


def string(value):
    """Writes a string the way the protocol does."""
    data = value.encode("utf-8")

    return struct.pack(">h", len(data) if data else -1) + data


class Connection:
    """One TCP connection that sends and reads framed packets."""

    def __init__(self, host, port, certificate=None, timeout=10):
        self.socket = socket.create_connection((host, port), timeout=timeout)
        self.key_login = certificate is not None
        if self.key_login:
            context = ssl.create_default_context(cafile=certificate)
            context.minimum_version = ssl.TLSVersion.TLSv1_3
            self.socket = context.wrap_socket(self.socket, server_hostname=host)
        self.where = f"{host}:{port}"

    def send(self, packet, *fields):
        """Frames a packet id, its opcode if any, and its encoded fields."""
        body = bytes([packet]) + b"".join(fields)

        self.socket.sendall(struct.pack(">i", len(body)) + body)

    def read_exactly(self, size):
        """Reads size bytes or fails on a closed connection."""
        data = b""

        while len(data) < size:
            chunk = self.socket.recv(size - len(data))

            if not chunk: raise ConnectionError(f"{self.where} closed the connection")

            data += chunk

        return data

    def receive(self, expected):
        """The payload of the next packet, which must be the one expected."""
        length = struct.unpack(">i", self.read_exactly(4))[0]
        payload = Reader(self.read_exactly(length))
        packet = payload.byte()

        if packet == ERROR and expected != ERROR:
            reason = payload.byte()

            raise RuntimeError(f"{self.where} answered ERROR {ERRORS[reason] if reason < len(ERRORS) else reason}")

        if packet != expected: raise RuntimeError(f"{self.where} sent packet {packet}, expected {expected}")

        return payload

    def hello(self, name):
        """Says hello and reads the session id and the UDP offer."""
        self.send(HELLO, string("smoke"), string(name), bytes([8 if self.key_login else 0]))

        session = self.receive(HELLO).int()

        offer = self.receive(UDP)
        if self.key_login:
            offer.take(12)
            if not offer.byte() & 128: raise RuntimeError("key login unavailable")

        return session

    def close(self):
        """Closes the connection."""
        self.socket.close()


def connect(host, port, deadline, certificate=None):
    """Connects and says hello, retrying until the deadline while the service starts.

    Docker publishes a port before the service listens on it, so a connection can open and then be
    reset; that counts as not up yet.
    """
    while True:
        connection = None

        try:
            connection = Connection(host, port, certificate)

            return connection, connection.hello("Smoke")
        except OSError as error:
            if connection: connection.close()

            if time.monotonic() > deadline: raise RuntimeError(f"nothing answers on {host}:{port}: {error}") from error

            time.sleep(1)


def regions(hub):
    """Asks the hub for the game servers and reads them."""
    hub.send(REGIONS, string("rac1-60-1"))

    payload = hub.receive(REGIONS)
    listed = [{"region": payload.string(), "host": payload.string(), "port": payload.int(), "players": payload.int()} for _ in range(payload.byte())]

    # The names are appended after the list.
    for server in listed:
        server["name"] = payload.string() if payload.remaining() else ""

    return listed


def signed_login(peer, role, start, install):
    """Use the published disposable key of the API's TestIdentity. Never read a user's device file."""
    peer.send(ACCOUNT, bytes([BEGIN]))
    response = peer.receive(ACCOUNT)
    if response.byte() != CHALLENGE: raise RuntimeError("missing service challenge")

    challenge = response.string()
    fields = challenge.split(":")
    if len(fields) != 6 or fields[:2] != ["openrac-challenge-v1", role]: raise RuntimeError("wrong challenge type")

    scoped = hmac.new(install, fields[2].encode(), hashlib.sha256).hexdigest()
    record = start.split(":")
    proof = f"{record[1]}:{record[5]}:{scoped}:0"
    body = f"openrac-login-v1:{challenge}:{proof}:" + hashlib.sha256(start.encode()).hexdigest()
    # Only the client fixture's well-known test seed is used.
    fixture = bytes.fromhex("302e020100300506032b657004220420") + bytes([11]) * 32
    with tempfile.TemporaryDirectory() as directory:
        text = Path(directory) / "message"
        text.write_bytes(body.encode())
        signature = subprocess.run(["openssl", "pkeyutl", "-sign", "-rawin", "-keyform", "DER", "-inkey", "/dev/stdin",
                                    "-in", str(text)], input=fixture, stdout=subprocess.PIPE, check=True).stdout.hex()
    peer.send(ACCOUNT, bytes([PROOF]), string(f"{proof}:{signature}:{start}"))
    reply = peer.receive(ACCOUNT)
    if reply.byte() != LOGGED_IN: raise RuntimeError("key login refused")

    player = reply.long(), reply.string()
    if player[0] <= 0: raise RuntimeError("player missing from directory, check NAMES_HUB_KEY")
    if reply.string() or reply.byte(): raise RuntimeError("unexpected signed session")

    return player


def key_smoke(args, host, port, deadline):
    """Exercise real hub name registration, replication and both TLS identities."""
    if {host, args.server_host} - {"localhost", "127.0.0.1", "::1"}:
        raise RuntimeError("use disposable loopback services for the public fixture")

    source = Path(__file__).resolve().parents[1] / "services/common/src/testFixtures/resources/public-records.txt"
    start, claim = source.read_text().splitlines()[:2]
    install = secrets.token_hex(16).encode()
    def identity(request):
        peer, _ = connect(host, port, deadline, args.hub_cert)
        try:
            peer.send(ACCOUNT, bytes([IDENTITY]), string(request), string(""))
            reply = peer.receive(ACCOUNT)
            if reply.byte() != REPLY: raise RuntimeError("expected identity reply")

            return reply.string()
        finally:
            peer.close()

    # A retry after a region restart may already have committed the test identity.
    status = identity("status:" + start.split(":")[1])
    if status == "missing": status = identity("apply:" + start)
    if status.startswith("ok:1:"): status = identity("apply:" + claim)
    if not status.startswith("ok:2:" + claim.split(":")[5] + ":"):
        raise RuntimeError("use an empty disposable hub for the test player")

    hub, _ = connect(host, port, deadline, args.hub_cert)
    player = signed_login(hub, "HUB", start, install)
    print("Hub accepted the test player's signed login.")
    while not (listed := regions(hub)):
        if time.monotonic() > deadline: raise RuntimeError("no game server registered")
        time.sleep(1)
    hub.close()
    # Replication can finish one heartbeat after registration.
    while True:
        game, _ = connect(args.server_host, args.server_port or listed[0]["port"], deadline, args.server_cert)
        try:
            if signed_login(game, "GAME", start, install) != player: raise RuntimeError("player identity differs")
            break
        except RuntimeError:
            if time.monotonic() >= deadline: raise
            time.sleep(2)
        finally:
            game.close()
    print("Game server verified the same account. Smoke test passed.")


def main():
    """Runs the steps, printing each, and fails on the first that goes wrong."""
    parser = argparse.ArgumentParser(description="Smoke test for a running hub and game server.")
    parser.add_argument("--hub", default="localhost:7177", help="the hub's host:port")
    parser.add_argument("--server-host", default="localhost", help="where the game server's listed port is reached")
    parser.add_argument("--hub-cert", help="public TLS certificate of an empty disposable hub")
    parser.add_argument("--server-cert", help="public TLS certificate of its game server")
    parser.add_argument("--server-port", type=int, help="override a mapped game port")
    parser.add_argument("--wait", type=int, default=90, help="seconds to wait for the services to come up")
    args = parser.parse_args()

    hub_host, hub_port = args.hub.rsplit(":", 1)
    deadline = time.monotonic() + args.wait
    if bool(args.hub_cert) != bool(args.server_cert): parser.error("supply both public certificates")
    if args.hub_cert: return key_smoke(args, hub_host, int(hub_port), deadline)

    name = "Smoke" + secrets.token_hex(4)
    password = secrets.token_hex(8)

    hub, session = connect(hub_host, int(hub_port), deadline)
    print(f"hub: HELLO, session {session}")

    hub.send(ACCOUNT, bytes([LOGIN]), string(name), string(password))
    login = hub.receive(ACCOUNT)

    if login.byte() != LOGGED_IN: raise RuntimeError("the hub did not answer LOGGED_IN")

    account_id, account_name, token, created = login.long(), login.string(), login.string(), login.byte()
    print(f"hub: ACCOUNT LOGIN, account {account_id} ({account_name}), created {created}")

    if not token or created != 1: raise RuntimeError("a first login must register and hand out a token")

    # The game server registers on its own schedule, so the list may start empty.
    listed = regions(hub)

    while not listed:
        if time.monotonic() > deadline: raise RuntimeError("no game server registered with the hub")

        time.sleep(2)
        listed = regions(hub)

    server = listed[0]
    print(f"hub: REGIONS, {len(listed)} listed, first {server}")
    hub.close()

    game, session = connect(args.server_host, args.server_port or server["port"], deadline)
    print(f"server: HELLO, session {session}")

    game.send(ACCOUNT, bytes([TOKEN]), string(token))
    verified = game.receive(ACCOUNT)

    if verified.byte() != LOGGED_IN: raise RuntimeError("the game server did not answer LOGGED_IN")

    verified_id, verified_name = verified.long(), verified.string()
    print(f"server: ACCOUNT TOKEN, account {verified_id} ({verified_name})")

    if verified_id != account_id or verified_name != account_name: raise RuntimeError("the game server named another account")

    game.close()
    print("Smoke test passed.")

    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (RuntimeError, ValueError, OSError) as error:
        print(f"Smoke test failed: {error}", file=sys.stderr)
        sys.exit(1)
