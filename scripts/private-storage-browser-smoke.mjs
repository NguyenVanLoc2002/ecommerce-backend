import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { pathToFileURL } from 'node:url';

const bucket = 'ecommerce-private-assets-smoke';
const mode = process.env.STORAGE_SMOKE_MODE ?? 'r2';
const api = new URL(process.env.STORAGE_SMOKE_API ?? 'http://127.0.0.1:19084/api/v1');
const storage = new URL(process.env.STORAGE_SMOKE_STORAGE_ORIGIN);
const uiPort = Number(process.env.STORAGE_SMOKE_UI_PORT ?? '4190');
const ui = `http://127.0.0.1:${uiPort}`;
assert.equal(process.env.APP_STORAGE_PRIVATE_ASSETS_BUCKET, bucket, 'Expected the dedicated smoke bucket');
assert.equal(api.hostname, '127.0.0.1', 'Run against an isolated loopback backend');
assert.equal(api.pathname, '/api/v1');
assert.ok(storage.href === storage.origin + '/', 'Storage endpoint must contain only the origin');
assert(
  mode === 'r2' && storage.protocol === 'https:' && storage.hostname.endsWith('.r2.cloudflarestorage.com')
    || mode === 's3-compatible' && storage.protocol === 'http:' && storage.hostname === '127.0.0.1',
  'Expected the Cloudflare R2 S3 endpoint, or explicit loopback S3-compatible mode',
);

async function anonymousReadDenied(response) {
  if ([401, 403, 404].includes(response.status)) return true;
  if (mode !== 'r2' || response.status !== 400) return false;
  const body = await response.text();
  return body.includes('<Code>InvalidArgument</Code>') && body.includes('<Message>Authorization</Message>');
}

const fixture = JSON.parse(await readFile(process.env.STORAGE_SMOKE_FIXTURE, 'utf8'));
const videoFixture = (await readFile(new URL('../src/test/resources/storage/private-review.mp4', import.meta.url))).toString('base64');
const { chromium } = await import(pathToFileURL(process.env.STORAGE_SMOKE_PLAYWRIGHT_MODULE));

// The worker is a test player adapter. It keeps the token in memory for the current
// client and forwards only the selected clip. An HTML video element cannot set Authorization.
const worker = `
const clientsById = new Map();
self.addEventListener('install', event => event.waitUntil(self.skipWaiting()));
self.addEventListener('activate', event => event.waitUntil(self.clients.claim()));
self.addEventListener('message', event => {
  const target = new URL(event.data.source);
  if (target.origin === ${JSON.stringify(api.origin)} && target.pathname.startsWith('/api/v1/reviews/')) {
    clientsById.set(event.source.id, event.data);
    event.ports[0].postMessage('ready');
  }
});
self.addEventListener('fetch', event => {
  if (new URL(event.request.url).pathname !== '/playback') return;
  event.respondWith((async () => {
    const clip = clientsById.get(event.clientId);
    if (!clip) return new Response(null, {status: 403});
    const headers = new Headers({Authorization: 'Bearer ' + clip.token});
    if (event.request.headers.has('Range')) headers.set('Range', event.request.headers.get('Range'));
    const result = await fetch(clip.source, {headers, cache: 'no-store', redirect: 'error'});
    const exposed = new Headers();
    for (const name of ['Content-Type', 'Content-Length', 'Content-Range', 'Accept-Ranges']) {
      if (result.headers.has(name)) exposed.set(name, result.headers.get(name));
    }
    exposed.set('Cache-Control', 'no-store');
    return new Response(result.body, {status: result.status, headers: exposed});
  })());
});
`;
const server = createServer((request, response) => {
  if (request.url === '/worker.js') response.writeHead(200, { 'Content-Type': 'application/javascript' }).end(worker);
  else if (request.url === '/') response.writeHead(200, { 'Content-Type': 'text/html' }).end('<!doctype html><title>Private storage smoke</title><video muted></video>');
  else response.writeHead(404).end();
});
await new Promise((resolve, reject) => server.once('error', reject).listen(uiPort, '127.0.0.1', resolve));

