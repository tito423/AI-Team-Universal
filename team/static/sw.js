// Minimal service worker so phones offer "Install app". Network only: nothing
// is cached, so the page always shows live jobs and never a stale copy.
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", e => e.waitUntil(self.clients.claim()));
self.addEventListener("fetch", e => e.respondWith(fetch(e.request)));

let pending = Promise.resolve();
self.addEventListener("push", event => {
  const task = event.data.json();
  pending = pending.catch(() => {}).then(async () => {
    const seen = await caches.open("task-notification-ids");
    const marker = new Request(new URL("/notification/" + encodeURIComponent(task.id), self.location.origin));
    if (await seen.match(marker)) return;
    await self.registration.showNotification(task.title, {
      body:task.status, tag:"task-" + task.id, icon:"/static/icon-192.png", dir:"auto"
    });
    await seen.put(marker, new Response(""));
  });
  event.waitUntil(pending);
});
self.addEventListener("notificationclick", event => {
  event.notification.close();
  const id = event.notification.tag.replace(/^task-/, "");
  const query = new URLSearchParams({view:"requests"});
  if (/^[a-f0-9]{8}$/.test(id)) query.set("job", id);
  event.waitUntil(self.clients.openWindow("/?" + query));
});
