/* ============================================================
   轻量 SVG 图表库（零外部依赖，离线可用，适配浅色主题）
   Charts.donut / bar / line / radar
   ============================================================ */
(function (global) {
    'use strict';
    const PALETTE = ['#2563eb', '#10b981', '#f59e0b', '#ef4444', '#8b5cf6', '#06b6d4', '#ec4899', '#84cc16'];
    const esc = global.esc || function (s) { return String(s == null ? '' : s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;'); };

    function mount(el, svg, legend) {
        if (!el) return;
        el.innerHTML = '<div class="chart-wrap">' + svg + (legend || '') + '</div>';
    }

    function donut(el, data, opts) {
        opts = opts || {};
        data = (data || []).filter(d => Number(d.value) > 0);
        const total = data.reduce((s, d) => s + Number(d.value), 0);
        const size = 190, cx = 95, cy = 95, r = 66, sw = 26;
        let parts = '';
        if (total === 0) {
            parts = '<circle cx="' + cx + '" cy="' + cy + '" r="' + r + '" fill="none" stroke="#e2e8f0" stroke-width="' + sw + '"/>';
        } else {
            let angle = -Math.PI / 2;
            const C = 2 * Math.PI * r;
            data.forEach((d, i) => {
                const frac = Number(d.value) / total;
                const len = frac * C;
                const color = PALETTE[i % PALETTE.length];
                parts += '<circle cx="' + cx + '" cy="' + cy + '" r="' + r + '" fill="none" stroke="' + color
                    + '" stroke-width="' + sw + '" stroke-dasharray="' + len.toFixed(2) + ' ' + (C - len).toFixed(2)
                    + '" stroke-dashoffset="' + (-angle * r - C / 4).toFixed(2) + '" transform="rotate(-90 ' + cx + ' ' + cy + ')"/>';
                angle += frac * 2 * Math.PI;
            });
        }
        const svg = '<svg viewBox="0 0 190 190" style="width:190px;height:190px;display:block;margin:0 auto">'
            + parts + '<text x="95" y="90" text-anchor="middle" font-size="26" font-weight="700" fill="#1e293b">' + total + '</text>'
            + '<text x="95" y="112" text-anchor="middle" font-size="12" fill="#64748b">' + esc(opts.centerLabel || '总计') + '</text></svg>';
        const legend = '<div class="chart-legend">' + data.map((d, i) =>
            '<span><i style="background:' + PALETTE[i % PALETTE.length] + '"></i>' + esc(d.name) + ' <b>' + d.value + '</b></span>'
        ).join('') + '</div>';
        mount(el, svg, legend);
    }

    function bar(el, data, opts) {
        opts = opts || {};
        data = data || [];
        const W = 480, H = 220, padL = 36, padR = 12, padT = 18, padB = 46;
        const max = Math.max(1, ...data.map(d => Number(d.value) || 0));
        const innerW = W - padL - padR, innerH = H - padT - padB;
        const step = innerW / Math.max(1, data.length);
        const bw = Math.min(48, step * 0.56);
        let g = '';
        for (let i = 0; i <= 4; i++) {
            const y = padT + innerH * i / 4;
            g += '<line x1="' + padL + '" y1="' + y + '" x2="' + (W - padR) + '" y2="' + y + '" stroke="#e2e8f0"/>'
                + '<text x="' + (padL - 6) + '" y="' + (y + 4) + '" text-anchor="end" font-size="10" fill="#94a3b8">'
                + Math.round(max * (4 - i) / 4) + '</text>';
        }
        data.forEach((d, i) => {
            const v = Number(d.value) || 0;
            const h = v / max * innerH;
            const x = padL + i * step + (step - bw) / 2;
            const y = padT + innerH - h;
            const color = opts.color || PALETTE[i % PALETTE.length];
            g += '<rect x="' + x.toFixed(1) + '" y="' + y.toFixed(1) + '" width="' + bw + '" height="' + Math.max(1, h).toFixed(1)
                + '" rx="4" fill="' + color + '" opacity="0.88"/>'
                + '<text x="' + (x + bw / 2).toFixed(1) + '" y="' + (y - 5).toFixed(1) + '" text-anchor="middle" font-size="11" font-weight="600" fill="#334155">' + v + '</text>'
                + '<text x="' + (x + bw / 2).toFixed(1) + '" y="' + (H - padB + 18) + '" text-anchor="middle" font-size="10" fill="#64748b">'
                + esc(String(d.name).length > 8 ? String(d.name).slice(0, 8) + '…' : d.name) + '</text>';
        });
        mount(el, '<svg viewBox="0 0 ' + W + ' ' + H + '" style="width:100%;height:auto">' + g + '</svg>');
    }

    function line(el, data, opts) {
        opts = opts || {};
        data = data || [];
        const W = 480, H = 210, padL = 36, padR = 16, padT = 18, padB = 36;
        const max = Math.max(1, ...data.map(d => Number(d.value) || 0));
        const innerW = W - padL - padR, innerH = H - padT - padB;
        const step = innerW / Math.max(1, Math.max(1, data.length - 1));
        let g = '';
        for (let i = 0; i <= 4; i++) {
            const y = padT + innerH * i / 4;
            g += '<line x1="' + padL + '" y1="' + y + '" x2="' + (W - padR) + '" y2="' + y + '" stroke="#e2e8f0"/>'
                + '<text x="' + (padL - 6) + '" y="' + (y + 4) + '" text-anchor="end" font-size="10" fill="#94a3b8">'
                + Math.round(max * (4 - i) / 4) + '</text>';
        }
        const pts = data.map((d, i) => [padL + i * step, padT + innerH - (Number(d.value) || 0) / max * innerH]);
        if (pts.length > 1) {
            const poly = pts.map(p => p[0].toFixed(1) + ',' + p[1].toFixed(1)).join(' ');
            g += '<polygon points="' + padL + ',' + (padT + innerH) + ' ' + poly + ' ' + (padL + (data.length - 1) * step) + ',' + (padT + innerH)
                + '" fill="url(#chartGrad)" opacity="0.35"/>';
            g += '<polyline points="' + poly + '" fill="none" stroke="' + (opts.color || '#2563eb') + '" stroke-width="2.5" stroke-linejoin="round"/>';
        }
        pts.forEach((p, i) => {
            g += '<circle cx="' + p[0].toFixed(1) + '" cy="' + p[1].toFixed(1) + '" r="3.5" fill="#fff" stroke="' + (opts.color || '#2563eb') + '" stroke-width="2"/>'
                + '<text x="' + p[0].toFixed(1) + '" y="' + (H - padB + 18) + '" text-anchor="middle" font-size="10" fill="#64748b">'
                + esc(data[i].name) + '</text>';
        });
        const defs = '<defs><linearGradient id="chartGrad" x1="0" y1="0" x2="0" y2="1">'
            + '<stop offset="0%" stop-color="' + (opts.color || '#2563eb') + '" stop-opacity="0.7"/>'
            + '<stop offset="100%" stop-color="' + (opts.color || '#2563eb') + '" stop-opacity="0"/></linearGradient></defs>';
        mount(el, '<svg viewBox="0 0 ' + W + ' ' + H + '" style="width:100%;height:auto">' + defs + g + '</svg>');
    }

    function radar(el, data, opts) {
        data = (data || []).slice(0, 8);
        const W = 420, H = 260, cx = 210, cy = 130, R = 92;
        const n = Math.max(3, data.length);
        let g = '';
        for (let ring = 1; ring <= 4; ring++) {
            const rr = R * ring / 4;
            const pts = [];
            for (let i = 0; i < n; i++) {
                const a = -Math.PI / 2 + i * 2 * Math.PI / n;
                pts.push((cx + rr * Math.cos(a)).toFixed(1) + ',' + (cy + rr * Math.sin(a)).toFixed(1));
            }
            g += '<polygon points="' + pts.join(' ') + '" fill="none" stroke="#e2e8f0"/>';
        }
        const polyPts = [];
        data.forEach((d, i) => {
            const a = -Math.PI / 2 + i * 2 * Math.PI / n;
            const v = Math.max(0, Math.min(100, Number(d.value) || 0));
            polyPts.push((cx + R * v / 100 * Math.cos(a)).toFixed(1) + ',' + (cy + R * v / 100 * Math.sin(a)).toFixed(1));
            const lx = cx + (R + 20) * Math.cos(a), ly = cy + (R + 20) * Math.sin(a);
            g += '<line x1="' + cx + '" y1="' + cy + '" x2="' + (cx + R * Math.cos(a)).toFixed(1) + '" y2="' + (cy + R * Math.sin(a)).toFixed(1) + '" stroke="#e2e8f0"/>'
                + '<text x="' + lx.toFixed(1) + '" y="' + (ly + 4).toFixed(1) + '" text-anchor="middle" font-size="10" fill="#64748b">'
                + esc(String(d.name).length > 7 ? String(d.name).slice(0, 7) + '…' : d.name) + '</text>';
        });
        if (polyPts.length) {
            g += '<polygon points="' + polyPts.join(' ') + '" fill="#2563eb" fill-opacity="0.18" stroke="#2563eb" stroke-width="2"/>';
        }
        mount(el, '<svg viewBox="0 0 ' + W + ' ' + H + '" style="width:100%;height:auto">' + g + '</svg>');
    }

    global.Charts = { donut: donut, bar: bar, line: line, radar: radar, PALETTE: PALETTE };
})(window);
