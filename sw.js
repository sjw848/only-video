// 앱 화면만 기기에 저장해 두어 인터넷이 없어도 열리게 한다. 유튜브 쪽 요청은 건드리지 않는다.
const CACHE = 'only-video-3';
const SHELL = ['./', 'manifest.webmanifest', 'icon-192.png', 'icon-512.png', 'icon-180.png', 'lame.js', 'mp3-worker.js'];

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(SHELL)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k.startsWith('only-video-') && k !== CACHE).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});
self.addEventListener('fetch', e => {
  const url = new URL(e.request.url);
  if (e.request.method !== 'GET') return;
  const keep = (key, res) => { if (res.ok) { const copy = res.clone(); e.waitUntil(caches.open(CACHE).then(c => c.put(key, copy))); } return res; };
  // 앱 화면은 항상 새것을 먼저 받고, 인터넷이 없을 때만 저장해 둔 것을 쓴다
  if (url.origin === location.origin) {
    const key = e.request.mode === 'navigate' ? './' : e.request;
    e.respondWith(fetch(e.request).then(res => keep(key, res)).catch(async () => (await caches.match(key)) || Response.error()));
  } else if (/^fonts\.(googleapis|gstatic)\.com$/.test(url.hostname)) {
    e.respondWith(caches.match(e.request).then(hit => hit || fetch(e.request).then(res => keep(e.request, res))));
  }
});
