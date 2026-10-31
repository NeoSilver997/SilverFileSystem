/**
 * Android compress-archive gate (docs/android-compress-backup-spec.md)
 *
 * The server is a **lookup gate + metadata store**, never a compression engine:
 *   - prove "the library already holds this exact original" (name first, then content hash)
 *   - return `safeToShrinkLocal` so the phone app may compress / archive its own copy
 *   - optionally record "this device already shrank this library file" (metadata only, no bytes)
 *   - optionally return classification labels for a small client-built thumbnail
 *
 * HARD RULE: this module has **zero** image encode / JPEG recompress paths.
 * All lossy compression happens on the Android device.
 */

import fs from 'fs';
import os from 'os';
import nodePath from 'path';

// ---------------------------------------------------------------------------
// Quality table + label mapping (labels align 1:1 with config/embed-categories.json)
// ---------------------------------------------------------------------------

export const QUALITY_BY_CLASS = Object.freeze({ person: 92, food: 80, docs: 60, other: 75 });

/** Archive sub-directory per qualityClass (§5.1). `video` = standalone clips, moved as-is. */
export const ARCHIVE_SUBDIR_BY_CLASS = Object.freeze({
  person: 'person',
  food: 'food',
  docs: 'receipt',
  other: 'other',
  video: 'video'
});

export const LABEL_TO_QUALITY_CLASS = Object.freeze({
  '人物單人': 'person',
  '人物合照': 'person',
  '食物': 'food',
  '收據餐牌資料': 'docs'
});

/**
 * Map labels -> single qualityClass. Dual tag takes the *more conservative*
 * quality (lower number = compress harder), i.e. min(q1, q2).
 * Example: 人物單人 + 食物 -> food (80).
 */
export function qualityClassFromLabels(labels = []) {
  const clean = (Array.isArray(labels) ? labels : [])
    .map((l) => String(l || '').trim())
    .filter(Boolean);
  if (!clean.length) {
    return { qualityClass: 'other', jpegQuality: QUALITY_BY_CLASS.other, labels: clean };
  }
  let best = null;
  for (const label of clean) {
    const qualityClass = LABEL_TO_QUALITY_CLASS[label] || 'other';
    const jpegQuality = QUALITY_BY_CLASS[qualityClass];
    if (!best || jpegQuality < best.jpegQuality) {
      best = { qualityClass, jpegQuality, matchedLabel: label };
    }
  }
  return {
    qualityClass: best.qualityClass,
    jpegQuality: best.jpegQuality,
    matchedLabel: best.matchedLabel,
    labels: clean
  };
}

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

function badRequest(message) {
  return Object.assign(new Error(message), { statusCode: 400 });
}

function normHash(value) {
  const s = typeof value === 'string' ? value.trim().toLowerCase() : '';
  return /^[0-9a-f]{16,64}$/.test(s) ? s : '';
}

function cleanText(value, max = 512) {
  const s = typeof value === 'string' ? value.trim() : '';
  return s ? s.slice(0, max) : null;
}

function cleanInt(value) {
  const n = Number(value);
  return Number.isFinite(n) && n >= 0 ? Math.floor(n) : null;
}

// ---------------------------------------------------------------------------
// Lookup: name first, then content hash (§3.2 — mandatory order)
// ---------------------------------------------------------------------------

const LOOKUP_SQL = `
  SELECT sf.id,
         sf.name,
         sf.size,
         sf.hash,
         sf.md5,
         sf.quick_hash,
         sf.mtime,
         CONCAT(ft.folder_id, '\\\\', sf.name) AS path
  FROM scanned_files sf
  LEFT JOIN folder_tree ft ON sf.folder_id_int = ft.id
  WHERE sf.name = ?
  LIMIT 21
`;

function mapCandidate(row) {
  return {
    fileId: row.id,
    name: row.name,
    path: row.path || null,
    size: cleanInt(row.size),
    md5: normHash(row.md5) || null,
    hash: normHash(row.hash) || null,
    quickHash: normHash(row.quick_hash) || null,
    mtime: row.mtime || null
  };
}

function pathHintMatches(candidatePath, pathHint) {
  if (!candidatePath || !pathHint) return false;
  const a = String(candidatePath).replace(/[\\/]+/g, '\\').toLowerCase();
  const b = String(pathHint).replace(/[\\/]+/g, '\\').toLowerCase();
  return a.startsWith(b.replace(/\\+$/, ''));
}

