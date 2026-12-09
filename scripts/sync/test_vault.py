#!/usr/bin/env python3
"""The vault client (vault.py) against pcore in-process: create with a
recovery key, secrets in and out, pcore holds ciphertext only, a second
device asks and is let in, a removed device leads to a new key that the
others still open, recovery on a new device, a ciphertext moved to another
field does not open.

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_vault.py
"""
import asyncio
import json
import os
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "..", "pcore", "server", "tests"))

import vault  # noqa: E402
from daemon import Remote  # noqa: E402

from common import Client, Core, run  # noqa: E402


async def main():
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    admin = Client(core.base)
    tmp = tempfile.mkdtemp(prefix="pshell-vault-test-")
    try:
        await admin.login("lu", "lu password 1")

        async def device(name):
            _, made = await admin.post("/api/devices", {"name": name, "kind": "pc", "scopes": {"nas": ["files"]}})
            keys = vault.KeyStore(os.path.join(tmp, name, "device.key"), keyring=False)
            return vault.Vault(Remote([core.base], made["token"]), keys, node=name), made["device"]["id"]

        pc, pc_id = await device("pc")
        lap, lap_id = await device("lap")
        call = asyncio.to_thread

        text = await call(pc.create)
        assert len(text.replace("-", "")) == 52, text
        await call(pc.set, "mail", {"password": "hunter2", "user": "lu@example.org"})
        assert await call(pc.get, "mail") == {"password": "hunter2", "user": "lu@example.org"}
        raw = json.dumps(core.app["sync"].pull("lu", "vault", "user")["records"])
        assert "hunter2" not in raw and "lu@example.org" not in raw, raw

        # the laptop asks, the PC lets it in
        await call(lap.join)
        try:
            await call(lap.get, "mail")
            raise AssertionError("opened before it was let in")
        except RuntimeError:
            pass
        await call(pc.approve, lap_id)
        assert (await call(lap.get, "mail"))["password"] == "hunter2"
        await call(lap.set, "teamwork", {"key": "tw-123"})
        assert await call(pc.list) == ["mail", "teamwork"]

        # a third device is let in and removed: a new key, the others still open everything
        tab, tab_id = await device("tab")
        await call(tab.join)
        await call(lap.approve, tab_id)
        assert (await call(tab.get, "teamwork"))["key"] == "tw-123"
        assert (await admin.call("DELETE", f"/api/devices/{tab_id}"))[0] == 200
        assert (await call(pc.state))["rekey"] is True
        try:
            await call(pc.set, "x", {"y": 1})
            raise AssertionError("wrote before the new key")
        except RuntimeError as error:
            assert "409" in str(error), error
        await call(pc.rekey)
        state = await call(lap.state)
        assert state["epoch"] == 2 and state["rekey"] is False, state
        assert (await call(lap.get, "mail"))["password"] == "hunter2"
        assert (await call(pc.get, "teamwork"))["key"] == "tw-123"

        # recovery on a new device, with the key written down at the start
        new, new_id = await device("new")
        await call(new.recover, text.lower())
        assert (await call(new.get, "mail"))["user"] == "lu@example.org"

        # a ciphertext does not open in another field or secret
        key, epoch = await call(pc.key)
        envelope = vault.encrypt(key, epoch, "mail", "password", "x")
        try:
            vault.decrypt(key, "mail", "user", envelope)
            raise AssertionError("moved ciphertext opened")
        except Exception as error:  # noqa: BLE001
            assert "Decryption failed" in str(error) or "CryptoError" in type(error).__name__, error

        await call(pc.delete, "teamwork")
        assert await call(lap.list) == ["mail"]
    finally:
        await admin.close()
        await core.stop()
        import shutil
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    run(main)
