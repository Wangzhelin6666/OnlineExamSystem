/* ============================================================
   答题本地持久化与事件流同步（IndexedDB + Service Worker 协同）
   每次修改答案先写本地事件流（含单调 seq 与唯一 clientEventId），
   再异步批量上报；服务端按 seq 去重与防乱序覆盖，实现弱网断点续考。
   ============================================================ */
(function (global) {
    'use strict';
    const DB_NAME = 'exam_offline_v3';
    const DB_VERSION = 1;
    const STORE_EVENTS = 'answer_events';
    const STORE_META = 'meta';

    function open() {
        return new Promise(function (resolve, reject) {
            const req = indexedDB.open(DB_NAME, DB_VERSION);
            req.onupgradeneeded = function () {
                const db = req.result;
                if (!db.objectStoreNames.contains(STORE_EVENTS)) {
                    const st = db.createObjectStore(STORE_EVENTS, { keyPath: 'clientEventId' });
                    st.createIndex('examId', 'examId', { unique: false });
                }
                if (!db.objectStoreNames.contains(STORE_META)) {
                    db.createObjectStore(STORE_META, { keyPath: 'key' });
                }
            };
            req.onsuccess = function () { resolve(req.result); };
            req.onerror = function () { reject(req.error); };
        });
    }

    function txRun(store, mode, fn) {
        return open().then(function (db) {
            return new Promise(function (resolve, reject) {
                const tx = db.transaction(store, mode);
                const req = fn(tx.objectStore(store));
                let result;
                if (req) {
                    req.onsuccess = function () { result = req.result; };
                }
                tx.oncomplete = function () { db.close(); resolve(result); };
                tx.onerror = function () { db.close(); reject(tx.error); };
            });
        });
    }

    function getDeviceId() {
        let id = localStorage.getItem('exam_device_id');
        if (!id) {
            id = 'dev-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 10);
            localStorage.setItem('exam_device_id', id);
        }
        return id;
    }

    function seqKey(examId) { return 'seq_' + examId; }

    function nextSeq(examId) {
        const k = seqKey(examId);
        let seq = parseInt(localStorage.getItem(k) || '0', 10);
        if (isNaN(seq)) seq = 0;
        seq += 1;
        localStorage.setItem(k, String(seq));
        return seq;
    }

    function currentSeq(examId) {
        return parseInt(localStorage.getItem(seqKey(examId)) || '0', 10) || 0;
    }

    function setSeqFloor(examId, floor) {
        const k = seqKey(examId);
        const cur = parseInt(localStorage.getItem(k) || '0', 10) || 0;
        if (floor > cur) localStorage.setItem(k, String(floor));
    }

    function appendEvent(examId, questionId, answer) {
        const seq = nextSeq(examId);
        const deviceId = getDeviceId();
        const event = {
            clientEventId: deviceId + '-' + examId + '-' + seq,
            examId: examId,
            questionId: questionId,
            answer: answer || '',
            seq: seq,
            clientTs: Date.now(),
            deviceId: deviceId,
            synced: 0
        };
        return txRun(STORE_EVENTS, 'readwrite', function (st) { return st.put(event); })
            .then(function () { return event; });
    }

    function pendingEvents(examId) {
        return txRun(STORE_EVENTS, 'readonly', function (st) {
            return st.index('examId').getAll(examId);
        }).then(function (list) {
            return (list || []).filter(function (e) { return !e.synced; })
                .sort(function (a, b) { return a.seq - b.seq; });
        });
    }

    function localState(examId) {
        return txRun(STORE_EVENTS, 'readonly', function (st) {
            return st.index('examId').getAll(examId);
        }).then(function (list) {
            const answers = {};
            let maxSeq = 0;
            (list || []).sort(function (a, b) { return a.seq - b.seq; }).forEach(function (e) {
                answers[e.questionId] = e.answer;
                if (e.seq > maxSeq) maxSeq = e.seq;
            });
            return { answers: answers, maxSeq: maxSeq, total: (list || []).length };
        });
    }

    function removeEvents(ids) {
        if (!ids || !ids.length) return Promise.resolve();
        return txRun(STORE_EVENTS, 'readwrite', function (st) {
            ids.forEach(function (id) { st.delete(id); });
        });
    }

    /** 批量上报未同步事件；返回 {applied, duplicates, stale, conflicts, pending} */
    function flush(examId, ctx) {
        const CTX = ctx || global.CTX || '';
        return pendingEvents(examId).then(function (events) {
            if (!events.length) return { applied: 0, duplicates: 0, stale: 0, pending: 0 };
            const batch = events.slice(0, 100);
            const body = new URLSearchParams();
            body.append('examId', examId);
            body.append('deviceId', getDeviceId());
            body.append('events', JSON.stringify(batch.map(function (e) {
                return {
                    clientEventId: e.clientEventId,
                    questionId: e.questionId,
                    answer: e.answer,
                    seq: e.seq,
                    clientTs: e.clientTs,
                    deviceId: e.deviceId
                };
            })));
            return fetch(CTX + '/api/student/answerEvents', {
                method: 'POST',
                credentials: 'same-origin',
                headers: { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' },
                body: body.toString()
            }).then(function (r) {
                if (r.status === 401) { location.href = CTX + '/login.html'; throw new Error('登录已过期'); }
                return r.json();
            }).then(function (res) {
                if (!res.ok) throw new Error(res.msg || '事件同步失败');
                const d = res.data || {};
                if (d.serverSeq) setSeqFloor(examId, d.serverSeq);
                return removeEvents(batch.map(function (e) { return e.clientEventId; }))
                    .then(function () {
                        return pendingEvents(examId).then(function (rest) {
                            return {
                                applied: d.applied || 0,
                                duplicates: d.duplicates || 0,
                                stale: d.stale || 0,
                                conflicts: d.conflicts || {},
                                pending: rest.length
                            };
                        });
                    });
            });
        });
    }

    function clearExam(examId) {
        return txRun(STORE_EVENTS, 'readwrite', function (st) {
            const idx = st.index('examId');
            const req = idx.getAllKeys(examId);
            req.onsuccess = function () {
                (req.result || []).forEach(function (k) { st.delete(k); });
            };
        });
    }

    function registerSW(ctx) {
        if (!('serviceWorker' in navigator)) return Promise.resolve(false);
        return navigator.serviceWorker.register((ctx || global.CTX || '') + '/sw.js',
            { scope: (ctx || global.CTX || '') + '/' })
            .then(function () { return true; })
            .catch(function (e) { console.warn('[examOffline] Service Worker 注册失败', e); return false; });
    }

    global.ExamOffline = {
        getDeviceId: getDeviceId,
        currentSeq: currentSeq,
        setSeqFloor: setSeqFloor,
        appendEvent: appendEvent,
        pendingEvents: pendingEvents,
        localState: localState,
        flush: flush,
        clearExam: clearExam,
        registerSW: registerSW
    };
})(window);
