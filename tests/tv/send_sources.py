#!/usr/bin/env python3
"""Plays the phone's part of "Send sources to TV" (same encryption as SourceTransfer.kt)."""
import base64
import hashlib
import http.client
import json
import os

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"


def seal(code, plain):
    clean = "".join(ch for ch in code.upper() if ch in ALPHABET)
    key = hashlib.pbkdf2_hmac("sha256", clean.encode(), b"aurea-source-transfer-v1", 60_000, 32)
    nonce = os.urandom(12)
    return base64.b64encode(nonce + AESGCM(key).encrypt(nonce, plain, b"aurea-v1")).decode()


def send(host, port, code, sources):
    """Returns (HTTP status, body)."""
    body = seal(code, json.dumps({"v": 1, "sources": sources}).encode())
    conn = http.client.HTTPConnection(host, port, timeout=20)
    conn.request("POST", "/aurea/sources", body=body, headers={"Content-Type": "text/plain"})
    reply = conn.getresponse()
    return reply.status, reply.read().decode(errors="replace")
