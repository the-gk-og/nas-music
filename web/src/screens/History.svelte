<script lang="ts">
  // 0.13.0 Listening history (GET /me/history): every play, newest first, grouped by day. "Forget" removes a
  // play from your taste, play counts and Wrapped (handy after someone else used your account).
  import { ArrowLeft, X } from '@lucide/svelte';
  import TrackRow from '../components/TrackRow.svelte';
  import { player } from '../lib/player.svelte';
  import { session } from '../lib/session.svelte';
  import type { HistoryItem } from '../lib/types';
  import { ui } from '../lib/ui.svelte';

  let items = $state<HistoryItem[]>([]);
  let next = $state<string | null>(null);
  let loading = $state(true);
  let error = $state<string | null>(null);

  async function load(cursor: string | null = null) {
    loading = true;
    try {
      const page = await session.api.history(cursor, 100);
      items = cursor ? [...items, ...page.items] : page.items;
      next = page.next;
      error = null;
    } catch (e) {
      error = (e as { status?: number }).status === 404 ? 'This server does not keep a listening history yet.' : (e as Error).message;
    } finally {
      loading = false;
    }
  }
  $effect(() => {
    void load();
  });

  const dayLabel = (iso: string) => {
    const d = new Date(iso);
    const today = new Date();
    const yest = new Date(today.getTime() - 86_400_000);
    if (d.toDateString() === today.toDateString()) return 'Today';
    if (d.toDateString() === yest.toDateString()) return 'Yesterday';
    return d.toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long', year: d.getFullYear() === today.getFullYear() ? undefined : 'numeric' });
  };
  const time = (iso: string) => new Date(iso).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' });
  const groups = $derived.by(() => {
    const out: { day: string; items: HistoryItem[] }[] = [];
    for (const it of items) {
      const day = dayLabel(it.at);
      if (out.at(-1)?.day !== day) out.push({ day, items: [] });
      out.at(-1)!.items.push(it);
    }
    return out;
  });

  async function forget(it: HistoryItem) {
    try {
      await session.api.forgetPlay(it.id);
      items = items.filter((x) => x.id !== it.id);
      ui.toast(`Forgot one play of "${it.track.title}"`);
    } catch (e) {
      ui.toast((e as Error).message);
    }
  }
  function play(it: HistoryItem) {
    const list = items.map((x) => x.track);
    void player.playList(list, items.indexOf(it), 'Listening history', { source: 'library', addedFrom: 'history' });
  }
</script>

<div class="page">
  <div class="topbar">
    <button class="icon-btn" aria-label="Back" onclick={() => ui.back()}><ArrowLeft size={24} /></button>
    <h1>Listening history</h1>
  </div>
  <p class="pad muted small">Everything you played, newest first. Forget a play and it stops counting towards your mixes, play counts and Wrapped.</p>

  {#if error}<div class="empty">{error}</div>
  {:else if !items.length && loading}<div class="empty">Loading…</div>
  {:else if !items.length}<div class="empty">Nothing played yet.</div>
  {:else}
    {#each groups as g (g.day)}
      <h2>{g.day}</h2>
      {#each g.items as it (it.id)}
        <div class="row">
          <div class="when small muted">{time(it.at)}</div>
          <div class="track">
            <TrackRow track={it.track} onplay={() => play(it)} onmenu={() => ui.open({ kind: 'songMenu', ctx: { track: it.track, list: items.map((x) => x.track) } })} />
            {#if it.deviceName || it.imported}
              <div class="small muted src">{it.imported ? `Imported from ${it.imported}` : `on ${it.deviceName}`}</div>
            {/if}
          </div>
          <button class="icon-btn" aria-label="Forget this play" title="Forget this play" onclick={() => forget(it)}><X size={20} /></button>
        </div>
      {/each}
    {/each}
    {#if next}
      <div class="pad"><button class="btn" disabled={loading} onclick={() => load(next)}>{loading ? 'Loading…' : 'Show more'}</button></div>
    {/if}
  {/if}
</div>

<style>
  h2 {
    padding: 0 16px;
    margin: 18px 0 4px;
    font-size: 1.1rem;
  }
  .row {
    display: flex;
    align-items: center;
    gap: 4px;
    padding-right: 8px;
  }
  .when {
    width: 52px;
    flex: none;
    text-align: right;
  }
  .track {
    flex: 1;
    min-width: 0;
  }
  .src {
    margin: -6px 0 4px 72px;
  }
</style>
