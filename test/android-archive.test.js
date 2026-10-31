import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'fs';
import path from 'path';

import {
  lookupArchiveEntry,
  markLocalShrunk,
  findShrinkEvent,
  findPairEvents,
  markHashForDelete,
  markHashesForDelete,
  deleteMarksForHashes,
  listDeleteBin,
  markLocalRecycled,
  purgeDeleteBin,
  qualityClassFromLabels,
  QUALITY_BY_CLASS,
  ARCHIVE_SUBDIR_BY_CLASS
} from '../lib/android-archive.js';

/**
 * Fake DatabaseManager: enough surface for the archive gate (no MySQL needed).
 * Rows are matched by the same columns the real SQL uses.
 */
function makeDb({ files = [], events = [], bins = [], recycle = [] } = {}) {
  const state = { files, events: [...events], bins: [...bins], recycle: [...recycle] };

  return {
    state,
    connection: {
      async execute(sql, params = []) {
        if (sql.includes('FROM scanned_files')) {
          const name = params[0];
          return [state.files.filter((f) => f.name === name)];
        }

        if (sql.includes('FROM mobile_local_shrink_events')) {
          // Understands both WHERE shapes:
          //  legacy:  a OR b
          //  per-device: device_id = ? AND (a OR b)
          const where = (sql.split('WHERE')[1] || '').trim();
          let paramIdx = 0;
          const colOf = (clause) => clause.includes('device_id')
            ? 'device_id'
            : clause.includes('source_file_id')
              ? 'source_file_id'
              : clause.includes('motion_pair_id')
                ? 'motion_pair_id'
                : 'original_content_hash';
          const andGroups = where.split(/\s+AND\s+/i).map((andChunk) =>
            andChunk.replace(/[()]/g, '').split(/\s+OR\s+/i).map((clause) => ({
              col: colOf(clause),
              value: params[paramIdx++]
            }))
          );
          const matched = state.events.filter((e) =>
            andGroups.every((orGroup) =>
              orGroup.some((c) => String(e[c.col] ?? '') === String(c.value ?? ''))
            )
          );
          return [matched.slice(0, Number(sql.match(/LIMIT (\d+)/)?.[1] ?? 1))];
        }

        if (sql.includes('INSERT INTO mobile_local_shrink_events')) {
          const key = params[params.length - 1];
          const existing = state.events.find((e) => e.idempotency_key === key);
          if (existing) return [{ affectedRows: 0 }];
          state.events.push({
            device_id: params[0],
            source_file_id: params[1],
            media_kind: params[2],
            name: params[3],
            original_content_hash: params[4],
            compressed_content_hash: params[5],
            motion_video_content_hash: params[6],
            motion_pair_id: params[7],
            original_size: params[8],
            compressed_size: params[9],
            quality_class: params[10],
            jpeg_quality: params[11],
            local_mode: params[12],
            archive_relative_path: params[13],
            motion_policy: params[14],
            original_deleted: params[15],
            idempotency_key: key,
            shrunk_at: new Date().toISOString()
          });
          return [{ affectedRows: 1 }];
        }

        // ---- hash_delete_requests (delete-all-copy tombstones) -------------
        if (sql.includes('INSERT INTO hash_delete_requests')) {
          const existing = state.bins.find((b) => b.content_hash === params[0]);
          if (existing) {
            existing.quick_hash = params[1] ?? existing.quick_hash;
            existing.file_id = params[2] ?? existing.file_id;
            existing.name = params[3] ?? existing.name;
            existing.size = params[4] ?? existing.size;
            existing.source = params[5];
            existing.note = params[6] ?? existing.note;
            return [{ affectedRows: 0 }];
          }
          state.bins.push({
            content_hash: params[0],
            quick_hash: params[1],
            file_id: params[2],
            name: params[3],
            size: params[4],
            source: params[5],
            note: params[6],
            state: 'marked',
            requested_at: new Date().toISOString()
          });
          return [{ affectedRows: 1 }];
        }

        if (sql.includes('FROM hash_delete_requests') && sql.includes('IN (')) {
          return [state.bins.filter((b) => params.includes(b.content_hash))];
        }

        if (sql.includes('FROM hash_delete_requests') && sql.includes('ORDER BY')) {
          const stateVal = params.length === 2 ? params[0] : null;
          const limit = params.length === 2 ? params[1] : params[0];
          return [state.bins.filter((b) => !stateVal || b.state === stateVal).slice(0, limit)];
        }

        if (/UPDATE\s+hash_delete_requests\s+SET\s+state\s*=\s*'recycled'/.test(sql)) {
          let bumped = 0;
          for (const b of state.bins) {
            if (b.content_hash === params[0] && b.state === 'marked') {
              b.state = 'recycled';
              b.recycled_at = new Date().toISOString();
              bumped += 1;
            }
          }
          return [{ affectedRows: bumped }];
        }

        if (sql.includes("UPDATE hash_delete_requests SET state = 'purged'")) {
          let purged = 0;
          for (const b of state.bins) {
            if (b.content_hash === params[0] && b.state !== 'purged') {
              b.state = 'purged';
              b.purged_at = new Date().toISOString();
              purged += 1;
            }
          }
          return [{ affectedRows: purged }];
        }

        // ---- mobile_recycle_events (device recycle bin ledger) --------------
        if (sql.includes('INSERT INTO mobile_recycle_events')) {
          const key = params[8];
          const existing = state.recycle.find((e) => e.idempotency_key === key);
          if (existing) return [{ affectedRows: 0 }];
          state.recycle.push({
            device_id: params[0],
            content_hash: params[1],
            quick_hash: params[2],
            file_id: params[3],
            name: params[4],
            media_kind: params[5],
            size: params[6],
            recycle_relative_path: params[7],
            idempotency_key: key
          });
          return [{ affectedRows: 1 }];
        }

        if (sql.includes('UPDATE mobile_recycle_events SET purged')) {
          let purged = 0;
          for (const e of state.recycle) {
            const hashHit = e.content_hash === params[0];
            const deviceHit = params.length === 1 || e.device_id === params[1];
            const notYet = e.purged === null || e.purged === undefined || e.purged === 0;
            if (hashHit && deviceHit && notYet) {
              e.purged = 1;
              purged += 1;
            }
          }
          return [{ affectedRows: purged }];
        }

        return [[]];
      }
    },
    listFileEmbeddingCategoriesByFileIds(ids) {
      const id = ids[0];
      const row = state.files.find((f) => f.id === id);
      if (!row || !row.category) return [];
      return [{ category: row.category, category2: row.category2 || null }];
    },
    parseEmbeddingCategoryTags(row) {
      const out = [];
      if (row.category) out.push({ label: row.category, score: 0.7 });
      if (row.category2) out.push({ label: row.category2, score: 0.6 });
      return out;
    }
  };
}

