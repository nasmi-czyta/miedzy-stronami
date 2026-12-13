const CACHE='miedzy-stronami-pwa-v24.3-recovery';
const base=self.registration.scope;
const index=new URL('index.html',base).href;
const core=[index,new URL('sync.js',base).href];
const assets=new Set([...core,new URL('manifest.webmanifest',base).href,new URL('icon-192.png',base).href,new URL('icon-512.png',base).href]);
self.addEventListener('install',event=>event.waitUntil((async()=>{
 const cache=await caches.open(CACHE);
 await cache.addAll(core.map(url=>new Request(url,{cache:'reload'})));
 await self.skipWaiting();
})()));
self.addEventListener('activate',event=>event.waitUntil((async()=>{
 await Promise.all((await caches.keys()).filter(k=>k.startsWith('miedzy-stronami-pwa-')&&k!==CACHE).map(k=>caches.delete(k)));
 await self.clients.claim();
})()));
async function remember(url,response){try{if(response.ok)await (await caches.open(CACHE)).put(url,response.clone())}catch(e){}}
async function navigate(){
 try{
  const response=await fetch(index,{cache:'no-cache',credentials:'same-origin'});
  if(response.ok&&/text\/html/i.test(response.headers.get('content-type')||'')){
   await remember(index,response);return response;
  }
 }catch(e){}
 const cached=await caches.match(index);
 if(cached)return cached;
 return new Response('<!doctype html><html lang="pl"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Między Stronami</title><body style="font:18px system-ui;background:#f8f4eb;color:#353e35;padding:24px"><h1>Między Stronami</h1><p>Nie udało się wczytać aplikacji. Sprawdź połączenie z internetem i spróbuj ponownie.</p><button onclick="location.reload()">Spróbuj ponownie</button></body></html>',{status:503,headers:{'Content-Type':'text/html; charset=utf-8'}});
}
self.addEventListener('fetch',event=>{
 const request=event.request,url=new URL(request.url);
 if(request.method!=='GET'||url.origin!==self.location.origin)return;
 if(request.mode==='navigate'&&(url.pathname===new URL(base).pathname||url.pathname===new URL(index).pathname)){
  event.respondWith(navigate());return;
 }
 if(!assets.has(url.href))return;
 event.respondWith((async()=>{
  try{const response=await fetch(request);if(response.ok){await remember(url.href,response);return response;}const cached=await caches.match(url.href);return cached||response;}
  catch(e){return await caches.match(url.href)||Response.error();}
 })());
});
