// 0.13.0 "Add to last playlist": the playlist this device last added songs to, for one-tap adding from the
// song menu. Per device (like recent searches); forgotten when that playlist is gone.
import { loadJson, saveJson } from './platform';

const KEY = 'nm.lastPlaylist';

export interface LastPlaylist {
  id: string;
  name: string;
}

export function getLastPlaylist(): LastPlaylist | null {
  const v = loadJson<{ id: string | null; name: string }>(KEY, { id: null, name: '' });
  return v.id ? { id: v.id, name: v.name } : null;
}

export function setLastPlaylist(p: LastPlaylist | null) {
  saveJson(KEY, p ? { id: p.id, name: p.name } : { id: null, name: '' });
}
