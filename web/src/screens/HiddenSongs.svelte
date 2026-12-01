<script lang="ts">
  // 0.13.0 Hidden songs (GET /me/hidden): everything you gave a thumbs-down. They never come up in mixes or
  // radio; "Show again" un-hides one.
  import { ArrowLeft, Eye } from '@lucide/svelte';
  import TrackRow from '../components/TrackRow.svelte';
  import { player } from '../lib/player.svelte';
  import { session } from '../lib/session.svelte';
  import type { HiddenTrack } from '../lib/types';
  import { ui } from '../lib/ui.svelte';

  let tracks = $state<HiddenTrack[] | null>(null);
  let error = $state<string | null>(null);
  $effect(() => {
    session.api
      .hiddenTracks()
      .then((r) => (tracks = r.tracks))
      .catch((e) => (error = e.status === 404 ? 'This server does not list hidden songs yet.' : e.message));
  });

  async function unhide(t: HiddenTrack) {
    try {
      await session.api.unhide(t.id);
      tracks = (tracks ?? []).filter((x) => x.id !== t.id);
      ui.undoable(`"${t.title}" can come up in mixes again`, () => {
        player.hideSong(t);
        tracks = [t, ...(tracks ?? [])];
      });
    } catch (e) {
      ui.toast((e as Error).message);
    }
  }
  const when = (s?: string | null) => (s ? new Date(s).toLocaleDateString() : '');
</script>

<div class="page">
  <div class="topbar">
    <button class="icon-btn" aria-label="Back" onclick={() => ui.back()}><ArrowLeft size={24} /></button>
    <h1>Hidden songs</h1>
  </div>
  <p class="pad muted small">Songs you hid with a thumbs-down. They never come up in mixes or radio, but you can still play them yourself.</p>

  {#if error}<div class="empty">{error}</div>
  {:else if !tracks}<div class="empty">Loading…</div>
  {:else if !tracks.length}<div class="empty">No hidden songs. Use "Hide from mixes and radio" in a song's menu.</div>
  {:else}
    {#each tracks as t, i (t.id)}
      <div class="row">
        <div class="track">
          <TrackRow track={t} onplay={() => void player.playList(tracks ?? [], i, 'Hidden songs')} onmenu={() => ui.open({ kind: 'songMenu', ctx: { track: t, list: tracks ?? [] } })} />
          {#if t.hiddenAt}<div class="small muted src">Hidden {when(t.hiddenAt)}</div>{/if}
        </div>
        <button class="btn text" onclick={() => unhide(t)}><Eye size={18} />Show again</button>
      </div>
    {/each}
  {/if}
</div>

<style>
  .row {
    display: flex;
    align-items: center;
    gap: 4px;
    padding-right: 8px;
  }
  .track {
    flex: 1;
    min-width: 0;
  }
  .src {
    margin: -6px 0 4px 72px;
  }
</style>
