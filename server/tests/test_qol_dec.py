"""QOL batch (Dec 2026): listening history with "forget this play", hidden songs, random albums / album shuffle,
and favourites synced as loves to ListenBrainz and Last.fm."""
from __future__ import annotations

import json
import uuid
from datetime import UTC, datetime, timedelta
from urllib.parse import parse_qs

import httpx

from homebeat.app import scrobble
from homebeat.core import iso
from tests.conftest import track_ids


def _ev(tid, etype="play", at=None, eid=None, pos=None):
    return {"id": eid or str(uuid.uuid4()), "type": etype, "trackId": tid, "at": iso(at or datetime.now(UTC)),
            "positionS": pos, "durationS": 200}


def _counts(conn, uid, tid):
    return tuple(conn.execute("SELECT play_count, skip_count, last_played FROM user_tracks WHERE user_id = ? "
                              "AND track_id = ?", (uid, tid)).fetchone())


# ---------- history ----------


def test_history_paging_and_forget(client, bob, conn):
    t = track_ids(conn)
    s1, s2 = t["Song 1"], t["Song 2"]
    base = datetime.now(UTC) - timedelta(hours=1)
    evs = [_ev(s1, at=base + timedelta(minutes=i)) for i in range(5)] + [
        _ev(s2, "skip", at=base + timedelta(minutes=10), pos=12), _ev(s1, "star", at=base)]
    assert client.post("/api/v1/events", json={"events": evs}).status_code == 200
    bob.post("/api/v1/events", json={"events": [_ev(s2)]})

    page = client.get("/api/v1/me/history", params={"limit": 3}).json()
    assert [i["id"] for i in page["items"]] == [evs[4]["id"], evs[3]["id"], evs[2]["id"]]
    first = page["items"][0]
    assert first["track"]["title"] == "Song 1" and first["type"] == "play" and first["deviceName"] == "alice's android"
    rest = client.get("/api/v1/me/history", params={"limit": 3, "cursor": page["next"]}).json()
    assert [i["id"] for i in rest["items"]] == [evs[1]["id"], evs[0]["id"]] and rest["next"] is None
    with_skips = client.get("/api/v1/me/history", params={"skips": True}).json()["items"]
    assert with_skips[0]["type"] == "skip" and len(with_skips) == 6        # bob's play is not here

    assert _counts(conn, client.user_id, s1)[0] == 5
    assert client.delete(f"/api/v1/me/history/{evs[4]['id']}").status_code == 204
    plays, _skips, last = _counts(conn, client.user_id, s1)
    assert plays == 4 and last == evs[3]["at"]
    assert client.delete(f"/api/v1/me/history/{evs[4]['id']}").status_code == 404
    assert client.delete(f"/api/v1/me/history/{evs[6]['id']}").status_code == 404     # a star is not a play
    bobs = bob.get("/api/v1/me/history").json()["items"][0]["id"]
    assert client.delete(f"/api/v1/me/history/{bobs}").status_code == 404             # someone else's
    assert client.delete(f"/api/v1/me/history/{evs[5]['id']}").status_code == 204
    assert _counts(conn, client.user_id, s2)[1] == 0


def test_forget_keeps_counts_merged_from_a_hidden_duplicate(client, conn):
    """Resolving duplicates moves a hidden copy's play counts onto the kept track but not its events: forgetting
    one play must take off one play, not recount from events (which would drop the merged ones)."""
    from homebeat.library import duplicates

    t = track_ids(conn)
    keep, dup = t["Song 1"], t["Song 2"]
    base = datetime.now(UTC) - timedelta(hours=1)
    d1, d2 = _ev(dup, at=base), _ev(dup, at=base + timedelta(minutes=1))
    k1 = _ev(keep, at=base + timedelta(minutes=2))
    client.post("/api/v1/events", json={"events": [d1, d2, k1]})
    duplicates.resolve(conn, client.user_id, keep, [dup])
    assert _counts(conn, client.user_id, keep)[0] == 3

    assert client.delete(f"/api/v1/me/history/{k1['id']}").status_code == 204
    plays, _s, last = _counts(conn, client.user_id, keep)
    assert plays == 2 and last == d2["at"]          # newest remaining play is the hidden copy's
    assert client.delete(f"/api/v1/me/history/{d2['id']}").status_code == 204
    assert _counts(conn, client.user_id, keep)[:1] == (1,) and _counts(conn, client.user_id, dup)[0] == 1
    assert _counts(conn, client.user_id, keep)[2] == d1["at"]


def test_forget_drops_unsent_scrobble(client, conn):
    conn.execute("UPDATE tracks SET duration_s = 200")
    scrobble.connect_account(conn, client.user_id, "listenbrainz", "tok", "me")
    e = _ev(track_ids(conn)["Song 1"])
    client.post("/api/v1/events", json={"events": [e]})
    assert conn.execute("SELECT COUNT(*) FROM scrobble_queue").fetchone()[0] == 1
    client.delete(f"/api/v1/me/history/{e['id']}")
    assert conn.execute("SELECT COUNT(*) FROM scrobble_queue").fetchone()[0] == 0


# ---------- hidden songs ----------


