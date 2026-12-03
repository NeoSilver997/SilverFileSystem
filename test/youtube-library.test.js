import { describe, test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  BASE_NAME_RE,
  parseBaseName,
  videoIdFromName,
  parseIsoDuration,
  buildManifest,
  getDetail,
  getManifest,
  rankRelated,
  clearManifestCache,
  resolveRoot
} from '../lib/youtube-library.js';

describe('youtube-library parse rules', () => {
  test('matches the spec base-name rule', () => {
    assert.match('TUzhLfgLD1M_男人怎可以.mp4', BASE_NAME_RE);
    assert.match('g1GBE8eeNyM_What Makes A Man.mp3', BASE_NAME_RE);
  });

  test('parseBaseName returns id, title and extension', () => {
    assert.deepEqual(parseBaseName('TUzhLfgLD1M_男人怎可以.mp4'), {
      videoId: 'TUzhLfgLD1M',
      title: '男人怎可以',
      ext: 'mp4'
    });
    assert.deepEqual(parseBaseName('abc12345678_song.MP3'), {
      videoId: 'abc12345678',
      title: 'song',
      ext: 'mp3'
    });
  });

  test('parseBaseName rejects sidecars and names with a short id segment', () => {
    assert.equal(parseBaseName('TUzhLfgLD1M_男人怎可以.json'), null);
    assert.equal(parseBaseName('TUzhLfgLD1M_00000_index.jpg'), null);
    assert.equal(parseBaseName('short_title.mp4'), null);
  });

  test('videoIdFromName works for sidecars and tiles', () => {
    assert.equal(videoIdFromName('TUzhLfgLD1M_What Makes A Man.json'), 'TUzhLfgLD1M');
    assert.equal(videoIdFromName('TUzhLfgLD1M_00000_index.jpg'), 'TUzhLfgLD1M');
    assert.equal(videoIdFromName('TUzhLfgLD1M_heat.jpg'), 'TUzhLfgLD1M');
    assert.equal(videoIdFromName('notes.txt'), null);
  });

  test('parseIsoDuration converts YouTube ISO8601 durations', () => {
    assert.equal(parseIsoDuration('PT5M2S'), 302);
    assert.equal(parseIsoDuration('PT1H2M3S'), 3723);
    assert.equal(parseIsoDuration('PT40S'), 40);
    assert.equal(parseIsoDuration('PT1M'), 60);
    assert.equal(parseIsoDuration(null), null);
    assert.equal(parseIsoDuration('5M2S'), null);
  });

  test('resolveRoot prefers env, then config, then the default', () => {
    const original = process.env.VIDEO_BACKUP_PATH;
    try {
      process.env.VIDEO_BACKUP_PATH = 'D:\\Videos\\VideoBackup';
      assert.equal(resolveRoot({ youtube: { backupPath: 'X:\\other' } }), 'D:\\Videos\\VideoBackup');
      delete process.env.VIDEO_BACKUP_PATH;
      assert.equal(resolveRoot({ youtube: { backupPath: 'X:\\other' } }), 'X:\\other');
      assert.equal(resolveRoot({}), 'D:\\Videos\\VideoBackup');
    } finally {
      if (original === undefined) delete process.env.VIDEO_BACKUP_PATH;
      else process.env.VIDEO_BACKUP_PATH = original;
    }
  });
});