const MD5_A = 'a1b2c3d4e5f6789012345678abcdef01';
const MD5_B = 'deadbeefdeadbeefdeadbeefdeadbeef0000';

test('lookup: name miss -> not_found, gate stays closed', async () => {
  const db = makeDb({ files: [] });
  const r = await lookupArchiveEntry(db, { name: 'IMG_9999.jpg', originalContentHash: MD5_A });
  assert.equal(r.status, 'not_found');
  assert.equal(r.safeToShrinkLocal, false);
  assert.match(r.hint, /backup app/i);
});

test('lookup: name hit + content hash hit -> matched, safeToShrinkLocal true', async () => {
  const db = makeDb({
    files: [{ id: 123, name: 'IMG_1.jpg', size: 4821934, md5: MD5_A, path: 'H:\\x\\IMG_1.jpg' }]
  });
  const r = await lookupArchiveEntry(db, { name: 'IMG_1.jpg', originalContentHash: MD5_A });
  assert.equal(r.status, 'matched');
  assert.equal(r.matchType, 'name_then_hash');
  assert.equal(r.fileId, 123);
  assert.equal(r.safeToShrinkLocal, true);
});

test('lookup: same name, different content -> name_match_hash_mismatch', async () => {
  const db = makeDb({ files: [{ id: 5, name: 'IMG_1.jpg', size: 1, md5: MD5_B }] });
  const r = await lookupArchiveEntry(db, { name: 'IMG_1.jpg', originalContentHash: MD5_A });
  assert.equal(r.status, 'name_match_hash_mismatch');
  assert.equal(r.safeToShrinkLocal, false);
  assert.equal(r.candidates[0].md5, MD5_B);
});