let browser;
let step = 'browser startup';
try {
  if (mode === 'r2') {
    step = 'R2 PUT CORS preflight';
    const preflight = await fetch(`${storage.origin}/${bucket}/private/staging/smoke-preflight`, {
      method: 'OPTIONS',
      headers: {
        Origin: ui,
        'Access-Control-Request-Method': 'PUT',
        'Access-Control-Request-Headers': 'content-type',
      },
      redirect: 'error',
    });
    assert.ok(preflight.ok, `QC: bucket preflight returned HTTP ${preflight.status}`);
    assert.equal(preflight.headers.get('Access-Control-Allow-Origin'), ui, 'QC: exact smoke origin required');
    assert.ok(preflight.headers.get('Access-Control-Allow-Methods')?.split(',').map(value => value.trim()).includes('PUT'),
      'QC: direct PUT must be allowed');
  }
  step = 'browser startup';
  browser = await chromium.launch({ executablePath: process.env.STORAGE_SMOKE_CHROMIUM });
  const context = await browser.newContext();
  const page = await context.newPage();
  const playbackProof = [];
  context.on('response', async (response) => {
    const request = response.request();
    const url = new URL(response.url());
    if (url.origin !== api.origin || !url.pathname.includes('/videos/') || response.status() !== 206) return;
    const headers = await request.allHeaders();
    playbackProof.push(Boolean(request.serviceWorker() && headers.authorization?.startsWith('Bearer ') && headers.range));
  });
  await page.goto(ui);

  step = 'multipart, single PUT, moderation, PDF and browser CORS';
  const result = await page.evaluate(async ({ api, storage, bucket, fixture, videoFixture }) => {
    const MiB = 1024 * 1024;
    function check(ok, label) {
      if (!ok) throw new Error('QC: ' + label);
    }
    async function request(method, path, token, body, expected = 200, extraHeaders = {}) {
      const headers = { ...extraHeaders };
      if (token) headers.Authorization = 'Bearer ' + token;
      if (body !== undefined) headers['Content-Type'] = 'application/json';
      const response = await fetch(api + path, { method, headers, cache: 'no-store', redirect: 'error', body: JSON.stringify(body) });
      const route = path.split('?')[0].replaceAll(/[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}/gi, 'id');
      check(response.status === expected, method + ' ' + route + ' expected ' + expected + ', received ' + response.status);
      return response;
    }
    async function json(method, path, token, body, expected) {
      return (await (await request(method, path, token, body, expected)).json()).data;
    }
    async function token(account) {
      return (await json('POST', '/auth/login', null, account)).tokens.accessToken;
    }
    function pdf(size, label) {
      const header = '%PDF-1.7\n% ' + label + '\n';
      const padding = ' '.repeat(1023) + '\n';
      const blocks = Math.max(0, Math.floor((size - 1024) / padding.length));
      const catalog = '1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n';
      const pages = '2 0 obj\n<< /Type /Pages /Kids [] /Count 0 >>\nendobj\n';
      const start = header.length + padding.length * blocks;
      const offset = (n) => String(n).padStart(10, '0');
      const xref = `xref\n0 3\n0000000000 65535 f \n${offset(start)} 00000 n \n${offset(start + catalog.length)} 00000 n \ntrailer\n<< /Size 3 /Root 1 0 R >>\nstartxref\n${start + catalog.length + pages.length}\n%%EOF\n`;
      return new Blob([header, padding.repeat(blocks), catalog, pages, xref], { type: 'application/pdf' });
    }
    function mp4(size) {
      const clip = Uint8Array.from(atob(videoFixture), character => character.charCodeAt(0));
      if (size === 0) return new Blob([clip], { type: 'video/mp4' });
      const free = new Uint8Array(size - clip.length);
      new DataView(free.buffer).setUint32(0, free.length);
      free.set([102, 114, 101, 101], 4);
      return new Blob([clip, free], { type: 'video/mp4' });
    }
    async function sha(blob) {
      const digest = await crypto.subtle.digest('SHA-256', await blob.arrayBuffer());
      return Array.from(new Uint8Array(digest), value => value.toString(16).padStart(2, '0')).join('');
    }
    async function start(path, file, name, auth, digest) {
      return json('POST', path, auth, {
        requestKey: crypto.randomUUID(), filename: name, contentType: file.type, sizeBytes: file.size, sha256: digest ?? await sha(file),
      });
    }
    async function sign(path, id, part, auth) {
      const target = await json('POST', `${path}/${id}/parts/${part}`, auth);
      const url = new URL(target.uploadUrl);
      check(url.origin === storage && url.pathname.startsWith('/' + bucket + '/private/'), 'signed URL limited to smoke bucket');
      check(url.searchParams.get('X-Amz-SignedHeaders')?.split(';').includes('content-length'), 'Content-Length is signed');
      return target;
    }
    async function put(target, body) {
      const headers = target.contentType ? { 'Content-Type': target.contentType } : {};
      const result = await fetch(target.uploadUrl, { method: 'PUT', headers, body, redirect: 'error' });
      check(result.ok, 'browser direct PUT returned ' + result.status);
      const etag = result.headers.get('ETag');
      check(Boolean(etag), 'browser can read exposed ETag');
      return etag;
    }
    async function waitState(path, id, auth, expected) {
      const deadline = Date.now() + 180000;
      while (Date.now() < deadline) {
        const current = await json('GET', path + '/' + id, auth);
        if (current.state === expected) return;
        check(current.state !== 'QUARANTINED', 'file rejected before becoming available');
        await new Promise(resolve => setTimeout(resolve, 500));
      }
      check(false, 'scanner did not reach ' + expected);
    }
    async function multipart(path, file, name, auth) {
      const asset = await start(path, file, name, auth);
      check(asset.uploadMode === 'MULTIPART', 'multipart selection');
      const id = asset.assetId;
      const first = await sign(path, id, 1, auth);
      const malformed = new Uint8Array(first.sizeBytes);
      malformed[0] = 255;
      await put(first, malformed);
      const progress = await json('GET', path + '/' + id, auth);
      check(progress.uploadedParts.some(part => part.number === 1 && part.sizeBytes === first.sizeBytes), 'resume part listing');
      await json('POST', `${path}/${id}/complete`, auth, { parts: [] }, 422);
      const parts = [];
      for (let number = 1; number <= asset.partCount; number += 1) {
        const target = await sign(path, id, number, auth);
        const offset = (number - 1) * asset.partSize;
        parts.push({ number, etag: await put(target, file.slice(offset, offset + target.sizeBytes)) });
      }
      await json('POST', `${path}/${id}/complete`, auth, { parts });
      await waitState(path, id, auth, 'AVAILABLE');
      return id;
    }

    const [owner, viewer, moderator] = await Promise.all([fixture.owner, fixture.viewer, fixture.moderator].map(token));
    const documents = `/orders/${fixture.orderId}/returns/${fixture.returnId}/documents`;
    const pdfUploads = documents + '/uploads';
    const smallPdf = pdf(0, 'original PDF');
    const single = await start(pdfUploads, smallPdf, 'startup.pdf', owner);
    check(single.uploadMode === 'SINGLE', 'single PUT selection');
    const target = await sign(pdfUploads, single.assetId, 1, owner);
    const wrongLengthRejected = await fetch(target.uploadUrl, {
      method: 'PUT', headers: { 'Content-Type': 'application/pdf' }, body: smallPdf.slice(0, smallPdf.size - 1),
      redirect: 'error',
    }).then(response => !response.ok, () => true);
    check(wrongLengthRejected, 'provider rejects incorrect signed Content-Length');
    await put(target, smallPdf);
    await json('POST', `${pdfUploads}/${single.assetId}/complete`, owner);
    await put(target, pdf(0, 'modified PDF'));
    await waitState(pdfUploads, single.assetId, owner, 'AVAILABLE');
    await json('PUT', documents + '/' + single.assetId, owner);
    const ticket = await json('POST', `${documents}/${single.assetId}/download`, owner);
    const ticketPath = ticket.url.slice('/api/v1'.length);
    const original = await request('GET', ticketPath, owner);
    check(await original.text() === await smallPdf.text(), 'sealed PDF immutable after a replayed PUT');
    await request('GET', ticketPath, viewer, undefined, 404);
    await request('GET', ticketPath, null, undefined, 401);

    const invalid = await start(pdfUploads, smallPdf, 'wrong-digest.pdf', owner, '0'.repeat(64));
    await put(await sign(pdfUploads, invalid.assetId, 1, owner), smallPdf);
    await json('POST', `${pdfUploads}/${invalid.assetId}/complete`, owner);
    await waitState(pdfUploads, invalid.assetId, owner, 'QUARANTINED');
    await json('PUT', documents + '/' + invalid.assetId, owner, undefined, 422);
    await json('DELETE', pdfUploads + '/' + invalid.assetId, owner);

    const adminDocs = '/admin' + documents;
    const staffUploads = adminDocs + '/uploads';
    await request('GET', adminDocs, owner, undefined, 403);
    const internal = await start(staffUploads, smallPdf, 'internal.pdf', moderator);
    await put(await sign(staffUploads, internal.assetId, 1, moderator), smallPdf);
    await json('POST', `${staffUploads}/${internal.assetId}/complete`, moderator);
    await waitState(staffUploads, internal.assetId, moderator, 'AVAILABLE');
    await json('PUT', adminDocs + '/' + internal.assetId, moderator);
    await json('POST', `${documents}/${internal.assetId}/download`, owner, undefined, 404);
    await json('POST', `${adminDocs}/${internal.assetId}/download`, moderator);
    await json('DELETE', adminDocs + '/' + internal.assetId, moderator);

    const videoUploads = `/reviews/order-items/${fixture.itemId}/video-uploads`;
    const boundary = await start(videoUploads, mp4(16 * MiB), 'threshold.mp4', owner);
    check(boundary.uploadMode === 'MULTIPART' && boundary.partCount === 2, 'exact 16 MiB threshold');
    await json('DELETE', videoUploads + '/' + boundary.assetId, owner);
    const id = await multipart(videoUploads, mp4(100 * MiB - 1024), 'review.mp4', owner);
    await json('POST', '/reviews', viewer, { orderItemId: fixture.itemId, rating: 5, comment: 'Smoke test', videoAssetIds: [id] }, 404);
    const review = await json('POST', '/reviews', owner, {
      orderItemId: fixture.itemId, rating: 5, comment: 'Synthetic private video smoke', videoAssetIds: [id],
    });
    const product = `/reviews/product/${fixture.productId}/${review.id}/videos/${id}`;
    const staff = `/admin/reviews/${review.id}/videos/${id}`;
    await request('GET', product, viewer, undefined, 404, { Range: 'bytes=0-15' });
    await request('GET', product, null, undefined, 401, { Range: 'bytes=0-15' });
    await request('GET', staff, owner, undefined, 403, { Range: 'bytes=0-15' });
    await request('GET', staff, moderator, undefined, 206, { Range: 'bytes=0-15' });
    await json('PATCH', `/admin/reviews/${review.id}/status`, moderator, { status: 'APPROVED' });
    const range = await request('GET', product, viewer, undefined, 206, { Range: 'bytes=0-15' });
    check(range.headers.get('Content-Range')?.startsWith('bytes 0-15/'), 'Content-Range exposed through API CORS');
    check(range.headers.get('Accept-Ranges') === 'bytes', 'Accept-Ranges exposed through API CORS');
    check((await range.arrayBuffer()).byteLength === 16, 'provider returned the requested range');

    const replacement = await multipart(pdfUploads, pdf(20 * MiB, 'near-limit PDF'), 'replacement.pdf', owner);
    // Verify natural expiry while the original document still exists.
    await new Promise(resolve => setTimeout(resolve, Math.max(0, Date.parse(ticket.expiresAt) - Date.now() + 500)));
    await request('GET', ticketPath, owner, undefined, 404);
    const replacementTicket = await json('POST', `${documents}/${single.assetId}/download`, owner);
    await json('PUT', `${documents}/${replacement}?replaces=${single.assetId}`, owner);
    await request('GET', replacementTicket.url.slice('/api/v1'.length), owner, undefined, 404);
    await json('DELETE', documents + '/' + replacement, owner);
    return { videoId: id, reviewId: review.id, viewer, moderator, product };
  }, { api: api.href, storage: storage.origin, bucket, fixture, videoFixture });
  console.log('PASS browser Single PUT, signed length, SHA-256 quarantine, immutable seal, multipart ETag/resume/retry, near-limit files, PDF ticket expiry, replacement and RBAC');

  step = 'raw provider anonymity';
  const anonymous = await fetch(`${storage.origin}/${bucket}/private/assets/${result.videoId}`, { redirect: 'error' });
  assert.ok(await anonymousReadDenied(anonymous), 'QC: raw object must require authorization');
  console.log('PASS anonymous object read denied');

  step = 'native Chromium playback with authorized Range';
  await page.evaluate(async ({ api, product, viewer }) => {
    await navigator.serviceWorker.register('/worker.js');
    await navigator.serviceWorker.ready;
    if (!navigator.serviceWorker.controller) {
      await new Promise(resolve => navigator.serviceWorker.addEventListener('controllerchange', resolve, { once: true }));
    }
    const channel = new MessageChannel();
    const registered = new Promise(resolve => { channel.port1.onmessage = resolve; });
    navigator.serviceWorker.controller.postMessage({ source: api + product, token: viewer }, [channel.port2]);
    await registered;
    const video = document.querySelector('video');
    video.src = '/playback';
    await video.play();
  }, { api: api.href, product: result.product, viewer: result.viewer });
  await page.waitForFunction(() => document.querySelector('video').currentTime > 0.05
    && document.querySelector('video').videoWidth > 0, undefined, { timeout: 15000 });
  assert.ok(playbackProof.includes(true), 'Expected a Chromium media Range request with Authorization and a 206');
  console.log('PASS native Chromium playback fetched an authenticated byte range');

  step = 'review deletion';
  const removed = await fetch(`${api.href}/reviews/${result.reviewId}`, {
    method: 'DELETE', headers: { Authorization: 'Bearer ' + result.moderator }, redirect: 'error',
  });
  assert.equal(removed.status, 200);
  console.log(`PASS browser smoke complete (${mode}, ${bucket})`);
} catch (error) {
  const check = /QC: [a-zA-Z0-9 ,()/-]+/.exec(error.message)?.[0];
  console.error(`FAIL ${step}${check ? ' — ' + check : ''}`);
  process.exitCode = 1;
} finally {
  await browser?.close();
  server.close();
}
