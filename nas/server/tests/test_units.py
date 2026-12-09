"""Small checks of the parts that decide safety: paths, passwords, TOTP,
face grouping. `python3 tests/test_units.py` (or pytest)."""
import base64
import os
import sys
import tempfile
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from pshell_nas import auth  # noqa: E402
from pshell_nas.areas import Areas, PathError, clean, unique  # noqa: E402


def test_paths():
    root = Path(tempfile.mkdtemp())
    (root / "data" / "a").mkdir(parents=True)
    (root / "vault").mkdir()
    (root / "outside").mkdir()
    os.symlink(root / "outside", root / "data" / "out")
    areas = Areas({"/": root / "data", "/Obsidian": root / "vault"})
    assert clean("a//b/./c/") == "/a/b/c"
    for bad in ("/a/../..", "../x", "/a/\0"):
        try:
            clean(bad)
            raise AssertionError(bad)
        except PathError:
            pass
    assert areas.real("/a") == str(root / "data" / "a")
    assert areas.real("/Obsidian/n.md") == str(root / "vault" / "n.md")
    assert areas.nas(str(root / "vault" / "x")) == "/Obsidian/x"
    try:
        areas.real("/out/secret")
        raise AssertionError("symlink out of the area")
    except PathError as error:
        assert error.status == 403
    assert areas.children("/") == ["/Obsidian"]
    (root / "data" / "f.txt").write_text("x")
    assert unique(str(root / "data" / "f.txt")).endswith("f (2).txt")


