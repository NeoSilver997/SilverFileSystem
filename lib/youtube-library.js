/**
 * YouTube Movie Library — disk manifest over the VideoBackup archive.
 *
 * On-disk layout (docs/silver-file-system.md):
 *   D:\Videos\VideoBackup\{YYYY}\{MM}\{videoId}_{safe title}.mp4
 *   sidecars sharing the base name: .json / .srt / _heat.jpg / _index.jpg
 *   plus per-second contact-sheet tiles {videoId}_{seconds}_index.jpg
 *
 * The base name on disk is the join key: the mp4 and json base names can differ
 * (e.g. g1GBE8eeNyM_男人怎可以.mp4 vs g1GBE8eeNyM_What Makes A Man.mp4), so the
 * manifest records the base name per extension family rather than deriving it.
 *
 * SilverFileSystem's schema has no youtube_* tables, so the .json sidecar is the
 * row this interface needs.
 */

import fs from 'fs/promises';
import path from 'path';
import { isDriveRootAccessibleAsync } from './drive-online.js';

export const DEFAULT_VIDEO_BACKUP_PATH = 'D:\\Videos\\VideoBackup';

/** Canonical rule from the spec: {videoId}_{title}.{mp3|mp4} */
export const BASE_NAME_RE = /^([A-Za-z0-9_-]{8,11}?)_(.+)\.(mp3|mp4)$/i;

/** Extension families the manifest tracks, mapped to their slot name. */
const KNOWN_EXT = new Set(['mp4', 'mp3', 'json', 'srt', 'part', 'jpg', 'jpeg']);

export const MANIFEST_CACHE_DURATION = 2 * 60 * 1000;

/** @type {Map<string, { manifest: object, time: number }>} */
const manifestCache = new Map();

export function resolveRoot(config = {}) {
  return process.env.VIDEO_BACKUP_PATH || config.youtube?.backupPath || DEFAULT_VIDEO_BACKUP_PATH;
}

export function clearManifestCache() {
  manifestCache.clear();
}

/**
 * Parse a canonical base name.
 * @param {string} fileName
 * @returns {{ videoId: string, title: string, ext: string }|null}
 */
export function parseBaseName(fileName) {
  const m = String(fileName).match(BASE_NAME_RE);
  if (!m) return null;
  return { videoId: m[1], title: m[2], ext: m[3].toLowerCase() };
}

/**
 * Recover the video id from any sidecar name. Tiles use padded seconds instead
 * of a title, so fall back to the first '_' segment.
 * @param {string} fileName
 */
export function videoIdFromName(fileName) {
  const stem = String(fileName).replace(/\.[A-Za-z0-9]+$/, '');
  const m = stem.match(/^([A-Za-z0-9_-]{8,11}?)_/);
  if (m) return m[1];
  const id = stem.split('_')[0];
  return /^[A-Za-z0-9_-]{8,11}$/.test(id) ? id : null;
}

/** PT5M2S -> 302 */
export function parseIsoDuration(iso) {
  if (!iso) return null;
  const m = String(iso).match(/^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?$/);
  if (!m) return null;
  return Number(m[1] || 0) * 3600 + Number(m[2] || 0) * 60 + Number(m[3] || 0);
}

function safeJsonParse(value) {
  if (!value || typeof value !== 'string') return null;
  try {
    return JSON.parse(value);
  } catch {
    return null;
  }
}

async function readJsonSidecar(filePath) {
  try {
    return JSON.parse(await fs.readFile(filePath, 'utf8'));
  } catch {
    return null;
  }
}

/**
 * Sheets and tiles share the _index.jpg / _heat.jpg suffix, so a jpg can only be
 * classified once the base name is known: {base}_heat.jpg and {base}_index.jpg are
 * sheets, every other jpg in the family is a per-second tile.
 */
function slotFor(fileName) {
  const ext = path.extname(fileName).slice(1).toLowerCase();
  return KNOWN_EXT.has(ext) ? ext : null;
}

function stripExt(fileName) {
  const ext = path.extname(fileName).slice(1).toLowerCase();
  return ext ? fileName.slice(0, fileName.length - ext.length - 1) : fileName;
}

/**
 * A jpg is a sheet when its last segment is heat or index and the segment before it
 * is not a seconds counter. Tiles are {base}_129s.jpg and {base}_00000_index.jpg, so
 * the numeric segment is what separates them from {base}_heat.jpg / {base}_index.jpg.
 * Returns { slot, base } where base is the prefix the sheet was built from.
 */
