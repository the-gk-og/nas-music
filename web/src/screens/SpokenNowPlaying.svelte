<script lang="ts">
  // Now Playing for a podcast episode / audiobook / station: the same screen as music (blurred cover behind, big
  // cover, title, action row, seek bar, transport), with skip back 15 / forward 30, chapters, speed and a sleep timer.
  import {
    Bookmark,
    BookOpen,
    ChevronDown,
    ListMusic,
    Moon,
    Pause,
    Play,
    Podcast,
    Radio,
    Redo2,
    SkipBack,
    SkipForward,
    SlidersVertical,
    Speaker,
    Undo2,
    Volume2,
    VolumeX,
    X,
  } from '@lucide/svelte';
  import { appearance, withTransition } from '../lib/appearance.svelte';
  import { gesture } from '../lib/gesture';
  import { player } from '../lib/player.svelte';
  import { clock } from '../lib/spoken';
  import { spoken } from '../lib/spokenPlayer.svelte';
  import { ui } from '../lib/ui.svelte';

  const c = $derived(spoken.shownItem);
  const chapters = $derived(c?.chapters ?? []);
  const ch = $derived(spoken.shownChapterIndex);
  let dragging = $state<number | null>(null);
  let volOpen = $state(false);
  let artFailed = $state(false);
  $effect(() => {
    void c?.art;
    artFailed = false;
  });

  const wide = $derived(appearance.form === 'desktop');
  const minimise = () => withTransition(() => (history.length > 1 ? history.back() : ui.go('home')));
  const pos = $derived(dragging ?? spoken.shownPosition);
  const dur = $derived(spoken.shownDuration);
  const pct = $derived(dur ? (pos / dur) * 100 : 0);
  const vol = $derived(player.muted ? 0 : player.shown.volume);
  const kindLabel = $derived(c?.kind === 'book' ? 'Audiobook' : c?.kind === 'station' ? 'Internet radio' : 'Podcast');
  const Icon = $derived(c?.kind === 'book' ? BookOpen : c?.kind === 'station' ? Radio : Podcast);
</script>