test('lookup: library row without hash -> needs_hash_verify, replace_local stays off', async () => {
  const db = makeDb({ files: [{ id: 7, name: 'IMG_1.jpg', size: 10 }] });
  const r = await lookupArchiveEntry(db, { name: 'IMG_1.jpg', originalContentHash: MD5_A });
  assert.equal(r.status, 'needs_hash_verify');
  assert.equal(r.safeToShrinkLocal, false);
});

test('lookup: several same-name rows, no hash -> needs_disambiguation with candidates', async () => {
  const db = makeDb({
    files: [
      { id: 1, name: 'IMG_1.jpg', size: 1, path: 'H:\\a\\IMG_1.jpg' },
      { id: 2, name: 'IMG_1.jpg', size: 2, path: 'P:\\b\\IMG_1.jpg' }
    ]
  });
  const r = await lookupArchiveEntry(db, { name: 'IMG_1.jpg' });
  assert.equal(r.status, 'needs_disambiguation');
  assert.equal(r.candidates.length, 2);
  assert.equal(r.safeToShrinkLocal, false);
});

test('lookup: pathHint picks the right duplicate when hashes agree', async () => {
  const db = makeDb({
    files: [
      { id: 1, name: 'IMG_1.jpg', md5: MD5_A, path: 'H:\\2026\\10\\IMG_1.jpg' },
      { id: 2, name: 'IMG_1.jpg', md5: MD5_A, path: 'P:\\2026\\10\\IMG_1.jpg' }
    ]
  });
  const r = await lookupArchiveEntry(db, {
    name: 'IMG_1.jpg',
    originalContentHash: MD5_A,
    pathHint: 'P:\\2026\\10\\'
  });
  assert.equal(r.status, 'matched');
  assert.equal(r.fileId, 2);
});

test('lookup: quick-hash-only hit is flagged as weak hash match', async () => {
  const db = makeDb({ files: [{ id: 9, name: 'IMG_1.jpg', quick_hash: MD5_B }] });
  const r = await lookupArchiveEntry(db, { name: 'IMG_1.jpg', originalQuickHash: MD5_B });
  assert.equal(r.status, 'matched');
  assert.equal(r.matchType, 'name_then_quick_hash');
  assert.equal(r.hashStrength, 'quick');
});

test('lookup: server labels ride along on a matched row', async () => {
  const db = makeDb({
    files: [{ id: 11, name: 'IMG_1.jpg', md5: MD5_A, category: '人物單人', category2: '食物' }]
  });
  const r = await lookupArchiveEntry(db, { name: 'IMG_1.jpg', originalContentHash: MD5_A });
  assert.deepEqual(r.serverLabels, ['人物單人', '食物']);
});

test('lookup: after mark-local-shrunk the same device gets already_local_shrunk', async () => {
  const db = makeDb({ files: [{ id: 21, name: 'IMG_1.jpg', md5: MD5_A }] });
  const first = await lookupArchiveEntry(db, { name: 'IMG_1.jpg', originalContentHash: MD5_A, deviceId: 'phone-a' });
  assert.equal(first.status, 'matched');

  const marked = await markLocalShrunk(db, {
    sourceFileId: 21,
    originalContentHash: MD5_A,
    deviceId: 'phone-a',
    compressedSize: 410000,
    originalSize: 4821934
  });
  assert.equal(marked.ok, true);
  assert.equal(marked.deduped, false);

  const second = await lookupArchiveEntry(db, { name: 'IMG_1.jpg', originalContentHash: MD5_A, deviceId: 'phone-a' });
  assert.equal(second.status, 'already_local_shrunk');
  assert.equal(second.safeToShrinkLocal, false);
  assert.equal(second.alreadyLocalShrunk, true);
  assert.equal(second.savedBytes, 4821934 - 410000);

  const shown = await findShrinkEvent(db, { deviceId: 'phone-a', fileId: 21, originalContentHash: MD5_A });
  assert.ok(shown);
  assert.equal(shown.device_id, 'phone-a');
});

