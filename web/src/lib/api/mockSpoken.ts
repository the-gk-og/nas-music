// Podcasts / audiobooks / stations for `npm run dev:mock` (no audio: mock mode has no media URLs).
const now = () => new Date().toISOString();

const podcast = {
  id: 'pod1', feedUrl: 'https://example.com/feed.xml', title: 'The Mock Hour', author: 'Mock Media', description: 'A show about nothing.',
  summary: null, link: null, explicit: false, hasImage: false, lastPolledAt: null, lastError: null, serverKeepLast: null,
  subscribed: true, speed: 1.2, skipSilence: false, autoDownload: false, unplayed: 2, latestAt: now(),
};

const episodes = [1, 2, 3].map((n) => ({
  id: `ep${n}`, podcastId: 'pod1', podcastTitle: podcast.title, title: `Episode ${n}: Testing the player`, summary: 'Show notes.',
  publishedAt: now(), durationS: 3600 + n * 60, explicit: false, onServer: true, hasChapters: n === 1,
  progress: n === 1 ? { kind: 'episode', id: 'ep1', positionS: 1260, durationS: 3660, played: false, speed: null, updatedAt: now() } : null,
}));

const book = {
  id: 'book1', title: 'A Mock Novel', author: 'Jane Writer', narrator: 'Sam Reader', year: 2021, durationS: 36000, summary: null,
  progress: { kind: 'book', id: 'book1', positionS: 7300, durationS: 36000, played: false, speed: 1.1, updatedAt: now() },
};

export function mockSpoken(method: string, path: string): unknown {
  if (path === '/podcasts' && method === 'GET') return { podcasts: [podcast] };
  if (path === '/podcasts/pod1') return podcast;
  if (path === '/podcasts/pod1/episodes' || path === '/podcasts/episodes') return { episodes };
  const ep = /^\/podcasts\/episodes\/([^/]+)$/.exec(path);
  if (ep) {
    const e = episodes.find((x) => x.id === decodeURIComponent(ep[1]));
    if (!e) return undefined;
    return { ...e, description: 'Show notes.', speed: podcast.speed, skipSilence: false,
      chapters: e.hasChapters ? [{ start: 0, title: 'Intro' }, { start: 600, title: 'The main bit' }, { start: 2400, title: 'Listener mail' }] : [] };
  }
  if (path === '/audiobooks') return { enabled: true, books: [book] };
  if (path === '/audiobooks/book1')
    return { ...book, description: null, bookmarks: [],
      parts: [{ index: 0, durationS: 36000, startS: 0, contentType: 'audio/mp4', name: 'book.m4b' }],
      chapters: Array.from({ length: 12 }, (_, i) => ({ index: i, title: `Chapter ${i + 1}`, startS: i * 3000 })) };
  if (path === '/stations') return { stations: [{ id: 'st1', name: 'Mock FM', streamUrl: 'https://example.com/live', homepage: null, country: 'NZ',
    tags: ['jazz'], codec: 'MP3', bitrate: 128, explicit: false, hasImage: false, favourite: true }] };
  if (path === '/stations/st1/now-playing') return { stationId: 'st1', title: 'Someone · Some song' };
  if (path === '/spoken/continue')
    return { items: [{ kind: 'episode', episode: episodes[0], progress: episodes[0].progress }, { kind: 'book', book, progress: book.progress }] };
  if (path === '/spoken/progress') return { items: [] };
  return undefined;
}
