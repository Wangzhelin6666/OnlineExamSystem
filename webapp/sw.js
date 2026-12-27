/* ============================================================
   Service Worker：弱网/断网答题自动重试与离线队列
   仅拦截学生答题上报接口；未联网时先入 IndexedDB 队列，
   网络恢复后按入队顺序重放，配合事件流 seq 保证不丢、不乱。
   ============================================================ */
const SW_VERSION = 'exam-sw-v3';
const QUEUE_DB = 'exam_sw_queue_v3';
const QUEUE_STORE = 'requests';
const REPLAY_HEADERS = { 'X-Offline-Replay': '1' };

self.addEventListener('install', function (event) {
    self.skipWaiting();
});

self.addEventListener('activate', function (event) {
    event.waitUntil(self.clients.claim());
});

function openQueue() {
    return new Promise(function (resolve, reject) {
        const req = indexedDB.open(QUEUE_DB, 1);
        req.onupgradeneeded = function () {
            const db = req.result;
            if (!db.objectStoreNames.contains(QUEUE_STORE)) {
                db.createObjectStore(QUEUE_STORE, { keyPath: 'id', autoIncrement: true });
            }
        };
        req.onsuccess = function () { resolve(req.result); };
        req.onerror = function () { reject(req.error); };
    });
}

function enqueue(item) {
    return openQueue().then(function (db) {
        return new Promise(function (resolve, reject) {
            const tx = db.transaction(QUEUE_STORE, 'readwrite');
            tx.objectStore(QUEUE_STORE).add(item);
            tx.oncomplete = function () { db.close(); resolve(); };
            tx.onerror = function () { db.close(); reject(tx.error); };
        });
    });
}

function listQueue() {
    return openQueue().then(function (db) {
        return new Promise(function (resolve, reject) {
            const tx = db.transaction(QUEUE_STORE, 'readonly');
            const req = tx.objectStore(QUEUE_STORE).getAll();
            req.onsuccess = function () { db.close(); resolve(req.result || []); };
            req.onerror = function () { db.close(); reject(req.error); };
        });
    });
}

function removeQueue(id) {
    return openQueue().then(function (db) {
        return new Promise(function (resolve, reject) {
            const tx = db.transaction(QUEUE_STORE, 'readwrite');
            tx.objectStore(QUEUE_STORE).delete(id);
            tx.oncomplete = function () { db.close(); resolve(); };
            tx.onerror = function () { db.close(); reject(tx.error); };
        });
    });
}

function replayAll() {
    return listQueue().then(function (items) {
        return items.reduce(function (chain, item) {
            return chain.then(function () {
                const headers = Object.assign({}, item.headers || {}, REPLAY_HEADERS);
                return fetch(item.url, {
                    method: item.method,
                    headers: headers,
                    body: item.body,
                    credentials: 'same-origin'
                }).then(function (resp) {
                    if (resp.ok) return removeQueue(item.id);
                }).catch(function () {
                    throw new Error('离线队列重放失败，保留待重试');
                });
            });
        }, Promise.resolve());
    });
}

self.addEventListener('fetch', function (event) {
    const req = event.request;
    const url = new URL(req.url);
    if (req.method !== 'POST' || url.origin !== self.location.origin) return;
    if (req.headers.has('X-Offline-Replay')) return;
    const isAnswerApi = /\/api\/student\/(answerEvents|saveAnswer|violation|heartbeat)$/.test(url.pathname);
    if (!isAnswerApi) return;

    event.respondWith((async function () {
        if (navigator.onLine) {
            try {
                const resp = await fetch(req);
                if (resp.ok) return resp;
            } catch (e) {
                // 网络异常转入离线队列
            }
        }
        const body = await req.clone().text();
        const headers = {};
        req.headers.forEach(function (v, k) { headers[k] = v; });
        await enqueue({
            url: req.url,
            method: req.method,
            body: body,
            headers: headers,
            createdAt: Date.now()
        });
        return new Response(JSON.stringify({
            ok: true,
            code: 200,
            data: { queuedOffline: true, message: '网络不可用，已写入离线队列，恢复联网后自动重试' }
        }), { status: 200, headers: { 'Content-Type': 'application/json;charset=UTF-8' } });
    })());
});

self.addEventListener('online', function (event) {
    event.waitUntil(replayAll().catch(function () {}));
});

self.addEventListener('message', function (event) {
    if (event.data && event.data.type === 'REPLAY') {
        event.waitUntil(replayAll().catch(function () {}));
    }
});