function sheetSlotFor(fileName) {
  const parts = stripExt(fileName).split('_');
  const last = parts[parts.length - 1];
  if (last !== 'heat' && last !== 'index') return { slot: 'tile', base: null };

  const before = parts[parts.length - 2];
  if (before && (/^\d+s$/.test(before) || /^\d{4,}$/.test(before))) return { slot: 'tile', base: null };

  return { slot: last, base: parts.slice(0, -1).join('_') };
}

/** The base name as it exists on disk (the join key), not a rebuilt one. */
function baseNameFor(entry) {
  const source = entry.files.mp4 || entry.files.mp3 || entry.files.json;
  return source ? stripExt(source.name) : entry.videoId;
}

/**
 * Walk the archive and group every file by video id.
 * @param {string} root
 * @param {{ maxDepth?: number, readSidecars?: boolean }} [opts]
 */
export async function buildManifest(root, opts = {}) {
  const maxDepth = opts.maxDepth ?? 3;

  if (!(await isDriveRootAccessibleAsync(root))) {
    return { root, online: false, entries: [], builtAt: new Date().toISOString() };
  }

  /** @type {Map<string, object>} */
  const entries = new Map();

  async function walk(dir, rel, depth) {
    let items;
    try {
      items = await fs.readdir(dir, { withFileTypes: true });
    } catch {
      return;
    }

    for (const item of items) {
      const fullPath = path.join(dir, item.name);
      if (item.isDirectory()) {
        if (depth < maxDepth) {
          await walk(fullPath, rel ? `${rel}/${item.name}` : item.name, depth + 1);
        }
        continue;
      }

      const videoId = videoIdFromName(item.name);
      if (!videoId) continue;

      const slot = slotFor(item.name);
      if (!slot) continue;

      let entry = entries.get(videoId);
      if (!entry) {
        entry = { videoId, folder: rel, title: null, files: {}, jpgs: [], tiles: 0 };
        entries.set(videoId, entry);
      }

      // Sheets vs tiles can only be decided after the base name is known.
      if (slot === 'jpg' || slot === 'jpeg') {
        entry.jpgs.push({ name: item.name, path: fullPath, size: null });
        continue;
      }

      entry.files[slot] = { name: item.name, path: fullPath, size: null };

      // The mp4/mp3 base name is the canonical one; the video lives in its folder.
      if (slot === 'mp4' || slot === 'mp3') {
        entry.folder = rel;
        const parsed = parseBaseName(item.name);
        if (parsed) entry.title = parsed.title;
        try {
          entry.files[slot].size = (await fs.stat(fullPath)).size;
        } catch {
          // Size is best-effort; the listing still works without it.
        }
      }
    }
  }

  await walk(root, '', 0);

  for (const entry of entries.values()) {
    const base = baseNameFor(entry);
    entry.base = base;

    const sheets = { heat: [], index: [] };
    for (const jpg of entry.jpgs) {
      const { slot, base: sheetBase } = sheetSlotFor(jpg.name);
      if (slot === 'tile') {
        entry.tiles += 1;
      } else {
        sheets[slot].push({ jpg, sheetBase });
      }
    }

    // Title variants on disk can produce more than one candidate sheet; keep the
    // one built from the canonical base name.
    for (const [slot, candidates] of Object.entries(sheets)) {
      if (candidates.length) {
        entry.files[slot] = (candidates.find(c => c.sheetBase === base) || candidates[0]).jpg;
      }
    }

    delete entry.jpgs;
  }

  const list = [...entries.values()].sort((a, b) => a.videoId.localeCompare(b.videoId));
  if (opts.readSidecars !== false) {
    for (const entry of list) {
      entry.summary = await summarizeEntry(entry);
    }
  }

  return { root, online: true, entries: list, builtAt: new Date().toISOString() };
}

/** Lightweight list row built from the .json sidecar (null when there is none). */
export async function summarizeEntry(entry) {
  const json = entry.files.json;
  if (!json) return null;

  const raw = await readJsonSidecar(json.path);
  if (!raw) return null;

  const yt = raw.youtube_video || {};
  const api = safeJsonParse(yt.video_json) || {};
  const details = api.contentDetails || {};
  const stats = api.statistics || {};

  return {
    songId: raw.song_id ?? null,
    title: raw.title || raw.title_original || raw.title_en || entry.title,
    artist: raw.artist || raw.artist_key || null,
    writer: raw.writer || null,
    label: raw.label || null,
    channelTitle: yt.channel_title || null,
    publishedAt: yt.published_at || null,
    year: yt.published_at ? String(yt.published_at).slice(0, 4) : entry.folder.split('/')[0],
    durationSeconds: parseIsoDuration(details.duration),
    viewCount: Number(stats.viewCount) || null,
    likeCount: Number(stats.likeCount) || null,
    thumbnail: yt.thumbnail_high || yt.thumbnail_default || null,
    artists: Array.isArray(raw.artists) ? raw.artists : [],
    mvStyleLabel: raw.mv_style?.label || null,
    heatmapCount: Array.isArray(raw.heatmap) ? raw.heatmap.length : 0,
    hasLyrics: Boolean(raw.lyrics)
  };
}

