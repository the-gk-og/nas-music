import { describe, expect, it } from 'vitest';
import { tabOf, tabsFor } from './ui.svelte';

describe('navigation destinations', () => {
  it('gives tablets and desktops a Podcasts destination, phones keep five tabs', () => {
    expect(tabsFor('phone').map((t) => t.id)).toEqual(['home', 'foryou', 'search', 'library', 'queue']);
    expect(tabsFor('tablet').map((t) => t.id)).toContain('spoken');
    expect(tabsFor('desktop').map((t) => t.id)).toEqual(['home', 'foryou', 'search', 'library', 'spoken']);
  });

  it('puts podcast and audiobook pages under Podcasts', () => {
    for (const name of ['spoken', 'podcast', 'book']) expect(tabOf({ name, param: 'x' })).toBe('spoken');
    expect(tabOf({ name: 'album', param: 'x' })).toBe('library');
  });
});
