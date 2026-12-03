const CACHE_NAME = "classscoreboard-v2.2-shell";
const SHELL_URLS = ["/remote", "/", "/manifest.json", "/icon.svg"];

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME).then((cache) => cache.addAll(SHELL_URLS).catch(() => {}))
  );
  self.skipWaiting();
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches.keys().then((keys) =>
      Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k)))
    )
  );
  self.clients.claim();
});

self.addEventListener("fetch", (event) => {
  const { request } = event;
  if (request.method !== "GET") return;

  const url = new URL(request.url);
  if (url.origin !== self.location.origin) return;

  // Cache-first for static Next.js build assets (saves mobile data on slow college Wi-Fi)
  if (url.pathname.startsWith("/_next/static/") || url.pathname === "/icon.svg" || url.pathname === "/manifest.json") {
    event.respondWith(
      caches.match(request).then((cached) => {
        if (cached) return cached;
        return fetch(request).then((res) => {
          const clone = res.clone();
          caches.open(CACHE_NAME).then((cache) => cache.put(request, clone));
          return res;
        });
      })
    );
    return;
  }

  // Stale-while-revalidate for /remote (instant cold launch on 1-bar 4G)
  if (request.mode === "navigate" && url.pathname.startsWith("/remote")) {
    event.respondWith(
      caches.open(CACHE_NAME).then(async (cache) => {
        const cached = (await cache.match(request)) || (await cache.match("/remote"));
        const networkPromise = fetch(request)
          .then((res) => {
            if (res && res.ok) {
              cache.put(request, res.clone());
              cache.put("/remote", res.clone());
            }
            return res;
          })
          .catch(() => null);

        if (cached) {
          event.waitUntil(networkPromise);
          return cached;
        }

        // First-ever launch: race network against a 2s timeout before falling back
        const timeoutPromise = new Promise((resolve) => setTimeout(() => resolve(null), 2000));
        const raceWinner = await Promise.race([networkPromise, timeoutPromise]);
        if (raceWinner) return raceWinner;

        const fallback = await networkPromise;
        return fallback || Response.error();
      })
    );
    return;
  }

  // Network-first with cache fallback for other HTML/app routes
  if (request.mode === "navigate") {
    event.respondWith(
      fetch(request)
        .then((res) => {
          const clone = res.clone();
          caches.open(CACHE_NAME).then((cache) => cache.put(request, clone));
          return res;
        })
        .catch(() => caches.match(request).then((cached) => cached || caches.match("/remote")))
    );
  }
});