/**
 * Related songs for autoplay: same artist first, then the same MV style.
 * Ranking uses only the manifest summaries, so there is no extra sidecar read.
 * @param {object} manifest
 * @param {string} videoId
 * @param {number} [limit]
 */
export function rankRelated(manifest, videoId, limit = 20) {
  const current = manifest.entries.find(e => e.videoId === videoId);
  const currentSummary = current?.summary;
  if (!currentSummary) return [];

  const artistKeys = new Set([currentSummary.artist, ...(currentSummary.artists || [])].filter(Boolean));
  const styleLabel = currentSummary.mvStyleLabel;

  const scored = manifest.entries
    .filter(e => e.videoId !== videoId && e.files.mp4 && e.summary)
    .map(entry => {
      const summary = entry.summary;
      const sameArtist = Boolean(summary.artist && artistKeys.has(summary.artist)) ||
        (summary.artists || []).some(a => artistKeys.has(a));
      const sameStyle = Boolean(styleLabel && summary.mvStyleLabel === styleLabel);
      if (!sameArtist && !sameStyle) return null;

      return {
        videoId: entry.videoId,
        title: summary.title || entry.title,
        artist: summary.artist || null,
        mvStyleLabel: summary.mvStyleLabel || null,
        year: summary.year || null,
        score: (sameArtist ? 4 : 0) + (sameStyle ? 3 : 0),
        reason: sameArtist && sameStyle ? 'same artist + same MV style'
          : sameArtist ? 'same artist' : 'same MV style'
      };
    })
    .filter(Boolean)
    .sort((a, b) => b.score - a.score
      || String(b.year || '').localeCompare(String(a.year || ''))
      || String(a.title || '').localeCompare(String(b.title || '')));

  return scored.slice(0, limit);
}

/** Related picks for a video id, newest first within the same score. */
export async function getRelated(root, videoId, opts = {}) {
  const manifest = await getManifest(root, opts);
  return rankRelated(manifest, videoId, opts.limit ?? 20);
}

/** Cached manifest for a root (same TTL style as the movies cache). */
export async function getManifest(root, opts = {}) {
  const cacheMs = opts.cacheMs ?? MANIFEST_CACHE_DURATION;
  const now = Date.now();
  const cached = manifestCache.get(root);

  if (!opts.force && cached && (now - cached.time) < cacheMs) {
    return cached.manifest;
  }

  const manifest = await buildManifest(root, opts);
  manifestCache.set(root, { manifest, time: now });
  return manifest;
}

/**
 * Full detail for one video: manifest entry plus the parsed .json snapshot.
 * @param {string} root
 * @param {string} videoId
 */
export async function getDetail(root, videoId) {
  const manifest = await getManifest(root);
  const entry = manifest.entries.find(e => e.videoId === videoId);
  if (!entry) return null;

  const detail = {
    videoId,
    folder: entry.folder,
    title: entry.title,
    tiles: entry.tiles,
    files: entry.files,
    summary: entry.summary || null,
    heatmap: [],
    mvStyle: null,
    lyrics: null
  };

  if (entry.files.json) {
    const raw = await readJsonSidecar(entry.files.json.path);
    if (!raw) {
      detail.error = 'Metadata snapshot could not be read';
      return detail;
    }
    detail.summary = await summarizeEntry(entry);
    detail.lyrics = raw.lyrics || null;
    detail.heatmap = Array.isArray(raw.heatmap) ? raw.heatmap : [];
    detail.mvStyle = raw.mv_style || null;
    detail.song = {
      songId: raw.song_id ?? null,
      title: raw.title,
      artist: raw.artist,
      writer: raw.writer,
      label: raw.label,
      releaseDate: raw.release_date,
      notes: raw.notes,
      updatedAt: raw.updated_at,
      generatedAt: raw.generated_at,
      artists: raw.artists || []
    };
    detail.youtubeVideo = raw.youtube_video || null;
  }

  return detail;
}