async function readServerLabels(db, fileId) {
  try {
    const rows = await db.listFileEmbeddingCategoriesByFileIds([fileId]);
    if (!rows || !rows.length) return [];
    const tags = db.parseEmbeddingCategoryTags(rows[0]);
    return (tags || []).map((t) => (t && t.label ? String(t.label) : '')).filter(Boolean);
  } catch (_) {
    return [];
  }
}

/**
 * Core gate. Never mutates anything — pure read + status decision.
 * @param {object} db DatabaseManager
 * @param {object} input { name, originalContentHash, originalQuickHash, originalSize, capturedAt, deviceId, pathHint }
 */
export async function lookupArchiveEntry(db, input = {}) {
  const name = cleanText(input.name, 512);
  if (!name) throw badRequest('name is required');

  const contentHash = normHash(input.originalContentHash);
  const quickHash = normHash(input.originalQuickHash);
  const deviceId = cleanText(input.deviceId, 191);

  // Delete-all-copy tombstone wins over the shrink gate: a marked hash means
  // "recycle the local copy", not "shrink it".
  if (contentHash) {
    const marks = await readDeleteMarks(db, [contentHash]);
    const mark = marks.map(mapDeleteRow).find((m) => m.state !== 'purged');
    if (mark) {
      return {
        status: 'delete_requested',
        matchType: 'delete_mark',
        contentHash,
        state: mark.state,
        fileId: mark.fileId,
        name: mark.name || name,
        size: mark.size,
        safeToShrinkLocal: false,
        alreadyLocalShrunk: false,
        hint: 'Marked for deletion: move the local copy into the recycle bin; permanent delete needs a user confirm'
      };
    }
  }

  const [rows] = await db.connection.execute(LOOKUP_SQL, [name]);
  const candidates = rows.map(mapCandidate);

  if (!candidates.length) {
    return {
      status: 'not_found',
      matchType: 'none',
      name,
      safeToShrinkLocal: false,
      alreadyLocalShrunk: false,
      hint: 'Upload original with your backup app first; this app will not shrink until backed up'
    };
  }

  const fullMatches = candidates.filter(
    (c) => contentHash && (c.md5 === contentHash || c.hash === contentHash)
  );
  const quickMatches = candidates.filter((c) => quickHash && c.quickHash === quickHash);

  const pick = (list) => {
    if (input.pathHint) {
      const hinted = list.find((c) => pathHintMatches(c.path, input.pathHint));
      if (hinted) return hinted;
    }
    return list[0];
  };

  const matched = async (candidate, matchType, hashStrength) => {
    const shrunk = await findShrinkEvent(db, {
      deviceId,
      fileId: candidate.fileId,
      originalContentHash: contentHash
    });
    if (shrunk) {
      return {
        status: 'already_local_shrunk',
        matchType,
        fileId: candidate.fileId,
        path: candidate.path,
        safeToShrinkLocal: false,
        alreadyLocalShrunk: true,
        shrunkAt: shrunk.shrunk_at || null,
        deviceId: shrunk.device_id || deviceId || null,
        originalDeleted: Number(shrunk.original_deleted) === 1,
        savedBytes:
          shrunk.original_size != null && shrunk.compressed_size != null
            ? Math.max(0, Number(shrunk.original_size) - Number(shrunk.compressed_size))
            : null
      };
    }
    const serverLabels = await readServerLabels(db, candidate.fileId);
    return {
      status: 'matched',
      matchType,
      hashStrength: hashStrength || 'full',
      fileId: candidate.fileId,
      path: candidate.path,
      name: candidate.name,
      size: candidate.size,
      safeToShrinkLocal: true,
      alreadyLocalShrunk: false,
      serverLabels,
      // Server has no motion flag in DB; the device detects motion itself.
      hasMotionOnDisk: null,
      duplicateFileIds:
        fullMatches.length > 1
          ? fullMatches.filter((c) => c.fileId !== candidate.fileId).map((c) => c.fileId)
          : undefined
    };
  };

  // 1) full content hash match wins
  if (fullMatches.length) return matched(pick(fullMatches), 'name_then_hash', 'full');

  // 2) quick-hash match: content match but weaker (§9 open question 17)
  if (quickMatches.length) return matched(pick(quickMatches), 'name_then_quick_hash', 'quick');

  // 3) client sent a hash, DB has hashes, none agree -> hard mismatch
  const hashed = candidates.filter((c) => c.md5 || c.hash);
  if (contentHash && hashed.length) {
    return {
      status: 'name_match_hash_mismatch',
      matchType: 'name_only',
      name,
      safeToShrinkLocal: false,
      alreadyLocalShrunk: false,
      candidates: hashed.map((c) => ({
        fileId: c.fileId,
        path: c.path,
        size: c.size,
        md5: c.md5 || c.hash || null
      }))
    };
  }

  // 4) client sent quick hash only, DB has quick hashes, none agree -> mismatch
  const quickStored = candidates.filter((c) => c.quickHash);
  if (quickHash && quickStored.length) {
    return {
      status: 'name_match_hash_mismatch',
      matchType: 'name_only',
      name,
      safeToShrinkLocal: false,
      alreadyLocalShrunk: false,
      candidates: quickStored.map((c) => ({
        fileId: c.fileId,
        path: c.path,
        size: c.size,
        quickHash: c.quickHash
      }))
    };
  }

  // 5) several same-name rows, nothing to disambiguate on content
  if (candidates.length > 1) {
    return {
      status: 'needs_disambiguation',
      matchType: 'name_only',
      name,
      safeToShrinkLocal: false,
      alreadyLocalShrunk: false,
      candidates: candidates.map((c) => ({
        fileId: c.fileId,
        path: c.path,
        size: c.size,
        quickHash: c.quickHash || null
      }))
    };
  }

  // 6) name hit but no comparable hash (client omitted it, or library has none)
  return {
    status: 'needs_hash_verify',
    matchType: 'name_only',
    fileId: candidates[0].fileId,
    path: candidates[0].path,
    name,
    size: candidates[0].size,
    safeToShrinkLocal: false,
    alreadyLocalShrunk: false,
    hint: 'Hash could not be verified; replace_local stays disabled until originalContentHash matches'
  };
}

