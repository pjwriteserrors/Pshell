#!/usr/bin/env python3
"""adapters.nas_client: the NAS client of scripts/nas (`client.Nas`), as the
daemon's path finds it. It was `client.Client`, which does not exist: every
sound file of Rhymes (and every shelf file) stayed off the NAS with `nas: ""`.

    python3 scripts/sync/test_nas_client.py
"""
import json
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))

with tempfile.TemporaryDirectory(prefix="pshell-sync-nas-") as tmp:
    state = os.path.join(tmp, "state", "pshell")
    os.makedirs(state)
    with open(os.path.join(state, "nas.json"), "w") as handle:
        json.dump({"device": "dev_x", "token": "psh_x", "server_id": "x",
                   "addresses": {"home": "http://192.168.178.22:8096", "vpn": "http://10.8.0.1:8096"}}, handle)
    env = dict(os.environ, HOME=tmp, XDG_STATE_HOME=os.path.join(tmp, "state"), XDG_CONFIG_HOME=os.path.join(tmp, "config"))
    # the paths as daemon.py sets them; the address is chosen without asking the net
    code = ("import sys; sys.path.insert(0, %r); sys.path.insert(0, %r); import client, adapters; "
            "client.choose = lambda gateways, server_id, addresses, ask=None: (None, 'http://192.168.178.22:8096', None); "
            "nas = adapters.nas_client(); print(type(nas).__name__, nas is not None and hasattr(nas, 'upload') and hasattr(nas, 'download'))") % (
        HERE, os.path.join(HERE, "..", "nas"))
    out = subprocess.run([sys.executable, "-c", code], env=env, capture_output=True, text=True, check=True).stdout.strip()
    assert out == "Nas True", out
print("test_nas_client.py: ok")