test('lookup: another phone shrinking its copy does NOT block this device (Phase 3 multi-device)', async () => {
  const db = makeDb({ files: [{ id: 31, name: 'IMG_1.jpg', md5: MD5_A }] });
  await markLocalShrunk(db, {
    sourceFileId: 31,
    originalContentHash: MD5_A,
    deviceId: 'phone-a'
  });
  // phone-b has its own untouched original: gate must stay open for it
  const other = await lookupArchiveEntry(db, { name: 'IMG_1.jpg', originalContentHash: MD5_A, deviceId: 'phone-b' });
  assert.equal(other.status, 'matched');
  assert.equal(other.safeToShrinkLocal, true);
  // phone-a already shrank its copy: still already_local_shrunk, with device shown
  const same = await lookupArchiveEntry(db, { name: 'IMG_1.jpg', originalContentHash: MD5_A, deviceId: 'phone-a' });
  assert.equal(same.status, 'already_local_shrunk');
  assert.equal(same.deviceId, 'phone-a');
  // two devices shrinking the same file -> two independent events
  await markLocalShrunk(db, { sourceFileId: 31, originalContentHash: MD5_A, deviceId: 'phone-b' });
  assert.equal(db.state.events.length, 2);
});

test('move-then-compress: original_deleted recorded and surfaced on already_local_shrunk', async () => {
  const db = makeDb({ files: [{ id: 41, name: 'IMG_1.jpg', md5: MD5_A }] });
  await markLocalShrunk(db, {
    deviceId: 'phone-a',
    sourceFileId: 41,
    originalContentHash: MD5_A,
    localMode: 'move_then_compress',
    originalDeleted: true
  });
  const r = await lookupArchiveEntry(db, { name: 'IMG_1.jpg', originalContentHash: MD5_A, deviceId: 'phone-a' });
  assert.equal(r.status, 'already_local_shrunk');
  assert.equal(r.originalDeleted, true);
  // a shrink recorded without the flag stays false
  await markLocalShrunk(db, { deviceId: 'phone-b', sourceFileId: 41, originalContentHash: MD5_A });
  const b = await lookupArchiveEntry(db, { name: 'IMG_1.jpg', originalContentHash: MD5_A, deviceId: 'phone-b' });
  assert.equal(b.status, 'already_local_shrunk');
  assert.equal(b.originalDeleted, false);
});

test('mark-local-shrunk is idempotent on the same key', async () => {
  const db = makeDb();
  const payload = {
    deviceId: 'phone-a',
    sourceFileId: 1,
    originalContentHash: MD5_A,
    idempotencyKey: `local-shrunk:${MD5_A}:phone-a`
  };
  const a = await markLocalShrunk(db, payload);
  const b = await markLocalShrunk(db, payload);
  assert.equal(a.deduped, false);
  assert.equal(b.deduped, true);
  assert.equal(db.state.events.length, 1);
});

test('mark-local-shrunk: track=false records nothing (config off)', async () => {
  const db = makeDb();
  const r = await markLocalShrunk(db, { deviceId: 'phone-a', sourceFileId: 1 }, { track: false });
  assert.deepEqual(r, { ok: true, tracked: false, deduped: false });
  assert.equal(db.state.events.length, 0);
});

test('mark-local-shrunk: missing deviceId -> 400', async () => {
  const db = makeDb();
  await assert.rejects(markLocalShrunk(db, { sourceFileId: 1 }), { statusCode: 400 });
});

test('pair lookup returns shrink events linked by motionPairId', async () => {
  const db = makeDb();
  await markLocalShrunk(db, {
    deviceId: 'phone-a',
    sourceFileId: 3,
    originalContentHash: MD5_A,
    motionPolicy: 'split',
    mediaKind: 'image',
    motionVideoContentHash: MD5_B
  });
  const r = await findPairEvents(db, MD5_A);
  assert.equal(r.count, 1);
  assert.equal(r.events[0].motion_policy, 'split');
});