describe('youtube-library manifest + detail', () => {
  let root;
  let folder;

  const sidecar = {
    song_id: 42,
    title: '男人怎可以',
    artist: '鄭中基',
    writer: '佚名',
    label: 'BMG',
    lyrics: '男人怎可以 如你般痴戀',
    heatmap: [
      { t_seconds: 0, loudness: -70 },
      { t_seconds: 1, loudness: -12 }
    ],
    mv_style: { label: '文藝', palette: ['#123456'], prompt: 'soft light' },
    youtube_video: {
      video_id: 'TUzhLfgLD1M',
      title: '男人怎可以 (MV)',
      channel_title: 'Rhodesia',
      published_at: '2022-12-05T00:00:00Z',
      thumbnail_high: 'https://i.ytimg.com/vi/TUzhLfgLD1M/maxresdefault.jpg',
      video_json: JSON.stringify({
        contentDetails: { duration: 'PT4M30S' },
        statistics: { viewCount: '12345', likeCount: '678' }
      })
    }
  };

  before(async () => {
    root = await fs.mkdtemp(path.join(os.tmpdir(), 'yt-library-'));
    folder = path.join(root, '2022', '12');
    await fs.mkdir(folder, { recursive: true });

    // Canonical base name + sidecars sharing the id.
    await fs.writeFile(path.join(folder, 'TUzhLfgLD1M_男人怎可以.mp4'), 'fake video bytes');
    await fs.writeFile(path.join(folder, 'TUzhLfgLD1M_男人怎可以.json'), JSON.stringify(sidecar));
    await fs.writeFile(path.join(folder, 'TUzhLfgLD1M_男人怎可以.srt'), '1\n00:00:01,000 --> 00:00:02,000\nhi\n');
    await fs.writeFile(path.join(folder, 'TUzhLfgLD1M_男人怎可以_heat.jpg'), 'heat');
    await fs.writeFile(path.join(folder, 'TUzhLfgLD1M_男人怎可以_index.jpg'), 'contact sheet');
    await fs.writeFile(path.join(folder, 'TUzhLfgLD1M_男人怎可以_129s.jpg'), 'tile');
    await fs.writeFile(path.join(folder, 'TUzhLfgLD1M_男人怎可以_00000_index.jpg'), 'tile');

    // Unrelated file that must be ignored.
    await fs.writeFile(path.join(folder, 'README.txt'), 'not a video');

    // Same video id, different base name on the json sidecar. The sheet follows
    // the canonical (mp4) base name, not the json one.
    const other = path.join(root, '2023', '01');
    await fs.mkdir(other, { recursive: true });
    await fs.writeFile(path.join(other, 'g1GBE8eeNyM_男人怎可以.mp4'), 'x');
    await fs.writeFile(path.join(other, 'g1GBE8eeNyM_What Makes A Man.json'), JSON.stringify({ song_id: 43, title: 'What Makes A Man' }));
    await fs.writeFile(path.join(other, 'g1GBE8eeNyM_男人怎可以_index.jpg'), 'sheet for the mp4 base');
    await fs.writeFile(path.join(other, 'g1GBE8eeNyM_What Makes A Man_index.jpg'), 'sheet built from the json title');
    await fs.writeFile(path.join(other, 'g1GBE8eeNyM_男人怎可以_00035_index.jpg'), 'per-second tile');

    // Empty safe_title: the base name is just the video id.
    await fs.writeFile(path.join(other, 'x9Z8y7W6v5U.mp4'), 'x');
    await fs.writeFile(path.join(other, 'x9Z8y7W6v5U_index.jpg'), 'sheet for titleless base');

    // Sheet built from a sanitised title variant that matches no other sidecar.
    const variant = path.join(root, '2024', '02');
    await fs.mkdir(variant, { recursive: true });
    await fs.writeFile(path.join(variant, '1BNXyZjym7w_50  50.mp4'), 'x');
    await fs.writeFile(path.join(variant, '1BNXyZjym7w_50-50_index.jpg'), 'sheet from a title variant');

    // Related picks: same artist, and a different artist sharing the MV style.
    const related = path.join(root, '2024', '03');
    await fs.mkdir(related, { recursive: true });
    await fs.writeFile(path.join(related, 'aaa11112222_other song.mp4'), 'x');
    await fs.writeFile(path.join(related, 'aaa11112222_other song.json'), JSON.stringify({
      song_id: 44,
      title: 'other song',
      artist: '鄭中基',
      mv_style: { label: '文藝' }
    }));
    await fs.writeFile(path.join(related, 'bbb22223333_third song.mp4'), 'x');
    await fs.writeFile(path.join(related, 'bbb22223333_third song.json'), JSON.stringify({
      song_id: 45,
      title: 'third song',
      artist: '其他人',
      mv_style: { label: '文藝' }
    }));
  });

  after(async () => {
    clearManifestCache();
    await fs.rm(root, { recursive: true, force: true });
  });

  test('groups every sidecar under the video id', async () => {
    const manifest = await buildManifest(root);
    assert.equal(manifest.online, true);

    const entry = manifest.entries.find(e => e.videoId === 'TUzhLfgLD1M');
    assert.ok(entry, 'video entry should exist');
    assert.equal(entry.folder, '2022/12');
    assert.equal(entry.title, '男人怎可以');
    assert.equal(entry.files.mp4.name, 'TUzhLfgLD1M_男人怎可以.mp4');
    assert.equal(entry.files.json.name, 'TUzhLfgLD1M_男人怎可以.json');
    assert.equal(entry.files.srt.name, 'TUzhLfgLD1M_男人怎可以.srt');
    assert.ok(entry.files.mp4.size > 0, 'mp4 size should be recorded');
  });

  test('contact sheets are not confused with per-second tiles', async () => {
    const manifest = await buildManifest(root);
    const entry = manifest.entries.find(e => e.videoId === 'TUzhLfgLD1M');

    assert.equal(entry.files.index.name, 'TUzhLfgLD1M_男人怎可以_index.jpg');
    assert.equal(entry.files.heat.name, 'TUzhLfgLD1M_男人怎可以_heat.jpg');
    assert.equal(entry.tiles, 2, 'the _129s.jpg and _00000_index.jpg tiles should be counted, not slotted');
  });

  test('unknown extensions are ignored', async () => {
    const manifest = await buildManifest(root);
    const entry = manifest.entries.find(e => e.videoId === 'TUzhLfgLD1M');
    assert.equal(Object.keys(entry.files).sort().join(','), 'heat,index,json,mp4,srt');
    assert.ok(!manifest.entries.some(e => e.videoId === 'README'));
  });

  test('entries with differing base names still join on the video id', async () => {
    const manifest = await buildManifest(root);
    const entry = manifest.entries.find(e => e.videoId === 'g1GBE8eeNyM');
    assert.ok(entry);
    assert.equal(entry.folder, '2023/01');
    assert.equal(entry.files.json.name, 'g1GBE8eeNyM_What Makes A Man.json');
    assert.equal(entry.base, 'g1GBE8eeNyM_男人怎可以');
    assert.equal(entry.files.index.name, 'g1GBE8eeNyM_男人怎可以_index.jpg', 'canonical base sheet wins');
    assert.equal(entry.tiles, 1, 'the padded-seconds jpg is a tile, not a sheet');
    assert.equal(entry.summary.artist, null);
    assert.equal(entry.summary.title, 'What Makes A Man');

    const titleless = manifest.entries.find(e => e.videoId === 'x9Z8y7W6v5U');
    assert.ok(titleless, 'titleless base should exist');
    assert.equal(titleless.title, null);
    assert.equal(titleless.files.index.name, 'x9Z8y7W6v5U_index.jpg', 'titleless base still resolves to the sheet');

    const variant = manifest.entries.find(e => e.videoId === '1BNXyZjym7w');
    assert.ok(variant, 'sheet built from a different title variant should still resolve');
    assert.equal(variant.files.index.name, '1BNXyZjym7w_50-50_index.jpg');
    assert.equal(variant.tiles, 0);
  });

  test('list summary comes from the .json sidecar', async () => {
    const manifest = await buildManifest(root);
    const summary = manifest.entries.find(e => e.videoId === 'TUzhLfgLD1M').summary;

    assert.equal(summary.songId, 42);
    assert.equal(summary.artist, '鄭中基');
    assert.equal(summary.channelTitle, 'Rhodesia');
    assert.equal(summary.year, '2022');
    assert.equal(summary.durationSeconds, 270);
    assert.equal(summary.viewCount, 12345);
    assert.equal(summary.likeCount, 678);
    assert.equal(summary.mvStyleLabel, '文藝');
    assert.equal(summary.heatmapCount, 2);
    assert.equal(summary.hasLyrics, true);
  });

  test('readSidecars:false keeps the manifest cheap', async () => {
    const manifest = await buildManifest(root, { readSidecars: false });
    assert.ok(!manifest.entries.find(e => e.videoId === 'TUzhLfgLD1M').summary);
  });

  test('rankRelated prefers the same artist, then the same MV style', async () => {
    const manifest = await buildManifest(root);
    const related = rankRelated(manifest, 'TUzhLfgLD1M');

    assert.equal(related.length, 2, 'only the artist/style matches should be returned');
    assert.equal(related[0].videoId, 'aaa11112222', 'same artist + same style ranks first');
    assert.equal(related[0].reason, 'same artist + same MV style');
    assert.equal(related[1].videoId, 'bbb22223333');
    assert.equal(related[1].reason, 'same MV style');
  });

  test('detail assembles heatmap, MV style and lyrics', async () => {
    clearManifestCache();
    const detail = await getDetail(root, 'TUzhLfgLD1M');

    assert.equal(detail.folder, '2022/12');
    assert.equal(detail.lyrics, sidecar.lyrics);
    assert.equal(detail.heatmap.length, 2);
    assert.equal(detail.mvStyle.label, '文藝');
    assert.equal(detail.song.songId, 42);
    assert.equal(detail.youtubeVideo.channel_title, 'Rhodesia');
    assert.ok(detail.files.index, 'detail should expose the contact sheet path');
  });

  test('detail is null for an unknown video id', async () => {
    clearManifestCache();
    assert.equal(await getDetail(root, 'doesnotexist'), null);
  });

  test('manifest is cached until the TTL expires', async () => {
    clearManifestCache();
    const first = await getManifest(root, { cacheMs: 60000 });
    const second = await getManifest(root, { cacheMs: 60000 });
    assert.equal(first, second);

    const forced = await getManifest(root, { cacheMs: 60000, force: true });
    assert.notEqual(first, forced);
  });

  test('offline archive root returns an empty manifest instead of failing', async () => {
    if (process.platform !== 'win32') return;
    if (await fs.access('Z:\\').then(() => true).catch(() => false)) return;

    const manifest = await buildManifest('Z:\\silverfs-offline-fixture');
    assert.equal(manifest.online, false);
    assert.equal(manifest.entries.length, 0);
  });
});