// ---------------------------------------------------------------------------
// mark-local-shrunk: metadata only, idempotent
// ---------------------------------------------------------------------------

export async function findShrinkEvent(db, { deviceId, fileId, originalContentHash } = {}) {
  const hash = normHash(originalContentHash);
  const identity = [];
  const params = [];
  if (fileId != null) {
    identity.push('source_file_id = ?');
    params.push(fileId);
  }
  if (hash) {
    identity.push('original_content_hash = ?');
    params.push(hash);
  }

  // Multi-device rule (spec Phase 3): when the caller identifies the device, the
  // shrink event must belong to THAT device — another phone shrinking its copy
  // must not mark this device's file as already_local_shrunk. Without deviceId
  // the legacy OR-match stays for callers that only know the file/hash.
  let where;
  if (deviceId) {
    where = 'device_id = ?';
    params.unshift(deviceId);
    if (identity.length) where += ' AND (' + identity.join(' OR ') + ')';
  } else if (identity.length) {
    where = identity.join(' OR ');
  } else {
    return null;
  }

  const [rows] = await db.connection.execute(
    `SELECT * FROM mobile_local_shrink_events
     WHERE ${where}
     ORDER BY shrunk_at DESC
     LIMIT 1`,
    params
  );
  return rows[0] || null;
}