def test_hidden_list_and_unhide(client, conn):
    t = track_ids(conn)
    old = datetime.now(UTC) - timedelta(days=2)
    client.post("/api/v1/events", json={"events": [_ev(t["Song 1"], "thumb_down", at=old),
                                                    _ev(t["Song 2"], "thumb_down")]})
    hidden = client.get("/api/v1/me/hidden").json()["tracks"]
    assert [h["title"] for h in hidden] == ["Song 2", "Song 1"] and hidden[0]["hiddenAt"]
    assert client.delete(f"/api/v1/me/hidden/{t['Song 1']}").status_code == 204
    assert [h["title"] for h in client.get("/api/v1/me/hidden").json()["tracks"]] == ["Song 2"]
    last = conn.execute("SELECT type FROM events WHERE track_id = ? ORDER BY at DESC LIMIT 1",
                        (t["Song 1"],)).fetchone()[0]
    assert last == "thumb_clear"            # the recommender reads the latest thumb event
    assert client.delete("/api/v1/me/hidden/nope").status_code == 404


# ---------- random albums ----------


def test_random_albums(client, conn):
    one = client.get("/api/v1/library/random-albums").json()
    assert len(one) == 1 and "tracks" not in one[0]
    many = client.get("/api/v1/library/random-albums", params={"count": 10, "tracks": True}).json()
    titles = {a["title"] for a in many}
    assert {"First Album", "Second"} <= titles
    second = next(a for a in many if a["title"] == "Second")
    assert [x["title"] for x in second["tracks"]] == ["Opening", "Closing"]       # album order kept
    assert client.get("/api/v1/library/random-albums", params={"count": 0}).status_code == 422


# ---------- favourites -> loves ----------


class FakeServices:
    def __init__(self):
        self.lb: list[dict] = []
        self.lastfm: list[dict] = []

    def __call__(self, request: httpx.Request) -> httpx.Response:
        if request.url.path == "/1/feedback/recording-feedback":
            self.lb.append(json.loads(request.content))
            return httpx.Response(200, json={"status": "ok"})
        if request.url.host == "ws.audioscrobbler.com":
            self.lastfm.append({k: v[0] for k, v in parse_qs(request.content.decode()).items()})
            return httpx.Response(200, json={})
        return httpx.Response(404)


def test_loves_sync(client, conn):
    ctx = client.app.state.ctx
    ctx.cfg.lastfm_api_key, ctx.cfg.lastfm_api_secret = "key", "secret"
    uid = client.user_id
    scrobble.connect_account(conn, uid, "listenbrainz", "tok", "me")
    scrobble.connect_account(conn, uid, "lastfm", "sk", "me")
    t = track_ids(conn)
    opening, song1 = t["Opening"], t["Song 1"]     # Opening has a MusicBrainz recording id, Song 1 doesn't

    client.post("/api/v1/events", json={"events": [_ev(opening, "star")]})
    assert conn.execute("SELECT COUNT(*) FROM scrobble_queue").fetchone()[0] == 0      # off by default

    for s in ("listenbrainz", "lastfm"):
        st = client.put(f"/api/v1/me/scrobble/{s}", json={"syncLoves": True}).json()
    assert all(x["syncLoves"] for x in st["services"])
    now = datetime.now(UTC)
    client.post("/api/v1/events", json={"events": [_ev(opening, "star", at=now - timedelta(seconds=30)),
                                                    _ev(song1, "star", at=now - timedelta(seconds=20)),
                                                    _ev(song1, "unstar", at=now - timedelta(seconds=10))]})
    q = conn.execute("SELECT service, event_id FROM scrobble_queue ORDER BY service, listened_at").fetchall()
    # Song 1: the unstar replaced the star that was still waiting
    assert [(r[0], r[1].split(":")[0]) for r in q] == [("lastfm", "love"), ("lastfm", "unlove"),
                                                      ("listenbrainz", "love"), ("listenbrainz", "unlove")]
    fake = FakeServices()
    res = scrobble.flush(conn, ctx.cfg, httpx.MockTransport(fake))
    assert res["sent"] == 3 and res["ignored"] == 1
    assert fake.lb == [{"recording_mbid": "11111111-1111-1111-1111-111111111111", "score": 1}]
    assert [(c["method"], c["track"]) for c in fake.lastfm] == [("track.love", "Opening"), ("track.unlove", "Song 1")]
    why = conn.execute("SELECT last_error FROM scrobble_queue WHERE status = 'ignored'").fetchone()[0]
    assert "MusicBrainz" in why


def test_loves_do_not_block_scrobbles(client, conn):
    conn.execute("UPDATE tracks SET duration_s = 200")
    uid = client.user_id
    scrobble.connect_account(conn, uid, "listenbrainz", "tok", "me")
    scrobble.set_loves(conn, uid, "listenbrainz", True)
    tid = track_ids(conn)["Opening"]
    now = datetime.now(UTC)
    client.post("/api/v1/events", json={"events": [_ev(tid, "star", at=now - timedelta(seconds=100)),
                                                    _ev(tid, "play", at=now, pos=160)]})
    kinds = sorted(r[0].split(":")[0] if ":" in r[0] else "play"
                   for r in conn.execute("SELECT event_id FROM scrobble_queue"))
    assert kinds == ["love", "play"]