<div class="np" class:wide class:tall={wide && appearance.portrait}>
  <div class="bg" aria-hidden="true">{#if c?.art && !artFailed}<img src={c.art} alt="" />{/if}</div>
  <div class="top">
    <button class="icon-btn" aria-label="Minimise" title="Minimise" onclick={minimise}><ChevronDown size={28} /></button>
    {#if player.remoteDevice}
      <button class="remote" onclick={() => ui.open({ kind: 'devices' })}><Speaker size={16} /> {player.remoteLabel}</button>
    {:else}<span class="kind muted">{kindLabel}</span>{/if}
    <div class="topr">
      {#if !spoken.remote}
        <button class="icon-btn" class:on={!!spoken.sleepAt} aria-label="Sleep timer" title={spoken.sleepLabel ? `Sleep timer: ${spoken.sleepLabel}` : 'Sleep timer'} onclick={() => ui.open({ kind: 'spokenSleep' })}><Moon size={22} /></button>
      {/if}
      <button class="icon-btn" class:on={!!player.remoteDevice} aria-label="Devices" title="Devices" onclick={() => ui.open({ kind: 'devices' })}><Speaker size={24} /></button>
    </div>
  </div>

  <div class="body">
    <div class="stage">
      <div
        class="art"
        class:round={c?.kind === 'station'}
        role="button"
        tabindex="0"
        aria-label="Cover: tap to open the {c?.kind === 'book' ? 'book' : c?.kind === 'station' ? 'station list' : 'show'}, swipe for the next or previous chapter"
        style:view-transition-name="np-cover"
        onkeydown={(e) => e.key === 'Enter' && spoken.openShow()}
        use:gesture={{
          follow: true,
          ontap: () => spoken.openShow(),
          onswipe: (d) => (d === 'left' ? spoken.mediaNext() : d === 'right' ? spoken.mediaPrev() : d === 'down' ? minimise() : undefined),
        }}
      >
        {#if c?.art && !artFailed}<img src={c.art} alt="" onerror={() => (artFailed = true)} />{:else}<div class="noart"><Icon size={96} strokeWidth={1.2} /></div>{/if}
      </div>
    </div>

    <div class="controls">
      <div class="meta">
        {#if c}
          <h2 class="ellipsis">{spoken.shownTitle}</h2>
          <button class="link ellipsis" onclick={() => spoken.openShow()}>{spoken.live && spoken.nowPlaying ? c.title : c.subtitle || kindLabel}</button>
          {#if !spoken.live && ch >= 0 && chapters.length > 1}<div class="chap ellipsis">{chapters[ch].title}</div>{/if}
          {#if spoken.error}<div class="err small">{spoken.error}</div>{/if}
        {:else}
          <h2>Nothing playing</h2>
        {/if}
      </div>

      <div class="actions">
        {#if !spoken.live}
          <button class="chipbtn" aria-label="Playback speed" title="Playback speed" onclick={() => ui.open({ kind: 'spokenSpeed' })}>{spoken.shownSpeed}×</button>
        {/if}
        {#if chapters.length > 1}
          <button class="icon-btn" aria-label="Chapters" title="Chapters" onclick={() => ui.open({ kind: 'chapters' })}><ListMusic size={26} /></button>
        {/if}
        {#if c?.kind === 'book' && !spoken.remote}
          <button class="icon-btn" aria-label="Add bookmark" title="Add bookmark" onclick={() => spoken.addBookmark()}><Bookmark size={26} /></button>
        {/if}
        <span class="spacer"></span>
        {#if !spoken.remote}
          <button class="icon-btn" aria-label="Stop and close" title="Stop and close" onclick={() => { spoken.close(); minimise(); }}><X size={26} /></button>
        {/if}
      </div>

      {#if spoken.live}
        <div class="seek live"><span class="dot"></span>{spoken.loading ? 'Connecting…' : spoken.shownPlaying ? 'Live' : 'Paused'}</div>
      {:else}
        <div class="seek">
          <span>{clock(pos)}</span>
          <div class="bar">
            <input
              type="range"
              min="0"
              max={dur || 1}
              step="1"
              value={pos}
              style:--p="{pct}%"
              aria-label="Seek"
              oninput={(e) => (dragging = +e.currentTarget.value)}
              onchange={(e) => {
                void spoken.seek(+e.currentTarget.value);
                dragging = null;
              }}
            />
          </div>
          <span>-{clock(Math.max(0, dur - pos) / spoken.shownSpeed)}</span>
        </div>
      {/if}

      <div class="transport">
        <div class="vol">
          <button class="icon-btn small" aria-label="Volume" onclick={() => (volOpen = !volOpen)}>
            {#if vol === 0}<VolumeX size={22} />{:else}<Volume2 size={22} />{/if}
          </button>
          {#if volOpen}
            <div class="volpop">
              <input type="range" min="0" max="1" step="0.01" value={vol} style:--p="{vol * 100}%" aria-label="Volume" oninput={(e) => player.setVolume(+e.currentTarget.value)} />
            </div>
          {/if}
        </div>
        {#if spoken.live}
          <span class="big"></span>
        {:else}
          <button class="icon-btn big" aria-label="Back 15 seconds" onclick={() => spoken.skip(-15)}><Undo2 size={38} /></button>
        {/if}
        <button class="icon-btn huge" aria-label={spoken.shownPlaying ? 'Pause' : 'Play'} onclick={() => spoken.toggle()} disabled={!c}>
          {#if spoken.shownPlaying}<Pause size={56} fill="currentColor" />{:else}<Play size={56} fill="currentColor" />{/if}
        </button>
        {#if spoken.live}
          <span class="big"></span>
        {:else}
          <button class="icon-btn big" aria-label="Forward 30 seconds" onclick={() => spoken.skip(30)}><Redo2 size={38} /></button>
        {/if}
        <button class="icon-btn small" aria-label="Equalizer" onclick={() => ui.go('equalizer')}><SlidersVertical size={22} /></button>
      </div>

      {#if chapters.length > 1 && !wide}
        <div class="chapnav">
          <button class="icon-btn" aria-label="Previous chapter" onclick={() => spoken.chapter(-1)}><SkipBack size={20} fill="currentColor" /></button>
          <button class="upnext" onclick={() => ui.open({ kind: 'chapters' })}>
            <span class="muted">Chapter {Math.max(1, ch + 1)} of {chapters.length}</span>
          </button>
          <button class="icon-btn" aria-label="Next chapter" onclick={() => spoken.chapter(1)}><SkipForward size={20} fill="currentColor" /></button>
        </div>
      {/if}
    </div>

    {#if wide && chapters.length > 1}
      <div class="side">
        <div class="chlist">
          <h3>Chapters</h3>
          {#each chapters as x, i (i)}
            <button class="chrow" class:on={i === ch} onclick={() => spoken.seek(x.start)}>
              <span class="ellipsis">{x.title || `Chapter ${i + 1}`}</span>
              <span class="muted small">{clock(x.start)}</span>
            </button>
          {/each}
        </div>
      </div>
    {/if}
  </div>
</div>

<style>
  .topr {
    display: flex;
    align-items: center;
  }
  .np {
    position: relative;
    height: 100%;
    display: flex;
    flex-direction: column;
    padding: 4px 16px 12px;
    background: #000;
    overflow-y: auto;
    isolation: isolate;
  }
  .bg {
    position: absolute;
    inset: 0;
    z-index: -1;
    overflow: hidden;
  }
  .bg img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    filter: blur(60px) saturate(1.3) brightness(0.38);
    transform: scale(1.35);
  }
  .bg::after {
    content: '';
    position: absolute;
    inset: 0;
    background: linear-gradient(180deg, rgba(0, 0, 0, 0.15), rgba(0, 0, 0, 0.55));
  }
  .body {
    flex: 1;
    display: flex;
    flex-direction: column;
    min-height: 0;
  }
  .controls {
    display: flex;
    flex-direction: column;
  }
  .wide .body {
    display: grid;
    grid-template-columns: min(520px, 42vw) minmax(0, 1fr);
    grid-template-rows: auto auto;
    gap: 0 48px;
    padding: 0 32px 16px;
    align-items: center;
  }
  .wide .stage,
  .wide .controls {
    grid-column: 1;
  }
  .wide .stage {
    min-height: 0;
  }
  .wide .side {
    grid-column: 2;
    grid-row: 1 / span 2;
    align-self: stretch;
    min-height: 0;
    min-width: 0;
    max-height: 78vh;
    display: flex;
    padding-top: 12px;
  }
  .wide .art {
    width: min(100%, 46vh);
  }
  .tall .body {
    grid-template-columns: minmax(0, 1fr);
    grid-template-rows: auto auto minmax(0, 1fr);
    justify-items: center;
    align-items: start;
    gap: 20px;
  }
  .tall .stage,
  .tall .controls,
  .tall .side {
    grid-column: 1;
  }
  .tall .controls {
    width: min(720px, 100%);
  }
  .tall .side {
    grid-row: 3;
    width: min(900px, 100%);
    max-height: none;
  }
  .top {
    display: flex;
    gap: 8px;
    align-items: center;
    min-height: 48px;
  }
  .top > span,
  .top > .remote {
    flex: 1;
  }
  .kind {
    font-size: 0.85rem;
    font-weight: 600;
    letter-spacing: 0.04em;
    text-transform: uppercase;
    text-align: center;
  }
  .remote {
    display: flex;
    align-items: center;
    gap: 6px;
    color: var(--accent);
    font-weight: 600;
  }
  .stage {
    flex: 1;
    min-height: 220px;
    display: grid;
    place-items: center;
    padding: 8px 0 16px;
  }
  .art {
    width: min(100%, 52vh, 560px);
    aspect-ratio: 1;
    border-radius: 6px;
    overflow: hidden;
    box-shadow: 0 16px 50px rgba(0, 0, 0, 0.55);
    cursor: pointer;
    transition: transform 0.15s;
    user-select: none;
    background: #1a1a1a;
  }
  .art.round {
    border-radius: 50%;
  }
  .art img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    display: block;
  }
  .noart {
    width: 100%;
    height: 100%;
    display: grid;
    place-items: center;
    color: #777;
  }
  .meta {
    text-align: center;
    display: grid;
    gap: 4px;
    justify-items: center;
    padding: 0 8px;
  }
  h2 {
    margin: 0;
    font-size: 1.45rem;
    max-width: 100%;
  }
  .link {
    color: var(--fg-2);
    font-size: 1.08rem;
    max-width: 100%;
  }
  .link:hover {
    text-decoration: underline;
  }
  .chap {
    color: var(--accent);
    font-size: 0.95rem;
    max-width: 100%;
  }
  .err {
    color: #f88;
  }
  .actions {
    display: flex;
    align-items: center;
    gap: 4px;
    margin-top: 14px;
  }
  .chipbtn {
    min-width: 48px;
    height: 34px;
    padding: 0 10px;
    border-radius: 999px;
    border: 1.5px solid currentColor;
    font-weight: 700;
    font-variant-numeric: tabular-nums;
  }
  .spacer {
    flex: 1;
  }
  .seek {
    display: flex;
    align-items: center;
    gap: 14px;
    margin-top: 12px;
    font-variant-numeric: tabular-nums;
  }
  .seek.live {
    justify-content: center;
    gap: 8px;
    color: var(--accent);
    font-weight: 600;
    min-height: 28px;
  }
  .dot {
    width: 8px;
    height: 8px;
    border-radius: 50%;
    background: currentColor;
  }
  .bar {
    flex: 1;
    position: relative;
  }
  .transport {
    display: flex;
    justify-content: space-around;
    align-items: center;
    margin-top: 10px;
  }
  .big {
    width: 64px;
    height: 64px;
  }
  .huge {
    width: 84px;
    height: 84px;
  }
  .vol {
    position: relative;
  }
  .volpop {
    position: absolute;
    bottom: 50px;
    left: 0;
    width: 180px;
    background: var(--bg-2);
    padding: 10px 14px;
    border-radius: 10px;
    box-shadow: 0 6px 24px rgba(0, 0, 0, 0.6);
    z-index: 2;
  }
  .chapnav {
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 8px;
    margin-top: 12px;
  }
  .upnext {
    display: flex;
    gap: 10px;
    justify-content: center;
    align-items: center;
    padding: 8px 18px;
    border-radius: 999px;
    background: rgba(255, 255, 255, 0.08);
    max-width: 100%;
    font-size: 0.9rem;
  }
  .chlist {
    flex: 1;
    overflow-y: auto;
    display: grid;
    align-content: start;
    gap: 2px;
  }
  .chlist h3 {
    margin: 0 0 8px;
    font-size: 1.2rem;
  }
  .chrow {
    display: flex;
    justify-content: space-between;
    gap: 12px;
    padding: 10px 12px;
    border-radius: 8px;
    text-align: left;
  }
  .chrow:hover {
    background: rgba(255, 255, 255, 0.06);
  }
  .chrow.on {
    color: var(--accent);
    font-weight: 600;
  }
</style>
