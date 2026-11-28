<script lang="ts">
  // Sheets for the podcast / audiobook player: speed, sleep timer, chapters (same look as the music sheets).
  import { clock } from '../lib/spoken';
  import { SPEEDS, spoken } from '../lib/spokenPlayer.svelte';
  import { ui } from '../lib/ui.svelte';
  import Sheet from './Sheet.svelte';

  let { kind }: { kind: 'spokenSpeed' | 'spokenSleep' | 'chapters' } = $props();
  const chapters = $derived(spoken.shownItem?.chapters ?? []);
  const ch = $derived(spoken.shownChapterIndex);
  const SLEEP = [5, 10, 15, 30, 45, 60, 90];
</script>

{#if kind === 'spokenSpeed'}
  <Sheet label="Playback speed">
    <div class="pad">
      <h2>Playback speed</h2>
      <div class="chips">
        {#each SPEEDS as s (s)}<button class="chip" class:on={spoken.shownSpeed === s} onclick={() => spoken.setSpeed(s)}>{s}×</button>{/each}
      </div>
      <p class="muted small">{spoken.shownItem?.kind === 'episode' ? 'Remembered for this show.' : 'Remembered for this book.'}</p>
    </div>
    <div class="foot">
      <button class="btn text" onclick={() => spoken.setSpeed(1)}>Reset</button>
      <button class="btn text" onclick={() => ui.close()}>Done</button>
    </div>
  </Sheet>
{:else if kind === 'spokenSleep'}
  <Sheet label="Sleep timer">
    <div class="pad">
      <h2>Sleep timer</h2>
      {#if spoken.sleepLabel}<p><b>Stops: {spoken.sleepLabel}</b></p>{/if}
      <div class="chips">
        {#each SLEEP as m (m)}<button class="chip" onclick={() => { spoken.setSleep(m); ui.close(); }}>{m} min</button>{/each}
      </div>
      {#if chapters.length > 1}
        <div class="chips">
          <button class="chip" class:on={spoken.sleepAt === 'chapter'} onclick={() => { spoken.setSleep('chapter'); ui.close(); }}>End of this chapter</button>
        </div>
      {/if}
      <p class="muted small">Pauses when the time is up. This timer runs on this device only.</p>
    </div>
    <div class="foot">
      <button class="btn text" disabled={!spoken.sleepAt} onclick={() => { spoken.setSleep(null); ui.close(); }}>Turn off</button>
      <button class="btn text" onclick={() => ui.close()}>Done</button>
    </div>
  </Sheet>
{:else}
  <Sheet label="Chapters">
    <div class="pad">
      <h2>Chapters</h2>
      <div class="list">
        {#each chapters as x, i (i)}
          <button class="row" class:on={i === ch} onclick={() => { void spoken.seek(x.start); ui.close(); }}>
            <span class="ellipsis">{x.title || `Chapter ${i + 1}`}</span>
            <span class="muted small">{clock(x.start)}</span>
          </button>
        {:else}<p class="muted">No chapters.</p>{/each}
      </div>
    </div>
    <div class="foot"><span></span><button class="btn text" onclick={() => ui.close()}>Close</button></div>
  </Sheet>
{/if}

<style>
  .pad {
    padding: 20px 22px 8px;
  }
  h2 {
    margin: 0 0 12px;
    font-weight: 500;
  }
  .chips {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    margin: 8px 0;
  }
  .foot {
    display: flex;
    justify-content: space-between;
    padding: 6px 12px 12px;
    position: sticky;
    bottom: 0;
    background: var(--bg-2);
  }
  .list {
    max-height: 60vh;
    overflow-y: auto;
    display: grid;
  }
  .row {
    display: flex;
    justify-content: space-between;
    gap: 12px;
    padding: 12px 4px;
    text-align: left;
    border-bottom: 1px solid var(--line);
  }
  .row.on {
    color: var(--accent);
    font-weight: 600;
  }
</style>
