"""The app store: an admin's PC publishes, every member downloads, the last
three builds stay, another signing key is refused."""
import hashlib
import json
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))

from common import Client, Core, device_client, run  # noqa: E402


async def upload(client, package, code, data, cert="AA:BB", notes=()):
    query = f"?code={code}&name=Health&version=b{code}&cert={cert}&sha256={hashlib.sha256(data).hexdigest()}&notes=" + \
        __import__("urllib.parse").parse.quote(json.dumps(list(notes)))
    heads = dict(client.headers, **{"Content-Type": "application/octet-stream"})
    async with client.session.post(client.base + f"/api/apps/{package}" + query, data=data, headers=heads) as response:
        text = await response.text()
        return response.status, (json.loads(text) if text else None)


async def main():
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    core.add_user("ev", "ev password 1", "user")
    lu, ev = Client(core.base), Client(core.base)
    try:
        assert (await lu.login("lu", "lu password 1"))[0] == 200
        assert (await ev.login("ev", "ev password 1"))[0] == 200
        pc = await device_client(core, lu, {"core": ["read", "admin"]}, "tower")
        apk = os.urandom(5000)
        status, data = await upload(pc, "dev.pshell.health", 100, apk, notes=[{"at": 1, "text": "tabs"}])
        assert status == 200 and data["fresh"], data
        # the same build again: nothing new
        status, data = await upload(pc, "dev.pshell.health", 100, apk)
        assert status == 200 and not data["fresh"]
        # a member may not publish, an older build is refused, another key too
        assert (await upload(ev, "dev.pshell.health", 101, apk))[0] == 403
        assert (await upload(pc, "dev.pshell.health", 99, os.urandom(5000)))[0] == 409
        assert (await upload(pc, "dev.pshell.health", 101, os.urandom(5000), cert="CC:DD"))[0] == 409
        assert (await upload(pc, "com.evil.app", 1, apk))[0] == 400
        for code in (101, 102, 103):
            assert (await upload(pc, "dev.pshell.health", code, os.urandom(5000)))[0] == 200
        status, data = await ev.get("/api/apps")
        assert status == 200 and [(a["package"], a["code"], a["builds"]) for a in data["apps"]] == [("dev.pshell.health", 103, 3)], data
        assert data["apps"][0]["name"] == "Health" and data["apps"][0]["by"]
        assert not (core.app["appstore"].dir / "dev.pshell.health" / "100.apk").exists()
        # the download, the newest or a kept build
        async with ev.session.get(core.base + "/api/apps/dev.pshell.health/apk", headers=ev.headers) as response:
            body = await response.read()
            assert response.status == 200 and response.headers["X-Apk-Code"] == "103" and len(body) == 5000
        assert (await ev.get("/api/apps/dev.pshell.health/apk?code=100"))[0] == 404
        async with ev.session.get(core.base + "/api/apps/dev.pshell.health/apk?code=101", headers=ev.headers) as response:
            assert response.status == 200 and response.headers["X-Apk-Code"] == "101"
        anon = Client(core.base)
        assert (await anon.get("/api/apps"))[0] == 401
        await anon.close()
        assert (await ev.call("DELETE", "/api/apps/dev.pshell.health"))[0] == 403
        assert (await lu.call("DELETE", "/api/apps/dev.pshell.health"))[0] == 200
        assert (await ev.get("/api/apps"))[1]["apps"] == []
        await pc.close()
    finally:
        await lu.close()
        await ev.close()
        await core.stop()


if __name__ == "__main__":
    run(main)