test('delete-bin: marked hash wins the lookup with delete_requested', async () => {
  const db = makeDb({ files: [{ id: 51, name: 'IMG_1.jpg', md5: MD5_A, size: 4821934 }] });
  const m = await markHashForDelete(db, {
    contentHash: MD5_A, fileId: 51, name: 'IMG_1.jpg', size: 4821934, source: 'web'
  });
  assert.equal(m.ok, true);
  assert.equal(m.created, true);
  // re-mark is an idempotent upsert, not a second row
  const m2 = await markHashForDelete(db, { contentHash: MD5_A, note: 'second tap' });
  assert.equal(m2.created, false);
  assert.equal(db.state.bins.length, 1);

  const r = await lookupArchiveEntry(db, { name: 'IMG_1.jpg', originalContentHash: MD5_A, deviceId: 'phone-a' });
  assert.equal(r.status, 'delete_requested');
  assert.equal(r.matchType, 'delete_mark');
  assert.equal(r.state, 'marked');
  assert.equal(r.safeToShrinkLocal, false);
  assert.match(r.hint, /recycle bin/i);

  // tombstone beats the shrink gate too (marked hash -> recycle, not shrink)
  await markLocalShrunk(db, { deviceId: 'phone-a', sourceFileId: 51, originalContentHash: MD5_A });
  const r2 = await lookupArchiveEntry(db, { name: 'IMG_1.jpg', originalContentHash: MD5_A, deviceId: 'phone-a' });
  assert.equal(r2.status, 'delete_requested');

  // batch check: which of these hashes are marked?
  const chk = await deleteMarksForHashes(db, { hashes: [MD5_A, MD5_B] });
  assert.equal(chk.count, 2);
  assert.equal(chk.markedCount, 1);
  assert.ok(chk.marked[MD5_A]);

  // batch lookup payloads carry no content hash -> tombstone cannot fire there
  const r3 = await lookupArchiveEntry(db, { name: 'IMG_1.jpg' });
  assert.notEqual(r3.status, 'delete_requested');

  await assert.rejects(markHashForDelete(db, { contentHash: 'not-a-md5' }), { statusCode: 400 });
});

test('delete-bin: device recycles its copy (marked -> recycled), confirm purges', async () => {
  const db = makeDb({ files: [{ id: 52, name: 'IMG_2.jpg', md5: MD5_A }] });
  await markHashForDelete(db, { contentHash: MD5_A, fileId: 52, name: 'IMG_2.jpg' });

  const payload = {
    deviceId: 'phone-a',
    contentHash: MD5_A,
    quickHash: MD5_B,
    fileId: 52,
    name: 'IMG_2.jpg',
    mediaKind: 'image',
    size: 4821934,
    recycleRelativePath: 'Pictures/SilverFS_Recycle/2026-10/IMG_2.jpg',
    idempotencyKey: `recycle:${MD5_A}:phone-a`
  };
  const rec = await markLocalRecycled(db, payload);
  assert.equal(rec.ok, true);
  assert.equal(rec.deduped, false);
  assert.equal(db.state.bins[0].state, 'recycled');
  assert.ok(db.state.bins[0].recycled_at);

  // idempotent second call keeps one ledger row
  const rec2 = await markLocalRecycled(db, payload);
  assert.equal(rec2.deduped, true);
  assert.equal(db.state.recycle.length, 1);

  // lookup now reports the recycled state (still delete_requested)
  const r = await lookupArchiveEntry(db, { name: 'IMG_2.jpg', originalContentHash: MD5_A, deviceId: 'phone-a' });
  assert.equal(r.status, 'delete_requested');
  assert.equal(r.state, 'recycled');

  // permanent delete needs the user's confirm first
  await assert.rejects(purgeDeleteBin(db, { hashes: [MD5_A] }), { statusCode: 400 });
  await assert.rejects(purgeDeleteBin(db, { confirm: true }), { statusCode: 400 });

  const p = await purgeDeleteBin(db, { confirm: true, hashes: [MD5_A], deviceId: 'phone-a' });
  assert.equal(p.ok, true);
  assert.equal(p.scope, 'hashes');
  assert.equal(p.purgedMarks, 1);
  assert.equal(p.purgedEvents, 1);
  assert.equal(p.libraryFilesDeleted, 0);
  assert.equal(db.state.bins[0].state, 'purged');
  assert.equal(db.state.recycle[0].purged, 1);
  // library original untouched
  assert.equal(db.state.files[0].id, 52);

  // purged tombstone no longer fires lookup nor the batch check
  const r2 = await lookupArchiveEntry(db, { name: 'IMG_2.jpg', originalContentHash: MD5_A, deviceId: 'phone-a' });
  assert.notEqual(r2.status, 'delete_requested');
  const chk = await deleteMarksForHashes(db, { hashes: [MD5_A] });
  assert.equal(chk.markedCount, 0);
});

