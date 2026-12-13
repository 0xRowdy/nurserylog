// A static, network-independent error page. Care records and photos never enter Cache Storage.
self.addEventListener('install', event => event.waitUntil(self.skipWaiting()))
self.addEventListener('activate', event => event.waitUntil(self.clients.claim()))
self.addEventListener('fetch', event => {
  if (event.request.mode !== 'navigate' || new URL(event.request.url).pathname !== '/') return
  event.respondWith(fetch(event.request).catch(() => new Response(
    '<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><title>OpenBabyBuddy</title><body style="font:18px/1.5 system-ui;background:#124f4a;color:white;padding:12vh 8vw"><h1>Can’t reach your family server</h1><p>Check your connection and turn on your private network, then try again.</p><a style="color:#ffda80" href="">Try again</a>',
    { headers: { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' } }
  )))
})

const alerts = {
  update: 'Another caregiver updated the family log.',
  feed: 'Your feed reminder is here. Check the latest entry.',
  diaper: 'Your diaper reminder is here. Check the latest entry.',
  test: 'Test notification received. This device is connected.'
}
self.addEventListener('push', event => {
  let kind
  try { kind = event.data.json().event } catch {}
  if (!Object.hasOwn(alerts, kind)) return
  event.waitUntil(self.registration.showNotification('OpenBabyBuddy', {
    body: alerts[kind], icon: '/icon-192.png', tag: 'obb-' + kind
  }))
})

self.addEventListener('notificationclick', event => {
  event.notification.close()
  event.waitUntil((async () => {
    const windows = await self.clients.matchAll({ type:'window', includeUncontrolled:true })
    const app = windows.find(client => new URL(client.url).pathname === '/')
    if (app) return app.focus()
    return self.clients.openWindow('/')
  })())
})
