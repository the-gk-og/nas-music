"""Listening history and hidden songs (QOL batch, Dec 2026).

  GET    /me/history                 what the user played, newest first (paged with `cursor`)
  DELETE /me/history/{eventId}       forget one play: it stops counting towards taste, play counts, Wrapped and
                                     On this day; an unsent scrobble of it is dropped (a sent one stays sent)
  GET    /me/hidden                  songs the user gave a thumbs-down (never picked for mixes or radio)
  DELETE /me/hidden/{trackId}        un-hide: records a thumb_clear event, as if the client had sent one

History rows are `events` of type play (and skip when `skips=true`), including imported listens (flagged).
"""
from __future__ import annotations

import sqlite3
import uuid
from datetime import UTC, datetime

from fastapi import APIRouter, Depends, HTTPException, Query, Response

from homebeat.app import events as events_mod
from homebeat.app.context import db, device
from homebeat.auth import Device
from homebeat.library import queries

router = APIRouter(dependencies=[Depends(device)])
Conn = sqlite3.Connection


def _cursor(at: str, ev_id: str) -> str:
    return f"{at}|{ev_id}"


def history(conn: Conn, uid: str, limit: int = 50, cursor: str | None = None, skips: bool = False) -> dict:
    """One page of plays, newest first. Rows for songs family mode hides are left out; the page keeps reading
    further back until it has `limit` items (or history runs out), so a run of hidden songs never shows up as
    an empty page that looks like the end."""
    types = ("play", "skip") if skips else ("play",)
    items: list[dict] = []
    more = True
    for _ in range(20):   # bounded: at most 20 * (limit + 1) rows read per request
        where = f"e.user_id = ? AND e.type IN ({','.join('?' * len(types))})"
        params: list = [uid, *types]
        if cursor:
            at, _sep, ev_id = cursor.partition("|")
            where += " AND (e.at < ? OR (e.at = ? AND e.id < ?))"
            params += [at, at, ev_id]
        want = limit - len(items)
        rows = conn.execute(
            f"SELECT e.id, e.type, e.track_id, e.at, e.position_s, e.source, e.imported, d.name AS device_name, "
            f"d.kind AS device_kind FROM events e LEFT JOIN devices d ON d.id = e.device_id WHERE {where} "
            f"ORDER BY e.at DESC, e.id DESC LIMIT ?", (*params, want + 1)).fetchall()
        more = len(rows) > want
        rows = rows[:want]
        if rows:
            cursor = _cursor(rows[-1]["at"], rows[-1]["id"])
        tracks = queries.tracks_by_ids(conn, uid, [r["track_id"] for r in rows], include_missing=True)
        for r in rows:
            t = tracks.get(r["track_id"])
            if t is None:   # hidden by family mode
                continue
            items.append({"id": r["id"], "type": r["type"], "at": r["at"], "positionS": r["position_s"],
                          "source": r["source"], "imported": r["imported"], "deviceName": r["device_name"],
                          "deviceKind": r["device_kind"], "track": t})
        if not more or len(items) >= limit:
            break
    return {"items": items, "next": cursor if more else None}


def forget_play(conn: Conn, uid: str, event_id: str) -> bool:
    """Delete one play/skip event and take it off the counters. False if it isn't the user's.

    Counters are decremented rather than recomputed from `events`: resolving duplicates merges a hidden copy's
    play/skip counts into the kept track while its events keep the hidden copy's id, so a recount would wipe
    those merged plays. A play of a hidden copy also comes off the kept track's merged counts."""
    conn.execute("BEGIN IMMEDIATE")
    try:
        r = conn.execute("SELECT track_id, type, at FROM events WHERE id = ? AND user_id = ? "
                         "AND type IN ('play','skip')", (event_id, uid)).fetchone()
        if r is None:
            conn.execute("ROLLBACK")
            return False
        tid, etype, at = r[0], r[1], r[2]
        conn.execute("DELETE FROM events WHERE id = ?", (event_id,))
        conn.execute("DELETE FROM scrobble_queue WHERE user_id = ? AND event_id = ? AND status != 'sent'",
                     (uid, event_id))
        kept = conn.execute("SELECT kept_id FROM duplicate_hidden WHERE track_id = ?", (tid,)).fetchone()
        for t in (tid, kept[0]) if kept and kept[0] != tid else (tid,):
            if etype == "skip":
                conn.execute("UPDATE user_tracks SET skip_count = MAX(skip_count - 1, 0) "
                             "WHERE user_id = ? AND track_id = ?", (uid, t))
                continue
            conn.execute("UPDATE user_tracks SET play_count = MAX(play_count - 1, 0) "
                         "WHERE user_id = ? AND track_id = ?", (uid, t))
            # Last played only moves if this was it: the newest remaining play of this track or its hidden copies.
            conn.execute(
                "UPDATE user_tracks SET last_played = (SELECT MAX(e.at) FROM events e WHERE e.user_id = ? "
                "AND e.type = 'play' AND (e.track_id = ? OR e.track_id IN "
                "(SELECT track_id FROM duplicate_hidden WHERE kept_id = ?))) "
                "WHERE user_id = ? AND track_id = ? AND last_played <= ?", (uid, t, t, uid, t, at))
        conn.execute("COMMIT")
    except BaseException:
        conn.execute("ROLLBACK")
        raise
    return True


def hidden(conn: Conn, uid: str) -> list[dict]:
    rows = conn.execute(
        "SELECT ut.track_id, (SELECT MAX(e.at) FROM events e WHERE e.user_id = ut.user_id "
        "AND e.track_id = ut.track_id AND e.type = 'thumb_down') AS at FROM user_tracks ut "
        "WHERE ut.user_id = ? AND ut.blocked = 1 ORDER BY at IS NULL, at DESC", (uid,)).fetchall()
    tracks = queries.tracks_by_ids(conn, uid, [r[0] for r in rows], include_missing=True)
    return [{**tracks[r[0]], "hiddenAt": r[1]} for r in rows if r[0] in tracks]


@router.get("/me/history")
def get_history(limit: int = Query(50, ge=1, le=200), cursor: str | None = Query(None, max_length=200),
                skips: bool = False, me: Device = Depends(device), conn: Conn = Depends(db)):
    return history(conn, me.user_id, limit, cursor, skips)


@router.delete("/me/history/{event_id}", status_code=204)
def delete_history(event_id: str, me: Device = Depends(device), conn: Conn = Depends(db)):
    if not forget_play(conn, me.user_id, event_id):
        raise HTTPException(404, "not found")
    return Response(status_code=204)


@router.get("/me/hidden")
def get_hidden(me: Device = Depends(device), conn: Conn = Depends(db)):
    return {"tracks": hidden(conn, me.user_id)}


@router.delete("/me/hidden/{track_id}", status_code=204)
def unhide(track_id: str, me: Device = Depends(device), conn: Conn = Depends(db)):
    if not conn.execute("SELECT 1 FROM tracks WHERE id = ?", (track_id,)).fetchone():
        raise HTTPException(404, "not found")
    ev = events_mod.Event(id=f"unhide:{uuid.uuid4()}", type="thumb_clear", trackId=track_id, at=datetime.now(UTC))
    events_mod.ingest(conn, [ev], me.id, me.user_id)
    return Response(status_code=204)
