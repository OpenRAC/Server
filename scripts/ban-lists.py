#!/usr/bin/env python3
"""Manage hub ban lists through the authenticated admin API."""

import argparse
import getpass
import hmac
import http.client
import json
import os
from pathlib import Path
import re
import shlex
import ssl
import sys
from urllib.parse import urlsplit


def arguments(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    if argv is None:
        parser.add_argument("--api", default="https://127.0.0.1:7180", help="HTTPS origin of the private admin API")
        parser.add_argument("--pin", type=Path, help="trusted API leaf certificate in PEM, for private deployments")
        parser.add_argument("--user", help="sign in with an enrolled operator's password and TOTP instead of a session token")
        parser.add_argument("--interactive", action="store_true", help="keep the administration screen open for multiple commands")
    parser.add_argument("--json", action="store_true", help="print the API result as JSON")
    commands = parser.add_subparsers(dest="command")

    commands.add_parser("list", help="show all subscriptions and freshness (default)")
    for name, help_text in (("status", "inspect one subscription"), ("preview", "show signed entries and local effects"),
                            ("exceptions", "list exempt account roots")):
        commands.add_parser(name, help=help_text).add_argument("issuer")
    for name, help_text in (("add", "subscribe to a publisher"), ("remove", "unsubscribe and clear exceptions"),
                            ("rotate", "replace an issuer's signing key"), ("revoke", "permanently revoke a key across issuers"),
                            ("exempt", "exempt an account from one issuer"), ("restore", "remove an account exception")):
        command = commands.add_parser(name, help=help_text)
        if name != "revoke":
            command.add_argument("issuer")
        if name == "add":
            command.add_argument("url")
        if name in ("add", "rotate", "revoke"):
            command.add_argument("public_key")
        if name in ("exempt", "restore"):
            command.add_argument("account")
        command.add_argument("--reason", required=True, help="reason recorded in the admin audit")
    args = parser.parse_args(argv)
    if getattr(args, "interactive", False) and (args.command or args.json):
        parser.error("Use --interactive alone with connection and login options")
    if hasattr(args, "issuer") and not re.fullmatch("[a-z][a-z0-9_-]{0,63}", args.issuer):
        parser.error("Invalid issuer")
    return args


class Client:
    """A separate verified TLS connection per request. Never follow redirects."""

    def __init__(self, args):
        origin = urlsplit(args.api)
        if origin.scheme != "https" or not origin.hostname or origin.username is not None or origin.path not in ("", "/") or origin.query or origin.fragment:
            raise ValueError("Use an HTTPS origin without a path, query, credentials or fragment")
        self.host, self.port = origin.hostname, origin.port or 443
        self.context = ssl.create_default_context(cafile=args.pin)
        self.context.minimum_version = ssl.TLSVersion.TLSv1_3
        self.pin = None
        if args.pin:
            self.pin = ssl.PEM_cert_to_DER_cert(args.pin.read_text(encoding="ascii"))
            # Private API certificates identify the exact pinned leaf.
            self.context.check_hostname = False
            self.context.verify_flags |= ssl.VERIFY_X509_PARTIAL_CHAIN
        self.token = None

    def request(self, path, method="GET", body=None):
        conn = http.client.HTTPSConnection(self.host, self.port, timeout=15, context=self.context)
        conn.auto_open = False
        try:
            conn.connect()
            if self.pin and not hmac.compare_digest(self.pin, conn.sock.getpeercert(binary_form=True)):
                raise ValueError("Unexpected API certificate")

            headers = {}
            if self.token:
                headers["Authorization"] = "Bearer " + self.token
            if body is not None:
                headers.update({"X-OpenRAC-Admin": "1", "Content-Type": "application/json"})
            conn.request(method, "/v1/" + path, json.dumps(body) if body is not None else None, headers)
            response = conn.getresponse()
            result = json.load(response)
            if response.status != 200:
                error = result["error"]
                raise ValueError(f"HTTP {response.status} {error['code']} {error['message']}")
            return result
        finally:
            conn.close()

    def authenticate(self, username):
        if username:
            login = self.request("auth/login", "POST", {"username": username, "password": getpass.getpass("Admin password  ")})
            if login["status"] != "totp_required":
                raise ValueError("Complete TOTP enrollment with the administration API before using --user")
            session = self.request("auth/totp", "POST", {"challenge": login["challenge"], "code": getpass.getpass("TOTP or recovery code  ")})
            self.token = session["token"]
        else:
            self.token = os.environ.get("OPENRAC_ADMIN_TOKEN") or getpass.getpass("Admin session token  ")
        if not re.fullmatch("[A-Za-z0-9_-]{43}", self.token):
            raise ValueError("Expected an opaque admin session token")

    def pages(self, path):
        page = self.request(path + "?limit=100")
        items = page["items"]
        while "nextCursor" in page:
            page = self.request(path + "?limit=100&cursor=" + page["nextCursor"])
            items.extend(page["items"])
        return {"items": items}


def execute(client, args):
    action = args.command or "list"
    if action == "list":
        return client.pages("ban-lists")
    if action == "revoke":
        return client.request("ban-list-revocations", "POST", {"publicKey": args.public_key, "reason": args.reason})
    path = "ban-lists/" + args.issuer
    if action == "status":
        return client.request(path + "/status")
    if action in ("preview", "exceptions"):
        return client.pages(path + "/" + action)
    if action == "add":
        return client.request("ban-lists", "POST", {"issuer": args.issuer, "url": args.url, "publicKey": args.public_key, "reason": args.reason})
    if action == "rotate":
        return client.request(path, "PATCH", {"publicKey": args.public_key, "reason": args.reason})
    if action == "remove":
        return client.request(path, "DELETE", {"reason": args.reason})
    method = "POST" if action == "exempt" else "DELETE"
    return client.request(path + "/exceptions", method, {"account": args.account, "reason": args.reason})


def display(client, args):
    result = execute(client, args)
    if args.json or args.command not in (None, "list"):
        print(json.dumps(result, indent=2))
        return
    print(f"{'ISSUER':<18} {'SERIAL':>8}  {'STATUS':<9} {'ELIGIBLE':<8} {'ENTRIES':>7}  {'LAST FETCH (UTC)':<24} RESULT")
    for item in result["items"]:
        print(f"{item['issuer']:<18} {item['serial']:>8}  {item['status']:<9} {str(item['eligible']):<8} {item['entries']:>7}  "
              f"{item.get('lastFetch', '-'):24} {item['lastResult']}")


def screen(client, args):
    print("Ban list administration. Enter a command, help, or quit. Press Enter to refresh.")
    display(client, args)
    while True:
        try:
            line = input("ban-lists> ").strip()
            if line in ("quit", "exit"):
                return
            display(client, arguments(["--help"] if line == "help" else shlex.split(line)))
        except SystemExit:
            # argparse has printed the requested command help or usage.
            continue
        except (ValueError, OSError, http.client.HTTPException) as error:
            print(error, file=sys.stderr)
        except (EOFError, KeyboardInterrupt):
            return


def main():
    args = arguments()
    if not ssl.HAS_TLSv1_3:
        raise ValueError("Use a Python interpreter with TLS 1.3 support")
    client = Client(args)
    client.authenticate(args.user)
    try:
        if args.interactive:
            screen(client, args)
        else:
            display(client, args)
    finally:
        if args.user:
            client.request("auth/logout", "POST", {})


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, OSError, EOFError, http.client.HTTPException) as error:
        sys.exit(f"ban-lists: {error}")