def test_passwords_and_totp():
    stored = auth.hash_password("secret", n=2 ** 10)
    assert auth.check_password("secret", stored) and not auth.check_password("Secret", stored)
    secret = auth.totp_secret()
    now = time.time()
    code = auth.totp_at(secret, int(now // 30))
    assert auth.totp_ok(secret, code, now) and not auth.totp_ok(secret, "000000" if code != "000000" else "111111", now)
    # RFC 6238 test vector (sha1, 8 digits there; the last 6 here)
    rfc = base64.b32encode(b"12345678901234567890").decode()
    assert auth.totp_at(rfc, 59 // 30) == "287082"


def test_faces_grouping():
    import numpy
    from pshell_nas.db import Db
    from pshell_nas.photos import add_faces

    class Nas:
        pass
    nas = Nas()
    nas.db = Db(Path(tempfile.mkdtemp()) / "nas.db")
    rng = numpy.random.default_rng(1)
    anna, ben = rng.normal(size=128), rng.normal(size=128)

    def face(base):
        vector = (base + rng.normal(scale=0.2, size=128)).astype(numpy.float32)
        return {"box": [0, 0, 0.1, 0.1], "vec": base64.b64encode(vector.tobytes()).decode()}
    for number in range(4):
        nas.db.run("INSERT INTO photos(path) VALUES (?)", f"/p{number}.jpg")
        add_faces(nas, {f"/p{number}.jpg": [face(anna), face(ben)]})
    people = nas.db.all("SELECT id, count FROM people ORDER BY id")
    assert [person["count"] for person in people] == [4, 4], people


def test_pdf_sign_from_nas():
    """`pdf` op sign: `image_path` is a NAS path, fetched like the inputs."""
    from pshell_nas.tasks import pdf

    seen = {}

    class Tools:
        class ToolError(Exception):
            pass

        @staticmethod
        def sign(_ctx, paths, options):
            seen.update(options, paths=paths)
            return []
        TOOLS = {"sign": sign}

    class Ctx:
        def fetch(self, path):
            return "/local" + path

        def progress(self, *_args):
            pass

        def check(self):
            pass
    old = pdf.files
    pdf.files = lambda name: Tools
    try:
        pdf.run(Ctx(), [{"path": "/a.pdf"}], {"op": "sign", "image_path": "/.pshell/sig.png", "page": "2"})
    finally:
        pdf.files = old
    assert seen["image"] == "/local/.pshell/sig.png" and "image_path" not in seen, seen
    assert seen["paths"] == ["/local/a.pdf"] and seen["page"] == "2"


def test_music_tags_and_grouping():
    """ffprobe's answer as a song; albums by album artist and album, else by
    album and folder; untagged files named by their file; hidden ones no songs."""
    from pshell_nas import music
    from pshell_nas.db import Db
    from pshell_nas.tasks.music import song_of

    probe = {"format": {"duration": "245.3", "tags": {"TITLE": "Paper Moon", "ARTIST": "Aurora Lane", "album_artist": "Aurora Lane",
                                                     "ALBUM": "Blue Hour", "track": "2/10", "disc": "1/1", "date": "2024-03-01"}},
             "streams": [{"codec_type": "audio", "tags": {"GENRE": "Pop"}},
                         {"codec_type": "video", "codec_name": "mjpeg", "disposition": {"attached_pic": 1}}]}
    song = song_of(probe)
    assert song == {"title": "Paper Moon", "artist": "Aurora Lane", "albumartist": "Aurora Lane", "album": "Blue Hour", "track": 2,
                    "disc": 1, "year": 2024, "genre": "Pop", "duration": 245.3, "cover": 1}, song
    assert song_of({})["title"] == "" and song_of({})["cover"] == 0

    class Settings:
        def get(self, key):
            return {"music_folders": ["/"]}.get(key)

    class Nas:
        pass
    nas = Nas()
    nas.db = Db(Path(tempfile.mkdtemp()) / "nas.db")
    nas.settings = Settings()
    songs = {
        "/Songs/Blue Hour/01 Morning Static.mp3": dict(song, title="Morning Static", track=1, cover=0),
        "/Songs/Blue Hour/02 Paper Moon.mp3": song,
        "/Songs/Hits A/01.mp3": dict(title="One", artist="A", albumartist="", album="Greatest Hits", track=1),
        "/Songs/Hits B/01.mp3": dict(title="Two", artist="B", albumartist="", album="Greatest Hits", track=1),
        "/Songs/Mix/a.mp3": dict(title="X", artist="C", albumartist="", album="Mix", track=1),
        "/Songs/Mix/b.mp3": dict(title="Y", artist="D", albumartist="", album="Mix", track=2),
        "/Songs/loose/03 - Untitled Take.flac": {},
        "/Lyrics/.pshell/song/Mix.flac": dict(title="Hidden"),
    }
    for path in songs:
        nas.db.run("INSERT INTO files(path, parent, name, dir, size, mtime, kind) VALUES (?, ?, ?, 0, 1, 1, 'audio')",
                   path, path.rsplit("/", 1)[0], path.rsplit("/", 1)[1])
    nas.db.run("INSERT INTO files(path, parent, name, dir, size, mtime, kind) VALUES (?, ?, ?, 0, 1, 1, 'text')",
               "/Songs/Blue Hour/02 Paper Moon.lrc", "/Songs/Blue Hour", "02 Paper Moon.lrc")
    assert set(music.unread_songs(nas, 50)) == {p for p in songs if "/." not in p}
    music.store_songs(nas, {path: dict(fields, mtime=1) for path, fields in songs.items()})
    assert music.unread_songs(nas, 50) == []
    listed = music.all_songs(nas)
    assert "/Lyrics/.pshell/song/Mix.flac" not in [s["path"] for s in listed]
    loose = next(s for s in listed if "loose" in s["path"])
    assert loose["title"] == "Untitled Take" and loose["album"] == "loose" and loose["artist"] == ""
    moon = next(s for s in listed if s["title"] == "Paper Moon")
    assert moon["lrc"] and moon["cover"] and moon["year"] == 2024
    albums = music.albums_of(listed)
    by_title = {}
    for album in albums:
        by_title.setdefault(album["title"], []).append(album)
    assert len(by_title["Greatest Hits"]) == 2           # two folders, no album artist: two albums
    blue = by_title["Blue Hour"][0]
    assert blue["songs"] == ["/Songs/Blue Hour/01 Morning Static.mp3", "/Songs/Blue Hour/02 Paper Moon.mp3"]
    assert blue["cover"] == "/Songs/Blue Hour/02 Paper Moon.mp3" and blue["artist"] == "Aurora Lane"
    assert by_title["Mix"][0]["artist"] == "Various artists"
    artists = {a["name"]: a for a in music.artists_of(listed)}
    assert artists["Aurora Lane"]["songs"] == 2 and artists["Aurora Lane"]["albums"] == 1
    found = music.search_in(listed, "paper aurora")
    assert [s["title"] for s in found["songs"]] == ["Paper Moon"] and found["artists"] == []
    assert music.search_in(listed, "blue")["albums"][0]["title"] == "Blue Hour"
    # a recognized song found again: title tidied, the artist one contains the other
    assert music.library_match(nas, "Paper Moon", "Aurora Lane feat. Kim")["path"] == "/Songs/Blue Hour/02 Paper Moon.mp3"
    assert music.library_match(nas, "Paper Moon", "Somebody Else") is None
    # a file gone from the index leaves the library
    nas.db.run("DELETE FROM files WHERE path=?", "/Songs/Mix/b.mp3")
    music.forget_gone(nas)
    assert "/Songs/Mix/b.mp3" not in [s["path"] for s in music.all_songs(nas)]
    # the library is /Songs by default; every other audio file is listed apart
    nas.db.run("INSERT INTO files(path, parent, name, dir, size, mtime, kind) VALUES (?, ?, ?, 0, 1, 1, 'audio')",
               "/TTRPGs/Artefact/rain.mp3", "/TTRPGs/Artefact", "rain.mp3")
    assert music.unread_songs(nas, 50) == ["/TTRPGs/Artefact/rain.mp3"]
    music.store_songs(nas, {"/TTRPGs/Artefact/rain.mp3": dict(title="Rain", mtime=1)})
    Settings.get = lambda self, key: {"music_folders": ["/Songs"]}.get(key)
    assert all(s["path"].startswith("/Songs/") for s in music.all_songs(nas))
    assert [s["path"] for s in music.all_songs(nas, inside=False)] == ["/TTRPGs/Artefact/rain.mp3"]
    Settings.get = lambda self, key: {"music_folders": ["/"]}.get(key)
    assert music.all_songs(nas, inside=False) == []


def test_identify_tries_earlier_windows():
    """song_detect.identify: the newest 12 s first, then earlier ones; silence is not asked."""
    import numpy
    scripts = Path(__file__).resolve().parents[3] / "scripts"
    sys.path.insert(0, str(scripts))
    import song_detect
    rate = song_detect.RATE
    quiet = numpy.zeros(20 * rate, dtype=numpy.int16)
    asked = []
    assert song_detect.identify(quiet, lambda part: asked.append(len(part))) is None and asked == []
    loud = (numpy.sin(numpy.arange(20 * rate) / 7) * 8000).astype(numpy.int16)
    answers = iter([None, {"title": "Night Drive", "subtitle": "The Motels", "images": {}}])
    found = song_detect.identify(loud, lambda part: asked.append(len(part)) or next(answers))
    assert found["title"] == "Night Drive" and found["artist"] == "The Motels", found
    assert asked == [12 * rate, 12 * rate]


if __name__ == "__main__":
    test_paths()
    test_passwords_and_totp()
    test_faces_grouping()
    test_pdf_sign_from_nas()
    test_music_tags_and_grouping()
    test_identify_tries_earlier_windows()
    print("all good")
