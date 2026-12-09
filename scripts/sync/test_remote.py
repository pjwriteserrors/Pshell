#!/usr/bin/env python3
"""daemon.remote_from_config: pcore's addresses come from the NAS settings'
home and VPN addresses (nas.json), port 8097 – not from the dict's keys.

    python3 scripts/sync/test_remote.py
"""
import json
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))

with tempfile.TemporaryDirectory(prefix="pshell-sync-remote-") as tmp:
    state = os.path.join(tmp, "state", "pshell")
    os.makedirs(state)
    with open(os.path.join(state, "nas.json"), "w") as handle:
        json.dump({"device": "dev_x", "token": "psh_x", "server_id": "x",
                   "addresses": {"home": "http://192.168.178.22:8096", "vpn": "http://10.8.0.1:8096"}}, handle)
    env = dict(os.environ, HOME=tmp, XDG_STATE_HOME=os.path.join(tmp, "state"), XDG_CONFIG_HOME=os.path.join(tmp, "config"))
    code = ("import sys; sys.path.insert(0, %r); import daemon; remote, device = daemon.remote_from_config(); "
            "print(repr((remote.bases, device)))") % HERE
    out = subprocess.run([sys.executable, "-c", code], env=env, capture_output=True, text=True, check=True).stdout.strip()
    bases, device = eval(out)
    assert bases == ["http://192.168.178.22:8097", "http://10.8.0.1:8097"], bases
    assert device == "dev_x", device
print("test_remote.py: ok")