test('delete-bin: empty-bin (all=true) purges every active tombstone', async () => {
  const db = makeDb();
  const batch = await markHashesForDelete(db, {
    items: [{ contentHash: MD5_A }, { contentHash: MD5_B, name: 'IMG_B.jpg' }]
  });
  assert.equal(batch.count, 2);
  assert.equal(batch.marked, 2);

  await markLocalRecycled(db, { deviceId: 'phone-a', contentHash: MD5_A, name: 'IMG_A.jpg' });

  const marked = await listDeleteBin(db, { state: 'marked', limit: 10 });
  assert.equal(marked.count, 1);

  const bin = await listDeleteBin(db, { limit: 10 });
  assert.equal(bin.count, 2);
  assert.equal(bin.counts.marked, 1);
  assert.equal(bin.counts.recycled, 1);

  const p = await purgeDeleteBin(db, { confirm: true, all: true });
  assert.equal(p.scope, 'all');
  assert.equal(p.purgedMarks, 2);
  assert.equal(p.purgedEvents, 1);
  assert.equal(p.libraryFilesDeleted, 0);

  // double purge is a no-op
  const p2 = await purgeDeleteBin(db, { confirm: true, all: true });
  assert.equal(p2.purgedMarks, 0);
  assert.equal(p2.purgedEvents, 0);
});

test('quality table matches spec 92/80/60/75 and receipt dir for docs', () => {
  assert.deepEqual({ ...QUALITY_BY_CLASS }, { person: 92, food: 80, docs: 60, other: 75 });
  assert.equal(ARCHIVE_SUBDIR_BY_CLASS.docs, 'receipt');
  assert.equal(ARCHIVE_SUBDIR_BY_CLASS.video, 'video');
});

test('dual tag takes the more conservative quality', () => {
  assert.equal(qualityClassFromLabels(['人物單人']).jpegQuality, 92);
  assert.equal(qualityClassFromLabels(['人物單人', '食物']).qualityClass, 'food');
  assert.equal(qualityClassFromLabels(['人物單人', '食物']).jpegQuality, 80);
  assert.equal(qualityClassFromLabels(['風景']).qualityClass, 'other');
  assert.equal(qualityClassFromLabels(['風景']).jpegQuality, 75);
  assert.equal(qualityClassFromLabels([]).qualityClass, 'other');
});

test('lookup requires name', async () => {
  const db = makeDb();
  await assert.rejects(lookupArchiveEntry(db, {}), { statusCode: 400 });
});

test('server side never encodes images: no sharp / jpeg encode in the archive module', () => {
  const src = fs.readFileSync(path.join(process.cwd(), 'lib', 'android-archive.js'), 'utf8');
  // Strip comments so prose like "server never recompresses" does not trip the guard.
  const code = src.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/.*$/gm, '');
  assert.doesNotMatch(code, /from 'sharp'/);
  assert.doesNotMatch(code, /require\(['"]sharp['"]\)/);
  assert.doesNotMatch(code, /toFormat\(|\.jpeg\(|mozjpeg|heic-convert/);
  assert.doesNotMatch(code, /import\s+sharp/);
});