export async function markLocalShrunk(db, payload = {}, { track = true } = {}) {
  const deviceId = cleanText(payload.deviceId, 191);
  if (!deviceId) throw badRequest('deviceId is required');

  const fileId = cleanInt(payload.sourceFileId);
  const originalContentHash = normHash(payload.originalContentHash);
  const name = cleanText(payload.name, 512);
  if (fileId == null && !originalContentHash && !name) {
    throw badRequest('sourceFileId, originalContentHash or name is required');
  }

  const idempotencyKey = cleanText(payload.idempotencyKey, 255) ||
    `local-shrunk:${originalContentHash || name}:${deviceId}`;

  if (!track) {
    return { ok: true, tracked: false, deduped: false };
  }

  const compressedContentHash = normHash(payload.compressedContentHash) || null;
  const motionVideoContentHash = normHash(payload.motionVideoContentHash) || null;
  const motionPairId = normHash(payload.motionPairId) || originalContentHash || null;
  const qualityClass = cleanText(payload.qualityClass, 16);
  const jpegQuality = cleanInt(payload.jpegQuality);
  const localMode = cleanText(payload.localMode, 32);
  const archiveRelativePath = cleanText(payload.archiveRelativePath, 512);
  const motionPolicy = cleanText(payload.motionPolicy, 16);
  const mediaKind = cleanText(payload.mediaKind, 16);
  // move-then-compress flow: 1 = the uncompressed original file is gone from the device
  const originalDeleted = payload.originalDeleted === true || payload.originalDeleted === 1 ? 1 : 0;

  // ON DUPLICATE KEY on idempotency_key -> affectedRows 0 means already recorded
  const [result] = await db.connection.execute(
    `INSERT INTO mobile_local_shrink_events
       (device_id, source_file_id, media_kind, name,
        original_content_hash, compressed_content_hash, motion_video_content_hash, motion_pair_id,
        original_size, compressed_size, quality_class, jpeg_quality,
        local_mode, archive_relative_path, motion_policy, original_deleted, idempotency_key)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
     ON DUPLICATE KEY UPDATE id = id`,
    [
      deviceId,
      fileId,
      mediaKind,
      name,
      originalContentHash || null,
      compressedContentHash,
      motionVideoContentHash,
      motionPairId,
      cleanInt(payload.originalSize),
      cleanInt(payload.compressedSize),
      qualityClass,
      jpegQuality,
      localMode,
      archiveRelativePath,
      motionPolicy,
      originalDeleted,
      idempotencyKey
    ]
  );

  return { ok: true, tracked: true, deduped: result.affectedRows === 0, idempotencyKey };
}

/** GET /api/archive/pair/:motionPairId — cross-device shrink state for a person split pair. */
export async function findPairEvents(db, motionPairId) {
  const pairId = normHash(motionPairId);
  if (!pairId) throw badRequest('motionPairId must be a 32-char hex hash');
  const [rows] = await db.connection.execute(
    `SELECT device_id, source_file_id, media_kind, name,
            original_content_hash, compressed_content_hash,
            motion_video_content_hash, motion_pair_id,
            original_size, compressed_size, quality_class, jpeg_quality,
            local_mode, archive_relative_path, motion_policy, original_deleted, shrunk_at
     FROM mobile_local_shrink_events
     WHERE motion_pair_id = ? OR original_content_hash = ?
     ORDER BY shrunk_at DESC
     LIMIT 50`,
    [pairId, pairId]
  );
  return { motionPairId: pairId, count: rows.length, events: rows };
}

// ---------------------------------------------------------------------------
// Delete-all-copy tombstones + device recycle bin
//   mark hash -> device moves its copy to the recycle bin -> user confirms
//   -> purge (永久删除 / 清空回收). Library originals are NEVER deleted here.
// ---------------------------------------------------------------------------

export const DELETE_BIN_STATES = Object.freeze(['marked', 'recycled', 'purged']);

const BIN_COLUMNS = `content_hash, state, quick_hash, file_id, name, size, source, note,
                    requested_at, recycled_at, purged_at`;

function mapDeleteRow(row) {
  return {
    contentHash: normHash(row.content_hash) || row.content_hash,
    state: row.state || 'marked',
    quickHash: normHash(row.quick_hash) || null,
    fileId: cleanInt(row.file_id),
    name: cleanText(row.name, 512),
    size: cleanInt(row.size),
    source: row.source || null,
    note: cleanText(row.note, 255),
    requestedAt: row.requested_at || null,
    recycledAt: row.recycled_at || null,
    purgedAt: row.purged_at || null
  };
}

/** Active tombstones for a set of content hashes (<=100). */
async function readDeleteMarks(db, hashes) {
  const clean = (Array.isArray(hashes) ? hashes : []).map(normHash).filter(Boolean);
  if (!clean.length) return [];
  if (clean.length > 100) throw badRequest('batch is limited to 100 hashes');
  const [rows] = await db.connection.execute(
    `SELECT ${BIN_COLUMNS}
     FROM hash_delete_requests
     WHERE content_hash IN (${clean.map(() => '?').join(', ')})
     LIMIT 200`,
    clean
  );
  return rows;
}

