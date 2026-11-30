/* Caleb — service worker. VERSION es el sello de la publicación. */
const VERSION = "caleb-1.4.0";
const PRECACHE = ["./", "./index.html", "./manifest.webmanifest", "./icon-192.png", "./icon-512.png", "./icon-180.png"];
self.addEventListener("install", (e) => {
  e.waitUntil(caches.open(VERSION).then((c) => c.addAll(PRECACHE)).then(() => self.skipWaiting()));
});
self.addEventListener("activate", (e) => {
  e.waitUntil(caches.keys().then((keys) => Promise.all(keys.filter((k) => k !== VERSION).map((k) => caches.delete(k)))).then(() => self.clients.claim()));
});
self.addEventListener("fetch", (e) => {
  if (e.request.method !== "GET") return;
  const url = new URL(e.request.url);
  /* Solo la propia app se guarda en caché. Las imágenes de Instagram NO se
     cachean: sus direcciones vencen y la caché se llenaba de copias muertas
     (nota de Gro, 2026-11-30). El buzón tampoco pasa por la caché: lo sirve
     el shell al momento. */
  if (url.origin !== self.location.origin) return;
  if (url.pathname.indexOf("/buzon/") !== -1) return;
  e.respondWith(
    fetch(e.request).then((r) => {
      const copy = r.clone();
      caches.open(VERSION).then((c) => c.put(e.request, copy)).catch(() => {});
      return r;
    }).catch(() => caches.match(e.request, { ignoreSearch: true }))
  );
});
