"""Seasonal filter (Dec 2026): Christmas music stays out of mixes and radio outside December."""
from __future__ import annotations

import json
from datetime import UTC, datetime

import numpy as np
import pytest

from homebeat.ai import api
from homebeat.ai import recommender as recmod
from homebeat.ai.recommender import Recommender, is_seasonal_text
from tests.ai.conftest import USER

JUNE = datetime(2026, 6, 15, 12, 0, tzinfo=UTC)
DECEMBER = datetime(2026, 12, 10, 12, 0, tzinfo=UTC)


@pytest.mark.parametrize("text,hit", [
    ("Last Christmas", True), ("A Very Merry XMAS", True), ("Feliz Navidad", True), ("Weihnachtslieder", True),
    ("Jingle Bells", True), ("Holiday Music", True), ("Christmastime", True), ("Holiday", False),
    ("Noel Gallagher", False), (None, False),
])
def test_matching(text, hit):
    assert bool(is_seasonal_text(text)) is hit


def _seasonal(conn, synth) -> set[str]:
    """Album of Artist 2-0 becomes a Christmas album; one song of cluster 3 gets a Christmas title."""
    alb = conn.execute("SELECT album_id FROM tracks WHERE id = ?", (synth.by_cluster(2)[0]["id"],)).fetchone()[0]
    conn.execute("UPDATE albums SET title = 'A Christmas Album' WHERE id = ?", (alb,))
    single = synth.by_cluster(3)[5]["id"]
    conn.execute("UPDATE tracks SET title = 'Last Christmas' WHERE id = ?", (single,))
    ids = {r[0] for r in conn.execute("SELECT id FROM tracks WHERE album_id = ?", (alb,))}
    return ids | {single}


def test_mask_out_of_season_only(conn, cfg, synth):
    xmas = _seasonal(conn, synth)
    rec = Recommender(conn, cfg, USER, now=JUNE)
    hidden = {rec.lib.ids[i] for i in np.where(rec.sig.excluded)[0]}
    assert hidden == xmas
    assert not rec.sig.blocked.any()                 # never a dislike: training is unaffected
    assert Recommender(conn, cfg, USER, now=DECEMBER).seasonal is None
    conn.execute("INSERT INTO user_settings (user_id, key, value) VALUES (?, 'seasonal.filter', ?)",
                 (USER, json.dumps(False)))
    assert Recommender(conn, cfg, USER, now=JUNE).seasonal is None


def test_radio_lifts_for_seasonal_seed(conn, cfg, synth, monkeypatch):
    xmas = _seasonal(conn, synth)
    monkeypatch.setattr(recmod, "now_utc", lambda: JUNE)
    for _ in range(3):
        _rid, ids = api.radio_start(conn, cfg, USER, {"type": "random"})
        assert not xmas & set(ids)
    seed = synth.by_cluster(2)[0]["id"]
    rid, ids = api.radio_start(conn, cfg, USER, {"type": "track", "id": seed})
    assert ids[0] == seed and len(xmas & set(ids)) >= 3
    more = api.radio_more(conn, cfg, USER, rid, ids)
    assert xmas & set(more) or len(xmas - set(ids)) == 0   # the session keeps the filter lifted