/** Mark one content hash for deletion. Idempotent upsert, metadata only. */
export async function markHashForDelete(db, payload = {}) {
  const contentHash = normHash(payload.contentHash);
  if (!contentHash) throw badRequest('contentHash is required (md5 hex)');

  const [result] = await db.connection.execute(
    `INSERT INTO hash_delete_requests
       (content_hash, quick_hash, file_id, name, size, source, note, state)
     VALUES (?, ?, ?, ?, ?, ?, ?, 'marked')
     ON DUPLICATE KEY UPDATE
       quick_hash = COALESCE(VALUES(quick_hash), quick_hash),
       file_id = COALESCE(VALUES(file_id), file_id),
       name = COALESCE(VALUES(name), name),
       size = COALESCE(VALUES(size), size),
       source = VALUES(source),
       note = COALESCE(VALUES(note), note)`,
    [
      contentHash,
      normHash(payload.quickHash) || null,
      cleanInt(payload.fileId),
      cleanText(payload.name, 512),
      cleanInt(payload.size),
      cleanText(payload.source, 16) || 'web',
      cleanText(payload.note, 255)
    ]
  );
  return { ok: true, contentHash, state: 'marked', created: Number(result.affectedRows) === 1 };
}

/** Mark up to 100 hashes at once (web "delete all copies" selection). */
export async function markHashesForDelete(db, payload = {}) {
  const items = Array.isArray(payload.items) ? payload.items : null;
  if (!items || !items.length) throw badRequest('items[] is required');
  if (items.length > 100) throw badRequest('batch is limited to 100 items');

  const results = [];
  for (const item of items) {
    try {
      results.push(await markHashForDelete(db, item));
    } catch (err) {
      results.push({ ok: false, contentHash: normHash(item.contentHash) || null, error: err.message });
    }
  }
  return { count: results.length, marked: results.filter((r) => r.created).length, results };
}

/** Batch check used by the device: which of these hashes are marked? */
export async function deleteMarksForHashes(db, payload = {}) {
  const hashes = (Array.isArray(payload.hashes) ? payload.hashes : []).map(normHash).filter(Boolean);
  if (!hashes.length) throw badRequest('hashes[] is required');

  const rows = await readDeleteMarks(db, hashes);
  const marked = {};
  for (const row of rows) {
    const mapped = mapDeleteRow(row);
    if (mapped.state !== 'purged') marked[mapped.contentHash] = mapped;
  }
  return { count: hashes.length, markedCount: Object.keys(marked).length, marked };
}

/** Review surface for the web delete-bin page. */
export async function listDeleteBin(db, payload = {}) {
  const limit = Math.min(cleanInt(payload.limit) || 200, 500);
  const state = cleanText(payload.state, 16);

  const [rows] = await db.connection.execute(
    `SELECT ${BIN_COLUMNS}
     FROM hash_delete_requests
     ${state ? 'WHERE state = ?' : ''}
     ORDER BY requested_at DESC
     LIMIT ?`,
    state ? [state, limit] : [limit]
  );

  const items = rows.map(mapDeleteRow);
  const counts = {};
  for (const s of DELETE_BIN_STATES) counts[s] = items.filter((i) => i.state === s).length;
  return {
    count: items.length,
    counts,
    totalSize: items.reduce((sum, i) => sum + (i.size || 0), 0),
    items
  };
}

/** Device moved its copy into the recycle bin: ledger row + tombstone state bump. */
export async function markLocalRecycled(db, payload = {}, { track = true } = {}) {
  const deviceId = cleanText(payload.deviceId, 191);
  if (!deviceId) throw badRequest('deviceId is required');

  const contentHash = normHash(payload.contentHash);
  const name = cleanText(payload.name, 512);
  if (!contentHash && !name) throw badRequest('contentHash or name is required');

  if (!track) return { ok: true, tracked: false, deduped: false };

  const idempotencyKey = cleanText(payload.idempotencyKey, 255) || `recycle:${contentHash || name}:${deviceId}`;
  const [result] = await db.connection.execute(
    `INSERT INTO mobile_recycle_events
       (device_id, content_hash, quick_hash, file_id, name, media_kind, size,
        recycle_relative_path, idempotency_key)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
     ON DUPLICATE KEY UPDATE id = id`,
    [
      deviceId,
      contentHash || null,
      normHash(payload.quickHash) || null,
      cleanInt(payload.fileId),
      name,
      cleanText(payload.mediaKind, 16),
      cleanInt(payload.size),
      cleanText(payload.recycleRelativePath, 512),
      idempotencyKey
    ]
  );

  if (contentHash) {
    await db.connection.execute(
      `UPDATE hash_delete_requests
       SET state = 'recycled', recycled_at = NOW()
       WHERE content_hash = ? AND state = 'marked'`,
      [contentHash]
    );
  }
  return { ok: true, tracked: true, deduped: result.affectedRows === 0, idempotencyKey };
}

