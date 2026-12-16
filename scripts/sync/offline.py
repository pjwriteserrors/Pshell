"""pcore could not be reached. Its own module so callers without the
sync venv (qtrack-local runs on the system python, no automerge) can use
daemon.Remote; engine re-exports it."""


class Offline(Exception):
    pass