/** Permanent delete after the user confirms (per-hash or empty the whole bin). */
export async function purgeDeleteBin(db, payload = {}) {
  if (!(payload.confirm === true || payload.confirm === 1)) {
    throw badRequest('confirm=true is required: the user must accept the permanent delete first');
  }
  const all = payload.all === true || payload.all === 1;
  const hashes = (Array.isArray(payload.hashes) ? payload.hashes : []).map(normHash).filter(Boolean);
  if (!all && !hashes.length) throw badRequest('hashes[] or all=true is required');
  if (hashes.length > 100) throw badRequest('batch is limited to 100 hashes');

  const targets = all
    ? (await listDeleteBin(db, { limit: 500 })).items
    : (await readDeleteMarks(db, hashes)).map(mapDeleteRow);
  const active = targets.filter((t) => t.state !== 'purged');

  const deviceId = cleanText(payload.deviceId, 191);
  let purgedMarks = 0;
  let purgedEvents = 0;
  for (const row of active) {
    const [markRes] = await db.connection.execute(
      `UPDATE hash_delete_requests SET state = 'purged', purged_at = NOW() WHERE content_hash = ?`,
      [row.contentHash]
    );
    purgedMarks += Number(markRes.affectedRows) || 0;

    let deviceWhere = 'content_hash = ?';
    const eventParams = [row.contentHash];
    if (deviceId) {
      deviceWhere += ' AND device_id = ?';
      eventParams.push(deviceId);
    }
    const [eventRes] = await db.connection.execute(
      `UPDATE mobile_recycle_events SET purged = 1 WHERE ${deviceWhere} AND (purged IS NULL OR purged = 0)`,
      eventParams
    );
    purgedEvents += Number(eventRes.affectedRows) || 0;
  }

  return {
    ok: true,
    scope: all ? 'all' : 'hashes',
    purgedMarks,
    purgedEvents,
    libraryFilesDeleted: 0,
    note: 'Library originals are never deleted; only device recycle copies are purged'
  };
}

// ---------------------------------------------------------------------------
// classify-preview: small client thumbnail -> labels. Never persists, never recompresses.
// ---------------------------------------------------------------------------

export async function classifyPreview(db, input = {}, { embedConfig, minScore } = {}) {
  const fileId = cleanInt(input.sourceFileId);
  if (fileId != null) {
    const labels = await readServerLabels(db, fileId);
    return {
      status: 'ok',
      source: 'db',
      sourceFileId: fileId,
      labels,
      ...qualityClassFromLabels(labels)
    };
  }

  const b64 = typeof input.thumbnailBase64 === 'string' ? input.thumbnailBase64 : '';
  if (!b64) throw badRequest('thumbnailBase64 or sourceFileId is required');

  const { EmbedClassifier } = await import('./embed-classifier.js');
  const classifier = new EmbedClassifier({
    embedConfig,
    minScore: Number.isFinite(Number(minScore)) ? Number(minScore) : undefined
  });

  const conn = await classifier.client.checkConnection();
  if (!conn.ok) {
    throw Object.assign(new Error(conn.error || 'Embedding server unavailable'), { statusCode: 503 });
  }

  const dir = nodePath.join(os.tmpdir(), 'silverfs-classify-preview');
  await fs.promises.mkdir(dir, { recursive: true });
  const tmpFile = nodePath.join(dir, `preview-${Date.now()}-${Math.random().toString(36).slice(2, 8)}.jpg`);
  await fs.promises.writeFile(tmpFile, Buffer.from(b64, 'base64'));

  try {
    const prototypes = await classifier.ensurePrototypes(db, { forceRefresh: false });
    const { embedding } = await classifier.client.embedImage(tmpFile);
    const result = classifier.classify(embedding, prototypes);
    const labels = (result.tags || []).map((t) => t.label).filter(Boolean);
    return {
      status: 'ok',
      source: 'embed',
      labels,
      scores: (result.tags || []).map((t) => ({ label: t.label, score: Number(t.score) })),
      ...qualityClassFromLabels(labels)
    };
  } finally {
    await fs.promises.unlink(tmpFile).catch(() => {});
  }
}

// ---------------------------------------------------------------------------
// Route registration (called from server.js)
// ---------------------------------------------------------------------------

export function registerAndroidArchiveRoutes(app, ctx) {
  const { getDb, requireAuth, requirePhotoPermission, embedConfig, config } = ctx;
  const trackLocalShrunk = config?.archive?.android?.trackLocalShrunk !== false;

  const send = (res, err) => {
    console.error('android-archive error:', err.message);
    res.status(err.statusCode || 500).json({ error: err.message });
  };

  app.post('/api/archive/lookup', requireAuth, requirePhotoPermission, async (req, res) => {
    try {
      const body = req.body || {};
      res.json(await lookupArchiveEntry(getDb(), body));
    } catch (err) {
      send(res, err);
    }
  });

  app.post('/api/archive/lookup/batch', requireAuth, requirePhotoPermission, async (req, res) => {
    try {
      const items = Array.isArray(req.body?.items) ? req.body.items : null;
      if (!items || !items.length) throw badRequest('items[] is required');
      if (items.length > 100) throw badRequest('batch is limited to 100 items');
      const db = getDb();
      const results = [];
      for (const item of items) {
        try {
          results.push({ name: cleanText(item.name, 512), ...(await lookupArchiveEntry(db, item)) });
        } catch (err) {
          results.push({
            name: cleanText(item.name, 512),
            status: 'error',
            safeToShrinkLocal: false,
            error: err.message
          });
        }
      }
      res.json({ count: results.length, results });
    } catch (err) {
      send(res, err);
    }
  });

  app.post('/api/archive/mark-local-shrunk', requireAuth, requirePhotoPermission, async (req, res) => {
    try {
      res.json(await markLocalShrunk(getDb(), req.body || {}, { track: trackLocalShrunk }));
    } catch (err) {
      send(res, err);
    }
  });

  app.post('/api/archive/classify-preview', requireAuth, requirePhotoPermission, async (req, res) => {
    try {
      res.json(await classifyPreview(getDb(), req.body || {}, {
        embedConfig,
        minScore: req.body?.minScore
      }));
    } catch (err) {
      send(res, err);
    }
  });

  app.get('/api/archive/pair/:motionPairId', requireAuth, requirePhotoPermission, async (req, res) => {
    try {
      res.json(await findPairEvents(getDb(), req.params.motionPairId));
    } catch (err) {
      send(res, err);
    }
  });

  // ---- delete-all-copy: mark hash -> device recycles -> confirm -> purge ----

  app.post('/api/archive/delete-mark', requireAuth, requirePhotoPermission, async (req, res) => {
    try {
      res.json(await markHashForDelete(getDb(), req.body || {}));
    } catch (err) {
      send(res, err);
    }
  });

  app.post('/api/archive/delete-mark/batch', requireAuth, requirePhotoPermission, async (req, res) => {
    try {
      res.json(await markHashesForDelete(getDb(), req.body || {}));
    } catch (err) {
      send(res, err);
    }
  });

  app.post('/api/archive/delete-marks/check', requireAuth, requirePhotoPermission, async (req, res) => {
    try {
      res.json(await deleteMarksForHashes(getDb(), req.body || {}));
    } catch (err) {
      send(res, err);
    }
  });

  app.get('/api/archive/delete-bin', requireAuth, requirePhotoPermission, async (req, res) => {
    try {
      res.json(await listDeleteBin(getDb(), { state: req.query?.state, limit: req.query?.limit }));
    } catch (err) {
      send(res, err);
    }
  });

  app.post('/api/archive/mark-local-recycled', requireAuth, requirePhotoPermission, async (req, res) => {
    try {
      res.json(await markLocalRecycled(getDb(), req.body || {}, { track: trackLocalShrunk }));
    } catch (err) {
      send(res, err);
    }
  });

  app.post('/api/archive/delete-bin/purge', requireAuth, requirePhotoPermission, async (req, res) => {
    try {
      res.json(await purgeDeleteBin(getDb(), req.body || {}));
    } catch (err) {
      send(res, err);
    }
  });
}

export default registerAndroidArchiveRoutes;
